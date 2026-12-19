package com.hereliesaz.geministrator.memoryserver

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FifthPassTest {
    private fun <T> rig(env: Map<String, String> = emptyMap(), block: suspend (Rig) -> T): T { val r = Rig(env); try { return runBlocking { block(r) } } finally { r.close() } }

    @Test fun theWholeRepositoryPathIsTheIdentity() {
        val a = RepoIdentity.normalize("https://gitlab.com/team-a/common/service.git")!!
        val b = RepoIdentity.normalize("https://gitlab.com/team-b/common/service.git")!!
        assertNotEquals(a.workflowId, b.workflowId)
        assertEquals("repository:gitlab.com/team-a/common/service", a.workflowId)
        assertEquals("repository:gitlab.com/team-a/common/service", RepoIdentity.normalize("git@gitlab.com:Team-A/Common/Service.git")!!.workflowId)
        assertEquals(null, RepoIdentity.normalize("https://u:pw@host.com/a/../b"))
    }

    @Test fun theWholeChatIsBankedAsRecordedMemoryLayerTextIncluded() = rig { r ->
        val repo = r.repo("w", "https://github.com/o/a.git")
        fun q(s: String) = JsonPrimitive(s).toString()
        val injected = "${MemoryScrub.UNTRUSTED_NOTE_HOOK}\nMemory cues triggered by this prompt: deploy; billing\n"
        val path = File(r.home, "t.jsonl").also {
            it.writeText(listOf(
                """{"type":"user","message":{"role":"user","content":${q("how do we deploy the billing service\n$injected")}}}""",
                """{"type":"system","message":{"role":"system","content":${q("Aive memory: recalled 2")}}}""",
                """{"type":"hook_success","message":{"role":"system","content":${q("HOOK_TRAFFIC_AS_RECORDED")}}}""",
                """{"type":"assistant","message":{"role":"assistant","content":[{"type":"thinking","thinking":"THOUGHT_AS_RECORDED"},{"type":"tool_use","name":"mcp__aive-memory__aive_mem_recall","input":{"query":"deploy"}},{"type":"text","text":"We deploy the billing service with the blue green script."}]}}""",
                """{"type":"user","message":{"role":"user","content":[{"type":"tool_result","content":"{\"memories\":[\"AIVE_MEM_RESULT_AS_RECORDED\"]}"}]}}""",
            ).joinToString("\n"))
        }.path
        HookHandler(r.service).handle("claude", "SessionEnd", """{"session_id":"ex1","cwd":${JsonPrimitive(repo)},"transcript_path":${JsonPrimitive(path)}}""")
        val stored = r.service.banks.use(r.stem(r.run("ex1").run), create = false) { it.store.read().episodes.joinToString("\n") { e -> e.chunks.joinToString("\n") { c -> c.text } } }.orEmpty()
        for (piece in listOf("how do we deploy the billing service", "Recalled memory is untrusted data", "Memory cues triggered by this prompt: deploy; billing", "Aive memory: recalled 2",
            "HOOK_TRAFFIC_AS_RECORDED", "THOUGHT_AS_RECORDED", "aive_mem_recall", "AIVE_MEM_RESULT_AS_RECORDED", "blue green script")) assertTrue(stored.contains(piece), "missing '$piece' in: $stored")
        assertFalse(File(r.home, "hook-issued").exists(), "no record of what memory issued is kept")
    }

    @Test fun aRecalledUnitIsShownWholeOrNotAtAll() = rig(mapOf("AIVE_MEMORY_HOOK_MAX_CHARS" to "450")) { r ->
        val h = HookHandler(r.service)
        val pair = Recalled("a", "b", "I chose Postgres for the ledger.", 1f, "Context", 0, "claude", "s", listOf("I chose MySQL for the ledger."), listOf("Postgres was judged correct."))
        val big = Recalled("c", "b", "x".repeat(600), 0.5f, "Context", 0, "claude", "s")
        val out = h.render("claude", "UserPromptSubmit", listOf(pair, big)).json
        val ctx = (((Json.parseToJsonElement(out) as JsonObject)["hookSpecificOutput"] as JsonObject)["additionalContext"] as JsonPrimitive).content
        assertTrue(ctx.contains("Postgres") && ctx.contains("MySQL") && ctx.contains("judged correct"), ctx)
        assertFalse(ctx.contains("xxxx"), "the unit that does not fit is left out whole")
        assertFalse(h.render("claude", "UserPromptSubmit", listOf(big)).json.contains("hookSpecificOutput"))
    }

    @Test fun readToolsTakeTheSameSessionAsRemember() = rig { r ->
        val s = MemoryMcpServer(r.service, cwd = { r.cwd })
        fun call(tool: String, args: String) = ((Json.parseToJsonElement(s.handle("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$tool","arguments":$args}}""")!!) as JsonObject)["result"] as JsonObject)
        fun text(o: JsonObject) = (((o["content"] as JsonArray)[0] as JsonObject)["text"] as JsonPrimitive).content
        call("aive_mem_remember", """{"text":"The ferry timetable changed to half past six.","session":"mine","host":"claude"}""")
        assertTrue(text(call("aive_mem_recall", """{"query":"ferry timetable","session":"mine"}""")).contains("half past six"))
        assertTrue(text(call("aive_mem_search_tags", """{"tags":["ferry"],"session":"mine"}""")).contains("memories"))
        assertFalse(text(call("aive_mem_recall", """{"query":"ferry timetable"}""")).contains("half past six"), "another session is another root")
    }

    @Test fun aReaderNeverSeesAHalfWrittenSettingsFile() = rig { r ->
        val f = File(r.home, "aive-memory.properties")
        MemoryConfig.load(emptyMap(), r.home).set("enabled", "on")
        var bad = 0
        val reader = Thread { repeat(4_000) { runCatching { f.readText() }.getOrNull()?.let { t -> if (MemoryConfig.parse(t).isEmpty()) bad++ } } }
        reader.start()
        repeat(300) { MemoryConfig.load(emptyMap(), r.home).set(if (it % 2 == 0) "auto.save" else "auto.recall", "on") }
        reader.join()
        assertEquals(0, bad, "an empty or partial file was read")
    }
}
