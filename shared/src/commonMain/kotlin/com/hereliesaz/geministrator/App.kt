package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.app_creature_no_words
import com.hereliesaz.geministrator.resources.app_done_output_held
import com.hereliesaz.geministrator.resources.app_done_output_released
import com.hereliesaz.geministrator.resources.app_output_hold_failed
import com.hereliesaz.geministrator.resources.world_train_started
import com.hereliesaz.geministrator.resources.app_not_ready
import com.hereliesaz.geministrator.resources.app_reading_objective
import com.hereliesaz.geministrator.resources.app_run_not_rerun
import com.hereliesaz.geministrator.resources.timeline_fork_not_run
import com.hereliesaz.geministrator.resources.app_setup_not_exported
import com.hereliesaz.geministrator.resources.app_setup_not_imported
import com.hereliesaz.geministrator.resources.app_setup_nothing_chosen
import com.hereliesaz.geministrator.resources.app_setup_nothing_saved
import com.hereliesaz.geministrator.resources.app_setup_saved_to
import com.hereliesaz.geministrator.resources.app_starting_starter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import com.hereliesaz.geministrator.azphalt.AzphaltPackageImportRequest
import com.hereliesaz.geministrator.azphalt.AzphaltStoreService
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.resolveRoleCollection
import com.hereliesaz.geministrator.workflow.NodeCharacterGenerationWorkflowFactory
import com.hereliesaz.geministrator.workflow.SettingsNodeCharacterAssetStore
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.workflow.improvement.CycleIngest
import com.hereliesaz.geministrator.workflow.improvement.LoopIntegrity
import com.hereliesaz.geministrator.workflow.improvement.SelfImprovementLoop
import com.hereliesaz.geministrator.workflow.improvement.SettingsImprovementStore
import com.hereliesaz.geministrator.workflow.improvement.SwarmEvidence
import com.hereliesaz.geministrator.workflow.schedule.ScheduleTicker
import com.hereliesaz.geministrator.workflow.schedule.objectiveProvenance
import com.hereliesaz.geministrator.workflow.schedule.SettingsWorkflowScheduleStore
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.distributed.ComputeDelegationTarget
import com.hereliesaz.geministrator.distributed.DistributedComputeConfiguration
import com.hereliesaz.geministrator.distributed.DistributedComputeUiState
import com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime
import com.hereliesaz.geministrator.orchestration.PlanReviewer
import com.hereliesaz.geministrator.orchestration.PlanningPhase
import com.hereliesaz.geministrator.orchestration.PlanningStage
import com.hereliesaz.geministrator.orchestration.PlanningStages
import kotlinx.coroutines.delay
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CompletableDeferred
import com.hereliesaz.geministrator.persistence.WorkflowPersistence
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.OnDeviceTextAgentProvider
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.workflow.RoleSurfaceRuntimeRegistry
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import com.hereliesaz.geministrator.duplex.DuplexSessionAttachment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import com.hereliesaz.geministrator.orchestration.DeterministicLocalOrchestrationUtilities
import com.hereliesaz.geministrator.orchestration.LaunchProgress
import com.hereliesaz.geministrator.orchestration.LocalOrchestrationUtilityFamily
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.app_approval_failed
import com.hereliesaz.geministrator.resources.app_done_approved
import com.hereliesaz.geministrator.resources.delegation_approve
import com.hereliesaz.geministrator.resources.delegation_ask_problem
import com.hereliesaz.geministrator.resources.delegation_ask_text
import com.hereliesaz.geministrator.resources.delegation_ask_title
import com.hereliesaz.geministrator.resources.delegation_ask_waits
import com.hereliesaz.geministrator.resources.delegation_decline
import com.hereliesaz.geministrator.resources.tutorial_offer_no
import com.hereliesaz.geministrator.resources.tutorial_offer_text
import com.hereliesaz.geministrator.resources.tutorial_offer_title
import com.hereliesaz.geministrator.resources.tutorial_offer_yes
import com.hereliesaz.geministrator.resources.app_done_paused
import com.hereliesaz.geministrator.resources.app_done_resumed
import com.hereliesaz.geministrator.resources.app_done_spend_stop_lifted
import com.hereliesaz.geministrator.resources.queen_suggest_nothing_changed
import com.hereliesaz.geministrator.resources.app_escalation_decision_failed
import com.hereliesaz.geministrator.resources.app_plan_rejection_failed
import com.hereliesaz.geministrator.resources.app_lift_spend_stop_failed
import com.hereliesaz.geministrator.resources.app_stop_run_failed
import com.hereliesaz.geministrator.resources.app_pause_run_failed
import com.hereliesaz.geministrator.resources.app_runtime_bootstrap_failed
import com.hereliesaz.geministrator.resources.app_runtime_is_unavailable
import com.hereliesaz.geministrator.resources.app_workflow_launch_failed
import com.hereliesaz.geministrator.resources.app_launch_stopped_sources
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.resources.project_import_done

@Composable
fun App(
    /** What the platform asks of the keeper (an update to install, a crash report sent): cards in the world's Asks stack. */
    platformAsks: List<PlatformAsk> = emptyList(),
    /** What the platform says in the message box (a newer version); empty where it has nothing. */
    platformNotes: List<PlatformNote> = emptyList(),
    /** Whether the update check has given a definite answer (an offer, or none): until then no update notice leaves the message log. */
    updateSettled: Boolean = false,
    /** Entire on the desktop (docs/Entire.md); null elsewhere. */
    entire: EntireIntegration? = null,
    providers: Collection<AgentProvider>,
    /** Bound only to an explicitly selected task; default stays disconnected. */
    duplexAttachment: DuplexSessionAttachment? = null,
    executorIntegrations: TaskExecutorIntegrationRegistry = TaskExecutorIntegrationRegistry.Empty,
    roleSurfaceRuntime: RoleSurfaceRuntimeRegistry = RoleSurfaceRuntimeRegistry.Empty,
    orchestrationRuntime: OrchestrationAgentRuntime? = null,
    /** Reviews the planner's plan before a run exists, with the keeper's final say (orchestration/PlanReview.kt); null skips review. */
    planReviewer: PlanReviewer? = null,
    /**
     * The queen's own model for disputes, from the keeper's linked Sources: given the Source the keeper pinned on her role (or null),
     * it returns a model, or null when none is usable and she is away. A pinned Source never switches silently. The Nanny's and the
     * Antagonist's voices use the same model with their own role text.
     */
    queenModelFor: ((pinnedProviderId: String?) -> com.hereliesaz.geministrator.queen.QueenModel?)? = null,
    persistence: WorkflowPersistence? = null,
    projectFileService: ProjectFileService? = null,
    azphaltStoreService: AzphaltStoreService? = null,
    azphaltPackageImportRequest: AzphaltPackageImportRequest? = null,
    onAzphaltPackageImportHandled: (Long) -> Unit = {},
    availableRepositorySources: Set<RepositorySource> = setOf(RepositorySource.GitHub, RepositorySource.GitLab),
    onPickLocalRepository: (suspend () -> String?)? = null,
    connectedRepositoryServiceIds: Set<String> = emptySet(),
    onSearchRepositories: suspend (RepositorySource, String) -> List<RepositorySuggestion> = { _, _ -> emptyList() },
    /** Keeps the token the keeper typed for a repository service (github, gitlab); null where the platform cannot keep one. */
    onSaveRepositoryCredential: ((String, String) -> Unit)? = null,
    onDisconnectRepositoryService: (String) -> Unit = {},
    /** Signing in to GitHub from Repositories; null where the platform offers none. */
    githubLogin: GitHubDeviceLogin? = null,
    /** The kept GitHub token, so Repositories can show whose it is. */
    githubToken: String? = null,
    /** Signing in with Google, for backups and sync in the keeper's Drive; null where the platform or this build has no way to. */
    google: GoogleSignIn? = null,
    /** What [google] returned, as the credential store holds it; null while signed out. */
    googleCredential: String? = null,
    /** Keeps what signing in with Google returned, or with null deletes it. */
    onKeepGoogleCredential: (String?) -> Unit = {},
    onReconfigureProvider: (String) -> Unit = {},
    /** Links a keyless provider at once, with no key (the feed screen's one-tap free start). */
    onConnectFreeProvider: ((String) -> Unit)? = null,
    /** The image-only Sources linked ([ProviderCatalog.linkedImageProviderIds]): run by an executor, so not among [providers], yet connected. */
    linkedImageProviderIds: Set<String> = emptySet(),
    onDisconnectProvider: (String) -> Unit = {},
    /** Ids of every Source with a stored key or keyless link (the platform's credential map's keys). */
    linkedProviderIds: Set<String> = emptySet(),
    /** Stores a key the keeper typed for a Source; false when it could not be kept. Null where the platform cannot take one. */
    onSaveProviderKey: ((String, String) -> Boolean)? = null,
    /** Signing in to a Source's own account in a browser; null where the platform offers none. */
    sourceAccountSignIn: SourceAccountSignIn? = null,
    distributedComputeState: DistributedComputeUiState = DistributedComputeUiState(),
    onSaveDistributedCompute: (DistributedComputeConfiguration, String?) -> Unit = { _, _ -> },
    onDisconnectDistributedCompute: () -> Unit = {},
    onRevokeComputeNode: (String) -> Unit = {},
    distributedComputeAvailable: Boolean = true,
    crashReportingSetting: CrashReportingSetting? = null,
    /** The crash log kept on this computer (desktop), viewable, copyable and erasable from Settings; null elsewhere. */
    localCrashLogSetting: LocalCrashLogSetting? = null,
    remoteAccessSetting: RemoteAccessSetting? = null,
    platformLimits: PlatformLimits = PlatformLimits(),
    /** The desktop's A2A server switch (docs/A2A.md); null where there is none. */
    a2aServerSetting: A2aServerSetting? = null,
    /** The desktop's loopback listener for web-call schedules (docs/Scheduled-Workflows.md); null where this cannot listen. */
    webCall: com.hereliesaz.geministrator.workflow.schedule.WebCallSetting? = null,
    /** The desktop's loopback control API switch and token rotation (docs/MCP.md); null where there is none. */
    controlApiSetting: ControlApiSetting? = null,
    localPlannerSetting: LocalPlannerSetting? = null,
    localOrchestrationSpecialistSetting: LocalOrchestrationSpecialistSetting? = null,
    onDeviceSmallTaskSetting: OnDeviceSmallTaskSetting? = null,
    memoryLayer: com.hereliesaz.geministrator.memory.MemoryLayerController? = null,
    orchestrationUtilities: LocalOrchestrationUtilityFamily = DeterministicLocalOrchestrationUtilities,
    /** Extra chunk sources (a connected repository) retrieved from beside upstream artifacts. */
    contextChunkSources: List<com.hereliesaz.geministrator.retrieval.ContextChunkSource> = emptyList(),
    /** Workflows another app asked for, oldest first; each is launched once, then handed back. */
    externalWorkflowLaunchRequests: StateFlow<List<ExternalWorkflowLaunchRequest>> = NoExternalLaunches,
    /**
     * Called once per request when its launch has finished: with null after the workflow started,
     * or with a user-facing reason when it could not. Not called when the launch is cancelled
     * (the UI went away), so the request stays queued and is launched again.
     */
    onExternalWorkflowLaunchHandled: (requestId: Long, failure: String?) -> Unit = { _, _ -> },
    /** Every runtime state, for observers outside the UI (the Android remote service). */
    onRuntimeStateChanged: (ApplicationRuntimeState) -> Unit = {},
    /** The runtime once it exists (null while it is replaced), for hosts outside the UI (the desktop A2A server). */
    onRuntimeAvailable: (ApplicationRuntime?) -> Unit = {},
    /** The linked planner's swarm draft (null while there is none), for hosts outside the UI (the desktop control API, docs/MCP.md). */
    onSwarmDrafterAvailable: ((suspend (String) -> com.hereliesaz.geministrator.control.ControlDraftOutcome)?) -> Unit = {},
    /** Credential stores for the setup file; null leaves credentials out of it. */
    setupSecretStore: SetupSecretStore? = null,
    /** The MCP host and its approval gate (docs/architecture/MCP_HOST.md); null where there is none. */
    mcpHost: com.hereliesaz.geministrator.mcp.McpHost? = null,
    mcpConsent: com.hereliesaz.geministrator.mcp.PromptingMcpConsentGate? = null,
    /** Where an agent's command waits to be allowed; null where none can run. */
    commandGate: com.hereliesaz.geministrator.commands.PromptingCommandGate? = null,
    /** The script sandbox over [mcpHost], where the platform has one (desktop); its opt-in is in Connections. */
    codeExecution: com.hereliesaz.geministrator.mcp.CodeExecutionToolSource? = null,
    /** Where MCP servers' requests for input are shown; null where no keeper can be asked. */
    mcpElicitation: com.hereliesaz.geministrator.mcp.PromptingMcpElicitationGate? = null,
    /** Whether the keeper turned the app's own control interface on; the queen reads its capability names only then. */
    researchBridgeEnabled: () -> Boolean = { false },
) {
    // The starting roles' names and descriptions in the person's language, for every place that reads a role's name.
    ProvideRoleText()
    val scope = rememberLoggedScope()
    val workflowPersistence = remember(persistence) { persistence ?: com.hereliesaz.geministrator.persistence.WorkflowPersistenceFactory.durable }
    // The keeper's spend caps (Keeper's room, This device), read by the runtime every cycle.
    val spendCapStore = remember { SpendCapStore(com.russhwolf.settings.Settings()) }
    // Publishes the keeper's budget-class numbers for the roles that name a class (BudgetClassStore.kt).
    val budgetClasses = remember { BudgetClassStore(com.russhwolf.settings.Settings()) }
    val queenLevelStore = remember { QueenLevelStore(com.russhwolf.settings.Settings()) }
    // Publishes the user's numbers for the Antagonists (AntagonistSettingsStore.kt).
    val antagonistSettings = remember { AntagonistSettingsStore(com.russhwolf.settings.Settings()) }
    val guestScorerStore = remember { GuestScorerStore(com.russhwolf.settings.Settings()) }
    // The one improvement ledger: the queen's suggestions are rows of it, decided in Messages.
    val improvementStore = remember { SettingsImprovementStore() }
    val queenScoreStore = remember { com.hereliesaz.geministrator.workflow.improvement.SettingsQueenScoreStore() }
    // Off until the person turns it on (Settings > This device). It sends on its own, at most once a day, only with Send every day on too.
    val maintainerShare = remember {
        com.hereliesaz.geministrator.share.MaintainerShare(
            APP_VERSION_NAME,
            if (isDesktopApp()) "desktop" else "android",
            improvements = { since, until -> com.hereliesaz.geministrator.share.improvementCounts(improvementStore.state().proposals, since, until) },
        )
    }
    LaunchedEffect(maintainerShare) {
        while (true) {
            delay(60_000L)
            try {
                maintainerShare.sendIfDue()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                appLog("Share", "Send failed: ${failure::class.simpleName}")
            }
            delay(3_600_000L)
        }
    }
    val deadlineHistory = remember {
        com.hereliesaz.geministrator.workflow.DeadlineHistory(com.russhwolf.settings.Settings())
    }
    // A reviewed plan waiting for the keeper, kept across a restart; outside workflow persistence and every export.
    val planStore = remember { com.hereliesaz.geministrator.orchestration.ReviewedPlanStore(com.russhwolf.settings.Settings()) }
    // The keeper's approval habits, on this device only (workflow/ProgressiveDelegation.kt).
    val delegations = remember { com.hereliesaz.geministrator.workflow.ProgressiveDelegationStore.createDefault() }
    var runtimeState by remember { mutableStateOf<ApplicationRuntimeState>(ApplicationRuntimeState.Loading) }
    var runtime by remember { mutableStateOf<ApplicationRuntime?>(null) }
    var runtimeGeneration by remember { mutableStateOf(0) }
    var launching by remember { mutableStateOf(false) }
    // The launch in progress: it holds the runtime it started on, so it ends when that runtime is replaced.
    var launchJob by remember { mutableStateOf<Job?>(null) }
    // Why the last launch did not start. It is said in the world's log, with what was typed left in the feed, rather than
    // replacing the screen with a runtime failure (Conveyance: one element carries an act to its end).
    var launchError by remember { mutableStateOf<String?>(null) }
    // The Sources the last launch failed with, and whether that failure is one mended under Sources; both cleared when a launch starts.
    var failedSources by remember { mutableStateOf<Map<String, ErrorKind>>(emptyMap()) }
    var failedSourceDetail by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var failedSourceWait by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var sourcesProblem by remember { mutableStateOf(false) }
    // A press (Approve, Stop, Pause...) that did not go through. It is said once, on the screen, and dismissed:
    // it never replaces the hive's own state, which a failed button press says nothing about.
    var actionFailure by remember { mutableStateOf<ActionFailure?>(null) }
    // One line, said once and cleared by itself, after a keeper's decision went through (the failures above stay until dismissed).
    var actionDone by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(actionDone) {
        if (actionDone != null) {
            delay(4_000)
            actionDone = null
        }
    }
    // A Source the keeper switched off stays connected (its key is kept) but is used by nothing: the runtime never sees it.
    val enabledProviders = providers.filter { ProviderEnablement.isEnabled(it.id.value) }
    val providerReach by produceState(ProviderReach.Unknown, enabledProviders) { value = providerReach(enabledProviders) }
    val launchSteps = remember { LiveStepsFeedModel(maxRows = 5) }
    val launchStepRows by launchSteps.rows.collectAsState()
    // A reviewed plan waiting on the keeper's final say: the run does not exist until it is answered.
    var planDecision by remember { mutableStateOf<PendingPlanDecision?>(null) }
    // Where the planning of a reviewed launch has got to: the field shows the planner's egg, the reviewer, the first step.
    var planningStage by remember { mutableStateOf<PlanningStage?>(null) }
    val reduceMotion = AzphaltMotion.reduceMotion
    var projectIdToOpenAfterReload by remember { mutableStateOf<String?>(null) }
    /** Saved files found at the start that this device did not sign as they stand: the keeper answers for each, first to last. */
    var heldProjectFiles by remember(projectFileService) { mutableStateOf<List<HeldProjectFile>>(emptyList()) }
    var automaticProjectRestoreAttempted by remember(projectFileService) { mutableStateOf(false) }
    // The app's own bundled docs, read once. Offered to a creature only when the queen gave its task an AiveDocs resource.
    val aiveDocsSource = remember { com.hereliesaz.geministrator.retrieval.AiveDocsChunkSource() }

    LaunchedEffect(enabledProviders, duplexAttachment, executorIntegrations, roleSurfaceRuntime, workflowPersistence, orchestrationUtilities, contextChunkSources, runtimeGeneration) {
        // A launch still going would carry on against the closed runtime. A plan already waiting on the keeper is kept
        // on the device and is put to them again by the new runtime; one still being planned is said to have stopped.
        launchJob?.takeIf { it.isActive }?.let { job ->
            // Nothing to say either when the run has already started and only its first step is still being shown.
            val nothingLost = planDecision != null || planningStage?.phase == PlanningPhase.Started
            job.cancelAndJoin()
            if (!nothingLost) launchError = getString(Res.string.app_launch_stopped_sources)
        }
        runtime?.close()
        runtime = null
        runtimeState = ApplicationRuntimeState.Loading
        try {
            val created = ApplicationRuntime.create(
                providers = enabledProviders,
                scope = scope,
                duplexAttachment = duplexAttachment,
                persistence = workflowPersistence,
                executorIntegrations = executorIntegrations,
                roleSurfaceRuntime = roleSurfaceRuntime,
                orchestrationUtilities = orchestrationUtilities,
                contextRetriever = com.hereliesaz.geministrator.retrieval.SimilarityContextRetriever(
                    // A task's resources (assigned by the queen) narrow or add to these; a task with none gets what it always did.
                    listOf(com.hereliesaz.geministrator.retrieval.ArtifactChunkSource, aiveDocsSource) +
                        contextChunkSources.map { com.hereliesaz.geministrator.retrieval.RepositoryFilesNarrowedSource(it) },
                ),
                spendCaps = { spendCapStore.caps },
                queenLevel = { queenLevelStore.level },
                queenLedger = improvementStore,
                queenScoreStore = queenScoreStore,
                deadlineHistory = deadlineHistory,
                traceExport = com.hereliesaz.geministrator.telemetry.WorkflowTraceExport.durable,
                delegations = delegations,
                habitReplay = HabitReplayHost.planner,
                habitLearningOn = { com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.habitLearningOn() },
                nativeHabitObservers = true,
                // The runtime's cycle and its saves are not UI work.
                runtimeDispatcher = kotlinx.coroutines.Dispatchers.Default,
            )
            projectIdToOpenAfterReload?.let { projectId ->
                created.openProject(com.hereliesaz.geministrator.domain.ProjectId(projectId))
                projectIdToOpenAfterReload = null
            }
            runtime = created
            created.state.collectLatest { runtimeState = it }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            runtimeState = failure.toRuntimeFailureState(getString(Res.string.app_runtime_bootstrap_failed))
        }
    }

    // The flag is read, not a key: setting it below must not restart, and so cancel, the restore it guards.
    LaunchedEffect(runtimeState, projectFileService) {
        if (automaticProjectRestoreAttempted) return@LaunchedEffect
        if (runtimeState is ApplicationRuntimeState.Loading) return@LaunchedEffect
        // Restoring a saved file is for a first start. With every hive archived there is still nothing on screen, but the hives are here.
        if (runtimeState !is ApplicationRuntimeState.NoProject || runtime?.persistence?.projects?.all()?.isNotEmpty() == true) {
            automaticProjectRestoreAttempted = true
            return@LaunchedEffect
        }
        val fileService = projectFileService ?: run {
            automaticProjectRestoreAttempted = true
            return@LaunchedEffect
        }
        automaticProjectRestoreAttempted = true

        val held = mutableListOf<HeldProjectFile>()
        for (descriptor in runCatching { fileService.detected() }.logFailure("ProjectRestore", "Looking for a saved project file failed").getOrDefault(emptyList())) {
            val opened = runCatching { fileService.read(descriptor) }.logFailure("ProjectRestore", "Reading a saved project file failed").getOrNull() ?: continue
            val found = runCatching { runtime?.describeProjectFile(opened.descriptor.displayName, opened.content) }
                .logFailure("ProjectRestore", "Reading a saved project file failed").getOrNull() ?: continue
            if (found.trust != com.hereliesaz.geministrator.workflow.BundleTrust.ThisDevice) {
                held += found
                continue
            }
            val imported = runCatching { runtime?.importProjectFile(opened.content) }.logFailure("ProjectRestore", "Importing a saved project file failed").getOrNull() ?: continue
            if (imported != null) {
                projectIdToOpenAfterReload = imported.id.value
                runtimeGeneration += 1
                held.clear()
                break
            }
        }
        heldProjectFiles = held.toList()
    }

    DisposableEffect(Unit) {
        onDispose {
            runtime?.close()
            runtime = null
        }
    }

    // Breeding (docs/Node-Creature-Genome.md "Birth"): when the live run clears, it hatches one config from the
    // agents that did its work, kept unadopted in the roster. The child's id is the run's, so a
    // run hatches once however often this effect runs.
    val liveRun = (runtimeState as? ApplicationRuntimeState.Live)?.presentation
    LaunchedEffect(liveRun?.run?.id, liveRun?.run?.status) {
        val presentation = liveRun ?: return@LaunchedEffect
        if (presentation.run.status != com.hereliesaz.geministrator.domain.WorkflowRunStatus.Completed) return@LaunchedEffect
        val target = runtime ?: return@LaunchedEffect
        try {
            val child = target.hatchWithEcho(presentation.run, presentation.roles) ?: return@LaunchedEffect
            if (target.persistence.roles.all().none { it.id == child.id }) target.saveRole(child)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            // Hatching is best effort; a failed hatch never disturbs the run.
            appLog("Hatching", "Best effort, skipped: ${failure::class.simpleName}: ${failure.message}".take(300))
        }
    }

    // Apoptosis (docs/Node-Creature-Genome.md, Survival): a hatched config whose Resonance is spent goes dormant
    // (disabled, never deleted) once a run settles. Off until the keeper turns it on under Evolve, Decisions. A dormant one
    // wakes when its Resonance comes back, whatever the switch says.
    val pruneSetting = rememberDurableBooleanState("resonance.prune")
    val pruneSilent = pruneSetting.value
    // A review lifts the unreviewed penalty, so retirement is looked at again after each.
    val swarmRevision = remember(runtime) { runtime?.swarmRevisions() ?: kotlinx.coroutines.flow.MutableStateFlow(0) }
        .collectAsState().value
    LaunchedEffect(liveRun?.run?.id, liveRun?.run?.status, pruneSilent, swarmRevision) {
        val presentation = liveRun ?: return@LaunchedEffect
        if (presentation.run.status !in setOf(
                com.hereliesaz.geministrator.domain.WorkflowRunStatus.Completed,
                com.hereliesaz.geministrator.domain.WorkflowRunStatus.Failed,
                com.hereliesaz.geministrator.domain.WorkflowRunStatus.Cancelled)) return@LaunchedEffect
        try {
            runtime?.wakeDormantRoles()
            if (pruneSilent) runtime?.pruneSilentRoles()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            // Pruning is best effort; a failure leaves the roster as it was.
            appLog("Pruning", "Best effort, skipped: ${failure::class.simpleName}: ${failure.message}".take(300))
        }
    }

    // The reviewer as pollinator (docs/Node-Creature-Genome.md): once a run settles, each review a reviewer has made in
    // this workflow has its child, born unadopted to the reviewer and every producer it has reviewed so far.
    LaunchedEffect(liveRun?.run?.id, liveRun?.run?.status) {
        val presentation = liveRun ?: return@LaunchedEffect
        if (presentation.run.status !in setOf(
                com.hereliesaz.geministrator.domain.WorkflowRunStatus.Completed,
                com.hereliesaz.geministrator.domain.WorkflowRunStatus.Failed,
                com.hereliesaz.geministrator.domain.WorkflowRunStatus.Cancelled)) return@LaunchedEffect
        val target = runtime ?: return@LaunchedEffect
        try {
            val known = target.persistence.roles.all().mapTo(mutableSetOf()) { it.id }
            target.pollinatedChildren(presentation.run.workflowDefinitionId).filter { it.id !in known }.forEach { target.saveRole(it) }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            // Pollination is best effort; a failure leaves the roster as it was.
            appLog("Pollination", "Best effort, skipped: ${failure::class.simpleName}: ${failure.message}".take(300))
        }
    }

    // Self-updating procedural memory (docs/architecture/PROCEDURAL_MEMORY.md §10): the live run's
    // failures, fixes and executor receipts redraft proposed edits of its roles' instructions. This
    // only queues proposals on the Improvement screen; a role changes only when the keeper approves.
    val liveRunForKeeperNotes by rememberUpdatedState(liveRun)
    DisposableEffect(memoryLayer) {
        // A keeper's message to a running session is an observation of the role that held the task.
        memoryLayer?.keeperMessageListener = { handle, text, at ->
            liveRunForKeeperNotes?.let { presentation ->
                val task = presentation.run.taskRuns.values.firstOrNull { it.id == handle.taskRunId }
                val role = task?.assignedRoleId
                if (task != null && role != null) {
                    RoleInstructionProposalsHost.ledger.observe(
                        listOf(
                            com.hereliesaz.geministrator.memory.procedural.RoleInstructionObservations.keeperMessage(
                                role, presentation.run.id.value, task.taskDefinitionId.value, text, at,
                            ),
                        ),
                        presentation.roles,
                        at,
                    )
                }
            }
        }
        onDispose { memoryLayer?.keeperMessageListener = null }
    }
    LaunchedEffect(liveRun?.run?.id, liveRun?.run?.updatedAtEpochMillis) {
        val presentation = liveRun ?: return@LaunchedEffect
        val target = runtime ?: return@LaunchedEffect
        // Settle first: a busy run restarts this effect, so its history is read once it pauses.
        kotlinx.coroutines.delay(1_500)
        try {
            val events = target.persistence.events.forRun(presentation.run.id)
            val traces = com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.procedureTraceReader
                .traces(presentation.run.id.value)
            RoleInstructionProposalsHost.ledger.observe(
                com.hereliesaz.geministrator.memory.procedural.RoleInstructionObservations.fromRun(presentation.run, events, traces),
                presentation.roles,
                presentation.run.updatedAtEpochMillis,
            )
            // The one improvement ledger reads what the other two mechanisms propose: role-instruction proposals from run history,
            // and the habits the swarm formed (none while habit capture is off). A mirror only copies; it decides nothing.
            improvementStore.merge { state ->
                com.hereliesaz.geministrator.workflow.improvement.ProposalMirrors.roleHistory(
                    state, RoleInstructionProposalsHost.ledger.state.value, presentation.run.updatedAtEpochMillis,
                )
            }
            memoryLayer?.let { layer ->
                val habits = layer.knownBanks.value.flatMap { bank -> layer.formedHabits(bank).map { bank to it } }
                if (habits.isNotEmpty()) {
                    improvementStore.merge { state ->
                        com.hereliesaz.geministrator.workflow.improvement.ProposalMirrors.habits(state, habits, presentation.run.updatedAtEpochMillis)
                    }
                }
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            // Proposals are best effort; reading history never disturbs the run.
            appLog("Proposals", "Best effort, skipped: ${failure::class.simpleName}: ${failure.message}".take(300))
        }
    }

    // The queen's research before planning: what is already connected here, then at most one question the keeper may decline.
    val researchBridgeOn = researchBridgeEnabled()
    val researchServers = mcpHost?.servers?.collectAsState()?.value.orEmpty()
    val researchSettings = remember { com.hereliesaz.geministrator.research.ResearchSettings() }
    val researchOn by researchSettings.enabled.collectAsState()
    // The repository the keeper is launching against, read by the docs lead when research runs.
    val researchRepository = remember { arrayOfNulls<RepositoryRef>(1) }
    val researchDocNames = remember(contextChunkSources) {
        com.hereliesaz.geministrator.research.ChunkSourceDocNames(contextChunkSources) { researchRepository[0] }
    }
    // Gemini in Google Search, when the keeper added it as a Source and left it on (providers/llm GoogleAiMode).
    val aiModeAnswerer = com.hereliesaz.geministrator.research.GoogleAiModeResearch.answerer
        ?.takeIf { enabledProviders.any { it.id.value == ProviderCatalog.GOOGLE_AI_MODE_ID } }
    val researchStep = remember(runtime, mcpHost, mcpConsent, researchBridgeOn, researchServers.isNotEmpty(), researchOn, researchDocNames, aiModeAnswerer) {
        if (!researchOn) return@remember null
        com.hereliesaz.geministrator.research.ResearchStep(
            local = buildList {
                if (contextChunkSources.isNotEmpty()) {
                    add(com.hereliesaz.geministrator.research.ResearchSource.Repository to com.hereliesaz.geministrator.research.RepositoryDocsResearch(researchDocNames::names))
                }
                if (mcpHost != null && researchServers.isNotEmpty()) {
                    add(com.hereliesaz.geministrator.research.ResearchSource.ConnectedServer to com.hereliesaz.geministrator.research.ConnectedServersResearch(mcpHost))
                }
                if (researchBridgeOn) {
                    add(
                        com.hereliesaz.geministrator.research.ResearchSource.AppBridge to com.hereliesaz.geministrator.research.AppBridgeResearch(
                            { true },
                            listOf("status", "hives", "roles", "providers", "runs", "settings"),
                        ),
                    )
                }
            },
            candidates = if (mcpConsent == null) {
                emptyList()
            } else {
                listOfNotNull(
                    aiModeAnswerer?.let { answerer ->
                        com.hereliesaz.geministrator.research.ResearchCandidate(
                            source = com.hereliesaz.geministrator.research.ResearchSource.GoogleAiMode,
                            serverId = com.hereliesaz.geministrator.research.GoogleAiModeResearch.SERVER_ID,
                            serverName = "Google AI Mode",
                            serverLocation = com.hereliesaz.geministrator.research.GoogleAiModeResearch.LOCATION,
                            toolName = "ask",
                            lookup = com.hereliesaz.geministrator.research.GoogleAiModeLookup(answerer),
                            preview = com.hereliesaz.geministrator.research.GoogleAiModeResearch::question,
                        )
                    },
                    com.hereliesaz.geministrator.research.ResearchCandidate(
                        source = com.hereliesaz.geministrator.research.ResearchSource.SearchA2A,
                        serverId = "research-searcha2a",
                        serverName = "SearchA2A directory",
                        serverLocation = com.hereliesaz.geministrator.research.SearchA2aMcpLookup.ENDPOINT,
                        toolName = "search_agents",
                        lookup = com.hereliesaz.geministrator.research.SearchA2aMcpLookup({
                            com.hereliesaz.geministrator.mcp.McpStreamableHttpTransport(
                                com.hereliesaz.geministrator.a2a.sharedExternalDiscoveryClient,
                                com.hereliesaz.geministrator.research.SearchA2aMcpLookup.ENDPOINT,
                            )
                        }),
                    ),
                )
            },
            consent = mcpConsent ?: com.hereliesaz.geministrator.mcp.McpConsentGate.DenyUnasked,
            appDocs = com.hereliesaz.geministrator.research.AiveDocsResearch(aiveDocsSource),
            observeOutcome = { objective, runKey, outcome, budget ->
                runtime?.collectiveEvidence?.recordResearch(objective, runKey, outcome, budget)
            },
        )
    }
    val researchContext = com.hereliesaz.geministrator.research.ResearchContext(
        connectedServers = researchServers.size,
        bridgeEnabled = researchBridgeOn,
    )

    // Where an adopted specialist's lessons are banked: the memory layer's per-role bank.
    LaunchedEffect(runtime, memoryLayer) { runtime?.attachRoleLessonBank(memoryLayer) }
    // Idle creatures weighting memories (default off in the Memory place): the pass uses the queen's own model and the paged note source.
    DisposableEffect(runtime, memoryLayer) {
        memoryLayer?.creatureSort = runtime?.let { rt -> { store, candidates -> rt.sortMemoryWithQueenModel(store, candidates) } }
        onDispose { memoryLayer?.creatureSort = null }
    }
    // Memory work held back for the device's sake picks up again when the device recovers (docs/architecture/ADAPTIVE_RESOURCES.md).
    LaunchedEffect(DeviceResources.levers.consolidate) { if (DeviceResources.levers.consolidate) memoryLayer?.drainSoon() }
    // What the swarm is doing sets how asleep the memory layer may be (docs/architecture/SLEEP.md).
    LaunchedEffect(runtime, memoryLayer) {
        val activeRuntime = runtime ?: return@LaunchedEffect
        val layer = memoryLayer ?: return@LaunchedEffect
        while (true) {
            val (running, paused) = activeRuntime.swarmActivity()
            layer.setSwarm(running, paused)
            kotlinx.coroutines.delay(5_000)
        }
    }

    // Her models for disputes between creatures (queen/Disputes.kt): the keeper's linked Sources, the research she may commission.
    LaunchedEffect(runtime, researchStep, researchContext, queenModelFor) {
        val active = runtime ?: return@LaunchedEffect
        val modelFor = queenModelFor
        active.collectiveModelFor = modelFor
        active.guestScorerOn = { guestScorerStore.enabled }
        active.disputeModelSource = if (modelFor == null) {
            null
        } else {
            com.hereliesaz.geministrator.queen.DisputeModelSource { roles ->
                // The lesson is taught by a queen a model runs: one who runs as code is no teacher (keeper ruling).
                val base = if (queenRunsOnModel(roles)) modelFor(com.hereliesaz.geministrator.queen.orchestratorPin(roles)) else null
                if (base == null) {
                    null
                } else {
                    DisputeModels(
                        queen = base,
                        voices = com.hereliesaz.geministrator.queen.disputeVoices(base, roles),
                        research = researchStep?.let { step ->
                            com.hereliesaz.geministrator.research.ResearchInvestigation(
                                step, { researchContext },
                                observeClaims = active.collectiveEvidence::recordResearchClaims,
                            )
                        },
                    )
                }
            }
        }
    }

    // The keeper's answer to a reviewed plan: shown over the planning field, held until they press Start or Do not start.
    val askKeeper: suspend (com.hereliesaz.geministrator.orchestration.PlanDecision) -> Boolean = { decision ->
        val answer = CompletableDeferred<Boolean>()
        planDecision = PendingPlanDecision(decision, answer)
        try {
            answer.await()
        } finally {
            planDecision = null
        }
    }

    /**
     * Runs [body] under the launch guard and overlay; ignored while a launch is in progress. [onFinished]
     * receives null once it finished, or the failure; it is not called when the launch is cancelled.
     */
    fun runLaunch(onFinished: (Throwable?) -> Unit = {}, body: suspend (ApplicationRuntime) -> Unit) {
        if (launching) {
            appLog("AiveLaunch", "Launch ignored: a launch is already in progress")
            return
        }
        launching = true
        launchError = null
        failedSources = emptyMap()
        failedSourceDetail = emptyMap()
        failedSourceWait = emptyMap()
        sourcesProblem = false
        launchSteps.clear()
        launchJob = scope.launch(LaunchProgress(launchSteps::push) + PlanningStages { planningStage = it }) {
            try {
                appLog(
                    "AiveLaunch",
                    "Launch started: orchestrated=${orchestrationRuntime != null} runtime=${runtime != null}",
                )
                body(runtime ?: error(getString(Res.string.app_runtime_is_unavailable)))
                // The first step's egg hatches as the run starts; hold the field long enough to see it.
                if (planningStage?.phase == PlanningPhase.Started && !reduceMotion) delay(HATCH_HOLD_MILLIS)
                onFinished(null)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                // Catch Throwable, not Exception: on-device model failures such as
                // OutOfMemoryError are Errors and previously escaped this handler,
                // leaving the launch button silently doing nothing.
                appLog("AiveLaunch", "Launch failed: ${failure::class.simpleName}: ${failure.message}")
                val raw = failure.message?.takeIf(String::isNotBlank)
                failedSources = failure.failedSources()
                failedSourceDetail = failure.failedSourceDetails()
                failedSourceWait = failure.failedSourceWaits()
                sourcesProblem = launchFailureIsSourceProblem(failure, raw)
                launchError = if (raw == null) {
                    getString(Res.string.app_workflow_launch_failed)
                } else if (raw.startsWith(com.hereliesaz.geministrator.workflow.ProviderFailover.ALL_FAILED_PREFIX)) {
                    // Already said plainly, source by source: a summary on top of it would only say the same again, worse.
                    raw
                } else {
                    // Said plainly; the raw text rides behind it for Technical details (packFailureText).
                    packFailureText(plainFailureLineOutsideComposition(raw), raw.takeUnless(::isPlainReason))
                }
                onFinished(failure)
            } finally {
                launching = false
                planningStage = null
            }
        }
    }

    fun startTutorialIfAsked(objective: String) {
        if (!com.hereliesaz.geministrator.intro.TutorialRouter.isTutorialGoal(objective)) return
        // A new tour: no lesson creature has supplied one yet, so the in-process writer is the fallback until one does.
        com.hereliesaz.geministrator.tour.LessonArtifactBridge.supplied = false
        val modelFor = queenModelFor
        if (modelFor == null) {
            scope.launch {
                if (runtime?.noteQueenAway() != true) QueenAwayNotice.shown = true
                // The opening needs no model: the keeper still sees the hive taught, and the rest waits for a Source.
                com.hereliesaz.geministrator.intro.TutorialLaunch.playOpening()
            }
            return
        }
        // One tour at a time: a second goal would stop the first one's layer out from under it.
        if (TutorialRunGuard.running) return
        TutorialRunGuard.running = true
        com.hereliesaz.geministrator.tour.TourController.preparation = com.hereliesaz.geministrator.tour.TourPreparation.Preparing
        scope.launch {
            // The run the tutorial started on, taken before anything else can replace the current one.
            val tutorialRunId = runtime?.currentRunId()
            try {
                val roles = com.hereliesaz.geministrator.template.LaunchRoles.resolve(resolveRoleCollection(workflowPersistence.roles.all()))
                val base = modelFor(com.hereliesaz.geministrator.queen.orchestratorPin(roles))
                if (base == null) {
                    appLog("AiveTutorial", "No usable Source for the queen: the tutorial layer is not started")
                    com.hereliesaz.geministrator.tour.TourController.preparation = com.hereliesaz.geministrator.tour.TourPreparation.None
                    // The keeper is told once in Messages, with a link to Connections.
                    if (runtime?.noteQueenAway() != true) QueenAwayNotice.shown = true
                    com.hereliesaz.geministrator.intro.TutorialLaunch.playOpening()
                    return@launch
                }
                val active = runtime
                // Her calls here are held to the keeper's hourly spend cap, as in a dispute (a call it leaves no room for fails).
                val allowed = if (active == null) base else com.hereliesaz.geministrator.queen.cappedModel(base) { active.queenCallAllowed() }
                // Each call keeps the Source's request limit (a 2-per-minute keyless Source waits its turn, never fails a lesson).
                val capped = com.hereliesaz.geministrator.queen.pacedPerCall(allowed, active?.providerRegistry?.sourcePacing)
                val outcome = com.hereliesaz.geministrator.intro.TutorialLaunch.run(
                    goal = objective,
                    base = capped,
                    roles = roles,
                    labels = com.hereliesaz.geministrator.intro.tutorialLabels(),
                    nowMillis = { currentEpochMillis() },
                    // She follows the keeper through the tour and says so in Messages, at her level's pace (no model call for it).
                    level = { active?.queenLevelNow() ?: com.hereliesaz.geministrator.queen.QueenLevel.Quiet },
                    say = { line -> scope.launch { active?.noteTutorial(line, tutorialRunId) } },
                    opening = com.hereliesaz.geministrator.intro.tutorialOpening(),
                    closing = com.hereliesaz.geministrator.intro.tutorialClosing(),
                )
                appLog("AiveTutorial", "Tutorial ended: $outcome")
                // Never shown a lesson: say so, rather than leaving the keeper waiting on a layer that will not come.
                val shown = (outcome as? com.hereliesaz.geministrator.intro.TutorialOutcome.Ended)?.written ?: 0
                com.hereliesaz.geministrator.tour.TourController.preparation =
                    if (shown > 0 || com.hereliesaz.geministrator.tour.TourController.state?.lessons?.isNotEmpty() == true) {
                        com.hereliesaz.geministrator.tour.TourPreparation.None
                    } else {
                        com.hereliesaz.geministrator.tour.TourPreparation.Failed
                    }
            } catch (failure: CancellationException) {
                com.hereliesaz.geministrator.tour.TourController.preparation = com.hereliesaz.geministrator.tour.TourPreparation.None
                throw failure
            } catch (failure: Exception) {
                appLog("AiveTutorial", "Tutorial failed: ${failure::class.simpleName}")
                com.hereliesaz.geministrator.tour.TourController.preparation = com.hereliesaz.geministrator.tour.TourPreparation.Failed
            } finally {
                TutorialRunGuard.running = false
            }
        }
    }

    /**
     * Launches [objective] the way the launch form does; ignored while a launch is in progress.
     * [onFinished] receives null once the workflow started, or the failure; it is not called
     * when the launch is cancelled.
     */
    /** Starts the hive [definition] on [objective] (a hive that holds an Orchestrator is planned and reviewed first, as any goal is). */
    fun launchHive(definition: com.hereliesaz.geministrator.domain.WorkflowDefinition, objective: String, existingProject: Project?) = runLaunch { activeRuntime ->
        activeRuntime.launchSavedWorkflow(
            definition = definition,
            existingProject = existingProject,
            objective = objective,
            planner = orchestrationRuntime,
            planReviewer = planReviewer,
            confirmPlan = askKeeper,
            planStore = planStore,
            startedByKeeper = true,
        )
    }

    /** The hives that can be started by name: those that come with the app, then those the keeper saved. */
    suspend fun startableHives(activeRuntime: ApplicationRuntime): List<com.hereliesaz.geministrator.domain.WorkflowDefinition> {
        // The creative hives come only where the steps that make them can run (the short film: the desktop, with its frames and ffmpeg steps).
        val creative = com.hereliesaz.geministrator.workflow.CreativeWorkflowSuite.definitions().filter { hive ->
            hive.tasks.all { task -> val executor = task.executor; executor !is com.hereliesaz.geministrator.domain.TaskExecutor.ExternalService || executorIntegrations.isAvailable(executor) }
        }
        val stored = activeRuntime.persistence.definitions.all()
        val builtIn = preferAuthored(
            com.hereliesaz.geministrator.workflow.CodingWorkflowSuite.definitions() + creative,
            stored,
            com.hereliesaz.geministrator.azphalt.SettingsAuthoredWorkflowStore().all(),
        )
        val saved = stored.filter { s -> builtIn.none { it.id == s.id } }
        return builtIn + saved.sortedBy { it.name.lowercase() }
    }

    fun launchObjective(
        projectName: String,
        objective: String,
        repository: RepositoryRef?,
        continuesWorkflowRunIds: List<WorkflowRunId>,
        existingProject: Project?,
        objectiveProvenance: ContextProvenance = ContextProvenance.KeeperWritten,
        /** The keeper switched on "have every result reviewed" in the launch form's options. */
        requireReview: Boolean = false,
        onFinished: (Throwable?) -> Unit = {},
    ) = runLaunch(onFinished) { activeRuntime ->
        researchRepository[0] = repository
        if (orchestrationRuntime != null) {
            activeRuntime.launchOrchestratedWorkflow(
                projectName = projectName,
                objective = objective,
                orchestrationRuntime = orchestrationRuntime,
                repository = repository,
                existingProject = existingProject,
                continuesWorkflowRunIds = continuesWorkflowRunIds,
                planReviewer = planReviewer,
                confirmPlan = askKeeper,
                planStore = planStore,
                objectiveProvenance = objectiveProvenance,
                research = researchStep,
                researchContext = researchContext,
                requireReview = requireReview,
            )
        } else {
            launchSteps.push(getString(Res.string.app_starting_starter))
            activeRuntime.launchStarterWorkflow(
                projectName = projectName,
                objective = objective,
                repository = repository,
                existingProject = existingProject,
                continuesWorkflowRunIds = continuesWorkflowRunIds,
                objectiveProvenance = objectiveProvenance,
            )
        }
        // A goal that asks to be taught the app also starts the tutorial layer: the queen's planner and reviewers plan the
        // lessons and a writer makes them, one ahead of the keeper (intro/TutorialDirector.kt). The hive runs as for any goal.
        startTutorialIfAsked(objective)
    }

    // A reviewed plan the keeper was deciding on when the app last closed comes back, if nothing it was made from
    // has changed; otherwise it is dropped (ApplicationRuntime.resumePendingPlanLaunch).
    LaunchedEffect(runtime, planReviewer) {
        if (runtime != null && planReviewer != null && !launching && planStore.hasPending()) {
            runLaunch { activeRuntime -> activeRuntime.resumePendingPlanLaunch(planStore, askKeeper) }
        }
    }

    /**
     * Runs a library or generated-workflow launch under the same [launching] guard and overlay as
     * [launchObjective], so it never interleaves with another launch on the same runtime. Returns
     * false, without running [block], while another launch is in progress.
     */
    suspend fun guardedSavedWorkflowLaunch(block: suspend (ApplicationRuntime, Project?) -> Unit): Boolean {
        if (launching) return false
        val activeRuntime = runtime ?: error(getString(Res.string.app_runtime_is_unavailable))
        val existingProject = when (val state = runtimeState) {
            is ApplicationRuntimeState.NoRun -> state.project
            is ApplicationRuntimeState.Live -> state.presentation.project
            else -> null
        }
        launching = true
        launchError = null
        failedSources = emptyMap()
        failedSourceDetail = emptyMap()
        failedSourceWait = emptyMap()
        sourcesProblem = false
        launchSteps.clear()
        try {
            // The same progress and planning field as the launch form: a saved rough design is planned and reviewed too.
            withContext(LaunchProgress(launchSteps::push) + PlanningStages { planningStage = it }) {
                block(activeRuntime, existingProject)
                if (planningStage?.phase == PlanningPhase.Started && !reduceMotion) delay(HATCH_HOLD_MILLIS)
            }
        } finally {
            launching = false
            planningStage = null
        }
        return true
    }

    // Collected, not keyed on the state: a stopped Android screen does not recompose, and its observers still need every state.
    val currentOnRuntimeStateChanged by rememberUpdatedState(onRuntimeStateChanged)
    LaunchedEffect(Unit) { snapshotFlow { runtimeState }.collect { currentOnRuntimeStateChanged(it) } }

    // Schedules (docs/Scheduled-Workflows.md): the keeper's saved schedules, and the ticker that starts what is due while the app is open.
    val scheduleStore = remember { SettingsWorkflowScheduleStore() }
    // Two-way tie-in (docs/MCP.md): hosts may search the Store's listings (read-only) while the app holds the service.
    DisposableEffect(azphaltStoreService) {
        com.hereliesaz.geministrator.hostbridge.HostBridgeLinks.linkStore(azphaltStoreService)
        onDispose { com.hereliesaz.geministrator.hostbridge.HostBridgeLinks.linkStore(null) }
    }
    suspend fun vetScheduledHive(activeRuntime: ApplicationRuntime, hiveId: String): com.hereliesaz.geministrator.workflow.schedule.HiveVetting? {
        val hives = startableHives(activeRuntime)
        val hive = hives.firstOrNull { it.id.value == hiveId } ?: return null
        return com.hereliesaz.geministrator.workflow.schedule.ScheduleVetting.vet(hive, hives.associateBy { it.id })
    }
    LaunchedEffect(runtime) {
        val activeRuntime = runtime ?: return@LaunchedEffect
        // Starts a schedule's hive as drawn. [event] is the web call or new mail that started it: its text is outside content.
        suspend fun launchScheduled(
            due: com.hereliesaz.geministrator.workflow.schedule.WorkflowSchedule,
            event: com.hereliesaz.geministrator.workflow.schedule.TriggerEvent?,
        ) {
            val hive = startableHives(activeRuntime).firstOrNull { it.id.value == due.workflowId } ?: error("The hive is gone")
            val started = guardedSavedWorkflowLaunch { launchRuntime, project ->
                launchRuntime.launchSavedWorkflow(
                    definition = hive, existingProject = project,
                    objective = if (event == null) due.objective else com.hereliesaz.geministrator.workflow.schedule.TriggerObjective.compose(due.objective, event),
                    // Outside text never counts as the keeper's: a step that can change something waits at the context-taint gate.
                    objectiveProvenance = if (event == null) due.objectiveProvenance() else ContextProvenance.ExternalContent,
                    // It goes on beside the others; what the keeper has on show stays there.
                    show = false,
                )
            }
            if (!started) error("A launch was in progress")
        }
        val intake = com.hereliesaz.geministrator.workflow.schedule.TriggerIntake(scheduleStore, ::currentEpochMillis)
        com.hereliesaz.geministrator.workflow.schedule.ScheduleTriggerHub.intake = intake
        try {
            ScheduleTicker(
                store = scheduleStore,
                now = ::currentEpochMillis,
                runActive = { due -> activeRuntime.isHiveRunning(due.workflowId) },
                // As drawn, with no keeper at the screen: a hive that holds an Orchestrator is not planned, and nothing is approved here.
                start = { due -> launchScheduled(due, null) },
                startTriggered = { due, event -> launchScheduled(due, event) },
                triggers = intake,
                // New mail is seen through the MCP servers the keeper connected; the app has no mail connector of its own.
                mail = mcpHost?.let { host ->
                    com.hereliesaz.geministrator.workflow.schedule.MailPoller(
                        scheduleStore,
                        com.hereliesaz.geministrator.workflow.schedule.McpMailArrivalSource(host),
                        intake,
                        ::currentEpochMillis,
                    ) { appLog("AiveSchedule", it) }
                },
                log = { appLog("AiveSchedule", it) },
                vet = { due -> vetScheduledHive(activeRuntime, due.workflowId) },
                deviceUtcOffsetMinutes = { deviceUtcOffsetMinutes() },
            ).run()
        } finally {
            com.hereliesaz.geministrator.workflow.schedule.ScheduleTriggerHub.intake = null
        }
    }
    // The web-call listener exists only while the ticker can take its calls and a web-call schedule is on.
    val currentWebCall by rememberUpdatedState(webCall)
    LaunchedEffect(runtime, webCall != null) {
        if (runtime == null || currentWebCall == null) return@LaunchedEffect
        try {
            while (true) {
                runCatchingCancellable {
                    currentWebCall?.onWantedChange?.invoke(com.hereliesaz.geministrator.workflow.schedule.webCallWanted(scheduleStore.all()))
                }.onFailure { appLog("AiveSchedule", "The web-call listener could not be updated: ${it.message ?: it::class.simpleName}") }
                delay(2_000L)
            }
        } finally {
            withContext(NonCancellable) { currentWebCall?.onWantedChange?.invoke(false) }
        }
    }
    LaunchedEffect(runtime) { onRuntimeAvailable(runtime) }
    // Host-lifetime only: no service, alarm, headless wake or inference without the local opt-in.
    LaunchedEffect(runtime) {
        val active = runtime ?: return@LaunchedEffect
        while (true) {
            delay(60_000L)
            runCatchingCancellable { active.reconsiderCollectiveEvidence() }.onFailure {
                com.hereliesaz.geministrator.log.AppLog.record("evidence", "Unattended reconsideration unavailable: ${it::class.simpleName}")
            }
        }
    }
    // The queen mends a swarm that teaches the app while it runs (QueenMending.kt).
    LaunchedEffect(runtime, orchestrationRuntime) {
        val active = runtime
        val planner = orchestrationRuntime
        if (active != null && planner != null) active.mendTeachingSwarms(planner)
    }
    // The queen gives a blocker with a starting template its own step in the swarm that is running (QueenBlockers.kt).
    LaunchedEffect(runtime) { runtime?.assignQueenBlockerSteps() }
    // The swarm's own lesson creatures hand in the overlays; the tour plays them (LessonCreatures.kt).
    LaunchedEffect(runtime) {
        val active = runtime ?: return@LaunchedEffect
        val labels = com.hereliesaz.geministrator.intro.tutorialLabels()
        val rowsOf = { com.hereliesaz.geministrator.intro.TutorialLaunch.rows(labels) }
        com.hereliesaz.geministrator.tour.LessonArtifactBridge.rowsOf = rowsOf
        active.playLessonCreatures(rowsOf)
    }
    // The queen revises lessons not yet played from the keeper's feelings and the run's events (LessonRevisions.kt).
    LaunchedEffect(runtime, orchestrationRuntime) {
        val active = runtime
        val planner = orchestrationRuntime
        if (active != null && planner != null) {
            val store = com.hereliesaz.geministrator.tour.ComfortStore(DurableUiState.store, com.hereliesaz.geministrator.tour.TourTargetId.registeredIds)
            active.reviseLessons(planner) { store.load() }
        }
    }
    LaunchedEffect(runtime, orchestrationRuntime) {
        onSwarmDrafterAvailable(
            orchestrationRuntime?.let { planner ->
                { prompt: String ->
                    val active = runtime
                    if (active == null) {
                        com.hereliesaz.geministrator.control.controlDraftOutcome(SwarmDraftResult.Unavailable)
                    } else {
                        com.hereliesaz.geministrator.control.controlDraftOutcome(active.draftSwarm(prompt, planner))
                    }
                }
            },
        )
    }

    // Requests whose launch finished here. The host drops them from its queue asynchronously, so
    // this keeps a finished request from being launched twice in the meantime.
    val handledExternalRequestIds = remember { mutableSetOf<Long>() }
    val currentOnExternalLaunchHandled by rememberUpdatedState(onExternalWorkflowLaunchHandled)
    val launchExternal by rememberUpdatedState({ request: ExternalWorkflowLaunchRequest, existingProject: Project? ->
        launchObjective(request.projectName, request.objective, request.repository, emptyList(), existingProject, request.objectiveProvenance) { failure ->
            handledExternalRequestIds += request.requestId
            currentOnExternalLaunchHandled(
                request.requestId,
                failure?.let { it.message ?: it::class.simpleName ?: "Launch failed" },
            )
        }
    })

    // External requests wait for a runtime and for any launch in progress, then go through the
    // same path as the launch form, each in a new project unless one is open without a run.
    // The request is handed back only once its launch finished, with the failure if it failed.
    // A loop, not effects keyed on the queue: a stopped Android screen keeps its coroutines but does
    // not recompose, and a request that arrives then must still start.
    LaunchedEffect(runtime, externalWorkflowLaunchRequests) {
        val activeRuntime = runtime ?: return@LaunchedEffect
        while (true) {
            val request = externalWorkflowLaunchRequests.first { queue ->
                handledExternalRequestIds.retainAll(queue.mapTo(hashSetOf()) { it.requestId })
                queue.any { it.requestId !in handledExternalRequestIds }
            }.first { it.requestId !in handledExternalRequestIds }
            snapshotFlow { launching }.first { !it }
            // Read the runtime's own state: runtimeState is filled asynchronously after a (re)load and
            // can still say Loading here, which would open a new project beside an open, empty one.
            val loaded = activeRuntime.state.first { it !is ApplicationRuntimeState.Loading }
            val withdrawn = externalWorkflowLaunchRequests.value.none { it.requestId == request.requestId }
            if (launching || withdrawn || request.requestId in handledExternalRequestIds) continue
            launchExternal(request, (loaded as? ApplicationRuntimeState.NoRun)?.project)
        }
    }

    // A finished self-improvement cycle is read into the keeper's Improvement list, once
    // (docs/architecture/SELF_IMPROVEMENT.md). Reading changes nothing: a proposal is adopted only by the keeper.
    val finishedCycle = (runtimeState as? ApplicationRuntimeState.Live)?.presentation?.run
        ?.takeIf { it.workflowDefinitionId.value == SelfImprovementLoop.HIVE_ID && it.status == com.hereliesaz.geministrator.domain.WorkflowRunStatus.Completed }
    LaunchedEffect(finishedCycle?.id) {
        val run = finishedCycle ?: return@LaunchedEffect
        if (CycleIngest.ingest(improvementStore, run)) {
            val cycle = improvementStore.state().cycles.firstOrNull { it.runId == run.id.value }
            appLog("Improvement", "Cycle ${run.id.value}: ${cycle?.proposals ?: 0} proposals" + if (cycle?.examinedLoop == true) ", the loop examined itself." else ", and the loop did NOT examine itself.")
        }
    }
    // A cycle that finished while the app was closed, or while another run was on screen, is read from the run history.
    LaunchedEffect(runtime) {
        val active = runtime ?: return@LaunchedEffect
        val history = runCatching { active.loadRunHistory().flatMap { it.second } }.logFailure("RunHistory", "Reading the run history for the improvement loop failed").getOrNull() ?: return@LaunchedEffect
        CycleIngest.backfill(improvementStore, history).forEach { run ->
            appLog("Improvement", "Cycle ${run.id.value} was read from the run history.")
        }
    }
    // What the improvement loop proposes is adopted, dismissed and put back through one decider; its hives and roles are read from the library.
    val libraryHost = remember(workflowPersistence, runtime) {
        WorkflowLibraryHost(
            persistence = workflowPersistence, storeService = azphaltStoreService,
            launchWorkflow = { definition, _, objective, _ -> launchHive(definition, objective ?: definition.name, null) },
            onPackagesChanged = {},
        )
    }
    val improvementAdoption = remember(libraryHost, runtime) {
        ImprovementAdoption(
            store = improvementStore, host = libraryHost, templates = com.hereliesaz.geministrator.template.DeviceTemplates.current(),
            decisionRules = runtime?.providerRegistry?.decisionRules,
            saveRole = { roleId, instructions ->
                val active = runtime ?: error("Runtime is unavailable")
                val role = active.persistence.roles.get(com.hereliesaz.geministrator.domain.RoleDefinitionId(roleId)) ?: error("No role $roleId")
                active.saveRole(role.copy(instructions = instructions))
            },
        )
    }
    // A first run: the hive offers to teach the keeper how this works, once. A "show me" feeds the swarm the goal of teaching the app
    // (the tutorial layer starts as for any goal that asks to be taught); either answer is remembered and the offer is not made again.
    val tutorialOfferSettings = remember { com.russhwolf.settings.Settings() }
    // The private repository is in use while GitHub is connected and the keeper has it switched on (docs/Private-Repository.md). Keyed
    // by the token, not the login object, which the platform builds anew whenever it recomposes.
    LaunchedEffect(githubToken, PrivateRepositoryKeeper.on, runtime) {
        val into = githubToken?.takeIf { it.isNotBlank() && PrivateRepositoryKeeper.on }?.let { githubLogin?.privateRepository(it) }
        PrivateRepositoryKeeper.repository = into
        if (into != null) {
            PrivateRepositoryKeeper.attempt { it.ensure() }
            runCatching { runtime?.sendArchivedHives() }
        }
    }
    // Google Drive is there to use while signed in (docs/Google-Drive.md); nothing goes to it until the keeper asks. Keyed by what is
    // kept, not the sign-in object, which the platform may build anew whenever it recomposes.
    LaunchedEffect(googleCredential) {
        GoogleDriveKeeper.drive = googleCredential?.takeIf { it.isNotBlank() }?.let { google?.drive(it) }
    }
    var tutorialOffered by remember { mutableStateOf(tutorialOfferSettings.getBoolean(TUTORIAL_OFFERED_KEY, false)) }
    val firstRun by produceState(false, runtime) {
        value = runtime?.let { active -> runCatching { active.loadRunHistory().none { it.second.isNotEmpty() } }.logFailure("RunHistory", "Reading the run history failed").getOrDefault(false) } ?: false
    }
    // A specialist cannot hand work to a peer; it can ask the keeper to add a step, and nothing runs unless the keeper approves it here.
    val delegationFlow = remember(runtime) { runtime?.delegationProposals ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }
    val pendingDelegations by delegationFlow.collectAsState()
    val delegationAsks = pendingDelegations.map { proposal ->
        PlatformAsk(
            id = "delegation-${proposal.id.take(16)}", title = stringResource(Res.string.delegation_ask_title),
            text = stringResource(Res.string.delegation_ask_text, proposal.senderRole, proposal.recipientRole, proposal.title, proposal.objective) +
                (proposal.dependsOnStep?.let { "\n" + stringResource(Res.string.delegation_ask_waits, it) } ?: "") +
                (proposal.problem?.let { "\n" + stringResource(Res.string.delegation_ask_problem, it) } ?: ""),
            actions = listOf(
                PlatformAskAction(stringResource(Res.string.delegation_approve)) {
                    scope.launch {
                        try {
                            runtime?.approveDelegation(proposal.id)?.let { actionFailure = ActionFailure(it, "") }
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            actionFailure = actionFailureOf(getString(Res.string.app_approval_failed), failure)
                        }
                    }
                },
                PlatformAskAction(stringResource(Res.string.delegation_decline)) { runtime?.declineDelegation(proposal.id) },
            ),
        )
    }
    val standingState by delegations.state.collectAsState()
    val standingAsk = standingApprovalAsk(
        standingState, { sourceNameOf(it) },
        accept = { standingState.pendingOffer?.let { delegations.accept(it, currentEpochMillis()) } },
        decline = { standingState.pendingOffer?.let { delegations.decline(it) } },
    )
    // A swarm the Nanny froze goes on only once the keeper has answered her report. The report just answered is not asked about again while the answer is recorded.
    val live = (runtimeState as? ApplicationRuntimeState.Live)?.presentation
    val frozenOver = live?.run?.globalPause?.reportArtifactId?.value
    var nannyAnswered by remember { mutableStateOf<String?>(null) }
    val nannyAsk = if (live == null || frozenOver == null || frozenOver == nannyAnswered) null else {
        nannyFreezeAsk(frozenOver, live.queen) { agreed ->
            nannyAnswered = frozenOver
            scope.launch {
                try {
                    runtime?.decideHallMonitorUserReview(approved = agreed)
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    nannyAnswered = null
                    actionFailure = actionFailureOf(getString(Res.string.app_approval_failed), failure)
                }
            }
        }
    }
    // A swarm in the background asks here too: its agents' questions as they are, anything else through the swarm itself.
    val liveSwarms by remember(runtime) { runtime?.liveSwarms ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList<LiveWorkflowPresentation>()) }.collectAsState()
    val background = liveSwarms.filter { it.run.id != live?.run?.id }
    val backgroundAsks = background.filter(::waitsBesidesQuestions).map { swarm ->
        backgroundWaitAsk(swarm) { scope.launch { runtime?.switchToRun(swarm.run.id) } }
    }
    val tutorialOffer = if (!tutorialOffered && firstRun && !launching && runtimeState !is ApplicationRuntimeState.Live) {
        val answered = { tutorialOffered = true; tutorialOfferSettings.putBoolean(TUTORIAL_OFFERED_KEY, true) }
        PlatformAsk(
            id = "tutorial-offer", title = stringResource(Res.string.tutorial_offer_title), text = stringResource(Res.string.tutorial_offer_text),
            actions = listOf(
                PlatformAskAction(stringResource(Res.string.tutorial_offer_yes)) {
                    answered()
                    val goal = TUTORIAL_GOAL
                    launchObjective(worldProjectName(goal), goal, null, emptyList(), null)
                },
                PlatformAskAction(stringResource(Res.string.tutorial_offer_no)) { answered() },
            ),
        )
    } else null
    // A verdict on a swarm, asked once over a finished one, and given or changed in Swarm, Past hives.
    val runVerdict = remember(runtime) {
        runtime?.let { active -> RunVerdictActions(
            standing = { active.runStanding(it) }, give = { id, good -> active.giveRunVerdict(id, good) },
            doubted = { active.doubtedSwarms() },
            scored = active.confidenceRevisions,
            checked = { active.confidenceChecked() },
            giveGuest = { id, good -> active.giveGuestVerdict(id, good) },
        ) }
    }
    GeministratorTheme {
        CompositionLocalProvider(
            LocalRoleEditor provides runtime?.let { active ->
                RoleEditActions(
                    providers = active.providerRegistry.providerIds.map { it.value to (ProviderCatalog.entry(it.value)?.displayName ?: it.value) },
                    bench = RoleWorkbench(
                        load = { roleId -> active.keptRole(roleId) },
                        change = { roleId, edit -> active.changeRole(roleId, edit) },
                        budgets = budgetClasses,
                        files = projectFileService as? RoleSurfaceFilePicker,
                    ),
                    save = { roleId, instructions, providerId ->
                        active.changeRole(roleId) { role ->
                            role.copy(keeperInstructions = instructions, preferredProviderId = providerId?.let { com.hereliesaz.geministrator.domain.AgentProviderId(it) })
                        }
                    },
                )
            },
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                SpatialWorld(
                    asks = WorldAsks(
                        mcpConsent, mcpElicitation, platformAsks + listOfNotNull(nannyAsk, tutorialOffer, standingAsk) + delegationAsks + backgroundAsks,
                        platformNotes = platformNotes,
                        updateSettled = updateSettled,
                        background = background,
                        commands = commandGate,
                        answerQuestion = { runId, taskId, questionKey, answer ->
                            val activeRuntime = runtime
                            if (activeRuntime == null) getString(Res.string.app_not_ready)
                            else try {
                                when (val result = activeRuntime.answerKeeperQuestion(com.hereliesaz.geministrator.domain.WorkflowRunId(runId), com.hereliesaz.geministrator.domain.TaskDefinitionId(taskId), questionKey, answer)) {
                                    com.hereliesaz.geministrator.providers.ProviderActionResult.Accepted -> null
                                    is com.hereliesaz.geministrator.providers.ProviderActionResult.Rejected -> result.reason
                                }
                            } catch (failure: CancellationException) {
                                throw failure
                            } catch (failure: Exception) {
                                // Said plainly; the raw text rides behind it for Technical details, as a failed launch does.
                                val raw = failure.message?.takeIf(String::isNotBlank)
                                packFailureText(plainFailureLineOutsideComposition(raw), raw.takeUnless(::isPlainReason))
                            }
                        },
                    ),
                    attach = projectFileService?.takeIf { it.canAttach }?.let { files -> { kind: AttachmentKind -> files.chooseAttachments(kind) } },
                    repositories = pickableRepositorySources(availableRepositorySources, connectedRepositoryServiceIds, onPickLocalRepository != null)
                        .takeIf { it.isNotEmpty() }?.let { RepositoryPicker(it, onSearchRepositories, onPickLocalRepository) },
                    runtimeState = runtimeState,
                    // The saved hives that could not be opened: open them again, or (damaged data only) save it to a file, or after a yes erase it and start fresh.
                    onRetryStore = { runtimeGeneration += 1 },
                    onSaveDamaged = (workflowPersistence as? com.hereliesaz.geministrator.persistence.DurableWorkflowPersistence)?.let { durable ->
                        projectFileService?.takeIf { it.canSaveJson }?.let { files -> suspend { saveDamagedData(files, durable) } }
                    },
                    onStartFresh = (workflowPersistence as? com.hereliesaz.geministrator.persistence.DurableWorkflowPersistence)?.let { durable ->
                        {
                            scope.launch {
                                try {
                                    durable.recoverFromCorruption()
                                    // Say, in the app log, what was kept aside and where.
                                    durable.lastRecoveryNote?.let { note -> com.hereliesaz.geministrator.log.AppLog.record("App", note) }
                                } catch (failure: CancellationException) {
                                    throw failure
                                } catch (failure: Exception) {
                                    // Still unreadable: opening again says why; the log keeps what this try said.
                                    com.hereliesaz.geministrator.log.AppLog.record("App", "Recovering the store failed: ${failure.message ?: failure::class.simpleName}")
                                }
                                runtimeGeneration += 1
                            }
                            Unit
                        }
                    },
                    heldProject = heldProjectFiles.firstOrNull()?.takeIf { runtimeState is ApplicationRuntimeState.NoProject }?.let { file ->
                        HeldProjectAsk(
                            file,
                            open = {
                                heldProjectFiles = emptyList()
                                scope.launch {
                                    val imported = runCatchingCancellable { runtime?.importProjectFile(file.content) }
                                        .logFailure("ProjectRestore", "Importing a saved project file failed").getOrNull()
                                    if (imported != null) {
                                        projectIdToOpenAfterReload = imported.id.value
                                        runtimeGeneration += 1
                                    }
                                }
                            },
                            leave = { heldProjectFiles = heldProjectFiles.drop(1) },
                        )
                    },
                    planningStage = planningStage,
                    memoryLayer = memoryLayer,
                    verdict = runVerdict,
                    places = remember(runtime, libraryHost) {
                        runtime?.let { active ->
                            WorldPlaceActions(
                                runs = { active.loadRunHistory() },
                                standing = delegations,
                                queenScoreSummary = { queenScoreStore.overallBreakdown().takeIf { it.entries.isNotEmpty() }?.formatSummary() },
                                pruneSilent = pruneSetting,
                                verdict = runVerdict,
                                openRun = { id -> scope.launch { active.switchToRun(id) } },
                                archive = { hive, away -> active.setHiveArchived(hive, away) },
                                train = { roleId, domain ->
                                    trainAnnounced(scope, { active.startTrainingFromActive(roleId, domain) }) { actionDone = getString(Res.string.world_train_started) }
                                },
                                hives = { startableHives(active).map { HiveChoice(it.id.value, it.name, it.description.orEmpty()) } },
                                editor = HiveEditorActions(
                                    load = { id ->
                                        startableHives(active).firstOrNull { it.id.value == id }?.let { definition ->
                                            HiveEditorSeed(definition, resolveRoleCollection(active.persistence.roles.all()).toList())
                                        }
                                    },
                                    save = { definition, name -> libraryHost.forkAuthored(definition, name) },
                                    library = HiveLibrary(
                                        components = { libraryHost.components(startableHives(active)) },
                                        find = { id -> active.persistence.definitions.get(id) ?: startableHives(active).firstOrNull { it.id == id } },
                                        save = { definition, name, inside -> libraryHost.forkAuthored(definition, name, inside) },
                                    ),
                                    roles = { resolveRoleCollection(active.persistence.roles.all()).toList() },
                                ),
                                orchestrate = { hiveId, objective ->
                                    scope.launch {
                                        val definition = startableHives(active).firstOrNull { it.id.value == hiveId } ?: return@launch
                                        val existing = (runtimeState as? ApplicationRuntimeState.NoRun)?.project
                                        launchHive(definition, objective, existing)
                                    }
                                },
                                children = { evolveChildrenOf(active.persistence.roles.all(), active.poorSwarms()) },
                                family = { familyBook(queenScoreStore.state().descent, resolveRoleCollection(active.persistence.roles.all())) },
                                proposalChanges = improvementStore.changes,
                                loopStanding = {
                                    com.hereliesaz.geministrator.workflow.improvement.LoopObligation.standing(improvementStore.state(), kotlin.time.Clock.System.now().toEpochMilliseconds())
                                },
                                proposals = {
                                    val candidates = com.hereliesaz.geministrator.template.DeviceTemplates.revisions()
                                        .filter { it.status == com.hereliesaz.geministrator.template.TemplateStatus.Candidate }.mapNotNull { it.proposalId }.toSet()
                                    evolveRows(improvementStore.state().proposals, candidates)
                                },
                                blockers = { runId -> active.blockersOf(runId) },
                                addBlocker = { runId, sentence -> active.addKeeperBlocker(runId, sentence) },
                                replan = { runId -> active.replanRun(runId, orchestrationRuntime, planReviewer) },
                                revise = { objection -> active.reviseRunWithQueenModel(objection) },
                                peerEvents = { active.cognitiveEvents(200) },
                                disputes = active.disputesInProgress,
                                settleBlocker = { runId, id, state -> active.settleBlocker(runId, id, state) },
                                decide = { id, verb ->
                                    when (verb) {
                                        ProposalVerb.Adopt -> improvementAdoption.adopt(id)
                                        ProposalVerb.Dismiss -> improvementAdoption.dismiss(id)
                                        ProposalVerb.Revert -> improvementAdoption.revert(id)
                                        ProposalVerb.Use -> improvementAdoption.select(id)
                                    }.keeperWords()
                                },
                                adopt = { roleId ->
                                    val child = active.persistence.roles.get(com.hereliesaz.geministrator.domain.RoleDefinitionId(roleId))
                                    if (child == null) false else {
                                        active.saveRole(child.copy(enabled = true))
                                        true
                                    }
                                },
                                launchFrom = { project, objective, continues ->
                                    launchObjective(project.name, objective, null, continues, project)
                                },
                            )
                        }
                    },
                onLaunchWorkflow = { projectName, objective, repository, continuesWorkflowRunIds, requireReview ->
                    val existingProject = when (val state = runtimeState) {
                        is ApplicationRuntimeState.NoRun -> state.project
                        // "Continue" from a finished run's view stays in that run's project.
                        is ApplicationRuntimeState.Live ->
                            state.presentation.project.takeIf { continuesWorkflowRunIds.isNotEmpty() }
                        else -> null
                    }
                    launchObjective(projectName, objective, repository, continuesWorkflowRunIds, existingProject, requireReview = requireReview)
                },
                onApproveTask = { taskId ->
                    scope.launch {
                        try {
                            runtime?.approveTask(TaskDefinitionId(taskId))
                            actionDone = getString(Res.string.app_done_approved)
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            actionFailure = actionFailureOf(getString(Res.string.app_approval_failed), failure)
                        }
                    }
                },
                onRejectPlan = { taskId ->
                    scope.launch {
                        try {
                            runtime?.rejectPlan(TaskDefinitionId(taskId))
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            actionFailure = actionFailureOf(getString(Res.string.app_plan_rejection_failed), failure)
                        }
                    }
                },
                onLiftSpendStop = {
                    scope.launch {
                        try {
                            runtime?.liftSpendStop()
                            actionDone = getString(Res.string.app_done_spend_stop_lifted)
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            actionFailure = actionFailureOf(getString(Res.string.app_lift_spend_stop_failed), failure)
                        }
                    }
                },
                onPauseRun = { paused ->
                    scope.launch {
                        try {
                            runtime?.setKeeperPause(paused)
                            actionDone = getString(if (paused) Res.string.app_done_paused else Res.string.app_done_resumed)
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            actionFailure = actionFailureOf(getString(Res.string.app_pause_run_failed), failure)
                        }
                    }
                },
                onStopRun = { runId ->
                    scope.launch {
                        try {
                            runtime?.cancelActiveRun(runId)
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            actionFailure = actionFailureOf(getString(Res.string.app_stop_run_failed), failure)
                        }
                    }
                },
                onMessageTask = { taskId, text ->
                    scope.launch {
                        try {
                            val activeRuntime = runtime ?: error("Runtime is unavailable")
                            val result = activeRuntime.messageTask(TaskDefinitionId(taskId), text)
                            if (result is ProviderActionResult.Rejected) actionFailure = actionFailureOf(getString(Res.string.app_creature_no_words), IllegalStateException(result.reason))
                        } catch (failure: kotlinx.coroutines.CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            actionFailure = actionFailureOf(getString(Res.string.app_creature_no_words), failure)
                        }
                    }
                },
                onHoldOutput = { taskId, hold ->
                    scope.launch {
                        try {
                            val done = runtime?.setOutputHold(TaskDefinitionId(taskId), hold) ?: false
                            if (done) actionDone = getString(if (hold) Res.string.app_done_output_held else Res.string.app_done_output_released)
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            actionFailure = actionFailureOf(getString(Res.string.app_output_hold_failed), failure)
                        }
                    }
                },
                onForkFromTick = { runId, request ->
                    scope.launch {
                        try {
                            val activeRuntime = runtime ?: error("Runtime is unavailable")
                            activeRuntime.forkFromTick(runId, request)
                        } catch (failure: kotlinx.coroutines.CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            actionFailure = actionFailureOf(getString(Res.string.timeline_fork_not_run), failure)
                        }
                    }
                },
                onRerunFromTask = { runId, taskId ->
                    scope.launch {
                        try {
                            val activeRuntime = runtime ?: error("Runtime is unavailable")
                            activeRuntime.rerunFromTask(runId, com.hereliesaz.geministrator.workflow.TaskRerunRequest(TaskDefinitionId(taskId)))
                        } catch (failure: kotlinx.coroutines.CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            actionFailure = actionFailureOf(getString(Res.string.app_run_not_rerun), failure)
                        }
                    }
                },
                onResolveEscalation = { taskId, approved ->
                    scope.launch {
                        try {
                            val activeRuntime = runtime ?: error("Runtime is unavailable")
                            if (approved && orchestrationRuntime != null) {
                                activeRuntime.repairFailureEscalation(
                                    taskDefinitionId = TaskDefinitionId(taskId),
                                    orchestrationRuntime = orchestrationRuntime,
                                )
                            } else {
                                activeRuntime.decideFailureEscalation(
                                    taskDefinitionId = TaskDefinitionId(taskId),
                                    approved = approved,
                                    note = if (approved) {
                                        "Retry approved in application"
                                    } else {
                                        "Escalation rejected in application"
                                    },
                                )
                            }
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            actionFailure = actionFailureOf(getString(Res.string.app_escalation_decision_failed), failure)
                        }
                    }
                },
                onQueenSuggestion = { proposalId, accept ->
                    scope.launch {
                        try {
                            val activeRuntime = runtime ?: error("Runtime is unavailable")
                            if (accept) {
                                // A suggestion that no longer stands, or was already decided, changes nothing and says so.
                                if (activeRuntime.acceptQueenSuggestion(proposalId) != ApplicationRuntime.QueenAccept.Applied) {
                                    actionFailure = ActionFailure(getString(Res.string.queen_suggest_nothing_changed), "")
                                }
                            } else {
                                activeRuntime.dismissQueenSuggestion(proposalId)
                            }
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            actionFailure = actionFailureOf(getString(Res.string.app_escalation_decision_failed), failure)
                        }
                    }
                },
                onQueenTakeover = { takeover, approved ->
                    scope.launch {
                        try {
                            val activeRuntime = runtime ?: error("Runtime is unavailable")
                            // A plea that no longer waits (already decided) changes nothing; the next cycle acts on a decision.
                            if (!activeRuntime.decideAntagonistTakeover(takeover.runId, approved, takeover.gateId)) {
                                actionFailure = ActionFailure(getString(Res.string.queen_suggest_nothing_changed), "")
                            }
                        } catch (failure: CancellationException) {
                            throw failure
                        } catch (failure: Exception) {
                            actionFailure = actionFailureOf(getString(Res.string.app_escalation_decision_failed), failure)
                        }
                    }
                },
                onLoadRunTimeline = { runtime?.loadRunTimeline(shown = true) ?: emptyList() },
                onRecordUiEvent = { runId, kind, payload, x, y -> runtime?.recordUiEvent(runId, kind, payload, x, y) },
                onLoadEchoHistory = { run -> runtime?.loadEchoHistory(run) ?: emptyMap() },
                onLoadMemoryAuthors = { run -> runtime?.memoryAuthorsOfRun(run) ?: emptyMap() },
                onLoadResonanceHistory = { run -> runtime?.loadResonanceHistory(run) ?: emptyMap() },
                onLoadSynapseUse = { run -> runtime?.loadSynapseUse(run) ?: emptyMap() },
                onLoadUsualPace = { run -> runtime?.loadUsualPace(run) ?: emptyMap() },
                onLoadOperationalProfiles = { run -> runtime?.loadOperationalProfiles(run) ?: emptyMap() },
                swarmMarks = remember(runtime) {
                    runtime?.swarmMarkChanges() ?: kotlinx.coroutines.flow.flowOf(com.hereliesaz.geministrator.workflow.improvement.SwarmMarks())
                }.collectAsState(com.hereliesaz.geministrator.workflow.improvement.SwarmMarks()).value,
                    plan = planDecision?.let { pending -> WorldPlanPrompt(pending.decision) { yes -> pending.answer.complete(yes) } },
                    notice = actionFailure?.notice ?: actionDone ?: launchError,
                    onDismissNotice = { actionFailure = null; actionDone = null; launchError = null },
                    // Planning and making the swarm is the queen's work; a plan waiting on the keeper is not.
                    settingUp = launching && planDecision == null,
                    launchStatus = if (launching && planDecision == null) launchStepRows.lastOrNull { !it.exiting }?.text ?: stringResource(Res.string.app_reading_objective) else null,
                    settings = SettingsActions(
                        sources = SourcesActions(
                            linked = linkedProviderIds, failed = failedSources, failedDetail = failedSourceDetail, failedWait = failedSourceWait, problem = sourcesProblem,
                            saveKey = onSaveProviderKey, connectFree = onConnectFreeProvider, disconnect = onDisconnectProvider,
                            spend = spendCapStore, accountSignIn = sourceAccountSignIn,
                        ),
                        tools = mcpHost?.let { ToolsActions(it, codeExecution, researchSettings) },
                        queen = QueenActions({ queenLevelStore.level }, { queenLevelStore.set(it) }),
                        antagonist = AntagonistActions({ antagonistSettings.choices }, { antagonistSettings.set(it) }),
                        guestScorer = GuestScorerActions({ guestScorerStore.enabled }, { guestScorerStore.set(it) }),
                        memory = memoryLayer?.let { layer -> MemoryActions(layer.settings, { change -> scope.launch { layer.updateSettings(change) } }, MemoryKeeperActions(layer, projectFileService, ArtifactFolderHost.service), runtime?.let { rt -> PeerThreadActions { rt.cognitiveEvents(200) } }, runtime?.let { rt -> AgentClaimActions({ rt.collectiveEvidence.snapshot() }, { rt.collectiveEvidence.forget(it) }) }, runtime?.let { rt -> SpecialistActions(rt::collectiveSpecialistProfiles, rt::provisionedSpecialists, rt::specialistRelationships, rt::specialistSkills, rt::provisionSpecialist, rt::specialistRestrictions, rt::restrictSpecialist, rt::specialistRoleTools, rt::restrictSpecialistTools, rt::specialistRoleChoices, rt::workerReliability) }, runtime?.let { rt -> DissentActions(rt::openDissentDisputes, rt::resolveDissent, rt::replicationRecords) }, runtime?.let { rt -> PeerRetentionActions(rt::peerRetention, rt::setPeerRetention) }, habitOffers = HabitOfferActions(
                            offers = {
                                improvementStore.state().proposals
                                    .filter { it.source == com.hereliesaz.geministrator.workflow.improvement.ImprovementSource.Habit && (it.status == com.hereliesaz.geministrator.workflow.improvement.ProposalStatus.Proposed || it.status == com.hereliesaz.geministrator.workflow.improvement.ProposalStatus.Adopted) }
                                    .sortedByDescending { it.createdAtEpochMillis }
                                    .map { ProposalRow(it.id, it.kind.label, it.summary, it.expectedEffect, adopted = it.status == com.hereliesaz.geministrator.workflow.improvement.ProposalStatus.Adopted) }
                            },
                            decide = { id, verb ->
                                when (verb) {
                                    ProposalVerb.Adopt -> improvementAdoption.adopt(id)
                                    ProposalVerb.Dismiss -> improvementAdoption.dismiss(id)
                                    ProposalVerb.Revert -> improvementAdoption.revert(id)
                                    ProposalVerb.Use -> improvementAdoption.select(id)
                                }.keeperWords()
                            },
                            hives = {
                                libraryHost.entries().filter { it.origin == WorkflowLibraryOrigin.Authored }
                                    .map { HiveChoice(it.definition.id.value, it.definition.name, it.definition.description.orEmpty()) }
                            },
                            adoptInto = { id, hiveId ->
                                improvementAdoption.adoptHabit(id, hiveId) { offer ->
                                    layer.proposeHabitTask(offer.sourceRef.orEmpty(), offer.target, MemoryHabitsPanelLogic.taskIdFor(offer.target))
                                }.keeperWords()
                            },
                        )) },
                        telemetry = TelemetryActions(com.hereliesaz.geministrator.telemetry.WorkflowTraceExport.durable.store),
                        agents = if (onConnectFreeProvider != null && onSaveProviderKey != null) AgentsActions(onConnectFreeProvider, onSaveProviderKey, onDisconnectProvider, forgetSecrets = { id -> mcpHost?.secrets?.forgetServer(id) }) else null,
                        chat = com.hereliesaz.geministrator.chat.LocalChatBotHost.current != null,
                        entire = entire?.let { EntireActions(it) },
                        localAgents = com.hereliesaz.geministrator.providers.cli.LocalCliAgentHost.current != null,
                        // The log and its saved copy are the app's own: every platform has the setting.
                        log = true,
                        licences = true,
                        setup = projectFileService?.let { files ->
                            runtime?.let { activeRuntime ->
                                SetupActions(
                                    exportProject = {
                                        try {
                                            saveProjectExport(files, activeRuntime.exportCurrentProjectFile())
                                        } catch (failure: CancellationException) {
                                            throw failure
                                        } catch (failure: Exception) {
                                            appLog("Setup", "Project export failed: ${failure::class.simpleName}".take(300))
                                            getString(Res.string.app_setup_not_exported)
                                        }
                                    },
                                    readProject = {
                                        try {
                                            readProjectFile(files) { content -> withContext(kotlinx.coroutines.Dispatchers.Default) { activeRuntime.previewProjectFile(content) } }
                                        } catch (failure: CancellationException) {
                                            throw failure
                                        } catch (failure: Exception) {
                                            appLog("Setup", "Opening a project file failed: ${failure::class.simpleName}".take(300))
                                            ProjectFileRead(message = getString(Res.string.app_setup_not_imported))
                                        }
                                    },
                                    importProject = { file, choice ->
                                        try {
                                            // Once writing starts it finishes, as for a setup file.
                                            withContext(NonCancellable) { activeRuntime.importProjectFile(file.encoded, choice) }
                                            getString(Res.string.project_import_done, file.projectName)
                                        } catch (failure: CancellationException) {
                                            throw failure
                                        } catch (failure: Exception) {
                                            appLog("Setup", "Project import failed: ${failure::class.simpleName}".take(300))
                                            getString(Res.string.app_setup_not_imported)
                                        }
                                    },
                                    export = { passphrase ->
                                        try {
                                            val sealed = exportSetupFile(activeRuntime.persistence, setupSecretStore, crashReportingSetting?.enabled, passphrase)
                                            files.saveSetupFileAs("The Aive setup$SETUP_FILE_EXTENSION", sealed)?.let { getString(Res.string.app_setup_saved_to, it.displayName) } ?: getString(Res.string.app_setup_nothing_saved)
                                        } catch (failure: CancellationException) {
                                            throw failure
                                        } catch (failure: Exception) {
                                            appLog("Setup", "Export failed: ${failure::class.simpleName}".take(300))
                                            getString(Res.string.app_setup_not_exported)
                                        }
                                    },
                                    import = { passphrase ->
                                        try {
                                            val read = files.chooseAndReadSetupFile()
                                            if (read == null) SetupImportResult(getString(Res.string.app_setup_nothing_chosen))
                                            else {
                                                // Opened and checked first, nothing written: a file that would move memory work to a hosted source waits for the keeper's yes.
                                                val decoded = decodeSetupFile(read.content, passphrase)
                                                val hosted = hostedMemoryStagesOf(decoded, memoryLayer)
                                                // Once writing starts it finishes: closing Settings must not leave half a setup brought in.
                                                val applyNow: suspend () -> SetupImportResult = { withContext(NonCancellable) {
                                                    try {
                                                        val summary = applyDecodedSetupFile(activeRuntime.persistence, setupSecretStore, decoded, memoryLayer)
                                                        SetupImportResult(setupSummaryWords(summary), summary.held)
                                                    } catch (failure: CancellationException) {
                                                        throw failure
                                                    } catch (failure: SetupFileException) {
                                                        SetupImportResult(setupFailureWords(failure.failure))
                                                    } catch (failure: Exception) {
                                                        appLog("Setup", "Import failed: ${failure::class.simpleName}".take(300))
                                                        SetupImportResult(getString(Res.string.app_setup_not_imported))
                                                    }
                                                } }
                                                if (hosted.isEmpty()) applyNow()
                                                else SetupImportResult("", hostedMemory = PendingHostedMemory(hosted.map { getString(stageLabelResource(it)) }, applyNow))
                                            }
                                        } catch (failure: CancellationException) {
                                            throw failure
                                        } catch (failure: SetupFileException) {
                                            SetupImportResult(setupFailureWords(failure.failure))
                                        } catch (failure: Exception) {
                                            appLog("Setup", "Import failed: ${failure::class.simpleName}".take(300))
                                            SetupImportResult(getString(Res.string.app_setup_not_imported))
                                        }
                                    },
                                )
                            }
                        },
                        artifacts = ArtifactFolderHost.service?.let { folders ->
                            val open = when (val state = runtimeState) {
                                is ApplicationRuntimeState.NoRun -> state.project
                                is ApplicationRuntimeState.Live -> state.presentation.project
                                else -> null
                            }
                            runtime?.let { active ->
                                open?.let { project -> ArtifactsActions(folders, project.id.value, project.name) { ArtifactSaver.saveAll(project.id, active.persistence) } }
                            }
                        },
                        schedules = runtime?.let { activeRuntime ->
                            SchedulesActions(
                                scheduleStore,
                                hives = { startableHives(activeRuntime).map { HiveChoice(it.id.value, it.name, it.description.orEmpty()) } },
                                vet = { id -> vetScheduledHive(activeRuntime, id) },
                                addCodingSuite = { libraryHost.installCodingSuite(scheduleStore, currentEpochMillis()) },
                                webCall = webCall,
                                mailAvailable = mcpHost != null,
                            )
                        },
                        store = azphaltStoreService?.let {
                            StoreActions(
                                it, pendingImport = azphaltPackageImportRequest, importHandled = onAzphaltPackageImportHandled,
                                startHive = { hiveId, filledIn ->
                                    val hive = workflowPersistence.definitions.get(com.hereliesaz.geministrator.domain.WorkflowDefinitionId(hiveId))
                                    // One start at a time: a second would be dropped without a word (runLaunch).
                                    if (hive == null || launching) false else {
                                        libraryHost.run(hive, filledIn?.let { "${hive.name}\n\n$it" })
                                        true
                                    }
                                },
                            )
                        },
                        device = DeviceActions(
                            localPlannerSetting, localOrchestrationSpecialistSetting, onDeviceSmallTaskSetting,
                            a2aServerSetting, remoteAccessSetting, crashReportingSetting, platformLimits,
                            motion = true,
                            textSize = true,
                            localCrashLog = localCrashLogSetting,
                            share = maintainerShare,
                            controlApi = controlApiSetting,
                            training = runtime?.let { com.hereliesaz.geministrator.workflow.refinement.LadderDatasetBridge.capture }
                                ?.let { capture -> projectFileService?.let { TrainingExamplesActions(capture, it::saveTrainingExamplesAs) } },
                        ),
                        repositories = onSaveRepositoryCredential?.let {
                            RepositoryActions(
                                availableRepositorySources, connectedRepositoryServiceIds, it, onDisconnectRepositoryService, githubLogin, githubToken,
                                google = google?.let { signIn -> GoogleActions(signIn, googleCredential?.takeIf(String::isNotBlank), onKeepGoogleCredential) },
                            )
                        }?.takeIf { it.services.isNotEmpty() || it.google != null },
                        // A build that cannot have a pool still says why, in a line; one that has no word on it offers nothing.
                        compute = ComputeActions(
                            distributedComputeState, platformLimits.compute, onSaveDistributedCompute,
                            onDisconnectDistributedCompute, onRevokeComputeNode,
                        ).takeIf { distributedComputeAvailable || platformLimits.compute != null },
                    ).takeIf { it.sections.isNotEmpty() },
                )
            }
        }
    }
}

private fun Throwable.toRuntimeFailureState(fallback: String): ApplicationRuntimeState.ResumeFailed {
    val message = message?.takeIf(String::isNotBlank)
        ?: this::class.simpleName.orEmpty().ifBlank { fallback }
    // Damaged data is told apart so the world can offer to start fresh; any other failure only offers to try again.
    return ApplicationRuntimeState.ResumeFailed(message, isCorrupted = ApplicationRuntime.classifyRuntimeFailure(this) is ApplicationRuntimeFailure.Corrupted)
}

@Composable
private fun GeministratorTheme(content: @Composable () -> Unit) {
    LoadAzphaltFonts()
    // h2g2's motion (the containment nest, stack entrances) reads conveyance's reduced-motion
    // local and H2g2Motion's scale; both follow AzphaltMotion, the one switch the keeper sees.
    // The device's own conditions steer the resource-heavy options (docs/architecture/ADAPTIVE_RESOURCES.md).
    LaunchedEffect(Unit) { DeviceResources.poll() }
    val motionScale = AzphaltMotion.motionScale
    val reduce = AzphaltMotion.reduceMotion
    LaunchedEffect(motionScale) { com.hereliesaz.conveyance.h2g2.H2g2Motion.updateDurationScale(motionScale) }
    // The library's own pieces (status colours, the job progress bar) read the page ground from here. H2g2Theme itself is
    // not used: it would roll its own ground and write the system animator scale over the keeper's Reduce motion switch.
    val h2g2Ground = com.hereliesaz.conveyance.h2g2.grounds.firstOrNull { it.name == Azphalt.currentGround.name }
        ?: com.hereliesaz.conveyance.h2g2.grounds.first()
    CompositionLocalProvider(
        com.hereliesaz.conveyance.compose.LocalReducedMotion provides reduce,
        com.hereliesaz.conveyance.h2g2.LocalH2g2Ground provides h2g2Ground,
    ) {
        MaterialTheme(
            colorScheme = GeministratorColors,
            typography = GeministratorTypography,
            shapes = squareShapes(),
        ) {
            // HG2Gui has no press, hover or focus state: the capsule's own motion is the feedback, so no ripple under any control.
            // The keeper's overall text size: the platform's font scale times theirs, for every sp below; dp layout does not move.
            val density = androidx.compose.ui.platform.LocalDensity.current
            val scaled = remember(density, TextScale.percent) {
                androidx.compose.ui.unit.Density(density.density, TextScaleSteps.fontScale(density.fontScale, TextScale.percent))
            }
            CompositionLocalProvider(
                androidx.compose.foundation.LocalIndication provides NoPressIndication,
                androidx.compose.ui.platform.LocalDensity provides scaled,
                content = content,
            )
        }
    }
}




/** A reviewed plan waiting for the keeper, and the answer that lets the launch go on (true) or end (false). */
private class PendingPlanDecision(
    val decision: com.hereliesaz.geministrator.orchestration.PlanDecision,
    val answer: kotlinx.coroutines.CompletableDeferred<Boolean>,
)

/** How long the field stays on screen after the keeper starts a reviewed plan, so the first step's egg is seen to hatch. */
private const val HATCH_HOLD_MILLIS = 1_400L

/** What a host with nobody to take launches from passes to [App]: a queue that stays empty. */
private val NoExternalLaunches: StateFlow<List<ExternalWorkflowLaunchRequest>> = MutableStateFlow(emptyList())

/** An [androidx.compose.foundation.Indication] that draws nothing (HG2Gui: no press, hover or focus state). */
private object NoPressIndication : androidx.compose.foundation.IndicationNodeFactory {
    override fun create(interactionSource: androidx.compose.foundation.interaction.InteractionSource): androidx.compose.ui.node.DelegatableNode =
        object : androidx.compose.ui.Modifier.Node(), androidx.compose.ui.node.DrawModifierNode {
            override fun androidx.compose.ui.graphics.drawscope.ContentDrawScope.draw() = drawContent()
        }

    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = -1
}

private const val TUTORIAL_OFFERED_KEY = "aive.tutorial.offered.v1"

/** The goal a first-run "show me" feeds the swarm; [com.hereliesaz.geministrator.intro.TutorialRouter] reads it as asking to be taught the whole app. */
internal const val TUTORIAL_GOAL = "Show me how to use this app"

/** Writes a failed result to the app log, with the kind of failure and its message (bounded), and passes the result on unchanged. */
private fun <T> Result<T>.logFailure(tag: String, what: String): Result<T> = onFailure {
    // Leaving the composition cancels the coroutine; that is not a failure to log or show, so it propagates.
    if (it is CancellationException) throw it
    appLog(tag, "$what: ${it::class.simpleName}: ${it.message}".take(300))
}

/** Material's own surfaces (menus, sheets, dialogs) with no corner: every default shape with its corner size zeroed. */
private fun squareShapes(): androidx.compose.material3.Shapes {
    val of = androidx.compose.material3.Shapes()
    val square = androidx.compose.foundation.shape.ZeroCornerSize
    return androidx.compose.material3.Shapes(
        extraSmall = of.extraSmall.copy(square), small = of.small.copy(square), medium = of.medium.copy(square),
        large = of.large.copy(square), extraLarge = of.extraLarge.copy(square),
    )
}
