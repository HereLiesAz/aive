package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition

/**
 * The task list to hand [RunAmend.amend] when an approved plan adds steps to a started run. Pure: every task already in
 * the run is kept exactly as it is (a rebuilt copy of it is never used), and only steps [built] has that the run does not
 * are added, after them, in the plan's order.
 */
object RunPlanAmendment {
    fun tasksFor(definition: WorkflowDefinition, built: WorkflowDefinition): List<TaskDefinition> {
        val existing = definition.tasks.map { it.id }.toSet()
        return definition.tasks + built.tasks.filter { it.id !in existing }
    }
}
