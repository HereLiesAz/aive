package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.releasedDependencies
import com.hereliesaz.geministrator.events.MindChanged
import com.hereliesaz.geministrator.providers.PromptContextBlock
import com.hereliesaz.geministrator.providers.SITUATION_PROMPT_LABEL
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

@Serializable
private data class SituationWaiting(val name: String, val role: String, val objective: String)

@Serializable
private data class SituationSaid(val by: String?, val step: String, val label: String)

@Serializable
private data class SituationAsk(
    val waiting: List<SituationWaiting>,
    val said: List<SituationSaid>,
    val mayWrite: Boolean?,
    val tools: List<String>?,
    val planApproval: Boolean,
    val outputs: List<String>,
)

/**
 * [task] put as its situation (docs/Procedural-Ecosystem.md, sections 1 and A): what waits on it, what has been said and by
 * whom, what is permitted and the form of the answer. The words are the queen's (`situation.step`); this gathers the facts.
 *
 * What was said is each artifact of each released dependency, in the order the request carries them. A line to a place is told
 * as one that arrived, never whose it was (design section 3). Step names and objectives are left out when the run redacts
 * objectives. The block goes in the prompt context, not the role instructions: those are read for secrets the task names and
 * are the same for every step (memory does not bank them), and this is the step's own and carries other agents' labels.
 */
internal fun stepSituationBlock(
    project: Project,
    definition: WorkflowDefinition,
    run: WorkflowRun,
    task: TaskDefinition,
    role: RoleDefinition,
    allowedTools: List<String>?,
    planApproval: Boolean,
): PromptContextBlock {
    val redaction = definition.payloadRedactionPolicy
    val tasks = definition.tasks.associateBy(TaskDefinition::id)
    val roles = (BuiltInRoles.all + run.roleSnapshot + role).associateBy(RoleDefinition::id)

    fun whoTakes(step: TaskDefinition): String? = when {
        step.executor is TaskExecutor.HumanApproval -> "the user"
        else -> step.roleId?.let { roles[it]?.name ?: it.value }
    }

    fun handedInBy(id: TaskDefinitionId, artifact: ArtifactRef): SituationSaid {
        val step = tasks[id]
        val place = step?.place
        return SituationSaid(
            by = if (place != null) null else step?.let(::whoTakes) ?: "a step with no agent",
            step = if (redaction.redactObjective) "" else place ?: step?.name.orEmpty(),
            label = artifact.label,
        )
    }

    val said = saidTo(definition, run, task).map { (id, artifact) -> handedInBy(id, artifact) }
    val waiting = definition.tasks
        .filter { task.id in definition.releasedDependencies(it) }
        .map { step ->
            SituationWaiting(
                name = if (redaction.redactObjective) "" else step.name,
                role = whoTakes(step).orEmpty(),
                objective = if (redaction.redactObjective) "" else step.objective,
            )
        }
    val content: String = askQueenRules(
        "situation.step",
        SituationAsk(
            waiting = waiting,
            said = said,
            mayWrite = task.providerRepositoryFor(project.repository)
                ?.let { AgentCapability.RepositoryWrite in task.providerCapabilitiesFor(role) },
            tools = allowedTools,
            planApproval = planApproval,
            outputs = task.requiredArtifacts.map { it.name }.sorted(),
        ),
    )
    return PromptContextBlock(
        SITUATION_PROMPT_LABEL,
        content,
        if (said.isEmpty()) ContextProvenance.KeeperWritten else ContextProvenance.AgentArtifact,
    )
}

/** What has been said to [task], in the order its situation numbers it: each artifact of each released dependency. */
private fun saidTo(definition: WorkflowDefinition, run: WorkflowRun, task: TaskDefinition): List<Pair<TaskDefinitionId, ArtifactRef>> =
    definition.releasedDependencies(task).flatMap { id ->
        run.taskRuns[id]?.artifacts.orEmpty()
            .filter { it.kind !in definition.payloadRedactionPolicy.excludedArtifactKinds }
            .map { id to it }
    }

@Serializable
private data class SituationAnswered(val reply: String, val said: Int)

/**
 * What [task]'s [answers] say changed its mind, one event for each thing named. The mark and the numbers are the
 * situation's (`situation.persuaded`); a number nothing was listed under names nothing.
 */
internal fun mindsChanged(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    task: TaskDefinition,
    answers: List<ArtifactRef>,
    nowEpochMillis: Long,
): List<MindChanged> {
    val said = saidTo(definition, run, task)
    if (said.isEmpty()) return emptyList()
    return answers.mapNotNull { it.textContent }
        .flatMap { reply -> askQueenRules<SituationAnswered, List<Int>>("situation.persuaded", SituationAnswered(reply, said.size)) }
        .distinct()
        .mapNotNull { number -> said.getOrNull(number - 1) }
        .map { (by, artifact) -> MindChanged(run.id, task.id, by, artifact.id, nowEpochMillis) }
}
