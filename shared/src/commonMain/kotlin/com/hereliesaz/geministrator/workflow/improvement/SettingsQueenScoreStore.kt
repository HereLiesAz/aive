package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.hereliesaz.geministrator.persistence.readQuarantining
import com.hereliesaz.geministrator.persistence.refuseIfUnreadable
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Durable snapshot of the Queen's append-only score ledger and the app's choice-outcome ledger
 * (docs/architecture/REWARD_LEARNING.md). Nothing is rewritten or deleted.
 */
@Serializable
data class QueenScoreState(
    val scores: List<QueenScoreEntry> = emptyList(),
    val choices: List<ChoiceOutcomeRecord> = emptyList(),
)

interface QueenScoreStore {
    suspend fun state(): QueenScoreState

    suspend fun recordScore(
        runId: String,
        area: ScoreArea,
        signal: ScoreSignalSource,
        points: Int,
        atEpochMillis: Long,
        choiceRef: String,
        reason: String,
        workerRef: String? = null,
    ): QueenScoreEntry

    suspend fun correctScore(
        originalId: String,
        deltaPoints: Int,
        atEpochMillis: Long,
        reason: String,
    ): QueenScoreEntry?

    suspend fun recordChoice(outcome: ChoiceOutcomeRecord)

    suspend fun breakdownForRun(runId: String): QueenScoreBreakdown =
        QueenScoreLedger(state().scores).breakdownForRun(runId)

    suspend fun overallBreakdown(): QueenScoreBreakdown =
        QueenScoreLedger(state().scores).overallBreakdown()
}

class SettingsQueenScoreStore(
    settings: Settings = Settings(),
    private val key: String = DEFAULT_KEY,
) : QueenScoreStore {
    private val settings: Settings = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override suspend fun state(): QueenScoreState = mutex.withLock { read() }

    override suspend fun recordScore(
        runId: String,
        area: ScoreArea,
        signal: ScoreSignalSource,
        points: Int,
        atEpochMillis: Long,
        choiceRef: String,
        reason: String,
        workerRef: String?,
    ): QueenScoreEntry = mutex.withLock {
        val now = read()
        val ledger = QueenScoreLedger(now.scores)
        val entry = ledger.record(runId, area, signal, points, atEpochMillis, choiceRef, reason, workerRef)
        write(now.copy(scores = ledger.entries))
        entry
    }

    override suspend fun correctScore(
        originalId: String,
        deltaPoints: Int,
        atEpochMillis: Long,
        reason: String,
    ): QueenScoreEntry? = mutex.withLock {
        val now = read()
        val ledger = QueenScoreLedger(now.scores)
        val entry = ledger.correct(originalId, deltaPoints, atEpochMillis, reason) ?: return@withLock null
        write(now.copy(scores = ledger.entries))
        entry
    }

    override suspend fun recordChoice(outcome: ChoiceOutcomeRecord) = mutex.withLock {
        val now = read()
        write(now.copy(choices = now.choices + outcome))
    }

    private fun read(): QueenScoreState =
        settings.readQuarantining(key) { json.decodeFromString(QueenScoreState.serializer(), it) } ?: QueenScoreState()

    private fun write(state: QueenScoreState) {
        settings.refuseIfUnreadable(key) { json.decodeFromString(QueenScoreState.serializer(), it) }
        settings.putString(key, json.encodeToString(QueenScoreState.serializer(), state))
    }

    companion object {
        const val DEFAULT_KEY = "aive.queen-score-ledger.v1"
    }
}

class InMemoryQueenScoreStore : QueenScoreStore {
    private val mutex = Mutex()
    private var current = QueenScoreState()

    override suspend fun state(): QueenScoreState = mutex.withLock { current }

    override suspend fun recordScore(
        runId: String,
        area: ScoreArea,
        signal: ScoreSignalSource,
        points: Int,
        atEpochMillis: Long,
        choiceRef: String,
        reason: String,
        workerRef: String?,
    ): QueenScoreEntry = mutex.withLock {
        val ledger = QueenScoreLedger(current.scores)
        val entry = ledger.record(runId, area, signal, points, atEpochMillis, choiceRef, reason, workerRef)
        current = current.copy(scores = ledger.entries)
        entry
    }

    override suspend fun correctScore(
        originalId: String,
        deltaPoints: Int,
        atEpochMillis: Long,
        reason: String,
    ): QueenScoreEntry? = mutex.withLock {
        val ledger = QueenScoreLedger(current.scores)
        val entry = ledger.correct(originalId, deltaPoints, atEpochMillis, reason) ?: return@withLock null
        current = current.copy(scores = ledger.entries)
        entry
    }

    override suspend fun recordChoice(outcome: ChoiceOutcomeRecord) = mutex.withLock {
        current = current.copy(choices = current.choices + outcome)
    }
}
