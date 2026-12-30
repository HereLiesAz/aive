package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.RoleDefinitionId

/** What a task's failure is answered with, as [failureStep] decides it. */
sealed interface FailureDecision {
    data class Retry(val nextAttempt: Int) : FailureDecision
    data object FailWorkflow : FailureDecision
    data object RequireHumanDecision : FailureDecision
    data class Reassign(val roleId: RoleDefinitionId) : FailureDecision
}
