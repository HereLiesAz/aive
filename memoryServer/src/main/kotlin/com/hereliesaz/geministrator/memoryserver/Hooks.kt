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
        const val CLAIMED_STALE_MS = 10 * 60 * 1000L
    }

    private fun file(session: String): File? = if (MemoryConfig.validSessionId(session)) File(service.config.journalDir, "$session.jnl") else null

    /** The run's place, as written when the session started: its workflow ids only (no text), read back by every later event. */
    fun chainOf(session: String): Pair<String, Chain>? {
        val f = file(session)?.takeIf { it.exists() } ?: return null
        val o = runCatching { Json.parseToJsonElement(f.useLines { it.first() }) as JsonObject }.getOrNull() ?: return null
        fun v(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
        return (v("host") ?: "unknown") to Chain(service.banks.workflowOfSession(session), v("project"), v("repository"))
    }

    /** Writes the head (host and chain) if the journal has none yet. */
    fun begin(session: String, host: String, chain: Chain): Boolean {
        val f = file(session) ?: return false
        if (f.exists()) return true
        return runCatching {
            MemoryConfig.privateDir(f.parentFile)
            MemoryConfig.privateAppend(f, buildJsonObject { put("host", host); chain.project?.let { put("project", it) }; chain.repository?.let { put("repository", it) } }.toString() + "\n")
            prune(f.parentFile)
            true
        }.getOrDefault(false)
    }

    /** Adds one part; refused (and nothing persisted) when the text looks like a secrets file, the journal has no head, or it is full. */
    fun append(session: String, host: String, prompt: Boolean, rawText: String): Boolean {
        val f = file(session) ?: return false
        if (MemoryScrub.looksLikeSecretsFile(rawText)) return false
        val text = MemoryScrub.clip(MemoryScrub.clean(rawText), PART_CHARS)
        if (text.isBlank()) return false
        return runCatching {
            MemoryConfig.privateDir(f.parentFile)
            if (f.exists() && f.length() > MAX_CHARS) return false
            if (!f.exists()) return false
            MemoryConfig.privateAppend(f, buildJsonObject { put("k", if (prompt) "u" else "a"); put("t", text) }.toString() + "\n")
            true
        }.getOrDefault(false)
    }

    private fun prune(dir: File) {
        val files = dir.listFiles { x -> x.name.endsWith(".jnl") }.orEmpty().sortedBy { it.lastModified() }
        if (files.size > 200) files.take(files.size - 200).forEach { it.delete() }
    }

    /**
     * Claims the journal FILE by renaming it to a name only this caller holds (the rename is atomic: of two processes closing it at once, one
     * wins and the other finds no file), then banks it like any other deposit. This is file handling, not a test of content: the memory layer
     * does not police repetition. A claimed file a crash left behind is claimed again by [recoverAbandoned].
     */
    suspend fun close(session: String): Boolean {
        val live = file(session) ?: return false
        val claimed = File(live.parentFile, "$session.jnl.claimed-" + ProcessHandle.current().pid() + "-" + System.nanoTime())
        try {
            java.nio.file.Files.move(live.toPath(), claimed.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (e: java.io.IOException) {
            return false
        }
        claimed.setLastModified(now()) // a claim in progress is fresh, whatever the journal's age
        return bank(session, claimed)
    }

    private suspend fun bank(session: String, claimed: File): Boolean {
        val cfg = service.config
        val lines = runCatching { claimed.readLines() }.getOrDefault(emptyList())
        val host = runCatching { (Json.parseToJsonElement(lines.first()) as JsonObject)["host"]?.let { (it as JsonPrimitive).content } }.getOrNull() ?: "unknown"
        val head = runCatching { Json.parseToJsonElement(lines.first()) as JsonObject }.getOrNull()
        fun headValue(k: String) = (head?.get(k) as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
        val chain = Chain(service.banks.workflowOfSession(session), headValue("project"), headValue("repository"))
        val parts = lines.drop(1).mapNotNull { l ->
            val o = runCatching { Json.parseToJsonElement(l) as JsonObject }.getOrNull() ?: return@mapNotNull null
            val text = (o["t"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            if ((o["k"] as? JsonPrimitive)?.contentOrNull == "u") MemorySessionPart(MemorySourceKind.UserPrompt, "Keeper", text) else MemorySessionPart(MemorySourceKind.Message, "Agent", text)
        }
        if (parts.isEmpty() || !cfg.enabled || !cfg.autoSave || !cfg.hostOn(host)) { claimed.delete(); return false }
        val closedAt = now()
        val envelope = MemorySessionEnvelope(
            sourceSessionId = "$SOURCE_TAG:${host.lowercase().filter { it.isLetterOrDigit() || it == '-' }.take(24).ifEmpty { "unknown" }}:$session",
            workflowRunId = chain.run,
            userPrompt = parts.firstOrNull { it.kind == MemorySourceKind.UserPrompt }?.text ?: "Session",
            parts = parts,
            closedAtEpochMillis = closedAt,
            occurredAtEpochMillis = closedAt,
        )
        service.banks.register(chain)
        service.integrate(chain, envelope)
        claimed.delete()
        return true
    }

    /** Banks journals whose session never ended cleanly (idle for two hours) and claimed files a crash left (idle for ten minutes); a few per call. */
    suspend fun recoverAbandoned(except: String) {
        val dir = service.config.journalDir
        val files = dir.listFiles().orEmpty()
        val live = files.filter { it.name.endsWith(".jnl") && now() - it.lastModified() > ABANDONED_AFTER_MS && it.name != "$except.jnl" }
        val crashed = files.filter { ".jnl.claimed-" in it.name && now() - it.lastModified() > CLAIMED_STALE_MS }
        for (f in (crashed + live).sortedBy { it.lastModified() }.take(RECOVER_PER_START)) {
            val session = f.name.substringBefore(".jnl")
            if (!MemoryConfig.validSessionId(session)) continue
            try {
                if (".jnl.claimed-" in f.name) {
                    // Take the stale claimed file over (an atomic rename: only one recoverer gets it), then bank it.
                    val mine = File(dir, "$session.jnl.claimed-" + ProcessHandle.current().pid() + "-" + System.nanoTime())
                    try { java.nio.file.Files.move(f.toPath(), mine.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE) } catch (_: java.io.IOException) { continue }
                    mine.setLastModified(now())
                    bank(session, mine)
                } else close(session)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { /* left for the next start */ }
        }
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

    /** Never throws; never takes longer than the configured timeout (up to 2.5 s for SessionEnd, which banks into up to three banks). */
    suspend fun handle(host: String, event: String, stdin: String): String = try {
        val ms = if (event in endEvents) minOf(config.hookTimeoutMs, 2_500) else config.hookTimeoutMs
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
            in promptEvents -> onPrompt(host, event, session, input, text("prompt"))
            in answerEvents -> {
                if ((input["stop_hook_active"] as? JsonPrimitive)?.booleanOrNull != true && config.autoSave && chainOf(host, session, input, lookupProject = false) != null)
                    journal.append(session, host, prompt = false, rawText = (input["last_assistant_message"] ?: input["prompt_response"])?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty())
                NOOP
            }
            in endEvents -> { if (config.autoSave) journal.close(session); NOOP }
            else -> NOOP
        }
    }

    private fun cwdOf(input: JsonObject) = (input["cwd"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) ?: System.getProperty("user.dir")

    /** The recaller's identity on this event: from the journal's head, else worked out from the working directory (and recorded). */
    private suspend fun chainOf(host: String, session: String, input: JsonObject, lookupProject: Boolean): Chain? {
        if (!MemoryConfig.validSessionId(session)) return null
        journal.chainOf(session)?.let { return it.second }
        val chain = service.chainFor(session, cwdOf(input), lookupProject = lookupProject)
        if (config.autoSave) journal.begin(session, host, chain)
        return chain
    }

    private suspend fun onStart(host: String, event: String, input: JsonObject, session: String): String {
        if (config.autoSave) journal.recoverAbandoned(except = session)
        val chain = chainOf(host, session, input, lookupProject = true) ?: return NOOP
        if (config.autoSave) service.banks.register(chain)
        // Banks with queued notes are consolidated a little at a time, fairly (a rotating cursor), the run's ancestors first.
        service.banks.drainFairly(chain.workflows.drop(1).map { service.banks.stemOf(it) })
        if (!config.autoRecall) return NOOP
        val picked = service.recall(File(cwdOf(input)).name.ifBlank { "project" }, config.hookMaxMemories, chain, 400).memories
        return output(host, event, picked)
    }

    private suspend fun onPrompt(host: String, event: String, session: String, input: JsonObject, promptRaw: String): String {
        // A secrets-file-shaped prompt is checked as typed, before anything is written, and is neither journalled nor recalled for.
        val secret = MemoryScrub.looksLikeSecretsFile(promptRaw)
        val prompt = if (secret) "" else MemoryScrub.clean(promptRaw).trim()
        val chain = chainOf(host, session, input, lookupProject = false) ?: return NOOP
        if (config.autoSave && prompt.isNotEmpty()) journal.append(session, host, prompt = true, rawText = promptRaw)
        if (!config.autoRecall || prompt.length < 2 || prompt.startsWith("/")) return NOOP
        return output(host, event, service.recall(prompt.take(300), config.hookMaxMemories, chain, 400).memories)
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
