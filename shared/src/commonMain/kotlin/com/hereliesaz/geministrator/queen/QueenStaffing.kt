package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.orchestration.PlanRole
import com.hereliesaz.geministrator.orchestration.planRole
import kotlinx.serialization.Serializable

/** The two creatures the queen creates first: a planner to break the hive into steps and a reviewer to judge the work. */
data class QueenStaff(val planner: RoleDefinition, val reviewer: RoleDefinition)

/** What staffing the queen's two creatures came to: the staff, or what is missing. */
data class QueenStaffing(val staff: QueenStaff?, val missing: List<Missing>)

@Serializable
private data class PlanPairOfRoles(val planner: PlanRole, val reviewer: PlanRole, val orchestrator: PlanRole)

/** Rules a planner and reviewer pair must keep (pure). Neither may do work, and neither may be the queen or the Nanny. */
object PlanningIntegrity {
    /** Why the pair breaks the rules, or empty. */
    fun violations(planner: RoleDefinition, reviewer: RoleDefinition, orchestrator: RoleDefinition): List<String> =
        askQueenRules("plan.violations", PlanPairOfRoles(planner.planRole(), reviewer.planRole(), orchestrator.planRole()))
}

@Serializable
private data class PlanStaffAsk(val roles: List<PlanRole>, val plannerName: String, val reviewerName: String)

/** The two by their places among the roles asked about. */
@Serializable
private data class PlanStaffPlaces(val planner: Int, val reviewer: Int)

@Serializable
private data class PlanStaffAnswer(val staff: PlanStaffPlaces?, val missing: List<Missing>)

/**
 * The queen creates her planner and reviewer from [roles]: the generic Planner when enabled, and the reviewer
 * [com.hereliesaz.geministrator.orchestration.planReviewerRole] picks. A keeper's edited copy of either wins, as roles
 * merge by id. When one is missing or the pair breaks [PlanningIntegrity], there is no staff and [QueenStaffing.missing]
 * says what, and how to fix it.
 */
fun staffQueen(roles: List<RoleDefinition>): QueenStaffing {
    val answer = askQueenRules<PlanStaffAsk, PlanStaffAnswer>(
        "plan.staff",
        PlanStaffAsk(roles.map { it.planRole() }, BuiltInRoles.Planner.name, BuiltInRoles.Reviewer.name),
    )
    return QueenStaffing(answer.staff?.let { QueenStaff(roles[it.planner], roles[it.reviewer]) }, answer.missing)
}
