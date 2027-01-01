package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.commands.CommandGrants
import com.hereliesaz.geministrator.workflow.improvement.runsJudgedPoor
import com.hereliesaz.geministrator.workflow.improvement.swarmMarks
import com.hereliesaz.geministrator.workflow.launchStamp
import com.hereliesaz.geministrator.domain.keeperName
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.workflow.improvement.standingOutcomes
import com.hereliesaz.geministrator.workflow.improvement.confidenceChecked
import com.hereliesaz.geministrator.workflow.improvement.confidenceOf
import com.hereliesaz.geministrator.workflow.improvement.verdictOn
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.hive_deleted_description
import com.hereliesaz.geministrator.resources.hive_deleted_name
import com.hereliesaz.geministrator.resources.rt_blocker_settled
import com.hereliesaz.geministrator.resources.rt_cannot_review_now
import com.hereliesaz.geministrator.resources.rt_changed_during_negotiation
import com.hereliesaz.geministrator.resources.rt_no_acceptable_revision
import com.hereliesaz.geministrator.resources.rt_no_planner
import com.hereliesaz.geministrator.resources.rt_no_review_role
import com.hereliesaz.geministrator.resources.rt_no_reviewer
import com.hereliesaz.geministrator.resources.rt_no_such_blocker
import com.hereliesaz.geministrator.resources.rt_no_workflow
import com.hereliesaz.geministrator.resources.rt_not_the_running_swarm
import com.hereliesaz.geministrator.resources.rt_only_running_more_steps
import com.hereliesaz.geministrator.resources.rt_only_running_replan
import com.hereliesaz.geministrator.resources.rt_paused_or_stopped
import com.hereliesaz.geministrator.resources.rt_plan_adds_nothing
import com.hereliesaz.geministrator.resources.rt_plan_not_approved
import com.hereliesaz.geministrator.resources.rt_queen_away
import com.hereliesaz.geministrator.resources.rt_revision_waits
import com.hereliesaz.geministrator.resources.rt_say_objection
import com.hereliesaz.geministrator.resources.rt_steps_not_accepted
import org.jetbrains.compose.resources.getString
import com.hereliesaz.geministrator.domain.ApprovalGateId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.isTerminal
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowKeeperPause
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.keepingAttempts
import com.hereliesaz.geministrator.domain.holding
import com.hereliesaz.geministrator.domain.isUntrusted
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.effectiveTokenBudget
import com.hereliesaz.geministrator.domain.promptInstructions
import com.hereliesaz.geministrator.domain.activeRoles
import com.hereliesaz.geministrator.domain.defaultRoleCollectionEntries
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.domain.normalized
import com.hereliesaz.geministrator.domain.resolveRoleCollection
import com.hereliesaz.geministrator.domain.roleCollectionEntries
import com.hereliesaz.geministrator.domain.requireStarterRoleCoverage
import com.hereliesaz.geministrator.events.WorkflowCreated
import com.hereliesaz.geministrator.events.UiEventRecorded
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.inference.LocalModelLibrary
import com.hereliesaz.geministrator.memory.MemoryEmbeddingModel
import com.hereliesaz.geministrator.distributed.ComputeDelegationTarget
import com.hereliesaz.geministrator.distributed.withRoleComputeDelegation
import com.hereliesaz.geministrator.distributed.withTaskComputeDelegation
import com.hereliesaz.geministrator.distributed.withWorkflowComputeDelegation
import com.hereliesaz.geministrator.persistence.PersistenceCorruptionException
import com.hereliesaz.geministrator.persistence.RepositoryWorkflowEventSink
import com.hereliesaz.geministrator.persistence.DurableWorkflowPersistence
import com.hereliesaz.geministrator.persistence.WorkflowPersistence
import com.hereliesaz.geministrator.orchestration.DeterministicLocalOrchestrationUtilities
import com.hereliesaz.geministrator.orchestration.LocalOrchestrationUtilityFamily
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.ProviderArtifact
import com.hereliesaz.geministrator.workflow.AgentProviderRegistry
import com.hereliesaz.geministrator.workflow.UiEventJournal
import com.hereliesaz.geministrator.duplex.DuplexSessionAttachment
import com.hereliesaz.geministrator.workflow.ApprovalGateCoordinator
import com.hereliesaz.geministrator.workflow.ApprovalGateKind
import com.hereliesaz.geministrator.workflow.ApprovalGateStatus
import com.hereliesaz.geministrator.workflow.DelegationEligibility
import com.hereliesaz.geministrator.workflow.DelegationKey
import com.hereliesaz.geministrator.workflow.DelegationPolicy
import com.hereliesaz.geministrator.workflow.GateDelegationContext
import com.hereliesaz.geministrator.workflow.HallMonitorGovernanceService
import com.hereliesaz.geministrator.workflow.LiveDefinitionEdit
import com.hereliesaz.geministrator.workflow.LiveEditMerge
import com.hereliesaz.geministrator.workflow.ProgressiveDelegationStore
import com.hereliesaz.geministrator.workflow.ManagedSessionFailure
import com.hereliesaz.geministrator.workflow.ManagedSessionGateway
import com.hereliesaz.geministrator.workflow.NestedWorkflowExecutorIntegration
import com.hereliesaz.geministrator.workflow.ProviderBackedManagedSessionGateway
import com.hereliesaz.geministrator.workflow.RoleSurfaceRuntimeRegistry
import com.hereliesaz.geministrator.workflow.SpendCaps
import com.hereliesaz.geministrator.workflow.roleTokensSpent
import com.hereliesaz.geministrator.workflow.reserveAutonomousAdvisory
import com.hereliesaz.geministrator.workflow.settleAutonomousAdvisory
import com.hereliesaz.geministrator.workflow.improvement.ImprovementSource
import com.hereliesaz.geministrator.workflow.improvement.ProposalStatus
import com.hereliesaz.geministrator.queen.QueenAction
import com.hereliesaz.geministrator.queen.queenAcceptRefused
import com.hereliesaz.geministrator.queen.queenCandidates
import com.hereliesaz.geministrator.queen.queenNewProposals
import com.hereliesaz.geministrator.queen.queenSettledRows
import com.hereliesaz.geministrator.queen.queenSignals
import com.hereliesaz.geministrator.queen.queenSuggestionNotes
import com.hereliesaz.geministrator.workflow.liftSpendPause
import com.hereliesaz.geministrator.workflow.StarterWorkflowFactory
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import com.hereliesaz.geministrator.workflow.ForkRequest
import com.hereliesaz.geministrator.workflow.TaskRerunPlanner
import com.hereliesaz.geministrator.workflow.TaskRerunRequest
import com.hereliesaz.geministrator.workflow.TimelineFork
import com.hereliesaz.geministrator.workflow.WorkflowApprovalService
import com.hereliesaz.geministrator.workflow.isHeldAtEnginePlanGate
import com.hereliesaz.geministrator.workflow.contextTaintGateId
import com.hereliesaz.geministrator.workflow.isHeldAtContextTaintGate
import com.hereliesaz.geministrator.workflow.WorkflowDefinitionPreparer
import com.hereliesaz.geministrator.workflow.WorkflowEngine
import com.hereliesaz.geministrator.workflow.WorkflowGraphValidator
import com.hereliesaz.geministrator.workflow.WorkflowLaunchService
import com.hereliesaz.geministrator.workflow.WorkflowRuntimeCoordinator
import com.hereliesaz.geministrator.workflow.cancelledRunView
import com.hereliesaz.geministrator.workflow.decisionTime
import com.hereliesaz.geministrator.workflow.definitionFor
import com.hereliesaz.geministrator.workflow.newestOf
import com.hereliesaz.geministrator.workflow.knownCostUsd
import com.hereliesaz.geministrator.workflow.WorkflowRunNestedWorkflowClient
import com.hereliesaz.geministrator.workflow.hasUnsettledFailure
import com.hereliesaz.geministrator.workflow.nestedDecision
import com.hereliesaz.geministrator.workflow.WorkflowRuntimeState
import com.hereliesaz.geministrator.workflow.awaitsNestedHumanApproval
import com.hereliesaz.geministrator.workflow.humanReadable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import com.hereliesaz.geministrator.persistence.previewBeside
import kotlinx.serialization.Serializable

sealed interface ApplicationRuntimeState {
    data object Loading : ApplicationRuntimeState
    data class NoProject(val roles: List<RoleDefinition> = emptyList()) : ApplicationRuntimeState
    data class NoRun(val project: Project, val roles: List<RoleDefinition> = emptyList()) : ApplicationRuntimeState
    data class Live(val presentation: LiveWorkflowPresentation) : ApplicationRuntimeState
    data class Disconnected(val message: String) : ApplicationRuntimeState
    data class ResumeFailed(val message: String, val isCorrupted: Boolean = false) : ApplicationRuntimeState
}

sealed class ApplicationRuntimeFailure(message: String, cause: Throwable? = null) : RuntimeException(message, cause) {
    class Disconnected(message: String, cause: Throwable? = null) : ApplicationRuntimeFailure(message, cause)
    class Resume(message: String, cause: Throwable? = null) : ApplicationRuntimeFailure(message, cause)
    class Corrupted(message: String, cause: Throwable? = null) : ApplicationRuntimeFailure(message, cause)
}

/* What these are asked for is decided in Rust (`rust/crates/aive-queen`, `residual`). */

@Serializable
private data class ResidualVoice(val agent: Boolean, val pin: String?, val sources: List<String>)

/** Whether a model may be called with nobody asking. */
private fun unattendedAllowed(uses: List<com.hereliesaz.geministrator.queen.ModelUse>): Boolean =
    com.hereliesaz.geministrator.queen.askQueenRules("residual.unattendedAllowed", uses.map { it.billsPerToken })

@Serializable
private data class ResidualStanding(val id: String, val status: TaskRunStatus?)

@Serializable
private data class ResidualReplan(val tasks: List<ResidualStanding>)

@Serializable
private data class ResidualReplanBrief(val currentState: String, val instruction: String)

@Serializable
private data class ResidualProposed(val title: String, val taken: List<String>)

class WorkflowRuntimePublisher {
    private val mutableState = MutableStateFlow<ApplicationRuntimeState>(ApplicationRuntimeState.Loading)
    val state: StateFlow<ApplicationRuntimeState> = mutableState.asStateFlow()

    fun publish(state: ApplicationRuntimeState) {
        mutableState.value = state
    }
}

class ApplicationRuntime private constructor(
    val persistence: WorkflowPersistence,
    val providerRegistry: AgentProviderRegistry,
    val sessionGateway: ManagedSessionGateway,
    val engine: WorkflowEngine,
    /** Makes the coordinator of one live run: a coordinator remembers the run it cycles, so no two runs share one. */
    private val newCoordinator: () -> WorkflowRuntimeCoordinator,
    private val linkedFolders: com.hereliesaz.geministrator.workflow.LinkedFolderTurns,
    val publisher: WorkflowRuntimePublisher,
    private val runtimeScope: CoroutineScope,
    private val roles: List<RoleDefinition>,
    internal val nestedWorkflows: WorkflowRunNestedWorkflowClient? = null,
    /** The keeper's approval habits and delegations; null turns progressive delegation off. */
    val delegations: ProgressiveDelegationStore? = null,
    /** How much the queen tells the keeper in Messages; read at each publish, so a change applies at the next cycle. */
    private val queenLevel: () -> com.hereliesaz.geministrator.queen.QueenLevel = { com.hereliesaz.geministrator.queen.QueenLevel.Quiet },
    /** Where her suggestions are kept (the one improvement ledger); null means she makes none. */
    internal val queenLedger: com.hereliesaz.geministrator.workflow.improvement.ImprovementStore? = null,
    /** The keeper's allowances, so she can say a run is close to its own. */
    private val queenCaps: () -> SpendCaps = { SpendCaps() },
    /** Shared by this runtime and all its child coordinators: one mutex for the durable evidence book. */
    internal val collectiveEvidence: com.hereliesaz.geministrator.queen.CollectiveEvidenceLedger,
    /** Append-only reward score and choice-outcome ledger for the Queen and app (docs/architecture/REWARD_LEARNING.md). */
    internal val queenScoreStore: com.hereliesaz.geministrator.workflow.improvement.QueenScoreStore? = null,
) {
    init {
        // Who is asked follows who is taken up; a history that cannot be read says nothing, and the usual role stands.
        providerRegistry.resonances = { runCatchingCancellable { resonanceBalances(null) }.getOrDefault(emptyMap()) }
    }

    /** This device's key for signing the project files it exports. */
    private val bundleKeys = com.hereliesaz.geministrator.workflow.BundleSigningKeyStore()

    /** What of each run was last scored, so an unchanged run is not read again. */
    private val scoredSignatures = mutableMapOf<String, Int>()
    /** The endings found in this process to have no Echo known, so their history is not read again. */
    private val confidenceUnknown = mutableSetOf<String>()
    /** Moves with each confidence written, so a list already on show reads it. */
    private val confidenceRevision = MutableStateFlow(0)
    internal val confidenceRevisions: kotlinx.coroutines.flow.StateFlow<Int> get() = confidenceRevision
    /** One backfill at a time: each reads the history before its swarm. */
    private val backfillMutex = Mutex()
    /** Serializes changes to kept roles, so a wake or a retirement cannot write over an edit made meanwhile. */
    private val roleMutex = Mutex()

    /** Scores what has changed, off the caller's lock: publishing is not suspending. */
    private fun scoreAsItHappens(definition: WorkflowDefinition, run: WorkflowRun) {
        if (queenScoreStore == null) return
        val signature = listOf(
            run.status, run.takeovers.map { it.approvedBy }, run.knownCostUsd(),
            run.taskRuns.values.map { Triple(it.taskDefinitionId.value, it.status, it.attempt) },
        ).hashCode()
        if (withPlatformLock(scoredSignatures) { scoredSignatures.put(run.id.value, signature) } == signature) return
        runtimeScope.launch {
            if (!scoreRun(definition, run)) withPlatformLock(scoredSignatures) { scoredSignatures.remove(run.id.value) }
        }
    }

    /** Appends what [run] has earned by now; false when it could not be read or written (the run is never affected). */
    private suspend fun scoreRun(definition: WorkflowDefinition, run: WorkflowRun): Boolean {
        val store = queenScoreStore ?: return true
        return try {
            val latest = persistence.runs.get(run.id)?.let { newestOf(run, it) } ?: run
            val events = persistence.events.forRun(run.id)
            // A history that cannot be read costs the confidence alone, never the scores.
            val confidence = try {
                resultConfidence(store, latest)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                null
            }
            store.append { state ->
                com.hereliesaz.geministrator.workflow.improvement.runScores(definition, latest, events, state, nowEpochMillis())
                    .copy(confidence = confidence)
            }
            if (confidence != null) confidenceRevision.update { it + 1 }
            true
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            false
        }
    }

    /**
     * The confidence to keep for [run]'s result (ResultConfidence.kt): null unless it completed, none is kept for this
     * ending yet, and the Echo of someone who did its steps is known.
     */
    private suspend fun resultConfidence(
        store: com.hereliesaz.geministrator.workflow.improvement.QueenScoreStore, run: WorkflowRun,
    ): com.hereliesaz.geministrator.workflow.improvement.ResultConfidence? {
        if (run.status != WorkflowRunStatus.Completed) return null
        val ended = com.hereliesaz.geministrator.workflow.improvement.endedSignature(run)
        if (store.state().confidences.any { it.runId == run.id.value && it.ended == ended }) return null
        val ending = "${run.id.value}|$ended"
        if (withPlatformLock(confidenceUnknown) { ending in confidenceUnknown }) return null
        val echo = echoAfter(run)
        val steps = run.taskRuns.values.filter { it.status == TaskRunStatus.Completed && it.byAgent }
            .mapNotNull { it.assignedRoleId?.let(echo::get) }
        val confidence = com.hereliesaz.geministrator.workflow.improvement.confidenceFromEcho(steps, placesOf(run))
        if (confidence == null) {
            withPlatformLock(confidenceUnknown) { confidenceUnknown.add(ending) }
            return null
        }
        return com.hereliesaz.geministrator.workflow.improvement.ResultConfidence(run.id.value, ended, confidence, nowEpochMillis())
    }

    /** Works out the confidence of a swarm that ended before one was kept for it, off the caller: [confidenceRevision] then moves. */
    private fun backfillConfidence(store: com.hereliesaz.geministrator.workflow.improvement.QueenScoreStore, run: WorkflowRun) {
        runtimeScope.launch {
            backfillMutex.withLock {
                try {
                    val confidence = resultConfidence(store, run) ?: return@withLock
                    store.append { com.hereliesaz.geministrator.workflow.improvement.QueenScoreBatch(confidence = confidence) }
                    confidenceRevision.update { it + 1 }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    // Left unknown; the next read tries again.
                }
            }
        }
    }

    /** The places [run]'s agents completed, with each line's reported model; empty where its definition is not kept. */
    private suspend fun placesOf(run: WorkflowRun): List<com.hereliesaz.geministrator.workflow.improvement.PlaceLines> {
        val definition = run.definitionSnapshot ?: persistence.definitionFor(run) ?: return emptyList()
        return com.hereliesaz.geministrator.workflow.improvement.placeLines(definition, run, reportedSessionModels(run, usageReports(run)))
    }

    /** How the less and the more confident results have held; null with no record or nothing to compare. */
    internal suspend fun confidenceChecked(): com.hereliesaz.geministrator.workflow.improvement.ConfidenceChecked? {
        val store = queenScoreStore ?: return null
        return try {
            val doubted = doubtedSwarms().keys
            store.state().confidenceChecked(doubted)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
    }

    /** Appends what [make] gives for a plan decision or a suggestion's answer. A failure is swallowed. */
    internal suspend fun recordScore(
        make: (com.hereliesaz.geministrator.workflow.improvement.QueenScoreState) ->
            com.hereliesaz.geministrator.workflow.improvement.QueenScoreBatch,
    ) {
        val store = queenScoreStore ?: return
        try {
            store.append(make)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // A score that cannot be written is lost; the keeper's decision still stands.
        }
    }

    /** What can be said of [runId]: null unless it has ended (and a record is kept), else the verdict that stands on it, if any. */
    internal suspend fun runStanding(runId: WorkflowRunId): RunStanding? {
        val store = queenScoreStore ?: return null
        return try {
            val run = persistence.runs.get(runId)?.takeIf { it.status.isTerminal() } ?: return null
            val state = store.state()
            val confidence = state.confidenceOf(runId.value)
            if (confidence == null && run.status == WorkflowRunStatus.Completed) backfillConfidence(store, run)
            RunStanding(state.verdictOn(runId.value), confidence, guestStanding(state, run))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
    }

    /** What the guest scorer made of [run], its creatures named, or null where it scored none. */
    private fun guestStanding(
        state: com.hereliesaz.geministrator.workflow.improvement.QueenScoreState, run: WorkflowRun,
    ): GuestStanding? {
        if (state.guestReviews.isEmpty()) return null
        val scoring = state.swarmMarks().guest[run.id.value] ?: return null
        val lines = scoring.marks.map { (roleId, mark) ->
            val role = run.roleSnapshot.firstOrNull { it.id == roleId } ?: BuiltInRoles.all.firstOrNull { it.id == roleId }
            GuestLine(role?.name ?: roleId.value, mark.points, mark.why.orEmpty())
        }
        return GuestStanding(scoring.poor, scoring.approved, lines)
    }

    /**
     * The keeper's verdict on the guest scorer's scoring of [runId], given or changed; true when it was written. The only
     * score a guest scorer has, so call it from the keeper's own control only.
     */
    internal suspend fun giveGuestVerdict(runId: WorkflowRunId, approved: Boolean): Boolean {
        val store = queenScoreStore ?: return false
        return try {
            var written = false
            store.append { state ->
                val verdict = com.hereliesaz.geministrator.workflow.improvement.guestVerdictFor(
                    state, runId.value, approved, nowEpochMillis(),
                )
                written = verdict != null
                com.hereliesaz.geministrator.workflow.improvement.QueenScoreBatch(guestVerdict = verdict)
            }
            if (written) swarmMarksChanged()
            written
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            false
        }
    }

    /** Counts verdicts given or changed, so what shows them reads again. */
    private val verdictRevision = MutableStateFlow(0)

    /** The swarms the keeper's latest verdict calls poor; empty with no record or one that cannot be read. */
    internal suspend fun poorSwarms(): Set<String> = swarmMarks().keeperPoor

    /** What every swarm's verdict and the queen's reviews come to now; empty with no record or one that cannot be read. */
    internal suspend fun swarmMarks(): com.hereliesaz.geministrator.workflow.improvement.SwarmMarks = try {
        queenScoreStore?.state()?.swarmMarks() ?: com.hereliesaz.geministrator.workflow.improvement.SwarmMarks()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        com.hereliesaz.geministrator.workflow.improvement.SwarmMarks()
    }

    /** [swarmMarks], again after each verdict or review. */
    internal fun swarmMarkChanges(): kotlinx.coroutines.flow.Flow<com.hereliesaz.geministrator.workflow.improvement.SwarmMarks> =
        verdictRevision.map { swarmMarks() }

    internal fun swarmMarksChanged() {
        verdictRevision.value += 1
    }

    /** The queen's earlier reviews, for when she sets up a swarm; empty with no record or one that cannot be read. */
    internal suspend fun swarmReviewsForPlanning(): List<String> = try {
        queenScoreStore?.state()?.let { state ->
            val doubted = doubtedSwarms()
            // For a swarm that fell short, its places say where to look first.
            val short = state.reviews.map { it.runId }.distinct().filter { it in doubted || state.verdictOn(it) == false }
            val places = short.mapNotNull { id ->
                persistence.runs.get(WorkflowRunId(id))?.let {
                    com.hereliesaz.geministrator.workflow.improvement.SwarmPlaces(id, placesOf(it))
                }
            }
            com.hereliesaz.geministrator.workflow.improvement.reviewsForPlanning(state, doubted, places)
        }.orEmpty()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        emptyList()
    }

    /** The endings she has been sent to review since the app opened, and the swarms she is reviewing now. */
    private val reviewsSent = mutableSetOf<String>()
    private val reviewsUnderWay = mutableSetOf<String>()

    /** Whether there is anyone to ask: a host that has not attached her, or has no way to, leaves reviews for the next one. */
    private val queenAttached: Boolean get() = disputeModelSource != null || disputeModels != null

    /** Sends her to the swarms that ended when nobody could ask her, or whose review the app's closing cut off. */
    private fun reviewWaitingSwarms() {
        val store = queenScoreStore ?: return
        runtimeScope.launch {
            try {
                val kept = store.state().reviews.mapTo(mutableSetOf()) { "${it.runId}|${it.ended}" }
                val live = liveRuns.value.mapTo(mutableSetOf()) { it.id }
                val waiting = com.hereliesaz.geministrator.workflow.improvement.owingReview(settledRunsBefore(null))
                    .filter { it.id !in live && WorkflowRunNestedWorkflowClient.nestingDepth(it.id) == 0 }
                waiting.zip(endingKeys(waiting))
                    .filter { (_, ending) -> ending !in kept }
                    .forEach { (run, _) -> queenReviewLocked(run) }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                appLog("Runtime", "Waiting reviews could not be read: ${failure.message ?: failure::class.simpleName}")
            }
        }
    }

    private fun reviewUnderWay(runId: String): Boolean = withPlatformLock(reviewsSent) { runId in reviewsUnderWay }

    /**
     * Sends the queen to review [run] once it has ended and the Antagonist is done with it, so its review is one she sees: once
     * for each ending while the app is open. False while it waits for the Antagonist, when the run is not to be let go.
     */
    private suspend fun queenReviewLocked(run: WorkflowRun): Boolean {
        if (queenScoreStore == null || !queenAttached || !run.status.isTerminal()) return true
        if (antagonistWatch.hasWork(run.id.value)) return false
        val id = run.id.value
        val ending = endingKey(run)
        val first = withPlatformLock(reviewsSent) { reviewsSent.add(ending).also { if (it) reviewsUnderWay.add(id) } }
        if (!first) return true
        launchQueenWork(id) {
            try {
                reviewEndedSwarms(run)
            } finally {
                withPlatformLock(reviewsSent) { reviewsUnderWay.remove(id) }
                swarmMarksChanged()
            }
        }
        return true
    }

    private fun endingKey(run: WorkflowRun): String = endingKeys(listOf(run)).single()

    private fun endingKeys(runs: List<WorkflowRun>): List<String> =
        runs.zip(com.hereliesaz.geministrator.workflow.improvement.endedSignatures(runs)) { run, ended -> "${run.id.value}|$ended" }

    /**
     * Whether an ended swarm's review is still being written or still to be sent for. Until it is in, nothing is retired,
     * and a host with no screen stays for it.
     */
    fun reviewsPending(): Boolean {
        // A turn of hers in hand keeps a host with no screen as a review does.
        if (withPlatformLock(queenTurns) { queenTurns.isNotEmpty() }) return true
        if (queenScoreStore == null || !queenAttached) return false
        val ended = endingKeys(com.hereliesaz.geministrator.workflow.improvement.owingReview(liveRuns.value.map { it.current.state.run }))
        return withPlatformLock(reviewsSent) { reviewsUnderWay.isNotEmpty() || ended.any { it !in reviewsSent } }
    }

    /** Moves with each verdict and review. */
    internal fun swarmRevisions(): kotlinx.coroutines.flow.StateFlow<Int> = verdictRevision

    /**
     * The keeper's verdict on an ended run, given or changed; true when it was written. Call it from the keeper's own control
     * only: the queen and the agents she directs are the scored party, so no tool or protocol of theirs may reach this.
     */
    internal suspend fun giveRunVerdict(runId: WorkflowRunId, approved: Boolean): Boolean {
        val store = queenScoreStore ?: return false
        return try {
            val run = persistence.runs.get(runId)?.takeIf { it.status.isTerminal() } ?: return false
            // Read first, so what its steps came to is on record for the verdict to reach.
            persistence.definitionFor(run)?.let { scoreRun(it, run) }
            val written = store.append {
                com.hereliesaz.geministrator.workflow.improvement.verdictScoreBatch(it, runId.value, approved, nowEpochMillis())
            }.isNotEmpty()
            if (written) {
                // A verdict can take back what silenced a creature.
                try {
                    wakeDormantRoles()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (failure: Exception) {
                    appLog("Dormancy", "Dormant roles could not be looked at: ${failure.message}")
                }
                verdictRevision.value += 1
            }
            written
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Her per-run breakdown for a planning packet. Her recent runs are read again first, so one that ended while it was not on
     * show (replaced, or across a restart) has its end scored. Empty with no ledger or one that cannot be read.
     */
    internal suspend fun scoreBreakdownForPlanning(): List<String> {
        val store = queenScoreStore ?: return emptyList()
        return try {
            val planned = store.state().scores
                .filter { it.area == com.hereliesaz.geministrator.workflow.improvement.ScoreArea.Plan }.map { it.runId }
            for (id in planned.takeLast(8)) {
                val run = persistence.runs.get(WorkflowRunId(id)) ?: continue
                val definition = persistence.definitionFor(run) ?: continue
                scoreRun(definition, run)
            }
            com.hereliesaz.geministrator.workflow.improvement.planningBreakdown(store.state().scores)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            emptyList()
        }
    }

    private data class QueenReview(
        val runId: String,
        val reportId: String,
        val loadedAtEpochMillis: Long,
        val state: HallMonitorPauseReviewState?,
    )

    /** Her rows in the ledger, as the cycle last read them, so publishing stays pure and never waits on the store. */
    private var queenProposals: List<com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal> = emptyList()

    /** What the queen consulted before planning each run launched here (memory only; the Story keeps the line). */
    private val researchRecords = RunBook<com.hereliesaz.geministrator.research.ResearchRecord>()

    internal fun rememberResearch(runId: String, record: com.hereliesaz.geministrator.research.ResearchRecord) {
        researchRecords.remember(runId, record)
    }

    /** What the queen found missing when she staffed each run launched here (memory only; she says it once in Messages). */
    private val queenMissing = RunBook<List<com.hereliesaz.geministrator.queen.Missing>>()

    internal fun rememberMissing(runId: String, missing: List<com.hereliesaz.geministrator.queen.Missing>) {
        if (missing.isEmpty()) return
        queenMissing.remember(runId, missing)
    }

    /** What she has said in Messages while following the keeper through the tutorial, per run (memory only; see [noteTutorial]). */
    private val queenTutorial = LinkedHashMap<String, List<com.hereliesaz.geministrator.queen.QueenNote>>()

    /** The id of the run on show now, for a caller that must keep speaking to this run later. */
    internal suspend fun currentRunId(): String? = runtimeMutex.withLock { current?.state?.run?.id?.value }

    internal fun queenLevelNow(): com.hereliesaz.geministrator.queen.QueenLevel = queenLevel()

    /**
     * One of her lines while she follows the keeper through the tutorial (progress, slower, the closing line saying the hive is theirs):
     * kept for the current run and shown in Messages at her level ([com.hereliesaz.geministrator.queen.tutorialNotesFor]). A string, never model text.
     */
    internal suspend fun noteTutorial(say: com.hereliesaz.geministrator.queen.TutorialSay, runId: String? = null) = runtimeMutex.withLock {
        // [runId] is the run the tutorial started on: a hive launched meanwhile must not receive its lines.
        val id = runId ?: current?.state?.run?.id?.value ?: return@withLock
        queenTutorial[id] = com.hereliesaz.geministrator.queen.tutorialNotesAfter(queenTutorial[id].orEmpty(), id, say)
        while (queenTutorial.size > 32) queenTutorial.remove(queenTutorial.keys.first())
        publishCurrent()
    }

    /**
     * Her own model was needed (the tutorial's start) and no Source could give one: one plain Messages line on the current run
     * ([com.hereliesaz.geministrator.queen.missingWhenQueenAway]), said once per run, leading to Connections. Returns false when there is no
     * current run to put it on, so the caller shows [QueenAwayNotice] instead of saying nothing.
     */
    internal suspend fun noteQueenAway(): Boolean = runtimeMutex.withLock {
        // No current run: nothing to put the line on. False tells the caller to say it somewhere else that is visible.
        val id = current?.state?.run?.id?.value ?: return@withLock false
        val known = queenMissing[id].orEmpty()
        val next = com.hereliesaz.geministrator.queen.missingWhenQueenAway(known)
        if (next.size == known.size) return@withLock true
        rememberMissing(id, next)
        publishCurrent()
        true
    }

    /**
     * Whether the reviewer may be asked now, as the keeper's caps and the Sources see it ([com.hereliesaz.geministrator.queen.planningMayCall]):
     * the reviewer's price from the price table, the real hourly spend (read only when an hourly cap is set) and the room on the
     * Sources it may ask. [callsSoFar] counts the planning calls already made.
     */
    internal suspend fun reviewGateFor(
        reviewer: com.hereliesaz.geministrator.orchestration.PlanReviewer,
        callsSoFar: Int,
    ): com.hereliesaz.geministrator.queen.CallDecision = directAdvisoryGateFor(reviewer.uses, callsSoFar)

    /** Plan review retains its original call quota; collective dialogue shares only the resource gate. */
    internal suspend fun directAdvisoryGateFor(
        uses: List<com.hereliesaz.geministrator.queen.ModelUse>, callsSoFar: Int,
    ): com.hereliesaz.geministrator.queen.CallDecision =
        advisoryGateFor(uses, planningCalls = callsSoFar)

    private suspend fun advisoryGateFor(
        uses: List<com.hereliesaz.geministrator.queen.ModelUse>, planningCalls: Int? = null,
    ): com.hereliesaz.geministrator.queen.CallDecision {
        val caps = queenCaps()
        val read = com.hereliesaz.geministrator.queen.priceRead(
            uses,
            com.hereliesaz.geministrator.providers.ModelPriceTable.Default,
            com.hereliesaz.geministrator.queen.PlanningLimits.MAX_INPUT_TOKENS.toLong(),
            com.hereliesaz.geministrator.queen.PlanningLimits.MAX_OUTPUT_TOKENS.toLong(),
        )
        val hourly = if (caps.hourlySpendCapUsd != null) {
            com.hereliesaz.geministrator.workflow.hourlySpend(persistence, nowEpochMillis(), null, com.hereliesaz.geministrator.workflow.AmbientSpendLedger.Shared)
        } else {
            com.hereliesaz.geministrator.workflow.HourlySpend(0.0, false)
        }
        val noRoom = providerRegistry.keylessWithoutRoom()
        val room = uses.isEmpty() || uses.any { it.sourceId !in noRoom }
        return if (planningCalls != null) com.hereliesaz.geministrator.queen.planningMayCall(
            com.hereliesaz.geministrator.queen.PlanningCaller.Reviewer, read.status, read.estimateUsd, caps, hourly, planningCalls, room,
        ) else com.hereliesaz.geministrator.queen.deliberationMayCall(read.status, read.estimateUsd, caps, hourly, room)
    }

    /**
     * Holds the reviewer's ideas beyond the requirements in the improvement ledger as suggestions for the NEXT run (source QueenKept):
     * records only, never applied to the running plan. A failure is swallowed; the run goes on.
     */
    internal suspend fun keepPlanSuggestions(rows: List<com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal>) {
        val ledger = queenLedger ?: return
        if (rows.isEmpty()) return
        try {
            ledger.merge { state ->
                state.copy(proposals = state.proposals + rows.filter { row -> state.proposals.none { it.id == row.id } })
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // The ideas are a courtesy to the next run; this one goes on.
        }
    }

    /** The ledger's rows as they stand, so ideas already kept are not written again; empty with no ledger. */
    internal suspend fun keptProposals(): List<com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal> =
        try {
            queenLedger?.state()?.proposals.orEmpty()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            emptyList()
        }

    /** What the planner named as the signs that each run's hive is reached (memory only; the default signs are checked when none are kept). */
    private val hiveSignBook = RunBook<List<com.hereliesaz.geministrator.queen.HiveSign>>()

    internal fun rememberHiveSigns(runId: String, signs: List<com.hereliesaz.geministrator.queen.HiveSign>) {
        if (signs.isEmpty()) return
        hiveSignBook.remember(runId, signs)
    }

    /**
     * What each run's hive still needs created or obtained (see queen/Blockers.kt). Kept in memory and written to the workflow
     * persistence's own durable settings at every change, so it survives a restart; read back once, the first time it is asked.
     */
    private val blockerBook = RunBook<List<com.hereliesaz.geministrator.queen.Blocker>>()
    private var blockerBookLoaded = false
    private val blockerStore: com.hereliesaz.geministrator.queen.BlockerStore by lazy {
        com.hereliesaz.geministrator.queen.BlockerStore(
            com.hereliesaz.geministrator.persistence.ChunkedStringSettings.unbounded(persistence.inferenceSettings),
        )
    }

    private fun loadBlockerBook() {
        if (blockerBookLoaded) return
        blockerBookLoaded = true
        try {
            blockerStore.load().forEach { (runId, blockers) -> blockerBook.rememberIfAbsent(runId, blockers) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // Unreadable blockers read as none; the run itself is untouched.
        }
    }

    private fun storeBlockers(runId: String, blockers: List<com.hereliesaz.geministrator.queen.Blocker>) {
        loadBlockerBook()
        blockerBook.remember(runId, blockers)
        try {
            blockerStore.save(blockerBook.snapshot())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // Not saved this time; the next change writes it again.
        }
    }

    /** What the parent runs of a new hive left unmet, open again and without a step (the carry-forward of queen/Blockers.kt). */
    internal fun carriedBlockers(parentRunIds: List<WorkflowRunId>): List<com.hereliesaz.geministrator.queen.Blocker> {
        loadBlockerBook()
        return parentRunIds.flatMap { com.hereliesaz.geministrator.queen.Blockers.carryForward(blockerBook[it.value].orEmpty()) }
    }

    /** Escalated steps already being repaired by the queen (`run:step:attempt`), shared by every collector that repairs one so two never rebuild the same step. */
    internal val repairsStarted = mutableSetOf<String>()

    /** The blockers of [runId] that are still unmet and have a starting template but no step yet (what the queen may give a step). */
    internal fun blockersWaitingForAStep(runId: String): List<com.hereliesaz.geministrator.queen.Blocker> {
        loadBlockerBook()
        return blockerBook[runId].orEmpty().filter { it.unmet && it.templateId != null && it.stepId == null }
    }

    internal fun rememberBlockers(runId: String, blockers: List<com.hereliesaz.geministrator.queen.Blocker>) {
        if (blockers.isEmpty()) return
        storeBlockers(runId, blockers)
    }

    /**
     * The run's blockers as the run stands now: what the queen and the Nanny found in the middle of it added, what its
     * creatures made resolved (see [com.hereliesaz.geministrator.queen.Blockers.live]). Saved when it changed.
     */
    private fun refreshBlockers(definition: WorkflowDefinition, run: WorkflowRun): List<com.hereliesaz.geministrator.queen.Blocker> {
        loadBlockerBook()
        val before = blockerBook[run.id.value].orEmpty()
        val after = com.hereliesaz.geministrator.queen.Blockers.live(
            before, definition, run, com.hereliesaz.geministrator.queen.nannyFindings(definition, run),
        )
        if (after != before) storeBlockers(run.id.value, after)
        return after
    }

    /** What she says about disputes she could not settle herself, per run (memory only; derived into Messages at each publish). */
    private val queenDisputes = RunBook<List<com.hereliesaz.geministrator.queen.QueenNote>>()

    /** What the Antagonist's own reviews have left for the cycle to apply to a run ([antagonistWatchLocked]). */
    internal val antagonistWatch = AntagonistWatch()

    /** What the queen changed herself and the values she set (ApplicationRuntimeAuthority.kt). */
    internal val authority = com.hereliesaz.geministrator.queen.AuthorityBook(persistence.inferenceSettings)

    /** Runs whose turn of hers is under way. */
    private val queenTurns = mutableSetOf<String>()

    private fun queenTurnUnderWay(runId: String): Boolean = withPlatformLock(queenTurns) { runId in queenTurns }

    /**
     * Gives her a turn over [run] each time more of its steps have ended, one at a time. With [endedToo] false a run she
     * never had a turn in is left alone: one that ended before she could act is not taken up again.
     */
    private fun queenTurnLocked(definition: com.hereliesaz.geministrator.domain.WorkflowDefinition, run: WorkflowRun, endedToo: Boolean = true) {
        if (!queenAttached) return
        val id = run.id.value
        if (!endedToo && !authority.hadTurn(id)) return
        if (queenTurnUnderWay(id) || !authorityCovers(definition, run)) return
        if (!authority.turnDue(id, run.taskRuns.values.count { it.status.isTerminal() })) return
        withPlatformLock(queenTurns) { queenTurns.add(id) }
        launchQueenWork(id) {
            try {
                takeQueenTurn(run.id)
            } finally {
                withPlatformLock(queenTurns) { queenTurns.remove(id) }
            }
        }
    }

    internal suspend fun liveDefinition(runId: WorkflowRunId): com.hereliesaz.geministrator.domain.WorkflowDefinition? =
        runtimeMutex.withLock { liveRun(runId)?.current?.definition }

    /**
     * How many steps of the live run [runId] may run at once, as she sets it. The run keeps it with its own copy of the
     * definition, so later swarms of the same hive start as the hive is saved. Null when done, else why not.
     */
    internal suspend fun queenSetAtOnce(runId: WorkflowRunId, number: Int): String? = holding(runId) { live ->
        if (live == null) return@holding getString(Res.string.rt_no_workflow)
        val snapshot = live.current
        val run = newestRun(snapshot.state.run)
        if (!live.unfinished || run.globalPause != null || run.spendPause != null || run.keeperPause != null) {
            return@holding getString(Res.string.rt_paused_or_stopped)
        }
        val changed = snapshot.definition.copy(
            concurrencyPolicy = snapshot.definition.concurrencyPolicy.copy(maxConcurrentTasks = number),
        )
        val next = run.copy(definitionSnapshot = changed)
        persistence.runs.put(next)
        live.commit(snapshot.copy(definition = changed, state = snapshot.state.copy(run = next)))
        publish(live)
        null
    }

    /** Shows what she just changed. */
    internal suspend fun queenRecorded() = runtimeMutex.withLock { publishCurrent() }

    /**
     * A change of hers to the steps of the live run [runId]. It meets the revision gate, and what the gate would reject or
     * hold for the keeper is not hers to make. [added] goes through [amendRunLocked]; otherwise a step not started takes
     * it, [reassigned] with its creature. Null when done, else why not.
     */
    internal suspend fun queenEditSteps(
        runId: WorkflowRunId,
        added: Boolean,
        reassigned: Pair<TaskDefinitionId, com.hereliesaz.geministrator.domain.RoleDefinitionId>? = null,
        edit: (List<com.hereliesaz.geministrator.domain.TaskDefinition>) -> List<com.hereliesaz.geministrator.domain.TaskDefinition>,
    ): String? = holding(runId) { live ->
        if (live == null) return@holding getString(Res.string.rt_no_workflow)
        val snapshot = live.current
        val run = newestRun(snapshot.state.run)
        if (!live.unfinished || run.globalPause != null || run.spendPause != null || run.keeperPause != null) {
            return@holding getString(Res.string.rt_paused_or_stopped)
        }
        val tasks = edit(snapshot.definition.tasks)
        // A step may have started while she thought: what has started stays as it was read.
        val was = snapshot.definition.tasks.associateBy { it.id }
        val notStarted = setOf(TaskRunStatus.Created, TaskRunStatus.Blocked, TaskRunStatus.Ready)
        if (tasks.any { task -> task != was[task.id] && run.taskRuns[task.id]?.status?.let { it !in notStarted } == true }) {
            return@holding getString(Res.string.rt_changed_during_negotiation)
        }
        val roles = run.roleSnapshot.filter(RoleDefinition::enabled)
        if (reassigned != null && roles.none { it.id == reassigned.second }) return@holding getString(Res.string.rt_changed_during_negotiation)
        when (val verdict = com.hereliesaz.geministrator.workflow.WorkflowRevisionGate.checkAmendment(snapshot.definition, tasks, roles, "queen")) {
            is com.hereliesaz.geministrator.workflow.WorkflowRevisionVerdict.Reject -> return@holding verdict.reasons.joinToString(" ")
            is com.hereliesaz.geministrator.workflow.WorkflowRevisionVerdict.NeedsKeeper ->
                return@holding verdict.findings.joinToString(" ") { it.message }
            com.hereliesaz.geministrator.workflow.WorkflowRevisionVerdict.Accept -> Unit
        }
        if (added) return@holding amendRunLocked(live, tasks)
        val merged = snapshot.definition.copy(tasks = tasks)
        val before = com.hereliesaz.geministrator.workflow.WorkflowGraphValidator.validate(snapshot.definition).toSet()
        val errors = com.hereliesaz.geministrator.workflow.WorkflowGraphValidator.validate(merged).filterNot { it in before }
        if (errors.isNotEmpty()) return@holding errors.joinToString(" ") { it.humanReadable() }
        val taskRuns = reassigned?.let { (task, role) ->
            run.taskRuns[task]?.let { run.taskRuns + (task to it.copy(assignedRoleId = role, assignedProviderId = null)) }
        } ?: run.taskRuns
        val followed = run.copy(definitionSnapshot = merged, taskRuns = taskRuns)
        persistence.runs.put(followed)
        live.commit(snapshot.copy(definition = merged, state = snapshot.state.copy(run = followed)))
        publish(live)
        null
    }

    /** Each run's takeover plea waiting on the keeper in Messages; set under the lock by [antagonistWatchLocked]. */
    internal val takeoverPleas = LinkedHashMap<String, WaitingPlea>()

    internal fun rememberDisputeNotes(runId: String, notes: List<com.hereliesaz.geministrator.queen.QueenNote>) {
        if (notes.isEmpty()) return
        queenDisputes.update(runId) { known -> (known.orEmpty() + notes).distinctBy { it.id }.takeLast(8) }
    }

    /**
     * Her model and the creatures' voices for disputes; null until the app wires one, and she is then away: a dispute goes to
     * the keeper in Messages (see [queenDisputeLocked]).
     */
    internal var disputeModels: DisputeModels? = null

    /**
     * Whether the person has turned the guest scorer on ([GuestScorerStore]); off until a host says otherwise. Read at each
     * ended swarm. Set it before [disputeModelSource], which sends waiting swarms to be reviewed at once.
     */
    var guestScorerOn: () -> Boolean = { false }

    /**
     * Builds her models for a dispute from the roles as they are now (see [com.hereliesaz.geministrator.queen.DisputeModelSource]); the app
     * sets it. Null, or a source that returns null, leaves her away. Wins over [disputeModels].
     */
    var disputeModelSource: com.hereliesaz.geministrator.queen.DisputeModelSource? = null
        set(value) {
            field = value
            if (value != null) {
                reviewWaitingSwarms()
                runtimeScope.launch { resumeTrainingRounds() }
            }
        }

    /** Where an adopted specialist's lessons are banked (the memory layer's per-role bank); null where there is no memory layer. */
    internal var roleLessonBank: RoleLessonBank? = null

    // --- The training round driver's hooks (ApplicationRuntimeTrainingDriver.kt): her models, pacing, caps and the ledger. ---

    /** Training runs whose Nanny ruling passed and was offered to the keeper: the only ones that may ever be adopted. */
    internal val trainingOffered = linkedSetOf<String>()

    /** Training runs this process already drives, so none is driven twice. */
    internal val trainingDriven = linkedSetOf<String>()

    internal fun keeperHourlyCapUsd(): Double? = queenCaps().hourlySpendCapUsd

    internal suspend fun activeRunId(): String? = runtimeMutex.withLock { current?.state?.run?.id?.value }

    /**
     * The stored roles as the keeper's selected generations resolve them ([com.hereliesaz.geministrator.template.LaunchRoles]): what
     * the queen's own calls speak as. For reading only: nothing made from these may be written back to the role store.
     */
    internal suspend fun rolesInEffect(): List<RoleDefinition> =
        com.hereliesaz.geministrator.template.LaunchRoles.resolve(activeRoles(resolveRoleCollection(persistence.roles.all())))

    /** Return the exact roster snapshot used to construct the training voices, not a later revision. */
    internal suspend fun trainingModels(): Pair<DisputeModels?, List<RoleDefinition>> {
        val source = disputeModelSource ?: return disputeModels to emptyList()
        val roles = rolesInEffect()
        return resolveDisputeModels(source, roles) to roles
    }

    private val collectiveChatMutex = Mutex()
    /** The disputes being settled at this moment, for the world's light; [raiseDispute] adds one when it begins and takes it away when it ends. */
    internal val disputesInProgress = MutableStateFlow<List<DisputeInProgress>>(emptyList())
    private val collectiveBackgroundJob = MutableStateFlow<Job?>(null)
    private val collectiveBackgroundChanges = MutableStateFlow(0L)
    internal val collectiveBackgroundRevision: StateFlow<Long> = collectiveBackgroundChanges.asStateFlow()
    private val collectiveConversations by lazy {
        com.hereliesaz.geministrator.queen.CollectiveConversationStore(persistence.inferenceSettings, ::nowEpochMillis)
    }

    private val collectiveProfiles get() = providerRegistry.specialistProfiles

    /** Configured text-only model factory. No managed-session tools or repository access. */
    internal var collectiveModelFor: ((String?) -> com.hereliesaz.geministrator.queen.QueenModel?)? = null

    internal suspend fun collectiveHistory() = collectiveConversations.list()

    /** Explicit local Keeper action only; use the stored transcript, never caller-supplied text. */
    internal suspend fun importCollectiveHistory(id: String): Int? = collectiveChatMutex.withLock {
        val conversation = collectiveConversations.get(id) ?: return@withLock null
        com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.promptContextProvider
            .importCollectiveHistory(id, conversation.historicalMemoryRequests(nowEpochMillis()))
    }
    /**
     * The stored conversation a transport's own thread id continues (its [transport] name and [externalId]), made on first use or
     * when the old one was deleted, so one dialogue keeps one identity across transports. No text is kept; a stored id is not reused
     * for another transport's label.
     */
    internal suspend fun collectiveConversationFor(transport: String, externalId: String): String {
        val known = providerRegistry.conversationAliases.resolve(transport, externalId)
        if (known != null && collectiveConversations.get(known) != null) return known
        val fresh = newCollectiveConversation().id
        providerRegistry.conversationAliases.bind(transport, externalId, fresh)
        return fresh
    }
    /** What joined sessions (on this computer or another) ask the collective; each session id keeps its own conversation. */
    internal val sessionDialogues: com.hereliesaz.geministrator.queen.SessionDialogues by lazy {
        com.hereliesaz.geministrator.queen.SessionDialogues(
            conversationFor = { sessionId -> collectiveConversationFor("session", sessionId) },
            conversationOf = { sessionId ->
                providerRegistry.conversationAliases.resolve("session", sessionId)?.let { collectiveConversations.get(it) }
            },
            advise = { question, id, askedBy -> collectiveAdvisory(question, id, askedBy = askedBy) },
            launch = { block -> runtimeScope.launch { block() } },
        )
    }
    internal suspend fun newCollectiveConversation() = collectiveChatMutex.withLock { collectiveConversations.create() }
    internal suspend fun setCollectiveAutomaticEvidence(id: String, enabled: Boolean): com.hereliesaz.geministrator.queen.CollectiveConversation? {
        collectiveBackgroundJob.value?.cancel()
        return collectiveChatMutex.withLock { collectiveConversations.setAutomaticEvidence(id, enabled) }
    }
    internal suspend fun setCollectiveBackgroundEvidence(id: String, enabled: Boolean): com.hereliesaz.geministrator.queen.CollectiveConversation? {
        collectiveBackgroundJob.value?.cancel()
        return collectiveChatMutex.withLock { collectiveConversations.setBackgroundEvidence(id, enabled) }
    }
    internal suspend fun deleteCollectiveConversation(id: String) {
        collectiveBackgroundJob.value?.cancel()
        collectiveChatMutex.withLock { collectiveConversations.delete(id) }
    }

    /**
     * One app-lifetime scan. Never queues behind a foreground conversation, never wakes an
     * unconsenting conversation, and reserves durable retry spacing before attempting inference.
     * The child may be cancelled by a foreground ask or a permission change without stopping
     * the app's scanning loop. Only known free routes are admitted below.
     */
    internal suspend fun reconsiderCollectiveEvidence() = coroutineScope {
        val wake = launch(start = CoroutineStart.LAZY) {
            if (!collectiveChatMutex.tryLock()) return@launch
            try {
                val candidates = collectiveConversations.list().filter { it.backgroundEvidenceDue(nowEpochMillis()) }
                    .sortedBy { it.lastBackgroundEvidenceAttempt ?: Long.MIN_VALUE }
                for (conversation in candidates) {
                    val observations = collectiveEvidence.linkedObservations(conversation.id, automatic = true, automaticOnly = true)
                    val question = observations.reconsiderationQuestion ?: continue
                    if (observations.automaticEvidenceIds.isEmpty() || observations.participantIds.isEmpty()) continue
                    val reserved = collectiveConversations.claimBackgroundEvidence(conversation.id) ?: continue
                    val result = collectiveAdvisoryLocked(question, reserved,
                        com.hereliesaz.geministrator.queen.DEFAULT_DELIBERATION_MILLIS,
                        observations, automaticReconsideration = true)
                    if (result.turns != reserved.turns) collectiveBackgroundChanges.value++
                    break
                }
            } finally {
                collectiveChatMutex.unlock()
            }
        }
        if (!collectiveBackgroundJob.compareAndSet(null, wake)) {
            wake.cancel()
            return@coroutineScope
        }
        try {
            wake.start()
            wake.join()
        } finally {
            collectiveBackgroundJob.compareAndSet(wake, null)
        }
    }

    internal suspend fun collectiveSpecialistProfiles() = collectiveProfiles.profiles()


    internal suspend fun peerRetention() = providerRegistry.peerRetention.choice()

    /** Applies at once to later expiry checks; no stored note is deleted by choosing. */
    internal suspend fun setPeerRetention(choice: com.hereliesaz.geministrator.workflow.PeerRetentionChoice) {
        providerRegistry.peerRetention.set(choice)
        providerRegistry.peerMailbox.setRetention(choice.millis)
    }

    /** What participants said persuaded them in disputes, oldest first (their own words; never scored). */
    internal suspend fun persuasionReports(caseKey: String? = null) = providerRegistry.persuasionStore.reports(caseKey)
    internal suspend fun openDissentDisputes() = providerRegistry.dissentStore.disputes()

    /** Only you close an objection; the entry's own party never does it here. */
    internal suspend fun resolveDissent(disputeKey: String, id: Int) = providerRegistry.dissentStore.resolveByKeeper(disputeKey, id)

    internal suspend fun provisionedSpecialists() = collectiveProfiles.provisioned()
    internal suspend fun specialistSkills() = collectiveProfiles.skills()

    /** How each creature's closed results stand, the most reliable first; empty without a score record. */
    internal suspend fun workerReliability(): List<com.hereliesaz.geministrator.workflow.improvement.WorkerReliability> =
        queenScoreStore?.state()?.standingOutcomes()?.reliabilityRanking().orEmpty()
    internal suspend fun specialistRestrictions() = collectiveProfiles.restrictions()

    /** The tools a role names in its own ceiling (empty when it names none); what the picker may offer. */
    internal suspend fun specialistRoleTools(roleId: String): List<String> =
        activeRoles(resolveRoleCollection(persistence.roles.all())).firstOrNull { it.id.value == roleId }?.toolCeiling.orEmpty()

    /** The roles a specialist can be provisioned as: id to the name the keeper reads. */
    internal suspend fun specialistRoleChoices(): List<Pair<String, String>> =
        activeRoles(resolveRoleCollection(persistence.roles.all())).map { it.id.value to it.keeperName() }.sortedBy { it.second }

    /** Keeper-initiated: keep only the [checked] tools of the identity's role (see [com.hereliesaz.geministrator.limitFromChoices]); narrowing only. */
    internal suspend fun restrictSpecialistTools(id: String, roleId: String, checked: Set<String>) {
        val (noTools, tools) = com.hereliesaz.geministrator.limitFromChoices(specialistRoleTools(roleId), checked)
        collectiveProfiles.restrict(id, noTools = noTools, tools = tools)
    }

    /** Keeper-initiated: limit one identity to no tools ([noTools]) or lift the limit. It can only narrow what the role and step allow. */
    internal suspend fun restrictSpecialist(id: String, noTools: Boolean) {
        collectiveProfiles.restrict(id, noTools = noTools)
    }

    /** Keeper-initiated naming of a specialist for an existing role; false for a blank name or an unknown role. No authority is conveyed. */
    internal suspend fun provisionSpecialist(name: String, roleId: String): Boolean {
        val role = activeRoles(resolveRoleCollection(persistence.roles.all())).firstOrNull { it.id.value == roleId } ?: return false
        if (name.isBlank()) return false
        collectiveProfiles.provision(name, role)
        return true
    }

    /** Who has written to whom between specialist instances, durably; observed events only. */
    internal suspend fun specialistRelationships() = collectiveProfiles.relationships()

    /** The newest observed peer events, oldest first, for the log and the inspector. */
    internal suspend fun cognitiveEvents(limit: Int = 50) = providerRegistry.cognitiveEvents.recent(limit)

    /** The events in one note's thread: the note, its replies, and their replies. */
    internal suspend fun cognitiveThread(noteId: String) = providerRegistry.cognitiveEvents.thread(noteId)

    /**
     * A dormant wake is an explicitly authorized one-shot text advisory call. A free grant
     * cannot incur paid usage. Paid calls require a separate grant, priced bounded adapter and
     * durable run/role reservation before generation; unknown outcomes retain that reservation.
     */
    private suspend fun answerDormantSpecialist(
        mail: com.hereliesaz.geministrator.workflow.PeerMail,
        authorized: suspend () -> Boolean,
    ): com.hereliesaz.geministrator.workflow.DormantSpecialistAnswer? {
        val provider = com.hereliesaz.geministrator.domain.AgentProviderId(mail.provider)
        val roster = activeRoles(resolveRoleCollection(persistence.roles.all()))
        val role = roster.singleOrNull { it.id.value == mail.recipientRole } ?: return null
        if (role.id == BuiltInRoles.Orchestrator.id ||
            !com.hereliesaz.geministrator.workflow.peerRoleIsEligible(role, provider)) return null
        val model = collectiveModelFor?.invoke(mail.provider) ?: return null
        val use = model.uses.singleOrNull()?.takeIf { it.sourceId == mail.provider } ?: return null
        if (mail.paidActivation != use.billsPerToken ||
            (mail.paidActivation != (role.effectiveTokenBudget() != null))) return null
        val bounded = if (mail.paidActivation) model as? com.hereliesaz.geministrator.queen.BoundedAdvisoryModel
            ?: return null else null
        val price = if (mail.paidActivation)
            com.hereliesaz.geministrator.providers.ModelPriceTable.Default.priceFor(use.sourceId, use.modelId)
                ?: return null else null
        suspend fun admitted(): Boolean {
            if (!authorized()) return false
            val run = liveRun(WorkflowRunId(mail.run))?.current?.state?.run ?: return false
            if (run.id.value != mail.run || run.projectId.value != mail.project ||
                run.status != WorkflowRunStatus.Running || run.globalPause != null || run.keeperPause != null ||
                run.spendPause != null || run.objectiveProvenance.isUntrusted() ||
                com.hereliesaz.geministrator.workflow.runCostTrip(run, queenCaps()) != null) return false
            val fresh = activeRoles(resolveRoleCollection(persistence.roles.all())).singleOrNull { it.id == role.id }
            return fresh == role && (fresh.effectiveTokenBudget() != null) == mail.paidActivation && queenCallAllowed() &&
                directAdvisoryGateFor(model.uses, 0) == com.hereliesaz.geministrator.queen.CallDecision.Allow &&
                authorized()
        }
        if (!admitted()) return null
        val id = com.hereliesaz.geministrator.queen.specialistInstanceId(role, model.uses)
        val guarded = if (bounded == null || price == null) {
            com.hereliesaz.geministrator.queen.cappedModel(model) { admitted() }
        } else object : com.hereliesaz.geministrator.queen.QueenModel {
            override val uses get() = model.uses
            override suspend fun answer(prompt: String): String {
                val input = bounded.advisoryInputUpperBound ?: return ""
                val output = bounded.advisoryOutputLimit
                    ?.coerceAtMost(com.hereliesaz.geministrator.queen.residualLimits.peerOutputLimit)?.takeIf { it > 0 } ?: return ""
                val modelId = use.modelId ?: return ""
                val pacing = com.hereliesaz.geministrator.queen.currentQueenCallContext()
                if (pacing != null && !pacing.awaitTurn(use.sourceId)) return ""
                if (!admitted()) return ""
                val reservation = com.hereliesaz.geministrator.domain.AutonomousAdvisoryCharge(
                    mail.id, role.id, use.sourceId, modelId, input, output.toLong(),
                    price.costUsd(input, output.toLong()), nowEpochMillis())
                val reserved = holding(WorkflowRunId(mail.run)) { live ->
                    if (!authorized()) return@holding false
                    if (live == null) return@holding false
                    val snapshot = live.current
                    val run = newestRun(snapshot.state.run)
                    if (run.id.value != mail.run || run.projectId.value != mail.project ||
                        run.status != WorkflowRunStatus.Running || run.globalPause != null || run.keeperPause != null ||
                        run.spendPause != null || run.objectiveProvenance.isUntrusted()) return@holding false
                    val fresh = activeRoles(resolveRoleCollection(persistence.roles.all())).singleOrNull { it.id == role.id }
                    if (fresh != role) return@holding false
                    val budget = fresh.effectiveTokenBudget() ?: return@holding false
                    val runBudget = run.roleSnapshot.singleOrNull { it.id == role.id }?.effectiveTokenBudget()
                    val caps = queenCaps()
                    val hourly = com.hereliesaz.geministrator.workflow.hourlySpend(persistence, nowEpochMillis(),
                        run.id, com.hereliesaz.geministrator.workflow.AmbientSpendLedger.Shared)
                    val next = run.reserveAutonomousAdvisory(reservation, minOf(budget, runBudget ?: budget), caps, hourly)
                        ?: return@holding false
                    persistence.runs.put(next)
                    live.commit(snapshot.copy(state = snapshot.state.copy(run = next)))
                    true
                }
                if (!reserved || !authorized()) return ""
                // The reservation itself is now counted, so recheck lifecycle and budget without
                // applying a second preflight price estimate to the already reserved call.
                val stillAdmitted = holding(WorkflowRunId(mail.run)) { live ->
                    val run = live?.current?.state?.run ?: return@holding false
                    val fresh = activeRoles(resolveRoleCollection(persistence.roles.all())).singleOrNull { it.id == role.id }
                    run.id.value == mail.run && run.projectId.value == mail.project &&
                        run.status == WorkflowRunStatus.Running && run.globalPause == null &&
                        run.keeperPause == null && run.spendPause == null && !run.objectiveProvenance.isUntrusted() &&
                        fresh == role && fresh.effectiveTokenBudget()?.let {
                            run.roleTokensSpent(role.id) <= it
                        } == true && com.hereliesaz.geministrator.workflow.runCostTrip(run, queenCaps()) == null &&
                        run.autonomousAdvisoryCharges.any { it == reservation }
                }
                if (!stillAdmitted || !queenCallAllowed() || !authorized()) return ""
                // No retry. Missing usage, provider error, cancellation or process death keeps the
                // durable reservation rather than claiming that ambiguous paid work cost nothing.
                val result = bounded.answerBounded(prompt, output)
                val usedInput = result.inputTokens ?: return ""
                val usedOutput = result.outputTokens ?: return ""
                if (usedInput < 0 || usedOutput < 0 || usedInput > Long.MAX_VALUE - usedOutput) return ""
                val actualCost = price.costUsd(usedInput, usedOutput,
                    result.cachedInputTokens?.takeIf { it in 0L..usedInput } ?: 0L)
                val settled = withContext(NonCancellable) {
                    holding(WorkflowRunId(mail.run)) { live ->
                        val run = if (live != null) newestRun(live.current.state.run)
                            else persistence.runs.get(WorkflowRunId(mail.run)) ?: return@holding false
                        val next = run.settleAutonomousAdvisory(mail.id, usedInput, usedOutput, actualCost, nowEpochMillis())
                            ?: return@holding false
                        persistence.runs.put(next)
                        live?.let { it.commit(it.current.copy(state = it.current.state.copy(run = next))) }
                        next.autonomousAdvisoryCharges.single { it.requestId == mail.id }.boundViolated.not()
                    }
                }
                return if (settled && authorized()) result.text else ""
            }
        }
        val voice = com.hereliesaz.geministrator.queen.voiceModel(guarded, role.name, role.promptInstructions())
        val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(listOf(mail.run))
        val caller = com.hereliesaz.geministrator.queen.pacedPerCall(
            memory.voice(voice, role.id.value, conversationId = mail.id, participantId = id),
            providerRegistry.sourcePacing,
        )
        val reply = caller.answer(com.hereliesaz.geministrator.queen.askQueenRules<String, String>(
            "residual.peerQuestion", com.hereliesaz.geministrator.control.ControlRedaction.scrub(mail.text)))
        val clean = com.hereliesaz.geministrator.queen.askQueenRules<String, String>(
            "residual.peerAnswer", com.hereliesaz.geministrator.control.ControlRedaction.scrub(reply))
        collectiveProfiles.observe(id, role.id.value, if (clean.isBlank())
            com.hereliesaz.geministrator.queen.SpecialistCallOutcome.Empty
        else com.hereliesaz.geministrator.queen.SpecialistCallOutcome.Answered)
        return clean.takeIf(String::isNotBlank)?.let {
            com.hereliesaz.geministrator.workflow.DormantSpecialistAnswer(id, it)
        }
    }

    /** Host-owned conversation history; an absent/deleted identity cannot be resumed. */
    internal suspend fun collectiveAdvisory(
        question: String, conversationId: String,
        timeBudgetMillis: Long = com.hereliesaz.geministrator.queen.DEFAULT_DELIBERATION_MILLIS,
        /** The label of the joined program that asks; null for the Keeper. */
        askedBy: String? = null,
        onAnswerSoFar: (suspend (String) -> Unit)? = null,
    ): com.hereliesaz.geministrator.queen.CollectiveConversation {
        collectiveBackgroundJob.value?.cancel()
        return collectiveChatMutex.withLock {
            val conversation = requireNotNull(collectiveConversations.get(conversationId))
            val observations = runCatchingCancellable { collectiveEvidence.linkedObservations(conversationId, automatic = conversation.automaticEvidence) }
            .onFailure { com.hereliesaz.geministrator.log.AppLog.record("evidence", "Linked observations unavailable: ${it::class.simpleName}") }
                .getOrDefault(com.hereliesaz.geministrator.queen.LinkedConversationObservations())
            collectiveAdvisoryLocked(question, conversation, timeBudgetMillis, observations, askedBy = askedBy, onAnswerSoFar = onAnswerSoFar)
        }
    }

    /** Caller owns collectiveChatMutex; no unattended call may use an unknown or paid route. */
    private suspend fun collectiveAdvisoryLocked(
        question: String,
        conversation: com.hereliesaz.geministrator.queen.CollectiveConversation,
        timeBudgetMillis: Long,
        observations: com.hereliesaz.geministrator.queen.LinkedConversationObservations,
        automaticReconsideration: Boolean = false,
        askedBy: String? = null,
        onAnswerSoFar: (suspend (String) -> Unit)? = null,
    ): com.hereliesaz.geministrator.queen.CollectiveConversation {
        require(question.isNotBlank() && question.length <= 1500)
        val conversationId = conversation.id
        val roster = rolesInEffect()
        val models = resolveDisputeModels()
        // Conversation identity is provenance/attention context only. Recall is collective.
        val recallBanks = listOf(conversationId)
        val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(recallBanks)
        val directory = runCatchingCancellable {
            com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.promptContextProvider
                .collectiveExpertise(recallBanks, question)
        }.getOrDefault(emptyList()).filter { match ->
            roster.any { it.id.value == match.roleId && it.executionSource == com.hereliesaz.geministrator.domain.RoleExecutionSource.Agent }
        }
        val capture = com.hereliesaz.geministrator.queen.CollectiveMemoryCapture(conversationId, question, ::nowEpochMillis,
            keeperAuthoredQuestion = !automaticReconsideration, askedByProgram = askedBy != null)
        var captureAvailable = true
        val evidenceIssue = collectiveEvidence.issueId()
        fun voice(role: com.hereliesaz.geministrator.domain.RoleDefinition, model: com.hereliesaz.geministrator.queen.QueenModel):
            com.hereliesaz.geministrator.queen.CollectiveVoice? {
            val speaks = com.hereliesaz.geministrator.queen.askQueenRules<ResidualVoice, Boolean>(
                "residual.voiceAllowed",
                ResidualVoice(
                    role.executionSource == com.hereliesaz.geministrator.domain.RoleExecutionSource.Agent,
                    role.preferredProviderId?.value,
                    model.uses.map { it.sourceId },
                ),
            )
            if (!speaks) return null
            val identity = com.hereliesaz.geministrator.queen.specialistInstanceId(role, model.uses)
            val wrapped = memory.voice(model, role.id.value, conversationId = conversationId, participantId = identity)
            return com.hereliesaz.geministrator.queen.CollectiveVoice(role.id.value,
                com.hereliesaz.geministrator.queen.pacedPerCall(wrapped, providerRegistry.sourcePacing), identity)
        }
        val queenRole = roster.singleOrNull { it.id == BuiltInRoles.Orchestrator.id }
        val facilitator = queenRole?.let { role -> models?.queen?.let { voice(role, it) } }
        try {
        val result = if (facilitator == null || models == null) {
            com.hereliesaz.geministrator.queen.CollectiveAnswer(null, emptyList(), listOf("Queen"),
                observationRecipientsMissing = observations.participantIds.sorted(),
                automaticEvidenceIds = observations.automaticEvidenceIds)
        } else {
            val specialists = com.hereliesaz.geministrator.queen.selectCollectiveSpecialists(
                question, roster, facilitator.model.uses, collectiveModelFor,
                models.voices, experience = directory, returningInstances = observations.participantIds,
                nowEpochMillis = nowEpochMillis(),
                verifiedSkills = run {
                    val skills = try { collectiveProfiles.skills() } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) { throw cancelled } catch (_: Exception) { emptyList() }
                    directory.associate { it.specialistId to com.hereliesaz.geministrator.queen.verifiedSkillCount(skills, it.specialistId, it.roleId) }
                },
            ).mapNotNull { (role, model) -> voice(role, model) }.filter { voice ->
                !automaticReconsideration || (voice.specialistId in observations.participantIds &&
                    unattendedAllowed(voice.model.uses))
            }
            com.hereliesaz.geministrator.queen.answerCollectively(
                question, conversation.context(), specialists, facilitator,
                admitRole = { voice ->
                    val current = rolesInEffect()
                        .singleOrNull { it.id.value == voice.role }
                    current != null && current == roster.singleOrNull { it.id.value == voice.role }
                },
                observeCall = { voice, outcome ->
                    voice.specialistId?.let { id -> collectiveProfiles.observe(id, voice.role, outcome) }
                },
                recordContribution = { voice, reply ->
                    withContext(NonCancellable) {
                        runCatchingCancellable { capture.record(voice, reply) }.onFailure {
                            captureAvailable = false
                            com.hereliesaz.geministrator.log.AppLog.record("memory", "Collective capture unavailable: ${it::class.simpleName}")
                        }
                        runCatchingCancellable {
                            collectiveEvidence.recordAdvisory(evidenceIssue, conversationId, question, voice, reply,
                                promptEvidenceIds = observations.evidenceIds, promptEvidenceRetractions = observations.retractionIds)
                        }.onFailure {
                            com.hereliesaz.geministrator.log.AppLog.record("evidence", "Could not retain advisory evidence: ${it::class.simpleName}")
                        }
                    }
                },
                recordCutOff = { voice, said ->
                    runCatchingCancellable { capture.record(voice, said, cutOff = true) }.onFailure {
                        com.hereliesaz.geministrator.log.AppLog.record("memory", "Collective capture unavailable: ${it::class.simpleName}")
                    }
                },
                directory = directory,
                timeBudgetMillis = timeBudgetMillis,
                observations = observations,
                automaticReconsideration = automaticReconsideration,
                onAnswerSoFar = onAnswerSoFar,
            ) { model, _ ->
                val wakeAllowed = !automaticReconsideration || (unattendedAllowed(model.uses) &&
                    collectiveConversations.get(conversationId)?.let { it.automaticEvidence && it.backgroundEvidence } == true)
                wakeAllowed && captureAvailable && models.mayCall() && queenCallAllowed() &&
                    advisoryGateFor(model.uses) == com.hereliesaz.geministrator.queen.CallDecision.Allow
            }
        }
        // A refused or wholly unavailable wake consumes its retry interval but adds no empty turn.
        return if (automaticReconsideration && result.assessments.isEmpty() && result.answer == null) conversation
        else requireNotNull(collectiveConversations.append(conversationId, question, result, automaticReconsideration, askedBy))
        } finally {
            // Already returned replies remain experience even if a later participant is cancelled.
            // Only local queue deposits run here; no model call or consolidation is awaited.
            withContext(NonCancellable) { capture.flush() }
        }
    }

    internal suspend fun republishState() {
        runtimeMutex.withLock { publishCurrent() }
    }

    /**
     * Runs [block] off the cycle as the queen's own work for [runId]: her calls keep the registry's per-Source pacing (a wait is
     * hers, bounded, never the keeper's) and a move to another Source goes into the Story of the run. A failure is swallowed.
     */
    internal fun launchQueenWork(runId: String, block: suspend () -> Unit) {
        val callContext = com.hereliesaz.geministrator.queen.QueenCallContext(
            pacing = providerRegistry.sourcePacing,
            onMoved = { from, to, why ->
                rememberDisputeNotes(runId, listOf(com.hereliesaz.geministrator.queen.sourceMovedNote(runId, from, to, why)))
                runtimeMutex.withLock { publishCurrent() }
            },
        )
        runtimeScope.launch(callContext) {
            try {
                block()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // The round's driver could not go on; the keeper still has the run and Messages.
            }
        }
    }

    /**
     * Carries what an ended run found to the next swarm: the Nanny's findings the queen did not use, and [extra] rows (given the
     * ledger's rows and the time). Nothing when the queen has no ledger. A failure is swallowed.
     */
    internal suspend fun carryEndedRunFindings(
        definition: WorkflowDefinition,
        run: WorkflowRun,
        extra: (List<com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal>, Long) -> List<com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal>,
    ) {
        val ledger = queenLedger ?: return
        try {
            val now = nowEpochMillis()
            carryNannyFindings(ledger, definition, run, now)
            val more = extra(ledger.state().proposals, now)
            if (more.isNotEmpty()) {
                ledger.merge { state -> state.copy(proposals = state.proposals + more.filter { m -> state.proposals.none { it.id == m.id } }) }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // Carrying forward is a courtesy to the next swarm.
        }
    }

    /** The disputes already raised (run and report), so each is raised once, also after a restart. */
    private val raisedDisputes = com.hereliesaz.geministrator.queen.RaisedDisputes(
        load = { DurableUiState.store.getString(RAISED_DISPUTES_KEY) },
        save = { DurableUiState.store.putString(RAISED_DISPUTES_KEY, it) },
    )

    private data class Current(
        val project: Project,
        val definition: WorkflowDefinition,
        val state: WorkflowRuntimeState,
    )

    private data class ViewingRun(
        val project: Project,
        val definition: WorkflowDefinition,
        val run: WorkflowRun,
        /** The run's hive was deleted: [definition] is a read-only stand-in and is never saved. */
        val deleted: Boolean = false,
    )

    /**
     * One run that is going on: its own state, coordinator, cycle and lock, so several progress side by side and stopping one
     * leaves the others. What they share (the Sources' pacing, the hourly spend, the ledgers) lives in the runtime.
     */
    private inner class LiveRun(val coordinator: WorkflowRuntimeCoordinator, first: Current) {
        val id: WorkflowRunId = first.state.run.id

        /** Held over a whole cycle and over every decision on this run, so neither commits over the other. */
        val lock = Mutex()

        /** Written under [lock] and [runtimeMutex]. A replaced attempt stays on the run ([keepingAttempts]). */
        @Volatile
        var current: Current = first
            set(next) {
                val run = next.state.run.keepingAttempts(field.state.run)
                field = if (run === next.state.run) next else next.copy(state = next.state.copy(run = run))
            }
        var cycleJob: Job? = null

        /** The freeze review the queen last read; refreshed by the cycle while frozen, so publishing stays pure. */
        var queenReview: QueenReview? = null
        var queenProposalsReadAt: Long = 0L

        /** Whether the end of this run already got its unthrottled suggestion pass (a finished run is not cycled again). */
        var queenTerminalRead: Boolean = false

        val unfinished: Boolean get() = !current.state.run.status.isTerminal()

        /** A decision on this run; on the run on show it also returns the screen from an earlier run to it. */
        fun commit(next: Current) {
            current = next
            if (this === shown) viewingRun = null
        }
    }

    private val liveRuns = MutableStateFlow<List<LiveRun>>(emptyList())

    /** The live run on show: what anything that names no run acts on. Changed under [runtimeMutex]. */
    @Volatile
    private var shown: LiveRun? = null
    private val current: Current? get() = shown?.current

    /** The coordinator of the run on show, or a fresh one when there is none. */
    val coordinator: WorkflowRuntimeCoordinator get() = shown?.coordinator ?: newCoordinator()

    /** Runs that ended while another was on show, for the trace export. */
    private val endedUnseen = MutableSharedFlow<WorkflowRun>(extraBufferCapacity = 32)

    /**
     * Serializes what changes which runs are live or which one is on show. Taken before a run's own lock, which is taken before
     * [runtimeMutex]; none is taken twice.
     */
    private val launchMutex = Mutex()

    /** Guards what the runs share and what is published. Never held over a run's cycle. */
    private val runtimeMutex = Mutex()

    /** Serializes the keeper's accepts and dismissals of the queen's suggestions (apart from [runtimeMutex], which their side effects take). */
    private val queenDecisionMutex = Mutex()
    /** Non-null while the UI is viewing a run that is not live; the live runs go on. */
    private var viewingRun: ViewingRun? = null
    val state: StateFlow<ApplicationRuntimeState> = publisher.state

    private val swarmsNow = MutableStateFlow<List<LiveWorkflowPresentation>>(emptyList())

    /**
     * Every live run as it stands, the one on show first (when there is one). [state] says what the screen shows; this is what to
     * follow when no run may be missed.
     */
    val liveSwarms: StateFlow<List<LiveWorkflowPresentation>> = swarmsNow.asStateFlow()

    private fun liveRun(id: WorkflowRunId): LiveRun? = liveRuns.value.firstOrNull { it.id == id }

    /** The runs that are live now: going on, or ended and still on show. */
    fun liveRunIds(): Set<WorkflowRunId> = liveRuns.value.mapTo(linkedSetOf()) { it.id }

    /** Runs [block] with the live run [runId] (the one on show when null; null when there is none) while no cycle of it commits. */
    private suspend fun <T> holding(runId: WorkflowRunId? = null, block: suspend (LiveRun?) -> T): T {
        fun pick() = if (runId == null) shown else liveRun(runId)
        while (true) {
            val run = pick()
            if (run == null) {
                runtimeMutex.withLock { if (pick() == null) return block(null) }
            } else {
                run.lock.withLock { runtimeMutex.withLock { if (pick() === run) return block(run) } }
            }
        }
    }

    /** Reads the run on show again from the store; at the start, brings back every run that was live. */
    suspend fun loadLatest() = load()

    /**
     * Makes the stored run [runId] live beside the others. It is put on show when [show], and also when nothing unfinished is on
     * show; otherwise it goes on in the background.
     */
    internal suspend fun startStored(runId: WorkflowRunId, show: Boolean = true) {
        if (show || current?.state?.run?.status?.isTerminal() != false) {
            load(show = runId)
        } else {
            launchMutex.withLock {
                val run = persistence.runs.get(runId) ?: error("Run ${runId.value} not found")
                val project = persistence.projects.get(run.projectId) ?: error("Project ${run.projectId.value} not found")
                adopt(project, run, show = false)
            }
        }
    }

    /**
     * Puts a run on show: [show], else the one already on show, else (at the start) one that was live, else the newest. [reread] also
     * reads the other live runs again, for a store whose contents were replaced.
     */
    private suspend fun load(show: WorkflowRunId? = null, reread: Boolean = false) = launchMutex.withLock {
        publisher.publish(ApplicationRuntimeState.Loading)
        try {
            val projects = persistence.projects.all()
            // A run whose hive was deleted is history only: it is never resumed, so startup skips it.
            val knownHives = persistence.definitions.all().mapTo(mutableSetOf()) { it.id }
            val stored = projects
                .flatMap { project ->
                    persistence.runs.byProject(project.id)
                        // A nested child belongs to its parent's run; it is never the run on screen.
                        .filter { it.workflowDefinitionId in knownHives && WorkflowRunNestedWorkflowClient.nestingDepth(it.id) == 0 }
                        .map { run -> project to run }
                }
                .associateBy { (_, run) -> run.id }
            liveRuns.value.filter { it.id !in stored }.forEach { retire(it) }

            val wereLive = if (restored) emptyList() else liveBook.load()
            // At the start one that is still going comes before one that had ended on show.
            // An archived hive is not what the app opens on.
            val opening = wereLive.mapNotNull { stored[it] }.filter { it.first.archivedAtEpochMillis == null }
                .let { live -> live.firstOrNull { !it.second.status.isTerminal() } ?: live.firstOrNull() }
            val target = listOfNotNull(show, shown?.id).firstNotNullOfOrNull { stored[it] } ?: opening
                ?: stored.values.filter { it.first.archivedAtEpochMillis == null }.maxByOrNull { (_, run) -> run.updatedAtEpochMillis }
            if (target == null) {
                restored = true
                val open = projects.filter { it.archivedAtEpochMillis == null }
                showNothing(
                    if (open.isEmpty()) {
                        ApplicationRuntimeState.NoProject(roles)
                    } else {
                        ApplicationRuntimeState.NoRun(
                            project = open.maxBy(Project::updatedAtEpochMillis),
                            roles = roles,
                        )
                    },
                )
                return@withLock
            }
            if (!restored) linkedFolders.keepOnly((wereLive + target.second.id + liveRunIds()).toSet())
            val others = if (reread) wereLive + liveRunIds() else wereLive
            for (id in others.distinct()) {
                val (project, run) = stored[id]?.takeIf { it.second.id != target.second.id } ?: continue
                try {
                    adopt(project, run, show = false)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (failure: Exception) {
                    appLog("Runtime", "Run ${id.value} could not go on: ${failure.message ?: failure::class.simpleName}")
                }
            }
            restored = true
            adopt(target.first, target.second, show = true)
        } catch (cancellation: CancellationException) {
            // A cancelled caller is not a failed load: what was showing keeps showing.
            restorePublishedState()
            throw cancellation
        } catch (failure: Throwable) {
            showFailure(failure)
        }
    }

    /**
     * Resumes [run] from the store into its place among the live runs (the one it has, or a new one), and puts it on show when
     * [show]. The caller holds [launchMutex].
     */
    private suspend fun adopt(project: Project, run: WorkflowRun, show: Boolean) {
        val storedDefinition = persistence.definitions.get(run.workflowDefinitionId)
            ?: error("Workflow definition ${run.workflowDefinitionId.value} was not found")
        val repairedDefinition = repairKnownNodeCreatureRigCycle(storedDefinition)
        if (repairedDefinition !== storedDefinition) {
            persistence.definitions.put(repairedDefinition)
        }
        // The run follows the hive it started with, not a later save under the same id.
        val definition = run.definitionSnapshot?.let(::repairKnownNodeCreatureRigCycle) ?: repairedDefinition
        checkProviderAnswers(run)
        val live = liveRun(run.id) ?: LiveRun(newCoordinator(), Current(project, definition, WorkflowRuntimeState(run)))
        live.lock.withLock {
            val runtimeState = try {
                live.coordinator.resume(run.id)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Throwable) {
                throw classifyResumeFailure(failure)
            }
            runtimeMutex.withLock {
                live.current = Current(project, definition, runtimeState)
                begin(live, show)
            }
        }
    }

    /** Adds [live] to the live runs if it is not there, shows it when [show], and starts its cycle. The caller holds [runtimeMutex]. */
    private fun begin(live: LiveRun, show: Boolean) {
        if (live !in liveRuns.value) liveRuns.value += live
        if (show) {
            shown = live
            viewingRun = null
        }
        saveLiveBook()
        publish(live)
        startCycling(live)
    }

    /** Starts a run that has just been stored, on show. The caller holds [launchMutex]. */
    private suspend fun beginNew(project: Project, definition: WorkflowDefinition, state: WorkflowRuntimeState) {
        // The stored hive is already unarchived (WorkflowLaunchService); the run's own copy must not archive it again.
        val hive = project.copy(archivedAtEpochMillis = null)
        runtimeMutex.withLock { begin(LiveRun(newCoordinator(), Current(hive, definition, state)), show = true) }
    }

    /** No run is on show any more; the live runs go on. */
    private suspend fun showNothing(state: ApplicationRuntimeState) = runtimeMutex.withLock {
        shown = null
        viewingRun = null
        saveLiveBook()
        publishSwarms()
        publisher.publish(state)
    }

    private suspend fun showFailure(failure: Throwable) = runtimeMutex.withLock {
        shown = null
        viewingRun = null
        publishSwarms()
        publishFailure(failure)
    }

    /** Whether the runs that were live when the app last closed have been brought back. */
    @Volatile
    private var restored = false
    private val liveBook by lazy { LiveRunBook(persistence.inferenceSettings) }

    /**
     * Keeps which runs are live, the one on show first, so all of them go on after a restart; not before the last ones were brought
     * back, which would lose them. The caller holds [runtimeMutex].
     */
    private fun saveLiveBook() {
        if (restored) liveBook.save((listOfNotNull(shown?.id) + liveRuns.value.map { it.id }).distinct())
    }

    suspend fun refresh() = loadLatest()

    /**
     * Runs [block] with the run on show under its lock, so a decision is built from the
     * current run (not a published snapshot or a historical view) and no cycle commits meanwhile.
     */
    internal suspend fun <T> withActiveRun(block: suspend (WorkflowRun) -> T): T =
        holding { live ->
            requireNotNull(live) { "No active workflow is loaded" }
            block(newestRun(live.current.state.run))
        }

    suspend fun loadRunHistory(): List<Pair<Project, List<WorkflowRun>>> {
        val projects = persistence.projects.all()
        return projects.map { project ->
            project to persistence.runs.byProject(project.id)
                .sortedByDescending(WorkflowRun::updatedAtEpochMillis)
        }.sortedByDescending { (project, runs) ->
            runs.firstOrNull()?.updatedAtEpochMillis ?: project.updatedAtEpochMillis
        }
    }

    /**
     * Puts the hive [projectId] away, or brings it back. Nothing is deleted: its swarms, evidence and memories stay as they are.
     * False when one of its swarms has not ended, or it is not stored.
     */
    suspend fun setHiveArchived(projectId: ProjectId, archived: Boolean): Boolean = launchMutex.withLock archiving@{
        val held = liveRuns.value.filter { it.current.project.id == projectId }
        if (archived && held.any { it.unfinished }) return@archiving false
        val stored = persistence.projects.get(projectId) ?: return@archiving false
        val project = stored.copy(archivedAtEpochMillis = if (archived) nowEpochMillis() else null)
        persistence.projects.put(project)
        // Runs in hand carry their own copy of the hive, which must not be written back over this one.
        for (live in held) live.lock.withLock { runtimeMutex.withLock { live.current = live.current.copy(project = project) } }
        runtimeMutex.withLock {
            viewingRun?.takeIf { it.project.id == projectId }?.let { viewingRun = it.copy(project = project) }
        }
        if (archived) {
            // What was allowed for the hive ends with it: restored, its agents' commands are asked about again.
            CommandGrants.Shared.forgetHive(projectId.value)
            runtimeScope.launch { runCatching { sendArchivedHives() } }
        }
        true
    }

    /**
     * Sends each archived hive not yet sent to the keeper's private repository, where one is switched on (docs/Private-Repository.md):
     * the `.ive` file, with anything shaped like a key masked, signed as an export from this device is.
     */
    suspend fun sendArchivedHives() {
        val durable = persistence as? DurableWorkflowPersistence ?: return
        if (PrivateRepositoryKeeper.repository == null) return
        persistence.projects.all()
            .filter { it.archivedAtEpochMillis != null && !PrivateRepositoryKeeper.archiveSent(it) }
            .forEach { project ->
                val encoded = com.hereliesaz.geministrator.control.ControlRedaction.scrubDocument(
                    durable.exportProjectFile(project.id, nowEpochMillis()),
                )
                PrivateRepositoryKeeper.sendArchive(
                    project, com.hereliesaz.geministrator.workflow.ExportedBundleSignature.seal(encoded, bundleKeys.keyBytes()),
                )
            }
    }

    /** Puts [runId] on show: a live run becomes the one the app acts on, any other is opened to look at. The other live runs go on. */
    suspend fun switchToRun(runId: WorkflowRunId) = launchMutex.withLock {
        runtimeMutex.withLock showing@{
            liveRun(runId)?.let { live ->
                begin(live, show = true)
                return@showing
            }
            try {
                val run = persistence.runs.get(runId)
                    ?: error("Run ${runId.value} not found")
                val project = persistence.projects.get(run.projectId)
                    ?: error("Project ${run.projectId.value} not found")
                val stored = persistence.definitions.get(run.workflowDefinitionId)
                checkProviderAnswers(run)
                viewingRun = ViewingRun(project, stored ?: deletedHiveStandIn(run, getString(Res.string.hive_deleted_name), getString(Res.string.hive_deleted_description)), run, deleted = stored == null)
                publishCurrent()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Throwable) {
                publishFailure(failure)
            }
        }
    }

    /** Clear any historical-run view and return to displaying the run on show. */
    suspend fun clearRunView() {
        runtimeMutex.withLock {
            viewingRun = null
            publishCurrent()
        }
    }

    /** Whether a live run of the hive [hiveId] has not finished; one waiting on a person counts. */
    fun isHiveRunning(hiveId: String): Boolean = liveRuns.value.any { it.unfinished && it.current.definition.id.value == hiveId }

    /** The live runs that have not finished, as they stand. */
    fun unfinishedRuns(): List<WorkflowRun> = liveRuns.value.filter { it.unfinished }.map { it.current.state.run }

    /** What the swarms are doing: whether a run is unfinished, and whether every such run waits on the keeper (the memory layer's sleep state). */
    fun swarmActivity(): Pair<Boolean, Boolean> {
        val going = liveRuns.value.filter { it.unfinished }
        return going.isNotEmpty() to
            (going.isNotEmpty() && going.all { it.current.state.run.status == com.hereliesaz.geministrator.domain.WorkflowRunStatus.AwaitingHuman })
    }

    /**
     * Cancels [runId] when it is live and unfinished (every unfinished task and provider session); the other live runs go on. False
     * when it is not live or has ended. For hosts outside the UI, such as the desktop A2A server (docs/A2A.md).
     */
    suspend fun cancelActiveRun(runId: WorkflowRunId): Boolean = holding(runId) { live ->
        if (live == null || !live.unfinished) return@holding false
        val active = live.current
        val cancelled = live.coordinator.cancel(active.project, active.definition, active.state, nowEpochMillis())
        live.commit(active.copy(state = cancelled))
        publish(live)
        true
    }

    suspend fun launchStarterWorkflow(
        projectName: String,
        objective: String,
        repository: RepositoryRef? = null,
        existingProject: Project? = null,
        /** Runs the new run continues (one) or merges (several); empty starts a new root lineage. */
        continuesWorkflowRunIds: List<WorkflowRunId> = emptyList(),
        /** Where [objective] came from; a remote agent's request is not the keeper's own typing. */
        objectiveProvenance: ContextProvenance = ContextProvenance.KeeperWritten,
    ) {
        launchMutex.withLock {
            val parents = requireKnownParentRuns(continuesWorkflowRunIds)
            val cleanProjectName = projectName.trim()
            val cleanObjective = objective.trim()
            require(cleanProjectName.isNotEmpty()) { "Project name is required" }
            require(cleanObjective.isNotEmpty()) { "Objective is required" }

            val normalizedRepository = repository?.normalized()
            val now = nowEpochMillis()
            val stamp = launchStamp(now)
            val project = existingProject?.copy(
                name = cleanProjectName,
                repository = normalizedRepository ?: existingProject.repository,
                updatedAtEpochMillis = now,
            ) ?: Project(
                id = ProjectId("project-$stamp"),
                name = cleanProjectName,
                repository = normalizedRepository,
                createdAtEpochMillis = now,
                updatedAtEpochMillis = now,
            )
            val launchRoles = activeRoles(roles)
            val definition = StarterWorkflowFactory.create(
                id = WorkflowDefinitionId("workflow-$stamp"),
                objective = cleanObjective,
                roles = launchRoles,
                repositoryLinked = project.repository != null,
            )
            val launchService = WorkflowLaunchService(
                preparer = WorkflowDefinitionPreparer(providerRegistry, launchRoles),
                persistence = persistence,
                eventSink = RepositoryWorkflowEventSink(persistence.events),
                roles = launchRoles,
            )
            val (prepared, runtimeState) = launchService.launch(
                project = project,
                definition = definition,
                workflowRunId = WorkflowRunId("run-$stamp"),
                objective = cleanObjective,
                nowEpochMillis = now,
                taskRunIdFactory = { id -> TaskRunId("run-$stamp-${id.value}") },
                parentWorkflowRunIds = parents,
                objectiveProvenance = objectiveProvenance,
            )

            beginNew(project, prepared, runtimeState)
        }
    }

    /**
     * Runs a finished run again from one of its tasks ([TaskRerunPlanner]): a new run in the same
     * project continues [sourceRunId]; the task (or, when [TaskRerunRequest.replacementOutput] is
     * given, only what follows it) and everything downstream start fresh, every other finished task
     * keeps its result, and the source run stays as it was. The new run is put on show.
     */
    suspend fun rerunFromTask(sourceRunId: WorkflowRunId, request: TaskRerunRequest) {
        launchMutex.withLock {
            // Rewinding a run that is still live: it is cancelled (what had finished keeps its result and
            // carries over; what was running starts again in the new run), then forked. The request is
            // checked against what the run will be once cancelled first, so a refused request leaves the
            // live run running.
            val stored = persistence.runs.get(sourceRunId)
                ?: error("Run ${sourceRunId.value} was not found")
            val storedProject = persistence.projects.get(stored.projectId)
                ?: error("Project ${stored.projectId.value} was not found")
            // A live run is followed by the definition it runs with, not by the saved copy, which a save may have changed.
            val definition = holding(sourceRunId) { live ->
                if (live == null || !live.unfinished) return@holding null
                val going = live.current
                val previewAt = nowEpochMillis()
                TaskRerunPlanner.fork(
                    definition = going.definition,
                    source = cancelledRunView(newestRun(going.state.run), previewAt),
                    request = request,
                    workflowRunId = WorkflowRunId("run-$previewAt"),
                    nowEpochMillis = previewAt,
                    taskRunIdFactory = { id -> TaskRunId("run-$previewAt-${id.value}") },
                    editedDefinitionId = WorkflowDefinitionId("workflow-$previewAt"),
                )
                val cancelled = live.coordinator.cancel(going.project, going.definition, going.state, nowEpochMillis())
                live.commit(going.copy(state = cancelled))
                publish(live)
                going.definition
            }
                ?: persistence.definitions.get(stored.workflowDefinitionId)
                ?: error("Workflow definition ${stored.workflowDefinitionId.value} was not found")
            val source = persistence.runs.get(sourceRunId)
                ?: error("Run ${sourceRunId.value} was not found")
            val now = nowEpochMillis()
            val stamp = launchStamp(now)
            val fork = TaskRerunPlanner.fork(
                definition = definition,
                source = source,
                request = request,
                workflowRunId = WorkflowRunId("run-$stamp"),
                nowEpochMillis = now,
                taskRunIdFactory = { id -> TaskRunId("run-$stamp-${id.value}") },
                editedDefinitionId = WorkflowDefinitionId("workflow-$stamp"),
            )
            installBranch(storedProject, definition, fork.definition, fork.run, fork.event, now)
        }
    }

    /**
     * Runs a run again from one tick of its journal with changed constraints ([TimelineFork]): a new run in the same project
     * continues [sourceRunId]; what had completed by [ForkRequest.parentTick] keeps its result, the rest starts fresh under the
     * new budgets, allowance and objective. The source run and its journal stay as they were, and a live source goes on beside the
     * branch, which is put on show.
     */
    suspend fun forkFromTick(sourceRunId: WorkflowRunId, request: ForkRequest) {
        launchMutex.withLock {
            val source = persistence.runs.get(sourceRunId)
                ?: error("Run ${sourceRunId.value} was not found")
            val storedProject = persistence.projects.get(source.projectId)
                ?: error("Project ${source.projectId.value} was not found")
            val definition = liveRun(sourceRunId)?.takeIf { it.unfinished }?.current?.definition
                ?: persistence.definitions.get(source.workflowDefinitionId)
                ?: error("Workflow definition ${source.workflowDefinitionId.value} was not found")
            val events = persistence.events.forRun(sourceRunId)
            val now = nowEpochMillis()
            val stamp = launchStamp(now)
            val fork = TimelineFork.fork(
                definition = definition,
                source = source,
                sourceEvents = events,
                request = request,
                workflowRunId = WorkflowRunId("run-$stamp"),
                nowEpochMillis = now,
                taskRunIdFactory = { id -> TaskRunId("run-$stamp-${id.value}") },
                forkedDefinitionId = WorkflowDefinitionId("workflow-$stamp"),
            )
            installBranch(storedProject, definition, fork.definition, fork.run, fork.event, now)
        }
    }

    /** Stores a rerun or fork, opens its journal with [event], and puts it on show. The caller holds [launchMutex]. */
    private suspend fun installBranch(
        storedProject: Project,
        definition: WorkflowDefinition,
        branchDefinition: WorkflowDefinition,
        branchRun: WorkflowRun,
        event: WorkflowEvent,
        now: Long,
    ) {
        val project = storedProject.copy(updatedAtEpochMillis = now, archivedAtEpochMillis = null)
        persistence.projects.put(project)
        if (branchDefinition.id != definition.id) persistence.definitions.put(branchDefinition)
        persistence.runs.put(branchRun)
        branchRun.taskRuns.values.flatMap(TaskRun::artifacts).forEach { persistence.artifacts.put(it) }
        val eventSink = RepositoryWorkflowEventSink(persistence.events)
        eventSink.append(
            WorkflowCreated(
                workflowRunId = branchRun.id,
                projectId = branchRun.projectId,
                workflowDefinitionId = branchRun.workflowDefinitionId,
                objective = branchRun.objective,
                occurredAtEpochMillis = now,
            ),
        )
        eventSink.append(event)

        val runProject = project.copy(repository = branchRun.repositorySnapshot ?: project.repository)
        beginNew(runProject, branchDefinition, WorkflowRuntimeState(branchRun))
    }

    /** Approves the step [taskDefinitionId] waiting in the live run [runId], or in the one on show when no run is named. */
    suspend fun approveTask(taskDefinitionId: TaskDefinitionId, runId: WorkflowRunId? = null) {
        holding(runId) { live ->
            approveTaskLocked(requireNotNull(live) { "No active workflow is loaded" }, taskDefinitionId, byDelegation = false)
        }
    }

    /**
     * Approves [taskDefinitionId]'s gate. [byDelegation] is true only when [approveDelegatedGatesLocked]
     * approves a plan gate the keeper delegated; everything else is the keeper's own decision.
     */
    private suspend fun approveTaskLocked(live: LiveRun, taskDefinitionId: TaskDefinitionId, byDelegation: Boolean) {
        val snapshot = live.current
        val taskRun = requireNotNull(snapshot.state.run.taskRuns[taskDefinitionId]) {
            "Task ${taskDefinitionId.value} has no runtime state"
        }
        if (taskRun.nestedDecision() != null) {
            require(!byDelegation) { "Nested approvals are never delegated" }
            // The gate lives in the child run; the next cycle carries the decision back up.
            val childRunId = requireNotNull(taskRun.externalRunId)
            val client = requireNotNull(nestedWorkflows) { "Nested workflows are unavailable" }
            val decided = if (taskRun.awaitsNestedHumanApproval()) {
                client.approvePendingHumanApproval(childRunId)
            } else {
                client.decidePending(childRunId) { point ->
                    approveIn(
                        Current(point.project, point.definition, point.state),
                        point.coordinator,
                        point.taskDefinitionId,
                        byDelegation = false,
                    )
                }
            }
            require(decided) { "Nested workflow run $childRunId has nothing waiting for approval" }
            return
        }
        val nextState = approveIn(snapshot, live.coordinator, taskDefinitionId, byDelegation)
        live.commit(snapshot.copy(state = nextState))
        publish(live)
    }

    /** The approval itself, in [snapshot]'s run (a live one, or a nested child) through that run's [coordinator]. */
    private suspend fun approveIn(
        snapshot: Current,
        coordinator: WorkflowRuntimeCoordinator,
        taskDefinitionId: TaskDefinitionId,
        byDelegation: Boolean,
    ): WorkflowRuntimeState {
        val task = requireNotNull(snapshot.definition.tasks.firstOrNull { it.id == taskDefinitionId }) {
            "Task ${taskDefinitionId.value} is not defined"
        }
        val taskRun = requireNotNull(snapshot.state.run.taskRuns[taskDefinitionId]) {
            "Task ${taskDefinitionId.value} has no runtime state"
        }
        require(taskRun.status == TaskRunStatus.AwaitingApproval) {
            "Task ${taskDefinitionId.value} is not awaiting approval"
        }

        // A decision never sorts before the run it decides, even if the clock stepped back (newestOf).
        val now = decisionTime(nowEpochMillis(), snapshot.state.run)
        val nextState = if (taskRun.isHeldAtContextTaintGate()) {
            // External-input gates are the keeper's own decision; never delegated.
            require(!byDelegation) { "External-input gates are never delegated" }
            // Held because its inputs include external content (ContextTaint.kt): approval is the
            // person's decision to let it act on them; the cycle then lets it run.
            val gateCoordinator = ApprovalGateCoordinator(
                repository = persistence.approvalGates,
                eventSink = RepositoryWorkflowEventSink(persistence.events),
            )
            val gateId = contextTaintGateId(snapshot.state.run.id, taskDefinitionId, taskRun.attempt)
            if (persistence.approvalGates.get(gateId) == null) {
                gateCoordinator.open(
                    id = gateId,
                    workflowRunId = snapshot.state.run.id,
                    taskDefinitionId = taskDefinitionId,
                    kind = ApprovalGateKind.SecurityRisk,
                    reason = taskRun.blockingReason?.message ?: "External inputs for '${task.name}'",
                    requiresHuman = true,
                    nowEpochMillis = now,
                )
            }
            val gate = requireNotNull(persistence.approvalGates.get(gateId))
            if (gate.status == ApprovalGateStatus.Pending || gate.status == ApprovalGateStatus.Applying) {
                gateCoordinator.decide(
                    id = gateId,
                    approved = true,
                    decidedByRoleId = null,
                    note = "Approved in application",
                    nowEpochMillis = now,
                )
            }
            coordinator.cycle(
                project = snapshot.project,
                definition = snapshot.definition,
                state = snapshot.state,
                nowEpochMillis = now,
                artifactIdFactory = ::artifactId,
            )
        } else if (taskRun.assignedProviderId != null) {
            // An engine-held plan has no provider session yet; approval only records the decision.
            val handle = if (taskRun.isHeldAtEnginePlanGate()) {
                null
            } else {
                requireNotNull(snapshot.state.handles[taskDefinitionId]) {
                    "Task ${taskDefinitionId.value} has no provider session to approve"
                }
            }
            val eventSink = RepositoryWorkflowEventSink(persistence.events)
            val gateCoordinator = ApprovalGateCoordinator(
                repository = persistence.approvalGates,
                eventSink = eventSink,
            )
            val approvalService = WorkflowApprovalService(
                gateRepository = persistence.approvalGates,
                gateCoordinator = gateCoordinator,
                sessionGateway = sessionGateway,
                failureEscalationDecisionStore = persistence,
            )
            val gateId = ApprovalGateId(
                "plan:${snapshot.state.run.id.value}:${taskDefinitionId.value}:${taskRun.attempt}",
            )
            val delegation = planGateDelegation(snapshot.definition, snapshot.state.run, taskDefinitionId)
            if (byDelegation) {
                // The single eligibility check runs again at the moment of approval.
                require(delegation != null && delegations?.isDelegated(delegation.key) == true) {
                    "Task ${taskDefinitionId.value}'s plan gate is not delegated"
                }
            }
            if (persistence.approvalGates.get(gateId) == null) {
                gateCoordinator.open(
                    id = gateId,
                    workflowRunId = snapshot.state.run.id,
                    taskDefinitionId = taskDefinitionId,
                    kind = ApprovalGateKind.PlanApproval,
                    reason = "Plan approval required for '${task.name}'",
                    requiresHuman = true,
                    nowEpochMillis = now,
                )
            }

            val decision = approvalService.approvePlan(
                gateId = gateId,
                handle = handle,
                decidedByRoleId = null,
                note = if (byDelegation) "Approved by delegation" else "Approved in application",
                nowEpochMillis = now,
                byDelegation = byDelegation,
            )
            if (!byDelegation && decision.status == ApprovalGateStatus.Approved && delegation != null) {
                delegations?.recordApproval(delegation.key, delegation.roleName)
            }
            val stateForCycle = if (decision.status == ApprovalGateStatus.Rejected) {
                snapshot.state.copy(handles = snapshot.state.handles - taskDefinitionId)
            } else {
                snapshot.state
            }
            coordinator.cycle(
                project = snapshot.project,
                definition = snapshot.definition,
                state = stateForCycle,
                nowEpochMillis = now,
                artifactIdFactory = ::artifactId,
            )
        } else {
            // Invariant 4 (docs/THREAT_MODEL.md): a HumanApproval task is always the keeper's own act.
            require(!byDelegation) { "Human approval tasks are never delegated" }
            require(task.effectiveExecutor() is TaskExecutor.HumanApproval) {
                "Task ${taskDefinitionId.value} is not a human approval gate"
            }
            // Built on the newest copy of the run, as every other decision is: a change someone else saved
            // since the last cycle is not written over.
            val run = newestRun(snapshot.state.run)
            val waiting = requireNotNull(run.taskRuns[taskDefinitionId]) { "Task ${taskDefinitionId.value} has no runtime state" }
            require(waiting.status == TaskRunStatus.AwaitingApproval) {
                "Task ${taskDefinitionId.value} is not awaiting approval"
            }
            // The plan gate opened for it when it began to wait is the same decision: it is decided here,
            // so it is not left Pending for a second approval that would have nothing to resume.
            val gateId = ApprovalGateId("plan:${run.id.value}:${taskDefinitionId.value}:${waiting.attempt}")
            persistence.approvalGates.get(gateId)
                ?.takeIf { it.status == ApprovalGateStatus.Pending || it.status == ApprovalGateStatus.Applying }
                ?.let {
                    ApprovalGateCoordinator(
                        repository = persistence.approvalGates,
                        eventSink = RepositoryWorkflowEventSink(persistence.events),
                    ).decide(
                        id = gateId,
                        approved = true,
                        decidedByRoleId = null,
                        note = "Approved in application",
                        nowEpochMillis = now,
                    )
                }
            WorkflowRuntimeState(
                run = engine.completeHumanApprovalTask(
                    definition = snapshot.definition,
                    run = run,
                    taskDefinitionId = taskDefinitionId,
                    nowEpochMillis = now,
                ),
                handles = snapshot.state.handles,
            ).also {
                coordinator.persist(snapshot.project, snapshot.definition, it)
            }
        }

        return nextState
    }

    /** The delegation [taskDefinitionId]'s plan gate falls under, or null when it can never be delegated. */
    private suspend fun planGateDelegation(
        definition: WorkflowDefinition,
        run: WorkflowRun,
        taskDefinitionId: TaskDefinitionId,
    ): PlanGateDelegation? {
        if (delegations == null) return null
        val task = definition.tasks.firstOrNull { it.id == taskDefinitionId } ?: return null
        val taskRun = run.taskRuns[taskDefinitionId] ?: return null
        val roleId = taskRun.assignedRoleId ?: task.roleId
        val role = roleId?.let { id ->
            run.roleSnapshot.firstOrNull { it.id == id } ?: roles.firstOrNull { it.id == id }
        }
        val executor = taskRun.executor
            ?: runCatchingCancellable { task.effectiveExecutor(role) }.getOrNull()
            ?: return null
        val providerId = taskRun.assignedProviderId
        val capabilities = providerId?.let { id ->
            try {
                providerRegistry.provider(id)?.capabilities()?.supported
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                null
            }
        }
        val eligibility = DelegationPolicy.eligibility(
            GateDelegationContext(
                gateKind = ApprovalGateKind.PlanApproval,
                executor = executor,
                role = role,
                requiredRoleAuthority = task.requiredRoleAuthority,
                providerId = providerId,
                providerCapabilities = capabilities,
                stepEffects = task.contract?.effects.orEmpty(),
            ),
        )
        return when (eligibility) {
            is DelegationEligibility.Eligible -> PlanGateDelegation(eligibility.key, role?.name ?: eligibility.key.roleId)
            is DelegationEligibility.Ineligible -> null
        }
    }

    private data class PlanGateDelegation(val key: DelegationKey, val roleName: String)

    /** The keeper rejected [taskDefinitionId]'s plan: its role's streak on that provider starts over. */
    internal fun recordPlanRejection(run: WorkflowRun, taskDefinitionId: TaskDefinitionId) {
        val store = delegations ?: return
        val taskRun = run.taskRuns[taskDefinitionId] ?: return
        val roleId = taskRun.assignedRoleId ?: return
        store.recordRejection(roleId.value, taskRun.assignedProviderId?.value)
    }

    /**
     * Approves every plan gate waiting on the keeper that the keeper delegated, each recorded as
     * approved by delegation. Eligibility is checked again for each, so a role that has since gained
     * a writing authority, or now runs on a provider that writes, asks again.
     */
    private suspend fun approveDelegatedGatesLocked(live: LiveRun) {
        val store = delegations ?: return
        if (store.state.value.delegations.isEmpty()) return
        val waiting = live.current.state.run.taskRuns.keys.toList()
        for (taskDefinitionId in waiting) {
            val snapshot = live.current
            if (snapshot.state.run.status.isTerminal()) return
            val taskRun = snapshot.state.run.taskRuns[taskDefinitionId] ?: continue
            if (taskRun.status != TaskRunStatus.AwaitingApproval || taskRun.assignedProviderId == null) continue
            if (taskRun.awaitsNestedHumanApproval()) continue
            val delegation = planGateDelegation(snapshot.definition, snapshot.state.run, taskDefinitionId) ?: continue
            if (!store.isDelegated(delegation.key)) continue
            try {
                approveTaskLocked(live, taskDefinitionId, byDelegation = true)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // The gate keeps waiting on the keeper, who can still decide it by hand.
            }
        }
    }

    /**
     * Lifts the active run's spend cap stop: its tasks return to where they were and stopped
     * sessions start again as a new attempt. A cap still reached stops the run again at its next check.
     */
    suspend fun liftSpendStop() {
        holding { live ->
            requireNotNull(live) { "No active workflow is loaded" }
            val snapshot = live.current
            val run = newestRun(snapshot.state.run)
            if (run.spendPause == null || run.status.isTerminal()) return@holding
            val lifted = liftSpendPause(run, decisionTime(nowEpochMillis(), run))
            persistence.runs.put(lifted)
            live.commit(snapshot.copy(state = WorkflowRuntimeState(lifted, emptyMap())))
            publish(live)
        }
    }

    /**
     * The keeper's pause of the live run [runId] (the one on show when null), or its resume (docs/Keepers-Room.md, Pause, change, resume).
     * Paused, nothing new starts; what is running finishes, and nothing is cancelled or parked, so
     * resuming starts nothing over. A run that has finished is left alone.
     */
    suspend fun setKeeperPause(paused: Boolean, runId: WorkflowRunId? = null) {
        holding(runId) { live ->
            requireNotNull(live) { "No active workflow is loaded" }
            val snapshot = live.current
            val run = newestRun(snapshot.state.run)
            if (run.status.isTerminal() || (run.keeperPause != null) == paused) return@holding
            val now = decisionTime(nowEpochMillis(), run)
            val updated = run.copy(
                keeperPause = if (paused) WorkflowKeeperPause(pausedAtEpochMillis = now) else null,
                updatedAtEpochMillis = now,
            )
            persistence.runs.put(updated)
            live.commit(snapshot.copy(state = WorkflowRuntimeState(updated, snapshot.state.handles)))
            publish(live)
        }
    }

    /**
     * An edit saved to the hive on screen reaches its live run (docs/Keepers-Room.md, Pause, change,
     * resume). Only a creature the run has not started (waiting, ready or about to retry) takes the
     * edit, its job and criteria, now, because the engine reads a task's definition when it starts it;
     * a creature that is running takes its time allowed alone (read each cycle, so a keeper can give a
     * slow one more time); a creature that is done, a creature's role, executor, condition and policies, and the
     * hive's shape stay as the run has them and change from the next run, as the saved copy in the
     * library: the runtime never writes its own copy over a saved one ([WorkflowRuntimeCoordinator.persist]).
     * Nothing is cancelled and nothing restarts. Returns how many creatures took an edit.
     */
    suspend fun applyLiveDefinitionEdit(edited: WorkflowDefinition, runId: WorkflowRunId? = null): Int = holding(runId) { live ->
        if (live == null) return@holding 0
        val snapshot = live.current
        val run = newestRun(snapshot.state.run)
        if (snapshot.definition.id != edited.id || run.status.isTerminal()) return@holding 0
        when (val merge = LiveDefinitionEdit.merge(snapshot.definition, edited, run)) {
            LiveEditMerge.Nothing -> return@holding 0
            is LiveEditMerge.Rejected -> {
                appLog("Live edit", merge.reason)
                return@holding 0
            }
            is LiveEditMerge.Merged -> {
                // The run records the hive it follows, so an edit it took survives a restart and a later
                // save of the library copy never changes what this run resumes against.
                val followed = run.copy(definitionSnapshot = merge.definition)
                persistence.runs.put(followed)
                live.commit(snapshot.copy(definition = merge.definition, state = snapshot.state.copy(run = followed)))
                publish(live)
                merge.taken
            }
        }
    }

    /**
     * The keeper holds, or releases, the output of one creature of the live run (docs/Ecology-and-the-Swarm.md, "The user holds, the user
     * releases"). Steps that start while it is held run without it; one that already has it keeps it. Only the run changes, not the
     * saved hive. Returns false when there is no such step in an unfinished run, or it already stands that way.
     */
    suspend fun setOutputHold(taskId: TaskDefinitionId, hold: Boolean): Boolean = holding { live ->
        if (live == null) return@holding false
        val snapshot = live.current
        val run = newestRun(snapshot.state.run)
        if (run.status.isTerminal()) return@holding false
        val changed = setTerrariumHold(snapshot.definition, taskId, hold) as? TerrariumDependencyEditResult.Applied ?: return@holding false
        // As a live edit does: the run records the hive it follows, so the hold survives a restart.
        val followed = run.copy(definitionSnapshot = changed.definition)
        persistence.runs.put(followed)
        live.commit(snapshot.copy(definition = changed.definition, state = snapshot.state.copy(run = followed)))
        publish(live)
        true
    }

    /**
     * Adds the staffed steps [extension] to the run on screen after the keeper approved the plan (docs/Keepers-Room.md), for a swarm
     * that asked for it by having the plan-approval step ([com.hereliesaz.geministrator.orchestration.RunExtension.GATE_STEP_ID]).
     * Only a swarm that is running or waiting on the keeper, not paused, frozen or stopped. The extension meets the validation any plan meets: the pure rules
     * of [com.hereliesaz.geministrator.orchestration.RunExtension.refusal] (every added step comes after the approval, none repeats an id),
     * `validateAgainst` through the factory that builds the steps, the requirements checklist's rules (a step that can change something
     * needs an approval before it), and the graph validator. A step already in the run is never changed. Returns null when the steps were
     * added, or why they were not (nothing is applied then). Never reachable from a remote interface: only the app calls it.
     */
    suspend fun extendRun(extension: List<com.hereliesaz.geministrator.orchestration.OrchestrationPlanStep>): String? = holding { live ->
        if (live == null) return@holding getString(Res.string.rt_no_workflow)
        val snapshot = live.current
        val run = newestRun(snapshot.state.run)
        if (run.status != WorkflowRunStatus.Running && run.status != WorkflowRunStatus.AwaitingHuman) return@holding getString(Res.string.rt_only_running_more_steps)
        if (run.globalPause != null || run.spendPause != null || run.keeperPause != null) return@holding getString(Res.string.rt_paused_or_stopped)
        val definition = snapshot.definition
        val currentSteps = com.hereliesaz.geministrator.orchestration.RunExtension.stepsOf(definition)
            ?: return@holding "A step of this swarm has no role, so it cannot be extended."
        val gateApproved = run.taskRuns[TaskDefinitionId(com.hereliesaz.geministrator.orchestration.RunExtension.GATE_STEP_ID)]?.status == TaskRunStatus.Completed
        com.hereliesaz.geministrator.orchestration.RunExtension.refusal(currentSteps, extension, gateApproved)?.let { return@holding it }
        val rolesNow = run.roleSnapshot.filter(RoleDefinition::enabled).ifEmpty { com.hereliesaz.geministrator.template.LaunchRoles.resolve(activeRoles(resolveRoleCollection(persistence.roles.all()))) }
        val inputs = com.hereliesaz.geministrator.orchestration.RequirementInputs(
            objective = run.objective,
            objectiveExternal = run.objectiveProvenance.isUntrusted(),
            roles = rolesNow,
            availableRoleIds = rolesNow.map { it.id.value }.toSet(),
            // Steps added to a swarm are held to the limit that stood when it was made.
            maxSteps = com.hereliesaz.geministrator.orchestration.Requirements.planSteps(EcologyValueBook.at(run.createdAtEpochMillis)),
        )
        com.hereliesaz.geministrator.orchestration.RunExtension.introducedProblem(inputs, currentSteps, extension)?.let { return@holding it }
        val packet = com.hereliesaz.geministrator.orchestration.OrchestrationPacket(
            objective = run.objective,
            currentState = "extend-run",
            availableAgents = rolesNow.map { role ->
                com.hereliesaz.geministrator.orchestration.OrchestrationRole(role.id.value, role.name, role.authorities.map { it.name }.sorted())
            },
            instruction = "Add the staffed steps to the run after the user approved the plan.",
        )
        val built = try {
            com.hereliesaz.geministrator.workflow.OrchestratedWorkflowFactory.create(
                id = definition.id,
                objective = run.objective,
                plan = com.hereliesaz.geministrator.orchestration.OrchestrationPlan(currentSteps + extension),
                packet = packet,
                roles = rolesNow,
                templates = com.hereliesaz.geministrator.template.DeviceTemplates.catalog(),
            )
        } catch (failure: IllegalArgumentException) {
            com.hereliesaz.geministrator.log.AppLog.record("Runtime", "Steps not accepted: ${failure.message}")
            return@holding failure.message?.takeIf { isPlainReason(it) } ?: getString(Res.string.rt_steps_not_accepted)
        }
        val appended = com.hereliesaz.geministrator.orchestration.RunExtension.append(definition, built, extension.map { it.id }.toSet())
        val ready = when (appended) {
            is com.hereliesaz.geministrator.orchestration.RunExtension.Appended.Refused -> return@holding appended.reason
            is com.hereliesaz.geministrator.orchestration.RunExtension.Appended.Ready -> appended
        }
        val now = decisionTime(nowEpochMillis(), run)
        val fresh = com.hereliesaz.geministrator.workflow.WorkflowRunFactory.create(
            definition = ready.definition,
            workflowRunId = run.id,
            projectId = run.projectId,
            objective = run.objective,
            nowEpochMillis = now,
            taskRunIdFactory = { id -> TaskRunId("${run.id.value}:${id.value}:extend") },
            roles = rolesNow,
            parentWorkflowRunIds = run.parentWorkflowRunIds,
            objectiveProvenance = run.objectiveProvenance,
        )
        // Every step already in the run keeps its own state; only the added steps take a new one.
        val taskRuns = fresh.taskRuns.mapValues { (id, added) -> run.taskRuns[id] ?: added }
        val followed = com.hereliesaz.geministrator.workflow.WorkflowRunFactory.refreshReadiness(
            definition = ready.definition,
            run = run.copy(taskRuns = taskRuns, definitionSnapshot = ready.definition, updatedAtEpochMillis = now),
            nowEpochMillis = now,
        )
        persistence.runs.put(followed)
        live.commit(snapshot.copy(definition = ready.definition, state = snapshot.state.copy(run = followed)))
        publish(live)
        null
    }

    /**
     * Amends the run on screen that has already started to the task list [tasks] (see [com.hereliesaz.geministrator.workflow.RunAmend]):
     * added steps, and changes to steps that have not started, never a running or settled one. Returns null when it was applied, or
     * why it was not (nothing changes then). Only the app calls it; no remote interface reaches it.
     */
    suspend fun amendRun(tasks: List<com.hereliesaz.geministrator.domain.TaskDefinition>): String? = holding { live ->
        if (live == null) getString(Res.string.rt_no_workflow) else amendRunLocked(live, tasks)
    }

    /** What the revision gate said needs the keeper's eye in amendments made to a run (advisory; kept for the app's lifetime, newest last). */
    private val revisionAdvisories = mutableMapOf<String, List<String>>()

    suspend fun revisionAdvisoriesOf(runId: WorkflowRunId): List<String> = runtimeMutex.withLock { revisionAdvisories[runId.value].orEmpty() }

    private val planningContexts = com.hereliesaz.geministrator.orchestration.RunPlanningContexts<
        com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime, com.hereliesaz.geministrator.orchestration.PlanReviewer>()

    /** Keeps the planner and reviewer a launch used for the run now on screen, so Re-plan can ask the same ones. */
    internal fun retainPlanningForCurrentRun(
        planner: com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime,
        reviewer: com.hereliesaz.geministrator.orchestration.PlanReviewer?,
    ) {
        val runId = current?.state?.run?.id?.value ?: return
        if (reviewer != null) planningContexts.retain(runId, planner, reviewer)
    }

    /**
     * The keeper pressed Re-plan on [runId]: uses the planner and reviewer that launch kept, or, for a run resumed after a
     * restart, [fallbackPlanner] and [fallbackReviewer] (built from the same provider settings the launch uses). Returns null
     * when steps were added, or why not. Never called automatically: a re-plan spends budget.
     */
    suspend fun replanRun(
        runId: WorkflowRunId,
        fallbackPlanner: com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime?,
        fallbackReviewer: com.hereliesaz.geministrator.orchestration.PlanReviewer?,
    ): String? {
        val live = liveRun(runId)?.current?.state?.run?.let { newestRun(it) }
        if (live == null) return getString(Res.string.rt_not_the_running_swarm)
        val kept = planningContexts.lookup(runId.value) { live.status == WorkflowRunStatus.Running }
        val planner = kept?.first ?: fallbackPlanner ?: return getString(Res.string.rt_no_planner)
        val reviewer = kept?.second ?: fallbackReviewer ?: return getString(Res.string.rt_no_reviewer)
        return replanRunWith(runId, planner, reviewer)
    }

    /**
     * The keeper asks for a re-plan of the running swarm. [planner] drafts a plan for what the run still needs, the reviewer
     * reads it ([com.hereliesaz.geministrator.orchestration.reviewUntilApproved], gated like a launch review: no review, no
     * plan), and only an approved plan reaches [amendRunFromPlan]. Returns null when steps were added, or why not.
     * Only the app calls it; no remote interface reaches it.
     */
    private suspend fun replanRunWith(
        runId: WorkflowRunId,
        planner: com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime,
        reviewer: com.hereliesaz.geministrator.orchestration.PlanReviewer,
    ): String? {
        val snapshot = liveRun(runId)?.current ?: return getString(Res.string.rt_no_workflow)
        val run = newestRun(snapshot.state.run)
        if (run.status != WorkflowRunStatus.Running) return getString(Res.string.rt_only_running_replan)
        val rolesNow = run.roleSnapshot.filter(RoleDefinition::enabled).ifEmpty { com.hereliesaz.geministrator.template.LaunchRoles.resolve(activeRoles(resolveRoleCollection(persistence.roles.all()))) }
        val role = com.hereliesaz.geministrator.orchestration.planReviewerRole(rolesNow) ?: return getString(Res.string.rt_no_review_role)
        if (reviewGateFor(reviewer, 1) != com.hereliesaz.geministrator.queen.CallDecision.Allow) return getString(Res.string.rt_cannot_review_now)
        val brief = com.hereliesaz.geministrator.queen.askQueenRules<ResidualReplan, ResidualReplanBrief>(
            "residual.replanBrief",
            ResidualReplan(snapshot.definition.tasks.map { ResidualStanding(it.id.value, run.taskRuns[it.id]?.status) }),
        )
        val packet = com.hereliesaz.geministrator.orchestration.OrchestrationPacket(
            objective = run.objective,
            currentState = brief.currentState,
            availableAgents = rolesNow.map { r ->
                com.hereliesaz.geministrator.orchestration.OrchestrationRole(r.id.value, r.name, r.authorities.map { it.name }.sorted())
            },
            instruction = brief.instruction,
        )
        // The same bounded cues and capture as a launch's planning, in the run's own bank (docs/passive-memory-tag-audit.md).
        val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(listOf(run.id.value), captureWorkflowId = run.id.value)
        val planning = memory.planner(planner, BuiltInRoles.Planner.id.value)
        val outcome = try {
            val first = try { planning.plan(packet) } catch (cancellation: CancellationException) { throw cancellation } catch (_: Exception) { return "The planner could not be reached." }
            com.hereliesaz.geministrator.orchestration.reviewUntilApproved(
                packet = packet,
                firstPlan = first,
                planner = planning,
                reviewer = memory.reviewer(reviewer, role.id.value),
                reviewerName = role.name,
                instructions = role.instructions,
                pinnedProviderId = role.preferredProviderId?.value,
                plannerSource = { planning.lastSourceId },
                reviewGate = { callsSoFar -> reviewGateFor(reviewer, callsSoFar) },
            )
        } finally {
            memory.flushReplies()
        }
        return amendRunFromPlan(outcome.plan, outcome, runId)
    }

    /**
     * Applies the steps an approved plan adds to the live run [runId] (the one on show when null), through [amendRun]'s rules (so the revision gate and
     * [com.hereliesaz.geministrator.workflow.RunAmend] both apply). [review] is the plan's review: a plan whose review did not
     * approve it is refused here, so the reviewer always comes first. Steps already in the run are never rebuilt or changed.
     * Returns null when applied, or why not. Only the app calls it.
     */
    suspend fun amendRunFromPlan(
        plan: com.hereliesaz.geministrator.orchestration.OrchestrationPlan,
        review: com.hereliesaz.geministrator.orchestration.PlanReviewOutcome,
        runId: WorkflowRunId? = null,
    ): String? = holding(runId) { live ->
        if (!review.approved) return@holding getString(Res.string.rt_plan_not_approved)
        if (live == null) return@holding getString(Res.string.rt_no_workflow)
        val snapshot = live.current
        val run = newestRun(snapshot.state.run)
        if (run.status != WorkflowRunStatus.Running && run.status != WorkflowRunStatus.AwaitingHuman) return@holding getString(Res.string.rt_only_running_more_steps)
        val definition = snapshot.definition
        val currentSteps = com.hereliesaz.geministrator.orchestration.RunExtension.stepsOf(definition)
            ?: return@holding "A step of this swarm has no role, so it cannot be changed."
        val known = currentSteps.map { it.id }.toSet()
        val extension = plan.steps.filter { it.id !in known }
        if (extension.isEmpty()) return@holding getString(Res.string.rt_plan_adds_nothing)
        val tasks = try {
            extendedTasksFor(definition, run, currentSteps, extension, "Add the steps of the approved plan to the run.")
        } catch (failure: IllegalArgumentException) {
            com.hereliesaz.geministrator.log.AppLog.record("Runtime", "Steps not accepted: ${failure.message}")
            return@holding failure.message?.takeIf { isPlainReason(it) } ?: getString(Res.string.rt_steps_not_accepted)
        }
        amendRunLocked(live, tasks)
    }

    /**
     * The tasks of [definition] with [extension] added, built and checked as [amendRunFromPlan] always has (the requirements
     * checklist's rules, then the factory's validation); one place for it, used by that and by [reviseRunWithQueen]. Throws
     * [IllegalArgumentException] with the reason when the steps are not accepted. Applies nothing.
     */
    private suspend fun extendedTasksFor(
        definition: com.hereliesaz.geministrator.domain.WorkflowDefinition,
        run: WorkflowRun,
        currentSteps: List<com.hereliesaz.geministrator.orchestration.OrchestrationPlanStep>,
        extension: List<com.hereliesaz.geministrator.orchestration.OrchestrationPlanStep>,
        instruction: String,
    ): List<com.hereliesaz.geministrator.domain.TaskDefinition> {
        val rolesNow = run.roleSnapshot.filter(RoleDefinition::enabled).ifEmpty { com.hereliesaz.geministrator.template.LaunchRoles.resolve(activeRoles(resolveRoleCollection(persistence.roles.all()))) }
        val inputs = com.hereliesaz.geministrator.orchestration.RequirementInputs(
            objective = run.objective,
            objectiveExternal = run.objectiveProvenance.isUntrusted(),
            roles = rolesNow,
            availableRoleIds = rolesNow.map { it.id.value }.toSet(),
            // Steps added to a swarm are held to the limit that stood when it was made.
            maxSteps = com.hereliesaz.geministrator.orchestration.Requirements.planSteps(EcologyValueBook.at(run.createdAtEpochMillis)),
        )
        com.hereliesaz.geministrator.orchestration.RunExtension.introducedProblem(inputs, currentSteps, extension)?.let { throw IllegalArgumentException(it) }
        val packet = com.hereliesaz.geministrator.orchestration.OrchestrationPacket(
            objective = run.objective,
            currentState = "amend-run",
            availableAgents = rolesNow.map { role ->
                com.hereliesaz.geministrator.orchestration.OrchestrationRole(role.id.value, role.name, role.authorities.map { it.name }.sorted())
            },
            instruction = instruction,
        )
        val built = com.hereliesaz.geministrator.workflow.OrchestratedWorkflowFactory.create(
            id = definition.id,
            objective = run.objective,
            plan = com.hereliesaz.geministrator.orchestration.OrchestrationPlan(currentSteps + extension),
            packet = packet,
            roles = rolesNow,
            templates = com.hereliesaz.geministrator.template.DeviceTemplates.catalog(),
        )
        return com.hereliesaz.geministrator.workflow.RunPlanAmendment.tasksFor(definition, built)
    }

    /**
     * The keeper's objection to the swarm on screen, put to the queen's own model ([reviseRunWithQueen]); the model is the one the
     * disputes use, already held to the keeper's hourly spend cap. Returns null when steps were added, or why not (including that she
     * is away: no model is set up).
     */
    suspend fun reviseRunWithQueenModel(objection: String): String? {
        if (objection.isBlank()) return getString(Res.string.rt_say_objection)
        val model = resolveDisputeModels()?.queen ?: return getString(Res.string.rt_queen_away)
        return reviseRunWithQueen(objection, model)
    }

    /**
     * The queen revises the swarm on screen in answer to [objection] (a Keeper's or a finding's text): she is asked, tool-free and
     * redacted ([com.hereliesaz.geministrator.workflow.QueenRevisionProposer]), through [model], for steps to add; each reply goes
     * through [negotiateRunRevision] (the revision gate and the bounded loop) and, if accepted, [amendRunLocked]. Every call of hers
     * is held to the keeper's hourly spend cap and the advisory gate first; a call they refuse ends the negotiation. Returns null
     * when applied, or why not. Only the app calls it.
     */
    suspend fun reviseRunWithQueen(objection: String, model: com.hereliesaz.geministrator.queen.QueenModel): String? {
        val seen = current?.let { it.definition to newestRun(it.state.run) }
            ?: return getString(Res.string.rt_no_workflow)
        val (_, run) = seen
        val rolesNow = run.roleSnapshot.filter(RoleDefinition::enabled)
        val offered = rolesNow.map { role ->
            com.hereliesaz.geministrator.orchestration.OrchestrationRole(role.id.value, role.name, role.authorities.map { it.name }.sorted())
        }
        // Her question carries the same bounded, role-scoped passive cues as every other model call she makes (docs/passive-memory-tag-audit.md).
        val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(listOf(run.id.value), captureWorkflowId = run.id.value)
        val queen = memory.configuredVoice(model, BuiltInRoles.Orchestrator.id.value, "revision:${run.id.value}", rolesInEffect())
        // The tries she gets are those that stood when the swarm was made.
        val tries = com.hereliesaz.geministrator.orchestration.planRevisionRounds(EcologyValueBook.at(run.createdAtEpochMillis))
        return try { negotiateRunRevision(tries, runId = run.id) { base, baseHash, feedback ->
            val steps = com.hereliesaz.geministrator.orchestration.RunExtension.stepsOf(base) ?: return@negotiateRunRevision null
            if (!queenCallAllowed() || advisoryGateFor(model.uses) != com.hereliesaz.geministrator.queen.CallDecision.Allow) return@negotiateRunRevision null
            val reply = queen.answer(
                com.hereliesaz.geministrator.workflow.QueenRevisionProposer.prompt(objection, offered, steps.map { it.id }, feedback),
            )
            val extension = com.hereliesaz.geministrator.workflow.QueenRevisionProposer.parse(reply, steps.map { it.id })
                ?: return@negotiateRunRevision null
            val tasks = try {
                extendedTasksFor(base, run, steps, extension, "Add the queen's steps to the run.")
            } catch (failure: IllegalArgumentException) {
                // Steps the build refuses are no proposal at all; the loop ends with the gate's own reasons.
                return@negotiateRunRevision null
            }
            com.hereliesaz.geministrator.workflow.WorkflowRevisionProposal(baseHash, base.copy(tasks = tasks), "In answer to: " + objection.take(200), "queen")
        }
        } finally { memory.flushReplies() }
    }

    /**
     * Revises the swarm on screen through [com.hereliesaz.geministrator.workflow.WorkflowNegotiation]: [proposer] (the queen or a
     * peer, supplied by the caller; never the Keeper's authority) writes revisions against the run's definition and every one goes
     * through the revision gate, a reject coming back to it with the gate's reasons for another try. Only an accepted proposal is
     * applied, and then through [amendRunLocked] (the same gate, [com.hereliesaz.geministrator.workflow.RunAmend] and validation as
     * [amendRun]; nothing is duplicated). A proposal that widens a tool, effect, executor or allowance is not applied: its findings
     * go to [revisionAdvisories] for the keeper and this returns why. The proposer runs outside the runtime lock. Returns null when
     * applied, or why not. Only the app calls it.
     */
    suspend fun negotiateRunRevision(
        maxRounds: Int = com.hereliesaz.geministrator.orchestration.planRevisionRounds(),
        /** The live run to revise; null takes the one on show now, and keeps to it if another is put on show meanwhile. */
        runId: WorkflowRunId? = null,
        proposer: suspend (
            base: com.hereliesaz.geministrator.domain.WorkflowDefinition, baseHash: String,
            feedback: com.hereliesaz.geministrator.workflow.WorkflowNegotiationFeedback?,
        ) -> com.hereliesaz.geministrator.workflow.WorkflowRevisionProposal?,
    ): String? {
        val target = (if (runId == null) shown else liveRun(runId)) ?: return getString(Res.string.rt_no_workflow)
        val base = target.current.definition
        val roles = newestRun(target.current.state.run).roleSnapshot.filter(RoleDefinition::enabled)
        val outcome = com.hereliesaz.geministrator.workflow.WorkflowNegotiation.negotiate(base, roles, maxRounds, proposer)
        return when (outcome) {
            is com.hereliesaz.geministrator.workflow.WorkflowNegotiationOutcome.Failed ->
                getString(Res.string.rt_no_acceptable_revision, outcome.rounds, outcome.reasons.joinToString(" "))
            is com.hereliesaz.geministrator.workflow.WorkflowNegotiationOutcome.NeedsKeeper -> runtimeMutex.withLock {
                revisionAdvisories[target.id.value] = (revisionAdvisories[target.id.value].orEmpty() + outcome.findings.map { it.message }).takeLast(32)
                getString(Res.string.rt_revision_waits, outcome.findings.joinToString(" ") { it.message })
            }
            is com.hereliesaz.geministrator.workflow.WorkflowNegotiationOutcome.Accepted -> holding(target.id) { live ->
                if (live == null) return@holding getString(Res.string.rt_no_workflow)
                if (com.hereliesaz.geministrator.workflow.WorkflowRevisionGate.hashOf(live.current.definition) != outcome.proposal.baseDefinitionHash) {
                    return@holding getString(Res.string.rt_changed_during_negotiation)
                }
                amendRunLocked(live, outcome.proposal.proposed.tasks)
            }
        }
    }

    private suspend fun amendRunLocked(live: LiveRun, tasks: List<com.hereliesaz.geministrator.domain.TaskDefinition>): String? {
        val snapshot = live.current
        val run = newestRun(snapshot.state.run)
        if (run.globalPause != null || run.spendPause != null || run.keeperPause != null) return getString(Res.string.rt_paused_or_stopped)
        val rolesNow = run.roleSnapshot.filter(RoleDefinition::enabled)
            .ifEmpty { com.hereliesaz.geministrator.template.LaunchRoles.resolve(activeRoles(resolveRoleCollection(persistence.roles.all()))) }
        val now = decisionTime(nowEpochMillis(), run)
        // The revision gate runs first: an amendment that drops an approval, verification or approval step is refused here too.
        when (val verdict = com.hereliesaz.geministrator.workflow.WorkflowRevisionGate.checkAmendment(snapshot.definition, tasks, rolesNow, "amendRun")) {
            is com.hereliesaz.geministrator.workflow.WorkflowRevisionVerdict.Reject -> return verdict.reasons.joinToString(" ")
            // Advisory only: the amendment goes on, and the keeper can read what it added.
            is com.hereliesaz.geministrator.workflow.WorkflowRevisionVerdict.NeedsKeeper -> {
                val lines = verdict.findings.map { it.message }
                revisionAdvisories[run.id.value] = (revisionAdvisories[run.id.value].orEmpty() + lines).takeLast(32)
                com.hereliesaz.geministrator.log.AppLog.record("revision", "Amendment needs the keeper's eye: " + lines.joinToString(" "))
            }
            com.hereliesaz.geministrator.workflow.WorkflowRevisionVerdict.Accept -> Unit
        }
        val amended = when (
            val result = com.hereliesaz.geministrator.workflow.RunAmend.amend(snapshot.definition, run, tasks, rolesNow, now)
        ) {
            is com.hereliesaz.geministrator.workflow.RunAmendment.Refused -> return result.reason
            is com.hereliesaz.geministrator.workflow.RunAmendment.Amended -> result
        }
        persistence.runs.put(amended.run)
        amended.events.forEach { persistence.events.append(it) }
        live.commit(snapshot.copy(definition = amended.definition, state = snapshot.state.copy(run = amended.run)))
        publish(live)
        return null
    }

    /** What specialists asked the keeper to add; text until [approveDelegation]. */
    internal val delegationProposals get() = providerRegistry.delegationProposals.pending

    /**
     * The keeper approves a specialist's proposed step: it becomes an ordinary step of its swarm (waiting for the keeper's own
     * go-ahead at its approval gate before it runs) through [amendRunFromPlan], so the revision gate, the requirements checks and
     * `RunAmend` all apply. The proposal is kept, with the reason, when it cannot be added. Returns null when added, or why not.
     */
    internal suspend fun approveDelegation(id: String): String? {
        val proposal = providerRegistry.delegationProposals.get(id) ?: return "That proposal is gone."
        val runId = WorkflowRunId(proposal.run)
        val definition = liveRun(runId)?.current?.definition ?: return "That proposal was for a swarm that is not running."
        val steps = com.hereliesaz.geministrator.orchestration.RunExtension.stepsOf(definition) ?: return "A step of this swarm has no role, so it cannot be changed."
        val taken = steps.map { it.id }.toSet()
        val stepId = com.hereliesaz.geministrator.queen.askQueenRules<ResidualProposed, String>(
            "residual.proposedStepId", ResidualProposed(proposal.title, taken.toList()),
        )
        val plan = com.hereliesaz.geministrator.orchestration.OrchestrationPlan(steps + com.hereliesaz.geministrator.orchestration.OrchestrationPlanStep(
            id = stepId, name = proposal.title, objective = proposal.objective, roleId = proposal.recipientRole, requiresHumanApproval = true,
            // Found by exact code when it was proposed; the step then gets what its proposer's step makes.
            dependsOn = listOfNotNull(proposal.dependsOnStep?.takeIf { it in taken }),
        ))
        val approved = com.hereliesaz.geministrator.orchestration.PlanReviewOutcome(
            plan, listOf(com.hereliesaz.geministrator.orchestration.PlanReviewRound(plan,
                com.hereliesaz.geministrator.orchestration.PlanVerdict.Approve("The keeper approved a proposal from ${proposal.senderRole}.", answeredBy = "keeper"))),
        )
        val problem = amendRunFromPlan(plan, approved, runId)
        if (problem == null) providerRegistry.delegationProposals.remove(id) else providerRegistry.delegationProposals.markProblem(id, problem)
        return problem
    }

    /** The keeper declines it: it is forgotten and nothing changes. */
    internal fun declineDelegation(id: String) = providerRegistry.delegationProposals.remove(id)

    /**
     * The queen gives blocker [blockerId] of run [runId] a step made from its starting template, in the swarm that is running
     * ([com.hereliesaz.geministrator.queen.Blockers.assignStep] with `byKeeper` false, so only a template that changes nothing outside its
     * output), through [amendRun]. On success the blocker records its step and is in progress; Messages says it from the blocker book.
     * Returns null when done, or why not: an effectful template, a swarm that fails validation, or a blocker that already has a step
     * leaves everything as it was and the blocker open.
     */
    suspend fun assignBlockerStep(runId: WorkflowRunId, blockerId: String): String? = holding(runId) { live ->
        if (live == null) return@holding getString(Res.string.rt_not_the_running_swarm)
        val snapshot = live.current
        loadBlockerBook()
        val blocker = blockerBook[runId.value].orEmpty().firstOrNull { it.id == blockerId }
            ?: return@holding getString(Res.string.rt_no_such_blocker)
        if (!blocker.unmet) return@holding getString(Res.string.rt_blocker_settled)
        val assignment = com.hereliesaz.geministrator.queen.Blockers.assignStep(snapshot.definition, blocker, byKeeper = false)
        val assigned = when (assignment) {
            is com.hereliesaz.geministrator.queen.BlockerAssignment.Rejected -> return@holding assignment.reason
            is com.hereliesaz.geministrator.queen.BlockerAssignment.Assigned -> assignment
        }
        amendRunLocked(live, assigned.definition.tasks)?.let { return@holding it }
        storeBlockers(runId.value, blockerBook[runId.value].orEmpty().map { if (it.id == blockerId) assigned.blocker else it })
        publish(live)
        null
    }

    /** The blockers of [runId] as the run stands: what the keeper sees in Work and may settle. Empty for a run that has none. */
    suspend fun blockersOf(runId: WorkflowRunId): List<com.hereliesaz.geministrator.queen.Blocker> = runtimeMutex.withLock {
        loadBlockerBook()
        val snapshot = liveRun(runId)?.current
        if (snapshot != null) refreshBlockers(snapshot.definition, snapshot.state.run) else blockerBook[runId.value].orEmpty()
    }

    /** The keeper names something this hive still needs. False when there is no such live run, the sentence is blank or already there, or the list is full. */
    suspend fun addKeeperBlocker(runId: WorkflowRunId, sentence: String): Boolean = runtimeMutex.withLock {
        if (liveRun(runId) == null) return@withLock false
        loadBlockerBook()
        val before = blockerBook[runId.value].orEmpty()
        val after = com.hereliesaz.geministrator.queen.Blockers.add(before, "", sentence, null, null, byKeeper = true)
        if (after == before) return@withLock false
        storeBlockers(runId.value, after)
        publishCurrent()
        true
    }

    /** The keeper marks a blocker Done (it is met) or Dropped (it is not needed); the mark holds. False when there is no such blocker. */
    suspend fun settleBlocker(runId: WorkflowRunId, blockerId: String, state: com.hereliesaz.geministrator.queen.BlockerState): Boolean = runtimeMutex.withLock {
        loadBlockerBook()
        val before = blockerBook[runId.value].orEmpty()
        val after = com.hereliesaz.geministrator.queen.Blockers.keeperMark(before, blockerId, state)
        if (after == before) return@withLock false
        storeBlockers(runId.value, after)
        if (current?.state?.run?.id == runId) publishCurrent()
        true
    }

    private val habitFiring by lazy {
        com.hereliesaz.geministrator.workflow.HabitLiveFiring(
            events = RepositoryWorkflowEventSink(persistence.events),
            composition = com.hereliesaz.geministrator.workflow.WorkflowCompositionService(persistence),
        )
    }

    /**
     * Acts on the executor habits agents chose with a `/habit <ref>` line that the observer accepted
     * (docs/architecture/PROCEDURAL_MEMORY.md, section 11): each adds its step to the live run that chose it behind its own
     * human-approval task, after the task that chose it, through [com.hereliesaz.geministrator.workflow.HabitLiveFiring].
     * Called after a cycle, outside the cycle's lock, because it takes the lock itself. It never fails a cycle.
     */
    private suspend fun fireHabitChoices(coordinator: WorkflowRuntimeCoordinator) {
        val choices = try {
            coordinator.takeHabitChoices()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            emptyList()
        }
        for (choice in choices) {
            try {
                holding(choice.runId) { live ->
                    val ownRunStarts = choice.roleId.startsWith("event:")
                    if (live == null) {
                        if (ownRunStarts) com.hereliesaz.geministrator.workflow.EventHabitCues.Shared.launchInstead(choice, nowEpochMillis())
                        else appLog("Habit", "Habit ${choice.ref} was ignored: the run that chose it is no longer going on.")
                        return@holding
                    }
                    val snapshot = live.current
                    val run = newestRun(snapshot.state.run)
                    // An event's choice can arrive while its task still runs: keep it until the task is complete (or the run ends).
                    if (ownRunStarts && !run.status.isTerminal() &&
                        run.taskRuns[choice.taskId]?.status != com.hereliesaz.geministrator.domain.TaskRunStatus.Completed
                    ) {
                        com.hereliesaz.geministrator.workflow.EventHabitCues.Shared.requeue(choice)
                        return@holding
                    }
                    // An event's choice whose run has finished has nothing to be added to: the habit starts a run of its own instead.
                    if (ownRunStarts && run.status.isTerminal()) {
                        com.hereliesaz.geministrator.workflow.EventHabitCues.Shared.launchInstead(choice, nowEpochMillis())
                        return@holding
                    }
                    habitFiring.fire(choice, snapshot.definition, run, decisionTime(nowEpochMillis(), run)) { definition, followed ->
                        persistence.runs.put(followed)
                        live.commit(snapshot.copy(definition = definition, state = snapshot.state.copy(run = followed)))
                        publish(live)
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                appLog("Habit", "A habit an agent chose could not be added: ${failure.message ?: "unknown error"}")
            }
        }
    }

    private val habitLaunching by lazy {
        com.hereliesaz.geministrator.workflow.HabitLaunching(com.hereliesaz.geministrator.workflow.WorkflowCompositionService(persistence))
    }

    /**
     * Acts on the action habits an event recalled that had no run to be added to (an event that names no task, or the event of a
     * run that has finished): each starts a run of its own, one habit's step ([com.hereliesaz.geministrator.workflow.HabitLaunching]),
     * which continues the run the event belonged to. Only when no run is unfinished, because the run it starts makes events of its own,
     * which could call the same habit up again and again beside it; until then it waits, and it is dropped after [com.hereliesaz.geministrator.workflow.HabitLaunching.MAX_WAIT_MILLIS]. Called after a
     * cycle, outside the cycle's lock. It never fails a cycle.
     */
    private suspend fun fireHabitLaunches() {
        val launches = try {
            com.hereliesaz.geministrator.workflow.EventHabitCues.Shared.takeLaunches()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            emptyList()
        }
        for (launch in launches) {
            try {
                launchMutex.withLock { launchHabitLocked(launch) }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                appLog("Habit", "A habit an event recalled could not be started: ${failure.message ?: "unknown error"}")
            }
        }
    }

    private suspend fun launchHabitLocked(launch: com.hereliesaz.geministrator.workflow.HabitLaunch) {
        val now = nowEpochMillis()
        if (liveRuns.value.any { it.unfinished }) {
            if (now - launch.atEpochMillis <= com.hereliesaz.geministrator.workflow.HabitLaunching.MAX_WAIT_MILLIS) {
                com.hereliesaz.geministrator.workflow.EventHabitCues.Shared.requeueLaunch(launch)
            } else {
                appLog("Habit", "Habit ${launch.ref} was not started: a run was still unfinished an hour after the event.")
            }
            return
        }
        val source = persistence.runs.get(launch.runId)
        val project = source?.let { persistence.projects.get(it.projectId) }
        if (source == null || project == null) {
            appLog("Habit", "Habit ${launch.ref} was not started: the run the event belonged to is not stored.")
            return
        }
        val stamp = launchStamp(now)
        val plan = habitLaunching.plan(launch, WorkflowDefinitionId("workflow-$stamp"))
        if (plan !is com.hereliesaz.geministrator.workflow.HabitLaunching.Plan.Ready) {
            appLog("Habit", "Habit ${launch.ref} was not started: ${(plan as com.hereliesaz.geministrator.workflow.HabitLaunching.Plan.Refused).reason}")
            return
        }
        val launchRoles = activeRoles(roles)
        val launchService = WorkflowLaunchService(
            preparer = WorkflowDefinitionPreparer(providerRegistry, launchRoles),
            persistence = persistence,
            eventSink = RepositoryWorkflowEventSink(persistence.events),
            roles = launchRoles,
            // The habit's step is the whole run: no other approved habit is added to it.
            habitSteps = { emptyList() },
        )
        val (prepared, runtimeState) = launchService.launch(
            project = project,
            definition = plan.definition,
            workflowRunId = WorkflowRunId("run-$stamp"),
            objective = plan.objective,
            nowEpochMillis = now,
            taskRunIdFactory = { id -> TaskRunId("run-$stamp-${id.value}") },
            parentWorkflowRunIds = listOf(source.id),
            // The objective is the habit's own recalled text, not the keeper's typing and not outside content.
            objectiveProvenance = ContextProvenance.MemoryRecall,
        )
        beginNew(project, prepared, runtimeState)
        appLog("Habit", "Habit ${launch.ref} started a run of its own (${launch.source}); it continues ${source.id.value}.")
    }

    /**
     * Rewinds the live run [runId] (the one on show when null) to [taskDefinitionId] in place: that creature and what follows it start
     * again while the rest of the swarm keeps running ([WorkflowRuntimeCoordinator.rewind]).
     */
    suspend fun rewindToTask(taskDefinitionId: TaskDefinitionId, runId: WorkflowRunId? = null) {
        holding(runId) { live ->
            requireNotNull(live) { "No active workflow is loaded" }
            val snapshot = live.current
            val next = live.coordinator.rewind(
                project = snapshot.project,
                definition = snapshot.definition,
                state = snapshot.state,
                taskId = taskDefinitionId,
                nowEpochMillis = nowEpochMillis(),
            )
            live.commit(snapshot.copy(state = next))
            publish(live)
            appLog("Rewind", "Rewound ${taskDefinitionId.value} and what follows it; the rest keeps running.")
        }
    }

    fun close() {
        runtimeScope.cancel()
        shown = null
        viewingRun = null
        liveRuns.value = emptyList()
        swarmsNow.value = emptyList()
    }

    /** What the screen showed before a load that was cancelled half way published Loading. */
    private suspend fun restorePublishedState() = withContext(NonCancellable) {
        runtimeMutex.withLock { publishCurrent() }
    }

    /** [live], or the saved copy when someone else wrote it since ([newestOf]). */
    private suspend fun newestRun(live: WorkflowRun): WorkflowRun = newestOf(live, persistence.runs.get(live.id))

    /**
     * A live run whose hive or whose own record is gone from the store is not cycled any more, so it must not keep spending: it is
     * cancelled (every unfinished task, its provider sessions and the remote work behind its system steps). Best effort. The caller
     * holds [launchMutex].
     */
    private suspend fun retire(retiring: LiveRun) = retiring.lock.withLock {
        val outgoing = retiring.current
        // A run frozen for Nanny review is left as it is; only sessions the freeze has not yet stopped are asked again here.
        val frozen = (persistence.runs.get(outgoing.state.run.id) ?: outgoing.state.run).globalPause != null
        try {
            if (!frozen && persistence.runs.get(outgoing.state.run.id) != null) {
                retiring.coordinator.cancel(outgoing.project, outgoing.definition, outgoing.state, nowEpochMillis())
            } else {
                // The stored runs were replaced (an import, a recovery): nothing to write back, but its sessions still bill.
                outgoing.state.handles.values.forEach { handle ->
                    try {
                        sessionGateway.cancel(handle)
                        sessionGateway.release(handle)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // It stays as persisted; the load goes on.
        }
        runtimeMutex.withLock { letGo(retiring) }
    }

    /** Takes [run] off the live runs and ends its cycle. The caller holds [runtimeMutex]. */
    private fun letGo(run: LiveRun) {
        run.cycleJob?.cancel()
        run.cycleJob = null
        liveRuns.value -= run
        linkedFolders.release(run.id)
        if (run === shown) shown = null
        saveLiveBook()
        publishSwarms()
    }

    /**
     * The Hall Monitor escalation path, advanced once per cycle: a run already globally paused has its
     * Orchestrator review reconciled (the review session is started, followed and decided here); a run
     * that is not yet paused is paused once a Hall Monitor report has a passing Antagonist review. The
     * keeper's own review is a card in the world ([nannyFreezeAsk]); once both reviews are decided the run goes on by itself.
     * A governance failure never stops the cycle: the run stays as persisted and is tried again.
     */
    private suspend fun governHallMonitorLocked(project: Project, state: WorkflowRuntimeState): WorkflowRuntimeState {
        if (state.run.status.isTerminal()) return state
        return try {
            val governance = HallMonitorGovernanceService(persistence)
            val now = nowEpochMillis()
            if (state.run.globalPause != null) {
                val advanced = governance.advance(project, state.run, sessionGateway, sessionsLeft = state.handles.isNotEmpty(), nowEpochMillis = now)
                if (advanced === state.run) state else state.copy(run = advanced)
            } else {
                governance.pauseIfApprovedReportReady(state, sessionGateway, now) ?: state
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            state
        }
    }

    /**
     * The queen's tick, in the same cycle: while a run is frozen, re-read its review (the Orchestrator's
     * verdict and the practice runs live in persistence) at most every two seconds. Everything else she
     * says is computed from the run when it is published. Never awaits a model; a failure is swallowed.
     */
    private suspend fun queenTickLocked(live: LiveRun, run: WorkflowRun) {
        val pause = run.globalPause
        if (pause == null) {
            live.queenReview = null
            return
        }
        val now = nowEpochMillis()
        val cached = live.queenReview
        if (cached != null && cached.runId == run.id.value && cached.reportId == pause.reportArtifactId.value &&
            now - cached.loadedAtEpochMillis < QUEEN_REVIEW_REFRESH_MILLIS
        ) return
        try {
            val loaded = loadHallMonitorPauseReviewState(run)
            live.queenReview = QueenReview(run.id.value, pause.reportArtifactId.value, now, loaded)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            live.queenReview = QueenReview(run.id.value, pause.reportArtifactId.value, now, null)
        }
    }

    /**
     * The queen's suggestions, in the same cycle: reads her rows (at most every few seconds), settles those that no
     * longer stand, and makes at most one new one when the pacing rules allow. Deterministic: no model is asked, and a
     * failure is swallowed so the cycle goes on.
     */
    private suspend fun queenSuggestLocked(live: LiveRun, definition: WorkflowDefinition, run: WorkflowRun) {
        countSources(run)
        val ledger = queenLedger ?: return
        val now = nowEpochMillis()
        carryNannyFindings(ledger, definition, run, now)
        noteProgress(ledger, definition, run, now)
        // A run that has just ended is cycled no more, so its first terminal pass skips the refresh window:
        // the end-of-run training offer would otherwise never be evaluated when the end came within it.
        val terminalPass = run.status.isTerminal() && !live.queenTerminalRead
        if (!terminalPass && now - live.queenProposalsReadAt < QUEEN_SUGGEST_REFRESH_MILLIS) return
        if (terminalPass) live.queenTerminalRead = true
        live.queenProposalsReadAt = now
        try {
            val signals = queenSignals(definition, run, roles, queenStalled[run.id.value], queenCaps())
            val candidates = queenCandidates(definition, run, signals, queenCaps(), roles, trainingUsage()) +
                com.hereliesaz.geministrator.queen.wordingCandidates(definition, run, queenWordings[run.id.value].orEmpty())
            launchWordingCheckpoint(definition, run, signals)
            val rows = ledger.state().proposals.filter { it.source == ImprovementSource.Queen }
            // Rows left over from a run that is no longer live are settled; a row for this run is settled once it no longer stands.
            val going = liveRunIds()
            for (row in queenSettledRows(rows, going.map { it.value }, definition, run, candidates)) {
                ledger.decide(row.id) { it.copy(status = ProposalStatus.Superseded, decidedAtEpochMillis = now) }
            }
            val fresh = ledger.state().proposals.filter { it.source == ImprovementSource.Queen }
            val made = queenNewProposals(definition, run, candidates, fresh, queenLevel(), now)
            if (made.isNotEmpty()) {
                ledger.merge { state ->
                    state.copy(proposals = state.proposals + made.filter { m -> state.proposals.none { it.id == m.id } })
                }
            }
            queenProposals = ledger.state().proposals.filter { it.source == ImprovementSource.Queen }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // Her suggestions are a courtesy; the swarm goes on without them.
        }
    }

    /**
     * Finished uses of each role in earlier runs, by project (the domain), for her training suggestion. Training runs are left out
     * (the swarm's own creatures are not a domain), and only the newest runs of each project are read.
     */
    private suspend fun trainingUsage(): List<com.hereliesaz.geministrator.queen.RoleUse> {
        // The cycle asks every few seconds and the answer moves with finished runs, so it is read at most once a minute.
        val now = nowEpochMillis()
        trainingUsageCache?.takeIf { now - it.first < TRAINING_USAGE_REFRESH_MILLIS }?.let { return it.second }
        return readTrainingUsage().also { trainingUsageCache = now to it }
    }

    private var trainingUsageCache: Pair<Long, List<com.hereliesaz.geministrator.queen.RoleUse>>? = null

    private suspend fun readTrainingUsage(): List<com.hereliesaz.geministrator.queen.RoleUse> =
        persistence.projects.all().flatMap { project ->
            persistence.runs.byProject(project.id).sortedByDescending { it.updatedAtEpochMillis }.take(100)
                .filter { r -> r.definitionSnapshot?.let { d -> com.hereliesaz.geministrator.queen.trainingRunInfo(d) } == null }
                .flatMap { r ->
                    r.taskRuns.values.filter { it.status == TaskRunStatus.Completed }.mapNotNull { t ->
                        t.assignedRoleId?.let { com.hereliesaz.geministrator.queen.RoleUse(it.value, r.id.value, project.id.value) }
                    }
                }
        }

    /** Minutes each run has stood still (see [com.hereliesaz.geministrator.queen.stalledMinutes]), by run id; read when she speaks. */
    private val queenStalled = LinkedHashMap<String, Int>()

    /** How many Sources can answer each run, by run id; part of the hive's Echo. */
    private val reachableSources = LinkedHashMap<String, Int>()

    private suspend fun countSources(run: WorkflowRun) {
        reachableSources[run.id.value] = providerRegistry.reachableSourceCount(
            run.taskRuns.values.filter { it.status == TaskRunStatus.Running }.mapNotNull { it.assignedProviderId },
        )
        while (reachableSources.size > 32) reachableSources.remove(reachableSources.keys.first())
    }

    /** Notes the run's progress in the ledger (when she first saw it) and keeps how long it has stood still. A failure is swallowed. */
    private suspend fun noteProgress(
        ledger: com.hereliesaz.geministrator.workflow.improvement.ImprovementStore,
        definition: WorkflowDefinition,
        run: WorkflowRun,
        now: Long,
    ) {
        try {
            var sightings = ledger.state().queenSightings
            val updated = com.hereliesaz.geministrator.queen.observeProgress(sightings, definition, run, now)
            if (updated != sightings) {
                ledger.merge { state -> state.copy(queenSightings = com.hereliesaz.geministrator.queen.observeProgress(state.queenSightings, definition, run, now)) }
                sightings = updated
            }
            val minutes = com.hereliesaz.geministrator.queen.stalledMinutes(definition, run, sightings, now)
            if (minutes == null) queenStalled.remove(run.id.value) else queenStalled[run.id.value] = minutes
            while (queenStalled.size > 32) queenStalled.remove(queenStalled.keys.first())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // Her sense of time is a courtesy; the swarm goes on.
        }
    }

    /** Rewordings her model wrote for steps not yet started, by run id; each is offered as a suggestion, never applied. */
    private val queenWordings = LinkedHashMap<String, List<com.hereliesaz.geministrator.queen.Wording>>()

    /** Per run: how many checkpoint calls were made, when the last was, and the checkpoints already taken (one call each). */
    private class WordingBook(var calls: Int = 0, var lastAtEpochMillis: Long? = null, val taken: MutableSet<String> = mutableSetOf())

    private val wordingBooks = LinkedHashMap<String, WordingBook>()
    private var wordingJob: kotlinx.coroutines.Job? = null

    /**
     * At a checkpoint (half done, or a second failure) asks her model, once, for new wording for the steps still to start.
     * Single-flight, off the cycle, through the keeper's Source choice and pacing (the same machinery as her disputes), never
     * for a goal from outside, and only when [com.hereliesaz.geministrator.queen.queenMayCall] allows. The result is kept as
     * candidates for her ordinary suggestion pacing; the keeper's tap applies it.
     */
    private suspend fun launchWordingCheckpoint(definition: WorkflowDefinition, run: WorkflowRun, signals: List<com.hereliesaz.geministrator.queen.QueenSignal>) {
        if (wordingJob?.isActive == true) return
        val checkpoint = com.hereliesaz.geministrator.queen.wordingCheckpoint(definition, run, signals) ?: return
        val runId = run.id.value
        val book = wordingBooks.getOrPut(runId) { WordingBook() }
        if (!book.taken.add(checkpoint.name)) return
        while (wordingBooks.size > 32) wordingBooks.remove(wordingBooks.keys.first())
        val now = nowEpochMillis()
        val caps = queenCaps()
        // Her model is resolved now, so the price check is of the Source she will really use (a pin, or any she may move to).
        val models = try {
            resolveDisputeModels()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
        if (models == null) {
            book.taken.remove(checkpoint.name)
            return
        }
        // Fail closed: under any dollar cap her model must be priced (from the price table) and half the hourly cap must be left.
        val read = com.hereliesaz.geministrator.queen.priceRead(
            models.queen.uses,
            com.hereliesaz.geministrator.providers.ModelPriceTable.Default,
            com.hereliesaz.geministrator.queen.PlanningLimits.QUEEN_INPUT_TOKENS.toLong(),
            com.hereliesaz.geministrator.queen.PlanningLimits.QUEEN_OUTPUT_TOKENS.toLong(),
        )
        val hourly = if (caps.hourlySpendCapUsd != null) {
            com.hereliesaz.geministrator.workflow.hourlySpend(persistence, now, null, com.hereliesaz.geministrator.workflow.AmbientSpendLedger.Shared)
        } else {
            com.hereliesaz.geministrator.workflow.HourlySpend(0.0, false)
        }
        val allowed = com.hereliesaz.geministrator.queen.queenMayCall(
            kind = com.hereliesaz.geministrator.queen.QueenCallKind.Checkpoint,
            level = queenLevel(),
            price = read.status,
            estimateUsd = read.estimateUsd,
            caps = caps,
            hourly = hourly,
            checkpointCalls = book.calls,
            lastCheckpointAtEpochMillis = book.lastAtEpochMillis,
            now = now,
            frozenOrStopped = run.globalPause != null || run.spendPause != null || run.keeperPause != null,
            objectiveOutside = run.objectiveProvenance.isUntrusted(),
            creatureWaiting = com.hereliesaz.geministrator.queen.creatureWaitingForRoom(run, providerRegistry.keylessWithoutRoom()),
        )
        if (!allowed) {
            book.taken.remove(checkpoint.name)
            return
        }
        book.calls += 1
        book.lastAtEpochMillis = now
        val callContext = com.hereliesaz.geministrator.queen.QueenCallContext(pacing = providerRegistry.sourcePacing)
        val rolesNow = roles
        wordingJob = runtimeScope.launch(callContext) {
            try {
                val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(
                    listOf(run.id.value), captureWorkflowId = run.id.value,
                )
                val made = try {
                    val voice = memory.voice(models.queen, com.hereliesaz.geministrator.domain.BuiltInRoles.Orchestrator.id.value,
                        conversationId = "wording:${run.id.value}")
                    com.hereliesaz.geministrator.queen.generateWordings(voice, definition, run, rolesNow, checkpoint)
                } finally {
                    memory.flushReplies()
                }
                if (made.isNotEmpty()) {
                    queenWordings[runId] = made
                    while (queenWordings.size > 32) queenWordings.remove(queenWordings.keys.first())
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // Her wording is a courtesy; the swarm goes on with the wording it has.
            }
        }
    }

    /** Runs whose unused Nanny findings are already in the ledger, so a finished run is read once. */
    private val nannyCarried = mutableSetOf<String>()

    /**
     * When a run has ended, the Nanny's findings the queen did not use (source Nanny) and the steps whose several answers
     * shared sources (source Genealogy) are recorded in the improvement ledger, which the next hive or swarm's planning
     * reads. No model; a failure is swallowed.
     */
    private suspend fun carryNannyFindings(
        ledger: com.hereliesaz.geministrator.workflow.improvement.ImprovementStore,
        definition: WorkflowDefinition,
        run: WorkflowRun,
        now: Long,
    ) {
        if (run.id.value in nannyCarried) return
        if (run.status != WorkflowRunStatus.Completed && run.status != WorkflowRunStatus.Failed && run.status != WorkflowRunStatus.Cancelled) return
        try {
            val existing = ledger.state().proposals
            val carried = com.hereliesaz.geministrator.queen.nannyCarryForward(definition, run, existing, now) +
                com.hereliesaz.geministrator.workflow.genealogyCarryForward(definition, run, existing, now)
            if (carried.isNotEmpty()) {
                ledger.merge { state ->
                    state.copy(proposals = state.proposals + carried.filter { c -> state.proposals.none { it.id == c.id } })
                }
            }
            nannyCarried += run.id.value
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // Carrying forward is a courtesy to the next run; this one goes on.
        }
    }

    /**
     * The one honest place two creatures are in dispute today: the Antagonist rejected the Nanny's report. Raised once per report,
     * off the cycle (her model calls and an investigation may take a while; the keeper's waiting is never counted). Nothing starts
     * until both creatures agree to her approach; with no model wired she is away and the keeper has it.
     */
    private fun queenDisputeLocked(definition: WorkflowDefinition, run: WorkflowRun) {
        val case = com.hereliesaz.geministrator.queen.nannyDispute(definition, run) ?: return
        if (!raisedDisputes.add(case.key)) return
        val runId = run.id.value
        // Her calls keep the registry's per-Source pacing (a wait is hers, bounded, and never the keeper's), and a move to another
        // Source goes into the Story of this run.
        val callContext = com.hereliesaz.geministrator.queen.QueenCallContext(
            pacing = providerRegistry.sourcePacing,
            onMoved = { from, to, why ->
                rememberDisputeNotes(runId, listOf(com.hereliesaz.geministrator.queen.sourceMovedNote(runId, from, to, why)))
                runtimeMutex.withLock { publishCurrent() }
            },
        )
        runtimeScope.launch(callContext) {
            try {
                val models = resolveDisputeModels()
                val researcher = models?.research
                val researchPass: (suspend (String) -> List<String>?)? =
                    if (researcher == null) null else { missing ->
                        val owner = persistence.runs.get(WorkflowRunId(runId))?.id?.value
                        researcher.findings(missing, "dispute-$runId",
                            memoryRunIds = listOfNotNull(owner), captureWorkflowId = owner)
                    }
                val investigator = com.hereliesaz.geministrator.queen.DisputeInvestigator(
                    research = researchPass,
                    test = { request -> launchDisputeTestSwarm(runId, case.dispute, request) },
                )
                raiseDispute(
                    runId, case.dispute, case.parties, models?.queen, models?.voices.orEmpty(), investigator,
                    findingsOf = investigator::findingsOf, mayCall = models?.mayCall ?: { true },
                    testFacts = { testRunId -> readBackTestReport(testRunId) },
                    caseKey = "report:${case.key}",
                )
                runtimeMutex.withLock { publishCurrent() }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // She could not raise it; the Nanny's own review and the keeper still stand.
            }
        }
    }

    /**
     * Her models now: from the app's source with the current roles, each call held to the keeper's hourly spend cap (a call the
     * cap leaves no room for fails, and the dispute goes to the keeper); else the fixed [disputeModels]; else none (she is away).
     */
    private suspend fun resolveDisputeModels(
        source: com.hereliesaz.geministrator.queen.DisputeModelSource? = disputeModelSource,
        roleSnapshot: List<RoleDefinition>? = null,
    ): DisputeModels? {
        if (source == null) return disputeModels
        val roles = roleSnapshot ?: rolesInEffect()
        val built = source.models(roles) ?: return null
        val allows: suspend () -> Boolean = { queenCallAllowed() }
        val queen = com.hereliesaz.geministrator.queen.cappedModel(built.queen, allows)
        return DisputeModels(
            queen = queen,
            voices = built.voices.mapValues { (_, voice) -> com.hereliesaz.geministrator.queen.cappedModel(voice, allows) },
            research = built.research?.withFactModel(queen),
            mayCall = built.mayCall,
        )
    }

    /**
     * One pass of idle creatures weighting memories from their own role's view ([com.hereliesaz.geministrator.memory.MemorySortPlanner]):
     * off unless [enabled] (the keeper's switch), at most a few calls, each through [model] only while the keeper's hourly spend cap
     * and the advisory gate allow. The free creatures are the enabled agent roles with no step running. Returns how many weights it
     * recorded. Nothing is merged, discarded or resolved, and no call is made for a role with no description. Not scheduled by itself.
     */
    internal suspend fun sortMemoryOnce(
        enabled: Boolean,
        model: com.hereliesaz.geministrator.queen.QueenModel,
        store: com.hereliesaz.geministrator.memory.RoleRelevanceStore,
        /** The newest notes, skipping the ids it is told have been weighed by every free role (a bounded, paged read). */
        candidates: suspend (skip: Set<String>) -> List<com.hereliesaz.geministrator.memory.SortCandidate>,
    ): Int {
        if (!enabled) return 0
        val roles = activeRoles(resolveRoleCollection(persistence.roles.all())).filter { it.enabled && it.executionSource == com.hereliesaz.geministrator.domain.RoleExecutionSource.Agent }
        val busy = liveRuns.value.map { it.current }.flatMap { snapshot -> newestRun(snapshot.state.run).taskRuns.filterValues { it.status == TaskRunStatus.Running }.keys.mapNotNull { id -> snapshot.definition.tasks.firstOrNull { it.id == id }?.roleId?.value } }.toSet()
        val free = roles.filter { it.id.value !in busy }.map { com.hereliesaz.geministrator.memory.FreeCreature(it.id.value, it.name, it.description) }
        val done = store.all()
        val freeIds = free.map { it.roleId }.toSet()
        val skip = done.groupBy { it.memoryId }.filterValues { weights -> weights.map { it.roleId }.containsAll(freeIds) }.keys
        var recorded = 0
        for (assignment in com.hereliesaz.geministrator.memory.MemorySortPlanner.plan(true, queenCallAllowed(), free, candidates(skip), done)) {
            // The cap and the gate are asked before every call, not once: a pass stops the moment either says no.
            if (!queenCallAllowed() || advisoryGateFor(model.uses) != com.hereliesaz.geministrator.queen.CallDecision.Allow) break
            val weight = runCatchingCancellable { model.answer(com.hereliesaz.geministrator.memory.MemorySortPlanner.prompt(assignment)) }.getOrNull()
                ?.let(com.hereliesaz.geministrator.memory.MemorySortPlanner::parse) ?: continue
            store.record(com.hereliesaz.geministrator.memory.RoleRelevance(assignment.creature.roleId, assignment.candidate.memoryId, weight, nowEpochMillis()))
            recorded++
        }
        return recorded
    }

    /** The idle pass with the queen's own model (the one the disputes use, already held to the spend cap); 0 when she is away. */
    internal suspend fun sortMemoryWithQueenModel(
        store: com.hereliesaz.geministrator.memory.RoleRelevanceStore,
        candidates: suspend (skip: Set<String>) -> List<com.hereliesaz.geministrator.memory.SortCandidate>,
    ): Int {
        val model = resolveDisputeModels()?.queen ?: return 0
        return sortMemoryOnce(true, model, store, candidates)
    }

    /** True when the keeper's hourly spend cap leaves room for one more call of hers (also the tutorial's, see intro/TutorialLaunch.kt). */
    internal suspend fun queenCallAllowed(): Boolean {
        val cap = queenCaps().hourlySpendCapUsd
        return cap == null || com.hereliesaz.geministrator.queen.hourlyCapAllows(
            cap,
            com.hereliesaz.geministrator.workflow.hourlySpend(persistence, nowEpochMillis(), null, com.hereliesaz.geministrator.workflow.AmbientSpendLedger.Shared),
        )
    }

    /** What happened when the keeper accepted one of her suggestions. */
    internal enum class QueenAccept { Applied, NothingChanged }

    /**
     * The keeper accepts one of her suggestions. Only in the app (nothing remote or scripted reaches this). It
     * re-checks that the suggestion still stands, applies it with the call the keeper already has (a live edit of a
     * step that has not started, a rewind of one step and what follows it, the keeper's own pause), and only if that
     * took, marks it Adopted. A second tap, or a suggestion whose step has since started, changes nothing.
     */
    internal suspend fun acceptQueenSuggestion(proposalId: String): QueenAccept = queenDecisionMutex.withLock {
        val ledger = queenLedger ?: return@withLock QueenAccept.NothingChanged
        val proposal = ledger.state().proposals.firstOrNull {
            it.id == proposalId && it.source == ImprovementSource.Queen
        } ?: return@withLock QueenAccept.NothingChanged
        if (proposal.status != ProposalStatus.Proposed) return@withLock QueenAccept.NothingChanged
        val action = QueenAction.parse(proposal.action) ?: return@withLock QueenAccept.NothingChanged
        val runId = WorkflowRunId(proposal.cycleRunId)
        val seen = liveRun(runId)?.current?.let { snapshot -> snapshot.definition to newestRun(snapshot.state.run) }
            ?: return@withLock QueenAccept.NothingChanged
        val (definition, run) = seen
        if (queenAcceptRefused(proposal, definition, run, roles, queenCandidates(definition, run, queenSignals(definition, run, roles, queenStalled[run.id.value], queenCaps()), queenCaps(), roles, trainingUsage()))) return@withLock QueenAccept.NothingChanged
        // Claim the row first (a compare-and-set), so only one tap runs the side effect; give it back if that does not take.
        val now = nowEpochMillis()
        val claimed = ledger.decide(proposalId) {
            it.copy(
                status = ProposalStatus.Adopted,
                decidedAtEpochMillis = now,
                note = "You accepted it.",
            )
        }
        if (!claimed) return@withLock QueenAccept.NothingChanged
        val took = try {
            when (action) {
                QueenAction.RewordStep -> {
                    val edited = definition.copy(
                        tasks = definition.tasks.map { if (it.id.value == proposal.target) it.copy(objective = proposal.newText) else it },
                    )
                    applyLiveDefinitionEdit(edited, runId) > 0
                }
                QueenAction.RedoFromStep -> {
                    rewindToTask(TaskDefinitionId(proposal.target), runId)
                    true
                }
                QueenAction.Rest -> {
                    setKeeperPause(true, runId)
                    true
                }
                // The Nanny's finding about a template: put in the Improvement list now, where the keeper adopts it. Nothing running changes.
                QueenAction.TemplateChange -> {
                    val made = com.hereliesaz.geministrator.queen.nannyTemplateProposal(definition, run, proposal.target, now)
                    if (made == null) {
                        false
                    } else {
                        ledger.merge { state -> state.copy(proposals = state.proposals + if (state.proposals.any { it.id == made.id }) emptyList() else listOf(made)) }
                        true
                    }
                }
                // A shape change is only kept for next time: an ordinary note in the Improvement flow, never applied to this swarm.
                QueenAction.AddCheck, QueenAction.SplitStep, QueenAction.ReorderSteps, QueenAction.AddApproval -> {
                    val kept = com.hereliesaz.geministrator.queen.keptForNextTime(proposal, now)
                    ledger.merge { state -> state.copy(proposals = state.proposals + if (state.proposals.any { it.id == kept.id }) emptyList() else listOf(kept)) }
                    true
                }
                else -> false
            }
        } catch (failure: Throwable) {
            ledger.decide(proposalId, ProposalStatus.Adopted) { it.copy(status = ProposalStatus.Proposed, decidedAtEpochMillis = null, note = null) }
            throw failure
        }
        if (!took) {
            ledger.decide(proposalId, ProposalStatus.Adopted) { it.copy(status = ProposalStatus.Proposed, decidedAtEpochMillis = null, note = null) }
            return@withLock QueenAccept.NothingChanged
        }
        refreshQueenProposals()
        recordScore {
            com.hereliesaz.geministrator.workflow.improvement.suggestionScoreBatch(
                it, proposalId, proposal.cycleRunId, action.name, proposal.target, taken = true, atEpochMillis = now,
            )
        }
        QueenAccept.Applied
    }

    /** The keeper says no thanks. The same step and action are not offered again for two weeks. */
    internal suspend fun dismissQueenSuggestion(proposalId: String): Boolean = queenDecisionMutex.withLock {
        val ledger = queenLedger ?: return@withLock false
        val proposal = ledger.state().proposals.firstOrNull {
            it.id == proposalId && it.source == ImprovementSource.Queen
        }
        val now = nowEpochMillis()
        val changed = ledger.decide(proposalId) {
            it.copy(
                status = ProposalStatus.Dismissed,
                decidedAtEpochMillis = now,
                note = "You dismissed it.",
            )
        }
        if (changed && proposal != null) {
            recordScore {
                com.hereliesaz.geministrator.workflow.improvement.suggestionScoreBatch(
                    it, proposalId, proposal.cycleRunId, proposal.action.toString(), proposal.target, taken = false, atEpochMillis = now,
                )
            }
        }
        refreshQueenProposals()
        changed
    }

    private suspend fun refreshQueenProposals() {
        val ledger = queenLedger ?: return
        queenProposals = ledger.state().proposals.filter { it.source == ImprovementSource.Queen }
        runtimeMutex.withLock { publishCurrent() }
    }

    private fun queenNotesFor(definition: WorkflowDefinition, run: WorkflowRun): List<com.hereliesaz.geministrator.queen.QueenNote> =
        try {
            val review = liveRun(run.id)?.queenReview?.state
            val plea = takeoverPleas[run.id.value]?.let { waiting ->
                com.hereliesaz.geministrator.queen.QueenNote(
                    id = com.hereliesaz.geministrator.queen.queenNoteId(run.id.value, "antagonist", "takeover:${waiting.gateId}"),
                    voice = com.hereliesaz.geministrator.queen.QueenVoice.AntagonistAsks,
                    args = listOf(com.hereliesaz.geministrator.queen.queenSlot(waiting.role)),
                    takeover = com.hereliesaz.geministrator.queen.QueenTakeoverRef(run.id.value, waiting.gateId),
                )
            }
            listOfNotNull(plea) + com.hereliesaz.geministrator.queen.authorityNotes(definition, run, roles, authority.acts(run.id.value)) +
                com.hereliesaz.geministrator.queen.revisionAdvisoryNotes(run.id.value, revisionAdvisories[run.id.value].orEmpty()) +
                com.hereliesaz.geministrator.queen.queenUpdate(
                definition, run, roles, queenLevel(), review, researchRecords[run.id.value],
                missing = queenMissing[run.id.value].orEmpty(),
                disputes = queenDisputes[run.id.value].orEmpty(),
                stalledForMinutes = queenStalled[run.id.value],
                hiveSigns = hiveSignBook[run.id.value].orEmpty(),
                blockers = refreshBlockers(definition, run),
                // Quiet is the default level; it still shows her one status line, so she is not absent from a running swarm.
                essentialStatus = true,
                tutorial = queenTutorial[run.id.value].orEmpty(),
                suggestions = if (run.globalPause == null && run.spendPause == null) {
                    queenSuggestionNotes(queenProposals, run)
                } else {
                    emptyList()
                },
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            emptyList()
        }

    /** Cycles [run] until it is let go: once it has ended, nothing of it is left to settle and it is not on show. The caller holds [runtimeMutex]. */
    private fun startCycling(run: LiveRun) {
        if (run.cycleJob?.isActive == true) return
        run.cycleJob = runtimeScope.launch {
            var consecutiveFailures = 0
            while (isActive) {
                delay(CYCLE_INTERVAL_MILLIS)
                var failed = false
                run.lock.withLock {
                    val snapshot = run.current
                    // A finished run is cycled only while a session of it could not be stopped yet, or while a
                    // failure recorded outside the cycle has left work to end.
                    if (snapshot.state.run.status.isTerminal() && snapshot.state.handles.isEmpty() &&
                        !snapshot.state.run.hasUnsettledFailure()
                    ) {
                        runtimeMutex.withLock { settleEndedLocked(run) }
                        return@withLock
                    }

                    try {
                        // Only this run's lock is held here, so a slow step of one run holds up no other.
                        val nextState = run.coordinator.cycle(
                            project = snapshot.project,
                            definition = snapshot.definition,
                            state = snapshot.state,
                            nowEpochMillis = nowEpochMillis(),
                            artifactIdFactory = ::artifactId,
                        )
                        runtimeMutex.withLock {
                            val governed = antagonistWatchLocked(governHallMonitorLocked(snapshot.project, nextState), nowEpochMillis())
                            queenTickLocked(run, governed.run)
                            queenSuggestLocked(run, snapshot.definition, governed.run)
                            queenDisputeLocked(snapshot.definition, governed.run)
                            queenReviewLocked(governed.run)
                            queenTurnLocked(snapshot.definition, governed.run)
                            run.current = snapshot.copy(state = governed)
                            publish(run)
                            approveDelegatedGatesLocked(run)
                        }
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (failure: Exception) {
                        failed = true
                        val classified = classifyRuntimeFailure(failure)
                        // A transient error keeps the Live view; it is only replaced when the store
                        // is corrupted or the failure persists across several cycles.
                        val persistent = classified is ApplicationRuntimeFailure.Corrupted ||
                            consecutiveFailures + 1 >= TRANSIENT_FAILURE_LIMIT
                        if (persistent) {
                            runtimeMutex.withLock {
                                if (run === shown) publishFailure(classified)
                                else appLog("Runtime", "Run ${run.id.value} could not go on yet: ${classified.message}")
                            }
                        }
                    }
                }
                if (failed) {
                    consecutiveFailures += 1
                    delay(RETRY_BACKOFF_MILLIS * consecutiveFailures.coerceAtMost(MAX_BACKOFF_MULTIPLIER))
                } else {
                    consecutiveFailures = 0
                    fireHabitChoices(run.coordinator)
                    fireHabitLaunches()
                }
            }
        }
    }

    /**
     * Only the Antagonist's last review and the end of its case still need an ended run: apply them, then rest. A run that needs none of them and is not on show is let go.
     */
    private suspend fun settleEndedLocked(run: LiveRun) {
        val snapshot = run.current
        val ended = snapshot.state.run
        if (com.hereliesaz.geministrator.queen.antagonistReviewDue(ended) || ended.antagonistAttacks.isNotEmpty() ||
            takeoverPleas.containsKey(ended.id.value) || antagonistWatch.hasWork(ended.id.value)) {
            try {
                val settled = antagonistWatchLocked(snapshot.state, nowEpochMillis())
                if (settled !== snapshot.state) {
                    run.current = snapshot.copy(state = settled)
                    publish(run)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // It is tried again next cycle; the ended run is as it was persisted.
                return
            }
        }
        val reviewSent = queenReviewLocked(run.current.state.run)
        queenTurnLocked(run.current.definition, run.current.state.run, endedToo = false)
        // A review stays "due" when no model can give one, so what holds the run is work in hand, not work owed.
        if (run !== shown && reviewSent && !reviewUnderWay(ended.id.value) && !queenTurnUnderWay(ended.id.value) &&
            !takeoverPleas.containsKey(ended.id.value) && !antagonistWatch.hasWork(ended.id.value)) {
            letGo(run)
        }
    }

    /** Publishes [live] when it is on show; one in the background is scored, saved and kept up to date all the same. */
    private fun publish(live: LiveRun) {
        if (!live.unfinished) linkedFolders.release(live.id)
        if (live === shown) {
            publishCurrent()
            return
        }
        val (project, definition, state) = live.current
        scoreAsItHappens(definition, state.run)
        saveArtifactsAsMade(project, definition, state.run)
        // The queen's notes in it also bring what blocks the run up to date.
        publishSwarms(live)
        if (state.run.status.isTerminal()) endedUnseen.tryEmit(state.run)
    }

    /** Brings [liveSwarms] up to date with which runs are live and which is on show; [changed] is read again. The caller holds [runtimeMutex]. */
    private fun publishSwarms(changed: LiveRun? = null) {
        val before = swarmsNow.value.associateBy { it.run.id }
        swarmsNow.value = liveRuns.value.sortedByDescending { it === shown }.map { live ->
            before[live.id]?.takeIf { live !== changed } ?: live.current.let { presentationOf(it.project, it.definition, it.state.run) }
        }
    }

    private fun presentationOf(project: Project, definition: WorkflowDefinition, run: WorkflowRun) =
        LiveWorkflowPresentation(
            project = project, definition = definition, run = run, roles = roles, queen = queenNotesFor(definition, run),
            reachableSources = reachableSources[run.id.value],
        )

    private fun publishCurrent() {
        val snapshot = current
        if (snapshot != null) {
            scoreAsItHappens(snapshot.definition, snapshot.state.run)
            saveArtifactsAsMade(snapshot.project, snapshot.definition, snapshot.state.run)
        }
        publishSwarms(shown)
        val presentation = viewingRun?.let { presentationOf(it.project, it.definition, it.run) }
            ?: snapshot?.let { onShow -> swarmsNow.value.firstOrNull { it.run.id == onShow.state.run.id } }
            ?: return
        publisher.publish(ApplicationRuntimeState.Live(presentation))
    }

    /**
     * Saves a live run's new artifacts to the project's folder when the keeper switched that on (docs/Artifact-Folders.md).
     * Only a live run's, never those of a historical one being viewed; what was already written is skipped.
     */
    private fun saveArtifactsAsMade(project: Project, definition: WorkflowDefinition, run: WorkflowRun) {
        sendArtifactsAsMade(project, definition, run)
        if (!ArtifactFolderSettings.automatic(project.id.value)) return
        val entries = artifactEntries(definition, run)
        val written = ArtifactFolderSettings.saved(run.id.value)
        // Publishing is frequent: nothing new to write means nothing is loaded or launched.
        if (entries.none { it.artifact.id.value !in written }) return
        runtimeScope.launch {
            runCatching {
                val number = hiveRunNumber(run, persistence.runs.byProject(project.id))
                ArtifactSaver.save(project.id.value, definition, run, number, entries, onlyUnsaved = true)
            }
        }
    }

    /** Sends a live run's new artifacts to the keeper's private repository when they switched that on (docs/Private-Repository.md). */
    private fun sendArtifactsAsMade(project: Project, definition: WorkflowDefinition, run: WorkflowRun) {
        if (!PrivateRepositoryKeeper.unsent(definition, run)) return
        runtimeScope.launch {
            runCatching {
                val number = hiveRunNumber(run, persistence.runs.byProject(project.id))
                PrivateRepositoryKeeper.sendFiles(project, definition, run, number)
            }
        }
    }

    internal fun publishFailure(failure: Throwable) {
        val message = failure.message
            ?.takeIf(String::isNotBlank)
            ?: failure::class.simpleName.orEmpty().ifBlank { "Runtime failure" }
        com.hereliesaz.geministrator.log.AppLog.record("Runtime", "Startup failure: $message")
        publisher.publish(
            when (failure) {
                is ApplicationRuntimeFailure.Disconnected -> ApplicationRuntimeState.Disconnected(message)
                is ApplicationRuntimeFailure.Corrupted -> ApplicationRuntimeState.ResumeFailed(message, isCorrupted = true)
                else -> ApplicationRuntimeState.ResumeFailed(message)
            },
        )
    }

    suspend fun recoverFromCorruption() {
        val settingsPersistence = persistence as? DurableWorkflowPersistence ?: return
        settingsPersistence.recoverFromCorruption()
        load(reread = true)
    }

    suspend fun checkProviderHealth(): Map<String, Result<AgentCapabilities>> {
        val results = mutableMapOf<String, Result<AgentCapabilities>>()
        for (providerId in providerRegistry.providerIds) {
            val provider = providerRegistry.provider(providerId) ?: continue
            results[providerId.value] = runCatchingCancellable { provider.capabilities() }
        }
        return results
    }

    suspend fun exportJson(): String? =
        (persistence as? DurableWorkflowPersistence)?.exportJson()

    suspend fun exportCurrentProjectFile(): IveProjectExport? {
        val project = when (val snapshot = state.value) {
            is ApplicationRuntimeState.NoRun -> snapshot.project
            is ApplicationRuntimeState.Live -> snapshot.presentation.project
            else -> runtimeMutex.withLock { viewingRun?.project ?: current?.project }
        } ?: return null
        val settingsPersistence = persistence as? DurableWorkflowPersistence ?: return null
        val encoded = settingsPersistence.exportProjectFile(project.id, nowEpochMillis())
        return IveProjectExport(
            projectId = project.id.value,
            projectName = project.name,
            fileName = (project.name + "-" + project.id.value.takeLast(8)).asIveFileName(),
            content = com.hereliesaz.geministrator.workflow.ExportedBundleSignature.seal(encoded, bundleKeys.keyBytes()),
        )
    }

    /** Reads [content] without importing it: the project it holds and whether this device signed it. Throws when it is no project file. */
    fun describeProjectFile(fileName: String, content: String): HeldProjectFile {
        val opened = com.hereliesaz.geministrator.workflow.ExportedBundleSignature.open(content, bundleKeys.keyBytes())
        val snapshot = com.hereliesaz.geministrator.persistence.decodeProjectFile(opened.payload,
            com.hereliesaz.geministrator.persistence.SettingsWorkflowPersistence.defaultJson)
        return HeldProjectFile(fileName, snapshot.projects.single().name, opened.trust, content)
    }

    /** Reads and checks a `.ive` file and says what is in it beside what is here; nothing is written. Throws when it is not one this app can read. */
    suspend fun previewProjectFile(content: String): com.hereliesaz.geministrator.persistence.ProjectFilePreview {
        val opened = com.hereliesaz.geministrator.workflow.ExportedBundleSignature.open(content, bundleKeys.keyBytes())
        val incoming = com.hereliesaz.geministrator.persistence.decodeProjectFile(opened.payload,
            com.hereliesaz.geministrator.persistence.SettingsWorkflowPersistence.defaultJson)
        val here = com.hereliesaz.geministrator.persistence.PersistenceIds(
            definitions = persistence.definitions.all().mapTo(hashSetOf()) { it.id.value },
            runs = incoming.runs.mapNotNullTo(hashSetOf<String>()) { run -> persistence.runs.get(run.id)?.id?.value },
            roles = persistence.roles.all().mapTo(hashSetOf()) { it.id.value },
        )
        return incoming.previewBeside(here, content, opened.trust)
    }

    /**
     * Brings a `.ive` file in, whole or the parts in [choice], signed or not: the caller has already told the keeper what the signature of one
     * from elsewhere is worth. A chosen import leaves what is here as it is, the swarm on screen included;
     * with no project here before it, the imported one is opened.
     */
    suspend fun importProjectFile(content: String, choice: com.hereliesaz.geministrator.persistence.ProjectFileChoice? = null): Project {
        val settingsPersistence = persistence as? DurableWorkflowPersistence
            ?: error(".ive project import requires durable persistence")
        val encoded = com.hereliesaz.geministrator.workflow.ExportedBundleSignature.open(content, bundleKeys.keyBytes()).payload
        val incoming = com.hereliesaz.geministrator.persistence.decodeProjectFile(encoded,
            com.hereliesaz.geministrator.persistence.SettingsWorkflowPersistence.defaultJson).projects.single()
        // Mail between creatures belongs to the project that had this id; one that is still here keeps its own.
        if (choice == null || persistence.projects.get(incoming.id) == null) providerRegistry.peerMailbox.forgetProject(incoming.id.value)
        val project = settingsPersistence.importProjectFile(encoded, choice)
        if (choice != null && state.value is ApplicationRuntimeState.NoProject) loadLatest()
        return project
    }

    /** Shows the newest run of [projectId], or that it has none. The runs live elsewhere go on. */
    suspend fun openProject(projectId: ProjectId) = launchMutex.withLock {
        publisher.publish(ApplicationRuntimeState.Loading)
        try {
            val project = persistence.projects.get(projectId)
                ?: error("Project ${projectId.value} was not found")
            val knownHives = persistence.definitions.all().mapTo(mutableSetOf()) { it.id }
            val run = persistence.runs.byProject(projectId)
                // A nested child belongs to its parent's run; it is never the run on screen.
                .filter { it.workflowDefinitionId in knownHives && WorkflowRunNestedWorkflowClient.nestingDepth(it.id) == 0 }
                .maxByOrNull(WorkflowRun::updatedAtEpochMillis)
            if (run == null) {
                showNothing(ApplicationRuntimeState.NoRun(project = project, roles = roles))
            } else {
                adopt(project, run, show = true)
            }
        } catch (cancellation: CancellationException) {
            restorePublishedState()
            throw cancellation
        } catch (failure: Throwable) {
            showFailure(failure)
        }
    }

    suspend fun importJson(encoded: String) {
        val durable = persistence as? DurableWorkflowPersistence ?: return
        durable.importJson(encoded)
        load(reread = true)
    }

    /**
     * Before a stored run is opened: what it keeps of its providers' answers against what was recorded when they arrived.
     * A difference becomes an event of the run, which the chat and the Log say; the run opens either way.
     */
    private suspend fun checkProviderAnswers(run: WorkflowRun) {
        val gateway = sessionGateway as? ProviderBackedManagedSessionGateway ?: return
        val journal = runCatchingCancellable { persistence.eventChainStatus(run.id) }
            .getOrDefault(com.hereliesaz.geministrator.events.ChainStatus.NoChain)
        gateway.checkResponseRecord(run, journal)
    }

    /** Whether the current run's events still match the hash chain recorded as they were written. */
    suspend fun loadRunLogIntegrity(): com.hereliesaz.geministrator.events.ChainStatus {
        val runId = runtimeMutex.withLock { current?.state?.run?.id } ?: return com.hereliesaz.geministrator.events.ChainStatus.NoChain
        return persistence.eventChainStatus(runId)
    }

    private val uiJournalMutex = Mutex()
    private val uiJournals = HashMap<WorkflowRunId, UiEventJournal>()

    /**
     * Writes one UI event of [runId] (a card the world showed, a widget the keeper changed) to that run's journal beside its events
     * ([UiEventJournal]); the writer numbers from the records the run already holds and stamps each with how many run events came before it.
     * Throws [IllegalArgumentException] for a record the journal refuses (nothing is written then).
     */
    suspend fun recordUiEvent(runId: WorkflowRunId, kind: String, payloadJson: String, x: Double, y: Double) {
        val journal = uiJournalMutex.withLock {
            uiJournals[runId] ?: run {
                val held = persistence.events.forRun(runId)
                UiEventJournal(
                    runId, RepositoryWorkflowEventSink(persistence.events),
                    tickOf = { persistence.events.forRun(runId).count { it !is UiEventRecorded }.toLong() },
                    nowEpochMillis = ::nowEpochMillis,
                    firstSeq = held.count { it is UiEventRecorded }.toLong(),
                ).also { uiJournals[runId] = it }
            }
        }
        journal.record(kind, payloadJson, x, y)
    }

    /** Load the active journal, or the historical run currently shown when explicitly requested by the UI. */
    suspend fun loadRunTimeline(shown: Boolean = false): List<WorkflowEvent> {
        val runId = runtimeMutex.withLock {
            if (shown) viewingRun?.run?.id ?: current?.state?.run?.id else current?.state?.run?.id
        } ?: return emptyList()
        return persistence.events.forRun(runId)
    }

    /** The journal of the run [runId], on show or not. */
    suspend fun loadRunTimeline(runId: WorkflowRunId): List<WorkflowEvent> = persistence.events.forRun(runId)

    /**
     * Rebuild the shown run's starting Echo from settled earlier runs and their own journals.
     * Only runs settled by this run's creation are included, so historical inspection cannot
     * import future activity. Legacy runs without exact snapshots contribute nothing.
     */
    internal suspend fun loadEchoHistory(before: WorkflowRun): Map<RoleDefinitionId, Int> {
        var history = EchoHistory()
        for (run in settledRunsBefore(before)) {
            history = history.advance(run, usageReports(run), memoryAuthorsOfRun(run))
        }
        return history.withBirths(before.roleSnapshot).balances
    }

    /** Settled runs with exact snapshots, oldest first; only those settled by [before]'s creation (all settled runs when null). */
    private suspend fun settledRunsBefore(before: WorkflowRun?): List<WorkflowRun> =
        loadRunHistory().flatMap { it.second }.distinctBy { it.id }
            .filter { it.id != before?.id && (before == null || it.updatedAtEpochMillis <= before.createdAtEpochMillis) &&
                it.status in setOf(WorkflowRunStatus.Completed, WorkflowRunStatus.Failed, WorkflowRunStatus.Cancelled) &&
                it.definitionSnapshot != null && it.roleSnapshot.isNotEmpty() }
            .sortedWith(compareBy({ it.updatedAtEpochMillis }, { it.id.value }))

    /**
     * What each role is made of and the numbers the settled runs have given it (RoleReport.kt), for the queen's planning
     * and the nanny's and antagonist's tasks. Only settled runs count, the same as for the inspector.
     */
    internal suspend fun roleReportsFor(roles: Collection<RoleDefinition>): Map<RoleDefinitionId, String> {
        var echo = EchoHistory()
        var resonance = ResonanceHistory()
        var operational = OperationalHistory()
        val marks = swarmMarks()
        for (run in settledRunsBefore(null)) {
            val reports = usageReports(run)
            echo = echo.advance(run, reports, memoryAuthorsOfRun(run))
            resonance = resonance.advance(
                run, reports, run.id.value in marks.keeperPoor, marks.pointsOf(run.id.value), run.id.value in marks.queenPoor,
            )
            operational = operational.advance(run, reports)
        }
        return roleReports(roles, echo.withBirths(roles.toList()).balances, resonance.balances, operationalTraits(operational.profiles))
    }

    /**
     * Each of [roles]' Echo and Resonance as the record now stands, for the queen to read. One never seen stands at no
     * Echo and the starting Resonance. The Echo is null where the core that reads it is not there.
     */
    internal suspend fun creatureHoldings(roles: Collection<RoleDefinition>): Map<RoleDefinitionId, Pair<Int?, Int>> {
        val echo = try {
            var history = EchoHistory()
            for (run in settledRunsBefore(null)) history = history.advance(run, usageReports(run), memoryAuthorsOfRun(run))
            history.withBirths(roles.toList()).balances
        } catch (_: NativeCoreUnavailable) {
            null
        }
        val resonances = resonanceBalances(null)
        val start = EcologyValueBook.now().resonanceStart
        return roles.associate { it.id to (echo?.let { held -> held[it.id] ?: 0 } to (resonances[it.id] ?: start)) }
    }

    /** Who wrote each stored memory the run's requests carried, from the live memory layer; empty if none is attached. */
    internal suspend fun memoryAuthorsOfRun(run: WorkflowRun): Map<String, Set<RoleDefinitionId>> =
        runCatchingCancellable {
            val reports = usageReports(run)
            val views = listOf(run) + run.earlierAttempts.map { run.holding(it) }
            val carried = views.flatMapTo(linkedSetOf()) { view -> reportedMemoryReads(view, reports).values.flatten() }
            if (carried.isEmpty()) emptyMap() else com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.memoryAuthors(run.id.value, carried)
        }.getOrDefault(emptyMap())

    private suspend fun usageReports(run: WorkflowRun) = persistence.events.forRun(run.id)
        .filterIsInstance<com.hereliesaz.geministrator.events.ProviderUsageRecorded>()

    /** The Resonance each role had when [before] began, from settled earlier runs only (see Resonance.kt). */
    internal suspend fun loadResonanceHistory(before: WorkflowRun): Map<RoleDefinitionId, Int> = resonanceBalances(before)

    /** The Resonance the runs settled by [before] leave, each as its verdict and review now stand. */
    private suspend fun resonanceBalances(before: WorkflowRun?): Map<RoleDefinitionId, Int> {
        val marks = swarmMarks()
        return settledRunsBefore(before).fold(ResonanceHistory()) { history, run ->
            history.advance(
                run, usageReports(run), run.id.value in marks.keeperPoor, marks.pointsOf(run.id.value), run.id.value in marks.queenPoor,
            )
        }.balances
    }

    /** What crossed each dependency of [before]'s hive over its settled earlier runs (TissueLife.kt), by (producer, consumer) task ids. */
    internal suspend fun loadSynapseUse(before: WorkflowRun): Map<Pair<String, String>, SynapseUse> =
        settledRunsBefore(before).filter { it.workflowDefinitionId == before.workflowDefinitionId }
            .fold(emptyMap<Pair<String, String>, SynapseUse>()) { use, run -> advanceSynapseUse(use, run, usageReports(run)) }

    /** What each provider's requests usually took when [before] began, from settled earlier runs only (TissueLife.kt). */
    internal suspend fun loadUsualPace(before: WorkflowRun): Map<com.hereliesaz.geministrator.domain.AgentProviderId, Long> =
        usualPace(settledRunsBefore(before).flatMap { usageReports(it) }, EcologyValueBook.at(before.createdAtEpochMillis))

    /** What each role had been observed to do when [before] began, from settled earlier runs only (OperationalGenome.kt). */
    internal suspend fun loadOperationalProfiles(before: WorkflowRun): Map<RoleDefinitionId, RoleProfile> =
        settledRunsBefore(before).fold(OperationalHistory()) { history, run -> history.advance(run, usageReports(run)) }.profiles

    /**
     * The children a workflow's reviewers have pollinated so far (see ReviewerPollen.kt), rebuilt from its settled runs
     * and their journals. Each has a fixed ID, so saving the ones not yet in the roster is idempotent. A role's latest
     * snapshot stands for it, so a later edit to a producer shows in children born after it.
     */
    internal suspend fun pollinatedChildren(
        workflow: com.hereliesaz.geministrator.domain.WorkflowDefinitionId,
    ): List<RoleDefinition> {
        var history = PollenHistory(workflow)
        val roles = mutableMapOf<RoleDefinitionId, RoleDefinition>()
        val settled = mutableMapOf<String, Long>()
        for (run in settledRunsBefore(null).filter { it.workflowDefinitionId == workflow }) {
            run.roleSnapshot.forEach { roles[it.id] = it }
            history = history.advance(run, usageReports(run))
            settled[run.id.value] = run.updatedAtEpochMillis
        }
        val children = history.pollinations.mapNotNull { pollinatedChild(it, roles)?.withInheritedAnatomy(roles) }
        recordDescent(children.map { descentOf(it, emptyList(), settled[it.hatchedFromRunId] ?: 0L) })
        return children
    }

    private fun descentOf(
        child: RoleDefinition, pairs: List<com.hereliesaz.geministrator.workflow.improvement.DescentPair>, bornAt: Long,
    ): com.hereliesaz.geministrator.workflow.improvement.Descent {
        val parents = child.parents.map { it.value }
        return com.hereliesaz.geministrator.workflow.improvement.Descent(
            child.id.value, parents, pairs.filter { it.a in parents && it.b in parents }, child.hatchedFromRunId, bornAt,
        )
    }

    /** Who each new creature descends from, kept once (Descent.kt). Best effort: a birth never fails for it. */
    private suspend fun recordDescent(births: List<com.hereliesaz.geministrator.workflow.improvement.Descent>) {
        val store = queenScoreStore ?: return
        if (births.isEmpty()) return
        try {
            store.append { com.hereliesaz.geministrator.workflow.improvement.QueenScoreBatch(births = births) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            appLog("Hatching", "Descent not recorded: ${failure::class.simpleName}")
        }
    }

    /**
     * Send the roles whose Resonance is spent dormant: switched off, never deleted, and woken by
     * [wakeDormantRoles] when what silenced them is taken back. Skips any role a saved hive still names and everything
     * while a run is live, so no plan loses a worker mid-flight. Returns the roles retired. Called only when the keeper
     * has switched pruning on.
     */
    internal suspend fun pruneSilentRoles(): List<RoleDefinitionId> {
        if (liveRuns.value.any { it.unfinished } || reviewsPending()) return emptyList()
        val balances = resonanceBalances(null)
        val named = persistence.definitions.all().flatMap { it.tasks }.mapNotNull { it.roleId }.toSet()
        val retired = silentRoles(persistence.roles.all(), balances).filter { it.id !in named }
        val asleep = roleMutex.withLock {
            // As each stands now: one edited or named meanwhile keeps the edit.
            val chosen = retired.map { it.id }.toSet()
            persistence.roles.all().filter { it.id in chosen && it.enabled }
                .onEach { persistence.roles.put(it.copy(enabled = false, dormant = true)) }
                .map { it.id }
        }
        if (asleep.isNotEmpty()) loadLatest()
        return asleep
    }

    /**
     * Wakes each dormant role whose Resonance, worked out from the record as it now stands, is no longer spent
     * (docs/Procedural-Ecosystem.md, section 4). Waking takes no switch. Returns the roles woken.
     */
    internal suspend fun wakeDormantRoles(): List<RoleDefinitionId> {
        val asleep = persistence.roles.all().filter { it.dormant && !it.enabled }
        if (asleep.isEmpty()) return emptyList()
        val waking = wakingRoles(asleep, resonanceBalances(null))
        if (waking.isEmpty()) return emptyList()
        val woken = roleMutex.withLock {
            // Read again: the record took time to work out, and the role may have been changed meanwhile.
            stillWaking(persistence.roles.all(), waking).onEach { persistence.roles.put(it) }.map { it.id }
        }
        if (woken.isNotEmpty()) loadLatest()
        return woken
    }

    /**
     * Use the completed run's own journal and historical starting balance at birth.
     * The caller retains the existing disabled-child adoption and save-once path.
     */
    internal suspend fun hatchWithEcho(run: WorkflowRun, roles: Collection<RoleDefinition>): RoleDefinition? {
        if (run.status != WorkflowRunStatus.Completed) return null
        val reports = usageReports(run)
        val echo = echoAfter(run)
        val configuredModels = providerRegistry.providerIds.mapNotNull { id ->
            providerRegistry.provider(id)?.configuredModelId?.takeIf { it.isNotBlank() }?.let { id to it }
        }.toMap()
        val child = hatchFromRun(run, roles, echo, reports, configuredModels)
            ?.withInheritedAnatomy((roles + run.roleSnapshot).associateBy(RoleDefinition::id))
            ?: return null
        val shared = if (run.roleSnapshot.isEmpty()) emptyList() else hatchShared(run, hatchContributors(run, roles), reports)
        recordDescent(listOf(descentOf(child, shared, run.updatedAtEpochMillis)))
        return child
    }

    /** Each role's Echo, in hundredths, as [run] left it: what it began with, and what it heard in the run. */
    private suspend fun echoAfter(run: WorkflowRun): Map<RoleDefinitionId, Int> =
        EchoHistory(balances = loadEchoHistory(run)).advance(run, usageReports(run), memoryAuthorsOfRun(run)).balances

    suspend fun saveRole(role: RoleDefinition) {
        roleMutex.withLock { putRole(role) }
        loadLatest()
    }

    /** Caller holds [roleMutex]. */
    private suspend fun putRole(role: RoleDefinition) {
        // One switched on is awake, so switching it off again later is your own choice and stays.
        persistence.roles.put(if (role.enabled && role.dormant) role.copy(dormant = false) else role)
    }

    /** The role as it is kept, or as it came with the app; null when there is none by that ID. */
    internal suspend fun keptRole(roleId: String): RoleDefinition? =
        persistence.roles.all().firstOrNull { it.id.value == roleId } ?: BuiltInRoles.all.firstOrNull { it.id.value == roleId }

    /** Keeps [edit] of the role as it stands at this moment; false when there is no such role. */
    internal suspend fun changeRole(roleId: String, edit: (RoleDefinition) -> RoleDefinition): Boolean {
        roleMutex.withLock { putRole(edit(keptRole(roleId) ?: return false)) }
        loadLatest()
        return true
    }

    suspend fun saveRoleCollection(activeRoleCollection: List<RoleDefinition>) {
        requireStarterRoleCoverage(activeRoleCollection)
        roleMutex.withLock {
            val existing = persistence.roles.all()
            val nextRoles = roleCollectionEntries(activeRoleCollection, existing)
            persistence.replaceCatalog(
                definitions = persistence.definitions.all(),
                roles = nextRoles,
            )
        }
    }

    suspend fun resetRoleCollection() {
        roleMutex.withLock {
            val existing = persistence.roles.all()
            val nextRoles = defaultRoleCollectionEntries(existing)
            persistence.replaceCatalog(
                definitions = persistence.definitions.all(),
                roles = nextRoles,
            )
        }
    }

    suspend fun assignWorkflowCompute(
        workflowDefinitionId: WorkflowDefinitionId,
        target: ComputeDelegationTarget,
    ) {
        updateComputeDelegation(workflowDefinitionId) { definition ->
            definition.withWorkflowComputeDelegation(target)
        }
    }

    suspend fun assignRoleCompute(
        workflowDefinitionId: WorkflowDefinitionId,
        roleId: RoleDefinitionId,
        target: ComputeDelegationTarget,
    ) {
        updateComputeDelegation(workflowDefinitionId) { definition ->
            definition.withRoleComputeDelegation(roleId, target)
        }
    }

    suspend fun assignTaskCompute(
        workflowDefinitionId: WorkflowDefinitionId,
        taskDefinitionId: TaskDefinitionId,
        target: ComputeDelegationTarget,
    ) {
        updateComputeDelegation(workflowDefinitionId) { definition ->
            definition.withTaskComputeDelegation(taskDefinitionId, target)
        }
    }

    private suspend fun updateComputeDelegation(
        workflowDefinitionId: WorkflowDefinitionId,
        transform: (WorkflowDefinition) -> WorkflowDefinition,
    ) {
        holding { live ->
            val active = live?.current
            val viewed = viewingRun
            val base = when {
                active?.definition?.id == workflowDefinitionId -> active.definition
                viewed != null && !viewed.deleted && viewed.definition.id == workflowDefinitionId -> viewed.definition
                else -> persistence.definitions.get(workflowDefinitionId)
            } ?: error("Workflow definition " + workflowDefinitionId.value + " was not found")

            val updated = transform(base)
            if (updated == base) return@holding
            persistence.definitions.put(updated)

            if (live != null && active?.definition?.id == workflowDefinitionId) {
                live.current = live.current.copy(definition = updated)
            }
            if (viewed?.definition?.id == workflowDefinitionId) {
                viewingRun = viewed.copy(definition = updated)
            }
            if (
                current?.definition?.id == workflowDefinitionId ||
                viewingRun?.definition?.id == workflowDefinitionId
            ) {
                publishCurrent()
            }
        }
        // Another live run of the same hive takes it too.
        for (other in liveRuns.value) {
            if (other === shown || other.current.definition.id != workflowDefinitionId) continue
            holding(other.id) { live -> if (live != null) live.current = live.current.copy(definition = transform(live.current.definition)) }
        }
    }

    fun validateCurrentWorkflow(): List<String> {
        val definition = current?.definition ?: return emptyList()
        return WorkflowGraphValidator.validate(definition).map { it.humanReadable() }
    }

    suspend fun exportDiagnosticBundle(): String {
        val snapshot = runtimeMutex.withLock { current }
        val run = snapshot?.state?.run
        val definition = snapshot?.definition
        val events = if (run != null) persistence.events.forRun(run.id) else emptyList()

        val retryCount = events.count { it is com.hereliesaz.geministrator.events.RetryScheduled }
        val failureCount = events.count { it is com.hereliesaz.geministrator.events.TaskFailed }
        val escalationCount = events.count { it is com.hereliesaz.geministrator.events.TaskEscalated }
        val artifactCount = events.count { it is com.hereliesaz.geministrator.events.ArtifactCreated }
        val durationMs = if (run != null) run.updatedAtEpochMillis - run.createdAtEpochMillis else 0L

        val startsByTask = events
            .filterIsInstance<com.hereliesaz.geministrator.events.TaskStarted>()
            .groupBy { it.taskDefinitionId }
            .mapValues { (_, starts) -> starts.minOf { it.occurredAtEpochMillis } }
        val completionsByTask = events
            .filterIsInstance<com.hereliesaz.geministrator.events.TaskCompleted>()
            .associateBy { it.taskDefinitionId }

        return buildString {
            appendLine("{")
            appendLine("  \"schema\": \"aive-diagnostic-v1\",")
            appendLine("  \"runId\": ${jsonStr(run?.id?.value)},")
            appendLine("  \"objective\": ${jsonStr(run?.objective)},")
            appendLine("  \"status\": ${jsonStr(run?.status?.name)},")
            appendLine("  \"durationMs\": $durationMs,")
            appendLine("  \"taskCount\": ${definition?.tasks?.size ?: 0},")
            appendLine("  \"taskRunCount\": ${run?.taskRuns?.size ?: 0},")
            appendLine("  \"eventCount\": ${events.size},")
            appendLine("  \"retryCount\": $retryCount,")
            appendLine("  \"failureCount\": $failureCount,")
            appendLine("  \"escalationCount\": $escalationCount,")
            appendLine("  \"artifactCount\": $artifactCount,")
            appendLine("  \"taskRuns\": [")
            val taskRuns = run?.taskRuns?.values?.toList() ?: emptyList()
            taskRuns.forEachIndexed { index, taskRun ->
                val comma = if (index < taskRuns.size - 1) "," else ""
                val taskStart = startsByTask[taskRun.taskDefinitionId]
                val taskEnd = completionsByTask[taskRun.taskDefinitionId]?.occurredAtEpochMillis
                val taskDurationMs = if (taskStart != null && taskEnd != null) taskEnd - taskStart else "null"
                appendLine("    {\"id\": ${jsonStr(taskRun.taskDefinitionId.value)}, \"status\": ${jsonStr(taskRun.status.name)}, \"attempt\": ${taskRun.attempt}, \"durationMs\": $taskDurationMs, \"providerId\": ${jsonStr(taskRun.assignedProviderId?.value)}}$comma")
            }
            appendLine("  ]")
            append("}")
        }
    }

    private fun jsonStr(value: String?): String {
        if (value == null) return "null"
        val escaped = buildString {
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    else -> if (ch.code < 0x20) append("\\u${ch.code.toString(16).padStart(4, '0')}") else append(ch)
                }
            }
        }
        return "\"$escaped\""
    }

    private fun WorkflowRunStatus.isTerminal() =
        this == WorkflowRunStatus.Completed ||
            this == WorkflowRunStatus.Failed ||
            this == WorkflowRunStatus.Cancelled

    private fun artifactId(
        taskRun: TaskRun,
        artifact: ProviderArtifact,
        index: Int,
    ) = ArtifactId("${taskRun.id.value}:${artifact.kind}:${taskRun.attempt}:$index")

    companion object {
        private const val CYCLE_INTERVAL_MILLIS = 1_000L
        private const val QUEEN_REVIEW_REFRESH_MILLIS = 2_000L
        private const val QUEEN_SUGGEST_REFRESH_MILLIS = 5_000L
        private const val TRAINING_USAGE_REFRESH_MILLIS = 60_000L
        private const val RETRY_BACKOFF_MILLIS = 2_000L
        private const val MAX_BACKOFF_MULTIPLIER = 15
        private const val TRANSIENT_FAILURE_LIMIT = 3

        internal fun classifyResumeFailure(failure: Throwable): ApplicationRuntimeFailure =
            classifyRuntimeFailure(failure)

        internal fun classifyRuntimeFailure(failure: Throwable): ApplicationRuntimeFailure = when (failure) {
            is ApplicationRuntimeFailure -> failure
            is PersistenceCorruptionException -> ApplicationRuntimeFailure.Corrupted(
                failure.message ?: "Workflow persistence is corrupted",
                failure,
            )
            is ManagedSessionFailure.ProviderUnavailable -> ApplicationRuntimeFailure.Disconnected(
                failure.message ?: "Source runtime is unavailable",
                failure,
            )
            else -> ApplicationRuntimeFailure.Resume(
                failure.message ?: "Runtime operation failed",
                failure,
            )
        }

        suspend fun create(
            providers: Collection<AgentProvider>,
            scope: CoroutineScope,
            persistence: WorkflowPersistence = com.hereliesaz.geministrator.persistence.WorkflowPersistenceFactory.durable,
            executorIntegrations: TaskExecutorIntegrationRegistry = TaskExecutorIntegrationRegistry.Empty,
            roleSurfaceRuntime: RoleSurfaceRuntimeRegistry = RoleSurfaceRuntimeRegistry.Empty,
            providerRegistry: AgentProviderRegistry? = null,
            orchestrationUtilities: LocalOrchestrationUtilityFamily =
                DeterministicLocalOrchestrationUtilities,
            localModelLibrary: LocalModelLibrary = MemoryEmbeddingModel.library,
            /** Opt-in, task-scoped external agent conversation channel. Off unless explicitly provided. */
            duplexAttachment: DuplexSessionAttachment? = null,
            /** Repository and artifact chunks offered to the Context Packer; upstream artifacts only by default. */
            contextRetriever: com.hereliesaz.geministrator.retrieval.ContextRetriever? =
                com.hereliesaz.geministrator.retrieval.SimilarityContextRetriever(
                    listOf(com.hereliesaz.geministrator.retrieval.ArtifactChunkSource),
                ),
            /** The keeper's spend caps (Keeper's room, This device); none unless provided. */
            spendCaps: () -> SpendCaps = { SpendCaps() },
            /** How much the queen tells the keeper in Messages (Keeper's room, This device); Quiet unless provided. */
            queenLevel: () -> com.hereliesaz.geministrator.queen.QueenLevel = { com.hereliesaz.geministrator.queen.QueenLevel.Quiet },
            /** Where the queen's suggestions are kept and decided (the improvement ledger); none unless provided. */
            queenLedger: com.hereliesaz.geministrator.workflow.improvement.ImprovementStore? = null,
            /** Append-only reward score and choice-outcome ledger for the Queen and app. */
            queenScoreStore: com.hereliesaz.geministrator.workflow.improvement.QueenScoreStore? = null,
            /** What this device's steps have taken, so the queen's Auto time allowance learns (Time allowed); keeps nothing unless provided. */
            deadlineHistory: com.hereliesaz.geministrator.workflow.DeadlineHistory =
                com.hereliesaz.geministrator.workflow.DeadlineHistory.None,
            /** Opt-in OTLP trace export of finished runs (docs/architecture/OBSERVABILITY.md); null exports nothing. */
            traceExport: com.hereliesaz.geministrator.telemetry.WorkflowTraceExport? = null,
            /** The keeper's approval habits (workflow/ProgressiveDelegation.kt); null leaves every gate asking. */
            delegations: ProgressiveDelegationStore? = null,
            /**
             * Where the runtime's own work (the cycle that polls sessions and persists runs) runs. The app passes
             * `Dispatchers.Default` so it is not on the UI thread; null keeps [scope]'s dispatcher, which is what a
             * test's scheduler needs to stay deterministic.
             */
            runtimeDispatcher: kotlinx.coroutines.CoroutineDispatcher? = null,
            /** Decides which approved habits answer a task with no model call; null replays nothing. */
            habitReplay: com.hereliesaz.geministrator.memory.procedural.HabitReplayPlanner? = null,
            /** Whether habit learning is on; replay learns and replays only while it is. */
            habitLearningOn: () -> Boolean = { true },
            /**
             * Reads every persisted run through the native habit observers ([NativeWorkflowHabitObservers]); without it only the Kotlin
             * [HabitFlagObserver] runs. The app sets it. The native core missing or from another API version throws [NativeCoreUnavailable] when the runtime is built.
             */
            nativeHabitObservers: Boolean = false,
            /** False opens the store only to read it: no kept run is resumed, so nothing is dispatched (`aive-cli`'s listing). */
            resumeRuns: Boolean = true,
        ): ApplicationRuntime {
            val runtimeJob = SupervisorJob(scope.coroutineContext[Job])
            val runtimeScope = runtimeScopeOf(scope, runtimeJob, runtimeDispatcher)
            // Refinement-ladder training data: attached here, recording only once capture is switched on.
            val training = com.hereliesaz.geministrator.workflow.refinement.LadderDatasetBridge.attach(persistence.inferenceSettings)
            // Nothing from a swarm judged poor is counted or exported; a record that cannot be read leaves everything in.
            training.poorRuns = { runCatchingCancellable { queenScoreStore?.state()?.runsJudgedPoor() }.getOrNull().orEmpty() }
            // What the app picks by where it chooses for itself: a Source, a role, a model, a procedure, a habit. Read at every choice, so a
            // result taken back stops counting; a record that cannot be read leaves each choice to its usual order.
            val choiceRecord: suspend (com.hereliesaz.geministrator.workflow.improvement.ChoicePart) ->
                com.hereliesaz.geministrator.workflow.improvement.ChoiceOutcomeLedger? = { part ->
                try {
                    queenScoreStore?.state()?.standingOutcomes(part)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    null
                }
            }
            com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.choiceRecord = {
                choiceRecord(com.hereliesaz.geministrator.workflow.improvement.ChoicePart.Whole)
            }
            val registry = providerRegistry ?: AgentProviderRegistry(
                providers = providers + listOfNotNull(
                    habitReplay?.let { com.hereliesaz.geministrator.providers.HabitReplayAgentProvider(it) },
                ),
                inferenceSettings = persistence.inferenceSettings,
                orchestrationUtilities = orchestrationUtilities,
                localModelLibrary = localModelLibrary,
                // A Source that fails conclusively (a rejected key, a spent balance) is switched off, and the log says so.
                bench = com.hereliesaz.geministrator.workflow.ProviderBench(onConclusive = ProviderEnablement::switchOffAfter),
                choiceRecord = choiceRecord,
            )
            val collectiveEvidence = com.hereliesaz.geministrator.queen.CollectiveEvidenceLedger(
                persistence.inferenceSettings, ::nowEpochMillis,
            )

            val gateway = ProviderBackedManagedSessionGateway(
                providerRegistry = registry,
                scope = runtimeScope,
                orchestrationUtilities = orchestrationUtilities,
                contextRetriever = contextRetriever,
                duplexAttachment = duplexAttachment,
                peerRoster = { resolveRoleCollection(persistence.roles.all()) },
                responseJournal = persistence.events,
                peerClaimSink = { run, sender, text, basis, refs ->
                    collectiveEvidence.recordPeerClaim("peer:$run", "Peer note in run $run", text, sender,
                        com.hereliesaz.geministrator.queen.DeclaredBasis.valueOf(basis), refs)
                },
            )
            val publisher = WorkflowRuntimePublisher()
            val effectiveExecutorIntegrations = executorIntegrations
                .withOrchestrationUtilities(orchestrationUtilities)
                .withInferenceDataRegistry(registry.inferenceFabric.dataRegistry)
                .withIntegration(
                    com.hereliesaz.geministrator.workflow.GenealogyGovernanceExecutorIntegration(
                        registry.genealogyGovernance,
                    ),
                )

            val linkedFolders = com.hereliesaz.geministrator.workflow.LinkedFolderTurns(persistence.inferenceSettings, persistence.runs)
            var builtRuntime: ApplicationRuntime? = null
            fun build(roles: List<RoleDefinition>): ApplicationRuntime {
                val engine = WorkflowEngine(
                    sessionGateway = gateway,
                    roles = roles,
                    eventSink = RepositoryWorkflowEventSink(persistence.events),
                    orchestrationUtilities = orchestrationUtilities,
                    surfaceRuntime = roleSurfaceRuntime,
                    habitReplay = habitReplay,
                    outputValidators = com.hereliesaz.geministrator.tour.LessonArtifactBridge.registry(),
                    onHumanApproval = effectiveExecutorIntegrations::recordHumanApproval,
                    dependencyEvidence = { run, reports ->
                        collectiveEvidence.dependencyProcessObservations(run, reports, persistence.artifacts)
                    },
                    creatureReports = { run ->
                        // The whole hive, not only the run's creatures: a weak spot can sit in one that is fading, one that
                        // has never worked, or an unadopted child. The run's own snapshot wins for a role it holds.
                        val roster = (persistence.roles.all().associateBy { it.id } + run.roleSnapshot.associateBy { it.id })
                            .values.filter { it.executionSource == com.hereliesaz.geministrator.domain.RoleExecutionSource.Agent }
                            .sortedBy { it.name }
                        val reports = builtRuntime?.roleReportsFor(roster).orEmpty()
                        roster.mapNotNull { reports[it.id] }
                    },
                )
                // Nested workflow nodes run child runs through this same engine and persistence.
                // Each child gets its own coordinator because coordinator cycles are not reentrant.
                lateinit var runtimeIntegrations: TaskExecutorIntegrationRegistry
                fun newCoordinator() = WorkflowRuntimeCoordinator(
                    persistence = persistence,
                    engine = engine,
                    sessionGateway = gateway,
                    executorIntegrations = runtimeIntegrations,
                    stageArtifactEvidence = collectiveEvidence::stageArtifactEvidence,
                    recoverArtifactEvidence = { collectiveEvidence.recoverArtifactEvidence(persistence.artifacts) },
                    stageLocalTestEvidence = collectiveEvidence::stageLocalTestEvidence,
                    linkedFolders = linkedFolders,
                    orchestrationUtilities = orchestrationUtilities,
                    surfaceRuntime = roleSurfaceRuntime,
                    spendCaps = spendCaps,
                    nativeHabitObservers = if (nativeHabitObservers) {
                        com.hereliesaz.geministrator.workflow.NativeWorkflowHabitObservers(
                            ledger = { habitReplay?.ledger },
                            allowed = habitLearningOn,
                            events = RepositoryWorkflowEventSink(persistence.events),
                        )
                    } else {
                        null
                    },
                    deadlineAllowance = { task, taskRun ->
                        val provider = taskRun.assignedProviderId?.let(registry::provider)
                        val kind = com.hereliesaz.geministrator.workflow.DeadlinePolicy
                            .kindOf(taskRun.executor ?: task.executor, provider?.workKind)
                        com.hereliesaz.geministrator.workflow.DeadlinePolicy.resolveAuto(
                            kind = kind,
                            size = com.hereliesaz.geministrator.workflow.StepSize(
                                contextTokens = task.objective.length / 4,
                                upstreamArtifacts = task.dependsOn.size,
                            ),
                            source = com.hereliesaz.geministrator.workflow.SourceTrait(keyless = provider?.keyless == true),
                            history = deadlineHistory.samples(kind, taskRun.assignedProviderId?.value, task.id.value),
                        )
                    },
                    deadlineSample = { task, taskRun, activeMillis ->
                        val provider = taskRun.assignedProviderId?.let(registry::provider)
                        val kind = com.hereliesaz.geministrator.workflow.DeadlinePolicy
                            .kindOf(taskRun.executor ?: task.executor, provider?.workKind)
                        if (com.hereliesaz.geministrator.workflow.DeadlinePolicy.isTimed(kind)) {
                            deadlineHistory.record(kind, activeMillis, taskRun.assignedProviderId?.value, task.id.value)
                        }
                    },
                )
                val nestedWorkflows = WorkflowRunNestedWorkflowClient(
                    persistence = persistence,
                    engine = engine,
                    coordinatorFactory = ::newCoordinator,
                    nowEpochMillis = ::nowEpochMillis,
                )
                runtimeIntegrations = effectiveExecutorIntegrations
                    .withIntegration(NestedWorkflowExecutorIntegration(nestedWorkflows))
                return ApplicationRuntime(
                    persistence,
                    registry,
                    gateway,
                    engine,
                    ::newCoordinator,
                    linkedFolders,
                    publisher,
                    runtimeScope,
                    roles,
                    nestedWorkflows,
                    delegations,
                    queenLevel,
                    queenLedger,
                    spendCaps,
                    collectiveEvidence,
                    queenScoreStore,
                ).also { builtRuntime = it }
            }

            val runtime = try {
                val roles = resolveRoleCollection(persistence.roles.all())
                build(roles)
            } catch (failure: Throwable) {
                build(BuiltInRoles.all).also {
                    it.publishFailure(
                        ApplicationRuntimeFailure.Resume(
                            failure.message ?: "Runtime bootstrap failed",
                            failure,
                        ),
                    )
                }
            }

            gateway.dormantSpecialistAnswer = runtime::answerDormantSpecialist

            // A terminal run may never cycle again; settle only previously journaled receipts at bootstrap.
            try {
                collectiveEvidence.recoverArtifactEvidence(persistence.artifacts)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                com.hereliesaz.geministrator.log.AppLog.record("evidence", "Could not recover artifact evidence: ${failure::class.simpleName}")
            }

            traceExport?.attach(
                scope = runtimeScope,
                runs = merge(runtime.state.map { (it as? ApplicationRuntimeState.Live)?.presentation?.run }, runtime.endedUnseen),
                events = persistence.events,
            )
            if (resumeRuns && runtime.state.value == ApplicationRuntimeState.Loading) {
                runtime.loadLatest()
            }
            return runtime
        }
    }
}


/** [scope]'s context under [job], on [dispatcher] when one is given. */
internal fun runtimeScopeOf(
    scope: CoroutineScope,
    job: Job,
    dispatcher: kotlinx.coroutines.CoroutineDispatcher?,
): CoroutineScope =
    CoroutineScope(scope.coroutineContext + job + (dispatcher ?: kotlin.coroutines.EmptyCoroutineContext))

/**
 * Correct only the persisted Node Creature Rig Pipeline back-edge. Provenance review must
 * precede rig generation, and QC must wait for the generated sheets. All other stored graphs
 * and run data are deliberately left untouched.
 */
internal fun repairKnownNodeCreatureRigCycle(definition: WorkflowDefinition): WorkflowDefinition {
    if (definition.id != WorkflowDefinitionId("node-creature-rig-pipeline")) return definition
    val batchReview = TaskDefinitionId("batch-review")
    val qcAudit = TaskDefinitionId("qc-audit")
    val firstRig = TaskDefinitionId("rig-01")
    val cycle = com.hereliesaz.geministrator.workflow.WorkflowValidationError.Cycle(
        setOf(batchReview, qcAudit, firstRig),
    )
    if (WorkflowGraphValidator.validate(definition) != listOf(cycle)) return definition

    val reviewTask = definition.tasks.singleOrNull { it.id == batchReview } ?: return definition
    if (qcAudit !in reviewTask.dependsOn) return definition

    val corrected = definition.copy(
        tasks = definition.tasks.map { task ->
            if (task.id == batchReview) task.copy(dependsOn = task.dependsOn - qcAudit) else task
        },
    )
    return corrected.takeIf { WorkflowGraphValidator.validate(it).isEmpty() } ?: definition
}

@OptIn(ExperimentalTime::class)
private fun nowEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()

/** Where the keys of raised disputes are kept (the app's durable UI state). */
private const val RAISED_DISPUTES_KEY = "queen.disputes.raised"

/**
 * The parents of a run the user launches as a continuation (one earlier run) or a merge (several):
 * each must be a stored run. Duplicates collapse; order is kept (the first is the primary parent).
 */
internal suspend fun ApplicationRuntime.requireKnownParentRuns(parents: List<WorkflowRunId>): List<WorkflowRunId> =
    parents.distinct().onEach { parent ->
        requireNotNull(persistence.runs.get(parent)) { "Workflow run ${parent.value} to continue was not found" }
    }
