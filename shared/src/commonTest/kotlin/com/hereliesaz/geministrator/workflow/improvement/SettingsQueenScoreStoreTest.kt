package com.hereliesaz.geministrator.workflow.improvement

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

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

    @Test
    fun whoACreatureDescendsFromIsKeptOnceAsItWasAtBirth() = runTest {
        val settings = MapSettings()
        val born = Descent("hatch-r1", listOf("a", "b"), listOf(DescentPair("a", "b", 75, listOf("model:m"))), "r1", 1L)
        SettingsQueenScoreStore(settings).append { QueenScoreBatch(births = listOf(born, born)) }
        SettingsQueenScoreStore(settings).append { QueenScoreBatch(births = listOf(born.copy(pairs = emptyList()))) }
        assertEquals(listOf(born), SettingsQueenScoreStore(settings).state().descent)
    }

    @Test
    fun aResultsConfidenceIsWhatEchoLeavesAndIsKeptOnceForAnEnding() = runTest {
        assertEquals(70, confidenceFromEcho(listOf(2_000, 4_000)))
        assertEquals(100, confidenceFromEcho(listOf(0)))
        assertNull(confidenceFromEcho(emptyList()))
        val settings = MapSettings()
        val kept = ResultConfidence("r1", "Completed", 70, atEpochMillis = 1L)
        SettingsQueenScoreStore(settings).append { QueenScoreBatch(confidence = kept) }
        SettingsQueenScoreStore(settings).append { QueenScoreBatch(confidence = kept.copy(confidence = 10, atEpochMillis = 2L)) }
        val state = SettingsQueenScoreStore(settings).state()
        assertEquals(listOf(kept), state.confidences)
        assertEquals(70, state.confidenceOf("r1"))
        assertNull(state.confidenceOf("r2"))
        // It is no score: the ledger a planner reads is untouched.
        assertEquals(emptyList(), state.scores)
    }
}
