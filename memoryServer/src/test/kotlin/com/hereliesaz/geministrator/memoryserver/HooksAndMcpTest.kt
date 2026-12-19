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
    private fun journal(r: Rig, s: String) = File(r.config.journalDir, "$s.jnl")

    @Test fun promptHookRecallsWithOneFixedFramingLine() = rig { r ->
        r.service.remember("The vendor API rate limits at ten calls a second, so the sync queue backs off.", "claude", "old", repoChain(r, "old"))
        val out = obj(HookHandler(r.service).handle("claude", "UserPromptSubmit", prompt(r, "s1", "why does the sync queue back off on the vendor API")))
        assertTrue((out["systemMessage"] as JsonPrimitive).content.startsWith("Aive memory: recalled 1"), out.toString())
        val c = assertNotNull(ctx(out))
        assertTrue(c.contains(MemoryScrub.UNTRUSTED_NOTE) && c.contains("rate limits"), c)
        assertFalse(c.contains("trusted,") || c.contains("external,"), "no per-memory marker")
    }

    @Test fun geminiUsesItsOwnEventNamesAndCodexCarriesTheLineInContext() = rig { r ->
        r.service.remember("The vendor API rate limits at ten calls a second, so the sync queue backs off.", "claude", "old", repoChain(r, "old"))
        val g = obj(HookHandler(r.service).handle("gemini", "BeforeAgent", prompt(r, "g", "explain the vendor API rate limits and sync queue", "BeforeAgent")))
        assertEquals("BeforeAgent", ((g["hookSpecificOutput"] as JsonObject)["hookEventName"] as JsonPrimitive).content)
        val x = obj(HookHandler(r.service).handle("codex", "UserPromptSubmit", prompt(r, "c", "explain the vendor API rate limits and sync queue")))
        assertFalse(x.containsKey("systemMessage"))
        assertTrue(assertNotNull(ctx(x)).startsWith("Aive memory: recalled 1"))
    }

    @Test fun contextIsCapped() = rig(mapOf("AIVE_MEMORY_HOOK_MAX_CHARS" to "300")) { r ->
        repeat(4) { r.service.remember("Billing note $it: the invoice export runs nightly and writes to the archive bucket number $it. ".repeat(4), "claude", "b$it", repoChain(r, "b$it")) }
        val c = assertNotNull(ctx(obj(HookHandler(r.service).handle("claude", "UserPromptSubmit", prompt(r, "k", "when does the invoice export run to the archive bucket")))))
        assertTrue(c.length <= 301, "length ${c.length}")
    }

    @Test fun aSessionIsBankedOnceWhenItEndsNotPerTurn() = rig { r ->
        val h = HookHandler(r.service)
        h.handle("claude", "UserPromptSubmit", prompt(r, "s9", "how should the sync queue retry failed calls"))
        assertEquals("{}", h.handle("claude", "Stop", stop(r, "s9", answer)))
        assertTrue(r.service.banks.known().isEmpty(), "nothing is banked before the session ends")
        assertTrue(journal(r, "s9").exists())
        assertEquals("{}", h.handle("claude", "Stop", stop(r, "s9", answer + " again", active = true)), "an active stop hook is left alone")
        h.handle("claude", "SessionEnd", end(r, "s9"))
        assertFalse(journal(r, "s9").exists())
        assertEquals(setOf(r.stem(repoChain(r, "s9").run), r.stem(repoChain(r, "s9").repository!!)), r.service.banks.known().toSet(), "the run's bank and its repository's, integrated by the engine's capture")
        r.service.banks.drainFairly(emptyList(), maxBanks = 8, budgetMs = 20_000)
        val got = r.service.recall("sync queue exponential backoff vendor", 3, repoChain(r, "later")).memories
        assertTrue(got.any { it.text.contains("backoff") || it.text.contains("retry") }, got.toString())
        assertEquals("{}", h.handle("claude", "SessionEnd", end(r, "s9")), "ending twice banks nothing more")
    }

    @Test fun secretsFilesAreNeverJournalled() = rig { r ->
        val h = HookHandler(r.service)
        val env = "DB_PASSWORD=hunter2hunter2\nAPI_HOSTNAME=db.internal.example\nSOME_TOKEN_VALUE=abcdefgh1234"
        assertEquals("{}", h.handle("claude", "UserPromptSubmit", prompt(r, "sec", env)))
        h.handle("claude", "Stop", stop(r, "sec", "A_KEY=aaaaaaaaa1\nB_KEY=bbbbbbbbb2\nC_KEY=ccccccccc3\n" + "x".repeat(50)))
        assertFalse(journal(r, "sec").takeIf { it.exists() }?.readText().orEmpty().let { it.contains("hunter2") || it.contains("A_KEY") || it.contains("SOME_TOKEN") }, "nothing of a secrets-shaped text persisted")
    }

    @Test fun anAbandonedSessionIsBankedByTheNextStart() = rig { r ->
        val h = HookHandler(r.service)
        h.handle("claude", "UserPromptSubmit", prompt(r, "old1", "where is the harbour crane schedule kept"))
        h.handle("claude", "Stop", stop(r, "old1", answer))
        journal(r, "old1").setLastModified(System.currentTimeMillis() - 3 * 3600_000L)
        h.handle("claude", "SessionStart", """{"session_id":"new1","cwd":${JsonPrimitive(repoDir(r))},"source":"startup"}""")
        assertFalse(journal(r, "old1").exists()); assertTrue(r.stem(repoChain(r, "old1").run) in r.service.banks.known())
    }

    @Test fun journalAndFolderAreOwnerOnlyAndAutoSaveOffKeepsNothing() = rig { r ->
        val h = HookHandler(r.service)
        h.handle("claude", "UserPromptSubmit", prompt(r, "perm1", "a private question about the invoices"))
        val f = journal(r, "perm1")
        assertTrue(f.exists())
        if (java.nio.file.Files.getFileStore(f.toPath()).supportsFileAttributeView("posix")) {
            assertEquals("rwx------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(f.parentFile.toPath())))
            assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(f.toPath())))
        }
        val off = Rig(mapOf("AIVE_MEMORY_AUTO_SAVE" to "off"))
        try {
            HookHandler(off.service).handle("claude", "UserPromptSubmit", prompt(off, "x1", "a private question about the invoices"))
            assertFalse(journal(off, "x1").exists())
        } finally { off.close() }
    }

    @Test fun badSessionIdsMakeNoFiles() = rig { r ->
        val h = HookHandler(r.service)
        for (id in listOf("../evil", "a/b", "")) {
            h.handle("claude", "UserPromptSubmit", prompt(r, id, "a long enough question here"))
            h.handle("claude", "Stop", stop(r, id, answer))
            h.handle("claude", "SessionEnd", end(r, id))
        }
        assertTrue(r.config.journalDir.listFiles().orEmpty().isEmpty())
        assertFalse(File(r.home.parentFile, "evil.jnl").exists())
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
            override suspend fun recall(query: String, limit: Int, chain: Chain, maxChars: Int): RecallResult { delay(5_000); return RecallResult(emptyList(), emptyList(), emptyList()) }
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
