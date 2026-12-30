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
    fun aRulingAfterFindingsConfirmsFailsOrIsInconclusiveByTheOptionItPicks() {
        assertEquals(ReplicationResult.Confirmed, replicationOf("a", agreed("a", "different words")))
        assertEquals(ReplicationResult.Failed, replicationOf("a", agreed("b", "before")))
        val escalated = DisputeResolution.Escalated(Escalation(EscalationReason.NotAgreed, null, emptyList(), null))
        assertEquals(ReplicationResult.Inconclusive, replicationOf("a", escalated))
        // An agreement to investigate is not a ruling, so it neither confirms nor fails what was held.
        val asks = DisputeResolution.Agreed(
            DisputeOutcome.Investigate(InvestigationRequest(InvestigationKind.Research, "the cost", emptyList())), Approach(ApproachKind.Research, "line", emptyList()),
        )
        assertEquals(ReplicationResult.Inconclusive, replicationOf("a", asks))
    }

    @Test
    fun anAssessmentNamesAnOptionOnlyOnItsOwnLine() {
        val dispute = Dispute("q", listOf(DisputeOption("a", "do a", safe = true), DisputeOption("b", "do b", safe = true)), mapOf("f1" to "fact"))
        assertEquals("b", assessedOption(dispute, "I would not do a [f1].\nOPTION: b"))
        assertEquals(null, assessedOption(dispute, "I would do a."))
        assertEquals(null, assessedOption(dispute, "OPTION: c"))
    }

    private fun receipt(id: String, step: String, exit: Int, commit: String? = "c".repeat(40), timedOut: Boolean = false) = EvidenceEntry(
        id, "workflow:r", "q", EvidenceKind.Observation, "exit $exit", "Run r | task run $step | artifact $id", 1L,
        localTest = EvidenceLocalTest(exit, timedOut, started = true, checkoutCommit = commit),
    )

    @Test
    fun testsRunAgainOnTheSameCommitConfirmOrFailTheFirstResult() {
        val entries = listOf(
            receipt("1", "t", 0), receipt("2", "t", 0), receipt("3", "t", 1), receipt("4", "t", 0, timedOut = true),
            // Another step, another commit and an unknown commit are other claims, or none.
            receipt("5", "u", 1), receipt("6", "t", 1, commit = "d".repeat(40)), receipt("7", "t", 1, commit = null),
        )
        val found = testReplications(EvidenceBook(entries))
        assertEquals(listOf(ReplicationResult.Confirmed, ReplicationResult.Failed, ReplicationResult.Inconclusive), found.map { it.result })
        assertEquals(setOf("test:t@" + "c".repeat(12)), found.map { it.claimId }.toSet())
        // Taking the odd receipt back takes back what it said.
        val withdrawn = EvidenceReview("r", "3", null, EvidenceRelation.RetractedByKeeper, "wrong machine", 2L)
        assertEquals(listOf(ReplicationResult.Confirmed, ReplicationResult.Inconclusive), testReplications(EvidenceBook(entries, listOf(withdrawn))).map { it.result })
    }
}
