package com.hereliesaz.geministrator.memoryserver

import com.hereliesaz.geministrator.mcpbridge.ControlReply
import com.hereliesaz.geministrator.mcpbridge.ControlTransport
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HooksAndMcpTest {
    private fun <T> rig(env: Map<String, String> = emptyMap(), block: suspend (Rig) -> T): T {
        val r = Rig(env)
        try { return runBlocking { block(r) } } finally { r.close() }
    }

    private fun obj(s: String) = Json.parseToJsonElement(s) as JsonObject
    private fun ctx(o: JsonObject) = ((o["hookSpecificOutput"] as? JsonObject)?.get("additionalContext") as? JsonPrimitive)?.content
    private val answer = "We decided to keep the sync queue in SQLite and retry with exponential backoff, because the vendor API rate limits at ten calls a second. " + "Details follow. ".repeat(10)
    private fun repoDir(r: Rig) = r.repo("w", "https://github.com/o/a.git")
    private fun repoChain(r: Rig, s: String) = r.run(s, null, RepoIdentity.of(repoDir(r))!!.workflowId)
    private fun prompt(r: Rig, s: String, p: String, event: String = "UserPromptSubmit") = """{"session_id":"$s","cwd":${JsonPrimitive(repoDir(r))},"hook_event_name":"$event","prompt":${JsonPrimitive(p)}}"""
    private fun stop(r: Rig, s: String, a: String, active: Boolean = false) = """{"session_id":"$s","cwd":${JsonPrimitive(repoDir(r))},"hook_event_name":"Stop","stop_hook_active":$active,"last_assistant_message":${JsonPrimitive(a)}}"""
    private fun end(r: Rig, s: String) = """{"session_id":"$s","cwd":${JsonPrimitive(repoDir(r))},"hook_event_name":"SessionEnd","reason":"other"}"""

    private fun transcript(r: Rig, name: String, vararg lines: String): String = File(r.home, name).also { it.writeText(lines.joinToString("\n")) }.path
    private fun end(r: Rig, s: String, path: String) = """{"session_id":"$s","cwd":${JsonPrimitive(repoDir(r))},"hook_event_name":"SessionEnd","reason":"other","transcript_path":${JsonPrimitive(path)}}"""

    private val chat = arrayOf(
        """{"type":"user","message":{"role":"user","content":"how should the sync queue retry failed calls to the vendor API"}}""",
        """{"type":"assistant","message":{"role":"assistant","content":[{"type":"thinking","thinking":"The vendor API rate limits at ten calls a second, so exponential backoff is the honest answer."},{"type":"text","text":"Keep the sync queue in SQLite and retry with exponential backoff."},{"type":"tool_use","name":"Bash","input":{"command":"SECRET_TOOL_INPUT"}}]}}""",
        """{"type":"user","message":{"role":"user","content":[{"type":"tool_result","content":"TOOL_OUTPUT_NOISE"}]}}""",
    )

    @Test fun theWholeChatIsBankedOnceAtSessionEndNothingBefore() = rig { r ->
        val h = HookHandler(r.service)
        val path = transcript(r, "t.jsonl", *chat)
        h.handle("claude", "UserPromptSubmit", prompt(r, "s9", "how should the sync queue retry failed calls"))
        h.handle("claude", "Stop", stop(r, "s9", answer))
        assertTrue(r.service.banks.known().isEmpty() && !r.config.home.resolve("hook-journal").exists(), "no journal, nothing banked before the end")
        assertEquals("{}", h.handle("claude", "SessionEnd", end(r, "s9", path)))
        assertEquals(setOf(r.stem(repoChain(r, "s9").run), r.stem(repoChain(r, "s9").repository!!)), r.service.banks.known().toSet(), "the run's bank and its repository's")
        r.service.banks.drainFairly(emptyList(), maxBanks = 8, budgetMs = 20_000)
        val got = r.service.recall("sync queue exponential backoff vendor", 5, repoChain(r, "later")).memories
        assertTrue(got.any { it.text.contains("backoff") }, got.toString())
        val stored = r.service.banks.use(r.stem(repoChain(r, "s9").run), create = false) { it.store.read().episodes.joinToString { e -> e.chunks.joinToString { c -> c.text } } }.orEmpty()
        assertTrue(stored.contains("exponential backoff is the honest answer"), "the thinking is part of the chat")
        assertTrue(stored.contains("SECRET_TOOL_INPUT") && stored.contains("TOOL_OUTPUT_NOISE"), "tool calls and results are part of the chat as recorded")
    }

    @Test fun aSessionWithNoEndEventOrNoTranscriptDepositsNothing() = rig { r ->
        val h = HookHandler(r.service)
        h.handle("claude", "UserPromptSubmit", prompt(r, "dead", "a long enough question here"))
        h.handle("claude", "Stop", stop(r, "dead", answer))
        h.handle("claude", "SessionStart", """{"session_id":"next","cwd":${JsonPrimitive(repoDir(r))},"source":"startup"}""")
        assertTrue(r.service.banks.known().isEmpty(), "no recovery path exists")
        h.handle("claude", "SessionEnd", """{"session_id":"x1","cwd":${JsonPrimitive(repoDir(r))}}""")
        h.handle("claude", "SessionEnd", end(r, "x2", File(r.home, "missing.jsonl").path))
        assertTrue(r.service.banks.known().isEmpty())
    }

    @Test fun secretsFilePartsAndKeysNeverReachTheBank() = rig { r ->
        val key = "sk-" + "zz9y8x7w6v5u4t3s2r1q0p9o"
        val path = transcript(r, "t2.jsonl",
            """{"type":"user","message":{"role":"user","content":"AAA_HOST=aaaaaaaa1\nBBB_KEY=bbbbbbbb2\nCCC_URL=cccccccc3"}}""",
            """{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"The staging token is $key and the host is example.test"}]}}""")
        HookHandler(r.service).handle("claude", "SessionEnd", end(r, "sec", path))
        val stored = r.service.banks.use(r.stem(repoChain(r, "sec").run), create = false) { it.store.read().episodes.joinToString { e -> e.userPrompt + e.chunks.joinToString { c -> c.text } } }.orEmpty()
        assertFalse(stored.contains(key) || stored.contains("AAA_HOST"), stored)
        assertTrue(stored.contains("example.test"))
    }

    @Test fun autoSaveOffDepositsNothing() = Rig(mapOf("AIVE_MEMORY_AUTO_SAVE" to "off")).let { r ->
        try { runBlocking {
            HookHandler(r.service).handle("claude", "SessionEnd", end(r, "off1", transcript(r, "t3.jsonl", *chat)))
            assertTrue(r.service.banks.known().isEmpty())
        } } finally { r.close() }
    }

    @Test fun badSessionIdsMakeNoFiles() = rig { r ->
        val h = HookHandler(r.service)
        val path = transcript(r, "t4.jsonl", *chat)
        for (id in listOf("../evil", "a/b", "")) { h.handle("claude", "UserPromptSubmit", prompt(r, id, "a long enough question here")); h.handle("claude", "SessionEnd", end(r, id, path)) }
        assertTrue(r.service.banks.known().isEmpty())
    }

    @Test fun theTranscriptReaderReadsJsonLinesAndOneDocumentAndSkipsTools() = rig { r ->
        val parts = TranscriptReader.parts(File(transcript(r, "t5.jsonl", *chat)))
        assertTrue(parts.first().kind == com.hereliesaz.geministrator.memory.MemorySourceKind.UserPrompt)
        assertTrue(parts.joinToString { it.text }.contains("honest answer"))
        val doc = File(r.home, "t6.json").also { it.writeText("""{"messages":[{"role":"user","content":"hello there memory"},{"role":"model","parts":[{"text":"a reply about caches"}]}]}""") }
        val p2 = TranscriptReader.parts(doc)
        assertTrue(p2.size == 2 && p2[1].text.contains("caches"), p2.toString())
        assertTrue(TranscriptReader.parts(File(r.home, "nope")).isEmpty())
    }

    @Test fun promptRecallsTriggeredCuesAsTagsWithOneFramingLine() = rig { r ->
        r.service.remember("The vendor API rate limits at ten calls a second, so the sync queue backs off with exponential backoff.", "claude", "old", repoChain(r, "old"))
        val out = obj(HookHandler(r.service).handle("claude", "UserPromptSubmit", prompt(r, "p1", "why does the sync queue back off on the vendor API")))
        assertTrue((out["systemMessage"] as JsonPrimitive).content.startsWith("Aive memory: recalled"), out.toString())
        val c = ctx(out)
        if (c != null) assertTrue(c.contains(MemoryScrub.UNTRUSTED_NOTE) && c.contains("Memory cues triggered"), c)
    }

    @Test fun failsOpenOnMalformedInputUnknownEventsAndSwitches() = rig { r ->
        val h = HookHandler(r.service)
        assertEquals("{}", h.handle("claude", "UserPromptSubmit", "not json"))
        assertEquals("{}", h.handle("claude", "PreToolUse", "{}"))
        assertEquals("{}", h.handle("cursor", "SessionStart", "{}"))
        val offHost = Rig(mapOf("AIVE_MEMORY_HOST_CLAUDE" to "off"))
        val offRecall = Rig(mapOf("AIVE_MEMORY_AUTO_RECALL" to "off"))
        try {
            assertEquals("{}", HookHandler(offHost.service).handle("claude", "UserPromptSubmit", """{"prompt":"a long enough question here"}"""))
            assertEquals("{}", HookHandler(offRecall.service).handle("claude", "UserPromptSubmit", """{"prompt":"a long enough question here"}"""))
        } finally { offHost.close(); offRecall.close() }
    }

    @Test fun aSlowRecallIsCutOffAtTheTimeout() = rig(mapOf("AIVE_MEMORY_HOOK_TIMEOUT_MS" to "300")) { r ->
        val slow = object : MemoryService(r.config, r.service.banks) {
            override suspend fun recall(query: String, limit: Int, chain: Chain, maxChars: Int, resolution: com.hereliesaz.geministrator.memory.MemoryResolution): RecallResult { delay(5_000); return RecallResult(emptyList(), emptyList(), emptyList()) }
        }
        val t = System.currentTimeMillis()
        assertEquals("{}", HookHandler(slow).handle("claude", "UserPromptSubmit", prompt(r, "t", "a long enough question here")))
        assertTrue(System.currentTimeMillis() - t < 2_000)
    }

    private val hanging = ControlTransport { _, _, _ -> Thread.sleep(8_000); ControlReply(200, "{}") }

    @Test fun aDeadAppReturnsWithinTheBudget() = rig(mapOf("AIVE_MEMORY_APP_BANK" to "on")) { r ->
        val bank = AppBank(hanging, timeoutMs = 300)
        val t0 = System.currentTimeMillis()
        val (hits, why) = bank.search("anything", 3)
        assertTrue(hits.isEmpty() && why != null)
        assertTrue(bank.propose("a note", "t", "h").isFailure)
        val svc = MemoryService(r.config, r.service.banks, appBank = { AppBank(hanging, timeoutMs = 300) })
        val out = HookHandler(svc).handle("claude", "UserPromptSubmit", prompt(r, "d", "where did we leave the harbour plan"))
        assertTrue(System.currentTimeMillis() - t0 < 4_000 && out.startsWith("{"), out)
    }

    private fun rpc(server: MemoryMcpServer, id: Int, method: String, params: String = "{}") = obj(server.handle("""{"jsonrpc":"2.0","id":$id,"method":"$method","params":$params}""")!!)

    @Test fun mcpOffersOnlyTheSpecifiedToolsAndRoundTrips() = rig { r ->
        val s = MemoryMcpServer(r.service)
        val names = ((rpc(s, 2, "tools/list")["result"] as JsonObject)["tools"] as JsonArray).map { ((it as JsonObject)["name"] as JsonPrimitive).content }
        assertEquals(setOf("aive_mem_recall", "aive_mem_remember", "aive_mem_search_tags", "aive_mem_status"), names.toSet())
        val saved = rpc(s, 3, "tools/call", """{"name":"aive_mem_remember","arguments":{"text":"The nightly export runs at two in the morning UTC.","host":"claude-code","title":"Export"}}""")
        assertEquals(false, ((saved["result"] as JsonObject)["isError"] as JsonPrimitive).content.toBoolean())
        val text = (((rpc(s, 4, "tools/call", """{"name":"aive_mem_recall","arguments":{"query":"when does the nightly export run"}}""")["result"] as JsonObject)["content"] as JsonArray)[0] as JsonObject)["text"].toString()
        assertTrue(text.contains("nightly export") && text.contains(MemoryScrub.UNTRUSTED_NOTE), text)
        assertFalse(text.contains("\"trusted\"") || text.contains("\"origin\""))
    }

    @Test fun mcpRefusesUnknownMissingAndRetiredArguments() = rig { r ->
        val s = MemoryMcpServer(r.service)
        fun isError(args: String, tool: String = "aive_mem_remember") = (((rpc(s, 1, "tools/call", """{"name":"$tool","arguments":$args}""")["result"] as JsonObject)["isError"]) as JsonPrimitive).content.toBoolean()
        assertTrue(isError("""{"text":"x note here","bogus":1}"""))
        assertTrue(isError("{}"))
        assertTrue(isError("""{"text":"a long note here","origin":"external"}"""))
        assertTrue(isError("""{"text":"a long note here","bank":"x"}"""))
        assertEquals("Parse error", ((obj(s.handle("nope")!!)["error"] as JsonObject)["message"] as JsonPrimitive).content)
        for (gone in listOf("aive_mem_forget", "aive_mem_browse", "aive_mem_bank_select", "aive_mem_bank_list", "aive_mem_wipe")) {
            assertTrue(obj(s.handle("""{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"$gone","arguments":{}}}""")!!).containsKey("error"), gone)
        }
    }
}
