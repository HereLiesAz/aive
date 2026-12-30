package com.hereliesaz.geministrator.workflow.improvement

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QueenScoreLedgerTest {
    @Test
    fun recordsEarlyAndEndScoresWithBreakdown() {
        val ledger = QueenScoreLedger()
        ledger.record("r1", ScoreArea.Plan, ScoreSignalSource.PlanDecision, points = 3, atEpochMillis = 10L, choiceRef = "plan-1", reason = "Started as written")
        ledger.record("r1", ScoreArea.WorkerChoice, ScoreSignalSource.TaskOutcome, points = 2, atEpochMillis = 20L, choiceRef = "t1", reason = "Passed first try", workerRef = "role:coder")
        ledger.record("r1", ScoreArea.RunEnd, ScoreSignalSource.RunOutcome, points = 5, atEpochMillis = 30L, choiceRef = "r1", reason = "Finished cleanly")

        val breakdown = ledger.breakdownForRun("r1")
        assertEquals(10, breakdown.totalPoints)
        assertEquals(3, breakdown.byArea[ScoreArea.Plan])
        assertEquals(2, breakdown.byArea[ScoreArea.WorkerChoice])
        assertEquals(5, breakdown.byArea[ScoreArea.RunEnd])
        assertTrue(breakdown.formatSummary().contains("Run r1 score: 10"))
    }

    @Test
    fun correctionAppendsWithoutRewritingHistory() {
        val ledger = QueenScoreLedger()
        val first = ledger.record("r1", ScoreArea.WorkerChoice, ScoreSignalSource.TaskOutcome, points = 2, atEpochMillis = 10L, choiceRef = "t1", reason = "Passed")
        val corrected = ledger.correct(first.id, deltaPoints = -3, atEpochMillis = 20L, reason = "Later reverted")

        assertNotNull(corrected)
        assertEquals(first.id, corrected.correctsId)
        assertEquals(2, ledger.entries.size)
        assertEquals(2, ledger.entries.first().points)
        assertEquals(-1, ledger.breakdownForRun("r1").totalPoints)
        assertNull(ledger.correct("missing", deltaPoints = 1, atEpochMillis = 30L, reason = "No target"))
    }

    @Test
    fun choiceOutcomeLedgerRanksBySuccessRateWithNeutralPrior() {
        val ledger = ChoiceOutcomeLedger()
        ledger.record(ChoiceOutcomeRecord("good", "r1", "t1", succeeded = true, atEpochMillis = 10L))
        ledger.record(ChoiceOutcomeRecord("bad", "r1", "t2", succeeded = false, atEpochMillis = 11L))

        assertEquals(1.0, ledger.successRate("good"))
        assertEquals(0.0, ledger.successRate("bad"))
        assertNull(ledger.successRate("unseen"))
        assertEquals(listOf("good", "unseen", "bad"), ledger.rankedCandidates(listOf("bad", "unseen", "good")))
        assertEquals("good", ledger.selectCandidate(listOf("bad", "unseen", "good"), exploreRoll = 0.5))
        assertEquals("unseen", ledger.selectCandidate(listOf("bad", "unseen", "good"), exploreRoll = 0.05))
        assertEquals(null, ledger.selectCandidate(emptyList(), exploreRoll = 0.0))
    }

    @Test
    fun reliabilityRanksOnlyCreaturesWithEnoughClosedResults() {
        fun result(role: String, ok: Boolean, n: Int, retries: Int = 0) =
            ChoiceOutcomeRecord(workerChoiceKey(role, "p"), "r$n", "t", ok, retries, atEpochMillis = n.toLong())
        val ledger = ChoiceOutcomeLedger(
            (1..3).map { result("steady", true, it) } + (4..6).map { result("shaky", it == 4, it, retries = 1) } + result("new", false, 7),
        )
        val ranking = ledger.reliabilityRanking()
        assertEquals(listOf("steady", "shaky"), ranking.map { it.roleId })
        assertEquals(listOf(3 to 3, 1 to 3), ranking.map { it.held to it.results })
        assertEquals("p", ranking.first().providerId)
        assertEquals(3, ranking.last().retries)
    }
}
