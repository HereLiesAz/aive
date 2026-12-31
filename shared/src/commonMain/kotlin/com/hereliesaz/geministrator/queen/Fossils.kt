package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.events.RetryScheduled
import com.hereliesaz.geministrator.events.TaskEscalated
import com.hereliesaz.geministrator.events.TaskFailed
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
 * [condition] is the climate the record shows ("drought"), or null where it shows none.
 */
@Serializable
data class Fossil(val lost: String, val depth: Int, val condition: String? = null)

@Serializable
private data class FossilStep(val id: String, val dependsOn: List<String>, val place: String?, val status: String, val sourceFailed: Boolean)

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

/**
 * The fossils of the real swarms in [persistence], oldest first, with your verdicts from [scores]. Practice is not the wild:
 * training swarms and dispute tests are left out.
 */
suspend fun wildFossils(persistence: WorkflowPersistence, scores: QueenScoreState): List<Fossil> {
    val stored = persistence.projects.all().flatMap { persistence.runs.byProject(it.id) }
        .distinctBy { it.id }
        .sortedBy { it.createdAtEpochMillis }
    val runs = stored.mapNotNull { run ->
        if (run.id.value.startsWith("dispute-test-run-")) return@mapNotNull null
        val definition = persistence.definitionFor(run) ?: return@mapNotNull null
        if (trainingRunInfo(definition) != null) return@mapNotNull null
        val dry = persistence.events.forRun(run.id).mapNotNull { it.sourceFailedStep() }.toSet()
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
                )
            },
        )
    }
    val verdicts = scores.scores.mapNotNull { line -> line.approved?.let { FossilVerdict(line.runId, it) } }
    return askQueenRules("dish.fossils", FossilRecord(runs, verdicts))
}
