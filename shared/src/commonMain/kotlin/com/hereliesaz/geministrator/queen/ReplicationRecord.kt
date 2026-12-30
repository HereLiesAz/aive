package com.hereliesaz.geministrator.queen

/*
 * Pure records for institutional adaptation (docs/roadmap.md): replication and negative results are kept beside the
 * claim they test, and a settlement is paced so it cannot close before everyone has assessed independently and the
 * exchange has run its minimum rounds. Nothing here calls a model or touches storage: the caller decides when to record.
 * Two sources exist: what a party held before an investigation, against the ruling its findings led to (kept in ReplicationStore), and the same test step run again
 * on the same commit (worked out from the evidence ledger each time, so forgetting or retracting a receipt takes it back).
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
 * What the ruling made after an investigation's findings were listed says about the option a party named before them ([before],
 * see [settleWithAgreement]). It is a mechanical comparison of outcomes, not a judgement of truth: the same option confirms it, a
 * different one is recorded as a failed replication, and anything that is not an agreed ruling is inconclusive.
 */
fun replicationOf(before: String, after: DisputeResolution): ReplicationResult {
    val ruled = (after as? DisputeResolution.Agreed)?.outcome as? DisputeOutcome.Ruled ?: return ReplicationResult.Inconclusive
    return if (ruled.optionId == before) ReplicationResult.Confirmed else ReplicationResult.Failed
}

/** The claim a local test receipt makes: how this step's tests end on this commit. Null for a receipt without a checked-out commit. */
internal fun testClaimId(entry: EvidenceEntry): String? {
    val commit = entry.localTest?.checkoutCommit ?: return null
    if (entry.kind != EvidenceKind.Observation || entry.recordedByKeeper) return null
    val step = entry.source.substringAfter("| task run ", "").substringBefore(" | ").trim()
    return if (step.isEmpty()) null else "test:$step@${commit.take(12)}"
}

/**
 * Tests run again: for each step and commit, the first receipt that finished is the claim and every later one confirms it (the
 * same pass or fail), fails it (the other one) or is inconclusive (it did not start, or ran out of time). The runner checks the
 * commit out afresh, so the code is the same both times. A retracted receipt counts for nothing. Ids are positions in this list.
 */
internal fun testReplications(book: EvidenceBook): List<Replication> {
    val retracted = book.reviews.filter { it.relation == EvidenceRelation.RetractedByKeeper }.mapTo(hashSetOf()) { it.targetId }
    val first = hashMapOf<String, Boolean>()
    val out = mutableListOf<Replication>()
    for (entry in book.entries) {
        if (entry.id in retracted) continue
        val claim = testClaimId(entry) ?: continue
        val receipt = entry.localTest ?: continue
        val passed = if (receipt.started && !receipt.timedOut) receipt.exitCode == 0 else null
        val before = first[claim]
        if (before == null) {
            if (passed != null) first[claim] = passed
            continue
        }
        val result = when (passed) {
            null -> ReplicationResult.Inconclusive
            before -> ReplicationResult.Confirmed
            else -> ReplicationResult.Failed
        }
        out += Replication(out.size, claim, "test run", result, entry.text)
    }
    return out
}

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
