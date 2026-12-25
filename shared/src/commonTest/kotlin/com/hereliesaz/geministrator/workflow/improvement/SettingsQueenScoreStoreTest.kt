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
    fun aKeyedLineIsAppendedOnceAndSurvivesAReload() = runTest {
        val settings = MapSettings()
        val line = suggestionScoreEntry("p1", "r1", "Rest", "run", taken = true, atEpochMillis = 1L)
        assertEquals(1, SettingsQueenScoreStore(settings).append { QueenScoreBatch(listOf(line)) }.size)
        assertEquals(0, SettingsQueenScoreStore(settings).append { QueenScoreBatch(listOf(line)) }.size)
        assertEquals("qs-1", SettingsQueenScoreStore(settings).state().scores.single().id)
    }
}
