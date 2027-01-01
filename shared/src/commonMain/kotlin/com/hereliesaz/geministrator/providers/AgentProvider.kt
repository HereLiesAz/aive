package com.hereliesaz.geministrator.providers

import com.hereliesaz.geministrator.domain.AcceptanceCriterion
import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.PromptReusePolicy
import com.hereliesaz.geministrator.domain.LeftOutKind
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.inference.CompoundInferenceContext
import com.hereliesaz.geministrator.inference.inferenceInvocationIdOf
import kotlinx.coroutines.flow.Flow

/** What losing this block, or part of it, is counted as. */
fun PromptContextBlock.leftOutKind(): LeftOutKind = when (provenance) {
    ContextProvenance.MemoryRecall -> LeftOutKind.Memory
    ContextProvenance.RepositoryContent -> LeftOutKind.Passages
    else -> LeftOutKind.Notes
}

enum class PromptCacheMode {
    Unsupported,
    ImplicitPrefix,
    ExplicitReusableContext,
    ExplicitBreakpoints,
    SessionScoped,
}

data class PromptCacheCapabilities(
    val modes: Set<PromptCacheMode> = setOf(PromptCacheMode.Unsupported),
    val reportsCacheUsage: Boolean = false,
)

data class AgentCapabilities(
    val supported: Set<AgentCapability>,
    val promptCaching: PromptCacheCapabilities = PromptCacheCapabilities(),
    val requiresEnvironmentPlanning: Boolean = false,
)

data class PromptContextBlock(
    val label: String,
    val content: String,
    /** Where this content came from (docs/THREAT_MODEL.md, "Context provenance"); null = unknown. */
    val provenance: ContextProvenance? = null,
)

data class PromptContext(
    val stablePrefix: List<PromptContextBlock> = emptyList(),
    val dynamicContext: List<PromptContextBlock> = emptyList(),
    val reusePolicy: PromptReusePolicy = PromptReusePolicy.ProviderDefault,
    val cacheNamespace: String? = null,
)

/**
 * Structural coordinates are metadata for orchestration services such as memory. They are not
 * provider instructions and should not be rendered into a model prompt unless a provider has a
 * specific reason to expose them.
 */
data class AgentOrchestrationContext(
    val projectId: ProjectId? = null,
    val workflowRunId: WorkflowRunId? = null,
    val workflowDefinitionId: WorkflowDefinitionId? = null,
    val taskDefinitionId: TaskDefinitionId? = null,
    val roleId: RoleDefinitionId? = null,
    /** The run's parent runs ([com.hereliesaz.geministrator.domain.WorkflowRun.parentWorkflowRunIds]). */
    val parentWorkflowRunIds: List<WorkflowRunId> = emptyList(),
    /**
     * The task's name ([com.hereliesaz.geministrator.domain.TaskDefinition.name]), null when the
     * workflow redacts objectives. Local Git checkpoints name it in their commit message.
     */
    val taskName: String? = null,
    /**
     * The identity of the repository the project is linked to
     * ([com.hereliesaz.geministrator.memory.memoryRepositoryKey]), null without one. Projects with the same one
     * share a repository memory collective.
     */
    val repositoryId: String? = null,
    /** The role's name as the keeper sees it, shown when a command of this task waits for a yes. */
    val roleName: String? = null,
    /** The hive's name as the keeper sees it, shown when a command of this task waits for a yes. */
    val projectName: String? = null,
)

data class AgentTaskRequest(
    val taskRunId: TaskRunId,
    val objective: String,
    val roleInstructions: String,
    val acceptanceCriteria: List<AcceptanceCriterion>,
    val contextArtifacts: List<ArtifactRef> = emptyList(),
    /** Artifact contract declared by the workflow for this task. */
    val requiredArtifacts: Set<ArtifactKind> = emptySet(),
    /** Capabilities the workflow selected this provider to exercise for this task. */
    val requiredCapabilities: Set<AgentCapability> = emptySet(),
    val repository: RepositoryRef? = null,
    /**
     * The tools a step's contract allows, by offer name: null for a task with no contract (the run's whole toolbox);
     * an empty list means no tool at all.
     */
    val allowedTools: List<String>? = null,
    val isolationHint: IsolationHint = IsolationHint.ProviderDefault,
    /** The one of [AgentProvider.choosableModels] the app chose for this task by its own record; null for the usual one. */
    val model: String? = null,
    val requirePlanApproval: Boolean = false,
    val promptContext: PromptContext = PromptContext(),
    /** What the queen assigned this task to work from; empty means the context it always got. */
    val resources: List<com.hereliesaz.geministrator.domain.TaskResource> = emptyList(),
    /** The runs whose artifacts an UpstreamArtifacts resource narrows retrieval to; null means no narrowing. */
    val resourceTaskRuns: Set<TaskRunId>? = null,
    val orchestrationContext: AgentOrchestrationContext = AgentOrchestrationContext(),
    /**
     * The stored memory nodes whose text is in [promptContext] after the context packer's selection. Set by the
     * gateway, never by a role; it is what the request carries, not proof the model read or used it.
     */
    val recalledMemoryAddresses: Set<String> = emptySet(),
    /** What was left out of this request, or cut, to fit: counts by kind for the run's record. Never written into a prompt. */
    val leftOut: Map<LeftOutKind, Int> = emptyMap(),
    val compoundInference: CompoundInferenceContext = CompoundInferenceContext.single(
        taskRunId = taskRunId,
        workflowRunId = orchestrationContext.workflowRunId,
        upstreamInvocationIds = contextArtifacts.mapNotNullTo(linkedSetOf()) {
            inferenceInvocationIdOf(it.metadata)
        },
        upstreamTaskRunIds = contextArtifacts.mapTo(linkedSetOf()) { it.taskRunId },
        upstreamArtifactIds = contextArtifacts.mapTo(linkedSetOf()) { it.id },
    ),
    /**
     * The Git commit holding the finished work this task builds on, in a linked Local repository; null to start from its committed HEAD.
     * A workflow sets it from the nearest finished tasks upstream, through reviews and approvals that made no commit of their own.
     */
    val upstreamCommit: String? = contextArtifacts.mapNotNull { it.headCommit() }.lastOrNull(),
)

/** The label of the prompt block that puts a run's step as its situation (docs/Procedural-Ecosystem.md, section A). */
const val SITUATION_PROMPT_LABEL: String = "Situation"

/**
 * The step's situation: what waits on it, what has been said and by whom, what is permitted and the form of the answer. Null for a
 * request that is not a run's step. A provider that writes its own prompt carries this in it.
 */
fun AgentTaskRequest.situation(): String? =
    promptContext.dynamicContext.firstOrNull { it.label == SITUATION_PROMPT_LABEL }?.content?.trim()?.takeIf(String::isNotEmpty)

/** The commit an artifact says its task's work is held in ([com.hereliesaz.geministrator.domain.ArtifactRef.metadata] `headCommit`), or null. */
internal fun ArtifactRef.headCommit(): String? = metadata["headCommit"]?.trim()?.takeIf(String::isNotEmpty)

enum class IsolationHint {
    ProviderDefault,
    DedicatedBranch,
    DedicatedWorkspace,
    Repoless,
}

data class AgentRunHandle(
    val providerRunId: ProviderRunId,
    /** What the provider's own rendering of the request leaves out or cuts to fit; empty when nothing, or when it cannot say. */
    val leftOut: Map<LeftOutKind, Int> = emptyMap(),
)

data class ProviderArtifact(
    val kind: ArtifactKind,
    val label: String,
    val uri: String? = null,
    val textContent: String? = null,
    val mediaType: String? = null,
    val metadata: Map<String, String> = emptyMap(),
)

sealed interface ProviderActionResult {
    data object Accepted : ProviderActionResult
    data class Rejected(val reason: String) : ProviderActionResult
}

sealed interface AgentEvent {
    val runId: ProviderRunId

    data class PlanGenerated(
        override val runId: ProviderRunId,
        val summary: String,
    ) : AgentEvent

    data class PlanApproved(
        override val runId: ProviderRunId,
    ) : AgentEvent

    /**
     * What the agent said. [asksKeeper] is set by a provider that knows the agent has stopped until the keeper answers this (an A2A task in
     * `input-required`): the message becomes the session's open question whatever its shape, as an `a2ui` request does by itself.
     */
    data class Message(
        override val runId: ProviderRunId,
        val content: String,
        val asksKeeper: Boolean = false,
    ) : AgentEvent

    /**
     * Reasoning the provider streams while it thinks, for providers that expose it (local models,
     * APIs with visible thinking). Memory watches it for recall triggers; it is not shown as output,
     * only as live activity in the creature's panel (`SessionActivityFeeds`), never persisted there.
     */
    data class Thinking(
        override val runId: ProviderRunId,
        val content: String,
    ) : AgentEvent

    /**
     * Provider-reported execution progress. [fraction] is normalized 0f..1f when the provider
     * exposes a real numeric value. Providers that only expose qualitative progress should leave
     * it null and still report [message].
     */
    data class Progress(
        override val runId: ProviderRunId,
        val message: String,
        val fraction: Float? = null,
    ) : AgentEvent {
        init {
            require(fraction == null || fraction in 0f..1f) {
                "Progress fraction must be normalized 0f..1f"
            }
        }
    }

    data class ArtifactProduced(
        override val runId: ProviderRunId,
        val artifact: ProviderArtifact,
    ) : AgentEvent

    /**
     * The agent did something that is not text, and the app saw it whole: an MCP tool call with its exact arguments and the server's
     * raw result ([ActionRecord]). It is memory's raw material for macros (docs/architecture/HABITS_AS_MEMORY.md): banked as an
     * Action part of the chat, whole. It follows the [Progress] line that announced the call and never replaces it.
     */
    data class ActionPerformed(
        override val runId: ProviderRunId,
        val action: ActionRecord,
    ) : AgentEvent

    data class Completed(
        override val runId: ProviderRunId,
    ) : AgentEvent

    data class Failed(
        override val runId: ProviderRunId,
        val reason: String,
    ) : AgentEvent

    /**
     * Optional telemetry from providers that expose token/cost/cache data. Never affects workflow
     * correctness — emit opportunistically, handle lossily.
     */
    data class UsageReported(
        override val runId: ProviderRunId,
        val inputTokens: Long? = null,
        val outputTokens: Long? = null,
        val costUsd: Double? = null,
        val cacheHitFraction: Float? = null,
        val latencyMillis: Long? = null,
        /**
         * True when the provider billed tokens it cannot price: [costUsd] is then null because the cost is
         * unknown, not because the run was free. A dollar cap does not treat such usage as zero.
         */
        val costUnknown: Boolean = false,
        /** Tokens a model call would have used and this run did not (a replayed habit); 0 for every ordinary run. */
        val tokensAvoided: Long = 0,
        /** The model id the request was sent to, when the provider knows it; null otherwise. Journaled as `ProviderUsageRecorded.model`. */
        val model: String? = null,
        /** SHA-256 (hex) and length of the request text as sent; never the text. Null when the provider cannot say. */
        val requestSha256: String? = null,
        val requestChars: Int? = null,
        /** Artifact text IDs sent in a successful generation; null is unreported, not semantic reliance. */
        val deliveredArtifactIds: Set<String>? = null,
        /**
         * True only when the provider rendered the task's whole prompt context into this successful request, with no
         * trimming or dropping of recalled memory. Default off: a provider that cannot say leaves memory delivery unknown.
         */
        val rendersPromptContextWhole: Boolean = false,
        /** What was cut to fit once the work had begun, beyond what [AgentRunHandle.leftOut] already said. */
        val leftOut: Map<LeftOutKind, Int> = emptyMap(),
    ) : AgentEvent {
        init {
            require(cacheHitFraction == null || cacheHitFraction in 0f..1f) {
                "Cache hit fraction must be normalized 0f..1f"
            }
        }
    }
}

interface AgentProvider {
    val id: AgentProviderId

    /** Exact currently configured model, when exposed by the provider; not inference attestation. */
    val configuredModelId: String? get() = null

    /**
     * The models the app may give a task to when the keeper left this Source's model as it comes, the usual one first; empty when the
     * model is not the app's to choose. The one it chose comes back in [AgentTaskRequest.model].
     */
    val choosableModels: List<String> get() = emptyList()

    /**
     * True for providers that must never be picked automatically: they run only where a role
     * prefers them or a task requires them by id (for example, an agent that reports too little
     * progress to drive a workflow).
     */
    val explicitOnly: Boolean get() = false

    /**
     * True when this provider runs only after a person approved a plan (a vendor CLI, which runs as the keeper on their computer).
     * The engine then holds its task at the plan gate whatever the step's own approval policy says, so the keeper sees what will
     * run and approves it, and nothing has to be switched on first.
     */
    val requiresApprovedPlan: Boolean get() = false

    /** [requiresApprovedPlan] for one request: a provider may run some steps (read-only, in an empty folder) without it. */
    suspend fun requiresApprovedPlanFor(request: AgentTaskRequest): Boolean = requiresApprovedPlan

    /** [enforcesToolFilter] for one step: a provider that cannot limit its tools in general may still do so for a step that allows none ([allowsNoTools]). */
    suspend fun enforcesToolFilterFor(allowsNoTools: Boolean): Boolean = enforcesToolFilter

    /**
     * How using this provider is paid for, so "use my subscriptions first" can prefer what costs nothing more: [ProviderBilling.Subscription]
     * for a vendor CLI running under the keeper's own login, [ProviderBilling.Free] for what answers on the keeper's own device or network,
     * [ProviderBilling.PerCall] for an API key that bills every call. A keyless Source is a free gateway; everything else is per call unless it says otherwise.
     */
    val billing: ProviderBilling get() = if (keyless) ProviderBilling.FreeGateway else ProviderBilling.PerCall

    /**
     * True when this provider answers with no key of the keeper's (a free keyless gateway). Automatic choice puts
     * such a provider behind every keyed one, and never moves a creature pinned to another provider onto it,
     * because what it is sent leaves the device for a service that may log it and that limits requests.
     */
    val keyless: Boolean get() = false

    /**
     * True when this provider offers a task only the tools the task's request allows ([AgentTaskRequest.allowedTools]).
     * A step that declares tools is never given to a provider that cannot say so: a vendor CLI or a remote agent
     * brings tools of its own.
     */
    val enforcesToolFilter: Boolean get() = false

    /**
     * What kind of work this provider does, which sets the queen's reasonable wait for it
     * ([com.hereliesaz.geministrator.workflow.DeadlinePolicy]); null when it is an ordinary hosted model.
     */
    val workKind: com.hereliesaz.geministrator.workflow.WorkKind? get() = null

    /**
     * True when [observe] is itself the paid work (a text provider's generation runs inside the flow). Collecting it a
     * second time would run, and bill, the work again, so the gateway never retries or re-collects such an observer: a
     * fault ends the session as failed. False (the default) for a provider whose observe only watches work that is
     * already running remotely, which is safe to resume.
     */
    val observeDrivesBilledWork: Boolean get() = false

    /**
     * True when [observe] reads finished answers from a store outside this process, so a session resumed after a restart
     * delivers the same answers again, word for word. The gateway then says so when one comes back different
     * ([com.hereliesaz.geministrator.workflow.ProviderResponseRecord]). False (the default) for a provider that may
     * write its answer anew.
     */
    val redeliversAnswers: Boolean get() = false

    suspend fun capabilities(): AgentCapabilities

    /**
     * Whether repository-capable work can be executed against this linked repository.
     * Providers whose repository support is source-specific should override this boundary.
     */
    suspend fun supportsRepository(repository: RepositoryRef?): Boolean = true

    /**
     * Engine-owned plan gate. A provider that does not plan inside its own run drafts the plan for a
     * [AgentTaskRequest.requirePlanApproval] task here, statelessly, before any run exists; the engine
     * holds the task at its approval gate and calls [start] only after approval, with the approved
     * plan in the request and [AgentTaskRequest.requirePlanApproval] false.
     *
     * Null (the default) means the provider plans natively inside its run (start → PlanGenerated →
     * [approvePlan]), as Jules does.
     */
    suspend fun draftPlan(request: AgentTaskRequest): String? = null

    /**
     * [draftPlan] with what drafting it spent, for a provider that is billed per token: the engine counts it
     * toward the task's role budget and the keeper's spend caps. The default has no usage to report.
     */
    suspend fun draftPlanWithUsage(request: AgentTaskRequest): ProviderPlanDraft? =
        draftPlan(request)?.let { ProviderPlanDraft(it) }

    suspend fun start(request: AgentTaskRequest): AgentRunHandle

    /**
     * Reconstruct provider-local session state for a persisted run after process restart.
     *
     * Remote-session providers may keep the default no-op behavior because [runId] is already
     * sufficient to reconnect. Stateless/one-shot providers can rebuild the local request envelope
     * and resume observation without allocating a new provider run.
     */
    suspend fun reconnect(
        runId: ProviderRunId,
        request: AgentTaskRequest,
        planGenerated: Boolean,
        planApproved: Boolean,
        planPreview: String? = null,
    ): ProviderActionResult = ProviderActionResult.Accepted

    fun observe(runId: ProviderRunId): Flow<AgentEvent>

    suspend fun sendMessage(
        runId: ProviderRunId,
        message: String,
    ): ProviderActionResult

    suspend fun approvePlan(runId: ProviderRunId): ProviderActionResult

    suspend fun cancel(runId: ProviderRunId): ProviderActionResult
}

/**
 * How a provider's use is paid for (see [AgentProvider.billing]); the order is the order "use my subscriptions first" prefers.
 * [Subscription] is a vendor CLI under the keeper's own login; [Free] answers on the keeper's own device or network at no charge;
 * [Unmetered] is a remote agent whose billing the app cannot see; [PerCall] bills every call to an API key; [FreeGateway] is a keyless
 * hosted gateway: free, but what it is sent leaves the device and may be logged, so it stays the last resort, as it always has.
 */
enum class ProviderBilling { Subscription, Free, Unmetered, PerCall, FreeGateway }
