package com.hereliesaz.geministrator.memoryserver

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** One journal file is consumed once however many processes race for it (plain file mechanics: an atomic claim); a crash leaves a claimable file. No content check is made. */
class JournalConcurrencyTest {
    private fun <T> rig(block: suspend (Rig) -> T): T { val r = Rig(); try { return runBlocking { block(r) } } finally { r.close() } }

    private val answer = "We kept the sync queue in SQLite and retry with backoff because the vendor API rate limits. " + "More. ".repeat(20)

    private suspend fun makeJournal(r: Rig, session: String): Pair<File, Chain> {
        val repo = r.repo("w", "https://github.com/o/a.git")
        val h = HookHandler(r.service)
        h.handle("claude", "UserPromptSubmit", """{"session_id":"$session","cwd":${JsonPrimitive(repo)},"prompt":"how should the sync queue retry failed calls"}""")
        h.handle("claude", "Stop", """{"session_id":"$session","cwd":${JsonPrimitive(repo)},"last_assistant_message":${JsonPrimitive(answer)}}""")
        return File(r.config.journalDir, "$session.jnl") to r.run(session, null, RepoIdentity.of(repo)!!.workflowId)
    }

    private suspend fun episodes(r: Rig, workflow: String) = r.service.banks.use(r.stem(workflow), create = false) { it.store.read().episodes.size } ?: 0

    @Test fun twoProcessesClosingOneJournalFileConsumeItOnce() = rig { r ->
        val (journal, chain) = makeJournal(r, "race1")
        assertTrue(journal.exists())
        val other = MemoryService(MemoryConfig(r.home, emptyMap(), emptyMap()))
        val results = coroutineScope {
            listOf(SessionJournal(r.service), SessionJournal(other), SessionJournal(r.service), SessionJournal(other)).map { j -> async(Dispatchers.IO) { j.close("race1") } }.awaitAll()
        }
        assertEquals(1, results.count { it }, "exactly one claimant banks it: $results")
        assertEquals(1, episodes(r, chain.run)); assertEquals(1, episodes(r, chain.repository!!))
        assertTrue(r.config.journalDir.listFiles().orEmpty().isEmpty(), "nothing left behind")
    }

    @Test fun twoRecoverersOfOneStaleJournalFileConsumeItOnce() = rig { r ->
        val (journal, chain) = makeJournal(r, "stale1")
        journal.setLastModified(System.currentTimeMillis() - 3 * 3600_000L)
        val other = MemoryService(MemoryConfig(r.home, emptyMap(), emptyMap()))
        coroutineScope { listOf(SessionJournal(r.service), SessionJournal(other)).map { j -> async(Dispatchers.IO) { j.recoverAbandoned(except = "now") } }.awaitAll() }
        assertEquals(1, episodes(r, chain.run)); assertEquals(1, episodes(r, chain.repository!!))
    }

    @Test fun aClaimedFileACrashLeftIsClaimedByOneRecoverer() = rig { r ->
        val (journal, chain) = makeJournal(r, "left1")
        val claimed = File(journal.parentFile, "left1.jnl.claimed-1-1")
        journal.renameTo(claimed)
        claimed.setLastModified(System.currentTimeMillis() - 3600_000L)
        val other = MemoryService(MemoryConfig(r.home, emptyMap(), emptyMap()))
        coroutineScope { listOf(SessionJournal(r.service), SessionJournal(other)).map { j -> async(Dispatchers.IO) { j.recoverAbandoned(except = "now") } }.awaitAll() }
        assertEquals(1, episodes(r, chain.run))
        assertFalse(claimed.exists())
    }
}
