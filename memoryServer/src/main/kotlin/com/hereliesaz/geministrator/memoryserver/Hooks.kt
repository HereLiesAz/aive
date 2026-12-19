package com.hereliesaz.geministrator.memoryserver

import com.hereliesaz.geministrator.memory.MemoryResolution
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

/**
 * The host's own record of a finished chat, read once at the session-end event (the `transcript_path` every supported host gives its hooks;
 * docs/Memory-Plugin.md says what each host's page promises). Nothing is mirrored turn by turn and nothing is kept between events.
 *
 * The formats are the hosts' own and were not found documented in full, so the reading is generic: it walks the JSON (a JSON-lines file, or
 * one JSON document), keeps the text under `text`, `thinking`, `reasoning` and string `content` keys (tool calls as their name and input), and takes the
 * speaker from `role` or `type`. Nothing else is filtered: what the host recorded is banked, memory's own injected text and tool traffic included. The file is read up to [MAX_BYTES]. Each part is scrubbed; a part shaped like a secrets file
 * is left out.
 */
object TranscriptReader {
    const val MAX_BYTES = 4L * 1024 * 1024
    const val PART_CHARS = 8_000
    private val textKeys = setOf("text", "thinking", "reasoning", "output_text", "input_text")
    private val userRoles = setOf("user", "human")

    fun parts(file: File): List<MemorySessionPart> {
        if (!file.isFile) return emptyList()
        val text = runCatching { file.inputStream().use { it.readNBytes(MAX_BYTES.toInt()).toString(Charsets.UTF_8) } }.getOrDefault("")
        val docs: List<kotlinx.serialization.json.JsonElement> =
            runCatching { listOf(Json.parseToJsonElement(text)) }.getOrNull()
                ?: text.lineSequence().mapNotNull { l -> runCatching { Json.parseToJsonElement(l) }.getOrNull() }.toList()
        val segments = mutableListOf<Pair<Boolean, String>>()   // (is the keeper speaking, text)
        docs.forEach { walk(it, false, segments) }
        val out = mutableListOf<MemorySessionPart>()
        var user: Boolean? = null
        val buf = StringBuilder()
        fun flush() {
            val u = user ?: return
            val t = MemoryScrub.clean(buf.toString()).trim()
            buf.clear()
            if (t.isNotEmpty() && !MemoryScrub.looksLikeSecretsFile(t)) out += MemorySessionPart(if (u) MemorySourceKind.UserPrompt else MemorySourceKind.Message, if (u) "Keeper" else "Agent", t)
        }
        for ((u, t) in segments) {
            if (u != user || buf.length + t.length > PART_CHARS) { flush(); user = u }
            if (buf.isNotEmpty()) buf.append("\n\n")
            buf.append(t.take(PART_CHARS))
        }
        flush()
        return out
    }

    private fun walk(e: kotlinx.serialization.json.JsonElement, user: Boolean, out: MutableList<Pair<Boolean, String>>) {
        when (e) {
            is JsonObject -> {
                val type = (e["type"] as? JsonPrimitive)?.contentOrNull
                // A tool call is part of the chat as the host recorded it: its name and input go in as text, whatever the tool is.
                if (type == "tool_use" || type == "tool_call" || type == "function_call") {
                    val name = (e["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val input = (e["input"] ?: e["arguments"] ?: e["args"])?.toString().orEmpty()
                    out += user to ("[$type $name] $input").trim()
                    return
                }
                val role = ((e["role"] as? JsonPrimitive)?.contentOrNull ?: type)?.lowercase()
                val u = if (role != null && (role in userRoles || role == "assistant" || role == "model" || role == "gemini" || role == "system")) role in userRoles else user
                for ((k, v) in e) {
                    if (v is JsonPrimitive && v.isString && (k in textKeys || k == "content")) { if (v.content.isNotBlank()) out += u to v.content }
                    else if (v is JsonObject || v is kotlinx.serialization.json.JsonArray) walk(v, u, out)
                }
            }
            is kotlinx.serialization.json.JsonArray -> e.forEach { walk(it, user, out) }
            else -> {}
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

    companion object {
        const val NOOP = "{}"
        val supportedHosts = setOf("claude", "codex", "gemini")
        private val startEvents = setOf("SessionStart")
        private val promptEvents = setOf("UserPromptSubmit", "BeforeAgent")
        private val endEvents = setOf("SessionEnd")
        private const val FRAME = MemoryScrub.UNTRUSTED_NOTE_HOOK
    }

    /** Never throws; never takes longer than the configured timeout (up to 2.5 s for SessionEnd, which banks into up to three banks). */
    suspend fun handle(host: String, event: String, stdin: String): String = try {
        val ms = if (event in endEvents) maxOf(config.hookTimeoutMs, 2_500) else config.hookTimeoutMs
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
        if (!MemoryConfig.validSessionId(session)) return NOOP
        fun text(key: String) = (input[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val cwd = text("cwd").ifBlank { System.getProperty("user.dir") }
        return when (event) {
            // Nothing is recalled here: a session start carries no prompt to trigger tags (the first prompt is the new session's recall).
            in startEvents -> { service.banks.drainFairly(emptyList()); NOOP }
            in promptEvents -> onPrompt(host, event, session, cwd, text("prompt"))
            in endEvents -> { if (config.autoSave) deposit(host, session, cwd, text("transcript_path")); NOOP }
            else -> NOOP
        }
    }

    /** Memory arrives by itself: the engine's cue-level recall for the prompt, as tags (the spec's passive recall shows cues, not stored text). */
    private suspend fun onPrompt(host: String, event: String, session: String, cwd: String, promptRaw: String): String {
        if (!config.autoRecall || MemoryScrub.looksLikeSecretsFile(promptRaw)) return NOOP
        val prompt = MemoryScrub.clean(promptRaw).trim()
        if (prompt.length < 2 || prompt.startsWith("/")) return NOOP
        // The project is resolved on every prompt (nothing is kept between events), so it never depends on another switch.
        val chain = service.chainFor(session, cwd, lookupProject = true)
        val out = render(host, event, service.recall(prompt.take(300), 12, chain, 240, MemoryResolution.Tag).memories)
        return out.json
    }

    /**
     * The host's complete chat, once, at the end of the session: read from the transcript the host names, handed to the engine's own session
     * capture, banked into the run's bank and integrated into its project's and repository's. A host that gives no transcript, or a session that
     * ends without an end event, deposits nothing; there is no recovery.
     */
    private suspend fun deposit(host: String, session: String, cwd: String, transcriptPath: String) {
        if (transcriptPath.isBlank()) return
        val parts = TranscriptReader.parts(File(transcriptPath))
        if (parts.isEmpty()) return
        val chain = service.chainFor(session, cwd, lookupProject = true)
        val stamp = now()
        val envelope = MemorySessionEnvelope(
            sourceSessionId = "$SOURCE_TAG:${host.lowercase().filter { it.isLetterOrDigit() || it == '-' }.take(24).ifEmpty { "unknown" }}:$session",
            workflowRunId = chain.run,
            userPrompt = parts.firstOrNull { it.kind == MemorySourceKind.UserPrompt }?.text?.take(2_000) ?: "Session",
            parts = parts,
            closedAtEpochMillis = stamp,
            occurredAtEpochMillis = stamp,
        )
        service.banks.register(chain)
        service.integrate(chain, envelope)
    }

    class Rendered(val json: String)

    internal fun output(host: String, event: String, memories: List<Recalled>): String = render(host, event, memories).json

    /**
     * The hook's reply: a visible line for the person, and the triggered cues as context where the host takes it. Each memory goes in as one
     * unit with its divergent partners and deliberations, and a unit is shown whole or not at all: the cap never cuts one apart.
     */
    internal fun render(host: String, event: String, memories: List<Recalled>): Rendered {
        fun unit(m: Recalled) = buildString {
            append(m.text.replace('\n', ' '))
            if (m.conflicts.isNotEmpty()) append(" [diverges from: ").append(m.conflicts.joinToString(" | ") { it.replace('\n', ' ') }).append(']')
            if (m.deliberations.isNotEmpty()) append(" [deliberation: ").append(m.deliberations.joinToString(" | ") { it.replace('\n', ' ') }).append(']')
        }
        val header = (if (host == "codex") "" else "") + FRAME + "\nMemory cues triggered by this prompt: "
        val kept = mutableListOf<String>()
        var size = header.length + 40
        for (m in memories) {
            val u = MemoryScrub.clean(unit(m))
            if (size + u.length + 2 > config.hookMaxContextChars) break
            kept += u; size += u.length + 2
        }
        val line = "Aive memory: recalled ${kept.size}"
        val context = if (kept.isEmpty()) "" else (if (host == "codex") line + "\n" else "") + header + kept.joinToString("; ") + "\n"
        val json = buildJsonObject {
            if (host != "codex") put("systemMessage", line)
            if (context.isNotEmpty()) put("hookSpecificOutput", buildJsonObject { put("hookEventName", event); put("additionalContext", context) })
        }.toString()
        return Rendered(json)
    }
}
