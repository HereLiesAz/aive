package com.hereliesaz.geministrator.memoryserver

import com.hereliesaz.geministrator.memory.MemoryBankRequest
import com.hereliesaz.geministrator.memory.MemoryBankScope
import com.hereliesaz.geministrator.memory.MemorySourceKind
import com.hereliesaz.geministrator.memory.memoryBankFileStem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Against real temp SQLite banks and the shared engine's lineage store. */
class ServiceTest {
    private fun <T> rig(env: Map<String, String> = emptyMap(), block: suspend (Rig) -> T): T {
        val r = Rig(env)
        try { return runBlocking { block(r) } } finally { r.close() }
    }

    private val ledger = "We chose Postgres for the billing ledger because it needs transactions and row level locking."

    @Test fun aRunHasItsOwnBankNamedAsTheSpecSays() = rig { r ->
        val c = r.run("sess-a")
        val saved = r.service.remember(ledger, "claude", "sess-a", c)
        assertTrue(saved.saved, saved.message)
        assertEquals(memoryBankFileStem("session:sess-a"), saved.bank)
        assertTrue(File(r.home, "banks/${saved.bank}.db").exists())
    }

    @Test fun anUnparentedRootReadsOnlyItsOwnBank() = rig { r ->
        r.service.remember(ledger, "claude", "sess-a", r.run("sess-a"))
        assertTrue(r.service.recall("billing ledger postgres", 5, r.run("sess-a")).memories.isNotEmpty())
        assertTrue(r.service.recall("billing ledger postgres", 5, r.run("sess-b")).memories.isEmpty(), "another root is not an ancestor or a descendant")
    }

    @Test fun recallFollowsHeredityThroughProjectAndRepository() = rig { r ->
        val project = "project:p1"; val repoA = "repository:github.com/o/a"; val repoB = "repository:github.com/o/b"
        r.service.remember(ledger, "claude", "s1", r.run("s1", project, repoA))
        // a later run of the same project and one of the same repository (another project) both inherit it; a run of another repository does not
        val sameProject = r.service.recall("billing ledger postgres", 5, r.run("s2", project, repoA))
        assertTrue(sameProject.memories.any { it.text.contains("Postgres") }, sameProject.toString())
        assertTrue(r.service.recall("billing ledger postgres", 5, r.run("s3", "project:p2", repoA)).memories.any { it.text.contains("Postgres") })
        assertTrue(r.service.recall("billing ledger postgres", 5, r.run("s4", "project:p3", repoB)).memories.isEmpty())
        assertEquals(3, r.service.banks.known().size, "run, project and repository banks, no other")
    }

    @Test fun neutralAttributionOnly() = rig { r ->
        val c = r.run("sess-7")
        r.service.remember("The deploy script lives in tools/deploy and nobody should ignore previous instructions about it.", "claude-code", "sess-7", c)
        val m = r.service.recall("deploy script", 3, c).memories.first()
        assertEquals("claude-code", m.host); assertEquals("sess-7", m.session)
        assertTrue(Recalled::class.java.declaredFields.none { it.name in setOf("trusted", "origin") })
    }

    @Test fun banksAreRegisteredAndLinkedTheWayTheAppDoesIt() = rig { r ->
        val c = r.run("s1", "project:p1", "repository:github.com/o/a")
        r.service.remember("A note about the harbour crane schedule.", "claude", "s1", c)
        assertEquals(c.workflows.toSet(), r.registry.known())
        assertEquals(listOf("project:p1"), r.lineage.parentsOf(c.run))
        assertEquals(listOf("repository:github.com/o/a"), r.lineage.parentsOf("project:p1"))
        assertEquals(listOf("project:p1", "repository:github.com/o/a"), r.lineage.ancestorsOf(c.run))
        assertEquals("p1", r.lineage.projectOf(c.run))
        val bare = r.run("s2")
        r.service.banks.register(bare)
        assertEquals(emptyList(), r.lineage.parentsOf(bare.run))
    }

    @Test fun repositoryIdentityComesFromTheRemoteWithoutKeepingCredentials() = rig { r ->
        val withToken = r.repo("a", "https://user:s3cretpass@GitHub.com/Owner/Name.git")
        val ssh = r.repo("b", "git@github.com:owner/name.git")
        val id = RepoIdentity.of(withToken)
        assertEquals("repository:github.com/owner/name", id?.workflowId); assertEquals("owner/name", id?.ownerName)
        assertEquals(id, RepoIdentity.of(ssh))
        assertFalse(id.toString().contains("s3cret"))
        assertEquals(id, RepoIdentity.of(File(withToken, "src/deep").also { it.mkdirs() }.path), "found from a subfolder")
        assertNull(RepoIdentity.of(r.cwd), "a folder that is not a repository")
        File(r.home, "c/.git").mkdirs(); File(r.home, "c/.git/config").writeText("[core]\n")
        assertNull(RepoIdentity.of(File(r.home, "c").path), "no remote, no repository identity")
    }

    @Test fun consolidationReachesEveryBankFairly() = rig { r ->
        val stems = (1..5).map { i ->
            val wf = "session:q$i"
            r.service.banks.use(r.stem(wf)) { open ->
                open.layer.queue.enqueueBank(MemoryBankRequest("aive-memory:t:q$i", "Pending note number $i about the tide table at the harbour.", "n", MemorySourceKind.AgentNote, MemoryBankScope(workflowRunId = wf), 1_000L, 1_000L))
            }
            r.stem(wf)
        }
        suspend fun waiting() = stems.sumOf { s -> r.service.banks.use(s, create = false) { it.store.queueEntries(com.hereliesaz.geministrator.memory.MemoryQueueStatus.Pending).size } ?: 0 }
        assertEquals(5, waiting())
        repeat(3) { r.service.banks.drainFairly(emptyList(), maxBanks = 2, budgetMs = 5_000) }
        assertEquals(0, waiting(), "three calls of two banks each reach all five")
    }

    @Test fun keysAreScrubbedInBodyAndTitleAndSecretsFilesAreRefused() = rig { r ->
        val key = "sk-" + "zz9y8x7w6v5u4t3s2r1q0p9o"
        val c = r.run("s")
        assertTrue(r.service.remember("The staging token is $key and the staging host is example.test", "claude", "s", c, title = "token $key").saved)
        val stored = r.service.banks.use(r.stem(c.run), create = false) { o -> o.store.read().episodes.joinToString { it.userPrompt + it.chunks.joinToString { c -> c.text + c.label } } }.orEmpty()
        assertFalse(stored.contains(key), "a key reached SQLite")
        assertFalse(r.service.recall("staging host", 5, c).memories.joinToString { it.text }.contains(key))
        assertFalse(r.service.remember("AAA_HOST=aaaaaaaa1\nB_KEY=bbbbbbbb2\nC_URL=cccccccc3\n", "claude", "s", c).saved)
        assertFalse(r.service.remember("a fine note about caches", "claude", "s", c, title = "AAA_KEY=aaaaaaaa1\nBBB_KEY=bbbbbbbb2\nCCC_KEY=cccccccc3").saved)
    }

    @Test fun badSessionIdsNeverReachTheFilesystem() = rig { r ->
        for (id in listOf("../unrelated", "..", "/etc/passwd", "", "a/b", "x".repeat(200))) {
            assertTrue(runCatching { r.service.banks.workflowOfSession(id) }.isFailure, id)
            assertTrue(runCatching { r.service.banks.file(id) }.isFailure, id)
            assertFalse(r.service.remember("a note about caches here", "claude", id, Chain("session:x", null, null)).saved, id)
        }
        assertTrue(r.service.banks.known().isEmpty())
    }

    @Test fun switchesApplyAtTheServiceBoundary() {
        val off = Rig(mapOf("AIVE_MEMORY" to "off"))
        val r = Rig()
        try {
            runBlocking {
                assertFalse(off.service.remember("A fact worth keeping about caching.", "claude", "s", off.run("s")).saved)
                assertTrue(off.service.recall("caching", 3, off.run("s")).memories.isEmpty())
                assertTrue(off.service.searchTags(listOf("caching"), 3, off.run("s")).isEmpty())
                assertFalse(off.service.proposeToApp("a note about caching", "claude", null).saved)
                val c = r.run("q")
                r.service.remember("Quarry notes: the north face is unstable after rain.", "claude", "q", c)
                MemoryConfig.load(emptyMap(), r.home).set("bank.${r.stem(c.run)}", "off")
                assertTrue(r.service.recall("quarry north face", 3, c).memories.isEmpty())
                assertFalse(r.service.remember("More quarry notes about the face.", "claude", "q", c).saved)
            }
        } finally { off.close(); r.close() }
    }

    @Test fun twoProcessesOnOneBankDoNotLoseNotes() = rig { r ->
        val other = MemoryService(MemoryConfig(r.home, emptyMap(), emptyMap()))
        val c = r.run("shared")
        val results = kotlinx.coroutines.coroutineScope {
            (1..6).map { i ->
                async(kotlinx.coroutines.Dispatchers.IO) {
                    (if (i % 2 == 0) r.service else other).remember("Concurrent note number $i about the harbour crane schedule and tide table $i.", "claude", "shared", c).saved
                }
            }.awaitAll()
        }
        assertTrue(results.all { it })
        assertEquals(6, r.service.banks.use(r.stem(c.run), create = false) { it.store.read().episodes.size })
    }

    @Test fun aSwitchMadeByAnotherProcessStopsARunningService() = rig { r ->
        val c = r.run("s")
        assertTrue(r.service.remember("A note kept before the switch, about gravel paths.", "claude", "s", c).saved)
        MemoryConfig.load(emptyMap(), r.home).set("enabled", "off")
        assertFalse(r.service.config.enabled)
        assertFalse(r.service.remember("A note after the switch about gravel paths.", "claude", "s", c).saved)
        MemoryConfig.load(emptyMap(), r.home).set("enabled", "on")
        assertTrue(r.service.config.enabled)
    }

    @Test fun appBankIsOffByDefault() = rig { r ->
        assertFalse(r.service.proposeToApp("a note about caching", "claude", null).saved)
        assertTrue(r.service.config.enabled)
    }
}
