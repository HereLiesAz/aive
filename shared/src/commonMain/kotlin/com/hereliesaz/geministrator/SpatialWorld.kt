package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import com.hereliesaz.geministrator.domain.keeperName
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hereliesaz.conveyance.h2g2.menu.MenuNode
import com.hereliesaz.geministrator.azphalt.AzphaltPackageImportRequest
import com.hereliesaz.geministrator.azphalt.AzphaltStoreService
import com.hereliesaz.geministrator.distributed.ComputeDelegationTarget
import com.hereliesaz.geministrator.distributed.DistributedComputeConfiguration
import com.hereliesaz.geministrator.distributed.DistributedComputeUiState
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ROLE_COLLECTION_MARKER_ID
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.displayName
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.log.sessionScope
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.hive_pause_run
import com.hereliesaz.geministrator.resources.hive_resume_run
import com.hereliesaz.geministrator.resources.hive_stop_run
import com.hereliesaz.geministrator.resources.queen_say_missing_queen_away
import com.hereliesaz.geministrator.tour.TourOverlayHost
import com.hereliesaz.geministrator.tour.TourTargetId
import com.hereliesaz.geministrator.tour.tourEscapeKey
import com.hereliesaz.geministrator.tour.tourTarget
import com.hereliesaz.geministrator.workflow.ProgressiveDelegationStore
import com.hereliesaz.geministrator.workflow.SessionActivityFeeds
import com.hereliesaz.geministrator.workflow.TaskRerunRequest
import com.russhwolf.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** What the keeper decides about a plan before a swarm exists: the plan, and the answer that lets the launch go on (App.kt). */
internal class WorldPlanPrompt(val decision: com.hereliesaz.geministrator.orchestration.PlanDecision, val answer: (Boolean) -> Unit)

/**
 * The whole app: the 3D world and nothing around it. A live swarm is the hive, drawn by [SpatialHiveScreen]; with none, the world is
 * dark but for what to do next. The keeper's decisions (feed the hive, approve a plan, let the Antagonist take over, lift a spend
 * stop, rest or stop a swarm) open within the world, beside what they are about.
 */
@Composable
internal fun SpatialWorld(
    /** What an MCP server asks of the keeper mid-call (consent, input): cards in the world's Asks stack. */
    asks: WorldAsks?,
    runtimeState: ApplicationRuntimeState,
    memoryLayer: com.hereliesaz.geministrator.memory.MemoryLayerController?,
    onLaunchWorkflow: (String, String, RepositoryRef?, List<WorkflowRunId>, Boolean) -> Unit,
    onApproveTask: (String) -> Unit,
    onRejectPlan: (String) -> Unit,
    onResolveEscalation: (String, Boolean) -> Unit,
    onRerunFromTask: ((runId: WorkflowRunId, taskId: String) -> Unit)? = null,
    /** Forks the run from one tick of its journal with changed constraints ([ApplicationRuntime.forkFromTick]); null where the runtime cannot. */
    onForkFromTick: ((runId: WorkflowRunId, request: com.hereliesaz.geministrator.workflow.ForkRequest) -> Unit)? = null,
    /** The keeper's words to a working creature's session; null where the runtime cannot take them. */
    onMessageTask: ((taskId: String, text: String) -> Unit)? = null,
    /** Holds a creature's output from the steps after it, or releases it; null where the runtime cannot. */
    onHoldOutput: ((taskId: String, hold: Boolean) -> Unit)? = null,
    /** Choosing a repository for a first goal; null where there is nothing to choose from. */
    repositories: RepositoryPicker? = null,
    /** Picking files or a folder to put on a goal; null where there is no picker. */
    attach: (suspend (AttachmentKind) -> List<PromptAttachment>)? = null,
    onQueenSuggestion: (String, Boolean) -> Unit,
    onQueenTakeover: (com.hereliesaz.geministrator.queen.QueenTakeoverRef, Boolean) -> Unit,
    /** The keeper's verdict on a finished run; null where none is kept. */
    verdict: RunVerdictActions? = null,
    onLiftSpendStop: () -> Unit,
    onPauseRun: (Boolean) -> Unit,
    onStopRun: (WorkflowRunId) -> Unit,
    onLoadRunTimeline: suspend () -> List<WorkflowEvent>,
    /** Writes a UI event (a card the world showed, a widget the keeper changed) to the shown run's journal; null where none is kept. */
    onRecordUiEvent: UiEventRecorder? = null,
    onLoadEchoHistory: suspend (WorkflowRun) -> Map<RoleDefinitionId, Int>,
    onLoadMemoryAuthors: suspend (WorkflowRun) -> Map<String, Set<RoleDefinitionId>>,
    onLoadTrophicHistory: suspend (WorkflowRun) -> Map<RoleDefinitionId, Int>,
    onLoadSynapseUse: suspend (WorkflowRun) -> Map<Pair<String, String>, SynapseUse>,
    onLoadUsualPace: suspend (WorkflowRun) -> Map<com.hereliesaz.geministrator.domain.AgentProviderId, Long>,
    onLoadOperationalProfiles: suspend (WorkflowRun) -> Map<RoleDefinitionId, RoleProfile>,
    swarmMarks: com.hereliesaz.geministrator.workflow.improvement.SwarmMarks = com.hereliesaz.geministrator.workflow.improvement.SwarmMarks(),
    plan: WorldPlanPrompt?,
    notice: String?,
    onDismissNotice: () -> Unit,
    /** The hive is being set up: the queen beats while the objective is planned and the swarm made, before any run shows it. */
    settingUp: Boolean = false,
    /** What the queen is doing right now while the hive is set up (reading, researching, asking the planner); null when she is not. */
    launchStatus: String? = null,
    /** Where the planning of a reviewed launch has got to; the world draws its small hive (the planner, the reviewer's egg or the reviewer, the first step) while it lasts. */
    planningStage: com.hereliesaz.geministrator.orchestration.PlanningStage? = null,
    /** What the keeper can set, behind the gear; null where the platform offers nothing to set. */
    settings: SettingsActions? = null,
    /** What the HUD's Work and Train places do; null where the app gives none (they are then not drawn). */
    places: WorldPlaceActions? = null,
    /** Opens the saved hives again after they could not be opened (or are taking long). */
    onRetryStore: () -> Unit = {},
    /** Erases the damaged saved hives and opens again, after the keeper has said yes; null where the platform cannot. */
    onStartFresh: (() -> Unit)? = null,
    /** Saves the damaged data to a file of the keeper's choosing and says what happened; null where the platform cannot. */
    onSaveDamaged: (suspend () -> String)? = null,
    /** A saved file found with no hives here that this device did not sign; null when none waits for an answer. */
    heldProject: HeldProjectAsk? = null,
    modifier: Modifier = Modifier,
) {
        val liveWorkflow = (runtimeState as? ApplicationRuntimeState.Live)?.presentation
    val journalRun = liveWorkflow?.run
    val loadJournal by rememberUpdatedState(onLoadRunTimeline)
    // Refresh on a bounded cadence rather than on every render or progress tick.
    // Run/session matching prevents stale evidence leaking between hives.
    val runEvents by produceState<List<WorkflowEvent>>(emptyList(), journalRun?.id, journalRun?.status) {
        value = emptyList()
        val observed = journalRun ?: return@produceState
        do {
            value = try {
                // The usage the run recorded and the tasks it finished: all the spatial hive and the traits read from the journal.
                // All of this run's events: the chat log says the ones a person needs; the hive reads usage and finished steps from them.
                loadJournal().filter { it.workflowRunId == observed.id }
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
    val journalEvents = remember(runEvents) {
        runEvents.filter { it is ProviderUsageRecorded || it is com.hereliesaz.geministrator.events.TaskCompleted }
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
    val trophicBaseline by produceState<Pair<WorkflowRunId, Map<RoleDefinitionId, Int>>?>(null, journalRun?.id, swarmMarks) {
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
    val loadSynapses by rememberUpdatedState(onLoadSynapseUse)
    val synapseUse by produceState<Map<Pair<String, String>, SynapseUse>>(emptyMap(), journalRun?.id) {
        value = emptyMap()
        val observed = journalRun ?: return@produceState
        try {
            value = loadSynapses(observed)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Unread history draws every strand at its plain width.
        }
    }
    val loadPace by rememberUpdatedState(onLoadUsualPace)
    val usualPace by produceState<Map<com.hereliesaz.geministrator.domain.AgentProviderId, Long>>(emptyMap(), journalRun?.id) {
        value = emptyMap()
        val observed = journalRun ?: return@produceState
        try {
            value = loadPace(observed)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // With no history there is no usual pace, so nothing is called slow.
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
    val cumulativeTrophic = remember(journalRun, modelReports, trophicBaseline, swarmMarks) {
        val observed = journalRun
        val baseline = trophicBaseline
        if (observed != null && baseline?.first == observed.id) {
            TrophicHistory(balances = baseline.second, setThrough = observed.createdAtEpochMillis).advance(
                observed, modelReports, observed.id.value in swarmMarks.keeperPoor, swarmMarks.pointsOf(observed.id.value),
                observed.id.value in swarmMarks.queenPoor,
            ).setUpTo(queenSetsThrough(observed)).balances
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
    // Echo is advanced by the native core on Android and the desktop. If it cannot load, the swarm view shows no Echo and the
    // notice says why (a named reason, never a quiet substitute); other failures still throw.
    val echoOrNativeFailure: Result<Map<RoleDefinitionId, Int>> = remember(journalRun, modelReports, echoBaseline, memoryAuthors) {
        val observed = journalRun
        val baseline = echoBaseline
        if (observed != null && baseline?.first == observed.id) {
            try {
                Result.success(
                    EchoHistory(balances = baseline.second, setThrough = observed.createdAtEpochMillis)
                        .advance(observed, modelReports, memoryAuthors).setUpTo(queenSetsThrough(observed)).balances,
                )
            } catch (unavailable: NativeCoreUnavailable) {
                Result.failure(unavailable)
            }
        } else Result.success(emptyMap<RoleDefinitionId, Int>())
    }
    val cumulativeEcho = echoOrNativeFailure.getOrDefault(emptyMap())
    // The world is built by the native core too (the memory it draws); if that cannot load, the world says why instead of crashing.
    var worldNativeFailure by remember { mutableStateOf<String?>(null) }
    val nativeCoreNotice = (echoOrNativeFailure.exceptionOrNull()?.message ?: worldNativeFailure)?.let { plainFailureLine(it) }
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

    val backdrop = remember { WorldBackdrop() }
    var selectedTaskId by remember(liveWorkflow?.run?.id) { mutableStateOf<String?>(null) }
    var settingsOpen by remember { mutableStateOf(false) }
    val releaseCreature: (String) -> Unit = { id -> selectedTaskId = if (selectedTaskId == id) null else id }
    // The places beyond the swarm: which have something to do now, and the panel of the one that is open.
    val placeState = remember { WorldPlaceState() }
    // A package file handed to the app opens Evolve on the Store, where it is read and the keeper decides.
    LaunchedEffect(settings?.store?.pendingImport?.requestId) { if (settings?.store?.pendingImport != null) placeState.openEvolve(SettingsSection.Store) }
    var editorSeed by remember(places?.editor) { mutableStateOf<HiveEditorSeed?>(null) }
    var returnToOrchestrate by remember { mutableStateOf(false) }
    LaunchedEffect(placeState.open) { if (placeState.open != HudPlace.Swarm) returnToOrchestrate = false }
    // One dialog at a time: a place's opens over Settings' and shuts it.
    LaunchedEffect(placeState.open) { if (placeState.open != null) settingsOpen = false }
    // Children hatched and proposals made: what waits in Evolve's Decisions (the rail badges it).
    val proposalChanges = places?.proposalChanges?.collectAsState()?.value
    val offered by produceState(0 to emptyList<ProposalRow>(), places, liveWorkflow?.run?.id, liveWorkflow?.run?.status, placeState.revision, placeState.open, proposalChanges) {
        value = try {
            places?.children?.invoke().orEmpty().size to places?.proposals?.invoke().orEmpty()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            0 to emptyList()
        }
    }
    val trainTarget = remember(liveWorkflow, selectedTaskId) { liveWorkflow?.let { trainTargetOf(it, selectedTaskId) } }
    val decisionsNow = if (places == null) 0 else decisionsWaiting(offered.first, offered.second)
    val availablePlaces = buildSet {
        // The swarm's dialog always has something to do: the hives that come with the app can be started by name, and what was run can be opened.
        add(HudPlace.Swarm)
        // Memory: the view of the memory network with a live hive, and its settings whenever there are any.
        if (liveWorkflow != null || settings?.memory != null) add(HudPlace.Memory)
        if (places != null && trainTarget != null) add(HudPlace.Train)
        // Evolve holds every way into a model (the Sources), so it is always there; what hatched and what is proposed is on its Decisions screen.
        if (places != null || settings != null) add(HudPlace.Evolve)
    }
    SideEffect {
        placeState.available = availablePlaces
        if (placeState.open != null && placeState.open !in availablePlaces) placeState.open = null
    }
    // Everything the world remembers is set up before the hive editor takes its place below: whatever stood after that early return
    // would be forgotten while a hive is edited (the log, the timeline, the chat tree, the dialogs, what was typed).
    val driver = remember { SpatialCameraDriver() }
    val peerEvents by produceState<List<com.hereliesaz.geministrator.workflow.CognitiveEvent>>(emptyList(), places) {
        val source = places?.peerEvents ?: return@produceState
        while (true) {
            value = runCatching { source() }.getOrDefault(emptyList())
            delay(4_000)
        }
    }
    val disputesInProgress by remember(places) { places?.disputes ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList<DisputeInProgress>()) }.collectAsState()
    // What is asked of the keeper floats over the bottom of the world as frosted glass.
    val density = androidx.compose.ui.platform.LocalDensity.current
    // The prompts' top edge, measured up from the screen's bottom (LocalHudBottomInset): the inset the box stands on plus the box's content. One number for everyone.
    var promptsTop by remember { mutableStateOf(0.dp) }
    val dialogs = remember { DialogManager() }
    // The timeline: where the keeper has scrubbed to (null is the live run), and what the world shows there, read-only (a copy of the run as the
    // journal had it at that tick; nothing is stored). The chat tree's open nodes are one object shared with the rail.
    val scrub = remember { TimelineScrub() }
    val chatTreeState = remember { ChatTreeState() }
    LaunchedEffect(liveWorkflow?.run?.id) { scrub.live() }
    val scrubTick = scrub.tick
    val replayed = remember(liveWorkflow, runEvents, scrubTick) {
        if (scrubTick == null || liveWorkflow == null) null
        else runCatching { liveWorkflow.copy(run = replayedRun(liveWorkflow.run, com.hereliesaz.geministrator.workflow.replayRunAt(runEvents, scrubTick))) }.getOrNull()
    }
    val world: @Composable () -> Unit = {
        val planning = remember(planningStage) { planningStage?.let(::planningScene) }
        if (planning != null) {
            // The plan is being made: the planner and the reviewer are drawn as creatures, so the keeper sees who is at work (docs/Node-Creatures.md, Planning).
            SpatialHiveScreen(
                planning.definition, planning.run, planning.roles, selectedTaskId,
                onTaskSelected = { id -> selectedTaskId = if (selectedTaskId == id) null else id },
                driver = driver, settingUp = settingUp, onNativeCoreUnavailable = { worldNativeFailure = it },
            )
        } else if (liveWorkflow != null) {
            val seen = replayed ?: liveWorkflow
            SpatialHiveScreen(
                seen.definition, seen.run, seen.roles, selectedTaskId,
                onTaskSelected = { id -> selectedTaskId = if (selectedTaskId == id) null else id },
                driver = driver, settingUp = settingUp, onNativeCoreUnavailable = { worldNativeFailure = it },
            )
        } else {
            EmptyHive(settingUp = settingUp)
        }
    }
    val log = remember { WorldLog() }
    // What was saved is first written to the memory layer where it is not held yet, then the last lines Settings › Log asks for are put back.
    var logRestored by remember { mutableStateOf(false) }
    LaunchedEffect(log) {
        val saved = WorldLogKeeping.saved()
        val held = if (memoryLayer == null) saved else WorldLogKeeping.commitPending(saved) { note ->
            try { memoryLayer.bankKeeperMemory(note, "Chat log") != null } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (_: Exception) { false }
        }
        log.restore(WorldLogKeeping.toReload(held))
        logRestored = true
    }
    // What happened to the run that a person needs (a retry, a failure, an approval asked, an escalation) is said where they read.
    LaunchedEffect(runEvents, liveWorkflow) { log.eventsSaid(runEvents, liveWorkflow) }
    // The chat tree follows the world's selection (it opens and shows that creature's node), and selects a creature when one of its rows is opened.
    LaunchedEffect(selectedTaskId) { log.selectedId = selectedTaskId }
    androidx.compose.runtime.SideEffect { log.select = { id -> selectedTaskId = id } }
    // When the log is kept (Settings › Log) it is saved a moment after it changes; a newer change restarts the wait.
    androidx.compose.runtime.LaunchedEffect(log, logRestored) {
        if (!logRestored) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { log.lines.size to log.lines.lastOrNull() }.collectLatest {
            kotlinx.coroutines.delay(1_500)
            WorldLogKeeping.save(log.lines.toList())
        }
    }
    val mailbox = remember { WorldMailbox() }
    val refs = remember { RefNavigator() }
    refs.place = { placeState.open = it }
    refs.memory = { placeState.openMemory(it) }
    // The Hive crumb is the way back to the live run: it shuts the place panel, leaves any earlier tick the timeline is showing, and brings the camera to rest.
    refs.home = { placeState.open = null; log.goLatest(); scrub.live(); driver.send(SpatialCameraCommand.Centre) }
    val queenSelection = remember { QueenSelection() }
    val feedDraft = remember { FeedDraft() }
    LaunchedEffect(liveWorkflow?.run?.id) { feedDraft.forRun(liveWorkflow?.run?.id) }

    val reshapeScope = rememberLoggedScope()
    val copy = editorSeed
    val editor = places?.editor
    if (copy != null && editor != null) {
        CompositionLocalProvider(LocalWorldBackdrop provides backdrop) {
            HiveDependencyEditor(copy, editor,
                // A copy opened from a creature's card goes back to that creature, not to the list of hives.
                onCancel = { if (copy.start == null) { returnToOrchestrate = true; placeState.open = HudPlace.Swarm }; editorSeed = null },
                onSaved = { returnToOrchestrate = true; placeState.open = HudPlace.Swarm; editorSeed = null },
                modifier = modifier.worldGround(),
            )
        }
        return
    }
    CompositionLocalProvider(
        LocalPeerEvents provides peerEvents,
        LocalDisputesInProgress provides disputesInProgress,
        LocalReleaseCreature provides releaseCreature,
        LocalWorldPlace provides placeState,
        LocalSpatialHiveMemory provides memoryLayer,
        LocalModelUsageReports provides modelReports,
        LocalSpatialRunEvents provides journalEvents,
        LocalUiEventRecorder provides onRecordUiEvent,
        LocalSpatialCreatureActions provides remember(onApproveTask, onRejectPlan, onResolveEscalation, onRerunFromTask, onMessageTask, onHoldOutput, onForkFromTick, editor, liveWorkflow, runEvents) {
            val liveRunId = liveWorkflow?.run?.id
            SpatialCreatureActions(
                approve = onApproveTask, rejectPlan = onRejectPlan, resolveEscalation = onResolveEscalation,
                rerunFrom = if (onRerunFromTask != null && liveRunId != null) { taskId -> onRerunFromTask(liveRunId, taskId) } else null,
                message = onMessageTask, hold = onHoldOutput,
                fork = if (onForkFromTick == null) null else { taskId ->
                    com.hereliesaz.geministrator.workflow.tickBeforeStart(runEvents, TaskDefinitionId(taskId))?.let { tick ->
                        scrub.scrubTo(tick, com.hereliesaz.geministrator.workflow.lastTick(runEvents))
                        scrub.forking = scrub.tick != null
                    }
                },
                canFork = { taskId -> com.hereliesaz.geministrator.workflow.tickBeforeStart(runEvents, TaskDefinitionId(taskId)) != null },
                reshape = if (editor == null || liveWorkflow == null) null else { taskId, verb ->
                    reshapeScope.launch {
                        val every = try {
                            editor.roles()
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (failure: Exception) {
                            appLog("SpatialWorld", "Reading the roles for a copy failed: ${failure.message}")
                            emptyList()
                        }
                        editorSeed = HiveEditorSeed(
                            liveWorkflow.run.definitionSnapshot ?: liveWorkflow.definition,
                            (every + liveWorkflow.roles).distinctBy { it.id }, HiveEditorStart(TaskDefinitionId(taskId), verb),
                        )
                    }
                },
            )
        },
        LocalCumulativeEcho provides cumulativeEcho,
        LocalCumulativeTrophic provides cumulativeTrophic,
        LocalSynapseUse provides synapseUse,
        LocalUsualPace provides usualPace,
        LocalSwarmMarks provides swarmMarks,
        LocalOperationalTraits provides traitsByRole,
        // The HUD's gear opens Settings, where the platform gives anything to set.
        LocalSourcesOpener provides (if (settings != null) ({ settingsOpen = !settingsOpen; if (settingsOpen) placeState.open = null }) else null),
        LocalSettingsOpen provides settingsOpen,
        LocalDecisionsWaiting provides decisionsNow,
    ) {
        val prompts: @Composable (Modifier, Dp) -> Unit = { placed, chatWidth ->
            WorldPrompts(
                liveWorkflow = liveWorkflow, plan = plan, notice = notice ?: nativeCoreNotice, log = log, draft = feedDraft, onDismissNotice = onDismissNotice,
                onLaunch = { objective, continues, repository ->
                    // A first feeding has no project yet: the hive is named after what it was asked to do.
                    val project = liveWorkflow?.project.takeIf { continues.isNotEmpty() }
                    onLaunchWorkflow(project?.name ?: worldProjectName(objective), objective, repository, continues, feedDraft.requireReview)
                },
                onQueenSuggestion = onQueenSuggestion, onQueenTakeover = onQueenTakeover, onLiftSpendStop = onLiftSpendStop,
                verdict = verdict,
                onPauseRun = onPauseRun, onStopRun = onStopRun,
                settings = settings, settingsOpen = settingsOpen, onSettingsOpen = { settingsOpen = it }, onFixSources = { placeState.openEvolve(SettingsSection.Sources) }, asks = asks, repositories = repositories, attach = attach,
                launchStatus = launchStatus,
                dialogsApart = isDesktopApp(), chatMaxWidth = chatWidth,
                // What the keeper is asked keeps clear of the system bars, the camera cutout and the keyboard, whether or not they are showing.
                modifier = placed.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            )
        }
        // The rail of places is there whenever there is somewhere else to go: always once a run is on, else when something else is on offer.
        val railShown = liveWorkflow != null || availablePlaces.size > 1 || settings != null
        // Before the first feeding there is no run to draw: the world is still the water, never a hole in the screen.
        CompositionLocalProvider(LocalWorldBackdrop provides backdrop, LocalHudBottomInset provides promptsTop, LocalDialogs provides dialogs, LocalWorldMailbox provides mailbox, LocalRefNavigator provides refs, LocalQueenSelection provides queenSelection, LocalWorldLog provides log,
            LocalChatTreeState provides chatTreeState, LocalTimelineScrub provides scrub, LocalTimelineLast provides com.hereliesaz.geministrator.workflow.lastTick(runEvents)) {
            // Back (Android) and Escape (desktop, web) close the topmost surface over the world, one at a time; with none open they are left alone.
            // A surface showing a page of its own steps back out of it first.
            val placeShown = placeState.open != null && (places != null || settings != null)
            val backSurface = surfaceToClose(
                dockedDialog = dialogs.open.any { it != DialogId.Search }, place = placeShown, settings = settingsOpen && settings != null,
                queen = queenSelection.open && settings?.queen != null, creature = selectedTaskId != null,
            )
            // The tour has its own Back and Escape; while it shows, it has them.
            val tourShowing = com.hereliesaz.geministrator.tour.TourController.let { it.active || it.closingOpen }
            val closeTopmost: () -> Unit = {
                when (backSurface) {
                    // The memory search is a window in the left column that is not shut; it stays while the Memory place is on.
                    BackSurface.DockedDialog -> dialogs.open.lastOrNull { it != DialogId.Search }?.let { if (!dialogs.back(it)) dialogs.close(it) }
                    BackSurface.Place -> if (!dialogs.back(BackSurface.Place)) placeState.open = null
                    BackSurface.Settings -> if (!dialogs.back(BackSurface.Settings)) settingsOpen = false
                    BackSurface.Queen -> if (!dialogs.back(BackSurface.Queen)) queenSelection.open = false
                    BackSurface.Creature -> selectedTaskId = null
                    null -> Unit
                }
            }
            // A key reaches only what has the keyboard, so the world's root takes it when a surface opens (a field the keeper then taps still gets it back).
            val backFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(backSurface != null) { if (backSurface != null) runCatching { backFocus.requestFocus() } }
            // Where the world is a canvas behind Compose's, nothing here may paint over it.
            Box(
                modifier.fillMaxSize().worldGround().tourEscapeKey()
                    .closeOnEscape(enabled = !tourShowing && backSurface != null, close = closeTopmost)
                    .focusRequester(backFocus).focusable(),
            ) {
                PlatformBackHandler(enabled = backSurface != null && !tourShowing) { closeTopmost() }
                Box(Modifier.fillMaxSize().tourTarget(TourTargetId.HIVE_CREATURES)) { world() }
                // The saved hives are being opened, or could not be: said in the glass, with a way on.
                StartupNoticeCard(runtimeState, onRetryStore, onStartFresh, onSaveDamaged, Modifier.align(Alignment.Center))
                heldProject?.let { HeldProjectCard(it, Modifier.align(Alignment.Center)) }
                // The run's timeline: a rail down the left edge, under the breadcrumbs. On a phone or tablet it stops at the top of the chat and fades behind it
                // (promptsTop is where the prompts end, from the screen's bottom); on a desktop window the chat is a column of its own, so it runs the full edge.
                // On a phone or tablet an open panel has the whole width, so the rail stands aside for it.
                if (liveWorkflow != null && (isDesktopApp() || backSurface == null)) BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only((if (isDesktopApp()) WindowInsetsSides.Horizontal + WindowInsetsSides.Top + WindowInsetsSides.Bottom else WindowInsetsSides.Horizontal + WindowInsetsSides.Top)))) {
                    val layout = if (isDesktopApp()) TimelineLayout.Desktop else TimelineLayout.Immersive
                    val bounds = timelineBounds(layout, railShown, promptsTop)
                    if (bounds.shown(maxHeight)) RunTimeline(
                        liveWorkflow, runEvents, scrub,
                        Modifier.align(androidx.compose.ui.AbsoluteAlignment.TopLeft).padding(top = bounds.top).height(bounds.height(maxHeight)),
                    )
                }
                // What is known about the selected event and, asked for from there, the form that forks from its tick.
                val event = scrub.inspected
                val forkAt = scrub.tick
                val forking = scrub.forking && forkAt != null && liveWorkflow != null && onForkFromTick != null
                if (event != null || forking) PresentDialog(DialogId.Fork, { scrub.forking = false; scrub.inspected = null }) {
                    if (forking) {
                        TimelineForkCard(liveWorkflow!!, forkAt!!, onFork = { request -> scrub.live(); onForkFromTick!!(liveWorkflow.run.id, request) }, onCancel = { scrub.forking = false })
                    } else if (event != null) {
                        TimelineEventCard(
                            event, com.hereliesaz.geministrator.workflow.lastTick(runEvents),
                            onFork = if (forkAt != null && onForkFromTick != null) ({ scrub.forking = true }) else null,
                            onClose = { scrub.inspected = null },
                        )
                    }
                }
                // Before the first feeding the HUD is its chrome: the name, where the keeper is, and the view's own globe.
                if (liveWorkflow == null) IdleHud(
                    HudPlace.entries.filter { it in availablePlaces }, placeState.open ?: HudPlace.Swarm,
                    { place -> placeState.toggle(place) }, Modifier.fillMaxSize(),
                )
                // The open place's panel floats above the places and the prompts.
                val open = placeState.open
                if (open != null && (places != null || settings != null)) {
                    val panel: @Composable (Modifier) -> Unit = { placed -> WorldPlacePanel(
                        open, places, settings, liveWorkflow?.run?.id, trainTarget, onClose = { placeState.open = null },
                        onEditHive = { seed -> editorSeed = seed; placeState.open = null },
                        startInOrchestrate = returnToOrchestrate, modifier = placed,
                    ) }
                    // On a phone the dialogs share one dock that sizes and stacks them (DialogManager); a window has room beside each other.
                    // On a desktop window they stand in the side columns (below), not over the chat in the middle.
                    if (!isDesktopApp()) PresentDialog(DialogId.Place, { placeState.open = null }) { panel(Modifier) }
                }
                // A desktop window has three columns: the popup windows at the left (the open place, then the windows the world holds: a creature's card,
                // a note, the camera's controls, the memory search), the chat alone in the middle, and the dialogs that hold lists of options at the right
                // (Settings, what waits on the keeper, the queen's card). Each side column shares its own height among what stands in it, so another
                // dialog resizes the others; neither makes room for the chat, only for the rail of places and the system bar under it.
                if (isDesktopApp()) BoxWithConstraints(Modifier.fillMaxSize()) {
                    val sideWidth = desktopColumnWidths(maxWidth).side
                    val columnBottom = desktopColumnBottom(railShown)
                    val systemBottom = WindowInsets.systemBars.only(WindowInsetsSides.Bottom)
                    val openPlace = placeState.open
                    val placeShown = openPlace != null && (places != null || settings != null)
                    // Every window stands in the column it likes (popup windows left, list dialogs right) unless that column is pressed and the other has room:
                    // then the newest moves over, and back when there is room again (placeDesktopItems). Each is drawn once, so it keeps its state when it moves.
                    val queenOptions = settings?.queen
                    val slots = buildList {
                        // What waits on the keeper and Settings are two windows, so each has its own share of the column and its own scroll.
                        add(DesktopSlot("prompts", ColumnSide.Right) {
                            WorldPromptDialogs(
                                liveWorkflow = liveWorkflow, plan = plan,
                                asks = asks, onQueenSuggestion = onQueenSuggestion, onQueenTakeover = onQueenTakeover,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        })
                        if (settings != null && settingsOpen) add(DesktopSlot("settings", ColumnSide.Right) {
                            SettingsPanel(settings, onClose = { settingsOpen = false }, modifier = Modifier.fillMaxWidth())
                        })
                        if (placeShown) add(DesktopSlot("place", ColumnSide.Left) {
                            WorldPlacePanel(
                                openPlace!!, places, settings, liveWorkflow?.run?.id, trainTarget, onClose = { placeState.open = null },
                                onEditHive = { seed -> editorSeed = seed; placeState.open = null },
                                // The panel is measured with a bounded height and scrolls inside it (a scroll inside a scroll throws).
                                startInOrchestrate = returnToOrchestrate, modifier = Modifier.fillMaxWidth(),
                            )
                        })
                        for (id in dialogs.open) add(DesktopSlot("window-" + id.name, ColumnSide.Left) {
                            CompositionLocalProvider(LocalDockedDialog provides id) { dialogs.contentOf(id)?.invoke() }
                        })
                        // The queen's card: her options, where she was selected (idle or live).
                        if (queenSelection.open && queenOptions != null) add(DesktopSlot("queen", ColumnSide.Right) {
                            QueenCard(queenOptions, onClose = { queenSelection.open = false }, modifier = Modifier.fillMaxWidth(), mood = queenMood(liveWorkflow?.queen.orEmpty()))
                        })
                    }
                    DesktopSideColumns(
                        slots, sideWidth,
                        Modifier.fillMaxSize().windowInsetsPadding(systemBottom).padding(start = DESKTOP_EDGE, end = DESKTOP_EDGE, top = hudBandBottom(true), bottom = columnBottom),
                    )
                }
                // What is asked of the keeper stands on the rail of places, which is part of the height the HUD keeps clear of.
                // The prompts' bottom edge is one thing, read at layout time (never from a composition-time copy that lags the keyboard): the keyboard's top when it is
                // open, else the rail of places over the system bars (promptsBottomInsets). The box stands a fixed 16dp above it, whatever the chat or the dialogs measure;
                // the chat and the dialogs flow above the box. The size reported is the whole box with its inset (promptsTop), and the dock, the HUD, the timeline and the tour all stand on that.
        val railPad = if (railShown) HUD_RAIL_HEIGHT else 0.dp
        val promptsInsets = promptsBottomInsets(railPad)
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { promptsTop = with(density) { it.height.toDp() } }.windowInsetsPadding(promptsInsets)) {
                    // On a desktop window the chat is the middle column alone: its width leaves the two side columns theirs (desktopColumnWidths).
                    if (isDesktopApp()) BoxWithConstraints(Modifier.fillMaxWidth()) { prompts(Modifier.align(Alignment.BottomCenter), desktopColumnWidths(maxWidth).chat) }
                    else prompts(Modifier.align(Alignment.BottomCenter), DESKTOP_CHAT_MAX)
                }
                // The tutorial the hive writes for the keeper: a ring round the real control and a card beside it. Nothing while none runs.
                TourOverlayHost()
                // The queen's card: her options, where she was selected (idle or live).
                val queenOptions = settings?.queen
                if (queenSelection.open && queenOptions != null) {
                    // On a desktop window it stands in the right column with the other dialogs (above), not over the chat.
                    if (!isDesktopApp()) PresentDialog(DialogId.Queen, { queenSelection.open = false }) { QueenCard(queenOptions, onClose = { queenSelection.open = false }, mood = queenMood(liveWorkflow?.queen.orEmpty())) }
                }
                // The dock stands below the HUD's top band (belowHudBand) and above the prompts.
                if (!isDesktopApp()) DialogDock(
                    dialogs,
                    Modifier.align(Alignment.BottomCenter).belowHudBand().padding(start = ChatMargins.OUTER, end = ChatMargins.OUTER, bottom = promptsTop + ChatMargins.OUTER).widthIn(max = 440.dp).fillMaxWidth().fillMaxHeight(),
                )
            }
        }
    }
}

/** The creature the Train place would train: the selected one, when it is an agent with a role of its own. Null otherwise. */
internal fun trainTargetOf(presentation: LiveWorkflowPresentation, selectedTaskId: String?): TrainTarget? {
    val task = presentation.definition.tasks.firstOrNull { it.id.value == selectedTaskId } ?: return null
    val roleId = task.roleId ?: (task.executor as? com.hereliesaz.geministrator.domain.TaskExecutor.RoleAgent)?.roleId ?: return null
    val role = presentation.roles.firstOrNull { it.id == roleId } ?: return null
    if (role.executionSource != com.hereliesaz.geministrator.domain.RoleExecutionSource.Agent) return null
    return TrainTarget(role.id.value, role.keeperName())
}

/** The name of the project a first feeding creates: the first few words of the objective, trimmed to a short line; never empty. */
internal fun worldProjectName(objective: String): String {
    val words = objective.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(5).joinToString(" ")
    val line = if (words.length > 40) words.take(40).trimEnd() else words
    return line.ifEmpty { "New hive" }
}

/**
 * What is behind the HUD. Where the world is drawn by Compose it is the water's colour; where it is a canvas laid behind Compose's (the web)
 * the Compose canvas is cleared to transparent here, because it starts opaque white and would hide the world (seen in Chromium).
 */
private fun Modifier.worldGround(): Modifier =
    if (spatialSurfaceIsBehindCompose()) drawBehind { drawRect(Color.Transparent, blendMode = BlendMode.Clear) }
    else background(WorldWater)

private const val IDLE_DISTANCE = 7.2f
private val IDLE_TILT = kotlin.math.atan(1.8f / 7f)

/** Before the first feeding there is no run to draw: the queen and the water, slowly turning, so the world is never a blank screen. */
@Composable
private fun EmptyHive(settingUp: Boolean, modifier: Modifier = Modifier) {
    if (!spatialHiveSupported) return
    val queenSelection = LocalQueenSelection.current
    val queen = remember { SpatialRenderBody("queen", SpatialPoint.Origin, spatialSeed("queen"), "Nucleus", "Idle", 0f, .42f) }
    val frame = remember(queen) { SpatialRenderFrame(listOf(queen), emptyList(), emptyList(), substrateSeed = 7, quality = defaultSpatialQuality()) }
    var turn by remember { mutableStateOf(0f) }
    // The keeper's own drag adds to the slow turn: left and right swing the view round the queen, up and down tilt it; a pinch or the wheel closes in.
    var swing by remember { mutableStateOf(0f) }
    var tilt by remember { mutableStateOf(IDLE_TILT) }
    var near by remember { mutableStateOf(1f) }
    val still = AzphaltMotion.reduceMotion
    LaunchedEffect(still) {
        if (still) return@LaunchedEffect
        // One turn in about seven minutes (it was one in a minute and a quarter, which read as the world spinning).
        // The turn adds up from frame to frame, so the keeper's range changes its speed without jumping the view.
        var last = 0L
        while (true) withFrameNanos { now ->
            if (last != 0L) turn += (now - last) / 1_000_000_000f * .015f * AzphaltMotion.motionScale
            last = now
        }
    }
    // While the hive is being made the queen beats, so the keeper sees that something is happening (reduced motion keeps her still). Her beat is
    // the swarm's own step (SpatialLiveSwarm.kt), the same call the live hive makes: a fresh swarm each time it starts, so the beat begins at 0.
    val beating = settingUp && !still
    val swarm = remember(beating) { openLiveSwarm() }
    DisposableEffect(swarm) { onDispose { swarm.close() } }
    var lights by remember { mutableStateOf(emptyList<SpatialLight>()) }
    LaunchedEffect(swarm) {
        lights = emptyList()
        if (!beating) return@LaunchedEffect
        val world = SwarmWorld(null, emptyMap(), queen.id, frame, emptyList(), RunSignals.None, settingUp = true, editingCopy = false, motionScale = 1f)
        var previous = 0L
        while (true) withFrameNanos { now ->
            val elapsed = if (previous == 0L) 0f else ((now - previous) / 1_000_000_000f).coerceIn(0f, .1f)
            previous = now
            // A native core that is missing is named by the hive's own path; the empty hive's queen is simply dark until then.
            lights = swarm.stepOrNativeFailure(currentEpochMillis(), elapsed, false, world).getOrNull()?.lights.orEmpty()
        }
    }
    val azimuth = turn + swing
    val reach = IDLE_DISTANCE * near
    val camera = SpatialRenderCamera(
        SpatialPoint(kotlin.math.sin(azimuth) * kotlin.math.cos(tilt) * reach, kotlin.math.sin(tilt) * reach, kotlin.math.cos(azimuth) * kotlin.math.cos(tilt) * reach),
        SpatialPoint.Origin, false, motionPhase = turn,
    )
    SpatialHiveSurface(
        frame, camera,
        onInput = { input ->
            when (input.type) {
                "orbit" -> { swing += input.x * .006f; tilt = (tilt + input.y * .006f).coerceIn(-1.2f, 1.2f) }
                "zoom" -> near = (near * input.x).coerceIn(.45f, 1.6f)
                // The queen is selectable before anything runs: a tap on her opens her card, a tap elsewhere shuts it.
                "agent" -> queenSelection?.open = true
                "empty" -> queenSelection?.open = false
            }
        },
        modifier = modifier.fillMaxSize(), lights = lights, moverOffsets = emptyList(),
    )
}

/** Up to when the queen's settings of Echo and reserve show on [run]: to its end, or all of them while it lives. */
private fun queenSetsThrough(run: WorkflowRun): Long = when (run.status) {
    com.hereliesaz.geministrator.domain.WorkflowRunStatus.Completed,
    com.hereliesaz.geministrator.domain.WorkflowRunStatus.Failed,
    com.hereliesaz.geministrator.domain.WorkflowRunStatus.Cancelled,
    -> run.updatedAtEpochMillis
    else -> Long.MAX_VALUE
}
