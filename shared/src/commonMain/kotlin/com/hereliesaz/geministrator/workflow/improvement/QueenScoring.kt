package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.events.MindChanged
import com.hereliesaz.geministrator.events.AgentAssigned
import com.hereliesaz.geministrator.events.ProviderResponseRecorded
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.events.ResponseRecordMismatch
import com.hereliesaz.geministrator.events.RetryScheduled
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.TaskEscalated
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.events.TaskRerunRequested
import com.hereliesaz.geministrator.events.TaskStarted
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.events.WorkflowFailed
import com.hereliesaz.geministrator.queen.askQueenRules
import com.hereliesaz.geministrator.workflow.HabitApproval
import com.hereliesaz.geministrator.workflow.hasUnpricedUsage
import com.hereliesaz.geministrator.workflow.knownCostUsd
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable

/*
 * What goes into the score ledger (docs/architecture/REWARD_LEARNING.md) and how the queen is shown it. Every line comes from
 * something an agent cannot write itself: the keeper's taps, the engine's own record of a step, a test or CI step, and
 * reported spend. Lines are only appended; one later proved wrong gets another that names it ([QueenScoreEntry.correctsId]).
 * What each is worth is in ScoreValues.kt; every line records the points it was given and the version of values used.
 * The queen is scored for runs she planned; the app's choice records cover every run. Nothing here ranks, gates or hides
 * anything. The rules are in Rust (`rust/crates/aive-queen`, `scoring`).
 */

/** Ids as they go into a line and so into a prompt: one line, bounded. */
internal fun scoreWord(text: String): String = askQueenRules("scoring.word", text)

/** The key of the plan line that makes a run the queen's. */
internal fun planKey(runId: String): String = askQueenRules("scoring.planKey", runId)

/** How the keeper took a plan. */
@Serializable
internal enum class PlanDecisionScore { StartedAsWritten, Edited, Declined, Unreviewed }

@Serializable
private data class PlanLine(
    val decision: PlanDecisionScore,
    val steps: Int,
    val runId: String,
    val atEpochMillis: Long,
    val sizes: Map<ScoreValue, Int>,
    val version: Int,
)

/** The line for a plan of [steps] steps. A declined plan has no run: its [runId] is one made up by [declinedPlanRunId]. */
internal fun planScoreEntry(
    decision: PlanDecisionScore, steps: Int, runId: String, atEpochMillis: Long,
    values: ScoreValues = ScoreValues(), version: Int = 0,
): QueenScoreEntry = askQueenRules("scoring.plan", PlanLine(decision, steps, runId, atEpochMillis, values.sizes, version))

@Serializable
private data class PlanAsk(
    val state: ScoringState,
    val decision: PlanDecisionScore,
    val steps: Int,
    val runId: String,
    val atEpochMillis: Long,
)

/**
 * A plan's line, after letting the tuning rule move the values on ([nextEpoch]): a plan is where a new set of values takes
 * hold, by when the keeper has had the chance to give a verdict on the run before.
 */
internal fun planScoreBatch(
    state: QueenScoreState, decision: PlanDecisionScore, steps: Int, runId: String, atEpochMillis: Long,
): QueenScoreBatch = askQueenRules("scoring.planBatch", PlanAsk(state.scoring(), decision, steps, runId, atEpochMillis))

/** One verdict of the keeper's as a line records it. */
@Serializable
internal data class RunVerdict(val runId: String, val approved: Boolean)

/** The keeper's verdicts on record, oldest first. */
internal fun QueenScoreState.verdicts(): List<RunVerdict> =
    scores.mapNotNull { line -> line.approved?.let { RunVerdict(line.runId, it) } }

/** The swarms whose latest verdict calls the result poor. */
internal fun QueenScoreState.runsJudgedPoor(): Set<String> =
    askQueenRules<List<RunVerdict>, List<String>>("scoring.judgedPoor", verdicts()).toSet()

@Serializable
private data class VerdictOnAsk(val verdicts: List<RunVerdict>, val runId: String)

/** The keeper's verdict that stands on [runId]: the latest one given, null when there is none. */
internal fun QueenScoreState.verdictOn(runId: String): Boolean? =
    askQueenRules("scoring.verdictOn", VerdictOnAsk(verdicts(), runId))

@Serializable
private data class VerdictAsk(val state: ScoringState, val runId: String, val approved: Boolean, val atEpochMillis: Long)

/**
 * The keeper's verdict on an ended run, given or changed. Lines are only appended: the latest stands, the earlier ones are kept,
 * and the same answer again adds nothing. Only the keeper's own tap reaches this; no tool, protocol or agent output does. It is
 * worth points to the queen on a run she planned and nothing on any other, and what each line adds makes the run's verdict lines
 * come to what the latest verdict is worth.
 */
internal fun verdictScoreBatch(state: QueenScoreState, runId: String, approved: Boolean, atEpochMillis: Long): QueenScoreBatch =
    askQueenRules("scoring.verdictBatch", VerdictAsk(state.scoring(), runId, approved, atEpochMillis))

@Serializable
private data class DeclinedRunAsk(val objectiveHash: Int, val atEpochMillis: Long)

internal fun declinedPlanRunId(objective: String, atEpochMillis: Long): String =
    askQueenRules("scoring.declinedRunId", DeclinedRunAsk(objective.hashCode(), atEpochMillis))

@Serializable
private data class SuggestionAnswer(
    val proposalId: String,
    val runId: String,
    val action: String,
    val target: String,
    val taken: Boolean,
    val atEpochMillis: Long,
)

@Serializable
private data class SuggestionLine(val suggestion: SuggestionAnswer, val sizes: Map<ScoreValue, Int>, val version: Int)

@Serializable
private data class SuggestionAsk(val state: ScoringState, val suggestion: SuggestionAnswer)

/** The keeper's Go ahead or No thanks on the queen's suggestion [proposalId]. */
internal fun suggestionScoreEntry(
    proposalId: String, runId: String, action: String, target: String, taken: Boolean, atEpochMillis: Long,
    values: ScoreValues = ScoreValues(), version: Int = 0,
): QueenScoreEntry = askQueenRules(
    "scoring.suggestion",
    SuggestionLine(SuggestionAnswer(proposalId, runId, action, target, taken, atEpochMillis), values.sizes, version),
)

/** A suggestion's line, at the values of the run it was made in. */
internal fun suggestionScoreBatch(
    state: QueenScoreState, proposalId: String, runId: String, action: String, target: String, taken: Boolean, atEpochMillis: Long,
): QueenScoreBatch = askQueenRules(
    "scoring.suggestionBatch",
    SuggestionAsk(state.scoring(), SuggestionAnswer(proposalId, runId, action, target, taken, atEpochMillis)),
)

/** A test or CI step: what it reports is not the worker's own word. */
internal fun TaskExecutor.isCheck(): Boolean = askQueenRules<TaskExecutor, Boolean>("scoring.isCheck", this)

@Serializable
private data class StepWaits(val id: String, val dependsOn: List<String>)

@Serializable
private data class AfterAsk(val tasks: List<StepWaits>, val dependsOn: List<String>, val earlier: String)

/** Whether [task] waits, directly or through others, for [earlier]. */
internal fun WorkflowDefinition.isAfter(task: TaskDefinition, earlier: TaskDefinitionId): Boolean = askQueenRules(
    "scoring.isAfter",
    AfterAsk(
        tasks.map { step -> StepWaits(step.id.value, step.dependsOn.map { it.value }) },
        task.dependsOn.map { it.value },
        earlier.value,
    ),
)

/** A step of the definition as the rules read it. [habit] is the operation its name says it does again. */
@Serializable
private data class ScoredStep(
    val id: String,
    val name: String,
    val roleId: String?,
    val dependsOn: List<String>,
    val executor: TaskExecutor?,
    val habit: String?,
)

@Serializable
private data class ScoredTaskRun(
    val taskId: String,
    val roleId: String?,
    val providerId: String?,
    val executor: TaskExecutor?,
    val costUsd: Double?,
)

@Serializable
private data class ScoredTakeover(val hostRoleId: String, val approvedBy: String, val seat: Int)

@Serializable
private data class ScoredRun(
    val id: String,
    val status: String,
    val taskRuns: List<ScoredTaskRun>,
    val takeovers: List<ScoredTakeover>,
    val costMicros: Long,
    val unpriced: Boolean,
)

/** An event of the journal without its text; one the rules do not tell apart is "Other" and still holds its place. */
@Serializable
private data class ScoredEvent(
    val kind: String,
    val task: String = "",
    val at: Long = 0L,
    val providerFault: Boolean = false,
    val delayMillis: Long = 0L,
    val roleId: String? = null,
    val providerId: String? = null,
    val model: String? = null,
    val fromRunId: String? = null,
)

private fun WorkflowEvent.scored(): ScoredEvent = when (this) {
    is TaskStarted -> ScoredEvent("TaskStarted", taskDefinitionId.value)
    is TaskCompleted -> ScoredEvent("TaskCompleted", taskDefinitionId.value, occurredAtEpochMillis)
    is MindChanged -> ScoredEvent("MindChanged")
    is RetryScheduled -> ScoredEvent(
        "RetryScheduled", taskDefinitionId.value, occurredAtEpochMillis,
        providerFault = providerFault, delayMillis = delayMillis,
    )
    is TaskEscalated -> ScoredEvent(
        "TaskEscalated", taskDefinitionId.value, occurredAtEpochMillis,
        providerFault = providerFault, roleId = reassignedRoleId?.value,
    )
    is TaskFailed -> ScoredEvent("TaskFailed", taskDefinitionId.value, occurredAtEpochMillis, providerFault = providerFault)
    is TaskRerunRequested -> ScoredEvent(
        "TaskRerunRequested", taskDefinitionId.value, occurredAtEpochMillis, fromRunId = fromWorkflowRunId.value,
    )
    is ProviderUsageRecorded ->
        ScoredEvent("ProviderUsageRecorded", taskDefinitionId.value, providerId = providerId.value, model = model)
    is AgentAssigned -> ScoredEvent("AgentAssigned", taskDefinitionId.value, roleId = roleId.value)
    is WorkflowFailed -> ScoredEvent("WorkflowFailed")
    is ProviderResponseRecorded, is ResponseRecordMismatch -> ScoredEvent("ResponseRecord")
    else -> ScoredEvent("Other")
}

@Serializable
private data class RunScoresAsk(
    val definition: List<ScoredStep>,
    val run: ScoredRun,
    val events: List<ScoredEvent>,
    val state: ScoringState,
    val nowEpochMillis: Long,
)

/**
 * What [run] has earned that [state] does not hold yet, from its journal ([events], oldest first). Safe to call as often as
 * the run changes: keys come from the journal's own order. Whether the run is the queen's is read from [state] (her plan
 * line), so that line is written before the run is first scored.
 */
internal fun runScores(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    events: List<WorkflowEvent>,
    state: QueenScoreState,
    nowEpochMillis: Long,
): QueenScoreBatch = askQueenRules(
    "scoring.runScores",
    RunScoresAsk(
        definition = definition.tasks.map { task ->
            ScoredStep(
                task.id.value, task.name, task.roleId?.value, task.dependsOn.map { it.value }, task.executor,
                HabitApproval.operationOf(task.name),
            )
        },
        run = ScoredRun(
            id = run.id.value,
            status = run.status.name,
            taskRuns = run.taskRuns.map { (id, task) ->
                ScoredTaskRun(
                    id.value, task.assignedRoleId?.value, task.assignedProviderId?.value, task.executor, task.usage?.costUsd,
                )
            },
            takeovers = run.takeovers.map { ScoredTakeover(it.hostRoleId.value, it.approvedBy.name, it.seat) },
            costMicros = (run.knownCostUsd() * 1_000_000.0).roundToLong(),
            unpriced = run.hasUnpricedUsage(),
        ),
        events = events.map { it.scored() },
        state = state.scoring(withChoices = true),
        nowEpochMillis = nowEpochMillis,
    ),
)

/**
 * The queen's scores as her planning packet carries them: one entry per run (or declined plan), oldest first, with its total
 * and every line's points, what it was for and the choice it came from.
 */
internal fun planningBreakdown(scores: List<QueenScoreEntry>): List<String> =
    askQueenRules("scoring.planningBreakdown", scores)
