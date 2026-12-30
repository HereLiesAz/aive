package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import kotlinx.serialization.Serializable

/*
 * Model checkpoints: her model writes new wording for a step that has not started. Only ever a suggestion the keeper accepts
 * (the reword apply path already exists and re-checks everything at the tap). The model sees counts, role names and the
 * keeper-reviewed job text of the open steps, fenced as data; its reply is one closed line format, bounded and stripped, and
 * anything else is dropped. Nothing here is asked for a swarm whose goal came from outside the keeper's own.
 * The checkpoint, the prompt and the reading of the reply are the queen's, in Rust (`aive-queen`, `evidence`).
 */

/** When she looks at the steps still to come. */
@Serializable
enum class WordingCheckpoint {
    /** Half the steps are done and two or more are still open. */
    HalfDone,

    /** One group of steps has just failed a second time, before the keeper taps Retry. */
    SecondFailure,
}

@Serializable
private data class WordingTask(val id: String, val name: String, val objective: String, val roleId: String?)

@Serializable
private data class WordingTaskState(val taskId: String, val status: TaskRunStatus)

/** The swarm's steps in plan order and where each stands. */
@Serializable
private data class WordingPlan(val tasks: List<WordingTask>, val statuses: List<WordingTaskState>)

private fun wordingPlan(definition: WorkflowDefinition, run: WorkflowRun): WordingPlan = WordingPlan(
    definition.tasks.map { WordingTask(it.id.value, it.name, it.objective, it.roleId?.value) },
    run.taskRuns.map { (id, task) -> WordingTaskState(id.value, task.status) },
)

@Serializable
private data class WordingProgress(val plan: WordingPlan, val repeatedFailures: List<Int>)

/** The checkpoint the run is at, or null. Pure: the same state gives the same answer. */
fun wordingCheckpoint(definition: WorkflowDefinition, run: WorkflowRun, signals: List<QueenSignal>): WordingCheckpoint? =
    askQueenRules<WordingProgress, WordingCheckpoint?>("evidence.checkpoint", WordingProgress(wordingPlan(definition, run),
        signals.filterIsInstance<QueenSignal.RepeatedFailure>().map { it.failedAttempts }))

@Serializable
private data class WordingRole(val id: String, val name: String)

@Serializable
private data class WordingPromptRequest(val plan: WordingPlan, val roles: List<WordingRole>, val checkpoint: WordingCheckpoint)

/** The prompt: the swarm in counts, then the open steps' jobs as data. The model is told it judges, never obeys, them. */
fun wordingPrompt(definition: WorkflowDefinition, run: WorkflowRun, roles: Collection<RoleDefinition>, checkpoint: WordingCheckpoint): String =
    askQueenRules("evidence.wordingPrompt", WordingPromptRequest(wordingPlan(definition, run),
        roles.map { WordingRole(it.id.value, it.name) }, checkpoint))

/** One accepted rewording: the step, and the new job as plain bounded text. */
@Serializable
data class Wording(val taskId: String, val text: String)

@Serializable
private data class WordingReply(val plan: WordingPlan, val reply: String)

/**
 * The rewordings in [reply] that stand: a step number that is an open step, new text of a sensible length that differs from
 * the step's job, with no steering words. At most two; one per step; the rest dropped silently.
 */
fun parseWordings(reply: String, definition: WorkflowDefinition, run: WorkflowRun): List<Wording> =
    askQueenRules("evidence.wordings", WordingReply(wordingPlan(definition, run), reply))

@Serializable
private data class WordingOffered(val plan: WordingPlan, val taskIds: List<String>)

@Serializable
private data class WordingOffer(val wording: Int, val number: Int, val name: String)

/** The candidates the rewordings make, for the same pacing and accept rules as any other suggestion. */
internal fun wordingCandidates(definition: WorkflowDefinition, run: WorkflowRun, wordings: List<Wording>): List<QueenCandidate> =
    askQueenRules<WordingOffered, List<WordingOffer>>("evidence.wordingCandidates",
        WordingOffered(wordingPlan(definition, run), wordings.map { it.taskId }))
        .map {
            val w = wordings[it.wording]
            QueenCandidate(
                QueenAction.RewordStep, w.taskId, QueenVoice.SuggestRewordStep,
                listOf(it.number.toString(), it.name),
                outsideFor(definition, run, w.taskId),
                newText = w.text,
            )
        }

/**
 * Asks her model for rewordings at [checkpoint]. A model that cannot be reached, or gives nothing usable, gives none: the
 * run goes on with the wording it has. A cancelled call propagates.
 */
suspend fun generateWordings(
    model: QueenModel,
    definition: WorkflowDefinition,
    run: WorkflowRun,
    roles: Collection<RoleDefinition>,
    checkpoint: WordingCheckpoint,
): List<Wording> {
    val reply = try {
        model.answer(wordingPrompt(definition, run, roles, checkpoint))
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        return emptyList()
    }
    return parseWordings(reply, definition, run)
}
