package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.HabitStrength
import com.hereliesaz.geministrator.memory.procedural.RoleInstructionEvidenceKind
import com.hereliesaz.geministrator.memory.procedural.RoleInstructionProposalState
import com.hereliesaz.geministrator.memory.procedural.RoleInstructionProposalStatus
import com.hereliesaz.geministrator.memory.procedural.RoleObservationKind
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

@Serializable
private data class ImprovementExisting(val id: String, val status: ProposalStatus)

@Serializable
private data class ImprovementObservation(val kind: RoleObservationKind, val detail: String)

@Serializable
private data class ImprovementChange(val line: String, val kind: RoleInstructionEvidenceKind, val evidence: List<ImprovementObservation>)

@Serializable
private data class ImprovementRoleProposal(
    val id: String,
    val roleId: RoleDefinitionId,
    val status: RoleInstructionProposalStatus,
    val changes: List<ImprovementChange>,
    val createdAtEpochMillis: Long,
    val decidedAtEpochMillis: Long?,
)

@Serializable
private data class ImprovementMirrorRoles(
    val existing: List<ImprovementExisting>,
    val proposals: List<ImprovementRoleProposal>,
    val nowEpochMillis: Long,
)

/** What one role-instruction proposal does to the ledger: [drafted] when new or drafted again, else the decision made. */
@Serializable
private data class ImprovementMirrorRow(
    val index: Int,
    val id: String,
    val drafted: ImprovementProposal?,
    val status: ProposalStatus?,
    val decidedAtEpochMillis: Long?,
    val note: String?,
)

@Serializable
private data class ImprovementHabit(
    val bank: String,
    val operation: String,
    val strength: HabitStrength,
    val uses: Int,
    val completedUses: Int,
    val failedUses: Int,
    val lastUsedAtEpochMillis: Long,
)

@Serializable
private data class ImprovementHabits(val offered: List<String>, val habits: List<ImprovementHabit>, val nowEpochMillis: Long)

/**
 * Keeps the one ledger in step with the other two mechanisms that propose (docs/architecture/SELF_IMPROVEMENT.md
 * §3): the role-instruction proposals made from run history, and the habits the swarm formed. Each is
 * mirrored in as an [ImprovementProposal] with its [ImprovementSource], so all three are read and decided in
 * one place, and the loop reads them as evidence. A mirror only copies what the mechanism already decided
 * or proposed: it never decides anything, and the mechanism stays the place that makes its own proposals.
 * Pure.
 */
object ProposalMirrors {
    /** [current] with the role-instruction proposals of [roles] mirrored in, and every mirrored one's status brought up to date. */
    fun roleHistory(current: ImprovementState, roles: RoleInstructionProposalState, nowEpochMillis: Long): ImprovementState {
        val asked = ImprovementMirrorRoles(
            existing = current.proposals.map { ImprovementExisting(it.id, it.status) },
            proposals = roles.proposals.map { p ->
                ImprovementRoleProposal(
                    p.id, p.roleId, p.status,
                    p.changes.map { c -> ImprovementChange(c.line, c.kind, c.evidence.map { ImprovementObservation(it.kind, it.detail) }) },
                    p.createdAtEpochMillis, p.decidedAtEpochMillis,
                )
            },
            nowEpochMillis = nowEpochMillis,
        )
        val byId = current.proposals.associateBy { it.id }.toMutableMap()
        val order = current.proposals.map { it.id }.toMutableList()
        askQueenRules<ImprovementMirrorRoles, List<ImprovementMirrorRow>>("improvement.roleHistory", asked).forEach { row ->
            val drafted = row.drafted
            if (drafted != null) {
                if (row.id !in byId) order += row.id
                byId[row.id] = drafted
            } else {
                val decided = byId.getValue(row.id).copy(status = checkNotNull(row.status), decidedAtEpochMillis = row.decidedAtEpochMillis, note = row.note)
                byId[row.id] = if (decided.status == ProposalStatus.Adopted) {
                    val made = roles.proposals[row.index]
                    decided.copy(appliedBefore = made.baseInstructions, appliedAfter = made.proposedInstructions)
                } else {
                    decided
                }
            }
        }
        return current.copy(proposals = order.mapNotNull { byId[it] })
    }

    /**
     * [current] with each formed habit offered once as a step to add to a hive; one already offered (by any bank, under
     * any id the ledger has used) is never offered again, and one that mostly failed is not offered at all.
     * One habit is one proposal, however many banks (workflows) can see it.
     */
    fun habits(current: ImprovementState, habits: List<Pair<String, FormedHabit>>, nowEpochMillis: Long): ImprovementState {
        val asked = ImprovementHabits(
            offered = current.proposals.filter { it.source == ImprovementSource.Habit }.map { it.target },
            habits = habits.map { (bank, h) ->
                ImprovementHabit(bank, h.operation, h.strength, h.uses, h.completedUses, h.failedUses, h.lastUsedAtEpochMillis)
            },
            nowEpochMillis = nowEpochMillis,
        )
        val added = askQueenRules<ImprovementHabits, List<ImprovementProposal>>("improvement.habits", asked)
        return if (added.isEmpty()) current else current.copy(proposals = current.proposals + added)
    }
}
