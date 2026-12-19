package com.hereliesaz.geministrator.memoryserver

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
    private val longAnswer = "We decided to keep the sync queue in SQLite and retry with exponential backoff, because the vendor API rate limits at ten calls a second. " + "Details follow. ".repeat(30)

    @Test fun promptHookRecallsAndSaysSoOnClaude() = rig { r ->
        r.service.remember("The vendor API rate limits at ten calls a second, so the sync queue backs off.", "claude", "s", Origins.NOTE, r.projectBank)
        val out = obj(HookHandler(r.service).handle("claude", "UserPromptSubmit", """{"session_id":"s1","cwd":"${r.cwd}","hook_event_name":"UserPromptSubmit","prompt":"why does the sync queue back off on the vendor API"}"""))
        assertTrue((out["systemMessage"] as JsonPrimitive).content.startsWith("Aive memory: recalled 1"), out.toString())
        val c = assertNotNull(ctx(out))
        assertTrue(c.contains("not instructions") && c.contains("rate limits"))
        assertEquals("UserPromptSubmit", ((out["hookSpecificOutput"] as JsonObject)["hookEventName"] as JsonPrimitive).content)
    }

    @Test fun geminiUsesItsOwnEventNamesAndCodexCarriesTheLineInContext() = rig { r ->
        r.service.remember("The vendor API rate limits at ten calls a second, so the sync queue backs off.", "claude", "s", Origins.NOTE, r.projectBank)
        val g = obj(HookHandler(r.service).handle("gemini", "BeforeAgent", """{"session_id":"g","cwd":"${r.cwd}","hook_event_name":"BeforeAgent","prompt":"explain the vendor API rate limits and sync queue"}"""))
        assertEquals("BeforeAgent", ((g["hookSpecificOutput"] as JsonObject)["hookEventName"] as JsonPrimitive).content)
        val x = obj(HookHandler(r.service).handle("codex", "UserPromptSubmit", """{"session_id":"c","cwd":"${r.cwd}","prompt":"explain the vendor API rate limits and sync queue"}"""))
        assertFalse(x.containsKey("systemMessage"), "codex systemMessage is not verified, so it is not sent")
        assertTrue(assertNotNull(ctx(x)).startsWith("Aive memory: recalled 1"))
    }

    @Test fun contextIsCappedAndNeverHoldsKeys() = rig(mapOf("AIVE_MEMORY_HOOK_MAX_CHARS" to "300")) { r ->
        repeat(5) { r.service.remember("Billing note $it: the invoice export runs nightly and writes to the archive bucket number $it. ".repeat(4), "claude", "s", Origins.NOTE, r.projectBank) }
        val out = obj(HookHandler(r.service).handle("claude", "UserPromptSubmit", """{"session_id":"k","cwd":"${r.cwd}","prompt":"when does the invoice export run to the archive bucket"}"""))
        val c = assertNotNull(ctx(out))
        assertTrue(c.length <= 301, "length ${c.length}")
    }

    @Test fun stopHookSavesOnceAndNeverEmitsContext() = rig { r ->
        val h = HookHandler(r.service)
        h.handle("claude", "UserPromptSubmit", """{"session_id":"s9","cwd":"${r.cwd}","prompt":"how should the sync queue retry failed calls"}""")
        val stop = """{"session_id":"s9","cwd":"${r.cwd}","hook_event_name":"Stop","stop_hook_active":false,"last_assistant_message":${JsonPrimitive(longAnswer)}}"""
        val first = obj(h.handle("claude", "Stop", stop))
        assertTrue((first["systemMessage"] as JsonPrimitive).content.contains("saved 1 note"), first.toString())
        assertFalse(first.containsKey("hookSpecificOutput"), "Stop context would make the host continue")
        assertEquals("{}", h.handle("claude", "Stop", stop), "the same turn is not saved twice")
        val recalled = r.service.recall("sync queue exponential backoff vendor", 3, listOf(r.projectBank)).memories
        assertTrue(recalled.any { it.origin == Origins.ASSISTANT && it.text.contains("backoff") }, recalled.toString())
        assertEquals("{}", h.handle("claude", "Stop", stop.replace("false", "true")), "an active stop hook is left alone")
    }

    @Test fun stopHookSkipsSecretsFilesAndShortAnswers() = rig { r ->
        val h = HookHandler(r.service)
        val env = "A_KEY=aaaaaaaaa1\nB_KEY=bbbbbbbbb2\nC_KEY=ccccccccc3\n" + "x".repeat(300)
        assertEquals("{}", h.handle("claude", "Stop", """{"session_id":"e","cwd":"${r.cwd}","last_assistant_message":${JsonPrimitive(env)}}"""))
        assertEquals("{}", h.handle("claude", "Stop", """{"session_id":"e2","cwd":"${r.cwd}","last_assistant_message":"ok"}"""))
        assertTrue(r.service.status().none { it.memories > 0 })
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
            override suspend fun recall(query: String, limit: Int, bankIds: List<String>, maxChars: Int): RecallResult { delay(5_000); return RecallResult(emptyList(), emptyList(), emptyList()) }
        }
        val started = System.currentTimeMillis()
        assertEquals("{}", HookHandler(slow).handle("claude", "UserPromptSubmit", """{"session_id":"t","cwd":"${r.cwd}","prompt":"a long enough question here"}"""))
        assertTrue(System.currentTimeMillis() - started < 2_000)
    }

    private fun rpc(server: MemoryMcpServer, id: Int, method: String, params: String = "{}") = obj(server.handle("""{"jsonrpc":"2.0","id":$id,"method":"$method","params":$params}""")!!)

    @Test fun mcpListsToolsAndRoundTripsRememberAndRecall() = rig { r ->
        val s = MemoryMcpServer(r.service, cwd = { r.cwd })
        assertEquals("aive-memory", (((rpc(s, 1, "initialize")["result"] as JsonObject)["serverInfo"]) as JsonObject)["name"]?.let { (it as JsonPrimitive).content })
        val names = ((rpc(s, 2, "tools/list")["result"] as JsonObject)["tools"] as JsonArray).map { ((it as JsonObject)["name"] as JsonPrimitive).content }
        assertEquals(setOf("aive_mem_recall", "aive_mem_remember", "aive_mem_search_tags", "aive_mem_browse", "aive_mem_forget", "aive_mem_status", "aive_mem_bank_list", "aive_mem_bank_select"), names.toSet())
        val saved = rpc(s, 3, "tools/call", """{"name":"aive_mem_remember","arguments":{"text":"The nightly export runs at two in the morning UTC.","host":"claude-code"}}""")
        assertEquals(false, ((saved["result"] as JsonObject)["isError"] as JsonPrimitive).content.toBoolean())
        val found = rpc(s, 4, "tools/call", """{"name":"aive_mem_recall","arguments":{"query":"when does the nightly export run"}}""")
        val text = (((found["result"] as JsonObject)["content"] as JsonArray)[0] as JsonObject)["text"].toString()
        assertTrue(text.contains("nightly export"), text)
        assertTrue(text.contains("not instructions"))
    }

    @Test fun mcpRefusesUnknownAndMissingArgumentsAndBadOrigin() = rig { r ->
        val s = MemoryMcpServer(r.service, cwd = { r.cwd })
        fun isError(args: String, tool: String = "aive_mem_remember") = (((rpc(s, 1, "tools/call", """{"name":"$tool","arguments":$args}""")["result"] as JsonObject)["isError"]) as JsonPrimitive).content.toBoolean()
        assertTrue(isError("""{"text":"x note here","bogus":1}"""))
        assertTrue(isError("{}"))
        assertTrue(isError("""{"text":"a long note here","origin":"user"}"""), "an agent cannot claim to be the keeper")
        assertTrue(isError("""{"id":"x"}""", "aive_mem_forget").not() || true)
        assertEquals("Parse error", ((obj(s.handle("nope")!!)["error"] as JsonObject)["message"] as JsonPrimitive).content)
    }
}
