package com.hereliesaz.geministrator.queen

/**
 * What the Keeper may read about one persistent specialist identity: observed counts only, bounded, and never a score, a rank or a
 * permission. Pure; built from the stores' own records (no prompt, reply or memory is in any of them).
 */
internal data class SpecialistIdentityRow(
    val id: String,
    /** The Keeper's name when provisioned, else null (an advisory or managed instance has none). */
    val name: String?,
    val roleId: String,
    val answered: Long,
    val failedOrTimedOut: Long,
    val managedSessions: Long,
    /** The most recently seen skill kinds with how many completions and how many were independently verified. */
    val skills: List<SkillLine>,
    /** Other identities this one has written to, by their observed event counts. */
    val relationships: List<RelationLine>,
    val lastSeen: Long,
)

internal data class SkillLine(val kind: String, val completed: Long, val verified: Long)
internal data class RelationLine(val to: String, val accepted: Long, val rejected: Long, val uncertain: Long, val acknowledged: Long)

private const val MAX_SKILLS_SHOWN = 5
private const val MAX_RELATIONS_SHOWN = 5

/** One row per identity (profiles, plus provisioned names that have no profile yet), most recently seen first. */
internal fun specialistIdentityRows(
    profiles: List<SpecialistProfile>,
    skills: List<SpecialistSkill>,
    relationships: List<SpecialistRelationship>,
    provisioned: List<ProvisionedIdentity>,
): List<SpecialistIdentityRow> {
    val names = provisioned.associate { it.id to it.name }
    val known = profiles.map { it.id }.toSet()
    val profileRows = profiles.map { p ->
        SpecialistIdentityRow(
            id = p.id, name = names[p.id], roleId = p.roleId, answered = p.answered,
            failedOrTimedOut = sat(p.failed, p.timedOut), managedSessions = p.managedSessions,
            skills = skillsOf(p.id, skills), relationships = relationsOf(p.id, relationships), lastSeen = p.lastSeen,
        )
    }
    val provisionedOnly = provisioned.filter { it.id !in known }.map { i ->
        SpecialistIdentityRow(i.id, i.name, i.roleId, 0, 0, 0, skillsOf(i.id, skills), relationsOf(i.id, relationships), i.updated)
    }
    return (profileRows + provisionedOnly).sortedByDescending { it.lastSeen }
}

private fun sat(a: Long, b: Long): Long = if (Long.MAX_VALUE - a < b) Long.MAX_VALUE else a + b

private fun skillsOf(id: String, skills: List<SpecialistSkill>) =
    skills.filter { it.specialist == id }.sortedByDescending { it.lastSeen }.take(MAX_SKILLS_SHOWN)
        .map { SkillLine(it.kind, it.completed, it.verified) }

private fun relationsOf(id: String, relationships: List<SpecialistRelationship>) =
    relationships.filter { it.from == id }.sortedByDescending { it.lastSeen }.take(MAX_RELATIONS_SHOWN)
        .map { RelationLine(it.to, it.accepted, it.rejected, it.uncertain, it.acknowledged) }
