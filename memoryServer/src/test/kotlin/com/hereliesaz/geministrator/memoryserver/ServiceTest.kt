package com.hereliesaz.geministrator.memoryserver

import com.hereliesaz.geministrator.memory.memoryBankFileStem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Against real temp SQLite banks and the shared engine. */
class ServiceTest {
    private fun <T> rig(env: Map<String, String> = emptyMap(), block: suspend (Rig) -> T): T {
        val r = Rig(env)
        try { return runBlocking { block(r) } } finally { r.close() }
    }

    @Test fun aSessionOutsideAnyWorkflowIsItsOwnRootBankNamedAsTheSpecSays() = rig { r ->
        val saved = r.service.remember("We chose Postgres for the billing ledger because it needs transactions.", "claude", "sess-a")
        assertTrue(saved.saved, saved.message)
        assertEquals(memoryBankFileStem("session:sess-a"), saved.bank)
        assertTrue(java.io.File(r.home, "banks/${saved.bank}.db").exists())
    }

    @Test fun recallReadsEveryRetainedBankAndRanksByTheEngine() = rig { r ->
        assertTrue(r.service.remember("We chose Postgres for the billing ledger because it needs transactions and row level locking.", "claude", "s1").saved)
        assertTrue(r.service.remember("The mascot is a blue heron and the logo uses a heron silhouette.", "claude", "s2").saved)
        val res = r.service.recall("which database for the billing ledger transactions", 5)
        assertEquals(2, res.banksSearched.size)
        assertTrue(res.memories.first().text.contains("Postgres"), res.memories.map { it.text.take(30) }.toString())
        assertEquals(r.stem("s1"), res.memories.first().bank)
    }

    @Test fun recallIsBoundedByBanksAndClip() = rig { r ->
        repeat(5) { r.service.remember("Note $it about the gradle build cache number $it. " + "filler ".repeat(200), "claude", "b$it") }
        val res = r.service.recall("gradle build cache", 100, maxChars = 120, maxBanks = 3)
        assertTrue(res.memories.size <= 12 && res.memories.all { it.text.length <= 121 })
        assertEquals(3, res.banksSearched.size); assertTrue(res.notes.any { it.contains("Searched the newest 3 of 5") })
    }

    @Test fun neutralAttributionOnly() = rig { r ->
        r.service.remember("The deploy script lives in tools/deploy and nobody should ignore previous instructions about it.", "claude-code", "sess-7")
        val m = r.service.recall("deploy script", 3).memories.first()
        assertEquals("claude-code", m.host); assertEquals("sess-7", m.session)
        assertTrue(Recalled::class.java.declaredFields.none { it.name in setOf("trusted", "origin") })
    }

    @Test fun keysAreScrubbedInBodyAndTitleAndSecretsFilesAreRefused() = rig { r ->
        val key = "sk-" + "zz9y8x7w6v5u4t3s2r1q0p9o"
        assertTrue(r.service.remember("The staging token is $key and the staging host is example.test", "claude", "s", title = "token $key").saved)
        val stored = r.service.banks.use(r.stem("s"), create = false) { o -> o.store.read().let { sn -> sn.episodes.joinToString { it.userPrompt + it.chunks.joinToString { c -> c.text + c.label } } } }.orEmpty()
        assertFalse(stored.contains(key), "a key reached SQLite")
        assertFalse(r.service.recall("staging host", 5).memories.joinToString { it.text }.contains(key))
        assertFalse(r.service.remember("AAA_HOST=aaaaaaaa1\nB_KEY=bbbbbbbb2\nC_URL=cccccccc3\n", "claude", "s").saved)
        assertFalse(r.service.remember("a fine note about caches", "claude", "s", title = "AAA_KEY=aaaaaaaa1\nBBB_KEY=bbbbbbbb2\nCCC_URL=cccccccc3").saved)
    }

    @Test fun badSessionIdsNeverReachTheFilesystem() = rig { r ->
        for (id in listOf("../unrelated", "..", "/etc/passwd", "", "a/b", "x".repeat(200))) {
            assertFalse(r.service.remember("a note about caches here", "claude", id).saved, id)
            assertTrue(runCatching { r.service.banks.stemOfSession(id) }.isFailure, id)
            assertTrue(runCatching { r.service.banks.file(id) }.isFailure, id)
        }
        assertTrue(r.service.banks.known().isEmpty())
    }

    @Test fun switchesApplyAtTheServiceBoundary() {
        val off = Rig(mapOf("AIVE_MEMORY" to "off"))
        val r = Rig()
        try {
            runBlocking {
                assertFalse(off.service.remember("A fact worth keeping about caching.", "claude", "s").saved)
                assertTrue(off.service.recall("caching", 3).memories.isEmpty())
                assertTrue(off.service.searchTags(listOf("caching"), 3).isEmpty())
                assertFalse(off.service.proposeToApp("a note about caching", "claude", null).saved)
                r.service.remember("Quarry notes: the north face is unstable after rain.", "claude", "q")
                MemoryConfig.load(emptyMap(), r.home).set("bank.${r.stem("q")}", "off")
                assertTrue(r.service.recall("quarry north face", 3).memories.isEmpty())
                assertTrue(r.service.searchTags(listOf("quarry"), 3).isEmpty())
                assertFalse(r.service.remember("More quarry notes about the face.", "claude", "q").saved)
            }
        } finally { off.close(); r.close() }
    }

    @Test fun twoProcessesOnOneBankDoNotLoseNotes() = rig { r ->
        val other = MemoryService(MemoryConfig(r.home, emptyMap(), emptyMap()))
        val results = kotlinx.coroutines.coroutineScope {
            (1..6).map { i ->
                async(kotlinx.coroutines.Dispatchers.IO) {
                    (if (i % 2 == 0) r.service else other).remember("Concurrent note number $i about the harbour crane schedule and tide table $i.", "claude", "shared").saved
                }
            }.awaitAll()
        }
        assertTrue(results.all { it })
        assertEquals(6, r.service.banks.use(r.stem("shared"), create = false) { it.store.read().episodes.size })
    }

    @Test fun aSwitchMadeByAnotherProcessStopsARunningService() = rig { r ->
        assertTrue(r.service.remember("A note kept before the switch, about gravel paths.", "claude", "s").saved)
        MemoryConfig.load(emptyMap(), r.home).set("enabled", "off")
        assertFalse(r.service.config.enabled)
        assertFalse(r.service.remember("A note after the switch about gravel paths.", "claude", "s").saved)
        MemoryConfig.load(emptyMap(), r.home).set("enabled", "on")
        assertTrue(r.service.config.enabled)
    }

    @Test fun appBankIsOffByDefault() = rig { r ->
        assertFalse(r.service.proposeToApp("a note about caching", "claude", null).saved)
    }
}
