package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.PolicyDecisionRecorded
import com.hereliesaz.geministrator.events.WorkflowEventSink
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.hereliesaz.geministrator.memory.procedural.HabitInvocation
import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger
import com.hereliesaz.geministrator.memory.procedural.ProcedureTrace
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceSink
import com.hereliesaz.geministrator.memory.procedural.habitInvokeRefsNatively
import com.hereliesaz.geministrator.memory.procedural.nativeHabitObserver
import com.hereliesaz.geministrator.policy.PolicyEffect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** An approved executor habit an agent chose, from a task that has finished; [HabitLiveFiring] decides whether it acts. */
data class HabitChoice(
    val runId: WorkflowRunId,
    val taskId: TaskDefinitionId,
    val roleId: String,
    val ref: String,
)

/**
 * The four workflow habit observers (verification, decision, flag, replay) behind one call per event into Rust (docs/RUST-MEMORY-SWITCHOVER.md,
 * slice 6; `aive_memory::habits::observers`). The Kotlin verification, decision and replay observers are gone; their coverage is the frozen Java
 * goldens (`scripts/gen-jvm-habit-observers-fixture.java`, `rust/crates/aive-memory/tests/jvm_habit_observers_parity.rs`) and
 * `NativeWorkflowHabitObserversTest`. [HabitFlagObserver] stays for the model-backed caution clerk.
 *
 * Rust records nothing: what comes back is written here. Receipts go to the opt-in
 * [MemoryRuntimeBridge.procedureTraceSink] (a host with capture off writes nothing); the replay observer's notes become the run's story events;
 * an executor-habit choice is queued for [takeChoices]; the replay ledger's new text becomes the [ledger] ([HabitReplayLedger.adopt]), which
 * the keeper's screens read. With no ledger, or learning off, replay reads nothing.
 *
 * The model-backed caution clerk stays Kotlin: while [MemoryRuntimeBridge.cautionClerk] is set, flags are the Kotlin [HabitFlagObserver]'s (it
 * asks the clerk) and the native flag receipts are dropped. A library that is missing or from another API version throws
 * [com.hereliesaz.geministrator.NativeCoreUnavailable] when this is built, and a refused call throws it from [observe]; there is no fallback.
 */
class NativeWorkflowHabitObservers(
    private val ledger: () -> HabitReplayLedger?,
    private val allowed: () -> Boolean,
    private val events: WorkflowEventSink,
    private val sink: () -> ProcedureTraceSink = { MemoryRuntimeBridge.procedureTraceSink },
) {
    private val observer = checkNotNull(nativeHabitObserver()) { "Android and the desktop have a native core" }
    private val clerkFlags = HabitFlagObserver(clerk = { MemoryRuntimeBridge.cautionClerk }, sink = sink)
    private val lock = Mutex()
    private val queued = mutableListOf<HabitChoice>()

    /** The accepted executor-habit choices not yet handed on; each is returned once. */
    suspend fun takeChoices(): List<HabitChoice> = lock.withLock { queued.toList().also { queued.clear() } }

    suspend fun observe(project: Project, definition: WorkflowDefinition, run: WorkflowRun) {
        val held = ledger()
        val replay = held != null && allowed()
        val proposable = if (replay) proposableRefs(run) else emptySet()
        val seen = observer.observe(
            project = project,
            definition = definition,
            run = run,
            ledger = if (replay) held?.storedText() ?: "{}" else null,
            replayAllowed = replay,
            formation = held?.formationSettings(),
            proposable = { it in proposable },
        )
        val receipts = sink()
        val useClerk = MemoryRuntimeBridge.cautionClerk != null
        (seen.verification + seen.decision + (if (useClerk) emptyList() else seen.flag) + seen.replay).forEach { receipts.record(it) }
        if (useClerk) clerkFlags.observe(project, definition, run)
        seen.notes.forEach { note ->
            runCatching {
                events.append(
                    PolicyDecisionRecorded(
                        workflowRunId = WorkflowRunId(note.workflowRunId),
                        taskDefinitionId = note.taskDefinitionId.takeIf { it.isNotEmpty() }?.let(::TaskDefinitionId),
                        effect = if (note.allow) PolicyEffect.Allow else PolicyEffect.Deny,
                        code = note.code,
                        action = "InvokeHabit",
                        subjectType = "agent",
                        subjectId = note.subjectId,
                        resourceType = "habit",
                        resourceId = note.resourceId,
                        reason = note.reason,
                        occurredAtEpochMillis = note.occurredAtEpochMillis,
                    ),
                )
            }
        }
        if (seen.choices.isNotEmpty()) {
            lock.withLock { seen.choices.forEach { queued += HabitChoice(WorkflowRunId(it.runId), TaskDefinitionId(it.taskId), it.roleId, it.reference) } }
        }
        seen.ledger?.let { held?.adopt(it) }
    }

    /**
     * The `/habit` references in this run's artifacts that can be proposed now. Rust asks the question synchronously and the answer reads
     * Kotlin's formed habits (a suspending read), so the references the event can name are asked first.
     */
    private suspend fun proposableRefs(run: WorkflowRun): Set<String> {
        val ask = MemoryRuntimeBridge.habitRefProposer ?: return emptySet()
        val refs = run.taskRuns.values.flatMap { it.artifacts }.mapNotNull { it.textContent }.flatMap(::habitInvokeRefsNatively).toSet()
        return refs.filterTo(hashSetOf()) { ask(it, "probe") is HabitInvocation.Result.Proposed }
    }
}
