package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.anyEffectful
import com.hereliesaz.geministrator.domain.isUntrustedContext
import com.hereliesaz.geministrator.domain.releasedDependencies
import com.hereliesaz.geministrator.events.PolicyDecisionRecorded
import com.hereliesaz.geministrator.events.WorkflowEventSink
import com.hereliesaz.geministrator.memory.procedural.HabitInvokeCommand
import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger
import com.hereliesaz.geministrator.memory.procedural.HabitReplayPlanner
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceVerification
import com.hereliesaz.geministrator.memory.procedural.ReplayContextItem
import com.hereliesaz.geministrator.memory.procedural.ReplayInputs
import com.hereliesaz.geministrator.memory.procedural.ReplayStatus
import com.hereliesaz.geministrator.memory.procedural.ReplaySourceRun
import com.hereliesaz.geministrator.policy.PolicyEffect
import com.hereliesaz.geministrator.providers.HabitReplayAgentProvider
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** An approved executor habit an agent chose, from a task that has finished; [HabitLiveFiring] decides whether it acts. */
data class HabitChoice(
    val runId: com.hereliesaz.geministrator.domain.WorkflowRunId,
    val taskId: TaskDefinitionId,
    val roleId: String,
    val ref: String,
)

/**
 * Teaches and polices habit replay from what a run did. It reads the run and the definition, runs nothing and
 * never affects the run:
 *
 * - an accepted agent task whose output is one text artifact, that declares no effect and read nothing untrusted (a
 *   different reviewing task approved it) becomes a source run, whatever the role's capabilities;
 * - a replayed task that a reviewer turned back, or that failed or was sent back, is a decline: the habit's count restarts;
 * - a habit step (a task a habit proposed) that failed or was turned back leaves receipts that formation counts; the keeper
 *   declining a habit's approval task is written as a decline receipt; nothing is quarantined;
 * - a `/habit <ref>` line an agent wrote is checked against the approved catalogue: an approved ref is counted
 *   (a matcher miss when replay had not fired) and named in the run's story, anything else is ignored and the
 *   story says so. A task that read untrusted content is never obeyed. An accepted executor-habit choice is
 *   queued ([takeChoices]) for [HabitLiveFiring], which adds its steps to the live run behind their own approvals;
 *   an accepted text-habit choice is never applied, because the task that wrote it had already finished.
 *
 * Each outcome is read once per process; the ledger also remembers task runs it has read.
 */
class HabitReplayObserver(
    private val ledger: () -> HabitReplayLedger?,
    private val allowed: () -> Boolean,
    private val events: WorkflowEventSink,
    /** Whether an effect-habit reference names a habit that can be proposed now (formed, with three approved uses since its last decline). */
    private val proposable: suspend (ref: String) -> Boolean = { ref ->
        com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.habitRefProposer?.invoke(ref, "probe") is com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result.Proposed
    },
    /** Where a keeper's decline of a habit's approval task is written, as a receipt (a decline restarts the habit's count). */
    private val sink: () -> com.hereliesaz.geministrator.memory.procedural.ProcedureTraceSink = {
        com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.procedureTraceSink
    },
) {
    private val replayed = mutableMapOf<String, String>()
    private val done = mutableSetOf<String>()
    private val queueLock = Mutex()
    private val queued = mutableListOf<HabitChoice>()

    /** The accepted executor-habit choices not yet handed on; each is returned once. */
    suspend fun takeChoices(): List<HabitChoice> = queueLock.withLock {
        queued.toList().also { queued.clear() }
    }

    suspend fun observe(project: Project, definition: WorkflowDefinition, run: WorkflowRun) {
        val store = ledger() ?: return
        if (!allowed()) return
        for (task in definition.tasks) {
            val taskRun = run.taskRuns[task.id] ?: continue
            val verification = ProcedureVerifications.of(definition, run, task.id)

            // The approval task in front of a habit's step: a person completing it approves that habit's continued use.
            if (task.name.startsWith(GATE_PREFIX) && (taskRun.executor ?: task.executor) is TaskExecutor.HumanApproval) {
                val step = task.name.removePrefix(GATE_PREFIX)
                if ((step.startsWith(STEP_PREFIX) || step.startsWith(STEP_N_PREFIX)) &&
                    taskRun.status == TaskRunStatus.Completed && once("g:${taskRun.id.value}:${taskRun.attempt}")
                ) {
                    store.approveContinuedUse(step.substringAfter(": ").trim())
                }
                // The keeper declined the habit's approval task: a decline, which restarts the habit's verified-use count.
                // It is a receipt beside the others, never a quarantine; the habit stays in the offer as facts.
                if ((step.startsWith(STEP_PREFIX) || step.startsWith(STEP_N_PREFIX)) &&
                    taskRun.status in DECLINED && once("d:${taskRun.id.value}:${taskRun.attempt}")
                ) {
                    val operation = step.substringAfter(": ").trim()
                    if (operation.matches(com.hereliesaz.geministrator.memory.procedural.ProcedureTrace.OPERATION)) {
                        runCatching {
                            sink().record(
                                com.hereliesaz.geministrator.memory.procedural.ProcedureTrace(
                                    workflowId = run.id.value,
                                    projectId = project.id.value,
                                    taskRunId = taskRun.id.value,
                                    taskDefinitionId = task.id.value,
                                    attempt = taskRun.attempt,
                                    phase = com.hereliesaz.geministrator.memory.procedural.ProcedureTracePhase.Verification,
                                    executorKind = com.hereliesaz.geministrator.memory.procedural.HabitFormation.KEEPER_DECLINE_KIND,
                                    outcome = com.hereliesaz.geministrator.memory.procedural.ProcedureTraceOutcome.Completed,
                                    recordedAtEpochMillis = run.updatedAtEpochMillis,
                                    operation = operation,
                                    verification = ProcedureTraceVerification.Rejected,
                                ),
                            )
                        }
                    }
                }
                continue
            }

            // A task a habit proposed: a failure is a failed use and a turn-back is a rejected use, both receipts that
            // formation counts. Nothing is quarantined: the count restarts and the habit stays in the offer as facts.
            if (task.name.startsWith(STEP_PREFIX) || task.name.startsWith(STEP_N_PREFIX)) continue
            if ((taskRun.executor ?: task.executor) !is TaskExecutor.RoleAgent) continue
            val roleId = (taskRun.assignedRoleId ?: task.roleId)?.value ?: continue

            if (taskRun.assignedProviderId == HabitReplayAgentProvider.ID) {
                taskRun.artifacts.firstNotNullOfOrNull { it.metadata[HabitReplayAgentProvider.META_HABIT_ID] }
                    ?.let { replayed[taskRun.id.value] = it }
                val habitId = replayed[taskRun.id.value]
                val badStatus = taskRun.status in setOf(TaskRunStatus.Failed, TaskRunStatus.Retrying, TaskRunStatus.Escalated)
                if (habitId != null && (verification == ProcedureTraceVerification.Rejected || badStatus || taskRun.lastFailure != null) &&
                    once("q:${taskRun.id.value}")
                ) {
                    store.decline(habitId, "A replayed result was turned back or failed a check.", run.updatedAtEpochMillis)
                }
            }

            if (taskRun.status != TaskRunStatus.Completed) continue
            val untrusted = definition.taintInputs(run, task).any { it.isUntrustedContext() } || taskRun.artifacts.any { it.isUntrustedContext() }
            val text = taskRun.artifacts.mapNotNull { it.textContent }.joinToString("\n")

            for (ref in com.hereliesaz.geministrator.memory.procedural.habitInvokeRefsNatively(text)) {
                if (!once("i:${taskRun.id.value}:${taskRun.attempt}:$ref")) continue
                val state = store.state.value
                val textHabit = state.habits.firstOrNull { it.ref == ref }
                val approved = !untrusted && (
                    (textHabit != null && textHabit.status == ReplayStatus.Active) ||
                        (textHabit == null && proposable(ref))
                    )
                if (approved) {
                    if (taskRun.assignedProviderId != HabitReplayAgentProvider.ID) store.recordMiss(ref)
                }
                note(run, task.id.value, roleId, ref, approved, untrusted, run.updatedAtEpochMillis)
                if (approved && textHabit != null) {
                    story(
                        run, task.id, roleId, ref, PolicyEffect.Deny, "habit-not-eligible",
                        "Habit $ref was not applied: the task that chose it had already finished with its own answer, " +
                            "and a replay can only answer a task before it starts. The answer stands.",
                        run.updatedAtEpochMillis,
                    )
                } else if (approved) {
                    queueLock.withLock {
                        if (queued.size < MAX_QUEUED) queued += HabitChoice(run.id, task.id, roleId, ref)
                    }
                }
            }

            if (taskRun.assignedProviderId == HabitReplayAgentProvider.ID) continue
            if (verification != ProcedureTraceVerification.Verified || untrusted) continue
            if (!once("s:${taskRun.id.value}:${taskRun.attempt}")) continue
            if (store.hasSeen("${taskRun.id.value}:${taskRun.attempt}")) continue
            store.markSeen("${taskRun.id.value}:${taskRun.attempt}")
            source(project, definition, run, task, taskRun, roleId)?.let(store::recordSource)
        }
    }

    private suspend fun note(run: WorkflowRun, taskId: String, roleId: String, ref: String, approved: Boolean, untrusted: Boolean, at: Long) {
        runCatching {
            events.append(
                PolicyDecisionRecorded(
                    workflowRunId = run.id,
                    taskDefinitionId = run.taskRuns.keys.firstOrNull { it.value == taskId },
                    effect = if (approved) PolicyEffect.Allow else PolicyEffect.Deny,
                    code = if (approved) "habit-invoked" else "habit-ref-ignored",
                    action = "InvokeHabit",
                    subjectType = "agent",
                    subjectId = roleId,
                    resourceType = "habit",
                    resourceId = ref,
                    reason = when {
                        approved -> "The agent chose approved habit $ref; it runs only through the normal checks and approvals."
                        untrusted -> "Ignored $ref: the task had read untrusted content."
                        else -> "Ignored $ref: it is not an approved habit."
                    },
                    occurredAtEpochMillis = at,
                ),
            )
        }
    }

    private suspend fun story(
        run: WorkflowRun, taskId: TaskDefinitionId, roleId: String, ref: String,
        effect: PolicyEffect, code: String, reason: String, at: Long,
    ) {
        runCatching {
            events.append(
                PolicyDecisionRecorded(
                    workflowRunId = run.id, taskDefinitionId = taskId, effect = effect, code = code, action = "InvokeHabit",
                    subjectType = "agent", subjectId = roleId, resourceType = "habit", resourceId = ref,
                    reason = reason, occurredAtEpochMillis = at,
                ),
            )
        }
    }

    private fun source(
        project: Project,
        definition: WorkflowDefinition,
        run: WorkflowRun,
        task: com.hereliesaz.geministrator.domain.TaskDefinition,
        taskRun: com.hereliesaz.geministrator.domain.TaskRun,
        roleId: String,
    ): ReplaySourceRun? {
        val role = run.roleSnapshot.firstOrNull { it.id.value == roleId } ?: return null
        if (task.contract?.effects?.anyEffectful() == true) return null
        val redaction = definition.payloadRedactionPolicy
        if (redaction.redactObjective) return null
        val artifact = taskRun.artifacts.singleOrNull()?.takeIf { !it.textContent.isNullOrBlank() } ?: return null
        val output = artifact.textContent!!.take(MAX_TEXT)
        val context = definition.releasedDependencies(task)
            .mapNotNull(run.taskRuns::get)
            .flatMap { it.artifacts }
            .filter { it.kind !in redaction.excludedArtifactKinds }
            .mapNotNull { a -> a.textContent?.let { ReplayContextItem(a.label, it.take(MAX_CONTEXT)) } }
        val inputs = ReplayInputs(task.objective, task.acceptanceCriteria.map { it.description }, context)
        val promptChars = inputs.objective.length + inputs.criteria.sumOf { it.length } + context.sumOf { it.text.length + it.label.length }
        return ReplaySourceRun(
            workflowRunId = run.id.value,
            taskRunId = taskRun.id.value,
            attempt = taskRun.attempt,
            roleId = roleId,
            inputs = inputs,
            artifactKind = artifact.kind.name,
            output = output,
            promptTokens = taskRun.usage?.inputTokens?.takeIf { it > 0 } ?: (promptChars / 4L),
            outputTokens = taskRun.usage?.outputTokens?.takeIf { it > 0 } ?: (output.length / 4L),
            atEpochMillis = run.updatedAtEpochMillis,
        )
    }

    private fun once(key: String): Boolean {
        if (!done.add(key)) return false
        if (done.size > MAX_REMEMBERED) done.clear()
        return true
    }

    companion object {
        private val DECLINED = setOf(TaskRunStatus.Failed, TaskRunStatus.Cancelled, TaskRunStatus.Escalated)
        const val GATE_PREFIX = "Approve: "
        const val STEP_PREFIX = "Habit: "
        const val STEP_N_PREFIX = "Habit step "
        private const val MAX_TEXT = 8000
        private const val MAX_CONTEXT = 2000
        private const val MAX_REMEMBERED = 4096
        private const val MAX_QUEUED = 16
    }
}
