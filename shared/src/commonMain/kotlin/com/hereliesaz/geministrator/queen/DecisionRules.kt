package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.hereliesaz.geministrator.persistence.readQuarantining
import com.hereliesaz.geministrator.persistence.refuseIfUnreadable
import com.hereliesaz.geministrator.workflow.improvement.ImprovementKind
import com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal
import com.hereliesaz.geministrator.workflow.improvement.ImprovementSource
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How one dispute ended under the rounds it was allowed: agreed, or passed to the keeper because the two did not agree. */
@Serializable
data class DisputeEnding(val caseKey: String, val rounds: Int, val agreed: Boolean)

/** The numbers in how the swarm decides that a proposal may change, and the endings they are judged by, oldest first. */
@Serializable
data class DecisionRules(
    /** The most rounds of statement and answer a dispute takes before it goes to the keeper. */
    val disputeRounds: Int = MAX_APPROACH_ROUNDS,
    val endings: List<DisputeEnding> = emptyList(),
) {
    companion object {
        /** The target a proposal names to change [disputeRounds]. */
        const val DISPUTE_ROUNDS = "dispute-rounds"
        val DISPUTE_ROUNDS_RANGE = MAX_APPROACH_ROUNDS..4
    }
}

/** The rules in force on this device. Only an adopted proposal, or taking one back, changes a rule (ImprovementAdoption). */
internal class DecisionRuleStore(settings: Settings) {
    private val store = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()

    private fun read(): DecisionRules {
        val kept = store.readQuarantining(KEY) { Json.decodeFromString(DecisionRules.serializer(), it) } ?: DecisionRules()
        return kept.copy(disputeRounds = kept.disputeRounds.coerceIn(DecisionRules.DISPUTE_ROUNDS_RANGE))
    }

    private fun write(rules: DecisionRules) {
        store.refuseIfUnreadable(KEY) { Json.decodeFromString(DecisionRules.serializer(), it) }
        store.putString(KEY, Json.encodeToString(DecisionRules.serializer(), rules))
    }

    suspend fun rules(): DecisionRules = mutex.withLock { read() }

    /** Sets the rounds; throws when [rounds] is outside the range or the kept rules cannot be read. */
    suspend fun setDisputeRounds(rounds: Int) = mutex.withLock {
        require(rounds in DecisionRules.DISPUTE_ROUNDS_RANGE) { "Dispute rounds must be within ${DecisionRules.DISPUTE_ROUNDS_RANGE}" }
        write(read().copy(disputeRounds = rounds))
    }

    /** Keeps how a dispute ended, and returns the rules with it. */
    suspend fun recordEnding(ending: DisputeEnding): DecisionRules = mutex.withLock {
        val rules = read()
        rules.copy(endings = (rules.endings + ending.copy(caseKey = ending.caseKey.take(128))).takeLast(ENDINGS)).also(::write)
    }

    /** Erases the endings with the other collective records; the rules the keeper adopted stay. */
    suspend fun clearEndings() = mutex.withLock {
        val rules = read()
        if (rules.endings.isNotEmpty()) write(rules.copy(endings = emptyList()))
    }

    private companion object {
        const val KEY = "aive.collective.decision-rules.v1"
        const val ENDINGS = 64
    }
}

/**
 * How a settlement counts as an ending: agreed, or not agreed after the two answered a stated approach. Null when it ended for
 * another reason (no model, no approach, an objection already open), which says nothing about the number of rounds.
 */
internal fun disputeEnding(caseKey: String, rounds: Int, resolution: DisputeResolution): DisputeEnding? = when (resolution) {
    is DisputeResolution.Agreed -> DisputeEnding(caseKey, rounds, agreed = true)
    is DisputeResolution.Escalated ->
        if (
            resolution.escalation.reason == EscalationReason.NotAgreed && resolution.escalation.objections.isNotEmpty() && resolution.escalation.approach != null
        ) DisputeEnding(caseKey, rounds, agreed = false) else null
}

/** Disputes that must have ended without agreement, under one value of the rule, before the record suggests anything. */
private const val MIN_NOT_AGREED = 3

/**
 * What the endings suggest about how disputes are decided: one more round, when at least [MIN_NOT_AGREED] disputes under the
 * rounds in force went to the keeper without agreement and they are at least half of the endings. Null otherwise, at the top of
 * the range, or when that value was proposed before. It changes nothing: the keeper adopts it and can put the old value back. Pure.
 */
fun decisionRuleProposal(rules: DecisionRules, existing: List<ImprovementProposal>, runId: String, now: Long): ImprovementProposal? {
    val rounds = rules.disputeRounds
    val next = rounds + 1
    if (next !in DecisionRules.DISPUTE_ROUNDS_RANGE) return null
    val mine = rules.endings.filter { it.rounds == rounds }
    val notAgreed = mine.count { !it.agreed }
    if (notAgreed < MIN_NOT_AGREED || notAgreed * 2 < mine.size) return null
    val id = "decision:${DecisionRules.DISPUTE_ROUNDS}:$next"
    if (existing.any { it.id == id }) return null
    return ImprovementProposal(
        id = id,
        cycleRunId = runId,
        kind = ImprovementKind.DecisionRule,
        target = DecisionRules.DISPUTE_ROUNDS,
        summary = "Let a dispute run $next rounds before it comes to you, not $rounds.",
        newText = "$next",
        expectedEffect = "Fewer disputes come to you unsettled. A dispute that needs the extra round costs up to three more model calls.",
        undo = "Put it back to $rounds rounds.",
        meta = false,
        createdAtEpochMillis = now,
        source = ImprovementSource.Disputes,
        evidence = "$notAgreed of ${mine.size} disputes ended without agreement after $rounds rounds.",
    )
}
