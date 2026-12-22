package com.hereliesaz.geministrator.workflow.improvement

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SettingsQueenScoreStoreTest {
    @Test
    fun persistsScoresCorrectionsAndChoices() = runTest {
        val settings = MapSettings()
        val store = SettingsQueenScoreStore(settings)

        val first = store.recordScore(
            runId = "r1",
            area = ScoreArea.Plan,
            signal = ScoreSignalSource.PlanDecision,
            points = 4,
            atEpochMillis = 100L,
            choiceRef = "plan-1",
            reason = "Started as written",
        )
        val correction = store.correctScore(
            originalId = first.id,
            deltaPoints = -2,
            atEpochMillis = 200L,
            reason = "Later failed review",
        )
        store.recordChoice(ChoiceOutcomeRecord("role:coder|provider:x", "r1", "t1", succeeded = true, atEpochMillis = 300L))

        assertNotNull(correction)

        val reloaded = SettingsQueenScoreStore(settings)
        val breakdown = reloaded.breakdownForRun("r1")
        assertEquals(2, breakdown.entries.size)
        assertEquals(2, breakdown.totalPoints)
        assertEquals(1, reloaded.state().choices.size)
    }

    @Test
    fun policyScoresCleanWorkAboveRescuedWork() = runTest {
        val store = InMemoryQueenScoreStore()
        val cleanTask = QueenScoringPolicy.recordTaskOutcome(store, "r-clean", "t1", "coder", "p1", succeeded = true, attempts = 1, atEpochMillis = 10L)
        val retriedTask = QueenScoringPolicy.recordTaskOutcome(store, "r-retried", "t1", "coder", "p1", succeeded = true, attempts = 3, atEpochMillis = 11L)
        val failedTask = QueenScoringPolicy.recordTaskOutcome(store, "r-failed", "t1", "coder", "p1", succeeded = false, attempts = 2, atEpochMillis = 12L)

        assertEquals(2, cleanTask.points)
        assertEquals(0, retriedTask.points)
        assertEquals(-3, failedTask.points)
        assertEquals(3, store.state().choices.size)

        val cleanEnd = QueenScoringPolicy.recordRunEnd(store, "r-clean", completed = true, totalRetries = 0, keeperApproved = true, atEpochMillis = 20L)
        val rescuedEnd = QueenScoringPolicy.recordRunEnd(store, "r-retried", completed = true, totalRetries = 2, keeperApproved = true, atEpochMillis = 21L)
        assertEquals(9, cleanEnd.points)
        assertEquals(7, rescuedEnd.points)

        val approvedPlea = QueenScoringPolicy.recordAntagonistRuling(store, "r-clean", "takeover:r-clean", approved = true, atEpochMillis = 30L)
        val declinedPlea = QueenScoringPolicy.recordAntagonistRuling(store, "r-retried", "takeover:r-retried", approved = false, atEpochMillis = 31L)
        assertEquals(2, approvedPlea.points)
        assertEquals(-2, declinedPlea.points)
        assertEquals(ScoreArea.AntagonistPlea, approvedPlea.area)
    }
}
