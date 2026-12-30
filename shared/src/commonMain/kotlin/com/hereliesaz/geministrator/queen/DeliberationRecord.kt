package com.hereliesaz.geministrator.queen

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Pure records for the remaining parts of the dispute-handling roadmap lines (commit-then-reveal assessments,
 * protected dissent, accountable facilitator rotation). Nothing here calls a model or touches storage; the caller
 * decides when to record and what to do with the result. settleWithAgreement(independentProposals = true) already
 * collects separate assessments; AssessmentLedger is the record that makes the ordering checkable.
 * What each record allows is the queen's, in Rust (`aive-queen`, `dispute`).
 */

@Serializable
private data class DisputeLedgerAsk(
    val committed: List<String>, val revealed: Boolean, val party: String = "", val expected: List<String> = emptyList(),
)

/** Commit-then-reveal: an assessment is sealed when recorded; only a revealed ledger can feed a facilitator proposal. */
class AssessmentLedger {
    private val sealed = linkedMapOf<String, String>()
    var revealed: Boolean = false
        private set

    /** First write wins; a second assessment from the same party, or any after reveal, is refused (false). */
    fun record(partyId: String, assessment: String): Boolean {
        if (!askQueenRules<DisputeLedgerAsk, Boolean>("dispute.ledgerRecord", asked(party = partyId))) return false
        sealed[partyId] = assessment
        return true
    }

    /** Reveal is allowed once, and only when every expected party has committed. Returns the assessments in commit order. */
    fun reveal(expectedParties: Set<String>): Map<String, String>? {
        if (!askQueenRules<DisputeLedgerAsk, Boolean>("dispute.ledgerReveal", asked(expected = expectedParties))) return null
        revealed = true
        return sealed.toMap()
    }

    /** Parties that have not yet committed; the facilitator proposal must wait while this is non-empty. */
    fun missing(expectedParties: Set<String>): Set<String> =
        askQueenRules<DisputeLedgerAsk, List<String>>("dispute.ledgerMissing", asked(expected = expectedParties)).toSet()

    /** Who has committed, never what. */
    private fun asked(party: String = "", expected: Set<String> = emptySet()) =
        DisputeLedgerAsk(sealed.keys.toList(), revealed, party, expected.toList())

    /** The parties that have committed, in commit order. */
    internal val committed: List<String> get() = sealed.keys.toList()

    /** Sealed text is not readable before reveal. */
    fun view(): Map<String, String>? = if (revealed) sealed.toMap() else null
}

@kotlinx.serialization.Serializable
enum class DissentStatus { Open, Withdrawn, Resolved }

@kotlinx.serialization.Serializable
data class Dissent(val id: Int, val partyId: String, val objection: String, val material: Boolean, val status: DissentStatus = DissentStatus.Open)

@Serializable
private sealed interface DisputeDissentAction {
    @Serializable @SerialName("Withdraw")
    data class Withdraw(val byPartyId: String) : DisputeDissentAction

    @Serializable @SerialName("Resolve")
    data class Resolve(val byKeeper: Boolean, val accepted: Boolean) : DisputeDissentAction
}

@Serializable
private data class DisputeDissentChange(val partyId: String, val status: DissentStatus, val action: DisputeDissentAction)

/**
 * Append-only dissent record. Entries are never overwritten or removed; a later consensus step cannot change the text.
 * Only the dissenting party may withdraw, and only the dissenting party's acceptance (or the Keeper) resolves it.
 */
class DissentLog {
    private val entries = mutableListOf<Dissent>()
    val all: List<Dissent> get() = entries.toList()

    /** Rebuild from persisted entries; ids are re-derived from position so they stay valid indexes. */
    internal fun restore(saved: List<Dissent>): DissentLog = also {
        entries.clear()
        saved.forEachIndexed { i, d -> entries += d.copy(id = i) }
    }

    fun file(partyId: String, objection: String, material: Boolean): Dissent {
        val d = Dissent(entries.size, partyId, objection, material)
        entries += d
        return d
    }

    /** Status changes only by the owner party (withdraw) or Keeper (resolve); returns false otherwise. */
    fun withdraw(id: Int, byPartyId: String): Boolean = change(id, DisputeDissentAction.Withdraw(byPartyId))
    fun resolve(id: Int, byKeeper: Boolean, acceptedByDissenter: Boolean = false): Boolean =
        change(id, DisputeDissentAction.Resolve(byKeeper, acceptedByDissenter))

    private fun change(id: Int, action: DisputeDissentAction): Boolean {
        val d = entries.getOrNull(id) ?: return false
        val s = askQueenRules<DisputeDissentChange, DissentStatus?>(
            "dispute.dissentChange", DisputeDissentChange(d.partyId, d.status, action),
        ) ?: return false
        entries[id] = d.copy(status = s)
        return true
    }

    /** Material objections still open: when non-empty, consensus must not close and the Keeper is told. */
    fun unresolvedMaterial(): List<Dissent> =
        askQueenRules<List<Dissent>, List<Int>>("dispute.unresolved", entries).map { entries[it] }
    fun mustEscalateToKeeper(): Boolean = unresolvedMaterial().isNotEmpty()
}

data class RotationDecision(val facilitator: String, val reason: String)

@Serializable
private data class DisputeRotation(val facilitator: String, val reason: String)

@Serializable
private data class DisputeCandidates(val candidates: List<String>, val prior: Map<String, Int>, val excluded: List<String>)

/**
 * Deterministic facilitator rotation: the eligible party who has facilitated least wins; ties go to the earliest in
 * list order. A party that is the subject of the dispute never facilitates it. The reason string is for the log.
 */
fun chooseFacilitator(candidates: List<String>, priorFacilitations: Map<String, Int>, excluded: Set<String> = emptySet()): RotationDecision? =
    askQueenRules<DisputeCandidates, DisputeRotation?>(
        "dispute.facilitator", DisputeCandidates(candidates, priorFacilitations, excluded.toList()),
    )?.let { RotationDecision(it.facilitator, it.reason) }
