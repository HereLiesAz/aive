package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.queen.DeclaredBasis
import com.hereliesaz.geministrator.queen.EvidenceBook
import com.hereliesaz.geministrator.queen.EvidenceRelation
import com.hereliesaz.geministrator.queen.ProvisionedIdentity
import com.hereliesaz.geministrator.queen.SpecialistProfile
import com.hereliesaz.geministrator.queen.SpecialistRelationship
import com.hereliesaz.geministrator.queen.SpecialistSkill

/*
 * Pure presentation logic for the "Claims between agents" and "Specialists" Settings panels
 * (SettingsAgentPanels.kt): grouping, sorting and counts only. Nothing here judges, scores or verifies.
 */

/** One claim an agent sent to another, with the sender's own label and what points at it. */
internal data class PeerClaimRow(
    val id: String, val sender: String, val basis: DeclaredBasis, val text: String, val refs: List<String>,
    val supportedBy: List<String>, val contradictedBy: List<String>,
)

/** Peer claims newest first. A link's other end is listed by id; the claim itself is never altered by a link. */
internal fun peerClaimRows(book: EvidenceBook): List<PeerClaimRow> {
    val claims = book.entries.filter { it.declaredBasis != null }
    val ids = claims.map { it.id }.toSet()
    fun others(id: String, relation: EvidenceRelation): List<String> = book.reviews
        .filter { it.relation == relation && (it.targetId == id || it.relatedId == id) }
        .mapNotNull { if (it.targetId == id) it.relatedId else it.targetId }
        .filter { it in ids }.distinct()
    return claims.sortedByDescending { it.recordedAt }.map { entry ->
        PeerClaimRow(entry.id, entry.source.removePrefix("Peer claim from ").ifBlank { entry.source },
            requireNotNull(entry.declaredBasis), entry.text, entry.citedRefs,
            others(entry.id, EvidenceRelation.Supports), others(entry.id, EvidenceRelation.Contradicts))
    }
}

/** What is known about one specialist instance, as observed counts. */
internal data class SpecialistRow(
    val id: String, val name: String?, val roleId: String, val answered: Long, val failed: Long,
    val notesSent: Long, val notesReceived: Long, val skills: List<SpecialistSkill>, val lastSeen: Long,
)

/** Provisioned names and observed profiles merged by id, most recently seen first, then by name. */
internal fun specialistRows(
    profiles: List<SpecialistProfile>, provisioned: List<ProvisionedIdentity>,
    relationships: List<SpecialistRelationship>, skills: List<SpecialistSkill>,
): List<SpecialistRow> {
    val named = provisioned.associateBy { it.id }
    val observed = profiles.associateBy { it.id }
    return (named.keys + observed.keys).map { id ->
        val profile = observed[id]
        val identity = named[id]
        SpecialistRow(id, identity?.name, identity?.roleId ?: profile?.roleId.orEmpty(),
            profile?.answered ?: 0, (profile?.failed ?: 0) + (profile?.timedOut ?: 0),
            relationships.filter { it.from == id }.sumOf { it.accepted },
            relationships.filter { it.to == id }.sumOf { it.accepted },
            skills.filter { it.specialist == id }.sortedBy { it.kind },
            maxOf(profile?.lastSeen ?: 0, identity?.updated ?: 0))
    }.sortedWith(compareByDescending<SpecialistRow> { it.lastSeen }.thenBy { it.name ?: it.id })
}

/** A short stable label for an instance without a given name. */
internal fun specialistLabel(row: SpecialistRow): String = row.name ?: row.id.take(8)
