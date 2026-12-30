package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.memory.MemorySessionPart
import com.hereliesaz.geministrator.memory.MemorySourceKind
import com.hereliesaz.geministrator.memory.memoryBankFileStem
import java.io.File
import java.io.InputStream
import java.io.PrintStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Exit codes of `aive memory` (docs/architecture/HEADLESS_MEMORY_ENGINE.md). */
object MemoryExit {
    const val OK = 0
    const val FAILED = 1
    const val USAGE = 2
    const val BAD_INPUT = 3
    const val BUSY = 4
    const val ALREADY_BANKED = 5
    const val WORK_LEFT = 6
}

/** A problem with the command line (exit 2). */
class MemoryUsageError(message: String) : Exception(message)

/** A problem with the chat lines supplied (exit 3). */
class MemoryInputError(message: String) : Exception(message)

/** Something this command will not do, said in words for the user (exit 1). */
class MemoryRefused(message: String) : Exception(message)

/**
 * `aive memory bank | cues | drain`: the app's memory layer run headless over a directory of bank files. Handled in this process; no
 * control API, no engine lock, no network. See docs/architecture/HEADLESS_MEMORY_ENGINE.md for the contract.
 */
object MemoryCommand {
    const val USAGE: String = """aive memory bank  --bank-dir <dir> --run <id> [--parent <id> ...] [--project <id>] [--repository <id>]
                   [--input <file> ...] [--stage] [--session <id>] [--prompt <text>] [--closed-at <epoch-ms>] [--no-drain] [--json]
    Bank a finished chat (JSON lines on stdin or in the --input files, one shard each, in order) as ONE episode of the run, then consolidate.
    --stage only stores this shard under <dir>/shards/ for a later bank call of the same run and session to include; nothing is processed.
aive memory cues  --bank-dir <dir> --run <id> [--parent <id> ...] [--project <id>] [--repository <id>] [--attention <0..1>] [--text-file <file>] [--json]
    Read text on stdin and print the cue cloud the app would supply for it, read-only.
aive memory drain --bank-dir <dir> [--json]
    Consolidate any queued work in every bank of the directory.
aive memory git   ...  The same banks as encrypted git commits, for a project (aive memory git --help)
Exit: 0 ok, 2 usage, 3 bad input line, 4 directory busy, 5 run already banked, 6 work left in the queue, 1 other failure."""

    private val json = Json { ignoreUnknownKeys = false }

    fun run(args: List<String>, stdin: InputStream, out: PrintStream, err: PrintStream, nowMillis: () -> Long = System::currentTimeMillis): Int {
        if (args.isEmpty() || args.first() in setOf("--help", "-h", "help")) {
            out.println(USAGE)
            return if (args.isEmpty()) MemoryExit.USAGE else MemoryExit.OK
        }
        // The app's own diagnostics (bank load lines and the like) are plain println; stdout is this command's answer, so they go to stderr.
        val savedOut = System.out
        System.setOut(err)
        return try {
            when (args.first()) {
                "git" -> return runBlocking { GitBankCommand(nowMillis = nowMillis).run(args.drop(1), stdin, out, err) }
                "hook" -> return runBlocking { ClaudeCodeHooks(nowMillis = nowMillis).run(args.drop(1), stdin, out, err) }
            }
            val options = Options.parse(args.drop(1))
            when (args.first()) {
                "bank" -> runBlocking { bank(options, stdin, out, nowMillis) }
                "cues" -> runBlocking { cues(options, stdin, out, nowMillis) }
                "drain" -> runBlocking { drain(options, out, nowMillis) }
                else -> throw MemoryUsageError("Unknown memory command '${args.first()}'")
            }
        } catch (failure: MemoryUsageError) {
            err.println("aive memory: ${failure.message}\n$USAGE")
            MemoryExit.USAGE
        } catch (failure: MemoryInputError) {
            err.println("aive memory: ${failure.message}")
            MemoryExit.BAD_INPUT
        } catch (failure: MemoryRefused) {
            err.println("aive memory: ${failure.message}")
            MemoryExit.FAILED
        } catch (failure: BankDirBusy) {
            err.println("aive memory: ${failure.message}")
            MemoryExit.BUSY
        } catch (failure: Exception) {
            err.println("aive memory: failed (${failure.javaClass.simpleName}: ${failure.message})")
            MemoryExit.FAILED
        } finally {
            System.setOut(savedOut)
        }
    }

    internal class Options(
        val bankDir: File,
        val run: String?,
        val parents: List<String>,
        val project: String?,
        val repository: String?,
        val inputs: List<File>,
        val stage: Boolean,
        val session: String?,
        val prompt: String?,
        val closedAt: Long?,
        val noDrain: Boolean,
        val json: Boolean,
        val attention: Float?,
        val textFile: File?,
    ) {
        companion object {
            private val valued = setOf("--bank-dir", "--run", "--parent", "--project", "--repository", "--input", "--session", "--prompt", "--closed-at", "--attention", "--text-file")
            private val flags = setOf("--stage", "--no-drain", "--json")

            fun parse(args: List<String>): Options {
                val single = HashMap<String, String>()
                val many = HashMap<String, MutableList<String>>()
                val on = HashSet<String>()
                var i = 0
                while (i < args.size) {
                    val arg = args[i]
                    when {
                        arg in flags -> on += arg
                        arg in valued -> {
                            val value = args.getOrNull(i + 1)?.takeUnless { it.startsWith("--") && it in valued + flags }
                                ?: throw MemoryUsageError("$arg needs a value")
                            if (arg == "--parent" || arg == "--input") many.getOrPut(arg) { mutableListOf() } += value
                            else if (single.put(arg, value) != null) throw MemoryUsageError("$arg was given twice")
                            i++
                        }
                        else -> throw MemoryUsageError("Unknown option '$arg'")
                    }
                    i++
                }
                val dir = single["--bank-dir"] ?: throw MemoryUsageError("--bank-dir is required")
                val attention = single["--attention"]?.let { it.toFloatOrNull()?.takeIf { v -> v in 0f..1f } ?: throw MemoryUsageError("--attention is a number from 0 to 1") }
                val closedAt = single["--closed-at"]?.let { it.toLongOrNull() ?: throw MemoryUsageError("--closed-at is epoch milliseconds") }
                return Options(
                    File(dir).absoluteFile, single["--run"], many["--parent"].orEmpty(), single["--project"], single["--repository"],
                    many["--input"].orEmpty().map(::File), "--stage" in on, single["--session"], single["--prompt"], closedAt,
                    "--no-drain" in on, "--json" in on, attention, single["--text-file"]?.let(::File),
                )
            }
        }
    }

    private fun Options.requireRun(): String =
        run?.takeIf(String::isNotBlank) ?: throw MemoryUsageError("--run is required")

    // ---- bank -------------------------------------------------------------------------------------

    private suspend fun bank(o: Options, stdin: InputStream, out: PrintStream, nowMillis: () -> Long): Int {
        val run = o.requireRun()
        if (o.stage && o.noDrain) throw MemoryUsageError("--stage already processes nothing; drop --no-drain")
        val started = System.nanoTime()
        // Everything supplied now is read and checked before anything is written.
        val supplied: List<String> =
            if (o.inputs.isEmpty()) listOf(stdin.readBytes().toString(Charsets.UTF_8))
            else o.inputs.map { f -> if (f.isFile) f.readText() else throw MemoryUsageError("No such input file: $f") }
        supplied.forEachIndexed { n, text -> ChatLines.parse(text, shard = n + 1) }
        HeadlessMemoryEngine(o.bankDir, readOnly = false, nowEpochMillis = nowMillis).use { engine ->
            val session = o.session ?: run
            if (engine.alreadyBanked(run, session)) {
                emit(o, out, "bank", buildJsonObject { put("run", run); put("session", session); put("error", "already-banked") },
                    "Run $run already holds session $session; nothing was changed.")
                return MemoryExit.ALREADY_BANKED
            }
            val shardDir = File(o.bankDir, "shards/${memoryBankFileStem(run)}/${memoryBankFileStem(session)}")
            if (o.stage) {
                supplied.forEach { text -> stageShard(shardDir, text) }
                emit(o, out, "bank", buildJsonObject {
                    put("run", run); put("staged", supplied.size); put("shardDir", shardDir.path)
                }, "Staged ${supplied.size} shard(s) of $run in $shardDir; nothing processed yet.")
                return MemoryExit.OK
            }
            val stagedFiles = shardDir.listFiles { f -> f.name.endsWith(".jsonl") }.orEmpty().sortedBy { it.name }
            val staged = stagedFiles.map { it.readText() }
            val shards = staged + supplied
            val parsed = shards.mapIndexed { n, text -> ChatLines.parse(text, shard = n + 1) }
            val prompt = o.prompt ?: parsed.firstNotNullOfOrNull { it.prompt }
                ?: throw MemoryInputError("No user prompt: add a {\"kind\":\"UserPrompt\",...} line to the first shard or pass --prompt")
            // The first UserPrompt line is the session's prompt and is not repeated, whether --prompt was left out or says the same text.
            // Any other --prompt leaves every UserPrompt line an ordinary part.
            val promptShard = parsed.indexOfFirst { it.prompt != null }.takeIf { it >= 0 && parsed[it].prompt?.trim() == prompt.trim() }
            val parts = parsed.flatMapIndexed { n, shard -> if (n == promptShard) shard.partsWithoutPrompt else shard.allParts }
            val episodes = engine.bank(run, o.parents, o.project, o.repository, session, prompt, parts, o.closedAt ?: nowMillis())
            // Banked now: set aside, so a later bank of this run does not take them in again.
            stagedFiles.forEach { setAsideShard(it, File(shardDir, "banked")) }
            var unfinishedAfter = 0
            var memories = 0
            var drained = false
            if (!o.noDrain) {
                val report = engine.drain()
                drained = true
                unfinishedAfter = report.queuedAfter
                memories = report.banks[run]?.memories ?: 0
            }
            val chars = parts.sumOf { it.text.length.toLong() } + prompt.length
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            emit(o, out, "bank", buildJsonObject {
                put("run", run); put("session", session); put("shards", shards.size); put("parts", parts.size); put("chars", chars)
                put("episodes", episodes); put("drained", drained); put("unfinished", unfinishedAfter); put("memories", memories)
                put("bankFile", File(o.bankDir, memoryBankFileStem(run) + ".db").path); put("elapsedMs", elapsedMs)
                put("parents", JsonArray(o.parents.map(::JsonPrimitive)))
            }, "Banked $run: ${shards.size} shard(s), ${parts.size} parts, $chars chars as $episodes episode(s); " +
                (if (drained) "consolidated into $memories memories, $unfinishedAfter queue entries left." else "consolidation not run (--no-drain)."))
            return if (unfinishedAfter > 0) MemoryExit.WORK_LEFT else MemoryExit.OK
        }
    }

    /** Stores one shard as the next numbered file; an existing file is never replaced. */
    private fun stageShard(dir: File, text: String) {
        dir.mkdirs()
        var n = dir.listFiles { f -> f.name.endsWith(".jsonl") }.orEmpty().size + 1
        while (true) {
            val file = File(dir, "%06d.jsonl".format(n++))
            try {
                java.nio.file.Files.write(file.toPath(), text.toByteArray(Charsets.UTF_8), java.nio.file.StandardOpenOption.CREATE_NEW)
                return
            } catch (exists: java.nio.file.FileAlreadyExistsException) {
                continue
            }
        }
    }

    /** Moves a banked shard into [dir] under the next free number; nothing there is replaced. */
    private fun setAsideShard(file: File, dir: File) {
        dir.mkdirs()
        var n = dir.listFiles().orEmpty().size + 1
        while (true) {
            try {
                java.nio.file.Files.move(file.toPath(), File(dir, "%06d.jsonl".format(n++)).toPath())
                return
            } catch (exists: java.nio.file.FileAlreadyExistsException) {
                continue
            }
        }
    }

    // ---- cues -------------------------------------------------------------------------------------

    private suspend fun cues(o: Options, stdin: InputStream, out: PrintStream, nowMillis: () -> Long): Int {
        val run = o.requireRun()
        val text = o.textFile?.let { f -> if (f.isFile) f.readText() else throw MemoryUsageError("No such file: $f") }
            ?: stdin.readBytes().toString(Charsets.UTF_8)
        if (!o.bankDir.isDirectory) throw MemoryUsageError("No such bank directory: ${o.bankDir}")
        HeadlessMemoryEngine(o.bankDir, readOnly = true, nowEpochMillis = nowMillis).use { engine ->
            val cloud = engine.cues(run, o.parents, o.project, text, o.attention, o.repository)
            val lines = cloud?.lines().orEmpty()
            val tags = lines.firstOrNull()?.split(' ')?.filter { it.startsWith("#") }.orEmpty()
            val phrases = lines.drop(1).filter { it.startsWith("- ") }.map { it.removePrefix("- ") }
            if (o.json) {
                out.println(Json.encodeToString(JsonObject.serializer(), buildJsonObject {
                    put("run", run)
                    put("cloud", cloud?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
                    put("tags", JsonArray(tags.map(::JsonPrimitive)))
                    put("phrases", JsonArray(phrases.map(::JsonPrimitive)))
                }))
            } else if (cloud != null) out.println(cloud)
        }
        return MemoryExit.OK
    }

    // ---- drain ------------------------------------------------------------------------------------

    private suspend fun drain(o: Options, out: PrintStream, nowMillis: () -> Long): Int {
        if (!o.bankDir.isDirectory) throw MemoryUsageError("No such bank directory: ${o.bankDir}")
        HeadlessMemoryEngine(o.bankDir, readOnly = false, nowEpochMillis = nowMillis).use { engine ->
            val report = engine.drain()
            emit(o, out, "drain", buildJsonObject {
                put("queuedBefore", report.queuedBefore); put("queuedAfter", report.queuedAfter)
                put("banks", buildJsonObject {
                    report.banks.forEach { (id, c) ->
                        put(id, buildJsonObject { put("episodes", c.episodes); put("memories", c.memories); put("unfinished", c.unfinished) })
                    }
                })
            }, "Drained ${report.banks.size} bank(s): ${report.queuedBefore} queue entries before, ${report.queuedAfter} after.")
            return if (report.queuedAfter > 0) MemoryExit.WORK_LEFT else MemoryExit.OK
        }
    }

    private fun emit(o: Options, out: PrintStream, command: String, body: JsonObject, human: String) {
        if (o.json) out.println(Json.encodeToString(JsonObject.serializer(), JsonObject(mapOf("command" to JsonPrimitive(command)) + body)))
        else out.println(human)
    }
}

/** One chat's lines, parsed: the user prompt (if a UserPrompt line is there) and the parts. */
internal class ParsedChat(val prompt: String?, val allParts: List<MemorySessionPart>, val partsWithoutPrompt: List<MemorySessionPart>)

/**
 * The chat line schema: one JSON object per line, `{"kind": <MemorySourceKind>, "label": <string, default the kind>, "text": <string>,
 * "recalled": [<memory id>, ...] (optional)}`. Blank lines are skipped; any other field, a missing kind or text, or an unknown kind is refused.
 */
internal object ChatLines {
    private val allowed = setOf("kind", "label", "text", "recalled")

    /** [part] as one line [parse] reads back. */
    fun encode(part: MemorySessionPart): String = Json.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("kind", part.kind.name)
        put("label", part.label)
        put("text", part.text)
        if (part.recalled.isNotEmpty()) put("recalled", JsonArray(part.recalled.map(::JsonPrimitive)))
    })

    fun parse(text: String, shard: Int): ParsedChat {
        val parts = ArrayList<MemorySessionPart>()
        var promptAt = -1
        text.lineSequence().forEachIndexed { index, raw ->
            if (raw.isBlank()) return@forEachIndexed
            val where = "shard $shard line ${index + 1}"
            val obj = try {
                Json.parseToJsonElement(raw).jsonObject
            } catch (e: Exception) {
                throw MemoryInputError("$where is not a JSON object")
            }
            (obj.keys - allowed).firstOrNull()?.let { throw MemoryInputError("$where has an unknown field '$it'") }
            val kindName = obj["kind"]?.jsonPrimitive?.contentOrNull ?: throw MemoryInputError("$where has no kind")
            val kind = MemorySourceKind.entries.firstOrNull { it.name.equals(kindName, ignoreCase = true) }
                ?: throw MemoryInputError("$where has an unknown kind '$kindName' (one of ${MemorySourceKind.entries.joinToString { it.name }})")
            val body = obj["text"]?.jsonPrimitive?.contentOrNull ?: throw MemoryInputError("$where has no text")
            val recalled = try {
                obj["recalled"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            } catch (e: Exception) {
                throw MemoryInputError("$where: recalled must be a list of strings")
            }
            if (kind == MemorySourceKind.UserPrompt && promptAt < 0) promptAt = parts.size
            parts += MemorySessionPart(kind, obj["label"]?.jsonPrimitive?.contentOrNull ?: kind.name, body, recalled)
        }
        val prompt = parts.getOrNull(promptAt)?.takeIf { promptAt >= 0 }?.text
        return ParsedChat(prompt, parts, if (promptAt >= 0) parts.filterIndexed { i, _ -> i != promptAt } else parts)
    }
}
