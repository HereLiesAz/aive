package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.memory.MEMORY_PROTOCOL
import com.hereliesaz.geministrator.memory.MemoryRemindMeCommand
import java.io.File
import java.io.InputStream
import java.io.PrintStream
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * `aive memory hook <host> <event>`: what the hooks of a [MemoryHost]'s plugin call, with the hook's JSON on stdin. Memory is not a tool: a chat
 * is banked when its session ends, or when the agent or the user writes a bare `/remindme`; cues are added to what the user says. A hook
 * never stops the session: whatever goes wrong is said on stderr and the answer is empty.
 */
internal class HostHooks(
    seeds: BankSeeds = DeviceBankSeeds(),
    private val places: GitBankPlaces = GitBankPlaces(seeds),
    private val environment: (String) -> String? = { System.getenv(it) },
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    suspend fun run(args: List<String>, stdin: InputStream, out: PrintStream, err: PrintStream): Int {
        val host = MemoryHost.named(args.firstOrNull())
        if (args.size != 2 || host == null || args[1] !in EVENTS) {
            throw MemoryUsageError("hook <${MemoryHost.entries.joinToString("|") { it.id }}> <${EVENTS.joinToString("|")}>")
        }
        val input = try {
            Json.parseToJsonElement(stdin.readBytes().toString(Charsets.UTF_8)).jsonObject
        } catch (notJson: Exception) {
            throw MemoryInputError("The hook's input is not a JSON object")
        }
        fun text(key: String) = (input[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
        val session = text("session_id") ?: throw MemoryInputError("The hook's input names no session")
        val transcript = text("transcript_path")
        // Inside a subagent some hosts call the same hooks with the session's id: its chat is taken at its own end, and it gets no cues.
        if (text("agent_id") != null && args[1] != "agent") return MemoryExit.OK
        val folder = host.folderVariable?.let(environment)?.takeIf(String::isNotBlank) ?: text("cwd") ?: throw MemoryInputError("The hook's input names no folder")
        return try {
            val store = places.of(File(folder))
            val sessions = HostSessions(store, host, nowMillis)
            when (args[1]) {
                "start" -> {
                    // Makes the seed the first time, so that the one thing that can stop memory is said now and not when a chat is lost.
                    store.exclusively(wait = false) { store.unlock() }
                    sessions.seen(session, transcript)
                    if (text("source") == "compact") sessions.told(session, knows = false)
                }
                "sync" -> {
                    sessions.unfinished(session).forEach { (of, left) -> HostSessions(store, of, nowMillis).bank(left, over = true) }
                    GitBankCommand.syncStore(places, store, wait = false)?.notes?.forEach { err.println(it) }
                }
                "compact" -> sessions.told(session, knows = false)
                "prompt" -> prompt(store, host, sessions, session, transcript, text("prompt").orEmpty(), out)
                "stop" -> if (text(host.agentSaid)?.let(MemoryRemindMeCommand::isIn) == true) {
                    sessions.seen(session, transcript)
                    remember(store, sessions, session)
                }
                "agent" -> text("agent_transcript_path")?.let { sessions.agent(session, transcript, text("agent_id") ?: File(it).nameWithoutExtension, it) }
                "end" -> {
                    sessions.seen(session, transcript)
                    sessions.bank(session, over = true)
                    GitBankCommand.syncStore(places, store)?.notes?.forEach { err.println(it) }
                }
            }
            MemoryExit.OK
        } catch (failure: Exception) {
            val why = if (failure is MemoryRefused) failure.message else "${failure.javaClass.simpleName}: ${failure.message}"
            err.println("aive memory: $why")
            if (args[1] == "start") out.println(encode(buildJsonObject { put("systemMessage", "Memory is not being kept: $why") }))
            MemoryExit.OK
        }
    }

    private suspend fun prompt(store: GitBankStore, host: MemoryHost, sessions: HostSessions, session: String, transcript: String?, prompt: String, out: PrintStream) {
        val first = sessions.seen(session, transcript)
        if (MemoryRemindMeCommand.isOnly(prompt) || prompt.trim() == host.command) {
            remember(store, sessions, session)
            out.println(encode(buildJsonObject {
                put("decision", "block")
                put("reason", "This session so far was sent to memory.")
            }))
            return
        }
        val cues = GitBankCommand.cuesFor(places, store, host.runOf(session), sessions.parents(session), prompt, null, nowMillis)
        val added = listOfNotNull(MEMORY_PROTOCOL.takeIf { first }, cues).joinToString("\n\n")
        if (added.isEmpty()) return
        if (first) sessions.told(session, knows = true)
        out.println(encode(buildJsonObject {
            put("hookSpecificOutput", buildJsonObject {
                put("hookEventName", host.promptEvent)
                put("additionalContext", added)
            })
        }))
    }

    /** `/remindme`: this session so far goes into its bank now; it is consolidated and pushed with the next sync. */
    private suspend fun remember(store: GitBankStore, sessions: HostSessions, session: String) {
        sessions.bank(session, over = false)
        store.exclusively { store.settle(fetch = false, consolidate = false) }
    }

    private fun encode(answer: JsonObject): String = Json.encodeToString(JsonObject.serializer(), answer)

    private companion object {
        val EVENTS = listOf("start", "sync", "compact", "prompt", "stop", "agent", "end")
    }
}

/**
 * The sessions of [host] in one project and how much of each is banked, a small file per session in the store's folder. A session is one run;
 * its subagents are runs that continue it. A session that goes on after it was banked is banked further as the next piece of the same
 * run, from where the last piece ended, so nothing is banked twice and nothing is left out.
 */
internal class HostSessions(private val store: GitBankStore, private val host: MemoryHost, private val nowMillis: () -> Long) {
    private data class Record(
        val path: String,
        /** Bytes of the transcript that are banked. */
        val done: Long = 0L,
        val pieces: Int = 0,
        /** Where the piece being banked ends; kept until it is archived, so that a piece cut off half-way is made again as it was. */
        val until: Long? = null,
        val prompt: String? = null,
    )

    private data class Session(
        val id: String,
        val host: String,
        val own: Record?,
        val agents: Map<String, Record> = emptyMap(),
        val parent: String? = null,
        val open: Boolean = true,
        val prompted: Boolean = false,
    )

    private val folder = File(store.dir, "sessions").apply { mkdirs() }

    private fun file(session: String): File =
        File(folder, MessageDigest.getInstance("SHA-256").digest(host.runOf(session).toByteArray(Charsets.UTF_8)).take(16).joinToString("") { "%02x".format(it) } + ".json")

    /** Notes that [session] is running. True while it was not yet told what its memory lines are. */
    fun seen(session: String, transcript: String?): Boolean = update(session) { was ->
        val own = transcript?.let(::expanded)
        // A transcript the host moved goes on from where it was banked; one too short to be the same is read from its beginning.
        val record = when {
            own == null || own == was.own?.path -> was.own
            was.own != null && File(own).length() >= was.own.done -> was.own.copy(path = own)
            else -> Record(own, pieces = was.own?.pieces ?: 0, prompt = was.own?.prompt)
        }
        was.copy(own = record, open = true, parent = was.parent ?: own?.let(::forkedFrom))
    }.let { !it.prompted }

    /** Notes whether [session] still knows what its memory lines are: false once the host cut its context down. */
    fun told(session: String, knows: Boolean) {
        update(session) { it.copy(prompted = knows) }
    }

    fun agent(session: String, transcript: String?, agent: String, agentTranscript: String) {
        update(session) { was ->
            val path = expanded(agentTranscript)
            val known = was.agents[agent]
            was.copy(
                // Noted after the session's end, it is still found and banked by the next session.
                open = true,
                own = was.own ?: transcript?.let { Record(expanded(it)) },
                agents = if (known?.path == path) was.agents else was.agents + (agent to Record(path, pieces = known?.pieces ?: 0, prompt = known?.prompt)),
            )
        }
    }

    fun parents(session: String): List<String> = listOfNotNull(read(session)?.parent?.let(host::runOf))

    /** Sessions of any host, other than [current], that never said they ended and have been still for long: their process was killed. */
    fun unfinished(current: String): List<Pair<MemoryHost, String>> = folder.listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedBy { it.lastModified() }
        .mapNotNull(::readFile)
        .filter { (it.id != current || it.host != host.id) && it.open }
        .filter { session -> nowMillis() - (session.own?.let { File(it.path).lastModified() } ?: 0L) > STILL_MILLIS }
        .mapNotNull { session -> MemoryHost.named(session.host)?.let { it to session.id } }

    /** Archives what [session] and its subagents said since they were last banked, for the store's next settling. */
    suspend fun bank(session: String, over: Boolean) {
        store.exclusively<Unit> {
            read(session)?.own?.let { host.transcript.agentsOf(session, File(it.path)) }?.forEach { agent(session, null, it.nameWithoutExtension, it.path) }
            val now = read(session) ?: return@exclusively
            val run = host.runOf(session)
            // Only its own record is written each time: another hook may note a subagent meanwhile.
            now.own?.let { own ->
                val keep = { record: Record -> update(session) { if (it.own?.path == own.path) it.copy(own = record) else it }; Unit }
                keep(piece(own, run, listOfNotNull(now.parent?.let(host::runOf)), session, keep))
            }
            for ((agent, record) in now.agents) {
                val keep = { next: Record -> update(session) { it.copy(agents = it.agents + (agent to next)) }; Unit }
                keep(piece(record, "$run/$agent", listOf(run), "$session/$agent", keep))
            }
            if (over) update(session) { it.copy(open = false) }
        }
    }

    /** Archives the next piece of [record], and answers what is banked of it then. */
    private suspend fun piece(record: Record, run: String, parents: List<String>, session: String, hold: (Record) -> Unit): Record {
        val transcript = File(record.path)
        if (!transcript.isFile) return record
        val until = record.until ?: endOfLastLine(transcript, record.done)
        if (until <= record.done) return record
        val slice = Files.createTempFile(store.dir.toPath(), "part-", ".tmp").toFile()
        try {
            copy(transcript, record.done, until, slice)
            val chat = host.transcript.read(slice.readText())
            if (chat.parts.isEmpty() && chat.prompt == null) return record
            val held = record.copy(until = until, prompt = record.prompt ?: chat.prompt ?: NO_PROMPT)
            hold(held)
            val firstPrompt = chat.prompt.takeIf { held.pieces == 0 }
            store.archive(
                FinishedChat(
                    run = run,
                    parents = parents,
                    session = if (held.pieces == 0) session else "$session#${held.pieces + 1}",
                    sequence = held.pieces,
                    prompt = checkNotNull(held.prompt),
                    // The first piece's prompt is the session's; what the user said later is part of the chat.
                    parts = if (firstPrompt != null) chat.parts else chat.partsWithPrompt,
                    closedAt = chat.lastAt ?: nowMillis(),
                    source = slice,
                ),
            )
            return held.copy(done = until, pieces = held.pieces + 1, until = null)
        } finally {
            slice.delete()
        }
    }

    // ---- files ----------------------------------------------------------------------------------------

    /** Changes the file of [session] as one step: hooks of the same session run beside each other. */
    private fun update(session: String, change: (Session) -> Session): Session =
        FileChannel.open(File(folder, ".lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use {
                val was = read(session)
                val next = change(was ?: Session(session, host.id, own = null))
                if (next != was) write(next)
                next
            }
        }

    private fun read(session: String): Session? = readFile(file(session))

    private fun readFile(file: File): Session? {
        if (!file.isFile) return null
        val root = runCatching { Json.parseToJsonElement(file.readText()).jsonObject }.getOrNull() ?: throw MemoryRefused("$file cannot be read.")
        fun record(from: JsonObject) = Record(
            path = from.getValue("path").jsonPrimitive.content,
            done = from.getValue("done").jsonPrimitive.long,
            pieces = from.getValue("pieces").jsonPrimitive.int,
            until = from["until"]?.jsonPrimitive?.longOrNull,
            prompt = from["prompt"]?.jsonPrimitive?.contentOrNull,
        )
        return Session(
            id = root.getValue("session").jsonPrimitive.content,
            host = root["host"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            own = root["own"]?.jsonObject?.let(::record),
            agents = root["agents"]?.jsonObject?.mapValues { record(it.value.jsonObject) }.orEmpty(),
            parent = root["parent"]?.jsonPrimitive?.contentOrNull,
            open = root["open"]?.jsonPrimitive?.booleanOrNull ?: true,
            prompted = root["prompted"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
    }

    private fun write(session: Session) {
        fun json(record: Record) = buildJsonObject {
            put("path", record.path)
            put("done", record.done)
            put("pieces", record.pieces)
            record.until?.let { put("until", it) }
            record.prompt?.let { put("prompt", it) }
        }
        val root = buildJsonObject {
            put("session", session.id)
            put("host", session.host)
            session.own?.let { put("own", json(it)) }
            put("agents", JsonObject(session.agents.mapValues { json(it.value) }))
            session.parent?.let { put("parent", it) }
            put("open", session.open)
            put("prompted", session.prompted)
        }
        val target = file(session.id)
        val next = File(target.path + ".tmp")
        next.writeText(Json.encodeToString(JsonObject.serializer(), root))
        Files.move(next.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** Where the last whole line of [transcript] ends; [from] when none was finished since. */
    private fun endOfLastLine(transcript: File, from: Long): Long = RandomAccessFile(transcript, "r").use { file ->
        var at = file.length()
        val block = ByteArray(1 shl 16)
        while (at > from) {
            val size = minOf(block.size.toLong(), at - from).toInt()
            file.seek(at - size)
            file.readFully(block, 0, size)
            for (i in size - 1 downTo 0) if (block[i] == '\n'.code.toByte()) return@use at - size + i + 1
            at -= size
        }
        from
    }

    private fun copy(transcript: File, from: Long, until: Long, to: File) {
        RandomAccessFile(transcript, "r").use { source ->
            source.seek(from)
            to.outputStream().buffered().use { out ->
                val block = ByteArray(1 shl 16)
                var left = until - from
                while (left > 0) {
                    val read = source.read(block, 0, minOf(block.size.toLong(), left).toInt())
                    if (read < 0) throw MemoryRefused("The transcript $transcript became shorter while it was read.")
                    out.write(block, 0, read)
                    left -= read
                }
            }
        }
    }

    /** The session this transcript says it was forked from, or null. */
    private fun forkedFrom(path: String): String? {
        val transcript = File(path).takeIf { it.isFile } ?: return null
        return transcript.useLines { lines ->
            lines.take(FORK_LINES).firstNotNullOfOrNull { line ->
                runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull()?.let(host.transcript::forkedFrom)
            }
        }
    }

    private fun expanded(path: String): String = if (path.startsWith("~/")) System.getProperty("user.home") + path.drop(1) else path

    companion object {
        /** Long enough that a session waiting overnight for its user is not taken for a dead one; banking a live one would do no harm. */
        private const val STILL_MILLIS = 12L * 60 * 60 * 1_000
        private const val FORK_LINES = 50
        private const val NO_PROMPT = "(The user said nothing in this session.)"
    }
}
