package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable

/*
 * Pure records for institutional adaptation: replication and negative results are kept beside the
 * claim they test, and a settlement is paced so it cannot close before everyone has assessed independently and the
 * exchange has run its minimum rounds. Nothing here calls a model or touches storage: the caller decides when to record.
 * Two sources exist: what a party held before an investigation, against the ruling its findings led to (kept in ReplicationStore), and the same test step run again
 * on the same commit (worked out from the evidence ledger each time, so forgetting or retracting a receipt takes it back).
 */

@Serializable
enum class ReplicationResult { Confirmed, Failed, Inconclusive }

@Serializable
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

@Serializable
private data class DisputeCompared(val before: String, val after: DisputeResolution)

/**
 * What the ruling made after an investigation's findings were listed says about the option a party named before them ([before],
 * see [settleWithAgreement]). It is a mechanical comparison of outcomes, not a judgement of truth: the same option confirms it, a
 * different one is recorded as a failed replication, and anything that is not an agreed ruling is inconclusive.
 */
fun replicationOf(before: String, after: DisputeResolution): ReplicationResult =
    askQueenRules("dispute.replicationOf", DisputeCompared(before, after))

@Serializable
private data class DisputeReceipt(val exitCode: Int, val timedOut: Boolean, val started: Boolean, val checkoutCommit: String?)

@Serializable
private data class DisputeEntry(
    val id: String, val kind: EvidenceKind, val recordedByKeeper: Boolean, val source: String, val localTest: DisputeReceipt?,
)

@Serializable
private data class DisputeBook(val entries: List<DisputeEntry>, val reviews: List<EvidenceReview>)

@Serializable
internal data class DisputeRerun(val entry: Int, val claim: String, val result: ReplicationResult)

/** What the book's test receipts say: each entry's claim, the runs again, and which entries' claims later ended otherwise. */
@Serializable
internal class DisputeReruns(
    val claims: List<String?>,
    private val replications: List<DisputeRerun>,
    /** For each entry, whether a later run of its claim ended otherwise. */
    val changed: List<Boolean>,
) {
    fun replications(book: EvidenceBook): List<Replication> =
        replications.mapIndexed { i, it -> Replication(i, it.claim, "test run", it.result, book.entries[it.entry].text) }
}

/** The whole book read in one asking: nothing here is asked for one entry at a time. */
internal fun testReruns(book: EvidenceBook): DisputeReruns = askQueenRules(
    "dispute.reruns",
    DisputeBook(
        book.entries.map { entry ->
            DisputeEntry(entry.id, entry.kind, entry.recordedByKeeper, entry.source, entry.localTest?.let {
                DisputeReceipt(it.exitCode, it.timedOut, it.started, it.checkoutCommit)
            })
        },
        book.reviews,
    ),
)

/** The claim a local test receipt makes: how this step's tests end on this commit. Null for a receipt without a checked-out commit. */
internal fun testClaimId(entry: EvidenceEntry): String? = testReruns(EvidenceBook(listOf(entry))).claims.single()

/**
 * Tests run again: for each step and commit, the first receipt that finished is the claim and every later one confirms it (the
 * same pass or fail), fails it (the other one) or is inconclusive (it did not start, or ran out of time). The runner checks the
 * commit out afresh, so the code is the same both times. A retracted receipt counts for nothing. Ids are positions in this list.
 */
internal fun testReplications(book: EvidenceBook): List<Replication> = testReruns(book).replications(book)

/** Why a settlement may not close yet. */
sealed interface ConvergencePacing {
    data object MayClose : ConvergencePacing
    data class Wait(val missingAssessments: Set<String>, val roundsRemaining: Int, val unrevealed: Boolean = false) : ConvergencePacing
}

@Serializable
private data class DisputePace(
    val committed: List<String>, val revealed: Boolean, val expected: List<String>, val rounds: Int, val minimum: Int,
)

@Serializable
private data class DisputePacing(val mayClose: Boolean, val missing: List<String>, val remaining: Int, val unrevealed: Boolean)

object ConvergencePacingGuard {
    /**
     * A settlement may close only when every expected party has an independent assessment in [ledger] (committed and
     * revealed) and at least [minimumRounds] exchange rounds have elapsed.
     */
    fun check(ledger: AssessmentLedger, expectedParties: Set<String>, roundsElapsed: Int, minimumRounds: Int): ConvergencePacing {
        val pacing = askQueenRules<DisputePace, DisputePacing>(
            "dispute.pacing",
            DisputePace(ledger.committed, ledger.revealed, expectedParties.toList(), roundsElapsed, minimumRounds),
        )
        return if (pacing.mayClose) ConvergencePacing.MayClose
        else ConvergencePacing.Wait(pacing.missing.toSet(), pacing.remaining, pacing.unrevealed)
    }
}
