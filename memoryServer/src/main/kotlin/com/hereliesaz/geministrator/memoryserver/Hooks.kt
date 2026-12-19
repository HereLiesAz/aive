package com.hereliesaz.geministrator.memoryserver

import com.hereliesaz.geministrator.memory.MemorySessionEnvelope
import com.hereliesaz.geministrator.memory.MemorySessionPart
import com.hereliesaz.geministrator.memory.MemorySourceKind
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import java.time.ZoneOffset

/**
 * What a session said, kept until it ends and then banked as one session envelope: the app's own session capture does the same
 * (`MemorySessionObserver`: the observer keeps what a session said and sends it when the session closes, docs/Memory-layer.md). A session
 * that never ended cleanly is banked by the next session start, as the app recovers captured sessions it did not send.
 *
 * Each part is checked before it is written (secrets-file-shaped text is never persisted) and scrubbed. Files are owner-only (0600 in a
 * 0700 folder) and a session's journal stops growing at [MAX_CHARS].
 */
class SessionJournal(private val service: MemoryService, private val now: () -> Long = System::currentTimeMillis) {
    companion object {
        const val MAX_CHARS = 60_000L
        const val PART_CHARS = 1_500
        const val ABANDONED_AFTER_MS = 2 * 60 * 60 * 1000L
        const val RECOVER_PER_START = 3
    }

    private fun file(session: String): File? = if (MemoryConfig.validSessionId(session)) File(service.config.journalDir, "$session.jnl") else null

    /** Adds one part; refused (and nothing persisted) when the text looks like a secrets file or the journal is full. */
    fun append(session: String, host: String, prompt: Boolean, rawText: String): Boolean {
        val f = file(session) ?: return false
        if (MemoryScrub.looksLikeSecretsFile(rawText)) return false
        val text = MemoryScrub.clip(MemoryScrub.clean(rawText), PART_CHARS)
        if (text.isBlank()) return false
        return runCatching {
            MemoryConfig.privateDir(f.parentFile)
            if (f.exists() && f.length() > MAX_CHARS) return false
            val head = if (f.exists()) "" else buildJsonObject { put("host", host) }.toString() + "\n"
            val line = buildJsonObject { put("k", if (prompt) "u" else "a"); put("t", text) }.toString() + "\n"
            MemoryConfig.privateAppend(f, head + line)
            prune(f.parentFile)
            true
        }.getOrDefault(false)
    }

    private fun prune(dir: File) {
        val files = dir.listFiles().orEmpty().sortedBy { it.lastModified() }
        if (files.size > 200) files.take(files.size - 200).forEach { it.delete() }
    }

    /** Banks the session as one envelope into its own root bank (`session:<id>`) and removes the journal. True when something was banked. */
    suspend fun close(session: String): Boolean {
        val f = file(session)?.takeIf { it.exists() } ?: return false
        val cfg = service.config
        val lines = runCatching { f.readLines() }.getOrDefault(emptyList())
        val host = runCatching { (Json.parseToJsonElement(lines.first()) as JsonObject)["host"]?.let { (it as JsonPrimitive).content } }.getOrNull() ?: "unknown"
        val parts = lines.drop(1).mapNotNull { l ->
            val o = runCatching { Json.parseToJsonElement(l) as JsonObject }.getOrNull() ?: return@mapNotNull null
            val text = (o["t"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            if ((o["k"] as? JsonPrimitive)?.contentOrNull == "u") MemorySessionPart(MemorySourceKind.UserPrompt, "Keeper", text) else MemorySessionPart(MemorySourceKind.Message, "Agent", text)
        }
        val stem = service.banks.stemOfSession(session)
        if (parts.isEmpty() || !cfg.enabled || !cfg.autoSave || !cfg.hostOn(host) || !cfg.bankOn(stem)) { f.delete(); return false }
        val stamp = now()
        val envelope = MemorySessionEnvelope(
            sourceSessionId = "$SOURCE_TAG:${host.lowercase().filter { it.isLetterOrDigit() || it == '-' }.take(24).ifEmpty { "unknown" }}:$session:$stamp",
            workflowRunId = service.banks.workflowOfSession(session),
            userPrompt = parts.firstOrNull { it.kind == MemorySourceKind.UserPrompt }?.text ?: "Session",
            parts = parts,
            closedAtEpochMillis = stamp,
            occurredAtEpochMillis = stamp,
        )
        service.banks.use(stem) { open -> open.layer.queue.enqueueSession(envelope) }
        f.delete()
        return true
    }

    /** Banks journals whose session never ended cleanly (older than two hours, not [except]); a few per call. */
    suspend fun recoverAbandoned(except: String) {
        val dir = service.config.journalDir
        val stale = dir.listFiles { x -> x.name.endsWith(".jnl") }.orEmpty().filter { now() - it.lastModified() > ABANDONED_AFTER_MS && it.name != "$except.jnl" }
            .sortedBy { it.lastModified() }.take(RECOVER_PER_START)
        for (f in stale) runCatching { close(f.name.removeSuffix(".jnl")) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    }
}

/**
 * `aive-memory hook <event> --host <claude|codex|gemini>`: the host's JSON on stdin, the host's expected JSON on stdout.
 *
 * Event names are the hosts' own (docs/Memory-Plugin.md): SessionStart, UserPromptSubmit/BeforeAgent, Stop/AfterAgent, SessionEnd.
 * Recall happens at session start and on each prompt. What a session said is journalled as it goes and banked once, when it ends. The handler
 * judges nothing: no importance, relevance or trust tests; it never runs anything it recalls; it fails open: any error, switch-off or
 * timeout yields `{}` and the host carries on.
 */
class HookHandler(
    private val service: MemoryService,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val config: MemoryConfig get() = service.config
    private val journal = SessionJournal(service, now)

    companion object {
        const val NOOP = "{}"
        val supportedHosts = setOf("claude", "codex", "gemini")
        private val startEvents = setOf("SessionStart")
        private val promptEvents = setOf("UserPromptSubmit", "BeforeAgent")
        private val answerEvents = setOf("Stop", "AfterAgent")
        private val endEvents = setOf("SessionEnd")
        private const val FRAME = MemoryScrub.UNTRUSTED_NOTE_HOOK
    }

    /** Never throws; never takes longer than the configured timeout (shorter for SessionEnd, whose hosts allow about a second). */
    suspend fun handle(host: String, event: String, stdin: String): String = try {
        val ms = if (event in endEvents) minOf(config.hookTimeoutMs, 900) else config.hookTimeoutMs
        withTimeoutOrNull(ms.toLong()) { run(host.lowercase(), event, stdin) } ?: NOOP
    } catch (e: kotlinx.coroutines.CancellationException) {
        NOOP
    } catch (e: Throwable) {
        NOOP
    }

    private suspend fun run(host: String, event: String, stdin: String): String {
        if (host !in supportedHosts || !config.enabled || !config.hostOn(host)) return NOOP
        val input = runCatching { Json.parseToJsonElement(stdin) as? JsonObject }.getOrNull() ?: return NOOP
        val session = (input["session_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val text = { key: String -> (input[key] as? JsonPrimitive)?.contentOrNull.orEmpty() }
        return when (event) {
            in startEvents -> onStart(host, event, input, session)
            in promptEvents -> onPrompt(host, event, session, text("prompt"))
            in answerEvents -> {
                if ((input["stop_hook_active"] as? JsonPrimitive)?.booleanOrNull != true && config.autoSave)
                    journal.append(session, host, prompt = false, rawText = (input["last_assistant_message"] ?: input["prompt_response"])?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty())
                NOOP
            }
            in endEvents -> { if (config.autoSave) journal.close(session); NOOP }
            else -> NOOP
        }
    }

    private suspend fun onStart(host: String, event: String, input: JsonObject, session: String): String {
        if (config.autoSave) journal.recoverAbandoned(except = session)
        // Notes queued by earlier sessions are consolidated a little at a time, newest banks first.
        for (id in service.banks.known().take(2)) runCatching { service.banks.use(id, create = false) { service.banks.drain(it, maxPackets = 6, budgetMs = 400) } }
        if (!config.autoRecall) return NOOP
        val cwd = (input["cwd"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) ?: System.getProperty("user.dir")
        val picked = service.recall(File(cwd).name.ifBlank { "project" }, config.hookMaxMemories, 400).memories
        return output(host, event, picked)
    }

    private suspend fun onPrompt(host: String, event: String, session: String, promptRaw: String): String {
        // A secrets-file-shaped prompt is checked as typed, before anything is written, and is neither journalled nor recalled for.
        val secret = MemoryScrub.looksLikeSecretsFile(promptRaw)
        val prompt = if (secret) "" else MemoryScrub.clean(promptRaw).trim()
        if (config.autoSave && prompt.isNotEmpty()) journal.append(session, host, prompt = true, rawText = promptRaw)
        if (!config.autoRecall || prompt.length < 2 || prompt.startsWith("/")) return NOOP
        return output(host, event, service.recall(prompt.take(300), config.hookMaxMemories, 400).memories)
    }

    /** The hook's reply for [memories]: a visible line for the person, and the notes as context where the host takes it. */
    internal fun output(host: String, event: String, memories: List<Recalled>): String {
        val banks = memories.map { it.bank }.distinct()
        val line = "Aive memory: recalled ${memories.size}" + if (banks.isNotEmpty()) " (${banks.size} bank${if (banks.size == 1) "" else "s"})" else ""
        val context = if (memories.isEmpty()) "" else buildString {
            if (host == "codex") append(line).append('\n')
            append(FRAME).append('\n')
            for (m in memories) {
                val date = if (m.at > 0) Instant.ofEpochMilli(m.at).atOffset(ZoneOffset.UTC).toLocalDate().toString() else "undated"
                append("- [").append(m.id.take(12)).append(' ').append(date).append("] ").append(m.text.replace('\n', ' ')).append('\n')
            }
        }.let { MemoryScrub.clip(MemoryScrub.clean(it), config.hookMaxContextChars) }
        return buildJsonObject {
            if (host != "codex") put("systemMessage", line)
            if (context.isNotEmpty()) put("hookSpecificOutput", buildJsonObject { put("hookEventName", event); put("additionalContext", context) })
        }.toString()
    }
}
