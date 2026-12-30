package com.hereliesaz.geministrator.workflow.improvement

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScoreValuesTest {
    private var planned = 0

    /** Plans [count] runs and ends each as given; the lines are written as the app writes them, without a journal. */
    private suspend fun QueenScoreStore.runs(count: Int, finished: Boolean, retries: Int = 0) = repeat(count) {
        val runId = "run-${++planned}"
        append { planScoreBatch(it, PlanDecisionScore.StartedAsWritten, 1, runId, planned.toLong()) }
        append { state ->
            val plan = state.scores.single { it.key == planKey(runId) }
            QueenScoreBatch(
                listOf(
                    plan.copy(
                        id = "", key = "run:$runId", area = ScoreArea.RunEnd, signal = ScoreSignalSource.RunOutcome,
                        finished = finished, retries = retries,
                    ),
                ),
            )
        }
    }

    /** The plan of the run after a window, which is when the rule runs. */
    private suspend fun QueenScoreStore.planAgain() {
        val runId = "run-${++planned}"
        append { planScoreBatch(it, PlanDecisionScore.StartedAsWritten, 1, runId, planned.toLong()) }
    }

    @Test
    fun nothingMovesBeforeAWindowOfRunsHasEnded() = runTest {
        val store = InMemoryQueenScoreStore()
        store.runs(TUNING_WINDOW - 1, finished = true)
        store.planAgain()
        assertEquals(emptyList(), store.state().epochs)
    }

    @Test
    fun aMoveIsKeptOnlyWhenTheRunsComeOutBetter() = runTest {
        val store = InMemoryQueenScoreStore()
        store.runs(TUNING_WINDOW, finished = false)
        // The baseline is measured; the first move, one value up by one, takes hold with the next plan.
        store.runs(TUNING_WINDOW, finished = true)
        val trial = store.state().epochs.single()
        assertEquals(mapOf(ScoreValue.PlanStartedAsWritten to 4), trial.sizes)
        assertEquals(4, store.state().scores.last { it.area == ScoreArea.Plan }.points)
        // The first window's lines keep the points they were given.
        assertEquals(3, store.state().scores.first().points)
        // Better runs: the move is accepted and tried once more.
        store.planAgain()
        val accepted = store.state().epochs.last()
        assertEquals(mapOf(ScoreValue.PlanStartedAsWritten to 4), accepted.accepted)
        assertEquals(mapOf(ScoreValue.PlanStartedAsWritten to 5), accepted.sizes)
    }

    @Test
    fun higherScoresWithNoBetterRunsAreUndone() = runTest {
        val store = InMemoryQueenScoreStore()
        store.runs(TUNING_WINDOW * 2, finished = true)
        store.planAgain()
        // The trial scored more points for the same outcomes, which counts for nothing.
        val back = store.state().epochs.last()
        assertEquals(emptyMap(), back.sizes)
        assertNull(back.baseline)
        assertEquals(1, back.cursor)
    }

    @Test
    fun aVerdictChangedLaterUndoesTheMoveItsRunsHadKept() = runTest {
        val store = InMemoryQueenScoreStore()
        store.runs(TUNING_WINDOW, finished = false)
        store.runs(TUNING_WINDOW, finished = true, retries = 2)
        val second = (TUNING_WINDOW + 1..TUNING_WINDOW * 2).map { "run-$it" }
        store.planAgain()
        assertEquals(mapOf(ScoreValue.PlanStartedAsWritten to 4), store.state().epochs.last().accepted)
        // Those that made the move look good are judged poor after all: it no longer beats what came before.
        for (runId in second) store.append { verdictScoreBatch(it, runId, approved = false, atEpochMillis = 100) }
        store.planAgain()
        val corrected = store.state().epochs.last()
        assertEquals(emptyMap(), corrected.accepted)
        assertEquals(emptyMap(), corrected.sizes)
        assertNull(corrected.baseline)
        // Once put right it stays put.
        store.planAgain()
        assertEquals(3, store.state().epochs.size)
    }

    @Test
    fun signsAndBoundsHoldWhateverIsStored() {
        val wild = ScoreValues(ScoreValue.entries.associateWith { -100 })
        val huge = ScoreValues(ScoreValue.entries.associateWith { 100 })
        for (value in ScoreValue.entries) {
            assertEquals(value.sign * ScoreValues.MIN_SIZE, wild[value])
            assertEquals(value.sign * ScoreValues.MAX_SIZE, huge[value])
        }
    }

    @Test
    fun qualityComesFromOutcomesAlone() {
        assertTrue(runQuality(true, 0, true) > runQuality(true, 0, null))
        assertTrue(runQuality(true, 0, null) > runQuality(true, 1, null))
        assertTrue(runQuality(true, 5, null) > runQuality(false, 0, null))
        assertTrue(runQuality(false, 0, null) > runQuality(false, 0, false))
    }

    @Test
    fun valuesSurviveAReload() = runTest {
        val settings = MapSettings()
        val store = SettingsQueenScoreStore(settings)
        store.runs(TUNING_WINDOW, finished = true)
        store.planAgain()
        assertEquals(store.state().epochs, SettingsQueenScoreStore(settings).state().epochs)
        assertEquals(1, SettingsQueenScoreStore(settings).state().epochs.size)
    }
}
