package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.domain.TakeoverApprover
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.events.RetryScheduled
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.events.TaskRerunRequested
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.workflow.hasUnpricedUsage
import com.hereliesaz.geministrator.workflow.isTerminal
import com.hereliesaz.geministrator.workflow.knownCostUsd
import kotlin.math.roundToLong

/*
 * What goes into the score ledger (docs/architecture/REWARD_LEARNING.md) and how the queen is shown it. Every line comes from
 * something an agent cannot write itself: the keeper's taps, the engine's own record of a step, a test or CI step, and
 * reported spend. Lines are only appended; one later proved wrong gets another that names it ([QueenScoreEntry.correctsId]).
 * The queen is scored for runs she planned; the app's choice records cover every run. Nothing here ranks, gates or hides
 * anything.
 */

/**
 * What each outcome is worth: the values first merged, kept here and nowhere else. THE OWNER HAS NOT RULED THE POINT VALUES
 * OR THE WEIGHTING. Total cost is written in the run's line and worth no points, and there is no keeper's verdict on a run
 * for the code to observe yet ([KEEPER_VERDICT] waits for one).
 */
object QueenScorePoints {
    const val PLAN_STARTED_AS_WRITTEN = 3
    const val PLAN_EDITED = 1
    const val PLAN_DECLINED = -2
    const val PLAN_UNREVIEWED = 0
    const val STEP_PASSED_CHECK = 2
    /** A step that says it finished, with no test or CI step behind it: the agent's own word, so worth nothing. */
    const val STEP_FINISHED_UNCHECKED = 0
    const val STEP_RETRIED = -1
    /** A step that failed, on top of what its retries already cost. */
    const val STEP_FAILED = -2
    /** A retry or restart the provider caused (an outage, a spent balance): recorded, not scored. */
    const val STEP_PROVIDER_FAULT = 0
    const val PLEA_HELD = 2
    const val PLEA_FAILED = -2
    const val SUGGESTION_TAKEN = 1
    const val SUGGESTION_DECLINED = -1
    const val RUN_FINISHED = 5
    const val RUN_FAILED = -5
    /** The keeper stopped it, for their own reasons. */
    const val RUN_STOPPED = 0
    const val KEEPER_VERDICT = 4

    /** What a confirmed pass adds after [retries]: with those already taken off, the step comes to 2 less them, never below 0. */
    fun stepPass(retries: Int): Int = maxOf(STEP_PASSED_CHECK, retries)

    /** A run that finished or failed: the base, less a point a retry, plus or minus the keeper's verdict when there is one. */
    fun runEnd(completed: Boolean, retries: Int, keeperApproved: Boolean? = null): Int =
        (if (completed) RUN_FINISHED else RUN_FAILED) - retries + when (keeperApproved) {
            true -> KEEPER_VERDICT
            false -> -KEEPER_VERDICT
            null -> 0
        }
}

/** Ids as they go into a line and so into a prompt: one line, bounded. */
internal fun scoreWord(text: String): String = text.take(60).map { if (it.isISOControl()) ' ' else it }.joinToString("")

/** The key of the plan line that makes a run the queen's. */
private fun planKey(runId: String) = "plan:$runId"

/** How the keeper took a plan. */
internal enum class PlanDecisionScore(val words: String, val points: Int) {
    StartedAsWritten("plan started as written", QueenScorePoints.PLAN_STARTED_AS_WRITTEN),
    Edited("plan started after you asked for another size", QueenScorePoints.PLAN_EDITED),
    Declined("plan declined", QueenScorePoints.PLAN_DECLINED),
    Unreviewed("plan started with no keeper decision", QueenScorePoints.PLAN_UNREVIEWED),
}

/** The line for a plan of [steps] steps. A declined plan has no run: its [runId] is one made up by [declinedPlanRunId]. */
internal fun planScoreEntry(decision: PlanDecisionScore, steps: Int, runId: String, atEpochMillis: Long): QueenScoreEntry =
    QueenScoreEntry(
        id = "",
        key = planKey(runId),
        runId = runId,
        area = ScoreArea.Plan,
        signal = ScoreSignalSource.PlanDecision,
        points = decision.points,
        atEpochMillis = atEpochMillis,
        choiceRef = runId,
        reason = "${decision.words} (a plan of $steps step${if (steps == 1) "" else "s"})",
    )

private const val DECLINED = "declined:"

internal fun declinedPlanRunId(objective: String, atEpochMillis: Long): String = "$DECLINED$atEpochMillis:${objective.hashCode()}"

/** The keeper's Go ahead or No thanks on the queen's suggestion [proposalId]. */
internal fun suggestionScoreEntry(
    proposalId: String, runId: String, action: String, target: String, taken: Boolean, atEpochMillis: Long,
): QueenScoreEntry = QueenScoreEntry(
    id = "",
    key = "suggestion:$proposalId:${if (taken) "taken" else "declined"}",
    runId = runId,
    area = ScoreArea.Suggestion,
    signal = ScoreSignalSource.SuggestionDecision,
    points = if (taken) QueenScorePoints.SUGGESTION_TAKEN else QueenScorePoints.SUGGESTION_DECLINED,
    atEpochMillis = atEpochMillis,
    choiceRef = proposalId,
    reason = "suggestion ${if (taken) "taken" else "declined"}: ${scoreWord(action)} on ${scoreWord(target)}",
)
/** A test or CI step: what it reports is not the worker's own word. */
private fun TaskExecutor.isCheck(): Boolean = when (this) {
    is TaskExecutor.TestRunner, is TaskExecutor.GitHubAction -> true
    is TaskExecutor.Distributed -> delegate.isCheck()
    else -> false
}

private fun WorkflowDefinition.isAfter(task: TaskDefinition, earlier: TaskDefinitionId): Boolean {
    val byId = tasks.associateBy { it.id }
    val seen = mutableSetOf<TaskDefinitionId>()
    val left = ArrayDeque(task.dependsOn.toList())
    while (left.isNotEmpty()) {
        val id = left.removeFirst()
        if (id == earlier) return true
        if (seen.add(id)) left.addAll(byId[id]?.dependsOn.orEmpty())
    }
    return false
}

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
): QueenScoreBatch {
    val runId = run.id.value
    val mine = state.scores.filter { it.runId == runId }
    val hers = mine.any { it.key == planKey(runId) }
    val tasks = definition.tasks.associateBy { it.id }
    val out = mutableListOf<QueenScoreEntry>()
    val choices = mutableListOf<ChoiceOutcomeRecord>()

    fun checks(id: TaskDefinitionId): Boolean =
        (run.taskRuns[id]?.executor ?: tasks[id]?.executor)?.isCheck() == true

    fun role(taskId: TaskDefinitionId): String? = (run.taskRuns[taskId]?.assignedRoleId ?: tasks[taskId]?.roleId)?.value

    /** The app's side of a choice: the role, provider and model that did the step before [index] of the journal. */
    fun worker(taskId: TaskDefinitionId, index: Int): String {
        val usage = events.subList(0, index).filterIsInstance<ProviderUsageRecorded>().lastOrNull { it.taskDefinitionId == taskId }
        return listOfNotNull(
            role(taskId)?.let { "role:$it" },
            (usage?.providerId ?: run.taskRuns[taskId]?.assignedProviderId)?.value?.let { "provider:$it" },
            usage?.model?.let { "model:$it" },
        ).joinToString("|").ifEmpty { "worker:unknown" }
    }

    fun step(
        key: String, taskId: TaskDefinitionId, words: String, points: Int, at: Long, index: Int, corrects: String? = null,
    ): QueenScoreEntry = QueenScoreEntry(
        id = "",
        key = key,
        runId = runId,
        area = ScoreArea.WorkerChoice,
        signal = if (corrects == null) ScoreSignalSource.TaskOutcome else ScoreSignalSource.Correction,
        points = points,
        atEpochMillis = at,
        choiceRef = taskId.value,
        reason = "$words (step ${scoreWord(taskId.value)}" + (role(taskId)?.let { " given to ${scoreWord(it)}" } ?: "") + ")",
        correctsId = corrects,
        workerRef = worker(taskId, index),
    )

    /** A pass still standing: its number for the task, and the points given for it so far. */
    class Pass(val number: Int, var points: Int, var confirmed: Boolean)

    val standing = mutableMapOf<TaskDefinitionId, Pass>()
    val numbers = mutableMapOf<String, Int>()
    val retries = mutableMapOf<TaskDefinitionId, Int>()
    fun next(what: String, taskId: TaskDefinitionId): Int {
        val number = (numbers["$what:${taskId.value}"] ?: 0) + 1
        numbers["$what:${taskId.value}"] = number
        return number
    }
    fun stepKey(what: String, taskId: TaskDefinitionId, number: Int) = "$what:$runId:${taskId.value}:$number"

    /** The id the line [key] has in the ledger, or the key itself while it is not yet written. */
    fun idOf(key: String): String = state.scores.firstOrNull { it.key == key }?.id ?: key

    fun choice(taskId: TaskDefinitionId, succeeded: Boolean, at: Long, index: Int) {
        choices += ChoiceOutcomeRecord(
            choiceKey = worker(taskId, index),
            runId = runId,
            taskId = taskId.value,
            succeeded = succeeded,
            retries = retries[taskId] ?: 0,
            costUsd = run.taskRuns[taskId]?.usage?.costUsd,
            atEpochMillis = at,
        )
    }

    fun revoke(taskId: TaskDefinitionId, at: Long, index: Int) {
        val pass = standing.remove(taskId) ?: return
        out += step(
            stepKey("wrong", taskId, pass.number), taskId, "earlier pass taken back", -pass.points, at, index,
            corrects = idOf(stepKey("pass", taskId, pass.number)),
        )
    }

    events.forEachIndexed { index, event ->
        when (event) {
            is TaskCompleted -> {
                val id = event.taskDefinitionId
                val at = event.occurredAtEpochMillis
                // Done again after a rewind: what the discarded attempt was given goes back first.
                revoke(id, at, index)
                val number = next("pass", id)
                val checked = checks(id)
                val points = if (checked) QueenScorePoints.stepPass(retries[id] ?: 0) else QueenScorePoints.STEP_FINISHED_UNCHECKED
                out += step(
                    stepKey("pass", id, number), id,
                    if (checked) "step passed its test or CI" else "step finished, not checked",
                    points, at, index,
                )
                standing[id] = Pass(number, points, checked)
                if (checked) {
                    choice(id, true, at, index)
                    // A passing test or CI step confirms the finished work it was run after.
                    val checkTask = tasks[id]
                    if (checkTask != null) {
                        for ((earlier, pass) in standing) {
                            if (pass.confirmed || !definition.isAfter(checkTask, earlier)) continue
                            pass.confirmed = true
                            val confirmed = QueenScorePoints.stepPass(retries[earlier] ?: 0)
                            pass.points += confirmed
                            out += step(
                                stepKey("confirmed", earlier, pass.number), earlier, "step confirmed by a later test or CI",
                                confirmed, at, index,
                            )
                            choice(earlier, true, at, index)
                        }
                    }
                }
            }
            is RetryScheduled -> {
                val id = event.taskDefinitionId
                revoke(id, event.occurredAtEpochMillis, index)
                val fault = event.providerFault || event.delayMillis > 0L
                if (!fault) retries[id] = (retries[id] ?: 0) + 1
                out += step(
                    stepKey("retry", id, next("retry", id)), id,
                    if (fault) "step restarted, the provider's fault" else "step retried",
                    if (fault) QueenScorePoints.STEP_PROVIDER_FAULT else QueenScorePoints.STEP_RETRIED,
                    event.occurredAtEpochMillis, index,
                )
            }
            is TaskFailed -> {
                val id = event.taskDefinitionId
                revoke(id, event.occurredAtEpochMillis, index)
                out += step(
                    stepKey("fail", id, next("fail", id)), id, "step failed", QueenScorePoints.STEP_FAILED,
                    event.occurredAtEpochMillis, index,
                )
                choice(id, false, event.occurredAtEpochMillis, index)
            }
            // The keeper ran a step of an earlier run again: what was given for it there is taken back there.
            is TaskRerunRequested -> {
                val from = event.fromWorkflowRunId.value
                val task = event.taskDefinitionId.value
                val given = state.scores.filter {
                    it.runId == from && it.choiceRef == task && it.area == ScoreArea.WorkerChoice
                }
                val pass = given.lastOrNull { it.key?.startsWith("pass:") == true }
                if (pass != null) {
                    val points = given.filterNot { it.key?.startsWith("retry:") == true || it.key?.startsWith("fail:") == true }
                        .sumOf { it.points }
                    out += pass.copy(
                        id = "", key = "rerun:$from:$task:$runId", signal = ScoreSignalSource.Correction, points = -points,
                        atEpochMillis = event.occurredAtEpochMillis, correctsId = pass.id,
                        reason = "earlier pass taken back, you ran it again (step ${scoreWord(task)})",
                    )
                }
            }
            else -> Unit
        }
    }

    val status = run.status
    if (hers && status.isTerminal()) {
        // One line for what the run came to, then only corrections of it.
        fun settle(area: ScoreArea, signal: ScoreSignalSource, firstKey: String, points: Int, choiceRef: String, reason: String) {
            val given = mine.filter { it.area == area }
            if (given.lastOrNull()?.reason == reason) return
            out += QueenScoreEntry(
                id = "",
                key = if (given.isEmpty()) firstKey else "$firstKey:${given.size}",
                runId = runId,
                area = area,
                signal = if (given.isEmpty()) signal else ScoreSignalSource.Correction,
                points = points - given.sumOf { it.points },
                atEpochMillis = nowEpochMillis,
                choiceRef = choiceRef,
                reason = reason,
                correctsId = given.firstOrNull()?.id,
            )
        }
        val retried = retries.values.sum()
        val (words, points) = when (status) {
            WorkflowRunStatus.Completed -> "run finished" to QueenScorePoints.runEnd(completed = true, retries = retried)
            WorkflowRunStatus.Failed -> "run failed" to QueenScorePoints.runEnd(completed = false, retries = retried)
            else -> "run stopped" to QueenScorePoints.RUN_STOPPED
        }
        val cost = dollars((run.knownCostUsd() * 1_000_000.0).roundToLong()) +
            if (run.hasUnpricedUsage()) " and more unpriced" else ""
        settle(ScoreArea.RunEnd, ScoreSignalSource.RunOutcome, "run:$runId", points, runId, "$words, $retried retr${if (retried == 1) "y" else "ies"}, cost $$cost")
        // Her own ruling only: a takeover the keeper allowed was not hers. It shows its outcome when the run finishes or fails.
        val takeover = run.takeover
        if (takeover != null && takeover.approvedBy == TakeoverApprover.Queen && status != WorkflowRunStatus.Cancelled) {
            val held = status == WorkflowRunStatus.Completed
            val host = takeover.hostRoleId.value
            settle(
                ScoreArea.AntagonistPlea, ScoreSignalSource.AntagonistRulingOutcome, "plea:$runId",
                if (held) QueenScorePoints.PLEA_HELD else QueenScorePoints.PLEA_FAILED, host,
                "takeover you allowed, the run ${if (held) "finished" else "failed"} " +
                    "(let the Antagonist take over ${scoreWord(host)})",
            )
        }
    }

    val known = state.scores.mapNotNullTo(mutableSetOf()) { it.key }
    // Her ledger holds nothing for a run she did not plan; a correction of one she did still goes in.
    val fresh = out.filter { entry -> (hers || entry.runId != runId) && entry.key?.let(known::add) == true }
    return QueenScoreBatch(fresh, choices)
}

/** The most runs shown to the planner, and the most lines shown of each. The ledger keeps everything. */
private const val BREAKDOWN_RUNS = 8
private const val BREAKDOWN_LINES_PER_RUN = 40

/**
 * The queen's scores as her planning packet carries them: one entry per run (or declined plan), oldest first, with its total
 * and every line's points, what it was for and the choice it came from.
 */
internal fun planningBreakdown(scores: List<QueenScoreEntry>): List<String> =
    scores.groupBy { it.runId }.entries.sortedBy { entry -> entry.value.maxOf { it.atEpochMillis } }
        .takeLast(BREAKDOWN_RUNS)
        .map { (runId, group) ->
            val total = QueenScoreLedger(group).overallBreakdown().totalPoints
            val name = if (runId.startsWith(DECLINED)) "a plan that never ran" else "run $runId"
            val shown = group.takeLast(BREAKDOWN_LINES_PER_RUN)
            val left = group.size - shown.size
            "$name, total ${signed(total)}: " + (if (left > 0) "($left earlier lines) " else "") + shown.joinToString("; ") {
                "${signed(it.points)} ${if (it.correctsId != null) "correction, " else ""}${it.reason}"
            }
        }

private fun signed(points: Int): String = if (points > 0) "+$points" else points.toString()

private fun dollars(micros: Long): String = "${micros / 1_000_000}." + (micros % 1_000_000).toString().padStart(6, '0')
