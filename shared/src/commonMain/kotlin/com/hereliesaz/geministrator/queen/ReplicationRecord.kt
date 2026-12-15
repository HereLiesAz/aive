package com.hereliesaz.geministrator.queen

/*
 * Pure records for institutional adaptation (docs/roadmap.md): replication and negative results are kept beside the
 * claim they test, and a settlement is paced so it cannot close before everyone has assessed independently and the
 * exchange has run its minimum rounds. Nothing here calls a model or touches storage, and nothing is wired into
 * Disputes.kt yet: the caller decides when to record and what to do with the answer.
 */

@kotlinx.serialization.Serializable
enum class ReplicationResult { Confirmed, Failed, Inconclusive }

@kotlinx.serialization.Serializable
data class Replication(val id: Int, val claimId: String, val replicatedBy: String, val result: ReplicationResult, val note: String)

/** What the record says about one claim. A failed replication always appears here: there is no way to leave it out. */
data class ClaimReplications(
    val claimId: String,
    val confirmed: List<Replication>,
    val failed: List<Replication>,
    val inconclusive: List<Replication>,
) {
    val hasFailures: Boolean get() = failed.isNotEmpty()
}

/** Append-only: entries are never changed or removed, and a party's repeat replication of a claim is a new entry, not an overwrite. */
class ReplicationLog {
    private val entries = mutableListOf<Replication>()
    val all: List<Replication> get() = entries.toList()

    /** Rebuild from persisted entries; ids are re-derived from position. */
    internal fun restore(saved: List<Replication>): ReplicationLog = also {
        entries.clear()
        saved.forEachIndexed { i, r -> entries += r.copy(id = i) }
    }

    fun record(claimId: String, replicatedBy: String, result: ReplicationResult, note: String = ""): Replication {
        val entry = Replication(entries.size, claimId, replicatedBy, result, note)
        entries += entry
        return entry
    }

    fun forClaim(claimId: String): ClaimReplications {
        val mine = entries.filter { it.claimId == claimId }
        return ClaimReplications(
            claimId,
            mine.filter { it.result == ReplicationResult.Confirmed },
            mine.filter { it.result == ReplicationResult.Failed },
            mine.filter { it.result == ReplicationResult.Inconclusive },
        )
    }

    /** The claim as it should be shown: its text, then every failed replication, so a failure cannot be silently dropped. */
    fun surface(claimId: String, claimText: String): String = buildString {
        append(claimText)
        val failed = forClaim(claimId).failed
        if (failed.isNotEmpty()) {
            append("\n\nFailed replications (").append(failed.size).append("):")
            failed.forEach { append("\n- ").append(it.replicatedBy).append(if (it.note.isBlank()) "" else ": ${it.note}") }
        }
    }
}

/**
 * What a second ruling, made after an investigation's findings were added as listed facts, says about the first ruling.
 * It is a mechanical comparison of outcomes, not a judgement of truth: the same agreed outcome confirms, a different
 * agreed outcome is recorded as a failed replication of the first ruling, and anything not agreed is inconclusive.
 */
fun replicationOf(first: DisputeResolution, second: DisputeResolution): ReplicationResult {
    val before = (first as? DisputeResolution.Agreed)?.outcome
    val after = (second as? DisputeResolution.Agreed)?.outcome
    return when {
        before == null || after == null -> ReplicationResult.Inconclusive
        sameDecision(before, after) -> ReplicationResult.Confirmed
        else -> ReplicationResult.Failed
    }
}

/** A ruling is the same decision when it picks the same option; the reason text differs between rulings and is not compared. */
private fun sameDecision(a: DisputeOutcome, b: DisputeOutcome): Boolean =
    if (a is DisputeOutcome.Ruled && b is DisputeOutcome.Ruled) a.optionId == b.optionId else a == b

/** Why a settlement may not close yet. */
sealed interface ConvergencePacing {
    data object MayClose : ConvergencePacing
    data class Wait(val missingAssessments: Set<String>, val roundsRemaining: Int, val unrevealed: Boolean = false) : ConvergencePacing
}

object ConvergencePacingGuard {
    /**
     * A settlement may close only when every expected party has an independent assessment in [ledger] (committed and
     * revealed) and at least [minimumRounds] exchange rounds have elapsed.
     */
    fun check(ledger: AssessmentLedger, expectedParties: Set<String>, roundsElapsed: Int, minimumRounds: Int): ConvergencePacing {
        val missing = ledger.missing(expectedParties)
        val remaining = (minimumRounds - roundsElapsed).coerceAtLeast(0)
        val unrevealed = !ledger.revealed
        return if (missing.isEmpty() && !unrevealed && remaining == 0) ConvergencePacing.MayClose
        else ConvergencePacing.Wait(missing, remaining, unrevealed)
    }
}
