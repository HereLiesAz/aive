package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.anyEffectful
import com.hereliesaz.geministrator.domain.isUntrusted
import kotlinx.serialization.json.Json
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.HabitRefProposer
import uniffi.aive_ffi.NativeHabitObservers
import uniffi.aive_ffi.NativeProcedureStore
import uniffi.aive_ffi.ObservedArtifact
import uniffi.aive_ffi.ObservedEvent
import uniffi.aive_ffi.ObservedExecutor
import uniffi.aive_ffi.ObservedStatus
import uniffi.aive_ffi.ObservedTask
import uniffi.aive_ffi.ObservedFormation
import uniffi.aive_ffi.ObservedTaskRun
import uniffi.aive_ffi.ProcedureMutationRecord

/** The JSON the file stores: the codec the Rust store reads and writes with, which Rust's record bodies are proved equal to. */
private val bodies = Json { encodeDefaults = true; ignoreUnknownKeys = false }

/** Runs [block] on the native core; a refusal is [NativeCoreUnavailable], except an invalid write, which is what [InMemoryProcedureStore] would throw. */
internal fun <T> native(block: () -> T): T {
    NativeCore.require()
    return try {
        block()
    } catch (invalid: FfiException.ProcedureInvalid) {
        throw IllegalArgumentException(invalid.reason, invalid)
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the native core refused the call: ${refused.message}", refused)
    }
}

/** [ProcedureStore] over the Rust-owned bank. */
private class RustProcedureStore(private val store: NativeProcedureStore) : ProcedureStore {
    override suspend fun read(): ProcedureSnapshot = native {
        val snapshot = store.read()
        ProcedureSnapshot(
            revision = snapshot.revision,
            definitions = snapshot.definitions.map { bodies.decodeFromString(ProcedureDefinition.serializer(), it) },
            evidence = snapshot.evidence.map { bodies.decodeFromString(ProcedureEvidence.serializer(), it) },
            traces = snapshot.traces.map { bodies.decodeFromString(ProcedureTrace.serializer(), it) },
            artifacts = snapshot.artifacts.map { bodies.decodeFromString(ProcedureArtifact.serializer(), it) },
        )
    }

    override suspend fun traceOperations(): Map<String, Int> = native {
        store.traceOperations().associate { it.operation to it.receipts.toInt() }
    }

    override suspend fun tracesFor(operation: String): List<ProcedureTrace> = native {
        store.tracesFor(operation).map { bodies.decodeFromString(ProcedureTrace.serializer(), it) }
    }

    override suspend fun artifact(digest: String): ProcedureArtifact? = native {
        store.artifact(digest)?.let { bodies.decodeFromString(ProcedureArtifact.serializer(), it) }
    }

    override suspend fun commit(expectedRevision: Long, mutation: ProcedureMutation): Boolean =
        native { store.commit(expectedRevision, mutation.record()) }

    override suspend fun addMissing(mutation: ProcedureMutation): Boolean = native { store.addMissing(mutation.record()) }

    private fun ProcedureMutation.record() = ProcedureMutationRecord(
        definitions = definitionsToAdd.map { bodies.encodeToString(ProcedureDefinition.serializer(), it) },
        evidence = evidenceToAdd.map { bodies.encodeToString(ProcedureEvidence.serializer(), it) },
        traces = tracesToAdd.map { bodies.encodeToString(ProcedureTrace.serializer(), it) },
        artifacts = artifactsToAdd.map { bodies.encodeToString(ProcedureArtifact.serializer(), it) },
    )
}

internal actual fun openNativeProcedureStore(workflowId: String, path: String): ProcedureStore? =
    native { RustProcedureStore(NativeProcedureStore.open(workflowId, path)) }

private fun executor(
    kind: String,
    placed: Boolean,
    roleId: String? = null,
    workflow: String? = null,
    gitRef: String? = null,
    contextInput: String? = null,
    inputs: Map<String, String> = emptyMap(),
    language: String? = null,
    environment: String? = null,
    operation: String? = null,
    service: String? = null,
    workflowDefinitionId: String? = null,
) = ObservedExecutor(
    kind = kind, placed = placed, roleId = roleId, workflow = workflow, gitRef = gitRef, contextInput = contextInput, inputs = inputs,
    language = language, environment = environment, operation = operation, service = service, workflowDefinitionId = workflowDefinitionId,
)

private fun TaskExecutor.observed(): ObservedExecutor {
    val placed = this is TaskExecutor.Distributed
    return when (val inner = if (this is TaskExecutor.Distributed) delegate else this) {
        is TaskExecutor.RoleAgent -> executor("RoleAgent", placed, roleId = inner.roleId.value)
        is TaskExecutor.GitHubAction -> executor(
            "GitHubAction", placed, workflow = inner.workflow, gitRef = inner.ref, contextInput = inner.contextInput, inputs = inner.inputs,
        )
        is TaskExecutor.Script -> executor("Script", placed, language = inner.language.name)
        is TaskExecutor.TestRunner -> executor("TestRunner", placed)
        is TaskExecutor.Deployment -> executor("Deployment", placed, environment = inner.environment)
        is TaskExecutor.RepositoryOperation -> executor("RepositoryOperation", placed, operation = inner.operation)
        is TaskExecutor.HumanApproval -> executor("HumanApproval", placed)
        is TaskExecutor.ExternalService -> executor("ExternalService", placed, service = inner.service, operation = inner.operation)
        is TaskExecutor.NestedWorkflow -> executor("NestedWorkflow", placed, workflowDefinitionId = inner.workflowDefinitionId.value)
        // A placement never wraps another (Distributed's own check).
        is TaskExecutor.Distributed -> error("Distributed executors may not wrap another Distributed executor")
    }
}

private fun TaskRunStatus.observed() = when (this) {
    TaskRunStatus.Created -> ObservedStatus.CREATED
    TaskRunStatus.Blocked -> ObservedStatus.BLOCKED
    TaskRunStatus.Ready -> ObservedStatus.READY
    TaskRunStatus.Planning -> ObservedStatus.PLANNING
    TaskRunStatus.AwaitingApproval -> ObservedStatus.AWAITING_APPROVAL
    TaskRunStatus.Running -> ObservedStatus.RUNNING
    TaskRunStatus.Verifying -> ObservedStatus.VERIFYING
    TaskRunStatus.Retrying -> ObservedStatus.RETRYING
    TaskRunStatus.Completed -> ObservedStatus.COMPLETED
    TaskRunStatus.Failed -> ObservedStatus.FAILED
    TaskRunStatus.Escalated -> ObservedStatus.ESCALATED
    TaskRunStatus.Cancelled -> ObservedStatus.CANCELLED
}

private fun TaskDefinition.observed() = ObservedTask(
    id = id.value,
    name = name,
    objective = objective,
    acceptanceCriteria = acceptanceCriteria.map { it.description },
    dependsOn = dependsOn.map { it.value },
    holdOutput = holdOutput,
    requiresVerification = ArtifactKind.Verification in requiredArtifacts,
    executor = executor?.observed(),
    roleId = roleId?.value,
    effectful = contract?.effects?.anyEffectful() == true,
)

private fun TaskRun.observed() = ObservedTaskRun(
    id = id.value,
    taskId = taskDefinitionId.value,
    status = status.observed(),
    attempt = attempt,
    executor = executor?.observed(),
    assignedRoleId = assignedRoleId?.value,
    assignedProviderId = assignedProviderId?.value,
    failedLast = lastFailure != null,
    inputTokens = usage?.inputTokens,
    outputTokens = usage?.outputTokens,
    artifacts = artifacts.map { ObservedArtifact(kind = it.kind.name, label = it.label, textContent = it.textContent, metadata = it.metadata) },
)

private class RustHabitObserver(private val observers: NativeHabitObservers) : NativeHabitObserver {
    override fun observe(
        project: Project,
        definition: WorkflowDefinition,
        run: WorkflowRun,
        ledger: HabitReplayLedger?,
        replayAllowed: Boolean,
        formation: HabitFormationSettings?,
        proposable: (reference: String) -> Boolean,
    ): NativeHabitObservation = native {
        val event = ObservedEvent(
            projectId = project.id.value,
            repositoryOwner = project.repository?.owner,
            repositoryName = project.repository?.name,
            tasks = definition.tasks.map { it.observed() },
            redactObjective = definition.payloadRedactionPolicy.redactObjective,
            excludedArtifactKinds = definition.payloadRedactionPolicy.excludedArtifactKinds.map { it.name },
            runId = run.id.value,
            updatedAtEpochMillis = run.updatedAtEpochMillis,
            objectiveUntrusted = run.objectiveProvenance.isUntrusted(),
            // The run's own order: a map keeps the order its tasks were added in.
            taskRuns = run.taskRuns.values.map { it.observed() },
            roles = run.roleSnapshot.map { it.id.value },
        )
        val ask = proposable
        val proposer = object : HabitRefProposer {
            override fun proposable(reference: String): Boolean = ask(reference)
        }
        val seen = observers.observeEvent(
            event,
            (ledger?.native as? RustReplayLedger)?.ledger,
            replayAllowed,
            formation?.let { ObservedFormation(it.minRuns.toUInt(), it.minSkeletonShare, it.runsPerClass.toUInt()) },
            proposer,
        )
        fun traces(bodies_: List<String>) = bodies_.map { bodies.decodeFromString(ProcedureTrace.serializer(), it) }
        NativeHabitObservation(
            verification = traces(seen.verification),
            decision = traces(seen.decision),
            flag = traces(seen.flag),
            replay = traces(seen.replay),
            notes = seen.notes.map {
                NativePolicyNote(it.workflowRunId, it.taskDefinitionId, it.allow, it.code, it.subjectId, it.resourceId, it.reason, it.occurredAtEpochMillis)
            },
            choices = seen.choices.map { NativeHabitChoice(it.runId, it.taskId, it.roleId, it.reference) },
            ledgerError = seen.ledgerError,
        )
    }
}

internal actual fun nativeHabitObserver(): NativeHabitObserver? = native { RustHabitObserver(NativeHabitObservers()) }
