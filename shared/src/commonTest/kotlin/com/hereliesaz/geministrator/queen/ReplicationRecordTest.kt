package com.hereliesaz.geministrator.queen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ReplicationRecordTest {
    @Test
    fun aFailedReplicationIsSurfacedWithTheClaimAndNeverRemoved() {
        val log = ReplicationLog()
        log.record("c1", "ann", ReplicationResult.Confirmed)
        log.record("c1", "bob", ReplicationResult.Failed, "did not reproduce")
        log.record("c2", "ann", ReplicationResult.Inconclusive)
        val view = log.surface("c1", "The cache is safe.")
        assertTrue(view.contains("bob: did not reproduce"))
        assertEquals(listOf(0, 1, 2), log.all.map { it.id })
        assertTrue(log.forClaim("c1").hasFailures)
        assertEquals(1, log.forClaim("c2").inconclusive.size)
        assertEquals("No claim text only.", ReplicationLog().surface("c9", "No claim text only."))
    }

    @Test
    fun aSettlementWaitsForEveryAssessmentAndTheMinimumRounds() {
        val parties = setOf("a", "b")
        val ledger = AssessmentLedger()
        ledger.record("a", "x")
        val early = assertIs<ConvergencePacing.Wait>(ConvergencePacingGuard.check(ledger, parties, 5, 2))
        assertEquals(setOf("b"), early.missingAssessments)
        ledger.record("b", "y")
        val sealedOnly = assertIs<ConvergencePacing.Wait>(ConvergencePacingGuard.check(ledger, parties, 5, 2)) // not yet revealed
        assertTrue(sealedOnly.unrevealed && sealedOnly.missingAssessments.isEmpty())
        ledger.reveal(parties)
        assertEquals(1, assertIs<ConvergencePacing.Wait>(ConvergencePacingGuard.check(ledger, parties, 1, 2)).roundsRemaining)
        assertEquals(ConvergencePacing.MayClose, ConvergencePacingGuard.check(ledger, parties, 2, 2))
    }

    @Test
    fun failedReplicationsSurviveSaveLoadAndAreErasedByClear() = kotlinx.coroutines.test.runTest {
        val store = ReplicationStore(com.hereliesaz.geministrator.persistence.InMemorySettings())
        val log = ReplicationLog()
        log.record("c1", "bob", ReplicationResult.Failed, "did not reproduce")
        log.record("c1", "ann", ReplicationResult.Confirmed)
        store.save(log)
        val loaded = store.load()
        assertEquals(log.all, loaded.all)
        assertTrue(loaded.forClaim("c1").hasFailures)
        store.clear()
        assertTrue(store.load().all.isEmpty())
    }

    private fun agreed(option: String, reason: String) = DisputeResolution.Agreed(
        DisputeOutcome.Ruled(option, reason, byModel = true), Approach(ApproachKind.values().first(), "line", emptyList()),
    )

    @Test
    fun aSecondRulingConfirmsFailsOrIsInconclusiveByTheOptionItPicks() {
        val first = agreed("a", "before")
        assertEquals(ReplicationResult.Confirmed, replicationOf(first, agreed("a", "different words")))
        assertEquals(ReplicationResult.Failed, replicationOf(first, agreed("b", "before")))
        val escalated = DisputeResolution.Escalated(Escalation(EscalationReason.NotAgreed, null, emptyList(), null))
        assertEquals(ReplicationResult.Inconclusive, replicationOf(first, escalated))
        assertEquals(ReplicationResult.Inconclusive, replicationOf(escalated, first))
    }
}
