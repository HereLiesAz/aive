package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.isUntrusted
import com.hereliesaz.geministrator.intro.TutorialRouter
import com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

@Serializable
private data class ResidualEscalable(val id: String, val status: TaskRunStatus, val attempt: Int)

@Serializable
private data class ResidualWatched(val tutorial: Boolean, val untrusted: Boolean, val steps: List<ResidualEscalable>)

/**
 * The queen mends a swarm that teaches the app while it runs (the keeper's ruling: she may rebuild, rewrite or redo what does not work,
 * with a different approach, and is not limited to suggesting). A lesson that could not be done waits as an escalation
 * ([com.hereliesaz.geministrator.workflow.OrchestratedWorkflowFactory.teachingEscalation]); here she asks the planner to repair the
 * remainder (completed steps stay as they are) and the run goes on. This is limited to a swarm for a goal to be taught the app, whose
 * steps make text and change nothing outside the app; every other swarm keeps asking the keeper. Each failed attempt is mended once.
 * Which steps she mends, and how many attempts a step gets, are in Rust (`rust/crates/aive-queen`, `residual`).
 * Collects until cancelled.
 */
internal suspend fun ApplicationRuntime.mendTeachingSwarms(planner: OrchestrationAgentRuntime) {
    val handled = mutableSetOf<String>()
    state.collect { current ->
        val live = current as? ApplicationRuntimeState.Live ?: return@collect
        val run = live.presentation.run
        val mendable = askQueenRules<ResidualWatched, List<String>>(
            "residual.toMend",
            ResidualWatched(
                TutorialRouter.isTutorialGoal(run.objective),
                run.objectiveProvenance.isUntrusted(),
                run.taskRuns.map { (id, taskRun) -> ResidualEscalable(id.value, taskRun.status, taskRun.attempt) },
            ),
        )
        for (id in mendable) {
            val taskId = TaskDefinitionId(id)
            val attempt = "${run.id.value}:$id:${run.taskRuns.getValue(taskId).attempt}"
            if (!handled.add(attempt) || !repairsStarted.add(attempt)) continue
            try {
                repairFailureEscalation(taskId, planner, note = "The queen rebuilt the plan herself (a swarm that teaches the app)")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // Left escalated: the keeper's own Retry and repair are still there.
                appLog("Mending", "A step could not be repaired: ${failure::class.simpleName}: ${failure.message}".take(300))
            }
        }
    }
}
