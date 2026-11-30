package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.agentui.awaitsKeeperAnswer
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.displayName
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.domain.keeperName
import com.hereliesaz.geministrator.workflow.isHeldForRoleBudget
import com.hereliesaz.geministrator.workflow.isTerminal

/** What one Messages entry waits on the keeper for; [inboxEntries] decides it as the badge's key does. */
internal enum class InboxEntryKind { PlanApproval, TaskApproval, NestedApproval, Escalation, Question, BudgetSpent }

/** One creature waiting on the keeper, as Messages lists it. Only what the run really holds. */
internal data class InboxEntry(
    /** Its read-log key ([inboxItemKeys]); also what the list remembers as selected. */
    val key: String,
    val taskId: String,
    val kind: InboxEntryKind,
    val title: String,
    /** The role it works as, else what does its work. */
    val role: String,
    val attempt: Int,
    val maxAttempts: Int,
)

/** Everything waiting on the keeper in [presentation], in plan order (the badge's own order). */
internal fun inboxEntries(presentation: LiveWorkflowPresentation): List<InboxEntry> {
    val run = presentation.run
    val roles = presentation.roles.associateBy { it.id }
    return presentation.definition.tasks.mapNotNull { task ->
        val taskRun = run.taskRuns[task.id]?.takeIf(::creatureNeedsYou) ?: return@mapNotNull null
        val key = inboxItemKeys(run, task.id.value).firstOrNull() ?: return@mapNotNull null
        val kind = when {
            taskRun.awaitsKeeperAnswer() && taskRun.keeperQuestion != null -> InboxEntryKind.Question
            taskRun.status == TaskRunStatus.AwaitingApproval ->
                if (taskRun.assignedProviderId != null) InboxEntryKind.PlanApproval else InboxEntryKind.TaskApproval
            taskRun.status == TaskRunStatus.Escalated -> InboxEntryKind.Escalation
            taskRun.isHeldForRoleBudget() -> InboxEntryKind.BudgetSpent
            else -> InboxEntryKind.NestedApproval
        }
        val roleId = taskRun.assignedRoleId ?: task.roleId
        InboxEntry(
            key = key,
            taskId = task.id.value,
            kind = kind,
            title = task.name,
            role = roleId?.let { roles[it]?.keeperName() } ?: (taskRun.executor ?: task.effectiveExecutor()).displayName(),
            attempt = taskRun.attempt,
            maxAttempts = task.retryPolicy.maxAttempts,
        )
    }
}
