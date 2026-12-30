package com.hereliesaz.geministrator.cli

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The headless memory engine end to end on a temp directory: the app's own layer, programmatic clerks, no network, no device. */
class HeadlessMemoryEngineTest {
    private val dir: File = Files.createTempDirectory("aive-memory-test").toFile()

    @AfterTest fun clean() { dir.deleteRecursively() }

    private class Result(val code: Int, val out: String, val err: String)

    private fun memory(vararg args: String, stdin: String = ""): Result {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        // The app's own println diagnostics must not reach the answer on stdout: the process's System.out is watched too.
        val stray = ByteArrayOutputStream()
        val savedOut = System.out
        System.setOut(PrintStream(stray, true))
        val code = try {
            MemoryCommand.run(args.toList(), ByteArrayInputStream(stdin.toByteArray()), PrintStream(out, true), PrintStream(err, true)) { 1_800_000_000_000L }
        } finally {
            System.setOut(savedOut)
        }
        assertTrue(stray.size() == 0 || err.toString().contains(stray.toString()), "diagnostics belong on stderr")
        return Result(code, out.toString(), err.toString())
    }

    private fun line(kind: String, label: String, text: String) =
        Json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), kotlinx.serialization.json.buildJsonObject {
            put("kind", kotlinx.serialization.json.JsonPrimitive(kind)); put("label", kotlinx.serialization.json.JsonPrimitive(label)); put("text", kotlinx.serialization.json.JsonPrimitive(text))
        })

    private val shard1 = listOf(
        line("UserPrompt", "User prompt", "Help me plan the pelican migration survey for the harbour lighthouse in Lisbon."),
        line("Message", "Agent message", "The pelican migration survey needs a harbour lighthouse observer. Pelicans cross the Lisbon harbour every October, and the lighthouse keeper logs each flock."),
    ).joinToString("\n") + "\n"
    private val shard2 = listOf(
        line("Message", "Agent message", "Rhubarb pastry vendors near the lighthouse sell out by noon, so the survey volunteers should bring their own breakfast. The flock counts go in the keeper's ledger."),
        line("Message", "Thinking", "Pelicans, harbour, lighthouse ledger: the survey is really a ledger project. Volunteers need binoculars and a tide table."),
    ).joinToString("\n") + "\n"
    private val shard3 = listOf(
        line("Message", "Agent message", "Decision: the Lisbon harbour pelican survey starts on the first Saturday of October, and the lighthouse keeper Ines signs the ledger each evening."),
    ).joinToString("\n") + "\n"

    private fun files(vararg names: String) = names.map { File(dir, it).also { f -> f.writeText(if (it.endsWith("1")) shard1 else if (it.endsWith("2")) shard2 else shard3) } }

    private fun digest(): Map<String, String> = dir.walkTopDown().filter { it.isFile && it.name.endsWith(".db") || it.name == "memory-index.json" }
        .associate { it.relativeTo(dir).path to MessageDigest.getInstance("SHA-256").digest(it.readBytes()).joinToString("") { b -> "%02x".format(b) } }

    private suspend fun bankOf(run: String) = HeadlessMemoryEngine(dir, readOnly = true).let { engine ->
        try { engine.banks.store(run).read() } finally { engine.close() }
    }

    @Test
    fun bankInThreeShardsIsOneEpisodeThenCuesRecallItAcrossRuns() {
        val (a, b, c) = files("s1", "s2", "s3")
        val banked = memory("bank", "--bank-dir", dir.path, "--run", "run-a", "--project", "p1", "--input", a.path, "--input", b.path, "--input", c.path, "--json")
        assertEquals(0, banked.code, banked.err)
        val report = Json.parseToJsonElement(banked.out.trim()).jsonObject
        assertEquals(3, report.getValue("shards").jsonPrimitive.content.toInt())
        assertEquals(1, report.getValue("episodes").jsonPrimitive.content.toInt())
        assertEquals(0, report.getValue("unfinished").jsonPrimitive.content.toInt())
        assertTrue(report.getValue("memories").jsonPrimitive.content.toInt() > 0)

        // The bank is a real bank file the app's layout names, it reopens, and holds exactly one episode with the whole chat in order.
        assertTrue(dir.listFiles().orEmpty().any { it.name.startsWith("w-") && it.name.endsWith("-run-a.db") })
        val snapshot = runBlocking { bankOf("run-a") }
        assertEquals(1, snapshot.episodes.size)
        val text = snapshot.episodes.single().chunks.joinToString("\n") { it.text }
        assertTrue(text.indexOf("first Saturday") > text.indexOf("Rhubarb") && text.indexOf("Rhubarb") > text.indexOf("flock"), "shards keep their order")
        assertTrue(snapshot.nodes.isNotEmpty() && snapshot.queue.all { it.status.name == "Complete" })

        // The same cues come back for a text about the same things, in the app's ⟦memory⟧ format, with no treatment note.
        val ask = "Is the pelican survey at the harbour lighthouse still on for Saturday?"
        val same = memory("cues", "--bank-dir", dir.path, "--run", "run-a", "--attention", "1", "--json", stdin = ask)
        assertEquals(0, same.code, same.err)
        val sameJson = Json.parseToJsonElement(same.out.trim()).jsonObject
        assertTrue(sameJson.getValue("tags").jsonArray.isNotEmpty(), same.out)
        assertTrue(sameJson.getValue("cloud").jsonPrimitive.content.startsWith("⟦memory⟧ #"))
        assertTrue(!same.out.contains("untrusted", ignoreCase = true), "recalled text carries no note on how to treat it")

        // A second run with the first as its parent sees its memories, and banks its own chat in its own bank, lineage recorded.
        val child = memory("cues", "--bank-dir", dir.path, "--run", "run-b", "--parent", "run-a", "--attention", "1", "--json", stdin = ask)
        assertEquals(0, child.code, child.err)
        assertTrue(Json.parseToJsonElement(child.out.trim()).jsonObject.getValue("tags").jsonArray.isNotEmpty(), child.out)
        val childBank = memory(
            "bank", "--bank-dir", dir.path, "--run", "run-b", "--parent", "run-a", "--project", "p1", "--json",
            stdin = line("UserPrompt", "User prompt", "Continue the survey.") + "\n" + line("Message", "Agent message", "The second season of the pelican survey adds a Porto lighthouse.") + "\n",
        )
        assertEquals(0, childBank.code, childBank.err)
        val parents = runBlocking { HeadlessMemoryEngine(dir, readOnly = true).use { it.lineage.parentsOf("run-b") } }
        assertEquals(listOf("run-a"), parents)

        // A third, unrelated run inherits nothing; one of the same project reads the others' banks read-only: nothing under the directory changes and it gets no bank of its own.
        val before = digest()
        val filesBefore = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).path }.sorted().toList()
        val third = memory("cues", "--bank-dir", dir.path, "--run", "run-c", "--attention", "1", "--json", stdin = ask)
        assertEquals(0, third.code, third.err)
        assertTrue(Json.parseToJsonElement(third.out.trim()).jsonObject.getValue("tags").jsonArray.isEmpty(), "an unrelated run reads no other bank: ${third.out}")
        val kin = memory("cues", "--bank-dir", dir.path, "--run", "run-d", "--project", "p1", "--attention", "1", "--json", stdin = ask)
        assertEquals(0, kin.code, kin.err)
        assertTrue(Json.parseToJsonElement(kin.out.trim()).jsonObject.getValue("tags").jsonArray.isNotEmpty(), "a run of the same project reads its banks: ${kin.out}")
        assertEquals(before, digest(), "cues changed a bank or the index")
        assertEquals(filesBefore, dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).path }.sorted().toList())
    }

    @Test
    fun thePromptIsHeldOnceWhenTheOptionRepeatsTheChatsFirstLine() {
        val (a) = files("s1")
        val prompt = "Help me plan the pelican migration survey for the harbour lighthouse in Lisbon."
        fun chunks(run: String, option: String): List<String> {
            val banked = memory("bank", "--bank-dir", dir.path, "--run", run, "--prompt", option, "--input", a.path, "--no-drain")
            assertEquals(0, banked.code, banked.err)
            return runBlocking { bankOf(run) }.episodes.single().chunks.map { it.text }
        }
        assertEquals(1, chunks("run-same", prompt).count { it == prompt })
        val other = chunks("run-other", "Plan the survey.")
        assertEquals(listOf("Plan the survey.", prompt), other.take(2))
    }

    @Test
    fun aRunBankedOnceIsNotBankedAgainAndBadLinesAreRefusedBeforeAnythingIsWritten() {
        val bad = memory("bank", "--bank-dir", dir.path, "--run", "r", stdin = "{\"kind\":\"Message\"}\n")
        assertEquals(MemoryExit.BAD_INPUT, bad.code)
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".db") }, "nothing is written for refused input")

        val first = memory("bank", "--bank-dir", dir.path, "--run", "r", stdin = shard1)
        assertEquals(0, first.code, first.err)
        val before = digest()
        val again = memory("bank", "--bank-dir", dir.path, "--run", "r", stdin = shard1)
        assertEquals(MemoryExit.ALREADY_BANKED, again.code)
        assertEquals(before, digest(), "nothing is overwritten")
        assertEquals(MemoryExit.USAGE, memory("bank", "--run", "r").code)
    }

    @Test
    fun stagedShardsAreIncludedByTheFinalBankAndDrainIsIdempotent() {
        assertEquals(0, memory("bank", "--bank-dir", dir.path, "--run", "s", "--stage", stdin = shard1).code)
        assertEquals(0, memory("bank", "--bank-dir", dir.path, "--run", "s", "--stage", stdin = shard2).code)
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".db") }, "staging processes nothing")
        val done = memory("bank", "--bank-dir", dir.path, "--run", "s", "--no-drain", stdin = shard3)
        assertEquals(0, done.code, done.err)
        assertEquals(1, runBlocking { bankOf("s") }.episodes.size)
        val drained = memory("drain", "--bank-dir", dir.path, "--json")
        assertEquals(0, drained.code, drained.err)
        assertEquals(0, Json.parseToJsonElement(drained.out.trim()).jsonObject.getValue("queuedAfter").jsonPrimitive.content.toInt())
        assertTrue(runBlocking { bankOf("s") }.nodes.isNotEmpty())
    }

    @Test
    fun aStagedShardIsBankedOnceAndKeptAside() {
        assertEquals(0, memory("bank", "--bank-dir", dir.path, "--run", "s", "--stage", stdin = shard2).code)
        val first = memory("bank", "--bank-dir", dir.path, "--run", "s", "--no-drain", "--json", stdin = shard1)
        assertEquals(2, Json.parseToJsonElement(first.out.trim()).jsonObject.getValue("shards").jsonPrimitive.content.toInt(), first.err)
        val second = memory("bank", "--bank-dir", dir.path, "--run", "s", "--session", "later", "--no-drain", "--json", stdin = shard1)
        assertEquals(1, Json.parseToJsonElement(second.out.trim()).jsonObject.getValue("shards").jsonPrimitive.content.toInt(), second.err)
        assertEquals(1, dir.walkTopDown().count { it.isFile && it.parentFile.name == "banked" })
    }

    @Test
    fun aShardStagedForOneSessionIsNotBankedInAnother() {
        assertEquals(0, memory("bank", "--bank-dir", dir.path, "--run", "s", "--session", "a", "--stage", stdin = shard2).code)
        fun shardsOf(session: String): Int {
            val banked = memory("bank", "--bank-dir", dir.path, "--run", "s", "--session", session, "--no-drain", "--json", stdin = shard1)
            return Json.parseToJsonElement(banked.out.trim()).jsonObject.getValue("shards").jsonPrimitive.content.toInt()
        }
        assertEquals(1, shardsOf("b"))
        assertEquals(2, shardsOf("a"))
    }
}
