package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.hereliesaz.geministrator.workflow.CommitFileProposalOperation
import com.hereliesaz.geministrator.workflow.isMutation
import com.russhwolf.settings.Settings
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/*
 * A person's approval, signed where and when it was given (docs/architecture/COMPUTE_RELAY_E2E.md, "Approvals"). The run inside a lease
 * says its approval step completed, but that is only the sender's word. This is a separate statement by the approving device's own key
 * about the exact work it covered, so the device that is asked to change a repository can check it for itself.
 */

/** What one approval covered. The whole statement is signed. */
@Serializable
data class ApprovalStatement(
    val runId: String,
    /** The approval step that was approved. */
    val approvalTaskId: String,
    val approvedByNodeId: String,
    val approvedAtEpochMillis: Long,
    /** SHA-256 of the whole workflow as it stood: every step, its objective, its executor and what it waits for. */
    val definitionDigest: String,
    /** The repository the run works on, without this device's own path to it. */
    val repository: RepositoryRef?,
    /** Task ID to the digest of the output that task had when the approval was given. */
    val outputDigests: Map<String, String> = emptyMap(),
)

@Serializable
data class SignedApproval(
    val statement: ApprovalStatement,
    /** Base64 ES256 signature over [approvalMessage] by the approving device's enrolled key. */
    val signature: String,
)

private val approvalJson: Json get() = RelayDistributedComputeClient.defaultJson

/** What is signed: a fixed first line, so the signature can never pass for one over anything else, then the statement. */
fun approvalMessage(statement: ApprovalStatement): ByteArray =
    ("aive-lease-approval\nv$DISTRIBUTED_COMPUTE_PROTOCOL_VERSION\n" +
        approvalJson.encodeToString(ApprovalStatement.serializer(), statement)).encodeToByteArray()

internal fun approvedDefinitionDigest(definition: WorkflowDefinition): String =
    Sha256.hex(approvalJson.encodeToString(WorkflowDefinition.serializer(), definition).encodeToByteArray())

/** The digest of [taskRun]'s output: each artifact's identity and text. Metadata is left out, because local paths in it are removed before sending. */
internal fun approvedOutputDigest(taskRun: TaskRun): String = Sha256.hex(
    taskRun.artifacts.joinToString("\n") { artifact ->
        listOf(artifact.id.value, artifact.taskRunId.value, artifact.kind.name, artifact.textContent.orEmpty())
            .joinToString(" ") { Sha256.hex(it.encodeToByteArray()) }
    }.encodeToByteArray(),
)

/** The signed approvals this device has given, by run. */
interface SignedApprovalLedger {
    fun approvals(runId: WorkflowRunId): List<SignedApproval>
    fun record(approval: SignedApproval)
}

class InMemorySignedApprovalLedger : SignedApprovalLedger {
    private var kept: List<SignedApproval> = emptyList()
    override fun approvals(runId: WorkflowRunId): List<SignedApproval> = kept.filter { it.statement.runId == runId.value }
    override fun record(approval: SignedApproval) {
        kept = kept.withNewest(approval)
    }
}

/** [InMemorySignedApprovalLedger] kept across restarts: a run may dispatch the approved step long after the approval. */
class SettingsSignedApprovalLedger(settings: Settings = Settings()) : SignedApprovalLedger {
    private val settings: Settings = ChunkedStringSettings(settings, setOf(STORAGE_KEY))
    private val serializer = ListSerializer(SignedApproval.serializer())

    private fun read(): List<SignedApproval> =
        settings.getStringOrNull(STORAGE_KEY)?.let { runCatching { approvalJson.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    override fun approvals(runId: WorkflowRunId): List<SignedApproval> = read().filter { it.statement.runId == runId.value }

    override fun record(approval: SignedApproval) =
        settings.putString(STORAGE_KEY, approvalJson.encodeToString(serializer, read().withNewest(approval)))

    companion object {
        const val STORAGE_KEY: String = "aive.distributed-compute.signed-approvals.v1"
    }
}

/** One approval per step of a run, newest last, and no more than [MAX_KEPT_APPROVALS] in all. */
private fun List<SignedApproval>.withNewest(approval: SignedApproval): List<SignedApproval> =
    (filterNot {
        it.statement.runId == approval.statement.runId && it.statement.approvalTaskId == approval.statement.approvalTaskId
    } + approval).takeLast(MAX_KEPT_APPROVALS)

private const val MAX_KEPT_APPROVALS = 200

/** Signs a person's approvals with this device's key and finds the ones a lease needs. */
class LeaseApprovals(
    private val nodeId: String,
    private val signer: ComputeNodeSigner,
    private val ledger: SignedApprovalLedger = SettingsSignedApprovalLedger(),
) {
    /** A person has just approved [approvalTaskId] of [run]. [run] is the run they were looking at. */
    @OptIn(ExperimentalEncodingApi::class)
    fun record(definition: WorkflowDefinition, run: WorkflowRun, approvalTaskId: TaskDefinitionId, nowEpochMillis: Long) {
        // Only work placed on another device ever needs the proof.
        if (definition.tasks.none { it.executor is TaskExecutor.Distributed }) return
        val statement = ApprovalStatement(
            runId = run.id.value,
            approvalTaskId = approvalTaskId.value,
            approvedByNodeId = nodeId,
            approvedAtEpochMillis = nowEpochMillis,
            definitionDigest = approvedDefinitionDigest(definition),
            repository = run.repositorySnapshot?.copy(localPath = null),
            outputDigests = run.taskRuns.values.filter { it.artifacts.isNotEmpty() }
                .associate { it.taskDefinitionId.value to approvedOutputDigest(it) },
        )
        ledger.record(SignedApproval(statement, Base64.Default.encode(signer.sign(approvalMessage(statement)))))
    }

    fun approvals(runId: WorkflowRunId): List<SignedApproval> = ledger.approvals(runId)
}

/** The steps whose output [operation] reads to make its change: a commit takes the approved proposal and what it was made from. */
internal fun approvedInputsOf(definition: WorkflowDefinition, operation: TaskExecutor.RepositoryOperation): Set<TaskDefinitionId> {
    if (!operation.operation.startsWith(CommitFileProposalOperation.PREFIX)) return emptySet()
    val producer = CommitFileProposalOperation.parse(operation.operation).producer
    return setOf(producer) + definition.tasks.firstOrNull { it.id == producer }?.dependsOn.orEmpty()
}

/** Whether running this executor changes a linked repository. */
internal fun TaskExecutor.changesRepository(): Boolean = this is TaskExecutor.RepositoryOperation && isMutation()

/**
 * Why no approval in [envelope] covers the repository change it asks for, or null when one does. [verify] checks a signature with the
 * signing key of the paired device that sent the lease. Nothing the envelope says about its own approval state is used.
 */
internal fun leaseApprovalRefusal(envelope: DistributedTaskEnvelope, verify: (ByteArray, String) -> Boolean): String? {
    // Two devices must never both make the change, so one device is named for it and no other takes it over.
    if (envelope.requirements.requiredNodeIds.size != 1) return "a repository change must be placed on one named device"
    val declared = envelope.definition.tasks.firstOrNull { it.id == envelope.task.id }
    if (declared != envelope.task) return "the step differs from the one in its workflow"
    val steps = envelope.definition.tasks.associateBy { it.id }
    val ancestors = mutableSetOf<TaskDefinitionId>()
    fun visit(id: TaskDefinitionId) {
        steps[id]?.dependsOn.orEmpty().forEach { if (ancestors.add(it)) visit(it) }
    }
    visit(envelope.task.id)
    val gates = ancestors.filter { id ->
        val step = steps[id]
        step?.executor is TaskExecutor.HumanApproval && step.condition is TaskCondition.Always
    }.map { it.value }.toSet()
    val definitionDigest = approvedDefinitionDigest(envelope.definition)
    val repository = envelope.project.repository?.copy(localPath = null) ?: return "the project has no linked repository"
    val carried = envelope.run.taskRuns.values.filter { it.taskDefinitionId != envelope.task.id && it.artifacts.isNotEmpty() }
    var reason = "it carries no signed approval"
    for (approval in envelope.approvals) {
        val statement = approval.statement
        reason = when {
            statement.runId != envelope.run.id.value || statement.approvalTaskId !in gates -> "its approval is for something else"
            statement.approvedByNodeId != envelope.originNodeId -> "its approval was given on another device"
            statement.approvedAtEpochMillis > envelope.submittedAtEpochMillis + ComputeNodeAuth.MAX_CLOCK_SKEW_MILLIS ->
                "its approval is dated after the lease"
            !verify(approvalMessage(statement), approval.signature) -> "its approval is not signed by the device that sent it"
            statement.definitionDigest != definitionDigest -> "the workflow changed after it was approved"
            statement.repository != repository -> "its approval is for another repository"
            carried.any { statement.outputDigests[it.taskDefinitionId.value] != approvedOutputDigest(it) } ->
                "the work to be written changed after it was approved"
            else -> return null
        }
    }
    return reason
}
