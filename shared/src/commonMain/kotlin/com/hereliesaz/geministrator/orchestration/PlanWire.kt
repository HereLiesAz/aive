package com.hereliesaz.geministrator.orchestration

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

/*
 * What her plan rules (`plan.*` in aive-queen) are told of roles and steps, and the numbers of theirs the app reads.
 */

/** A role as the rules read it: no instructions, no prose. */
@Serializable
internal data class PlanRole(val id: String, val enabled: Boolean, val authorities: List<String>, val capabilities: List<String>)

internal fun RoleDefinition.planRole(): PlanRole =
    PlanRole(id.value, enabled, authorities.map { it.name }, capabilitiesRequired.map { it.name })

/** A step as far as its shape goes. */
@Serializable
internal data class PlanShapeStep(
    val roleId: String,
    val templateId: String?,
    val dependsOn: List<String>,
    val requiresHumanApproval: Boolean,
)

internal fun List<OrchestrationPlanStep>.planShape(): List<PlanShapeStep> =
    map { PlanShapeStep(it.roleId, it.templateId, it.dependsOn, it.requiresHumanApproval) }

@Serializable
internal data class PlanRulesLimits(
    val maxPlanSteps: Int,
    val maxGoalClauses: Int,
    val maxVerdictChars: Int,
    val maxResearchFacts: Int,
)

/** The numbers are held with the rules that use them. */
internal val planRulesLimits: PlanRulesLimits by lazy { askQueenRules<List<String>, PlanRulesLimits>("plan.limits", emptyList()) }
