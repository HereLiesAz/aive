package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.ComputeAccelerator
import com.hereliesaz.geministrator.domain.ComputePlatform
import com.hereliesaz.geministrator.domain.DistributedComputeRequirements
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkSlice
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 2: sessions authenticate with a per-node signature; the pool token only enrols ([ComputeNodeAuth]).
 * 3: every lease, progress report and result is sealed end to end; there is no plaintext form (docs/architecture/COMPUTE_RELAY_E2E.md).
 * 4: the relay ends its replay of an origin's leases with [ComputeRelayServerMessage.ReplayComplete].
 * 5: a new device needs an invite from an enrolled one ([ComputeRelayClientMessage.CreateInvite]) or the owner's token beside the pool
 *    token, and a lease that changes a repository carries the person's signed approval ([SignedApproval]).
 */
const val DISTRIBUTED_COMPUTE_PROTOCOL_VERSION: Int = 5

@Serializable
data class ComputeNodeDescriptor(
    val nodeId: String,
    val displayName: String,
    val platform: ComputePlatform,
    val architecture: String,
    val logicalProcessors: Int,
    val memoryMiB: Long,
    val accelerators: Set<ComputeAccelerator> = setOf(ComputeAccelerator.Cpu),
    val capabilities: Set<String> = emptySet(),
    val supportedExecutorKinds: Set<String> = emptySet(),
    val installedModelIds: Set<String> = emptySet(),
    val maxParallelLeases: Int = 1,
    val acceptsWork: Boolean = true,
    val meteredNetwork: Boolean = false,
    val onExternalPower: Boolean? = null,
) {
    init {
        require(nodeId.isNotBlank()) { "nodeId must not be blank" }
        require(displayName.isNotBlank()) { "displayName must not be blank" }
        require(architecture.isNotBlank()) { "architecture must not be blank" }
        require(logicalProcessors >= 1) { "logicalProcessors must be at least 1" }
        require(memoryMiB >= 0) { "memoryMiB must not be negative" }
        require(maxParallelLeases >= 1) { "maxParallelLeases must be at least 1" }
        require(capabilities.none(String::isBlank)) { "capabilities must not contain blanks" }
        require(supportedExecutorKinds.none(String::isBlank)) { "supportedExecutorKinds must not contain blanks" }
        require(installedModelIds.none(String::isBlank)) { "installedModelIds must not contain blanks" }
    }

    fun canRun(
        requirements: DistributedComputeRequirements,
        delegatedExecutor: TaskExecutor,
    ): Boolean {
        if (!acceptsWork) return false
        if (logicalProcessors < requirements.minLogicalProcessors) return false
        if (memoryMiB < requirements.minMemoryMiB) return false
        if (!accelerators.containsAll(requirements.requiredAccelerators)) return false
        if (!capabilities.containsAll(requirements.requiredCapabilities)) return false
        if (!installedModelIds.containsAll(requirements.requiredModelIds)) return false
        if (requirements.requiredNodeIds.isNotEmpty() && nodeId !in requirements.requiredNodeIds) return false
        val kind = delegatedExecutor.distributedKind()
        return supportedExecutorKinds.isEmpty() || kind in supportedExecutorKinds
    }

    /** The same test for a lease the relay cannot read: it has only the kind of executor, not the executor. */
    fun canRun(requirements: DistributedComputeRequirements, executorKind: String): Boolean {
        if (!acceptsWork) return false
        if (logicalProcessors < requirements.minLogicalProcessors) return false
        if (memoryMiB < requirements.minMemoryMiB) return false
        if (!accelerators.containsAll(requirements.requiredAccelerators)) return false
        if (!capabilities.containsAll(requirements.requiredCapabilities)) return false
        if (!installedModelIds.containsAll(requirements.requiredModelIds)) return false
        if (requirements.requiredNodeIds.isNotEmpty() && nodeId !in requirements.requiredNodeIds) return false
        return supportedExecutorKinds.isEmpty() || executorKind in supportedExecutorKinds
    }

    fun preferenceScore(requirements: DistributedComputeRequirements): Int {
        var score = requirements.preferredCapabilities.count(capabilities::contains) * 10
        if (nodeId in requirements.preferredNodeIds) score += 100
        if (onExternalPower == true) score += 2
        if (!meteredNetwork) score += 1
        return score
    }
}

fun TaskExecutor.distributedKind(): String = when (this) {
    is TaskExecutor.RoleAgent -> "role-agent"
    is TaskExecutor.GitHubAction -> "github-action"
    is TaskExecutor.Script -> "script"
    is TaskExecutor.TestRunner -> "test-runner"
    is TaskExecutor.Deployment -> "deployment"
    is TaskExecutor.RepositoryOperation -> "repository-operation"
    is TaskExecutor.HumanApproval -> "human-approval"
    is TaskExecutor.ExternalService -> "external-service"
    is TaskExecutor.NestedWorkflow -> "nested-workflow"
    is TaskExecutor.Distributed -> "distributed"
}

@Serializable
data class DistributedTaskEnvelope(
    val leaseId: String,
    val originNodeId: String,
    val project: Project,
    val definition: WorkflowDefinition,
    val run: WorkflowRun,
    val task: TaskDefinition,
    val taskRun: TaskRun,
    val role: RoleDefinition? = null,
    val delegatedExecutor: TaskExecutor,
    val requirements: DistributedComputeRequirements,
    val submittedAtEpochMillis: Long,
    val leaseDurationMillis: Long = 30_000,
    /** Which piece of a split task this lease is; null for the whole task. Sealed with the rest, so the relay does not see it. */
    val slice: WorkSlice? = null,
    /** For a repository change: the approvals a person gave in this run, signed when they were given ([leaseApprovalRefusal]). */
    val approvals: List<SignedApproval> = emptyList(),
) {
    init {
        require(leaseId.isNotBlank()) { "leaseId must not be blank" }
        require(originNodeId.isNotBlank()) { "originNodeId must not be blank" }
        require(leaseDurationMillis >= 5_000) { "leaseDurationMillis must be at least 5 seconds" }
        require(delegatedExecutor !is TaskExecutor.Distributed) {
            "DistributedTaskEnvelope must carry the unwrapped delegated executor"
        }
        if (delegatedExecutor is TaskExecutor.RoleAgent) {
            require(role?.id == delegatedExecutor.roleId) {
                "Distributed role-agent leases require the resolved matching role definition"
            }
        }
    }
}

@Serializable
data class DistributedExecutionProgress(
    val status: TaskRunStatus,
    val progress: Float? = null,
    val message: String? = null,
) {
    init {
        require(status in setOf(TaskRunStatus.Running, TaskRunStatus.Verifying)) {
            "Distributed progress may only report Running or Verifying"
        }
        require(progress == null || progress in 0f..1f) { "progress must be normalized 0f..1f" }
    }
}

/**
 * What the relay needs to route a lease it cannot read (docs/architecture/COMPUTE_RELAY_E2E.md): who it is from, what a worker must be, for how
 * long it is leased. Everything else is in the sealed payload.
 */
@Serializable
data class DistributedLeaseRouting(
    val leaseId: String,
    val originNodeId: String,
    val requirements: DistributedComputeRequirements,
    val executorKind: String,
    val submittedAtEpochMillis: Long,
    val leaseDurationMillis: Long = 30_000,
) {
    init {
        require(leaseId.isNotBlank()) { "leaseId must not be blank" }
        require(originNodeId.isNotBlank()) { "originNodeId must not be blank" }
        require(leaseDurationMillis >= 5_000) { "leaseDurationMillis must be at least 5 seconds" }
    }
}

/** The clear part of [this] envelope: all the relay is told about it beside the sealed payload. */
fun DistributedTaskEnvelope.routing(): DistributedLeaseRouting = DistributedLeaseRouting(
    leaseId = leaseId,
    originNodeId = originNodeId,
    requirements = requirements,
    executorKind = delegatedExecutor.distributedKind(),
    submittedAtEpochMillis = submittedAtEpochMillis,
    leaseDurationMillis = leaseDurationMillis,
)

@Serializable
data class DistributedExecutionResult(
    val status: TaskRunStatus,
    val artifacts: List<ArtifactRef> = emptyList(),
    val progressMessage: String? = null,
    val failureMessage: String? = null,
) {
    init {
        require(status == TaskRunStatus.Completed || status == TaskRunStatus.Failed) {
            "Distributed result must be Completed or Failed"
        }
        require(status != TaskRunStatus.Failed || !failureMessage.isNullOrBlank()) {
            "Failed distributed results require a failureMessage"
        }
    }
}

@Serializable
sealed interface ComputeRelayClientMessage {
    @Serializable
    @SerialName("register")
    data class Register(
        val protocolVersion: Int = DISTRIBUTED_COMPUTE_PROTOCOL_VERSION,
        val node: ComputeNodeDescriptor,
    ) : ComputeRelayClientMessage

    @Serializable
    @SerialName("update_node")
    data class UpdateNode(val node: ComputeNodeDescriptor) : ComputeRelayClientMessage

    /** A lease the relay cannot read: routing in the clear, the envelope sealed for the nodes the origin allows. */
    @Serializable
    @SerialName("publish_sealed_lease")
    data class PublishSealedLease(val routing: DistributedLeaseRouting, val sealed: SealedPayload) : ComputeRelayClientMessage

    /** A worker's sealed progress, readable by the origin only. */
    @Serializable
    @SerialName("sealed_lease_progress")
    data class SealedLeaseProgress(val leaseId: String, val sealed: SealedPayload) : ComputeRelayClientMessage

    /** A worker's sealed result; [status] is in the clear so the relay can count the outcome. */
    @Serializable
    @SerialName("complete_sealed_lease")
    data class CompleteSealedLease(val leaseId: String, val status: TaskRunStatus, val sealed: SealedPayload) : ComputeRelayClientMessage

    @Serializable
    @SerialName("claim_lease")
    data class ClaimLease(val leaseId: String) : ComputeRelayClientMessage

    @Serializable
    @SerialName("lease_heartbeat")
    data class LeaseHeartbeat(val leaseId: String) : ComputeRelayClientMessage

    @Serializable
    @SerialName("cancel_lease")
    data class CancelLease(
        val leaseId: String,
        val reason: String? = null,
    ) : ComputeRelayClientMessage

    @Serializable
    @SerialName("node_heartbeat")
    data object NodeHeartbeat : ComputeRelayClientMessage

    /** Asks for the pool's enrolled nodes; answered with [ComputeRelayServerMessage.EnrolledNodes]. */
    @Serializable
    @SerialName("list_enrolled_nodes")
    data object ListEnrolledNodes : ComputeRelayClientMessage

    /** Revokes another node's identity: its key stops working and its node ID cannot enrol again. */
    @Serializable
    @SerialName("revoke_node")
    data class RevokeNode(val nodeId: String, val ownerToken: String? = null) : ComputeRelayClientMessage

    /**
     * Lets one new device enrol. The relay gets only [codeHash] ([ComputeNodeAuth.inviteHash]); the person carries the code itself to
     * the new device. Answered with [ComputeRelayServerMessage.InviteCreated].
     */
    @Serializable
    @SerialName("create_invite")
    data class CreateInvite(val codeHash: String) : ComputeRelayClientMessage
}

@Serializable
sealed interface ComputeRelayServerMessage {
    @Serializable
    @SerialName("registered")
    data class Registered(
        val protocolVersion: Int = DISTRIBUTED_COMPUTE_PROTOCOL_VERSION,
        val nodeId: String,
        val onlineNodes: List<ComputeNodeDescriptor>,
    ) : ComputeRelayServerMessage

    @Serializable
    @SerialName("node_joined")
    data class NodeJoined(val node: ComputeNodeDescriptor) : ComputeRelayServerMessage

    @Serializable
    @SerialName("node_updated")
    data class NodeUpdated(val node: ComputeNodeDescriptor) : ComputeRelayServerMessage

    @Serializable
    @SerialName("node_left")
    data class NodeLeft(val nodeId: String) : ComputeRelayServerMessage

    @Serializable
    @SerialName("lease_accepted")
    data class LeaseAccepted(val leaseId: String) : ComputeRelayServerMessage

    /**
     * Sent after the replay of an origin's leases on register, even when there are none: a lease this node published
     * before this session and that was not replayed is one the relay no longer holds. Carries nothing.
     */
    @Serializable
    @SerialName("replay_complete")
    data object ReplayComplete : ComputeRelayServerMessage

    @Serializable
    @SerialName("sealed_lease_offered")
    data class SealedLeaseOffered(val routing: DistributedLeaseRouting, val sealed: SealedPayload) : ComputeRelayServerMessage

    @Serializable
    @SerialName("sealed_lease_progress")
    data class SealedLeaseProgress(val leaseId: String, val workerNodeId: String, val sealed: SealedPayload) : ComputeRelayServerMessage

    @Serializable
    @SerialName("sealed_lease_completed")
    data class SealedLeaseCompleted(
        val leaseId: String,
        val workerNodeId: String,
        val status: TaskRunStatus,
        val sealed: SealedPayload,
    ) : ComputeRelayServerMessage

    @Serializable
    @SerialName("lease_claimed")
    data class LeaseClaimed(
        val leaseId: String,
        val workerNodeId: String,
        val expiresAtEpochMillis: Long,
    ) : ComputeRelayServerMessage

    @Serializable
    @SerialName("lease_requeued")
    data class LeaseRequeued(
        val leaseId: String,
        val reason: String,
    ) : ComputeRelayServerMessage

    @Serializable
    @SerialName("lease_cancelled")
    data class LeaseCancelled(
        val leaseId: String,
        val reason: String? = null,
    ) : ComputeRelayServerMessage

    /** The pool's enrolled nodes, revoked ones included; sent on register and whenever they change. */
    @Serializable
    @SerialName("enrolled_nodes")
    data class EnrolledNodes(val nodes: List<EnrolledComputeNode>) : ComputeRelayServerMessage

    /** The invite with [codeHash] may be used once, until [expiresAtEpochMillis]. */
    @Serializable
    @SerialName("invite_created")
    data class InviteCreated(val codeHash: String, val expiresAtEpochMillis: Long) : ComputeRelayServerMessage

    @Serializable
    @SerialName("error")
    data class Error(
        val code: String,
        val message: String,
        val leaseId: String? = null,
    ) : ComputeRelayServerMessage
}

enum class DistributedLeasePhase {
    Publishing,
    Pending,
    Claimed,
    Running,
    Verifying,
    Completed,
    Failed,
    Cancelled,
}

data class DistributedLeaseState(
    val leaseId: String,
    val phase: DistributedLeasePhase,
    val workerNodeId: String? = null,
    val expiresAtEpochMillis: Long? = null,
    val progress: Float? = null,
    val progressMessage: String? = null,
    val artifacts: List<ArtifactRef> = emptyList(),
    val failureMessage: String? = null,
)
