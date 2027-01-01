package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.hereliesaz.geministrator.persistence.readQuarantining
import com.hereliesaz.geministrator.persistence.refuseIfUnreadable
import com.hereliesaz.geministrator.queen.askQueenRules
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
    /** How much there was to go on behind each ended swarm's result (ResultConfidence.kt), oldest first. */
    val confidences: List<ResultConfidence> = emptyList(),
    /** Who each creature born in the app descends from (Descent.kt), oldest first. */
    val descent: List<Descent> = emptyList(),
    /** A guest scorer's scorings of ended swarms, oldest first (SwarmReview.kt); added to nothing. */
    val guestReviews: List<SwarmReview> = emptyList(),
    /** The keeper's verdicts on those scorings, oldest first. */
    val guestVerdicts: List<GuestVerdict> = emptyList(),
)

/** What one look at a run adds: the queen's lines (their ids are given by the store) and the app's choice records. */
@Serializable
data class QueenScoreBatch(
    val scores: List<QueenScoreEntry> = emptyList(),
    val choices: List<ChoiceOutcomeRecord> = emptyList(),
    /** New point values, from the tuning rule. */
    val epoch: ScoreValueEpoch? = null,
    /** A swarm's review, owed or completed. */
    val review: SwarmReview? = null,
    /** A result's confidence; one already kept for the same ending of the same swarm is left out. */
    val confidence: ResultConfidence? = null,
    /** Births; a child already kept is left out. */
    val births: List<Descent> = emptyList(),
    /** A guest scorer's completed scoring of a swarm. */
    val guestReview: SwarmReview? = null,
    /** The keeper's verdict on a guest scorer's scoring. */
    val guestVerdict: GuestVerdict? = null,
)

/** A line already stored under a key. */
@Serializable
private data class KeyedLine(val key: String, val id: String)

/** What appending reads of a line of the batch. */
@Serializable
private data class PendingLine(val key: String?, val reason: String, val correctsId: String?)

@Serializable
private data class AppendAsk(
    val held: Int,
    val keyed: List<KeyedLine>,
    val choices: List<ChoiceOutcomeRecord>,
    val scores: List<PendingLine>,
    val newChoices: List<ChoiceOutcomeRecord>,
)

/** A line of the batch that goes in: its place in the batch and what the ledger gives it. */
@Serializable
private data class AddedLine(val from: Int, val id: String, val reason: String, val correctsId: String?)

/** What goes in, by place in the batch. */
@Serializable
private data class Appended(val scores: List<AddedLine>, val choices: List<Int>)

/**
 * [this] with [batch] appended; a line whose key is there already, and a choice record that is, are left out. A correction
 * that names a line by its key (one added in the same batch, which had no id yet) is given that line's id.
 */
private fun QueenScoreState.plus(batch: QueenScoreBatch): QueenScoreState {
    val appended = askQueenRules<AppendAsk, Appended>(
        "scoring.append",
        AppendAsk(
            held = scores.size,
            keyed = scores.mapNotNull { line -> line.key?.let { KeyedLine(it, line.id) } },
            // Only a batch that brings choice records needs the stored ones to compare them with.
            choices = if (batch.choices.isEmpty()) emptyList() else choices,
            scores = batch.scores.map { PendingLine(it.key, it.reason, it.correctsId) },
            newChoices = batch.choices,
        ),
    )
    return QueenScoreState(
        scores = scores + appended.scores.map {
            batch.scores[it.from].copy(id = it.id, reason = it.reason, correctsId = it.correctsId)
        },
        choices = choices + appended.choices.map { batch.choices[it] },
        epochs = epochs + listOfNotNull(batch.epoch),
        reviews = reviews + listOfNotNull(batch.review),
        confidences = confidences + listOfNotNull(batch.confidence)
            .filter { new -> confidences.none { it.runId == new.runId && it.ended == new.ended } },
        descent = descent + batch.births.filter { new -> descent.none { it.child == new.child } }.distinctBy { it.child },
        guestReviews = guestReviews + listOfNotNull(batch.guestReview),
        guestVerdicts = guestVerdicts + listOfNotNull(batch.guestVerdict),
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
