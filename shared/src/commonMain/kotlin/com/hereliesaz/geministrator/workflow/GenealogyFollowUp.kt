package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.workflow.improvement.ImprovementKind
import com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal
import com.hereliesaz.geministrator.workflow.improvement.ImprovementSource

private const val STEP_NAME_CHARS = 80

/**
 * What an ended run's provenance checks leave for the next one: one row of the improvement ledger for each step whose several
 * answers shared sources, so the keeper and the self-improvement loop see where agreement counted for less than it looked. It
 * says where to look first and nothing more: no candidate is replaced, no step is stopped and no answer is called wrong. A step
 * of a hive is recorded once, so a dismissed row does not come back. Pure.
 */
fun genealogyCarryForward(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    existing: List<ImprovementProposal>,
    now: Long,
): List<ImprovementProposal> {
    if (run.status != WorkflowRunStatus.Completed && run.status != WorkflowRunStatus.Failed && run.status != WorkflowRunStatus.Cancelled) return emptyList()
    return run.taskRuns.entries.sortedBy { it.key.value }.mapNotNull { (taskId, taskRun) ->
        val report = taskRun.artifacts.lastOrNull { it.kind == ArtifactKind.Verification && it.metadata["source"] == GENEALOGY_GOVERNANCE_SERVICE }
            ?: return@mapNotNull null
        val shared = report.metadata["sharedPairCount"]?.toIntOrNull() ?: 0
        val pairs = report.metadata["comparedPairCount"]?.toIntOrNull() ?: 0
        if (shared == 0) return@mapNotNull null
        // The check is a step of its own; the row is about the step whose answers it compared.
        val check = definition.tasks.firstOrNull { it.id == taskId }
        val target = (check?.executor as? TaskExecutor.ExternalService)?.operation?.takeIf { it.isNotBlank() } ?: taskId.value
        val id = "genealogy:${definition.id.value}:$target"
        if (existing.any { it.id == id }) return@mapNotNull null
        val name = (check?.name ?: target).replace(Regex("\\s+"), " ").trim().take(STEP_NAME_CHARS)
        ImprovementProposal(
            id = id,
            cycleRunId = run.id.value,
            kind = ImprovementKind.Other,
            target = target,
            summary = "The answers compared in \"$name\" were not made separately, so their agreement is weak support. Look at this step first.",
            newText = "",
            expectedEffect = "",
            undo = "",
            meta = false,
            createdAtEpochMillis = now,
            source = ImprovementSource.Genealogy,
            sourceRef = definition.id.value,
            evidence = "$shared of $pairs pairs of answers used the same sources, or one used the other.",
        )
    }
}
