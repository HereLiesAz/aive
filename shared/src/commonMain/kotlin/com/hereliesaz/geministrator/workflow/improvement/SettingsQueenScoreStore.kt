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
    /** Every change the app made to the point values, oldest first; none yet means the initial values. */
    val epochs: List<ScoreValueEpoch> = emptyList(),
    /** The queen's reviews of ended swarms, owed and completed, oldest first (SwarmReview.kt). */
    val reviews: List<SwarmReview> = emptyList(),
)

/** What one look at a run adds: the queen's lines (their ids are given by the store) and the app's choice records. */
data class QueenScoreBatch(
    val scores: List<QueenScoreEntry> = emptyList(),
    val choices: List<ChoiceOutcomeRecord> = emptyList(),
    /** New point values, from the tuning rule. */
    val epoch: ScoreValueEpoch? = null,
    /** A swarm's review, owed or completed. */
    val review: SwarmReview? = null,
)

/**
 * [this] with [batch] appended; a line whose key is there already, and a choice record that is, are left out. A correction
 * that names a line by its key (one added in the same batch, which had no id yet) is given that line's id.
 */
private fun QueenScoreState.plus(batch: QueenScoreBatch): QueenScoreState {
    val keys = scores.mapNotNullTo(mutableSetOf()) { it.key }
    val fresh = batch.scores.filter { entry -> entry.key?.let(keys::add) ?: true }
    val ids = scores.mapNotNull { line -> line.key?.let { it to line.id } }.toMap().toMutableMap()
    val added = fresh.mapIndexed { index, entry ->
        val id = "qs-${scores.size + index + 1}"
        entry.key?.let { ids[it] = id }
        // A corrected line is always before its correction, so its id is known by now.
        entry.copy(
            id = id,
            reason = entry.reason.take(QueenScoreLedger.MAX_REASON_CHARS),
            correctsId = entry.correctsId?.let { ids[it] ?: it },
        )
    }
    return QueenScoreState(
        scores = scores + added,
        // The same outcome read again is the same record, even if the cost known for it has since grown.
        choices = choices + batch.choices.filterNot { new ->
            choices.any {
                it.runId == new.runId && it.taskId == new.taskId &&
                    it.atEpochMillis == new.atEpochMillis && it.succeeded == new.succeeded && it.withdraws == new.withdraws && it.checked == new.checked &&
                    sameKindOfChoice(it.choiceKey, new.choiceKey)
            }
        },
        epochs = epochs + listOfNotNull(batch.epoch),
        reviews = reviews + listOfNotNull(batch.review),
    )
}

interface QueenScoreStore {
    suspend fun state(): QueenScoreState

    /** Appends what [make] returns, given what is there, in one step. Returns the lines added. */
    suspend fun append(make: (QueenScoreState) -> QueenScoreBatch): List<QueenScoreEntry>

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

    override suspend fun append(make: (QueenScoreState) -> QueenScoreBatch): List<QueenScoreEntry> = mutex.withLock {
        val now = read()
        val next = now.plus(make(now))
        if (next != now) write(next)
        next.scores.drop(now.scores.size)
    }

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

    override suspend fun append(make: (QueenScoreState) -> QueenScoreBatch): List<QueenScoreEntry> = mutex.withLock {
        val before = current
        current = before.plus(make(before))
        current.scores.drop(before.scores.size)
    }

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
