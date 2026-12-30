package com.hereliesaz.geministrator.workflow.refinement

import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun

/**
 * The compiled check of a structured ladder level's document. The engine runs it when the level reports itself done, before the
 * gate reviewer is paid for: a document that is not sound goes back to its author with what is wrong, through the step's own retry
 * policy, like any output a compiled check turns back.
 */
object LadderLevelCheck {
    /** The [com.hereliesaz.geministrator.domain.VerificationPolicy.Deterministic] id a structured level carries. */
    const val VALIDATOR_ID: String = LadderArtifact.SCHEMA

    /** What is wrong with the document [task] produced in [run]; empty when it is sound. The level above is read from the run. */
    fun problems(definition: WorkflowDefinition, run: WorkflowRun, task: TaskDefinition, artifacts: List<ArtifactRef>): List<String> {
        val here = RefinementLadderIds.parse(task.id.value)?.takeIf { it.kind == RefinementLadderIds.Kind.Level }
        val index = here?.index ?: return listOf("Task ${task.id.value} is not a ladder level.")
        val total = definition.tasks.count {
            val other = RefinementLadderIds.parse(it.id.value)
            other?.baseTaskId == here.baseTaskId && other.kind == RefinementLadderIds.Kind.Level
        }
        val text = document(artifacts) ?: return listOf("There is no TaskPlan text to read.")
        val artifact = when (val parsed = LadderArtifactCodec.decode(text)) {
            is LadderParse.Malformed -> return listOf("The answer is not one ${LadderArtifact.SCHEMA} JSON object: ${parsed.reason}.")
            is LadderParse.Parsed -> parsed.artifact
        }
        // A level above that answered in prose has no decisions to cover; then only this document's own shape is checked.
        val coarser = if (index == 1) null else {
            run.taskRuns[TaskDefinitionId(RefinementLadderIds.level(here.baseTaskId, index - 1))]
                ?.let { document(it.artifacts) }
                ?.let { (LadderArtifactCodec.decode(it) as? LadderParse.Parsed)?.artifact }
        }
        return LadderArtifactValidator.validate(artifact, index, total, coarser).map { "$it." }
    }

    /** The newest: a retried level's earlier answer may still be listed before it. */
    private fun document(artifacts: List<ArtifactRef>): String? =
        artifacts.lastOrNull { it.kind == ArtifactKind.TaskPlan && !it.textContent.isNullOrBlank() }?.textContent
}
