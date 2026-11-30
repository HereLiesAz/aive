package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.hive_show_timeline
import com.hereliesaz.geministrator.resources.first_hive_teach_seed
import com.hereliesaz.geministrator.resources.queen_away_notice_label
import com.hereliesaz.geministrator.resources.queen_say_missing_queen_away
import com.hereliesaz.geministrator.resources.hive_more_editing
import com.hereliesaz.geministrator.resources.hive_cap_edit
import com.hereliesaz.geministrator.resources.hive_cap_share
import com.hereliesaz.geministrator.resources.hive_cap_story
import com.hereliesaz.geministrator.resources.hive_cap_overview
import com.hereliesaz.geministrator.resources.hive_cap_stop
import com.hereliesaz.geministrator.resources.hive_cap_rest
import com.hereliesaz.geministrator.resources.hive_cap_wake
import com.hereliesaz.geministrator.resources.hive_show_hive
import com.hereliesaz.geministrator.resources.hive_stop_cancel
import com.hereliesaz.geministrator.resources.hive_stop_confirm
import com.hereliesaz.geministrator.resources.hive_stop_run
import com.hereliesaz.geministrator.resources.hive_pause_run
import com.hereliesaz.geministrator.resources.hive_resume_run
import com.hereliesaz.geministrator.resources.hive_stop_text
import com.hereliesaz.geministrator.resources.hive_stop_title
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import androidx.compose.runtime.key
import com.hereliesaz.conveyance.h2g2.menu.MenuNode
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.tour.TourOverlayHost
import com.hereliesaz.geministrator.tour.TourTargetId
import com.hereliesaz.geministrator.tour.tourEscapeKey
import com.hereliesaz.geministrator.tour.tourTarget
import com.hereliesaz.geministrator.log.sessionScope
import com.hereliesaz.geministrator.workflow.SessionActivityFeeds
import com.hereliesaz.geministrator.workflow.ProgressiveDelegationStore
import com.hereliesaz.geministrator.domain.displayName
import com.hereliesaz.geministrator.domain.effectiveExecutor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.azphalt.AzphaltPackageImportRequest
import com.hereliesaz.geministrator.azphalt.AzphaltStoreService
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.workflow.TaskRerunRequest
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.distributed.ComputeDelegationTarget
import com.hereliesaz.geministrator.distributed.DistributedComputeConfiguration
import com.hereliesaz.geministrator.distributed.DistributedComputeUiState
import com.hereliesaz.geministrator.domain.ROLE_COLLECTION_MARKER_ID
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.nav_runtime
import com.hereliesaz.geministrator.resources.nav_runtime_disconnected
import com.hereliesaz.geministrator.resources.nav_runtime_loading
import com.hereliesaz.geministrator.resources.nav_runtime_no_project
import com.hereliesaz.geministrator.resources.nav_runtime_no_run
import com.hereliesaz.geministrator.resources.nav_runtime_resume_failed
import com.hereliesaz.geministrator.resources.places_hives
import com.hereliesaz.geministrator.resources.timeline_view_log
import com.hereliesaz.geministrator.resources.timeline_view_memory
import com.hereliesaz.geministrator.resources.timeline_view_events
import com.hereliesaz.geministrator.resources.timeline_view_waterfall
import com.hereliesaz.geministrator.resources.keeper_room
import com.hereliesaz.geministrator.resources.keeper_compute
import com.hereliesaz.geministrator.resources.rail_inbox
import com.hereliesaz.geministrator.resources.rail_roster
import com.hereliesaz.geministrator.resources.rail_stable
import com.hereliesaz.geministrator.resources.rail_store
import com.hereliesaz.geministrator.resources.place_overview
import com.hereliesaz.geministrator.resources.place_swarm_library
import com.hereliesaz.geministrator.resources.place_memory_swarm
import com.hereliesaz.geministrator.resources.crumb_goal
import com.hereliesaz.geministrator.resources.crumb_hive
import com.hereliesaz.geministrator.resources.nav_the_aive
import com.russhwolf.settings.Settings
import org.jetbrains.compose.resources.stringResource

/** The place's name as the keeper reads it, from the string resources (the enum's own `label` is only an English fallback). */
@Composable
internal fun ControlRoomDestination.displayLabel(): String {
    val plain = stringResource(
    when (this) {
        ControlRoomDestination.Overview -> Res.string.place_overview
        ControlRoomDestination.Workflows -> Res.string.place_swarm_library
        ControlRoomDestination.Company -> Res.string.rail_roster
        ControlRoomDestination.Stable -> Res.string.rail_stable
        ControlRoomDestination.Inbox -> Res.string.rail_inbox
        ControlRoomDestination.Compute -> Res.string.keeper_compute
        ControlRoomDestination.Memory -> Res.string.place_memory_swarm
        ControlRoomDestination.AddOns -> Res.string.rail_store
        ControlRoomDestination.Settings -> Res.string.keeper_room
    },
    )
    return if (this == ControlRoomDestination.Workflows) engineeringName(plain, ENGINEERING_SWARM, EngineeringNames.show) else plain
}

internal object ControlRoomBreakpoints {
    /** The width from which a phone, or any device that is not desktop-class, shows the wide layouts. */
    val PhoneWide: Dp = 820.dp

    /** The width from which a desktop-class device (desktop, Android desktop mode, a browser with a mouse) shows them. */
    val DesktopWide: Dp = 600.dp

    /** The width from which this device shows the wide layouts: lower on a desktop-class device, so a small desktop window still gets them. */
    val Wide: Dp = if (isDesktopClassDevice()) DesktopWide else PhoneWide
}

enum class ControlRoomDestination(val label: String) {
    Overview("Overview"),
    Workflows("Swarm library"),
    Company("Breeds"),
    Stable("Nursery"),
    Inbox("Messages"),
    Compute("Compute"),
    Memory("Memory swarm"),
    AddOns("SHOP"),
    Settings("Keeper's room"),
    ;

    /** The place this destination belongs to: the hive, or the Keeper's room. */
    val navigationItem: ControlRoomDestination
        get() = when {
            this in OverviewSections || this in RetiredSections -> Overview
            this in KeeperParts -> Settings
            else -> this
        }

    companion object {
        /**
         * The hive's own places, in the row across its top (docs/Keepers-Room.md). There is no other
         * navigation: the breadcrumb leads back up, the header opens the Inbox and the Keeper's room.
         */
        // Memory is a swarm of its own, running beside every run: it lives in the hive, not the Keeper's room.
        // The Store is also the district's edge. The Swarm keeps adding, arranging and resetting roles;
        // one role's mind is changed in its creature's panel.
        // The Stable holds the keeper's creatures (StableSection); the district shows it too.
        val OverviewSections: List<ControlRoomDestination> = listOf(Company, Stable, Memory, AddOns)

        /**
         * Reachable, but not in the hive's row (docs/Keepers-Room.md, stage 3): Workflows opens from a
         * hive's More editing; the Inbox is the Hall Monitor's pause. Runs became the hive's combs and
         * Artifacts each creature's Work.
         */
        val RetiredSections: Set<ControlRoomDestination> = setOf(Workflows, Inbox)

        /** Parts of the Keeper's room ([Settings]) that once had their own place (docs/Keepers-Room.md). */
        val KeeperParts: Set<ControlRoomDestination> = setOf(Compute)

        /** Destinations shown in navigation; [Compute] only where the build offers distributed compute. */
        fun available(distributedComputeAvailable: Boolean): List<ControlRoomDestination> =
            entries.filter { distributedComputeAvailable || it != Compute }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControlRoom(
    destination: ControlRoomDestination,
    onDestinationSelected: (ControlRoomDestination) -> Unit,
    destinations: List<ControlRoomDestination> = ControlRoomDestination.entries,
    selectedTaskId: String?,
    onTaskSelected: (String) -> Unit,
    onLaunchWorkflow: (String, String, RepositoryRef?, List<WorkflowRunId>, Boolean) -> Unit,
    onLoadLaunchableRuns: suspend () -> List<LaunchableRun> = { emptyList() },
    onApproveTask: (String) -> Unit,
    onRejectPlan: (String) -> Unit,
    onResolveEscalation: (String, Boolean) -> Unit,
    /** The keeper's review of a frozen swarm (Messages): the decision on the recommendations, or resuming. */
    onNannyReview: (HallMonitorReviewStep, Boolean) -> Unit = { _, _ -> },
    /** Starts an isolated practice run of one of the Nanny's solutions: finding id, solution index. */
    onNannyTestSolution: (String, Int) -> Unit = { _, _ -> },
    /** The keeper accepts (true) or dismisses (false) one of the queen's suggestions, by its ledger id. */
    onQueenSuggestion: (String, Boolean) -> Unit = { _, _ -> },
    onQueenTakeover: (String, Boolean) -> Unit = { _, _ -> },
    onLiftSpendStop: () -> Unit = {},
    /** Stops the active run: every unfinished creature and provider session. */
    onStopRun: (WorkflowRunId) -> Unit = {},
    onPauseRun: (Boolean) -> Unit = {},
    onMessageAgent: suspend (String, String) -> String? = { _, _ -> "Messaging is unavailable" },
    /** Runs a finished run again from one of its creatures; returns why it could not, or null. */
    onRerunFromTask: suspend (WorkflowRunId, TaskRerunRequest) -> String? = { _, _ -> "Running again is unavailable" },
    /** Rewinds the live run to a creature in place; null on success, else why not. */
    onRewindTask: suspend (String) -> String? = { "Rewinding is unavailable" },
    /** Answers a creature's question to the keeper: task id, question key, answer; null on success. */
    onAnswerKeeperQuestion: suspend (String, String, String) -> String? = { _, _, _ -> "Messaging is unavailable" },
    onRecoverFromCorruption: () -> Unit,
    onRetryRuntime: () -> Unit = {},
    onCheckProviderHealth: suspend () -> Map<String, String> = { emptyMap() },
    onClearWorkflowData: () -> Unit = {},
    onExportJson: suspend () -> String? = { null },
    onImportJson: (String) -> Unit = {},
    projectFileService: ProjectFileService? = null,
    roleSurfaceFilePicker: RoleSurfaceFilePicker? = null,
    onExportCurrentProjectFile: suspend () -> IveProjectExport? = { null },
    onImportProjectFile: suspend (String) -> String? = { null },
    setupFileActions: SetupFileActions? = null,
    onLoadRunHistory: suspend () -> List<Pair<Project, List<WorkflowRun>>> = { emptyList() },
    onSwitchRun: (String) -> Unit = {},
    onLoadRunTimeline: suspend () -> List<WorkflowEvent> = { emptyList() },
    onLoadEchoHistory: suspend (WorkflowRun) -> Map<RoleDefinitionId, Int> = { emptyMap() },
    onLoadMemoryAuthors: suspend (WorkflowRun) -> Map<String, Set<RoleDefinitionId>> = { emptyMap() },
    onLoadTrophicHistory: suspend (WorkflowRun) -> Map<RoleDefinitionId, Int> = { emptyMap() },
    onLoadOperationalProfiles: suspend (WorkflowRun) -> Map<RoleDefinitionId, RoleProfile> = { emptyMap() },
    onLoadLogIntegrity: suspend () -> com.hereliesaz.geministrator.events.ChainStatus = { com.hereliesaz.geministrator.events.ChainStatus.NoChain },
    onLoadWorkflowDefinitions: suspend () -> List<WorkflowDefinition> = { emptyList() },
    onExportDiagnosticBundle: suspend () -> String? = { null },
    onValidateWorkflow: () -> List<String> = { emptyList() },
    onSaveRoleCollection: (List<RoleDefinition>) -> Unit = {},
    /** The same save, awaited: returns once the roles are saved and throws if they could not be. The Improvement screen records an adoption only after it. */
    onSaveRoleCollectionNow: (suspend (List<RoleDefinition>) -> Unit)? = null,
    onResetRoleCollection: () -> Unit = {},
    onAssignWorkflowCompute: (WorkflowDefinitionId, ComputeDelegationTarget) -> Unit = { _, _ -> },
    onAssignRoleCompute: (WorkflowDefinitionId, RoleDefinitionId, ComputeDelegationTarget) -> Unit = { _, _, _ -> },
    onAssignTaskCompute: (WorkflowDefinitionId, TaskDefinitionId, ComputeDelegationTarget) -> Unit = { _, _, _ -> },
    onSearchRepositories: suspend (RepositorySource, String) -> List<RepositorySuggestion> = { _, _ -> emptyList() },
    availableRepositorySources: Set<RepositorySource> = setOf(RepositorySource.GitHub, RepositorySource.GitLab),
    onPickLocalRepository: (suspend () -> String?)? = null,
    connectedRepositoryServiceIds: Set<String> = emptySet(),
    onConfigureRepositoryService: (String) -> Unit = {},
    onDisconnectRepositoryService: (String) -> Unit = {},
    onReconfigureProvider: (String) -> Unit = {},
    onDisconnectProvider: (String) -> Unit = {},
    distributedComputeState: DistributedComputeUiState = DistributedComputeUiState(),
    onSaveDistributedCompute: (DistributedComputeConfiguration, String?) -> Unit = { _, _ -> },
    onDisconnectDistributedCompute: () -> Unit = {},
    onRevokeComputeNode: (String) -> Unit = {},
    crashReportingSetting: CrashReportingSetting? = null,
    remoteAccessSetting: RemoteAccessSetting? = null,
    platformLimits: PlatformLimits = PlatformLimits(),
    a2aServerSetting: A2aServerSetting? = null,
    localPlannerSetting: LocalPlannerSetting? = null,
    localOrchestrationSpecialistSetting: LocalOrchestrationSpecialistSetting? = null,
    onDeviceSmallTaskSetting: OnDeviceSmallTaskSetting? = null,
    memoryLayer: com.hereliesaz.geministrator.memory.MemoryLayerController? = null,
    /** The keeper's approval habits; null hides the Delegations part and never offers delegation. */
    delegations: ProgressiveDelegationStore? = null,
    azphaltStoreService: AzphaltStoreService? = null,
    azphaltPackageImportRequest: AzphaltPackageImportRequest? = null,
    onAzphaltPackageImportHandled: (Long) -> Unit = {},
    compact: Boolean,
    contentPadding: PaddingValues,
    runtimeState: ApplicationRuntimeState,
    connectedProviderIds: Set<String> = emptySet(),
    /** Where the connected agents can work; feeding a hive is gated on it. */
    providerReach: ProviderReach = ProviderReach.Unknown,
    onConnectFreeProvider: (String) -> Unit = onReconfigureProvider,
    /** Why the last launch did not start, shown beside Feed it; null when it did. */
    launchError: String? = null,
    onDismissLaunchError: () -> Unit = {},
) {
    val ground = Azphalt.currentGround
    val liveWorkflow = (runtimeState as? ApplicationRuntimeState.Live)?.presentation
    val journalRun = liveWorkflow?.run
    val loadJournal by rememberUpdatedState(onLoadRunTimeline)
    // Refresh on a bounded cadence rather than on every render or progress tick.
    // Run/session matching prevents stale evidence leaking between hives.
    val journalEvents by produceState<List<WorkflowEvent>>(emptyList(), journalRun?.id, journalRun?.status) {
        value = emptyList()
        val observed = journalRun ?: return@produceState
        do {
            value = try {
                // The usage the run recorded and the tasks it finished: all the spatial hive and the traits read from the journal.
                loadJournal().filter {
                    (it as? ProviderUsageRecorded)?.workflowRunId == observed.id ||
                        (it as? com.hereliesaz.geministrator.events.TaskCompleted)?.workflowRunId == observed.id
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyList()
            }
            if (observed.status in setOf(
                com.hereliesaz.geministrator.domain.WorkflowRunStatus.Completed,
                com.hereliesaz.geministrator.domain.WorkflowRunStatus.Failed,
                com.hereliesaz.geministrator.domain.WorkflowRunStatus.Cancelled,
            )) break
            delay(2_000)
        } while (true)
    }
    val modelReports = remember(journalEvents) { journalEvents.filterIsInstance<ProviderUsageRecorded>() }
    // Historical balances are loaded once per shown run, never on every progress tick or GPU frame.
    val loadHistory by rememberUpdatedState(onLoadEchoHistory)
    val echoBaseline by produceState<Pair<WorkflowRunId, Map<RoleDefinitionId, Int>>?>(null, journalRun?.id) {
        value = null
        val observed = journalRun ?: return@produceState
        try {
            value = observed.id to loadHistory(observed)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Incomplete history must not masquerade as a zero balance.
        }
    }
    val loadTrophic by rememberUpdatedState(onLoadTrophicHistory)
    val trophicBaseline by produceState<Pair<WorkflowRunId, Map<RoleDefinitionId, Int>>?>(null, journalRun?.id) {
        value = null
        val observed = journalRun ?: return@produceState
        try {
            value = observed.id to loadTrophic(observed)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Incomplete history must not masquerade as a full reserve.
        }
    }
    val loadProfiles by rememberUpdatedState(onLoadOperationalProfiles)
    val profileBaseline by produceState<Pair<WorkflowRunId, Map<RoleDefinitionId, RoleProfile>>?>(null, journalRun?.id) {
        value = null
        val observed = journalRun ?: return@produceState
        try {
            value = observed.id to loadProfiles(observed)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Incomplete history must not masquerade as no evidence.
        }
    }
    // Only a settled run adds to the baseline, so a live task's transient retry is never counted.
    val traitsByRole = remember(journalRun, modelReports, profileBaseline) {
        val observed = journalRun
        val baseline = profileBaseline
        if (observed != null && baseline?.first == observed.id) {
            val settled = observed.status in setOf(
                com.hereliesaz.geministrator.domain.WorkflowRunStatus.Completed,
                com.hereliesaz.geministrator.domain.WorkflowRunStatus.Failed,
                com.hereliesaz.geministrator.domain.WorkflowRunStatus.Cancelled,
            )
            val history = OperationalHistory(profiles = baseline.second)
            operationalTraits((if (settled) history.advance(observed, modelReports) else history).profiles)
        } else emptyMap()
    }
    val cumulativeTrophic = remember(journalRun, modelReports, trophicBaseline) {
        val observed = journalRun
        val baseline = trophicBaseline
        if (observed != null && baseline?.first == observed.id) {
            TrophicHistory(balances = baseline.second).advance(observed, modelReports).balances
        } else emptyMap()
    }
    val loadAuthors by rememberUpdatedState(onLoadMemoryAuthors)
    // Memory banked mid-run can be read by a later task, so the authors are read again as the journal grows.
    val memoryAuthors by produceState<Map<String, Set<RoleDefinitionId>>>(emptyMap(), journalRun?.id, modelReports.size) {
        val observed = journalRun
        value = if (observed == null) emptyMap() else try {
            loadAuthors(observed)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            emptyMap() // Unknown authorship is not "written by itself".
        }
    }
    val cumulativeEcho = remember(journalRun, modelReports, echoBaseline, memoryAuthors) {
        val observed = journalRun
        val baseline = echoBaseline
        if (observed != null && baseline?.first == observed.id) {
            EchoHistory(balances = baseline.second).advance(observed, modelReports, memoryAuthors).balances
        } else emptyMap()
    }
    // The tour waits on what the swarm does as well as on taps: each publish of the live run is read against the last one
    // (tour/RunSignals.kt) and what changed is handed to the layer, only while a tour is showing.
    val seenByTour = remember { RunSeenByTour() }
    LaunchedEffect(liveWorkflow?.run, liveWorkflow?.queen?.size, liveWorkflow?.queen?.let { com.hereliesaz.geministrator.tour.disputeLines(it) }) {
        val live = liveWorkflow ?: return@LaunchedEffect
        val tour = com.hereliesaz.geministrator.tour.TourController
        val before = seenByTour.run?.takeIf { it.id == live.run.id }
        val queenBefore = if (before != null) seenByTour.queenLines else 0
        val queenNow = live.queen.size
        val disputesBefore = if (before != null) seenByTour.disputeLines else 0
        val disputesNow = com.hereliesaz.geministrator.tour.disputeLines(live.queen)
        seenByTour.run = live.run
        seenByTour.queenLines = queenNow
        seenByTour.disputeLines = disputesNow
        if (tour.state == null) {
            tour.hive = emptyList()
            return@LaunchedEffect
        }
        val lines = com.hereliesaz.geministrator.tour.creatureLines(live.definition, live.run, live.roles)
        com.hereliesaz.geministrator.tour.CreatureSpots.focus =
            com.hereliesaz.geministrator.tour.spotlightFor(tour.hive, lines, com.hereliesaz.geministrator.tour.CreatureSpots.focus)
        tour.hive = lines
        com.hereliesaz.geministrator.tour.runSignals(live.definition, before, live.run, queenBefore, queenNow, disputesBefore, disputesNow)
            .forEach { tour.dispatch(com.hereliesaz.geministrator.tour.TourAction.Observed(com.hereliesaz.geministrator.tour.TourEvent.Run(it))) }
    }
    // Semantic zoom (docs/Swarm-OS.md): the district is all the way out; a neighbourhood is one workflow.
    // Held here so the breadcrumb, Back and the hive agree on where the keeper is.
    val district = rememberDurableBooleanState("overview.zoom.district")
    var directoryScope by remember { mutableStateOf<HiveDirectoryScope?>(null) }
    // A hive that never ran opens at rest (its id here); a hive that ran opens on its latest swarm.
    val restingHive = rememberDurableStringState("overview.resting-hive")
    val restingDefinition by produceState<WorkflowDefinition?>(null, restingHive.value) {
        val id = restingHive.value.takeIf(String::isNotBlank)
        val loaded = id?.let { runCatching { onLoadWorkflowDefinitions() }.getOrNull() }
        value = id?.let { want -> loaded?.firstOrNull { it.id.value == want } }
        // A wipe, import or recovery can replace every stored hive while one is remembered at rest: forget it
        // so the shell is not stuck on a hive that no longer exists.
        if (restingHiveAfterLoad(restingHive.value, loaded).isEmpty() && restingHive.value.isNotBlank()) {
            restingHive.value = ""
            district.value = true
        }
    }
    // The Keeper's room's open part, held here so the breadcrumb can name it.
    val keeperSectionName = rememberDurableStringState("keeper.section", KeeperSection.Connections.name)
    val keeperOpen = rememberDurableBooleanState("keeper.open")
    // Every link to Connections, from the creature's panel or anywhere else, goes through the one
    // openConnectionsPlace: Connections itself, not whichever Keeper's room section was left open last.
    val openConnectionsAt: (String?) -> Unit = { address ->
        openConnectionsPlace(keeperSectionName, keeperOpen, address, onDestinationSelected)
    }
    val openConnections: () -> Unit = { openConnectionsAt(null) }
    // The hive on screen: a resting hive when one is open (it shows even while another run is live),
    // else the live run's. The breadcrumb and the panel follow what is shown.
    val restingShown = restingHive.value.isNotBlank()
    val shownProject = when {
        restingShown -> null
        liveWorkflow != null -> liveWorkflow.project
        runtimeState is ApplicationRuntimeState.NoRun -> runtimeState.project
        else -> null
    }
    val shownLocation = shownProject?.let { hiveDirectoryLocation(it, liveWorkflow?.run?.repositorySnapshot ?: it.repository) }
    LaunchedEffect(district.value) { if (!district.value) directoryScope = null }
    // The hive's Timeline, held here so a creature's "Open its trace" can open it.
    val showTimeline = rememberDurableBooleanState("overview.timeline")
    // A creature whose panel was set aside for its trace: still selected on the Timeline, its panel
    // closed. Selecting another creature (or none) forgets it; tapping it again reopens its panel.
    var panelSetAside by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(selectedTaskId) { panelSetAside = setAsideAfterSelection(selectedTaskId, panelSetAside) }
    // Edit's card flip (CardFlip.kt), shared with the terrarium that turns the creatures and with the sheet (or
    // docked panel) that shows the flipped card's detail. A flip selects its creature and brings its panel
    // back; turning it back sets the panel aside, as closing it does.
    val flipHost = remember { CardFlipHost() }
    val flippedId = flipHost.state.flippedId
    var lastFlipped by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(flippedId) {
        val previous = lastFlipped
        lastFlipped = flippedId
        if (flippedId != null) {
            if (panelSetAside == flippedId) panelSetAside = null
            if (selectedTaskId != flippedId) onTaskSelected(flippedId)
        } else if (previous != null && flipHost.editing) {
            panelSetAside = previous
        }
    }
    val selectCreature: (String) -> Unit = { id ->
        if (reopensSetAsidePanel(id, panelSetAside)) {
            panelSetAside = null
        } else {
            onTaskSelected(id)
        }
    }
    // A link to a creature opens it and never closes it: a tap on one that is already open does
    // nothing, and a creature whose panel was set aside gets that panel back.
    val openCreature: (String) -> Unit = { id ->
        when (creatureOpenAction(id, selectedTaskId, panelSetAside)) {
            CreatureOpenAction.ReopenPanel -> panelSetAside = null
            CreatureOpenAction.Select -> onTaskSelected(id)
            CreatureOpenAction.KeepOpen -> Unit
        }
    }
    // Closing the panel (sheet dismissed, dock's close, Back) only sets it aside: the creature stays
    // selected, so the field keeps the zoom level it showed and its other levels stay one step away.
    // Tapping the creature again reopens it; tapping bare ground or another creature lets it go.
    val closePanel: (String) -> Unit = { id ->
        panelSetAside = id
        flipHost.send(CardFlipEvent.Back)
    }
    // Built once and reading the latest callbacks, so providing it never recomposes everything under it.
    val latestOpenConnectionsAt by rememberUpdatedState(openConnectionsAt)
    val latestReconfigureProvider by rememberUpdatedState(onReconfigureProvider)
    val latestDestinationSelected by rememberUpdatedState(onDestinationSelected)
    // The one route to any Destination (Destination.kt); filled in below, once the creature links it needs exist.
    val goHolder = remember { arrayOf<(Destination) -> Unit>({}) }
    val placeLinks = remember {
        PlaceLinks(
            open = { d -> goHolder[0](d) },
            openConnections = { address -> latestOpenConnectionsAt(address) },
            openSource = { id -> latestReconfigureProvider(id) },
            openRole = { roleId -> goHolder[0](Destination.Role(roleId)) },
            openDelegations = {
                openKeeperPartPlace(KeeperSection.Delegations, keeperSectionName, keeperOpen) { latestDestinationSelected(it) }
            },
            openHive = { id -> openHivePlace(id, district, restingHive) { latestDestinationSelected(it) } },
            openKeeperPart = { part ->
                openKeeperPartPlace(part, keeperSectionName, keeperOpen) { latestDestinationSelected(it) }
            },
            openPlace = { place -> latestDestinationSelected(place) },
            openSwarmEditor = { goHolder[0](Destination.SwarmEditor) },
        )
    }
    val inspectorVisible = selectedTaskId != null &&
        selectedTaskId != panelSetAside &&
        liveWorkflow != null &&
        !restingShown &&
        destination == ControlRoomDestination.Overview &&
        !district.value
    // Out to the district: the creature panel belongs to a hive, so it closes on the way.
    val openDirectory: (HiveDirectoryScope?) -> Unit = { scope ->
        if (inspectorVisible) selectedTaskId?.let(onTaskSelected)
        directoryScope = scope
        district.value = true
        onDestinationSelected(ControlRoomDestination.Overview)
    }
    val zoomOut = { openDirectory(null) }
    // The creature panel's tab (Needs, Work, Mind). A creature opens on Needs when it waits on you,
    // else on Work; the tab survives a restart while the same creature stays open.
    var creatureTabName by rememberDurableStringState("creature.panel.tab", CreatureTab.Work.name)
    var creatureTabTask by rememberDurableStringState("creature.panel.task")
    val creatureTab = CreatureTab.entries.firstOrNull { it.name == creatureTabName } ?: CreatureTab.Work
    LaunchedEffect(selectedTaskId) {
        // Deselecting forgets the remembered creature, so reselecting it picks its opening tab again.
        if (selectedTaskId == null && creatureTabTask.isNotEmpty()) creatureTabTask = ""
        if (selectedTaskId != null && selectedTaskId != creatureTabTask) {
            creatureTabName = restoredTabOrDefault(
                CreatureTabRestore.taskId,
                CreatureTabRestore.tab,
                selectedTaskId,
                openingTab(liveWorkflow?.run?.taskRuns?.get(TaskDefinitionId(selectedTaskId))).name,
            )
            CreatureTabRestore.taskId = ""
            CreatureTabRestore.tab = ""
            creatureTabTask = selectedTaskId
        }
    }
    // Unread items: decisions creatures wait on, and the Hall Monitor pause. The badge opens the first
    // creature waiting on you, on its Needs (the Inbox retired into it, docs/Keepers-Room.md stage 3);
    // only the Hall Monitor, which speaks for the whole hive, still has a place of its own. An item is
    // read once its creature's panel has been open, so the badge counts what is still unseen.
    val inboxReadLog = remember { InboxReadLog(Settings()) }
    val inboxKeys = remember(runtimeState) { inboxItemKeys(runtimeState) }
    val unreadInbox = unreadInboxCount(inboxKeys, inboxReadLog.read)
    LaunchedEffect(destination, inboxKeys) {
        if (destination == ControlRoomDestination.Inbox) inboxReadLog.markRead(inboxKeys)
    }
    LaunchedEffect(selectedTaskId, inspectorVisible, inboxKeys) {
        val run = liveWorkflow?.run ?: return@LaunchedEffect
        if (inspectorVisible && selectedTaskId != null) inboxReadLog.markRead(inboxItemKeys(run, selectedTaskId))
    }
    // A creature's Needs, where a decision it waits on is made.
    val openCreatureOn: (String, CreatureTab) -> Unit = { id, tab ->
        district.value = false
        if (selectedTaskId != id) onTaskSelected(id)
        // The panel belongs to the live hive: a resting hive left open would hide it.
        restingHive.value = ""
        panelSetAside = null
        creatureTabName = tab.name
        creatureTabTask = id
        // From a flipped card's button: the sheet opens up to the creature's own tabs.
        if (flipHost.editing) flipHost.send(CardFlipEvent.SheetExpanded)
        onDestinationSelected(ControlRoomDestination.Overview)
    }
    // Every Destination, applied: the place it lands on, then the part, role, field or creature it names.
    val go: (Destination) -> Unit = { d ->
        when (d) {
            is Destination.Place -> onDestinationSelected(d.destination)
            is Destination.KeeperPart ->
                openKeeperPartPlace(d.section, keeperSectionName, keeperOpen, onDestinationSelected)
            is Destination.Connections -> openConnectionsAt(d.a2aAddress)
            is Destination.Role -> {
                RosterRequests.roleId = d.roleId
                RosterRequests.field = d.field
                onDestinationSelected(ControlRoomDestination.Company)
            }
            is Destination.Task -> openCreatureOn(d.taskId, d.tab ?: CreatureTab.Work)
            is Destination.Hive -> openHivePlace(d.definitionId, district, restingHive, onDestinationSelected)
            Destination.SwarmEditor -> {
                SwarmEditRequests.pending = true
                showTimeline.value = false
                selectedTaskId?.let { panelSetAside = it }
            }
        }
    }
    goHolder[0] = go
    // A destination the app shell was asked to go to (the MCP consent dialog's server name) is applied here.
    LaunchedEffect(PendingDestination.request) {
        PendingDestination.take()?.let { go(it) }
    }
    // The Inbox lists everything waiting on the keeper, every row leading to where it is resolved; the header's
    // badge and the rail open that list, not the first creature that waits.
    val openInbox = { onDestinationSelected(ControlRoomDestination.Inbox) }
    // Where the spend caps are: Limits on a wide window, This device on a phone.
    val openLimits = { openSpendLimits(compact, keeperSectionName, keeperOpen, onDestinationSelected) }
    val flowchartLinks = FlowchartLinks(
        openInbox = { id -> if (id != null) openCreatureOn(id, CreatureTab.Needs) else openInbox() },
        openLimits = openLimits,
        openCompute = if (ControlRoomDestination.Compute in destinations) {
            { onDestinationSelected(ControlRoomDestination.Compute) }
        } else {
            null
        },
        openConnections = openConnections,
        reconfigureProvider = onReconfigureProvider,
        openCreature = { id, tab -> openCreatureOn(id, tab) },
    )
    // Back ascends from a hive through its repository and owner to the district; the panel and other places
    // handle Back themselves first.
    PlatformBackHandler(
        enabled = destination == ControlRoomDestination.Overview && !district.value && !inspectorVisible &&
            (liveWorkflow != null || restingHive.value.isNotBlank()),
    ) { openDirectory(shownLocation?.let { HiveDirectoryScope.Repository(it) }) }
    PlatformBackHandler(
        enabled = destination == ControlRoomDestination.Overview && district.value && directoryScope != null,
    ) {
        directoryScope = when (val scope = directoryScope) {
            is HiveDirectoryScope.Repository -> scope.location.owner?.let { HiveDirectoryScope.Owner(it) }
            else -> null
        }
    }
    // On a live hive's Timeline, Back returns to the hive itself before it zooms out to the district.
    PlatformBackHandler(
        enabled = destination == ControlRoomDestination.Overview && !district.value && !inspectorVisible &&
            liveWorkflow != null && restingHive.value.isBlank() && showTimeline.value,
    ) { showTimeline.value = false }
    // The Story's views and the Log's sources: one choice, made from the stack under its breadcrumb step.
    val timelineView = rememberDurableStringState(TIMELINE_VIEW_KEY, TIMELINE_WATERFALL)
    val logSourceChoice = rememberDurableStringState(LOG_SOURCE_KEY, com.hereliesaz.geministrator.log.LogSource.Run.name)
    val waterfallLabel = stringResource(Res.string.timeline_view_waterfall)
    val eventsLabel = stringResource(Res.string.timeline_view_events)
    val memoryViewLabel = stringResource(Res.string.timeline_view_memory)
    val logLabel = stringResource(Res.string.timeline_view_log)
    val logSourceLabels = com.hereliesaz.geministrator.log.LogSource.entries.associateWith { logSourceLabel(it) }
    val storyStack = listOf(
        MenuNode(TIMELINE_WATERFALL, waterfallLabel, value = TIMELINE_WATERFALL),
        MenuNode(TIMELINE_EVENTS, eventsLabel, value = TIMELINE_EVENTS),
        MenuNode(TIMELINE_MEMORY, memoryViewLabel, value = TIMELINE_MEMORY),
        MenuNode(
            TIMELINE_LOG, logLabel, emitsToken = false,
            children = com.hereliesaz.geministrator.log.LogSource.entries
                .filter { it != com.hereliesaz.geministrator.log.LogSource.Memory || memoryLayer?.journal != null }
                .map { MenuNode("log:${it.name}", logSourceLabels.getValue(it), value = "log:${it.name}") },
        ),
    )
    val onStory: (String) -> Unit = { key ->
        when {
            key.startsWith("log:") -> {
                timelineView.value = TIMELINE_LOG
                logSourceChoice.value = key.removePrefix("log:")
            }
            else -> timelineView.value = key
        }
    }
    // A phone's places hang under the first step: Hives, then the sections of ControlRoomDestination.OverviewSections.
    val hivesLabel = stringResource(Res.string.places_hives)
    val sectionsList = ControlRoomDestination.OverviewSections.filter { it != ControlRoomDestination.Memory }
    val sectionLabels = sectionsList.map { it.displayLabel() }
    val placesStack = if (compact) {
        listOf(MenuNode("hives", hivesLabel, value = "hives")) + sectionsList.mapIndexed { i, section -> MenuNode(section.name, sectionLabels[i], value = section.name) }
    } else {
        null
    }
    val onPlace: (String) -> Unit = { key ->
        if (key == "hives") {
            if (destination == ControlRoomDestination.Overview && district.value && directoryScope == null) {
                district.value = false
            } else {
                zoomOut()
            }
        } else {
            sectionsList.firstOrNull { it.name == key }?.let { section ->
                onDestinationSelected(if (section == destination) ControlRoomDestination.Overview else section)
            }
        }
    }
    val crumbs = shellCrumbs(
        destination = destination,
        inDistrict = district.value,
        location = shownLocation,
        directoryScope = directoryScope.takeIf { district.value },
        creatureName = selectedTaskId?.takeIf { inspectorVisible }?.let { id -> creatureCrumb(id, liveWorkflow, restingDefinition) },
        creatureTab = creatureTab.takeIf { inspectorVisible }?.label(),
        timelineName = stringResource(Res.string.hive_show_timeline).takeIf {
            showTimeline.value && liveWorkflow != null && !restingShown
        },
        keeperPart = KeeperSection.entries.firstOrNull { it.name == keeperSectionName.value }
            ?.takeIf { !compact || keeperOpen.value }?.let { stringResource(it.group.title) },
        onOpenDistrict = {
            if (destination == ControlRoomDestination.Overview) {
                zoomOut()
            } else {
                // From a place opened off the hive, Hive goes back to the hive you came from.
                onDestinationSelected(ControlRoomDestination.Overview)
            }
        },
        onOpenHive = {
            if (inspectorVisible) selectedTaskId?.let(onTaskSelected)
            showTimeline.value = false
            district.value = false
            onDestinationSelected(ControlRoomDestination.Overview)
        },
        onCloseCreature = { selectedTaskId?.let(onTaskSelected) },
        onCloseKeeperPart = if (compact && keeperOpen.value) ({ keeperOpen.value = false }) else null,
        onOpenOwner = { owner -> openDirectory(HiveDirectoryScope.Owner(owner)) },
        onOpenRepository = { location -> openDirectory(HiveDirectoryScope.Repository(location)) },
        places = placesStack,
        onPlace = onPlace,
        story = storyStack,
        onStory = onStory,
    )

    // The creature's panel: in a sheet on a phone, docked beside the page on wide screens.
    val creaturePanel: @Composable (String, Modifier, Boolean) -> Unit = { taskId, panelModifier, docked ->
        AzphaltThemedSurface(Azphalt.Ink) {
            TechnicalInspector(
                selectedTaskId = taskId,
                liveWorkflow = liveWorkflow,
                onApproveTask = onApproveTask,
                onRejectPlan = onRejectPlan,
                onResolveEscalation = onResolveEscalation,
                onMessageAgent = onMessageAgent,
                onRerunFromTask = onRerunFromTask,
                onRewindTask = onRewindTask,
                onAnswerKeeperQuestion = onAnswerKeeperQuestion,
                tab = creatureTab,
                onTabChange = { creatureTabName = it.name },
                onSaveRoleCollection = onSaveRoleCollection,
                connectedProviderIds = connectedProviderIds,
                roleSurfaceFilePicker = roleSurfaceFilePicker,
                computeAvailable = ControlRoomDestination.Compute in destinations,
                onSelectTask = onTaskSelected,
                onOpenConnections = openConnections,
                onOpenCompute = if (ControlRoomDestination.Compute in destinations) {
                    { onDestinationSelected(ControlRoomDestination.Compute) }
                } else {
                    null
                },
                // Closes the panel onto the hive's Timeline, this creature still selected there.
                onOpenTrace = {
                    showTimeline.value = true
                    panelSetAside = taskId
                },
                onClose = if (docked) ({ closePanel(taskId) }) else null,
                modifier = panelModifier,
            )
        }
    }
    // A docked panel has no sheet to dismiss: Back closes it first.
    PlatformBackHandler(enabled = inspectorVisible && !compact) { selectedTaskId?.let(closePanel) }
    // Back turns a flipped card back to its creature first.
    PlatformBackHandler(enabled = flipHost.editing && flippedId != null) { flipHost.send(CardFlipEvent.Back) }
    // An objective queued in the feed bar starts once its swarm finishes, wherever the keeper is.
    QueuedFeedLauncher(liveWorkflow, onLaunchWorkflow)
    // "Teach me" from the Keeper's room, with a hive on screen: its seeded goal is queued on that hive like any queued objective.
    val teachSeedForHive = stringResource(Res.string.first_hive_teach_seed)
    val teachPending = TutorialRequests.pending
    LaunchedEffect(teachPending, liveWorkflow?.run?.id) {
        val live = liveWorkflow ?: return@LaunchedEffect
        if (teachPending && teachTarget(true) == TeachTarget.QueueOnHive && TutorialRequests.take()) {
            HiveFeedQueue.queue(live.run.id, teachSeedForHive)
        }
    }

    
    val openKeeper = {
        // The gear opens the room itself, its list on a phone, not whichever part was left open.
        if (destination.navigationItem != ControlRoomDestination.Settings) keeperOpen.value = false
        onDestinationSelected(ControlRoomDestination.Settings)
    }
    // Tapping bare ground lets the selected creature go. It must not go through selectCreature, which
    // reads a tap on the creature whose panel was set aside as "open it again": that made the sheet
    // return on any tap after it was closed.
    val releaseCreature: (String) -> Unit = { id ->
        panelSetAside = null
        onTaskSelected(id)
    }
    CompositionLocalProvider(
        LocalReleaseCreature provides releaseCreature,
        LocalSpatialHiveMemory provides memoryLayer,
        LocalModelUsageReports provides modelReports,
        LocalSpatialRunEvents provides journalEvents,
        LocalSpatialCreatureActions provides remember(onApproveTask, onRejectPlan, onResolveEscalation) {
            SpatialCreatureActions(approve = onApproveTask, rejectPlan = onRejectPlan, resolveEscalation = onResolveEscalation)
        },
        LocalCumulativeEcho provides cumulativeEcho,
        LocalCumulativeTrophic provides cumulativeTrophic,
        LocalOperationalTraits provides traitsByRole,
        LocalFlowchartLinks provides flowchartLinks,
        LocalPlaceLinks provides placeLinks,
        LocalCardFlip provides flipHost,
    ) {
    // Edit on a phone: a flipped card's sheet shows itself at its peek and drags up to the creature's own sheet.
    val flipSheetShown = compact && flipHost.editing && flippedId != null &&
        creatureSheetAllowed(editing = true, flipped = true)
    CardFlipSheetHost(
        host = flipHost,
        enabled = compact,
        showSheet = flipSheetShown,
        sheet = {
            flippedId?.let { id ->
                flipHost.detail?.invoke(id, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                if (inspectorVisible && selectedTaskId == id) {
                    creaturePanel(id, Modifier.fillMaxWidth().fillMaxHeight(COMPACT_CREATURE_SHEET_HEIGHT), false)
                }
            }
        },
    ) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ground.page)
            .tourEscapeKey()
            .padding(contentPadding),
    ) {
        val railLabelled = maxWidth >= ShellRailLabelledFrom
        Row(Modifier.fillMaxSize()) {
        // Wide windows (docs/Keepers-Room.md, Navigation): the rail holds the places and the Keeper's room.
        if (!compact) {
            ShellRail(
                selected = ShellRailPlace.of(destination),
                keeperSelected = destination.navigationItem == ControlRoomDestination.Settings,
                unreadInbox = unreadInbox,
                labelled = railLabelled,
                onPlace = { place ->
                    when (place) {
                        ShellRailPlace.Hive -> when (railHiveStep(destination, district.value)) {
                            RailHiveStep.BackToHive -> onDestinationSelected(ControlRoomDestination.Overview)
                            RailHiveStep.OutToDistrict -> zoomOut()
                            RailHiveStep.IntoHive -> district.value = false
                        }
                        ShellRailPlace.Inbox -> openInbox()
                        else -> onDestinationSelected(place.destination)
                    }
                },
                onOpenKeeper = openKeeper,
            )
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            // The queen had no run to say she is away on: one plain line here, leading to Connections.
            if (QueenAwayNotice.shown) {
                AzphaltNote(
                    seed = "queen-away-notice",
                    label = stringResource(Res.string.queen_away_notice_label),
                    value = stringResource(Res.string.queen_say_missing_queen_away),
                    onClick = {
                        QueenAwayNotice.shown = false
                        openConnections()
                    },
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                )
            }
            if (compact) {
                ShellHeader(
                    crumbs = crumbs,
                    runtimeState = runtimeState,
                    unreadInbox = unreadInbox,
                    onOpenInbox = openInbox,
                    keeperOpen = destination.navigationItem == ControlRoomDestination.Settings,
                    onOpenKeeper = openKeeper,
                    compact = compact,
                )
            } else {
                WideShellHeader(
                    crumbs = crumbs,
                    state = runtimeStatusLabel(runtimeState),
                    unreadInbox = unreadInbox,
                    onOpenInbox = openInbox,
                )
            }
            // Wide: the creature panel docks beside the page instead of rising as a sheet.
            Row(Modifier.weight(1f).fillMaxWidth()) {
            MainDestination(
                destination = destination,
                onOpenConnections = openConnections,
                computeAvailable = ControlRoomDestination.Compute in destinations,
                onDestinationSelected = onDestinationSelected,
                selectedTaskId = selectedTaskId,
                onTaskSelected = selectCreature,
                onOpenCreature = openCreature,
                onOpenCreatureOn = openCreatureOn,
                onLaunchWorkflow = onLaunchWorkflow,
                onLoadLaunchableRuns = onLoadLaunchableRuns,
                onApproveTask = onApproveTask,
                onRejectPlan = onRejectPlan,
                onResolveEscalation = onResolveEscalation,
                onNannyReview = onNannyReview,
                onNannyTestSolution = onNannyTestSolution,
                onQueenSuggestion = onQueenSuggestion,
                onQueenTakeover = onQueenTakeover,
                onLiftSpendStop = onLiftSpendStop,
                onStopRun = onStopRun,
                onPauseRun = onPauseRun,
                onMessageAgent = onMessageAgent,
                onRecoverFromCorruption = onRecoverFromCorruption,
                onRetryRuntime = onRetryRuntime,
                onCheckProviderHealth = onCheckProviderHealth,
                onClearWorkflowData = onClearWorkflowData,
                onExportJson = onExportJson,
                onImportJson = onImportJson,
                projectFileService = projectFileService,
                roleSurfaceFilePicker = roleSurfaceFilePicker,
                onExportCurrentProjectFile = onExportCurrentProjectFile,
                onImportProjectFile = onImportProjectFile,
                setupFileActions = setupFileActions,
                onLoadRunHistory = onLoadRunHistory,
                onSwitchRun = onSwitchRun,
                onLoadRunTimeline = onLoadRunTimeline,
                onLoadLogIntegrity = onLoadLogIntegrity,
                onLoadWorkflowDefinitions = onLoadWorkflowDefinitions,
                onExportDiagnosticBundle = onExportDiagnosticBundle,
                onValidateWorkflow = onValidateWorkflow,
                onSaveRoleCollection = onSaveRoleCollection,
                onSaveRoleCollectionNow = onSaveRoleCollectionNow,
                onResetRoleCollection = onResetRoleCollection,
                onAssignWorkflowCompute = onAssignWorkflowCompute,
                onAssignRoleCompute = onAssignRoleCompute,
                onAssignTaskCompute = onAssignTaskCompute,
                onSearchRepositories = onSearchRepositories,
                availableRepositorySources = availableRepositorySources,
                onPickLocalRepository = onPickLocalRepository,
                connectedRepositoryServiceIds = connectedRepositoryServiceIds,
                onConfigureRepositoryService = onConfigureRepositoryService,
                onDisconnectRepositoryService = onDisconnectRepositoryService,
                onReconfigureProvider = onReconfigureProvider,
                onDisconnectProvider = onDisconnectProvider,
                distributedComputeState = distributedComputeState,
                onSaveDistributedCompute = onSaveDistributedCompute,
                onDisconnectDistributedCompute = onDisconnectDistributedCompute,
                onRevokeComputeNode = onRevokeComputeNode,
                crashReportingSetting = crashReportingSetting,
                remoteAccessSetting = remoteAccessSetting,
                platformLimits = platformLimits,
                a2aServerSetting = a2aServerSetting,
                localPlannerSetting = localPlannerSetting,
                localOrchestrationSpecialistSetting = localOrchestrationSpecialistSetting,
                onDeviceSmallTaskSetting = onDeviceSmallTaskSetting,
                memoryLayer = memoryLayer,
                delegations = delegations,
                azphaltStoreService = azphaltStoreService,
                azphaltPackageImportRequest = azphaltPackageImportRequest,
                onAzphaltPackageImportHandled = onAzphaltPackageImportHandled,
                connectedProviderIds = connectedProviderIds,
                providerReach = providerReach,
                onConnectFreeProvider = onConnectFreeProvider,
                launchError = launchError,
                onDismissLaunchError = onDismissLaunchError,
                modifier = Modifier.weight(1f),
                compact = compact,
                district = district,
                directoryScope = directoryScope,
                onOpenDirectory = openDirectory,
                restingHive = restingHive,
                onZoomOut = zoomOut,
                keeperSectionName = keeperSectionName,
                keeperOpen = keeperOpen,
                showTimelineState = showTimeline,
                timelineViewState = timelineView,
                logSourceState = logSourceChoice,
                runtimeState = runtimeState,
            )
            if (inspectorVisible && !compact) selectedTaskId?.let { taskId -> key(taskId) {
                // Each creature's panel opens out of a capsule into its card (h2g2 nest morph).
                val (growShape, grow) = rememberGrowFromPill(19.dp)
                Box(
                    Modifier
                        .padding(end = hiveGutter(compact), bottom = 16.dp)
                        .width(DockedCreaturePanelWidth)
                        .fillMaxHeight()
                        .then(grow)
                        .clip(growShape),
                ) {
                    Column(Modifier.fillMaxSize()) {
                        // In Edit the flipped card's detail leads the docked panel (no bottom sheet on a wide screen).
                        if (flipHost.editing && flippedId == taskId) {
                            flipHost.detail?.invoke(taskId, Modifier.padding(8.dp))
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) { creaturePanel(taskId, Modifier.fillMaxSize(), true) }
                    }
                }
            } }
            }
        }
        }

        // The once-per-streak offer to stop asking for a non-mutating gate (workflow/ProgressiveDelegation.kt).
        delegations?.let { DelegationOfferDialog(it) }

        // The tutorial layer: draws nothing unless a tour is running (tour/TourOverlay.kt).
        TourOverlayHost()

        // Live keeps the creature's modal sheet; Edit's own sheet is the flipped card's (CardFlipSheetHost above).
        if (inspectorVisible && compact && creatureSheetAllowed(editing = flipHost.editing, flipped = false)) {
            selectedTaskId?.let { taskId ->
                ModalBottomSheet(
                    onDismissRequest = { closePanel(taskId) },
                    containerColor = Azphalt.Ink,
                    contentColor = Azphalt.Ink.onOpposite(),
                    dragHandle = { BottomSheetDefaults.DragHandle(color = Azphalt.Ink.mutedOnOpposite()) },
                ) {
                    creaturePanel(
                        taskId,
                        Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(COMPACT_CREATURE_SHEET_HEIGHT),
                        false,
                    )
                }
            }
        }
    }
    }
    }
}

/** How much of the screen the compact creature sheet fills: half, so the hive stays in sight above it. */
private const val COMPACT_CREATURE_SHEET_HEIGHT = 0.5f

/** Opens the spend caps in the Keeper's room: its Allowance part. */
internal fun openSpendLimits(
    compact: Boolean,
    keeperSectionName: MutableState<String>,
    keeperOpen: MutableState<Boolean>,
    onDestinationSelected: (ControlRoomDestination) -> Unit,
) {
    keeperSectionName.value = spendLimitsSection(compact).name
    keeperOpen.value = true
    onDestinationSelected(ControlRoomDestination.Settings)
}

/** Where the spend caps are: Allowance (the Limits part), on every width. */
internal fun spendLimitsSection(@Suppress("UNUSED_PARAMETER") compact: Boolean): KeeperSection = KeeperSection.Limits

/** Credential-free owner/group and repository labels, in breadcrumb order. Local Git has no owner. */
internal fun shellRepositoryLabels(repository: RepositoryRef): List<String> =
    listOfNotNull(
        repository.owner.takeIf { repository.source != RepositorySource.Local && it.isNotBlank() },
        repository.name.takeIf(String::isNotBlank),
    )

/** One step of the breadcrumb: where the keeper is, and the way back up. */
internal data class ShellCrumb(
    val label: String,
    val seed: String,
    val onClick: (() -> Unit)?,
    /** A stack that hangs under this step when it is opened (conveyance-h2g2's H2g2PillMenu); null for a plain step. */
    val menu: List<MenuNode>? = null,
    /** The menu's leaf that is open now. */
    val onMenuSelect: ((String) -> Unit)? = null,
    /** Optional glyph instead of visible text; [label] remains its accessible name. */
    val icon: ShellIcon? = null,
)

/**
 * The breadcrumb: District glyph › owner › repository › Hive › creature › tab, or District › a place.
 * Hive is the goal, never its prompt or project name. The last step is where you are.
 */
@Composable
private fun shellCrumbs(
    destination: ControlRoomDestination,
    inDistrict: Boolean,
    location: HiveDirectoryLocation?,
    directoryScope: HiveDirectoryScope?,
    creatureName: String?,
    creatureTab: String?,
    timelineName: String?,
    keeperPart: String?,
    onOpenDistrict: () -> Unit,
    onOpenHive: () -> Unit,
    onCloseCreature: () -> Unit,
    onCloseKeeperPart: (() -> Unit)?,
    onOpenOwner: (HiveDirectoryOwner) -> Unit,
    onOpenRepository: (HiveDirectoryLocation) -> Unit,
    /** The places (Hives, Breeds, Nursery, Shop) that hang under the first step on a phone; null where the rail holds them. */
    places: List<MenuNode>? = null,
    onPlace: ((String) -> Unit)? = null,
    /** The Story's views (and the Log's sources) that hang under its step. */
    story: List<MenuNode>? = null,
    onStory: ((String) -> Unit)? = null,
): List<ShellCrumb> = buildList {
    add(
        ShellCrumb(
            stringResource(Res.string.crumb_hive), "crumb-hive", onOpenDistrict,
            menu = places, onMenuSelect = onPlace, icon = ShellIcon.District,
        ),
    )
    when {
        destination == ControlRoomDestination.Overview -> {
            val scopeLocation = when (directoryScope) {
                is HiveDirectoryScope.Repository -> directoryScope.location
                is HiveDirectoryScope.Owner -> null
                null -> location.takeUnless { inDistrict }
            }
            val owner = (directoryScope as? HiveDirectoryScope.Owner)?.owner ?: scopeLocation?.owner
            owner?.let { add(ShellCrumb(it.label, "crumb-owner", { onOpenOwner(it) })) }
            scopeLocation?.let { add(ShellCrumb(it.label, "crumb-repository", { onOpenRepository(it) })) }
            if (inDistrict) return@buildList
            add(ShellCrumb(stringResource(Res.string.crumb_goal), "crumb-a-hive", onOpenHive))
            if (creatureName == null) timelineName?.let {
                add(ShellCrumb(it, "crumb-timeline", null, menu = story, onMenuSelect = onStory))
            }
            creatureName?.let { add(ShellCrumb(it, "crumb-creature", onCloseCreature)) }
            if (creatureName != null) creatureTab?.let { add(ShellCrumb(it, "crumb-creature-tab", null)) }
        }
        destination.navigationItem == ControlRoomDestination.Settings -> {
            add(ShellCrumb(ControlRoomDestination.Settings.displayLabel(), "crumb-keeper", onCloseKeeperPart))
            keeperPart?.let { add(ShellCrumb(it, "crumb-keeper-part", null)) }
        }
        else -> add(ShellCrumb(destination.displayLabel(), "crumb-${destination.name}", null))
    }
}.let { crumbs ->
    // Where you are is never a way to go: the last step reads as a place, not a button.
    crumbs.mapIndexed { index, crumb -> if (index == crumbs.lastIndex) crumb.copy(onClick = null) else crumb }
}

/** The selected creature's name: its role, else what does its work. */
private fun creatureCrumb(taskId: String, live: LiveWorkflowPresentation?, resting: WorkflowDefinition?): String? {
    val id = TaskDefinitionId(taskId)
    live?.let { workflow ->
        val task = workflow.definition.tasks.firstOrNull { it.id == id } ?: return null
        val run = workflow.run.taskRuns[id]
        val roleId = run?.assignedRoleId ?: task.roleId
        return workflow.roles.firstOrNull { it.id == roleId }?.name ?: (run?.executor ?: task.effectiveExecutor()).displayName()
    }
    return resting?.tasks?.firstOrNull { it.id == id }?.name
}

/**
 * The one header, on every screen and size: the Aive and how its runtime is, the breadcrumb, then
 * the Inbox and the Keeper's room. On a phone the breadcrumb takes its own line under them.
 */
@Composable
private fun ShellHeader(
    crumbs: List<ShellCrumb>,
    runtimeState: ApplicationRuntimeState,
    unreadInbox: Int,
    onOpenInbox: () -> Unit,
    keeperOpen: Boolean,
    onOpenKeeper: () -> Unit,
    compact: Boolean,
) {
    // The step whose stack is open, and where each step stands, so the stack hangs under its own step.
    var openMenu by remember { mutableStateOf<String?>(null) }
    val anchors = rememberCrumbAnchors()
    // A stack belongs to the page it was opened on: leaving the step closes it.
    LaunchedEffect(crumbs.map { it.seed }) { if (crumbs.none { it.seed == openMenu }) openMenu = null }
    androidx.compose.runtime.CompositionLocalProvider(LocalCrumbAnchors provides anchors) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (compact) 12.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column {
                Text(stringResource(Res.string.nav_the_aive), style = AzphaltType.lead, color = azphaltOnSurface())
                Text(
                    runtimeStatusLabel(runtimeState),
                    style = AzphaltType.eyebrow,
                    color = azphaltOnSurface(),
                    modifier = Modifier.azphaltLiveRegion(),
                )
            }
            if (!compact) Breadcrumb(crumbs, openMenu, { openMenu = it }, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            InboxBadge(unread = unreadInbox, onClick = onOpenInbox, modifier = Modifier.tourTarget(TourTargetId.MESSAGES_BUTTON))
            KeeperButton(selected = keeperOpen, onClick = onOpenKeeper, modifier = Modifier.tourTarget(TourTargetId.KEEPERS_ROOM_GEAR))
        }
        if (compact) Breadcrumb(crumbs, openMenu, { openMenu = it }, Modifier.fillMaxWidth())
        crumbs.firstOrNull { it.seed == openMenu && it.menu != null }?.let { crumb ->
            key(crumb.seed) {
                BreadcrumbMenu(
                    host = crumb,
                    onSelect = { key ->
                        openMenu = null
                        crumb.onMenuSelect?.invoke(key)
                    },
                )
            }
        }
    }
    }
}

/**
 * The hive's own places across its top: its Swarm, the Memory swarm and the Store.
 * Tapping the open one returns to the hive.
 */
@Composable
private fun OverviewSectionTabs(
    compact: Boolean,
    destination: ControlRoomDestination,
    onDestinationSelected: (ControlRoomDestination) -> Unit,
    /** Whether the live hive's own controls (Pause, Stop and the rest) have a row of their own. */
    showControls: Boolean = false,
    trailing: @Composable () -> Unit = {},
) {
    // The places (Hives, Breeds, Nursery, Shop) hang under the first breadcrumb step (PillStack.kt); this holds only the hive's own pills.
    if (showControls) Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = hiveGutter(compact), vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        trailing()
    }
}

@Composable
private fun MainDestination(
    destination: ControlRoomDestination,
    selectedTaskId: String?,
    onTaskSelected: (String) -> Unit,
    /** Opens a creature from a link: reopens a set-aside panel, never closes an open one. */
    onOpenCreature: (String) -> Unit,
    /** Opens a creature's panel on a given tab: where a question or a spent budget is resolved. */
    onOpenCreatureOn: (String, CreatureTab) -> Unit,
    onLaunchWorkflow: (String, String, RepositoryRef?, List<WorkflowRunId>, Boolean) -> Unit,
    onLoadLaunchableRuns: suspend () -> List<LaunchableRun> = { emptyList() },
    onApproveTask: (String) -> Unit,
    onRejectPlan: (String) -> Unit,
    onResolveEscalation: (String, Boolean) -> Unit,
    onNannyReview: (HallMonitorReviewStep, Boolean) -> Unit,
    onNannyTestSolution: (String, Int) -> Unit,
    onQueenSuggestion: (String, Boolean) -> Unit,
    onQueenTakeover: (String, Boolean) -> Unit,
    onLiftSpendStop: () -> Unit,
    onStopRun: (WorkflowRunId) -> Unit,
    /** Pause (true) or resume (false) the live hive; see [ApplicationRuntime.setKeeperPause]. */
    onPauseRun: (Boolean) -> Unit,
    onMessageAgent: suspend (String, String) -> String?,
    onRecoverFromCorruption: () -> Unit,
    onRetryRuntime: () -> Unit,
    onCheckProviderHealth: suspend () -> Map<String, String>,
    onClearWorkflowData: () -> Unit,
    onExportJson: suspend () -> String?,
    onImportJson: (String) -> Unit,
    projectFileService: ProjectFileService?,
    roleSurfaceFilePicker: RoleSurfaceFilePicker?,
    onExportCurrentProjectFile: suspend () -> IveProjectExport?,
    onImportProjectFile: suspend (String) -> String?,
    setupFileActions: SetupFileActions?,
    onLoadRunHistory: suspend () -> List<Pair<Project, List<WorkflowRun>>>,
    onSwitchRun: (String) -> Unit,
    onLoadRunTimeline: suspend () -> List<WorkflowEvent>,
    onLoadLogIntegrity: suspend () -> com.hereliesaz.geministrator.events.ChainStatus,
    onLoadWorkflowDefinitions: suspend () -> List<WorkflowDefinition>,
    onExportDiagnosticBundle: suspend () -> String?,
    onValidateWorkflow: () -> List<String>,
    onSaveRoleCollection: (List<RoleDefinition>) -> Unit,
    onSaveRoleCollectionNow: (suspend (List<RoleDefinition>) -> Unit)?,
    onResetRoleCollection: () -> Unit,
    onAssignWorkflowCompute: (WorkflowDefinitionId, ComputeDelegationTarget) -> Unit,
    onAssignRoleCompute: (WorkflowDefinitionId, RoleDefinitionId, ComputeDelegationTarget) -> Unit,
    onAssignTaskCompute: (WorkflowDefinitionId, TaskDefinitionId, ComputeDelegationTarget) -> Unit,
    onSearchRepositories: suspend (RepositorySource, String) -> List<RepositorySuggestion>,
    availableRepositorySources: Set<RepositorySource>,
    onPickLocalRepository: (suspend () -> String?)?,
    connectedRepositoryServiceIds: Set<String>,
    onConfigureRepositoryService: (String) -> Unit,
    onDisconnectRepositoryService: (String) -> Unit,
    onReconfigureProvider: (String) -> Unit = {},
    onDisconnectProvider: (String) -> Unit = {},
    distributedComputeState: DistributedComputeUiState = DistributedComputeUiState(),
    onSaveDistributedCompute: (DistributedComputeConfiguration, String?) -> Unit = { _, _ -> },
    onDisconnectDistributedCompute: () -> Unit = {},
    onRevokeComputeNode: (String) -> Unit = {},
    crashReportingSetting: CrashReportingSetting? = null,
    remoteAccessSetting: RemoteAccessSetting? = null,
    platformLimits: PlatformLimits = PlatformLimits(),
    a2aServerSetting: A2aServerSetting? = null,
    localPlannerSetting: LocalPlannerSetting? = null,
    localOrchestrationSpecialistSetting: LocalOrchestrationSpecialistSetting? = null,
    onDeviceSmallTaskSetting: OnDeviceSmallTaskSetting? = null,
    memoryLayer: com.hereliesaz.geministrator.memory.MemoryLayerController? = null,
    delegations: ProgressiveDelegationStore? = null,
    azphaltStoreService: AzphaltStoreService? = null,
    azphaltPackageImportRequest: AzphaltPackageImportRequest? = null,
    onAzphaltPackageImportHandled: (Long) -> Unit = {},
    connectedProviderIds: Set<String>,
    providerReach: ProviderReach,
    onConnectFreeProvider: (String) -> Unit,
    launchError: String?,
    onDismissLaunchError: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    runtimeState: ApplicationRuntimeState,
    /** Opens Connections: the one route, held by the ControlRoom (see [openConnectionsPlace]). */
    onOpenConnections: () -> Unit = {},
    onDestinationSelected: (ControlRoomDestination) -> Unit = {},
    computeAvailable: Boolean = true,
    district: MutableState<Boolean> = remember { mutableStateOf(false) },
    directoryScope: HiveDirectoryScope? = null,
    onOpenDirectory: (HiveDirectoryScope?) -> Unit = {},
    restingHive: MutableState<String> = remember { mutableStateOf("") },
    onZoomOut: () -> Unit = { district.value = true },
    keeperSectionName: MutableState<String> = remember { mutableStateOf(KeeperSection.Connections.name) },
    keeperOpen: MutableState<Boolean> = remember { mutableStateOf(false) },
    showTimelineState: MutableState<Boolean> = rememberDurableBooleanState("overview.timeline"),
    /** The Story's view and Log source, chosen from its stack under the breadcrumb (see ControlRoom). */
    timelineViewState: MutableState<String> = rememberDurableStringState(TIMELINE_VIEW_KEY, TIMELINE_WATERFALL),
    logSourceState: MutableState<String> = rememberDurableStringState(LOG_SOURCE_KEY, com.hereliesaz.geministrator.log.LogSource.Run.name),
) {
    // Held above the places row: a live hive's own pills (Timeline, More editing) ride in it.
    var showTimeline by showTimelineState
    // A live hive's Share hive card panel is open (HiveCardSharePanel).
    var sharingHiveCard by remember { mutableStateOf(false) }
    val hiveHost = LocalWorkflowLibraryHost.current
    val hiveScope = rememberCoroutineScope()
    // Stop run's confirmation: stopping cancels every unfinished creature, so it asks first.
    var confirmingStopRun by remember { mutableStateOf(false) }
    // Workflows, opened on a hive: its workflow is selected first (and a draft left from another hive is
    // dropped, so Save cannot write to it), so the library shows the hive the keeper came from and not
    // whichever it showed last. The hive on screen unless one is named: the resting hive names itself.
    val openHiveInWorkflows: (String?) -> Unit = { definitionId ->
        hiveScope.launch {
            val id = hiveToOpenInWorkflows(
                definitionId,
                (runtimeState as? ApplicationRuntimeState.Live)?.presentation?.run?.workflowDefinitionId?.value,
            )
            hiveHost?.entries()?.firstOrNull { it.definition.id.value == id }?.let { entry ->
                DurableUiState.store.openWorkflowsOn(entry)
            }
            onDestinationSelected(ControlRoomDestination.Workflows)
        }
    }
    // The live hive's acts ride on the hive's own controls bar as buttons; the Story (timeline) page shows the same acts as labelled capsules.
    val hiveActionsList = run {
        val live = (runtimeState as? ApplicationRuntimeState.Live)?.presentation
            ?.takeIf { destination == ControlRoomDestination.Overview && !district.value && restingHive.value.isBlank() }
        if (live == null) emptyList() else buildList {
            if (!live.run.status.isFinished()) {
                val paused = live.run.keeperPause != null
                add(
                    HiveAction(
                        stringResource(if (paused) Res.string.hive_resume_run else Res.string.hive_pause_run),
                        onClick = { onPauseRun(!paused) },
                        selected = paused,
                        modifier = Modifier.tourTarget(TourTargetId.HIVE_PAUSE),
                        caption = stringResource(if (paused) Res.string.hive_cap_wake else Res.string.hive_cap_rest),
                    ),
                )
                add(
                    HiveAction(
                        stringResource(Res.string.hive_stop_run),
                        danger = true,
                        onClick = { confirmingStopRun = true },
                        modifier = Modifier.tourTarget(TourTargetId.HIVE_STOP),
                        caption = stringResource(Res.string.hive_cap_stop),
                    ),
                )
            }
            add(
                HiveAction(
                    stringResource(if (showTimeline) Res.string.hive_show_hive else Res.string.hive_show_timeline),
                    onClick = { showTimeline = !showTimeline },
                    selected = showTimeline,
                    caption = stringResource(if (showTimeline) Res.string.hive_cap_overview else Res.string.hive_cap_story),
                ),
            )
            add(HiveAction(hiveCardShareLabel(), onClick = { sharingHiveCard = !sharingHiveCard }, selected = sharingHiveCard, caption = stringResource(Res.string.hive_cap_share)))
            add(HiveAction(stringResource(Res.string.hive_more_editing), onClick = { openHiveInWorkflows(null) }, caption = stringResource(Res.string.hive_cap_edit)))
        }
    }
    CompositionLocalProvider(LocalHiveActions provides hiveActionsList) {
    Column(modifier.fillMaxSize()) {
        // A first launch is one step: no places to wander off to until there is a hive. A stopped or
        // waking hive keeps the row, so every hive, the Stable and the Store stay reachable.
        val firstLaunch = runtimeState is ApplicationRuntimeState.NoProject
        val liveHive = (runtimeState as? ApplicationRuntimeState.Live)?.presentation
            ?.takeIf { destination == ControlRoomDestination.Overview && !district.value && restingHive.value.isBlank() }
        // Wide windows have the rail; the row stays only for a live hive's own pills.
        if (destination.navigationItem == ControlRoomDestination.Overview && !firstLaunch && liveHive != null && showTimeline) {
            // The Story page's own controls: the hive's acts (Pause, Stop, Overview, Share, More editing) from the one list the page offers,
            // so the two pages never differ in what they can do. Here they are labelled capsules; the hive's controls bar keeps its glyph buttons.
            OverviewSectionTabs(
                compact,
                destination,
                onDestinationSelected,
                showControls = hiveActionsList.isNotEmpty(),
            ) {
                // HG2Gui's one small button (DESIGN.md §10): a labelled capsule, 32dp drawn in a 48dp target, state by fill and weight.
                hiveActionsList.forEachIndexed { index, action ->
                    AzphaltPill(
                        label = action.label,
                        seed = "story-act-$index",
                        selected = action.selected,
                        tone = if (action.danger) PillTone.Danger else PillTone.Quiet,
                        onClick = action.onClick,
                        modifier = action.modifier,
                    )
                }
            }
        }
        if (confirmingStopRun) {
            AzphaltAlertDialog(
                title = stringResource(Res.string.hive_stop_title),
                text = stringResource(Res.string.hive_stop_text),
                confirmLabel = stringResource(Res.string.hive_stop_confirm),
                dismissLabel = stringResource(Res.string.hive_stop_cancel),
                onDismissRequest = { confirmingStopRun = false },
                onConfirm = {
                    confirmingStopRun = false
                    liveHive?.let { onStopRun(it.run.id) }
                },
            )
        }
        AzphaltPlaceTransition(target = destination, modifier = Modifier.weight(1f).fillMaxWidth()) { place ->
            when (place) {
                ControlRoomDestination.Overview -> {
                    var inDistrict by district
                    var restingHiveId by restingHive
                    if (inDistrict) {
                        DistrictScreen(
                            onLoadDefinitions = onLoadWorkflowDefinitions,
                            onLoadRuns = onLoadRunHistory,
                            directoryScope = directoryScope,
                            onOpenDirectory = onOpenDirectory,
                            onEnterNeighbourhood = { neighbourhood ->
                                val runId = neighbourhood.latestRunId
                                if (runId != null) {
                                    onSwitchRun(runId)
                                    restingHiveId = ""
                                } else {
                                    restingHiveId = neighbourhood.definitionId
                                }
                                inDistrict = false
                            },
                            hiveDeletion = hiveHost?.let { host ->
                                { hive ->
                                    val id = com.hereliesaz.geministrator.domain.WorkflowDefinitionId(hive.definitionId)
                                    HiveDeletionActions(
                                        check = { host.hiveDeleteVerdict(id) },
                                        delete = { host.deleteHive(id) },
                                    )
                                }
                            },
                            onNewHive = {
                                hiveHost?.let { host ->
                                    hiveScope.launch {
                                        val hive = createEmptyHive(host, onLoadWorkflowDefinitions())
                                        restingHiveId = hive.id.value
                                        inDistrict = false
                                    }
                                }
                            },
                            importCard = { cardOpen, onCardOpenChange ->
                                HiveCardImportPanel(
                                    open = cardOpen,
                                    onOpenChange = onCardOpenChange,
                                    connectedProviderIds = connectedProviderIds,
                                    onLoadDefinitions = onLoadWorkflowDefinitions,
                                    onCreated = { hive ->
                                        restingHiveId = hive.id.value
                                        inDistrict = false
                                    },
                                )
                            },
                            roles = (runtimeState as? ApplicationRuntimeState.Live)?.presentation?.roles.orEmpty(),
                            onAdopt = { child ->
                                val roles = (runtimeState as? ApplicationRuntimeState.Live)?.presentation?.roles.orEmpty()
                                onSaveRoleCollection(
                                    roles.filter { it.enabled && it.id.value != ROLE_COLLECTION_MARKER_ID } + child.copy(enabled = true),
                                )
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (restingHiveId.isNotBlank()) {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = hiveGutter(compact)),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RestingHive(
                                definitionId = restingHiveId,
                                onLoadDefinitions = onLoadWorkflowDefinitions,
                                selectedTaskId = selectedTaskId,
                                onTaskSelected = onTaskSelected,
                                onSurface = onZoomOut,
                                // A deleted hive is forgotten here, so the Hives pill never reopens it.
                                onDeleted = {
                                    restingHiveId = ""
                                    onZoomOut()
                                },
                                onOpenConnections = onOpenConnections,
                                compact = compact,
                            )
                            AzphaltPill(
                                label = stringResource(Res.string.hive_more_editing),
                                seed = "hive-more-editing",
                                onClick = { openHiveInWorkflows(restingHiveId) },
                            )
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            val live = (runtimeState as? ApplicationRuntimeState.Live)?.presentation
                            if (live != null && sharingHiveCard) {
                                HiveCardSharePanel(live.definition, Modifier.padding(horizontal = hiveGutter(compact), vertical = 8.dp))
                            }
                            live?.let {
                                // The hive's combs: its finished swarms. Opening one switches to it.
                                RunScars(
                                    currentRun = it.run,
                                    onLoadRuns = { onLoadRunHistory().flatMap { pair -> pair.second } },
                                    onReplay = onSwitchRun,
                                    // The same side margin as the pills above it (it sat against the sidebar).
                                    modifier = Modifier.padding(horizontal = hiveGutter(compact)),
                                )
                            }
                            if (live != null && showTimeline) {
                                RunTimeline(
                                    runKey = live.run.id.value,
                                    refreshKey = live.run.updatedAtEpochMillis,
                                    onLoadTimeline = onLoadRunTimeline,
                                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = hiveGutter(compact)),
                                    taskName = { id -> live.definition.tasks.firstOrNull { it.id == id }?.name ?: id.value },
                                    selectedTaskId = selectedTaskId,
                                    // Every row, bar and log line here is a link: it opens its creature and never closes it (B3).
                                    onTaskSelected = onOpenCreature,
                                    onShowHive = { showTimeline = false },
                                    queenNotes = live.queen,
                                    viewState = timelineViewState,
                                    logSourceState = logSourceState,
                                    // The wide header has no breadcrumb stack yet, so the views stay as tabs there.
                                    showViewTabs = !compact,
                                    logSources = remember(
                                        live.run.id,
                                        live.definition,
                                        memoryLayer,
                                        // A reassigned creature moves its log lines to the new role.
                                        live.run.taskRuns.values.map { Triple(it.id, it.taskDefinitionId, it.assignedRoleId) },
                                    ) {
                                        val taskRunNames = live.run.taskRuns.values.associate { taskRun ->
                                            taskRun.id to (live.definition.tasks.firstOrNull { it.id == taskRun.taskDefinitionId }?.name ?: taskRun.taskDefinitionId.value)
                                        }
                                        val roleOfTask = live.definition.tasks.mapNotNull { task ->
                                            (live.run.taskRuns[task.id]?.assignedRoleId ?: task.roleId)?.value?.let { task.id to it }
                                        }.toMap()
                                        val roleOfTaskRun = live.run.taskRuns.values.mapNotNull { taskRun ->
                                            roleOfTask[taskRun.taskDefinitionId]?.let { taskRun.id to it }
                                        }.toMap()
                                        RunLogSources(
                                            agents = SessionActivityFeeds.Shared.feeds,
                                            agentScope = sessionScope(taskRunNames),
                                            app = AppLog.Shared.lines,
                                            memory = memoryLayer?.journal?.lines,
                                            roleOfTask = { roleOfTask[it] },
                                            roleOfSession = com.hereliesaz.geministrator.log.sessionRole(roleOfTaskRun),
                                            taskOfSession = com.hereliesaz.geministrator.log.sessionTask(
                                                live.run.taskRuns.values.associate { it.id to it.taskDefinitionId.value },
                                            ),
                                            integrity = onLoadLogIntegrity,
                                        )
                                    },
                                    memoryContent = {
                                        MemoryLayerScreen(
                                            controller = memoryLayer,
                                            projectFileService = projectFileService,
                                            connectedProviderIds = connectedProviderIds,
                                            compact = compact,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    },
                                )
                            } else {
        MindMapRunScreen(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            selectedTaskId = selectedTaskId,
                            onTaskSelected = onTaskSelected,
                            onLaunchWorkflow = onLaunchWorkflow,
                            onLoadLaunchableRuns = onLoadLaunchableRuns,
                            projectFileService = projectFileService,
                            onImportProjectFile = onImportProjectFile,
                            onRecoverFromCorruption = onRecoverFromCorruption,
                            onRetryRuntime = onRetryRuntime,
                            onOpenSettings = onOpenConnections,
                            onValidateWorkflow = onValidateWorkflow,
                            availableRepositorySources = availableRepositorySources,
                            onPickLocalRepository = onPickLocalRepository,
                            connectedRepositoryServiceIds = connectedRepositoryServiceIds,
                            onSearchRepositories = onSearchRepositories,
                            compact = compact,
                            onSurface = onZoomOut,
                            runtimeState = runtimeState,
                            onLoadRuns = { onLoadRunHistory().flatMap { it.second } },
                            providerReach = providerReach,
                            onConnectFreeProvider = onConnectFreeProvider,
                            launchError = launchError,
                            onDismissLaunchError = onDismissLaunchError,
                            onResumeRun = { onPauseRun(false) },
                            onEditWorkflow = { openHiveInWorkflows(null) },
                            onOpenCreature = onOpenCreature,
                            onOpenCreatureWork = { id -> onOpenCreatureOn(id, CreatureTab.Work) },
                        )
                            }
                            // No second launcher under a live hive: a finished one offers "Feed it more"
                            // above (one Heroic act per screen, Conveyance §11).
                        }
                    }
                }
                ControlRoomDestination.Workflows -> LiveWorkflowLibraryScreen(
                    runtimeState = runtimeState,
                    onLoadDefinitions = onLoadWorkflowDefinitions,
                    azphaltStoreService = azphaltStoreService,
                    azphaltPackageImportRequest = azphaltPackageImportRequest,
                    onAzphaltPackageImportHandled = onAzphaltPackageImportHandled,
                    modifier = Modifier.fillMaxSize(),
                )
                ControlRoomDestination.Company -> CustomCompanyProviderScreen(
                    runtimeState = runtimeState,
                    connectedProviderIds = connectedProviderIds,
                    onSaveRoleCollection = onSaveRoleCollection,
                    onResetRoleCollection = onResetRoleCollection,
                    roleSurfaceFilePicker = roleSurfaceFilePicker,
                    modifier = Modifier.fillMaxSize(),
                    onLoadWorkflowDefinitions = onLoadWorkflowDefinitions,
                    onLoadRunHistory = onLoadRunHistory,
                )
                ControlRoomDestination.Inbox -> LiveInboxScreen(
                    runtimeState, onApproveTask, onRejectPlan, onResolveEscalation, Modifier.fillMaxSize(), onLiftSpendStop,
                    onOpenLimits = { openSpendLimits(compact, keeperSectionName, keeperOpen, onDestinationSelected) },
                    onOpenCreature = onOpenCreatureOn,
                    compact = compact,
                    onNannyReview = onNannyReview,
                    onNannyTestSolution = onNannyTestSolution,
                    onQueenSuggestion = onQueenSuggestion,
                    onQueenTakeover = onQueenTakeover,
                    onOpenStory = {
                        showTimelineState.value = true
                        onDestinationSelected(ControlRoomDestination.Overview)
                    },
                    onOpenRun = onSwitchRun,
                    onOpenConnections = onOpenConnections,
                    onOpenRoster = { onDestinationSelected(ControlRoomDestination.Company) },
                    onOpenRoleLibrary = { roleId ->
                        hiveScope.launch {
                            val key = com.hereliesaz.geministrator.queen.QueenLink.Library(roleId).entryKey
                            hiveHost?.entries()?.firstOrNull { it.key == key }?.let { entry -> DurableUiState.store.openWorkflowsOn(entry) }
                            onDestinationSelected(ControlRoomDestination.Workflows)
                        }
                    },
                )
                ControlRoomDestination.Stable -> Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = hiveGutter(compact), vertical = 12.dp),
                ) {
                    StableSection()
                }
                ControlRoomDestination.Memory -> MemoryLayerScreen(
                    controller = memoryLayer,
                    projectFileService = projectFileService,
                    connectedProviderIds = connectedProviderIds,
                    compact = compact,
                    modifier = Modifier.fillMaxSize(),
                )
                ControlRoomDestination.AddOns -> AzphaltStoreScreen(
                    service = azphaltStoreService,
                    importRequest = azphaltPackageImportRequest,
                    onImportHandled = onAzphaltPackageImportHandled,
                    connectedProviderIds = connectedProviderIds,
                    onConnectProvider = onReconfigureProvider,
                    onDisconnectProvider = onDisconnectProvider,
                    modifier = Modifier.fillMaxSize(),
                )
                ControlRoomDestination.Settings,
                ControlRoomDestination.Compute -> KeeperRoom(
                    sections = KeeperSection.entries.filter {
                        (it != KeeperSection.Compute || computeAvailable) &&
                            (it != KeeperSection.Delegations || delegations != null) &&
                            it != KeeperSection.Improvement &&
                            (it != KeeperSection.LocalAgents || com.hereliesaz.geministrator.providers.cli.LocalCliAgentHost.current != null) &&
                            (it != KeeperSection.ChatBots || com.hereliesaz.geministrator.chat.LocalChatBotHost.current != null)
                    },
                    opening = KeeperSection.of(place),
                    selectedName = keeperSectionName,
                    open = keeperOpen,
                    compact = compact,
                    statusOf = { section ->
                        when (section) {
                            KeeperSection.Connections -> keeperCount(connectedProviderIds.size + connectedRepositoryServiceIds.size)
                            KeeperSection.Compute -> if (distributedComputeState.connected) null else keeperCount(0)
                            KeeperSection.Delegations -> delegations?.let { store ->
                                keeperCount(store.state.collectAsState().value.delegations.size)
                            }
                            else -> null
                        }
                    },
                    content = { parts, partModifier ->
                            ProviderSettingsScreen(
                                connectedProviderIds = connectedProviderIds,
                                onCheckProviderHealth = onCheckProviderHealth,
                                onClearWorkflowData = onClearWorkflowData,
                                onExportJson = onExportJson,
                                onImportJson = onImportJson,
                                projectFileService = projectFileService,
                                onExportCurrentProjectFile = onExportCurrentProjectFile,
                                onImportProjectFile = onImportProjectFile,
                                setupFileActions = setupFileActions,
                                onExportDiagnosticBundle = onExportDiagnosticBundle,
                                onConfigureProvider = onReconfigureProvider,
                                onConnectFreeProvider = onConnectFreeProvider,
                                onDisconnectProvider = onDisconnectProvider,
                                distributedComputeState = distributedComputeState,
                                onSaveDistributedCompute = onSaveDistributedCompute,
                                onDisconnectDistributedCompute = onDisconnectDistributedCompute,
                                onRevokeComputeNode = onRevokeComputeNode,
                                crashReportingSetting = crashReportingSetting,
                                remoteAccessSetting = remoteAccessSetting,
                                platformLimits = platformLimits,
                                a2aServerSetting = a2aServerSetting,
                                localPlannerSetting = localPlannerSetting,
                                localOrchestrationSpecialistSetting = localOrchestrationSpecialistSetting,
                                onDeviceSmallTaskSetting = onDeviceSmallTaskSetting,
                                sections = parts,
                                compact = compact,
                                trailing = { section ->
                                    when (section) {
                                        KeeperSection.Connections -> {
                                            RepositoryConnections(
                                                connectedServiceIds = connectedRepositoryServiceIds,
                                                onConfigureService = onConfigureRepositoryService,
                                                onDisconnectService = onDisconnectRepositoryService,
                                                compact = compact,
                                            )
                                            LocalMcpHost.current?.let { host -> McpServerConnections(host, compact) }
                                        }
                                        KeeperSection.Compute -> ComputeDelegationScreen(
                                            runtimeState = runtimeState,
                                            distributedComputeState = distributedComputeState,
                                            onAssignWorkflow = onAssignWorkflowCompute,
                                            onAssignRole = onAssignRoleCompute,
                                            onAssignTask = onAssignTaskCompute,
                                            embedded = true,
                                        )
                                        KeeperSection.Projects -> LocalWorkflowLibraryHost.current?.let {
                                            CollectiveChatPart(it)
                                            PeerConsentPart(it)
                                        }
                                        KeeperSection.Delegations -> delegations?.let { DelegationsPart(it, compact) }
                                        KeeperSection.LocalAgents -> LocalAgentsPart()
                                        KeeperSection.ChatBots -> ChatBotsPart()
                                        // The self-improvement cycle is one of the schedules' jobs, so its proposals sit under them.
                                        KeeperSection.Schedules -> {
                                            SchedulesPart(compact)
                                            val roleHost = LocalWorkflowLibraryHost.current
                                            ImprovementPart(
                                                memoryLayer = memoryLayer,
                                                onSaveRoleInstructions = { roleId, instructions ->
                                                    val all = roleHost?.installedRoles().orEmpty()
                                                    val changed = all.map { if (it.id.value == roleId) it.copy(instructions = instructions) else it }
                                                    onSaveRoleCollectionNow?.invoke(changed) ?: onSaveRoleCollection(changed)
                                                },
                                            )
                                        }
                                        else -> Unit
                                    }
                                },
                                modifier = partModifier,
                            )
                    },
                    modifier = Modifier.fillMaxSize(),
                )

            }
        }
    }
    }
}

@Composable
private fun runtimeStatusLabel(state: ApplicationRuntimeState): String = when (state) {
    ApplicationRuntimeState.Loading -> stringResource(Res.string.nav_runtime_loading)
    is ApplicationRuntimeState.NoProject -> stringResource(Res.string.nav_runtime_no_project)
    is ApplicationRuntimeState.NoRun -> stringResource(Res.string.nav_runtime_no_run)
    is ApplicationRuntimeState.Live -> stringResource(Res.string.nav_runtime, state.presentation.run.status.label().uppercase())
    is ApplicationRuntimeState.Disconnected -> stringResource(Res.string.nav_runtime_disconnected)
    is ApplicationRuntimeState.ResumeFailed -> stringResource(Res.string.nav_runtime_resume_failed)
}

/** The first creature, in plan order, waiting on the keeper. */
internal fun firstCreatureNeedingYou(live: LiveWorkflowPresentation): String? =
    firstCreatureNeedingYou(live) { true }

/**
 * The first creature, in plan order, waiting on the keeper, preferring one whose wait is still
 * [unseen] (its Inbox key unread), so the badge walks through every waiting creature in turn.
 */
internal fun firstCreatureNeedingYou(live: LiveWorkflowPresentation, unseen: (String) -> Boolean): String? {
    val waiting = live.definition.tasks.filter { task -> live.run.taskRuns[task.id]?.let(::creatureNeedsYou) == true }
    return (waiting.firstOrNull { task -> inboxItemKeys(live.run, task.id.value).any(unseen) } ?: waiting.firstOrNull())?.id?.value
}

/** The hive's left edge: its rows of places and actions line up with the hive's own content. */
internal fun hiveGutter(compact: Boolean) = if (compact) 16.dp else 26.dp

/** The active swarm the runtime shows, or none while it is not awake (A2aDrifterShelf). */
private fun swarmRoles(state: ApplicationRuntimeState): List<RoleDefinition> = when (state) {
    is ApplicationRuntimeState.Live -> state.presentation.roles.toList()
    is ApplicationRuntimeState.NoRun -> state.roles
    is ApplicationRuntimeState.NoProject -> state.roles
    ApplicationRuntimeState.Loading,
    is ApplicationRuntimeState.Disconnected,
    is ApplicationRuntimeState.ResumeFailed,
    -> emptyList()
}

/**
 * The resting hive to keep after loading the stored hives: the remembered id while it still exists (or while the
 * load itself failed, [definitions] null, so a transient error never forgets it), else none.
 */
internal fun restingHiveAfterLoad(restingId: String, definitions: List<WorkflowDefinition>?): String =
    if (restingId.isBlank() || definitions == null || definitions.any { it.id.value == restingId }) restingId else ""

/** The last publish of the live run the tour read, so the next one can be read against it. Lives with the shell, not the run. */
internal class RunSeenByTour {
    var run: com.hereliesaz.geministrator.domain.WorkflowRun? = null
    var queenLines: Int = 0
    var disputeLines: Int = 0
}
