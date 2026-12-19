package com.hereliesaz.geministrator.memoryserver

import com.hereliesaz.geministrator.mcpbridge.ControlReply
import com.hereliesaz.geministrator.mcpbridge.ControlTransport
import com.hereliesaz.geministrator.memory.MemoryBankRequest
import com.hereliesaz.geministrator.memory.MemoryBankScope
import com.hereliesaz.geministrator.memory.MemorySourceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Regression tests for the review of the memory plugin: locking, live switches, secrets in prompts, trust, export, gating, app timeouts. */
class ReviewFixesTest {
    private fun <T> rig(env: Map<String, String> = emptyMap(), block: suspend (Rig) -> T): T {
        val r = Rig(env)
        try { return runBlocking { block(r) } } finally { r.close() }
    }

    @Test fun twoProcessesOnOneBankDoNotLoseNotes() = rig { r ->
        // Two separate services (as two host processes would be) on the same files, saving and forgetting at once.
        val other = MemoryService(MemoryConfig(r.home, emptyMap(), emptyMap()))
        val results = kotlinx.coroutines.coroutineScope { (1..6).map { i ->
            async(Dispatchers.IO) {
                val svc = if (i % 2 == 0) r.service else other
                svc.remember("Concurrent note number $i about the harbour crane schedule and tide table $i.", "claude", "s$i", Origins.NOTE, r.projectBank).saved
            }
        }.awaitAll() }
        assertTrue(results.all { it })
        val episodes = r.service.banks.use(r.projectBank, create = false) { it.store.read().episodes.size }
        assertEquals(6, episodes)
    }

    @Test fun aSwitchMadeByAnotherProcessStopsARunningService() = rig { r ->
        assertTrue(r.service.remember("A note kept before the switch, about gravel paths.", "claude", "s", Origins.NOTE, r.projectBank).saved)
        MemoryConfig.load(emptyMap(), r.home).set("enabled", "off")
        assertFalse(r.service.config.enabled)
        assertFalse(r.service.remember("A note after the switch about gravel paths.", "claude", "s", Origins.NOTE, r.projectBank).saved)
        assertEquals("{}", HookHandler(r.service).handle("claude", "UserPromptSubmit", """{"cwd":"${r.cwd}","prompt":"what about the gravel paths here"}"""))
        MemoryConfig.load(emptyMap(), r.home).set("enabled", "on")
        assertTrue(r.service.config.enabled)
    }

    @Test fun bankSelectionPersists() = rig { r ->
        r.service.update("selected.bank", "global")
        assertEquals("global", r.service.writeBank(r.cwd))
        assertEquals("global", MemoryConfig.load(emptyMap(), r.home).selectedBank())
    }

    @Test fun anEnvFilePromptIsNeverRecalledForNorKeptForTheEndOfTurnNote() = rig { r ->
        val h = HookHandler(r.service)
        val envPrompt = "DB_PASSWORD=hunter2hunter2\nAPI_HOSTNAME=db.internal.example\nSOME_TOKEN_VALUE=abcdefgh1234"
        assertEquals("{}", h.handle("claude", "UserPromptSubmit", """{"session_id":"sec","cwd":"${r.cwd}","prompt":${JsonPrimitive(envPrompt)}}"""))
        val answer = "We looked at the deployment settings and agreed to rotate the credentials on the next release train. " + "More detail here. ".repeat(25)
        h.handle("claude", "Stop", """{"session_id":"sec","cwd":"${r.cwd}","last_assistant_message":${JsonPrimitive(answer)}}""")
        val stored = r.service.banks.use(r.projectBank, create = false) { it.store.read().episodes.joinToString { e -> e.userPrompt + e.chunks.joinToString { c -> c.text } } }.orEmpty()
        assertFalse(stored.contains("hunter2"), "the env-file prompt must not reach a note")
        assertFalse(stored.contains("DB_PASSWORD"))
    }

    @Test fun aMemoryWithAnUnknownSourceIsTreatedAsExternal() = rig { r ->
        r.service.banks.use(r.projectBank) { open ->
            open.layer.queue.enqueueBank(MemoryBankRequest("mystery", "The ferry timetable changed to depart at half past six.", "n", MemorySourceKind.AgentNote, MemoryBankScope(workflowRunId = r.projectBank), 1_000L, 1_000L))
            r.service.banks.drain(open)
        }
        val m = r.service.recall("ferry timetable depart", 3, listOf(r.projectBank)).memories.first()
        assertEquals(Origins.EXTERNAL, m.origin); assertFalse(m.trusted)
    }

    @Test fun exportCarriesTheWholeText() = rig { r ->
        val long = "The archive migration plan: " + "move every ledger table in order and verify the checksums after each copy. ".repeat(20)
        r.service.remember(long, "claude", "s", Origins.NOTE, r.projectBank)
        val exported = r.service.exportPage(r.projectBank, 50, 0)
        assertTrue(exported.any { it.text.length > 600 }, exported.map { it.text.length }.toString())
    }

    @Test fun switchesApplyToEveryOperation() {
        val off = Rig(mapOf("AIVE_MEMORY_APP_BANK" to "on"))
        val bankOff = Rig()
        try {
            runBlocking {
                bankOff.service.remember("Quarry notes: the north face is unstable after rain.", "claude", "s", Origins.NOTE, bankOff.projectBank)
                val before = bankOff.service.browse(bankOff.projectBank, 5, 0).size
                assertTrue(before > 0)
                MemoryConfig.load(emptyMap(), bankOff.home).set("bank.${bankOff.projectBank}", "off")
                assertTrue(bankOff.service.browse(bankOff.projectBank, 5, 0).isEmpty())
                assertTrue(bankOff.service.searchTags(listOf("quarry"), bankOff.projectBank, 5).isEmpty())
                assertTrue(bankOff.service.exportPage(bankOff.projectBank, 5, 0).isEmpty())
                assertFalse(bankOff.service.forget("x", null, bankOff.projectBank, true).applied)
                val master = MemoryService(MemoryConfig(off.home, emptyMap(), mapOf("AIVE_MEMORY" to "off", "AIVE_MEMORY_APP_BANK" to "on")), appBank = { AppBank({ _, _, _ -> ControlReply(200, "{}") }) })
                assertFalse(master.proposeToApp("a note about quarries", "claude", null).saved)
                assertTrue(master.recall("quarry", 3, listOf("global")).memories.isEmpty())
            }
        } finally { off.close(); bankOff.close() }
    }

    private val hanging = ControlTransport { _, _, _ -> Thread.sleep(8_000); ControlReply(200, "{}") }

    @Test fun aDeadAppReturnsWithinTheBudget() = rig(mapOf("AIVE_MEMORY_APP_BANK" to "on")) { r ->
        val bank = AppBank(hanging, timeoutMs = 300)
        val t0 = System.currentTimeMillis()
        val (hits, why) = bank.search("anything", 3)
        assertTrue(hits.isEmpty() && why != null)
        assertTrue(bank.propose("a note", "t", "h").isFailure)
        assertTrue(System.currentTimeMillis() - t0 < 3_000)
        val svc = MemoryService(r.config, r.service.banks, appBank = { AppBank(hanging, timeoutMs = 300) })
        val t1 = System.currentTimeMillis()
        val out = HookHandler(svc).handle("claude", "UserPromptSubmit", """{"session_id":"d","cwd":"${r.cwd}","prompt":"where did we leave the harbour plan"}""")
        assertTrue(System.currentTimeMillis() - t1 < 2_500, out)
        assertTrue(out.startsWith("{"))
    }
}
