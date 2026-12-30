package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.domain.TakeoverApprover
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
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
import com.hereliesaz.geministrator.workflow.hasUnpricedUsage
import com.hereliesaz.geministrator.workflow.isTerminal
import com.hereliesaz.geministrator.workflow.knownCostUsd
import kotlin.math.roundToLong

/*
 * What goes into the score ledger (docs/architecture/REWARD_LEARNING.md) and how the queen is shown it. Every line comes from
 * something an agent cannot write itself: the keeper's taps, the engine's own record of a step, a test or CI step, and
 * reported spend. Lines are only appended; one later proved wrong gets another that names it ([QueenScoreEntry.correctsId]).
 * What each is worth is in ScoreValues.kt; every line records the points it was given and the version of values used.
 * The queen is scored for runs she planned; the app's choice records cover every run. Nothing here ranks, gates or hides
 * anything.
 */

/** Ids as they go into a line and so into a prompt: one line, bounded. */
internal fun scoreWord(text: String): String = text.take(60).map { if (it.isISOControl()) ' ' else it }.joinToString("")

/** The key of the plan line that makes a run the queen's. */
internal fun planKey(runId: String) = "plan:$runId"

/** The key of the keeper's first verdict on a run; each change of mind adds its number. */
private fun verdictKey(runId: String) = "verdict:$runId"

/** How the keeper took a plan; [value] is what it is worth, null for nothing. */
internal enum class PlanDecisionScore(val words: String, val value: ScoreValue?) {
    StartedAsWritten("plan started as written", ScoreValue.PlanStartedAsWritten),
    Edited("plan started after you asked for another size", ScoreValue.PlanEdited),
    Declined("plan declined", ScoreValue.PlanDeclined),
    Unreviewed("plan started with no keeper decision", null),
}

/** The line for a plan of [steps] steps. A declined plan has no run: its [runId] is one made up by [declinedPlanRunId]. */
internal fun planScoreEntry(
    decision: PlanDecisionScore, steps: Int, runId: String, atEpochMillis: Long,
    values: ScoreValues = ScoreValues(), version: Int = 0,
): QueenScoreEntry =
    QueenScoreEntry(
        id = "",
        key = planKey(runId),
        runId = runId,
        area = ScoreArea.Plan,
        signal = ScoreSignalSource.PlanDecision,
        points = decision.value?.let { values[it] } ?: 0,
        valuesVersion = version,
        atEpochMillis = atEpochMillis,
        choiceRef = runId,
        reason = "${decision.words} (a plan of $steps step${if (steps == 1) "" else "s"})",
    )

/**
 * A plan's line, after letting the tuning rule move the values on ([nextEpoch]): a plan is where a new set of values takes
 * hold, by when the keeper has had the chance to give a verdict on the run before.
 */
internal fun planScoreBatch(
    state: QueenScoreState, decision: PlanDecisionScore, steps: Int, runId: String, atEpochMillis: Long,
): QueenScoreBatch {
    val epoch = nextEpoch(state)
    val next = if (epoch == null) state else state.copy(epochs = state.epochs + epoch)
    return QueenScoreBatch(
        scores = listOf(planScoreEntry(decision, steps, runId, atEpochMillis, next.values(), next.valuesVersion)),
        epoch = epoch,
    )
}

/** The swarms whose latest verdict calls the result poor. */
internal fun QueenScoreState.runsJudgedPoor(): Set<String> =
    scores.filter { it.approved != null }.associate { it.runId to it.approved }.filterValues { it == false }.keys

/** The keeper's verdict that stands on [runId]: the latest one given, null when there is none. */
internal fun QueenScoreState.verdictOn(runId: String): Boolean? = scores.lastOrNull { it.runId == runId && it.approved != null }?.approved

/**
 * The keeper's verdict on an ended run, given or changed. Lines are only appended: the latest stands, the earlier ones are kept,
 * and the same answer again adds nothing. Only the keeper's own tap reaches this; no tool, protocol or agent output does. It is
 * worth points to the queen on a run she planned and nothing on any other, and what each line adds makes the run's verdict lines
 * come to what the latest verdict is worth.
 */
internal fun verdictScoreBatch(state: QueenScoreState, runId: String, approved: Boolean, atEpochMillis: Long): QueenScoreBatch {
    val before = state.verdictOn(runId)
    if (before == approved) return QueenScoreBatch()
    val hers = state.scores.any { it.key == planKey(runId) }
    val given = state.scores.filter { it.runId == runId && it.signal == ScoreSignalSource.KeeperVerdict }
    val version = state.versionFor(runId)
    val worth = if (hers) state.values(version)[ScoreValue.KeeperVerdict] * (if (approved) 1 else -1) else 0
    val verb = if (approved) "approved" else "rejected"
    return QueenScoreBatch(
        listOf(
            QueenScoreEntry(
                id = "",
                key = if (given.isEmpty()) verdictKey(runId) else "${verdictKey(runId)}:${given.size}",
                runId = runId,
                area = ScoreArea.RunEnd,
                signal = ScoreSignalSource.KeeperVerdict,
                points = worth - given.sumOf { it.points },
                atEpochMillis = atEpochMillis,
                choiceRef = runId,
                reason = if (before == null) "the keeper $verb the result" else "the keeper changed their mind and $verb the result",
                correctsId = given.lastOrNull()?.id,
                valuesVersion = version,
                approved = approved,
            ),
        ),
    )
}

private const val DECLINED = "declined:"

internal fun declinedPlanRunId(objective: String, atEpochMillis: Long): String = "$DECLINED$atEpochMillis:${objective.hashCode()}"

/** The keeper's Go ahead or No thanks on the queen's suggestion [proposalId]. */
internal fun suggestionScoreEntry(
    proposalId: String, runId: String, action: String, target: String, taken: Boolean, atEpochMillis: Long,
    values: ScoreValues = ScoreValues(), version: Int = 0,
): QueenScoreEntry = QueenScoreEntry(
    id = "",
    key = "suggestion:$proposalId:${if (taken) "taken" else "declined"}",
    runId = runId,
    area = ScoreArea.Suggestion,
    signal = ScoreSignalSource.SuggestionDecision,
    points = values[if (taken) ScoreValue.SuggestionTaken else ScoreValue.SuggestionDeclined],
    valuesVersion = version,
    atEpochMillis = atEpochMillis,
    choiceRef = proposalId,
    reason = "suggestion ${if (taken) "taken" else "declined"}: ${scoreWord(action)} on ${scoreWord(target)}",
)

/** A suggestion's line, at the values of the run it was made in. */
internal fun suggestionScoreBatch(
    state: QueenScoreState, proposalId: String, runId: String, action: String, target: String, taken: Boolean, atEpochMillis: Long,
): QueenScoreBatch {
    val version = state.versionFor(runId)
    return QueenScoreBatch(
        listOf(suggestionScoreEntry(proposalId, runId, action, target, taken, atEpochMillis, state.values(version), version)),
    )
}

/** A test or CI step: what it reports is not the worker's own word. */
internal fun TaskExecutor.isCheck(): Boolean = when (this) {
    is TaskExecutor.TestRunner, is TaskExecutor.GitHubAction -> true
    is TaskExecutor.Distributed -> delegate.isCheck()
    else -> false
}

private val HABIT_PLACE = Regex("Habit step (\\d+) of (\\d+): .*")

/** Which step of how many a habit step is by its name ("Habit step 2 of 3: op"), or null. */
private fun habitPlace(name: String): Pair<Int, Int>? = HABIT_PLACE.matchEntire(name)?.let { match ->
    val place = match.groupValues[1].toIntOrNull() ?: return null
    val size = match.groupValues[2].toIntOrNull() ?: return null
    (place to size).takeIf { place in 1..size && size <= 100 }
}

/** Whether [task] waits, directly or through others, for [earlier]. */
internal fun WorkflowDefinition.isAfter(task: TaskDefinition, earlier: TaskDefinitionId): Boolean {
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
    // One version of values for all of a run, so a later reading of its journal comes to the same points.
    val version = state.versionFor(runId)
    val values = state.values(version)
    val tasks = definition.tasks.associateBy { it.id }
    val out = mutableListOf<QueenScoreEntry>()
    val choices = mutableListOf<ChoiceOutcomeRecord>()

    fun checks(id: TaskDefinitionId): Boolean =
        (run.taskRuns[id]?.executor ?: tasks[id]?.executor)?.isCheck() == true

    fun role(taskId: TaskDefinitionId): String? = (run.taskRuns[taskId]?.assignedRoleId ?: tasks[taskId]?.roleId)?.value

    /** The habit a step does again, by its operation; null for any other step. An agent's own step is never one, whatever it is called. */
    fun habitOf(id: TaskDefinitionId): String? =
        tasks[id]?.takeIf { it.roleId == null }?.let { com.hereliesaz.geministrator.workflow.HabitApproval.operationOf(it.name) }

    /** The operations, in order, of the procedure the step is part of, and whether it is the last of them; null when it is part of none. */
    fun procedureOf(id: TaskDefinitionId): Pair<List<String>, Boolean>? {
        val task = tasks[id]?.takeIf { it.roleId == null } ?: return null
        val (place, size) = habitPlace(task.name) ?: return null
        val steps = definition.tasks.filter { other ->
            other.id == id || (other.roleId == null && habitPlace(other.name)?.second == size &&
                (definition.isAfter(task, other.id) || definition.isAfter(other, id)))
        }.associateBy { habitPlace(it.name)?.first }
        val operations = (1..size).map { at -> steps[at]?.id?.let(::habitOf) ?: return null }
        return operations to (place == size)
    }

    /** The app's side of a choice: the role, provider and model that did the step before [index] of the journal. */
    fun worker(taskId: TaskDefinitionId, index: Int, roleId: String? = role(taskId)): String {
        val usage = events.subList(0, index).filterIsInstance<ProviderUsageRecorded>().lastOrNull { it.taskDefinitionId == taskId }
        return workerChoiceKey(roleId, (usage?.providerId ?: run.taskRuns[taskId]?.assignedProviderId)?.value, usage?.model)
    }

    fun step(
        key: String, taskId: TaskDefinitionId, words: String, points: Int, at: Long, index: Int, corrects: String? = null,
        roleId: String? = role(taskId),
    ): QueenScoreEntry = QueenScoreEntry(
        id = "",
        key = key,
        runId = runId,
        area = ScoreArea.WorkerChoice,
        signal = if (corrects == null) ScoreSignalSource.TaskOutcome else ScoreSignalSource.Correction,
        points = points,
        atEpochMillis = at,
        choiceRef = taskId.value,
        reason = "$words (step ${scoreWord(taskId.value)}" + (roleId?.let { " given to ${scoreWord(it)}" } ?: "") + ")",
        correctsId = corrects,
        workerRef = worker(taskId, index, roleId),
        valuesVersion = version,
    )

    /** A pass still standing: its number for the task, the points given for it so far, and whether the app has a record of it. */
    class Pass(val number: Int, var points: Int, var confirmed: Boolean, var recorded: Boolean)

    val standing = mutableMapOf<TaskDefinitionId, Pass>()
    val numbers = mutableMapOf<String, Int>()
    val retries = mutableMapOf<TaskDefinitionId, Int>()
    /** Steps waiting on the keeper because a provider failed: a rejected escalation is still the provider's fault. */
    val providerStopped = mutableSetOf<TaskDefinitionId>()
    /** Where in the journal a step's failure was the provider's. */
    val providerFailures = mutableSetOf<Int>()
    fun next(what: String, taskId: TaskDefinitionId): Int {
        val number = (numbers["$what:${taskId.value}"] ?: 0) + 1
        numbers["$what:${taskId.value}"] = number
        return number
    }
    fun stepKey(what: String, taskId: TaskDefinitionId, number: Int) = "$what:$runId:${taskId.value}:$number"

    /** The id the line [key] has in the ledger, or the key itself while it is not yet written (the store then resolves it). */
    fun idOf(key: String): String = state.scores.firstOrNull { it.key == key }?.id ?: key

    fun choice(taskId: TaskDefinitionId, succeeded: Boolean, at: Long, index: Int, checked: Boolean = true) {
        choices += ChoiceOutcomeRecord(
            choiceKey = worker(taskId, index),
            runId = runId,
            taskId = taskId.value,
            succeeded = succeeded,
            retries = retries[taskId] ?: 0,
            costUsd = run.taskRuns[taskId]?.usage?.costUsd,
            atEpochMillis = at,
            checked = checked,
        )
    }

    /** A habit's step is done by the engine, not by an agent's word, so its own end is its outcome; a procedure's is that of its steps. */
    fun habitChoice(taskId: TaskDefinitionId, succeeded: Boolean, at: Long) {
        val operation = habitOf(taskId) ?: return
        val procedure = procedureOf(taskId)?.takeIf { (_, last) -> last || !succeeded }?.first
        listOfNotNull(habitChoiceKey(operation), procedure?.let(::procedureChoiceKey)).forEach { key ->
            choices += ChoiceOutcomeRecord(
                choiceKey = key, runId = runId, taskId = taskId.value, succeeded = succeeded,
                retries = retries[taskId] ?: 0, atEpochMillis = at,
            )
        }
    }

    fun revoke(taskId: TaskDefinitionId, at: Long, index: Int) {
        val pass = standing.remove(taskId) ?: return
        if (pass.recorded || habitOf(taskId) != null) {
            choices += ChoiceOutcomeRecord(
                choiceKey = worker(taskId, index), runId = runId, taskId = taskId.value,
                succeeded = false, atEpochMillis = at, withdraws = true,
            )
        }
        out += step(
            stepKey("wrong", taskId, pass.number), taskId, "earlier pass taken back", -pass.points, at, index,
            corrects = idOf(stepKey("pass", taskId, pass.number)),
        )
    }

    events.forEachIndexed { index, event ->
        when (event) {
            is TaskStarted -> providerStopped.remove(event.taskDefinitionId)
            is TaskCompleted -> {
                val id = event.taskDefinitionId
                providerStopped.remove(id)
                val at = event.occurredAtEpochMillis
                // Done again after a rewind: what the discarded attempt was given goes back first.
                revoke(id, at, index)
                val number = next("pass", id)
                val checked = checks(id)
                // A step only the agent says is finished is worth nothing.
                val points = if (checked) values.stepPass(retries[id] ?: 0) else 0
                out += step(
                    stepKey("pass", id, number), id,
                    if (checked) "step passed its test or CI" else "step finished, not checked",
                    points, at, index,
                )
                // An agent's finish nothing has checked is kept too: it counts once the keeper judges the run.
                val unchecked = !checked && habitOf(id) == null && role(id) != null
                standing[id] = Pass(number, points, checked, recorded = checked || unchecked)
                habitChoice(id, true, at)
                if (unchecked) choice(id, true, at, index, checked = false)
                if (checked) {
                    choice(id, true, at, index)
                    // A passing test or CI step confirms the finished work it was run after.
                    val checkTask = tasks[id]
                    if (checkTask != null) {
                        for ((earlier, pass) in standing) {
                            if (pass.confirmed || !definition.isAfter(checkTask, earlier)) continue
                            pass.confirmed = true
                            pass.recorded = true
                            val confirmed = values.stepPass(retries[earlier] ?: 0)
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
                providerStopped.remove(id)
                val fault = event.providerFault || event.delayMillis > 0L
                if (!fault) retries[id] = (retries[id] ?: 0) + 1
                out += step(
                    stepKey("retry", id, next("retry", id)), id,
                    if (fault) "step restarted, the provider's fault" else "step retried",
                    if (fault) 0 else values[ScoreValue.StepRetried],
                    event.occurredAtEpochMillis, index,
                )
            }
            is TaskEscalated -> {
                val id = event.taskDefinitionId
                val reassigned = event.reassignedRoleId != null
                // Handed to the keeper: nothing is scored until the step is tried again or given up.
                if (!reassigned && event.providerFault) providerStopped.add(id)
                if (reassigned) {
                    // Handed to another role: a failed attempt, counted like a retry, against whoever had the step.
                    revoke(id, event.occurredAtEpochMillis, index)
                    val fault = event.providerFault
                    if (!fault) retries[id] = (retries[id] ?: 0) + 1
                    val before = events.subList(0, index).filterIsInstance<AgentAssigned>()
                        .lastOrNull { it.taskDefinitionId == id }?.roleId?.value ?: role(id)
                    out += step(
                        // A "retry" key, so a rerun leaves this penalty standing as it does a retry's.
                        stepKey("retry", id, next("retry", id)), id,
                        if (fault) "step reassigned, the provider's fault" else "step reassigned after failing",
                        if (fault) 0 else values[ScoreValue.StepRetried],
                        event.occurredAtEpochMillis, index, roleId = before,
                    )
                }
            }
            is TaskFailed -> {
                val id = event.taskDefinitionId
                revoke(id, event.occurredAtEpochMillis, index)
                val fault = event.providerFault || id in providerStopped
                if (fault) providerFailures.add(index)
                out += step(
                    stepKey("fail", id, next("fail", id)), id,
                    if (fault) "step failed, the provider's fault" else "step failed",
                    if (fault) 0 else values[ScoreValue.StepFailed],
                    event.occurredAtEpochMillis, index,
                )
                if (!fault) {
                    choice(id, false, event.occurredAtEpochMillis, index)
                    habitChoice(id, false, event.occurredAtEpochMillis)
                }
            }
            // The keeper ran a step of an earlier run again: what was given for it there is taken back there.
            is TaskRerunRequested -> {
                val from = event.fromWorkflowRunId.value
                val task = event.taskDefinitionId.value
                val given = state.scores.filter {
                    it.runId == from && it.choiceRef == task && it.area == ScoreArea.WorkerChoice
                }
                val procedure = procedureOf(event.taskDefinitionId)?.first?.let(::procedureChoiceKey)
                val taken = state.choices.filter { it.runId == from && it.succeeded }
                listOfNotNull(
                    taken.lastOrNull { it.taskId == task && it.choiceKey != procedure },
                    // The procedure it is a step of did not come out right either, whichever step ended it.
                    taken.lastOrNull { it.choiceKey == procedure },
                ).forEach { success ->
                    choices += ChoiceOutcomeRecord(
                        choiceKey = success.choiceKey, runId = from, taskId = success.taskId,
                        succeeded = false, atEpochMillis = event.occurredAtEpochMillis, withdraws = true,
                    )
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
        fun settle(
            area: ScoreArea, signal: ScoreSignalSource, firstKey: String, points: Int, choiceRef: String, reason: String,
            finished: Boolean? = null, retried: Int? = null,
        ) {
            // The keeper's verdict is its own line: it is neither counted against the outcome nor taken back by it.
            // Each takeover is its own line, so one is never a correction of another's.
            val given = mine.filter {
                it.area == area && it.signal != ScoreSignalSource.KeeperVerdict &&
                    (area != ScoreArea.AntagonistPlea || it.choiceRef == choiceRef)
            }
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
                valuesVersion = version,
                finished = finished,
                retries = retried,
            )
        }
        val retried = retries.values.sum()
        // A run ended by the step failure journalled just before it: when that was the provider's, the run is not judged.
        val ended = events.indexOfLast { it is WorkflowFailed }
        val providerEnded = status == WorkflowRunStatus.Failed &&
            // A session's answer can be journalled between the two; it is not what ended the run.
            (0 until ended).lastOrNull { events[it] !is ProviderResponseRecorded && events[it] !is ResponseRecordMismatch } in providerFailures
        // A run the keeper stopped, for their own reasons, is worth nothing and judges nothing.
        val (words, finished) = when {
            status == WorkflowRunStatus.Completed -> "run finished" to true
            providerEnded -> "run failed, the provider's fault" to null
            status == WorkflowRunStatus.Failed -> "run failed" to false
            else -> "run stopped" to null
        }
        val points = finished?.let { values.runEnd(completed = it, retries = retried) } ?: 0
        val cost = dollars((run.knownCostUsd() * 1_000_000.0).roundToLong()) +
            if (run.hasUnpricedUsage()) " and more unpriced" else ""
        settle(
            ScoreArea.RunEnd, ScoreSignalSource.RunOutcome, "run:$runId", points, runId,
            "$words, $retried retr${if (retried == 1) "y" else "ies"}, cost $$cost", finished, retried,
        )
        // Her own rulings only: a takeover the keeper allowed was not hers. Each shows its outcome when the run finishes or fails.
        val hersTaken = run.takeovers.filter { it.approvedBy == TakeoverApprover.Queen }
        if (status != WorkflowRunStatus.Cancelled && !providerEnded) for (takeover in hersTaken) {
            val held = status == WorkflowRunStatus.Completed
            val host = takeover.hostRoleId.value
            settle(
                ScoreArea.AntagonistPlea, ScoreSignalSource.AntagonistRulingOutcome,
                if (takeover.seat == 0) "plea:$runId" else "plea:$runId:seat${takeover.seat}",
                values[if (held) ScoreValue.PleaHeld else ScoreValue.PleaFailed], host,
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
    scores.groupBy { it.runId }
        // A run she did not plan that the keeper judged holds only that verdict, which says nothing of her.
        .filterValues { lines -> lines.any { it.signal != ScoreSignalSource.KeeperVerdict || it.points != 0 } }
        .entries.sortedBy { entry -> entry.value.maxOf { it.atEpochMillis } }
        .takeLast(BREAKDOWN_RUNS)
        .map { (runId, group) ->
            val total = QueenScoreLedger(group).overallBreakdown().totalPoints
            val name = if (runId.startsWith(DECLINED)) "a plan that never ran" else "run $runId"
            val shown = group.takeLast(BREAKDOWN_LINES_PER_RUN)
            val left = group.size - shown.size
            // What was believed of it is said, so an old good opinion is not carried on.
            val reversed = group.lastOrNull { it.approved != null }?.approved == false &&
                group.any { it.area == ScoreArea.RunEnd && it.finished == true }
            val standing = if (reversed) " (it finished and was believed good; the keeper has since judged it poor)" else ""
            "$name, total ${signed(total)}$standing: " + (if (left > 0) "($left earlier lines) " else "") + shown.joinToString("; ") {
                "${signed(it.points)} ${if (it.correctsId != null) "correction, " else ""}${it.reason}"
            }
        }

private fun signed(points: Int): String = if (points > 0) "+$points" else points.toString()

private fun dollars(micros: Long): String = "${micros / 1_000_000}." + (micros % 1_000_000).toString().padStart(6, '0')
