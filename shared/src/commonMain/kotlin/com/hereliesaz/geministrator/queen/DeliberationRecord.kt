package com.hereliesaz.geministrator.queen

/*
 * Pure records for the remaining parts of the dispute-handling roadmap lines (commit-then-reveal assessments,
 * protected dissent, accountable facilitator rotation). Nothing here calls a model or touches storage; the caller
 * decides when to record and what to do with the result. settleWithAgreement(independentProposals = true) already
 * collects separate assessments; AssessmentLedger is the record that makes the ordering checkable.
 */

/** Commit-then-reveal: an assessment is sealed when recorded; only a revealed ledger can feed a facilitator proposal. */
class AssessmentLedger {
    private val sealed = linkedMapOf<String, String>()
    var revealed: Boolean = false
        private set

    /** First write wins; a second assessment from the same party, or any after reveal, is refused (false). */
    fun record(partyId: String, assessment: String): Boolean {
        if (revealed || partyId in sealed) return false
        sealed[partyId] = assessment
        return true
    }

    /** Reveal is allowed once, and only when every expected party has committed. Returns the assessments in commit order. */
    fun reveal(expectedParties: Set<String>): Map<String, String>? {
        if (revealed || !sealed.keys.containsAll(expectedParties)) return null
        revealed = true
        return sealed.toMap()
    }

    /** Parties that have not yet committed; the facilitator proposal must wait while this is non-empty. */
    fun missing(expectedParties: Set<String>): Set<String> = expectedParties - sealed.keys

    /** Sealed text is not readable before reveal. */
    fun view(): Map<String, String>? = if (revealed) sealed.toMap() else null
}

@kotlinx.serialization.Serializable
enum class DissentStatus { Open, Withdrawn, Resolved }

@kotlinx.serialization.Serializable
data class Dissent(val id: Int, val partyId: String, val objection: String, val material: Boolean, val status: DissentStatus = DissentStatus.Open)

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
    fun withdraw(id: Int, byPartyId: String): Boolean = change(id) { if (it.partyId == byPartyId) DissentStatus.Withdrawn else null }
    fun resolve(id: Int, byKeeper: Boolean, acceptedByDissenter: Boolean = false): Boolean =
        change(id) { if (byKeeper || acceptedByDissenter) DissentStatus.Resolved else null }

    private fun change(id: Int, next: (Dissent) -> DissentStatus?): Boolean {
        val d = entries.getOrNull(id) ?: return false
        if (d.status != DissentStatus.Open) return false
        val s = next(d) ?: return false
        entries[id] = d.copy(status = s)
        return true
    }

    /** Material objections still open: when non-empty, consensus must not close and the Keeper is told. */
    fun unresolvedMaterial(): List<Dissent> = entries.filter { it.material && it.status == DissentStatus.Open }
    fun mustEscalateToKeeper(): Boolean = unresolvedMaterial().isNotEmpty()
}

data class RotationDecision(val facilitator: String, val reason: String)

/**
 * Deterministic facilitator rotation: the eligible party who has facilitated least wins; ties go to the earliest in
 * list order. A party that is the subject of the dispute never facilitates it. The reason string is for the log.
 */
fun chooseFacilitator(candidates: List<String>, priorFacilitations: Map<String, Int>, excluded: Set<String> = emptySet()): RotationDecision? {
    val eligible = candidates.filter { it !in excluded }
    if (eligible.isEmpty()) return null
    val pick = eligible.minByOrNull { priorFacilitations[it] ?: 0 }!!
    val n = priorFacilitations[pick] ?: 0
    return RotationDecision(pick, "$pick chosen to facilitate: $n prior facilitation(s), fewest among ${eligible.size} eligible; excluded=${excluded.sorted()}")
}
