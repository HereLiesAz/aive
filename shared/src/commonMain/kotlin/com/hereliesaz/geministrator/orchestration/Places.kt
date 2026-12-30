package com.hereliesaz.geministrator.orchestration

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.workflow.OPTIONAL_STEP_SKIPPED
import com.hereliesaz.geministrator.workflow.providerCapabilitiesFor

/*
 * Places and lines (docs/Procedural-Ecosystem.md, section C). A place is a name shared by several steps, its lines. Nothing
 * about readiness changes: what waits on a place lists every line as a dependency, so it waits for every line still working.
 * The one new rule is [placeStillCovered]: a lost line does not end the swarm while the place can still be reached.
 */

/** Added to the planner's instruction: how it names a place. */
const val PLACE_INSTRUCTION: String =
    " Where losing one step's result would hurt, several steps may be lines to one place: give each the same place name, " +
        "with the same dependsOn, and have every step that uses them list all of them in dependsOn. Any one line arriving is " +
        "enough. One line is ordinary. A step that changes a repository or needs the user's approval is never a line."

/**
 * [tasks] with their places made sound, for a plan the planner wrote: a step that changes a repository or waits on the user's
 * approval is not a line (lines that write code are not built yet), and a step that waits on one line of a place waits on all
 * of them, unless that would make a circle.
 */
internal fun withPlaces(tasks: List<TaskDefinition>, roles: Map<String, RoleDefinition>): List<TaskDefinition> {
    if (tasks.all { it.place == null }) return tasks
    val byId = tasks.associateByTo(mutableMapOf()) { it.id }
    for (task in tasks) {
        if (task.place == null) continue
        val role = task.roleId?.let { roles[it.value] }
        val writes = role != null && AgentCapability.RepositoryWrite in task.providerCapabilitiesFor(role)
        if (task.place.isBlank() || writes || task.approvalPolicy != ApprovalPolicy.None) byId[task.id] = task.copy(place = null)
    }
    val places = byId.values.filter { it.place != null }.groupBy({ it.place }, { it.id })
    fun waitsOn(from: TaskDefinitionId, target: TaskDefinitionId, seen: MutableSet<TaskDefinitionId> = mutableSetOf()): Boolean =
        byId[from]?.dependsOn.orEmpty().any { it == target || (seen.add(it) && waitsOn(it, target, seen)) }
    for (id in tasks.map { it.id }) {
        for (dependency in byId.getValue(id).dependsOn.toList()) {
            val place = byId[dependency]?.place ?: continue
            if (byId.getValue(id).place == place) continue
            for (line in places.getValue(place)) {
                val task = byId.getValue(id)
                if (line != id && line !in task.dependsOn && !waitsOn(line, id)) byId[id] = task.copy(dependsOn = task.dependsOn + line)
            }
        }
    }
    return tasks.map { byId.getValue(it.id) }
}

/**
 * Whether the swarm may go on without [lost], a line that has failed for good: another line of its place has not been lost,
 * and everything that waits on [lost] also waits on such a line. A line marked Failed whose failure has not been decided yet
 * still counts as working, since every lost line is either set aside here or ends the swarm.
 */
internal fun WorkflowDefinition.placeStillCovered(run: WorkflowRun, lost: TaskDefinition): Boolean {
    val place = lost.place ?: return false
    val live = tasks.filter { line ->
        if (line.id == lost.id || line.place != place) return@filter false
        val state = run.taskRuns[line.id] ?: return@filter false
        when (state.status) {
            TaskRunStatus.Failed -> state.blockingReason?.code != OPTIONAL_STEP_SKIPPED
            TaskRunStatus.Escalated, TaskRunStatus.Cancelled -> false
            else -> true
        }
    }.mapTo(mutableSetOf()) { it.id }
    return live.isNotEmpty() && tasks.filter { lost.id in it.dependsOn }.all { waiting -> waiting.dependsOn.any { it in live } }
}
