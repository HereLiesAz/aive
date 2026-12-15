package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.persistence.InMemorySettings
import com.hereliesaz.geministrator.queen.DisputeResolution
import com.hereliesaz.geministrator.queen.Dispute
import com.hereliesaz.geministrator.queen.DissentStore
import com.hereliesaz.geministrator.queen.Disputant
import com.hereliesaz.geministrator.queen.settleWithAgreement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Acceptance clauses that cross components, run against the real stores on one shared settings object (the "disk"):
 * restart/recovery of mailbox + event ledger + dissent together, concurrent sessions claiming and enqueueing, and
 * protected dissent blocking a settlement after a restart. Single-component clauses (revocation, redaction, caps)
 * have their own tests in PeerMailboxTest and stay there.
 */
class AcceptanceBoundariesTest {
    private val sender = PeerConsultationContext("project", "run", "architect")
    private val recipient = PeerConsultationContext("project", "run", "reviewer")

    @Test
    fun mailboxEventsAndDissentAllSurviveOneRestartTogether() = runBlocking {
        val disk = InMemorySettings()
        var time = 100L
        val mailbox = PeerMailbox(disk) { time }
        val ledger = CognitiveEventLedger(disk)
        val dissents = DissentStore(disk)
        assertTrue(mailbox.enqueue(sender, "provider", "task", PeerConsultationNote("reviewer", "Check evidence")))
        ledger.append(CognitiveEvent(time, CognitiveEventKind.NoteSent, "architect", "reviewer", "n1"))
        val log = com.hereliesaz.geministrator.queen.DissentLog()
        log.file("a", "The rollback path is untested.", material = true)
        dissents.save("case-1", log)

        // Everything is rebuilt from the same disk, as after a process restart.
        time += 1_000
        val mailbox2 = PeerMailbox(disk) { time }
        assertEquals(1, mailbox2.pendingCount(recipient, "provider"))
        assertEquals(listOf("n1"), CognitiveEventLedger(disk).recent().map { it.noteId })
        assertTrue(DissentStore(disk).load("case-1").mustEscalateToKeeper())
        assertEquals("Check evidence", mailbox2.claim(recipient, "provider", "s").single().text)
    }

    @Test
    fun concurrentSessionsClaimEachNoteExactlyOnce() = runBlocking {
        val mailbox = PeerMailbox(InMemorySettings()) { 100L }
        repeat(4) { assertTrue(mailbox.enqueue(sender, "provider", "task", PeerConsultationNote("reviewer", "Note $it"))) }
        val claimed = coroutineScope {
            (1..8).map { n -> async(Dispatchers.Default) { mailbox.claim(recipient, "provider", "session-$n") } }.awaitAll().flatten()
        }
        assertEquals(4, claimed.size)
        assertEquals(4, claimed.map { it.id }.toSet().size)
    }

    @Test
    fun concurrentSendersCannotExceedTheRecipientsPendingCap() = runBlocking {
        val mailbox = PeerMailbox(InMemorySettings()) { 100L }
        val accepted = coroutineScope {
            (1..12).map { n ->
                async(Dispatchers.Default) {
                    mailbox.enqueue(sender.copy(roleId = "sender-$n"), "provider", "task-$n", PeerConsultationNote("reviewer", "Question $n"))
                }
            }.awaitAll()
        }
        assertEquals(PeerMailbox.MAX_PENDING_PER_ROLE, accepted.count { it })
        assertEquals(PeerMailbox.MAX_PENDING_PER_ROLE, mailbox.pendingCount(recipient, "provider"))
    }

    @Test
    fun protectedDissentStillBlocksSettlementAfterARestartAndIsNotSilentlyDropped() = runBlocking {
        val disk = InMemorySettings()
        val log = com.hereliesaz.geministrator.queen.DissentLog()
        log.file("a", "No evidence the cache is warm.", material = true)
        DissentStore(disk).save("case-2", log)
        val restored = DissentStore(disk).load("case-2")
        val dispute = Dispute("Which option?", emptyList(), emptyMap())
        val result = settleWithAgreement(dispute, listOf(Disputant("a", "A"), Disputant("b", "B")), model = null, voices = emptyMap(), dissent = restored)
        val escalated = assertIs<DisputeResolution.Escalated>(result)
        assertEquals("No evidence the cache is warm.", escalated.escalation.objections.single().text)
    }
}
