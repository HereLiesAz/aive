package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.events.RetryScheduled
import com.hereliesaz.geministrator.events.RunForked
import com.hereliesaz.geministrator.events.TaskEscalated
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.events.TaskRerunRequested
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.persistence.WorkflowPersistence
import com.hereliesaz.geministrator.workflow.definitionFor
import com.hereliesaz.geministrator.workflow.improvement.QueenScoreState
import kotlinx.serialization.Serializable

/*
 * The return (docs/Procedural-Ecosystem.md, section 3 and stage 7): a real failure comes back as a fossil, its shape without its
 * content, and the generator makes variants of it. What counts and what a shape says is in Rust (`aive-queen`, `dish/fossil.rs`);
 * this reads the record. No fossil is stored: they are worked out from the record each time.
 */

/**
 * One real failure's shape. [lost] is "step", "line" or "result"; [depth] is how many steps rest one on another below it;
 * [condition] is the climate the record shows ("drought" or "season"), or null where it shows none.
 */
@Serializable
data class Fossil(val lost: String, val depth: Int, val condition: String? = null)

@Serializable
private data class FossilStep(
    val id: String, val dependsOn: List<String>, val place: String?, val status: String, val sourceFailed: Boolean, val askChanged: Boolean,
)

@Serializable
private data class FossilRun(val id: String, val status: String, val steps: List<FossilStep>)

@Serializable
private data class FossilVerdict(val runId: String, val approved: Boolean)

@Serializable
private data class FossilRecord(val runs: List<FossilRun>, val verdicts: List<FossilVerdict>)

/** The step a Source of its own failed, when that is what [this] records. */
private fun WorkflowEvent.sourceFailedStep(): TaskDefinitionId? = when (this) {
    is TaskFailed -> taskDefinitionId.takeIf { providerFault }
    is TaskEscalated -> taskDefinitionId.takeIf { providerFault }
    is RetryScheduled -> taskDefinitionId.takeIf { providerFault }
    else -> null
}

/** The steps of [all] that met a changed ask partway, when that is what [this] records: you changed what was asked and ran again. */
private fun WorkflowEvent.askChangedSteps(all: List<TaskDefinitionId>): List<TaskDefinitionId> = when (this) {
    is TaskRerunRequested -> if (editedObjective == null) emptyList() else rerunTaskIds
    is RunForked -> if (objective == null) emptyList() else all
    else -> emptyList()
}

/**
 * The fossils of the real swarms in [records], oldest first, with your verdicts from [scores]. Practice is not the wild:
 * training swarms and dispute tests are left out. A swarm held by more than one record is read from the first that has it.
 */
suspend fun wildFossils(records: List<WorkflowPersistence>, scores: QueenScoreState): List<Fossil> {
    val stored = records
        .flatMap { record -> record.projects.all().flatMap { record.runs.byProject(it.id) }.map { record to it } }
        .distinctBy { it.second.id }
        .sortedBy { it.second.createdAtEpochMillis }
    val runs = stored.mapNotNull { (persistence, run) ->
        if (run.id.value.startsWith("dispute-test-run-")) return@mapNotNull null
        val definition = persistence.definitionFor(run) ?: return@mapNotNull null
        if (trainingRunInfo(definition) != null) return@mapNotNull null
        val events = persistence.events.forRun(run.id)
        val dry = events.mapNotNull { it.sourceFailedStep() }.toSet()
        val changed = events.flatMap { it.askChangedSteps(definition.tasks.map { task -> task.id }) }.toSet()
        FossilRun(
            run.id.value,
            run.status.name,
            definition.tasks.map { task ->
                val state = run.taskRuns[task.id]
                FossilStep(
                    id = task.id.value,
                    dependsOn = task.dependsOn.map { it.value },
                    place = task.place,
                    status = (state?.status ?: TaskRunStatus.Created).name,
                    sourceFailed = task.id in dry || state?.failedProviders?.isNotEmpty() == true,
                    askChanged = task.id in changed,
                )
            },
        )
    }
    val verdicts = scores.scores.mapNotNull { line -> line.approved?.let { FossilVerdict(line.runId, it) } }
    return askQueenRules("dish.fossils", FossilRecord(runs, verdicts))
}
