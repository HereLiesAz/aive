package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.hive_inspect_strand
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import com.hereliesaz.geministrator.tour.TourTargetId
import com.hereliesaz.geministrator.tour.tourTarget
import androidx.compose.ui.unit.dp
import com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationship
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.memory.BridgeGap
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryNodeId
import com.hereliesaz.geministrator.memory.webBridgesNatively
import com.hereliesaz.geministrator.memory.webLayoutNatively
import com.hereliesaz.geministrator.memory.WebGraph
import com.hereliesaz.geministrator.memory.WebNote
import com.hereliesaz.geministrator.resources.Res
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import com.hereliesaz.geministrator.resources.spatial_action_approve
import com.hereliesaz.geministrator.resources.spatial_action_reject_plan
import com.hereliesaz.geministrator.resources.spatial_action_retry
import com.hereliesaz.geministrator.resources.spatial_action_stop
import com.hereliesaz.geministrator.resources.spatial_memory_view
import com.hereliesaz.geministrator.resources.spatial_quality_balanced
import com.hereliesaz.geministrator.resources.spatial_quality_cinematic
import com.hereliesaz.geministrator.resources.spatial_source_feeds
import com.hereliesaz.geministrator.resources.spatial_source_finished
import com.russhwolf.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** Reuses the live memory controller. Never changes its selected bank to follow the hive. */
internal val LocalSpatialHiveMemory = staticCompositionLocalOf<MemoryLayerController?> { null }

private data class SpatialMemoryRead(
    val geometry: SpatialMemoryProjection,
    /** How many notes the web has. Their text stays on disk until one is opened. */
    val size: Int,
    /** What the burst of a finished task is made from: the episodes the run's tasks made, and the notes made from those. */
    val episodes: List<com.hereliesaz.geministrator.memory.HiveEpisode> = emptyList(),
    val made: List<com.hereliesaz.geministrator.memory.WebHead> = emptyList(),
    /** The graph the world draws: what the bridge cards' gaps are found in (`BridgeCards.kt`). */
    val graph: WebGraph,
)

/** The run's own journal (the task completions and usage it recorded), for the light of a finished task. Empty until it loads. */
internal val LocalSpatialRunEvents = staticCompositionLocalOf<List<com.hereliesaz.geministrator.events.WorkflowEvent>> { emptyList() }

/** Owns the scene session, camera, and validated presentation inputs. Runtime work stays in existing callers. */
@Composable
internal fun SpatialHiveField(
    projection: WorkflowTerrariumProjection,
    relationships: List<H2g2TerrariumRelationship>,
    tissue: TissueScene,
    run: WorkflowRun,
    selected: String?,
    onAgent: (String) -> Unit,
    onEmpty: () -> Unit,
    onFailure: () -> Unit,
    modifier: Modifier = Modifier,
    /** The controls bar's camera buttons, and where Zoom out goes once the world is as wide as it gets. Null when nothing drives it. */
    driver: SpatialCameraDriver? = null,
    onWidest: () -> Unit = {},
    /** The hive is being set up (a launch is planning and making the swarm): the queen beats though the run is not under way yet. */
    settingUp: Boolean = false,
    editingCopy: Boolean = false,
    previewStrand: Pair<String, String>? = null,
    onStrand: ((String) -> Unit)? = null,
    /** The native core could not build the world: its named reason, to show the keeper (the world is not drawn some other way). */
    onNativeCoreUnavailable: (String) -> Unit = {},
) {
    val controller = LocalSpatialHiveMemory.current.takeUnless { editingCopy }
    key(run.id, controller) {
        val revision = controller?.webRevision?.collectAsState()?.value ?: 0L
        // Pin on touch (docs/Memory-Web.md): the hold on the notes around a touched note or bridge card, and the one extra layout owed after it.
        val layoutPin = remember { LayoutPin() }
        var settleBump by remember { mutableStateOf(0) }
        // The run's tasks as the bank names them: their episodes and notes are what a finished task releases.
        val taskRunIds = remember(run) { run.taskRuns.values.map { it.id.value }.sorted() }
        val memory by produceState<SpatialMemoryRead?>(null, controller, revision, settleBump, taskRunIds) {
            val source = controller ?: return@produceState
            try {
                // Opening the bank reads the store (SQLite), and this runs at every change of the web's revision: off the main thread, with the rest.
                value = withContext(Dispatchers.Default) {
                    // One crossing: the graph the world draws and what this run's tasks made. A note's text is read when it is opened.
                    val web = source.hiveWebForRun(run.id.value, taskRunIds)
                    val prepared = web.spatial
                    // An approximate layout from the one sleep made, if there is one close enough to this web (docs/architecture/SLEEP.md); else it is computed here.
                    val finished = source.cachedMycelialLayout(run.id.value, prepared)
                        ?: prepared.takeIf { it.nodes.isNotEmpty() }?.let { memoryWeb ->
                            // None close enough: compute it here and keep it, so the next hive finds one.
                            webLayoutNatively(memoryWeb, iterations = spatialLayoutIterations(memoryWeb.nodes.size))
                                .also { source.saveMycelialLayout(run.id.value, it) }
                        }
                    SpatialMemoryRead(
                        projectSpatialMemory(prepared, finished?.let { layoutPin.apply(it, currentEpochMillis()) }), web.size,
                        web.episodes, web.made, prepared,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (unavailable: NativeCoreUnavailable) {
                // The layout is Rust's: name the reason to the keeper, the network is not drawn some other way.
                onNativeCoreUnavailable(unavailable.message.orEmpty())
                value = null
            } catch (failure: Exception) {
                // The world is drawn without its memory network, and until now nothing said why.
                appLog("Memory web", "The memory network could not be read for this hive: ${failure::class.simpleName}: ${failure.message}".take(300))
                value = null
            }
        }
        val settings = remember { Settings() }
        val layout = remember(settings) { SpatialHiveLayoutStore(settings) }
        val store = remember(settings) { SpatialTissueStore(settings) }
        val emptyMemory = remember { SpatialMemoryProjection(emptyList(), emptyList()) }
        val scene = remember(projection, relationships, tissue, run, memory) {
            projectSpatialHive(projection, relationships, tissue, run, layout, memory?.geometry ?: emptyMemory, persistLayout = !editingCopy)
        }
        var journal by remember { mutableStateOf(SpatialTissueJournal(run.id.value)) }
        LaunchedEffect(scene.runId, scene.creatures.map { it.id }) {
            if (editingCopy) return@LaunchedEffect
            try {
                // The persisted sequence distinguishes actual openings and newly visible sites.
                val previous = store.load(scene.runId)
                journal = store.advance(scene, "opening:" + previous.events.size)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onFailure()
            }
        }
        // The run's own records, drawn as light (SpatialSignals.kt, SpatialLights.kt): none of it is evidence of anything. All of it is read in
        // one call into Rust when a record changes. A finished task bursts once all its context has been parsed into memory, and pulses until then.
        val reports = LocalModelUsageReports.current
        val runEvents = LocalSpatialRunEvents.current
        val signalsOrFailure = remember(run, reports, runEvents, memory) {
            runSignalsOrNativeFailure(run, reports, runEvents, memory?.let { RunMemory(it.episodes, it.made) })
        }
        val signals = signalsOrFailure.getOrNull() ?: RunSignals.None
        // The gaps a card is drawn across: between the web's dense clusters, and between two specialists whose handoff goes round and round
        // (BridgeHandoffs.kt). Found again when the web changes or a handoff does.
        val peerNotes = LocalPeerEvents.current
        val handoffs = remember(run, peerNotes, runEvents, signals) { handoffSignals(run, peerNotes, runEvents, signals) }
        val bridges by produceState(emptyList<BridgeGap>(), memory, handoffs) {
            value = memory?.graph?.let { graph -> noteRead { webBridgesNatively(graph, handoffs) } }.orEmpty()
        }
        val bridgeTitles = remember(memory, bridges) {
            val between = bridges.flatMapTo(HashSet()) { it.a.nodeIds + it.a.hub + it.b.nodeIds + it.b.hub }
            memory?.graph?.nodes.orEmpty().filter { it.id in between }.associate { it.id to it.title }
        }
        val motionScale = AzphaltMotion.motionScale
        var clock by remember { mutableStateOf(currentEpochMillis()) }
        // The swarm's per-frame render state (SpatialLiveSwarm.kt): the clocks live in Rust and advance in one call a frame; this is the last answer.
        val swarm = remember { openLiveSwarm() }
        DisposableEffect(swarm) { onDispose { swarm.close() } }
        var snapshot by remember { mutableStateOf(SwarmSnapshot.Rest) }
        var swarmFailure by remember { mutableStateOf<String?>(null) }
        // Where a note stands, drawn or not: one looked at from a list may be among those the drawing budget left out until the world looks there.
        fun standingAt(note: String): SpatialPoint? = memory?.geometry?.spores?.firstOrNull { it.id == note }?.position
        // The memory clerks (tardigrades) have two animations: collecting a finished creature's spores, and walking up and down the network
        // otherwise. The renderer places each every frame from the clock; the world is rebuilt only when the set of clerks changes.
        // Reduced motion shows none.
        var swarmFocusId by remember { mutableStateOf<String?>(null) }
        // What the world is built with when the keeper has not asked for Cinematic: the device's default to begin with, then what it can bear
        // (it steps down if it cannot keep up, and a smooth phone with the memory to spare steps up): see AdaptiveQuality.
        val adaptiveQuality = remember { AdaptiveQuality(defaultSpatialQuality()) }
        var normalQuality by remember { mutableStateOf(defaultSpatialQuality()) }
        var quality by remember { mutableStateOf(normalQuality) }
        var hudDrag by remember { mutableStateOf(HudDrag.Orbit) }
        var grabbed by remember { mutableStateOf<SpatialPoint?>(null) }
        var grabbedFrom by remember { mutableStateOf(0f to 0f) }
        var memoryId by remember { mutableStateOf<String?>(null) }
        // The open note, read from the bank when it is opened and again when the bank has changed.
        val openNote by produceState<WebNote?>(null, controller, memoryId, memory) {
            val id = memoryId
            val source = controller
            value = if (id == null || source == null) null else noteRead { source.webNoteForRun(run.id.value, id) }
        }
        // What the open note said before it was reworded; only a memory has a history, not a habit, a chat or a tag's group.
        val openHistory by produceState<Pair<String, List<String>>?>(null, controller, memoryId, memory) {
            val note = memoryId?.takeIf { it.startsWith(MEMORY_NOTE) } ?: return@produceState
            val source = controller ?: return@produceState
            val id = MemoryNodeId(note.removePrefix(MEMORY_NOTE))
            value = note to noteRead { source.history(run.id.value, id).filter { it.id != id }.map { it.text } }.orEmpty()
        }
        // The titles of the notes the run's models were given.
        val givenIds = remember(signals) { signals.uses.map { it.sporeId }.distinct().sorted() }
        val givenTitles by produceState(emptyMap<String, String>(), controller, memory, givenIds) {
            controller?.let { source -> value = noteRead { source.webTitlesForRun(run.id.value, givenIds) }.orEmpty() }
        }
        // A selected note, not a creature, is what is marked while one is open.
        val marked = if (memoryId != null) null else (listOf(scene.nucleus) + scene.creatures).firstOrNull { it.id == swarmFocusId }
        val marker = marked?.let { SelectionMarker("marker:" + it.id, spatialSeed("marker"), it.position, 1.35f * when (it.form) {
            SpatialForm.Nucleus -> .65f
            SpatialForm.Site -> .19f
            SpatialForm.Antagonist -> .9f
            SpatialForm.Egg, SpatialForm.WitheredEgg -> .4f
            else -> .43f + (it.morphologySeed and 255) / 255f * .2f
        }) }
        // A selected note is ringed where it lies in the network, though no spore is drawn.
        val sporeMarker = memory?.geometry?.spores?.firstOrNull { it.id == memoryId }?.let { SelectionMarker("marker:" + it.id, spatialSeed("marker"), it.position, .16f) }
        val movers = (if (motionScale < AzphaltMotion.CLERKS_WALK_FROM) emptyList() else moverPlan(
            clock, signals.bursts, scene.creatures.associate { it.id to it.position },
            memory?.geometry?.spores.orEmpty().associate { it.id to it.position }, memory?.geometry?.associations.orEmpty(),
            snapshot.blue,
        )) + listOfNotNull(marker ?: sporeMarker)
        // Where the keeper is looking: the selected creature, or the selected note. Discrete (it changes with a selection, not with the camera),
        // so the world's mesh is not rebuilt as the view moves.
        val focusPoint = marked?.position ?: memory?.geometry?.spores?.firstOrNull { it.id == memoryId }?.position
        // A strained device builds the world Lean whatever it could bear; the keeper's own Cinematic is left alone.
        val builtQuality = if (DeviceResources.auto && DeviceResources.levers.leanWorld && quality == SpatialQuality.Balanced) SpatialQuality.Lean else quality
        // The Sources' trees are grown again only when what they are grown from changes, not with each clerk's step or selection.
        val veinGrower = remember { SpatialVeinGrower() }
        val frameOrFailure = remember(scene, journal, movers, builtQuality, previewStrand, focusPoint) {
            scene.renderFrameOrNativeFailure(journal, movers, builtQuality, previewStrand, focusPoint, grow = veinGrower::vessels)
        }
        val frame = frameOrFailure.getOrNull()?.takeIf { signalsOrFailure.isSuccess }
        if (frame == null) {
            val reason = (frameOrFailure.exceptionOrNull() ?: signalsOrFailure.exceptionOrNull())?.message ?: "Aive native core unavailable"
            val report by rememberUpdatedState(onNativeCoreUnavailable)
            LaunchedEffect(reason) { report(reason) }
            return
        }
        // Shared creatures walk from one of their tasks to the next (CreatureRoam.kt). With reduced motion they are part of the world, where the run has them.
        val still = AzphaltMotion.reduceMotion
        val rides = rememberRides(remember(scene) { scene.riders.mapNotNull { (id, from) -> from?.let { id to it } }.toMap() }, still)
        // What the surface builds: the same frame, with the riders' bodies placed every frame as the movers are.
        val drawn = remember(frame, scene.riders, still) {
            if (still) frame else frame.copy(riders = frame.bodies.map { it.id }.filter { it in scene.riders })
        }
        val moverOffsets = movers.map { it.positionAt(clock) } + rideOffsets(drawn, scene.riders, rides)
        val tasks = remember(run, signals) {
            run.taskRuns.mapNotNull { (id, task) -> swarmTaskFacts(task, signals.parses[id])?.let { id.value to it } }.toMap()
        }
        val swarmWorld by rememberUpdatedState(
            SwarmWorld(
                swarmRunFacts(run), tasks, scene.nucleus.id, frame, scene.connections, signals, settingUp, editingCopy, motionScale,
            ),
        )
        var camera by remember { mutableStateOf(SpatialCameraState()) }
        var focusPosition by remember { mutableStateOf(SpatialPoint.Origin) }
        val focusGoal by rememberUpdatedState(
            if (camera.mode == SpatialCameraMode.Memory) {
                frame.spores.firstOrNull { it.id == memoryId }?.position ?: camera.target.gaze
            } else {
                frame.spores.firstOrNull { it.id == memoryId }?.position
                    ?: frame.bodies.firstOrNull { it.id == swarmFocusId }?.position
                    // Nothing selected: the queen is the subject, so the one thing in focus is a body, never empty water at the gaze.
                    ?: frame.bodies.firstOrNull { it.form == "Nucleus" }?.position ?: camera.target.gaze
            },
        )
        val reduced = AzphaltMotion.reduceMotion
        var surfaceSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        // How far back this surface needs the camera to hold the swarm (the notes too, in memory): the camera's destination, travelled to.
        // The lens: the window is a crop of the sensor at a fixed scale, and its size picks the focal length (SpatialLens), so the field the swarm must fit follows from both.
        val density = androidx.compose.ui.platform.LocalDensity.current.density
        val lensFrame = remember(surfaceSize, density) {
            val widthDp = surfaceSize.width / density
            val heightDp = surfaceSize.height / density
            val focalMm = SpatialLens.focalMm(widthDp, heightDp)
            focalMm to SpatialLens.tanHalf(heightDp, focalMm)
        }
        val (focalMm, tanHalf) = lensFrame
        val fit = remember(frame, surfaceSize, camera.mode, tanHalf) {
            if (surfaceSize.height > 0) fitDistance(frame, surfaceSize.width.toFloat() / surfaceSize.height, includeSpores = camera.mode == SpatialCameraMode.Memory, tanHalf = tanHalf) else 0f
        }
        val currentFit by rememberUpdatedState(fit)
        // The keeper pinches or wheels to zoom at any time; [avoiding] still keeps the eye clear of anything it would pass through.
        val zoomAllowed = true
        val obstacles by rememberUpdatedState(remember(frame) { frame.obstacles() })
        val widest by rememberUpdatedState(onWidest)
        // And what would only be in the way of the view is stepped around (SpatialCameraSidestep.kt).
        val occluders by rememberUpdatedState(remember(frame) { runCatching { frame.occluders() }.getOrElse { emptyList() } })
        val surfaceNow by rememberUpdatedState(surfaceSize)
        val lensNow by rememberUpdatedState(lensFrame)
        val sidestep = remember { SpatialSidestep() }
        LaunchedEffect(driver) {
            driver?.commands?.collect { command ->
                if (command == SpatialCameraCommand.Centre) { memoryId = null; swarmFocusId = null }
                camera = camera.applying(command) { widest() }
            }
        }
        LaunchedEffect(selected) {
            swarmFocusId = selected
            val point = frame.bodies.firstOrNull { it.id == selected }?.position
            if (point != null) camera = camera.focus(point, explicit = true)
            else camera = camera.clearFocus()
        }
        LaunchedEffect(scene.connections.filter { it.activeTransfer }) {
            val target = scene.connections.firstOrNull { it.activeTransfer }?.to
            frame.bodies.firstOrNull { it.id == target }?.let { camera = camera.focus(it.position, explicit = false) }
        }
        LaunchedEffect(reduced) {
            var previous = 0L
            var left: SpatialCameraPose? = null
            while (true) {
                withFrameNanos { now ->
                    val elapsed = if (previous == 0L) 0f else ((now - previous) / 1_000_000_000f).coerceIn(0f, .1f)
                    previous = now
                    // A turn since this loop's last pose is the keeper's hand (or a command) on the camera.
                    left?.let { sidestep.turnedByHand(((camera.pose.azimuth - it.azimuth) % 360f + 540f) % 360f - 180f) }
                    var next = camera.withFit(currentFit).avoiding(obstacles, occluders).advance(elapsed, AzphaltMotion.motionScale)
                    if (!reduced && surfaceNow.height > 0) {
                        val before = next.pose.azimuth
                        next = sidestep.step(
                            next, occluders, elapsed, surfaceNow.width.toFloat() / surfaceNow.height, surfaceNow.height / density,
                            lensNow.first, lensNow.second,
                        )
                        val turned = next.pose.azimuth - before
                        if (turned != 0f) grabbed = grabbed?.let { spatialGrabCarried(it, turned) }
                    }
                    if (next != camera) camera = next
                    left = camera.pose
                    clock = currentEpochMillis()
                    // One call into Rust advances the motion phase and every beat clock, and returns the frame's lights; a native core that stops
                    // answering is reported like a world that could not be built.
                    swarm.stepOrNativeFailure(clock, elapsed, reduced, swarmWorld).fold(
                        { snapshot = it },
                        { swarmFailure = it.message ?: "Aive native core unavailable" },
                    )
                    if (elapsed > 0f) MotionFit.observe(elapsed * 1000f, AzphaltMotion.motionScale, powerSaver = DeviceResources.levers.why?.contains("saver") == true)
                    if (elapsed > 0f) adaptiveQuality.observe(elapsed * 1000f, ::freeHeapBytes)?.let { level ->
                        // The keeper's own Cinematic is left alone; the level it returns to is the one the device can bear.
                        if (quality == normalQuality) quality = level
                        normalQuality = level
                    }
                    focusPosition = advanceSpatialFocus(focusPosition, focusGoal, elapsed, reduced)
                }
            }
        }
        val lightFailure = swarmFailure
        if (lightFailure != null) {
            val reportLight by rememberUpdatedState(onNativeCoreUnavailable)
            LaunchedEffect(lightFailure) { reportLight(lightFailure) }
            return
        }
        // Notes between creatures and disputes being settled are no part of the workflow, so they come from their own records.
        val disputes = LocalDisputesInProgress.current
        val notes = remember(run, peerNotes, editingCopy) { if (editingCopy) emptyList() else noteFlights(run, peerNotes) }
        val inDispute = remember(run, scene, disputes, editingCopy) { if (editingCopy) emptySet() else bodiesInDispute(run, scene.nucleus.id, disputes) }
        // Blood moves along a Source's vein only while it feeds running work.
        val pulseRoutes = remember(scene, frame.veins) {
            veinPulseRoutes(frame.veins, scene.veins, scene.creatures.associate { it.id to it.position })
        }
        val lights = mergedLights(snapshot.lights, collectiveLights(clock, frame.bodies, notes, inDispute, reduced) + veinPulseLights(clock, pulseRoutes, reduced))
        // Where each Source's name runs: its vein, from outside the world to the first creature it feeds.
        val veinNameRoutes = remember(scene, frame.veins) {
            val positions = scene.creatures.associate { it.id to it.position } + (scene.nucleus.id to scene.nucleus.position)
            scene.veins.mapNotNull { vein ->
                val to = vein.fed.firstNotNullOfOrNull(positions::get) ?: return@mapNotNull null
                veinRoute(frame.veins, vein.providerId, to).takeIf { it.size > 1 }?.let { vein to it }
            }
        }
        Column(modifier.fillMaxSize()) {
            var surfaceOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            val renderCamera = camera.renderCamera(if (reduced) 0f else snapshot.motionPhase, if (reduced) focusGoal else focusPosition).copy(highlight = marked?.position, focalMm = focalMm, tanHalf = tanHalf, density = density)
            Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { surfaceSize = it }
                .onGloballyPositioned { surfaceOrigin = it.positionInWindow() }) {
            val queenSelection = LocalQueenSelection.current
            fun selectAgent(id: String) {
                memoryId = null
                swarmFocusId = id
                // The nucleus is the queen: her card opens beside whatever the creature card shows.
                queenSelection?.open = id == scene.nucleus.id
                frame.bodies.firstOrNull { it.id == id }?.let { camera = camera.focus(it.position, explicit = true) }
                onAgent(id)
            }
            SpatialHiveSurface(drawn, renderCamera, lights = lights, moverOffsets = moverOffsets, onInput = { input ->
                if (frame.accepts(input)) when (input.type) {
                    "agent" -> selectAgent(input.id)
                    // Tab and Shift+Tab walk the creatures in the hive's order, as the prototype's keyboard does.
                    "cycle" -> frame.cycledFrom(swarmFocusId, if (input.x < 0f) -1 else 1)?.let(::selectAgent)
                    "memory" -> {
                        memoryId = input.id
                        frame.spores.firstOrNull { it.id == input.id }?.let { camera = camera.focus(it.position, explicit = true) }
                    }
                    "empty" -> { memoryId = null; swarmFocusId = null; queenSelection?.open = false; camera = camera.clearFocus(); onEmpty() }
                    "orbit" -> if (hudDrag == HudDrag.Pan) {
                        // The toolbar's pan: a drag moves the view, in the camera's own right and up.
                        val view = renderCamera.basis()
                        val move = view.right * (-input.x * .035f) + view.up * (input.y * .035f)
                        camera = camera.pan(move)
                    } else camera = camera.orbit(input.x, input.y)
                    "grabStart" -> { grabbed = spatialGrabAt(camera.pose, renderCamera.tanHalf, input.x, input.y); grabbedFrom = input.x to input.y }
                    "grab" -> if (hudDrag == HudDrag.Pan) {
                        // The toolbar's pan, the same grab: the plane through the centre follows the finger.
                        val view = renderCamera.basis()
                        val k = renderCamera.tanHalf * camera.pose.distance
                        camera = camera.pan(view.right * (-(input.x2 - grabbedFrom.first) * k) + view.up * (-(input.y2 - grabbedFrom.second) * k))
                        grabbedFrom = input.x2 to input.y2
                    } else grabbed?.let { held -> spatialGrabTurn(camera.pose, renderCamera.tanHalf, held, input.x2, input.y2)
                        ?.let { camera = camera.orbit(it.azimuth, it.elevation) } }
                    "pan" -> camera = camera.pan(SpatialPoint(input.x, input.y, input.z))
                    "zoom" -> camera = camera.zoom(input.x, zoomAllowed)
                    "error" -> onFailure()
                }
            }, modifier = Modifier.fillMaxSize())
            // The tour rings the creature the hive just acted on. Its bounds are where the creature is on this surface, in the window.
            val spotlight = if (editingCopy) null else com.hereliesaz.geministrator.tour.CreatureSpots.focus
            val spotRect = spotlight?.let { id ->
                frame.bodies.firstOrNull { it.id == id }?.let { renderCamera.spotRect(it.position, it.radius, surfaceSize.width.toFloat(), surfaceSize.height.toFloat()) }
            }
            if (spotlight != null) {
                androidx.compose.runtime.DisposableEffect(spotlight) { onDispose { com.hereliesaz.geministrator.tour.CreatureSpots.unregister(spotlight) } }
                androidx.compose.runtime.SideEffect {
                    if (spotRect != null) com.hereliesaz.geministrator.tour.CreatureSpots.register(spotlight, spotRect.translate(surfaceOrigin))
                    else com.hereliesaz.geministrator.tour.CreatureSpots.unregister(spotlight)
                }
            }
            // The HUD, over the world: names on the creatures, the selected creature's card, the camera's controls, the places.
            if (surfaceSize.height > 0) {
                val aspect = surfaceSize.width.toFloat() / surfaceSize.height
                val everyone = listOf(scene.nucleus) + scene.creatures
                // The names go out of focus as the creatures do: the lens's own blur disc, in dp, at each one.
                val lens = renderCamera.optics()
                val labels = everyone.mapNotNull { creature ->
                    renderCamera.screenOf(creature.position, aspect)?.takeIf { it.first in .03f..0.97f && it.second in .06f..0.94f }?.let { (x, y) ->
                        HudLabel(creature.id, x, y,
                            if (editingCopy) creature.taskLabel.orEmpty().ifBlank { creature.label } else creature.label.ifBlank { creature.id },
                            if (editingCopy) "" else creature.state.name, selected = creature.id == marked?.id, blur = lens.radiusDpAt(creature.position))
                    }
                }.toMutableList()
                val sporeSpots = frame.spores.map { it.position }
                if (sporeSpots.isNotEmpty()) {
                    val centre = SpatialPoint(sporeSpots.map { it.x }.average().toFloat(), sporeSpots.map { it.y }.average().toFloat(), sporeSpots.map { it.z }.average().toFloat())
                    val (memoryTitle, memorySubtitle) = hudMemoryLabel(memory?.size ?: sporeSpots.size, drawn = sporeSpots.size)
                    renderCamera.screenOf(centre, aspect)?.takeIf { it.first in .03f..0.97f && it.second in .06f..0.94f }?.let { (x, y) -> labels += HudLabel("memory", x, y, memoryTitle, memorySubtitle) }
                }
                // Each Source's name, beside its vein where it enters the view.
                val named = everyone.associate { it.id to it.label.ifBlank { it.id } }
                val veinNames = ArrayList<HudVeinName>()
                for ((vein, route) in veinNameRoutes) {
                    val place = veinNamePlace(route, aspect) { renderCamera.screenOf(it, aspect) } ?: continue
                    val source = capillaryName(vein.providerId)
                    val finished = vein.flow == VeinFlow.Finished
                    val text = if (finished) stringResource(Res.string.spatial_source_finished, source) else source
                    veinNames += HudVeinName(
                        id = vein.providerId, x = place.x, y = place.y, degrees = place.degrees, text = text,
                        description = stringResource(Res.string.spatial_source_feeds, text, capillaryFeeds(vein.fed.mapNotNull(named::get))),
                        finished = finished, blur = lens.radiusDpAt(place.at),
                    )
                }
                val waitingNow = creatureActionsFor(marked?.let { run.taskRuns[TaskDefinitionId(it.id)] })
                // On a phone one sheet stands at a time: a creature's card gives way to an open place's panel or a note being read, instead of being drawn under them.
                // On a phone the queen's card covers the world: the names would show through it, so they wait.
                val queenCardOver = !isDesktopApp() && LocalQueenSelection.current?.open == true
                val cardYields = sheetYieldsToPlaceOrNote(isDesktopApp(), LocalWorldPlace.current?.open != null, memoryId != null, LocalQueenSelection.current?.open == true)
                val card = marked?.takeUnless { editingCopy || cardYields }?.let { cr ->
                    val facts = creatureFacts(run, cr.id)
                    // Where its task stands, in words; a creature the run holds no task for falls back to what the scene knows.
                    val stateWord = facts.status?.label() ?: cr.state.name
                    HudCard(
                        id = cr.id,
                        facts = creatureCardFacts(
                            run, cr.id, run.roleSnapshot.ifEmpty { BuiltInRoles.all }, LocalModelUsageReports.current,
                            LocalCumulativeEcho.current, LocalCumulativeResonance.current, LocalOperationalTraits.current,
                            peerNotes, inDispute = cr.id in inDispute, usualPace = LocalUsualPace.current,
                            swarmMarks = LocalSwarmMarks.current,
                        ),
                        title = cr.label.ifBlank { cr.id }, subtitle = cr.taskLabel.orEmpty().replace('_', ' '),
                        // The role's own description; a step with no role says nothing here rather than repeat its name.
                        description = facts.about, state = stateWord,
                        stateColor = hudStateColor(facts.status?.name ?: cr.state.name), focus = if (facts.status == TaskRunStatus.Failed && facts.focus.isNotEmpty()) plainFailureLine(facts.focus) else facts.focus,
                        linked = scene.connections.count { it.from == cr.id || it.to == cr.id }, actions = waitingNow,
                        notes = memory?.let { memoryNoteRefs(cr.id, signals, it.made, givenTitles) }.orEmpty(),
                        canFork = LocalSpatialCreatureActions.current?.canFork?.invoke(cr.id) == true,
                        verbs = hiveVerbs(run, cr.id),
                        canMessage = canMessageTask(run.taskRuns[TaskDefinitionId(cr.id)], run.status.isFinished()),
                        held = keeperHoldOf(run, cr.id),
                        canRerun = run.status.isFinished() && run.taskRuns[TaskDefinitionId(cr.id)]?.status.let { it == TaskRunStatus.Completed || it == TaskRunStatus.Failed },
                    )
                }
                val distance = camera.pose.distance.coerceIn(HUD_NEAR, HUD_FAR)
                val creatureActionsNow = LocalSpatialCreatureActions.current.takeUnless { editingCopy }
                val worldPlace = LocalWorldPlace.current
                WorldHud(
                    HudModel(
                        place = worldPlace?.open ?: if (camera.mode == SpatialCameraMode.Memory) HudPlace.Memory else HudPlace.Swarm,
                        places = if (editingCopy) emptyList() else worldPlace?.available?.let { open -> HudPlace.entries.filter { it in open } } ?: listOf(HudPlace.Swarm, HudPlace.Memory),
                        crumb = marked?.label?.ifBlank { null } ?: scene.nucleus.label, labels = if (queenCardOver) emptyList() else labels, card = card, drag = hudDrag,
                        veins = if (queenCardOver) emptyList() else veinNames,
                        zoom = 1f - (kotlin.math.ln(distance / HUD_NEAR) / kotlin.math.ln(HUD_FAR / HUD_NEAR)),
                        qualityLabel = stringResource(if (quality != SpatialQuality.Cinematic) Res.string.spatial_quality_balanced else Res.string.spatial_quality_cinematic),
                        anchor = marked?.let { renderCamera.screenOf(it.position, aspect) },
                        waiting = scene.creatures.filter { cr -> run.taskRuns[TaskDefinitionId(cr.id)]?.let(::creatureNeedsYou) == true }
                            // Two creatures of one role are told apart by the step each holds.
                            .map { HudWaiting(it.id, it.label.ifBlank { it.id }, it.taskLabel?.replace('_', ' ')?.takeIf(String::isNotBlank) ?: it.state.name) },
                    ),
                    HudCommands(
                        place = { place ->
                            when (place) {
                                HudPlace.Swarm -> { worldPlace?.toggle(HudPlace.Swarm); memoryId = null; camera = camera.swarm() }
                                HudPlace.Memory -> { worldPlace?.toggle(HudPlace.Memory); camera = camera.memory(frame.spores.map { it.position }) }
                                // Every place is a dialog over the world, the camera moves for the swarm and the memory; the same button closes the one it opened.
                                else -> worldPlace?.toggle(place)
                            }
                        },
                        fit = { memoryId = null; camera = camera.swarm() },
                        zoomBy = { camera = camera.zoom(it, zoomAllowed) },
                        zoomTo = { v -> camera = camera.zoom(HUD_NEAR * kotlin.math.exp((1f - v) * kotlin.math.ln(HUD_FAR / HUD_NEAR)) / camera.pose.distance, zoomAllowed) },
                        drag = { hudDrag = it },
                        rerun = creatureActionsNow?.rerunFrom?.let { go -> { marked?.id?.let(go) } },
                        fork = creatureActionsNow?.fork?.let { go -> { marked?.id?.let(go) } },
                        reshape = creatureActionsNow?.reshape?.let { go -> { verb -> marked?.id?.let { id -> go(id, verb) } } },
                        message = creatureActionsNow?.message?.let { go -> { text -> marked?.id?.let { id -> go(id, text) } } },
                        hold = creatureActionsNow?.hold?.let { go -> { on -> marked?.id?.let { id -> go(id, on) } } },
                        pick = ::selectAgent,
                        closeCard = { memoryId = null; swarmFocusId = null; queenSelection?.open = false; camera = camera.clearFocus(); onEmpty() },
                        openNote = { id ->
                            memoryId = id
                            standingAt(id)?.let { camera = camera.focus(it, explicit = true) }
                        },
                        quality = { quality = if (quality == SpatialQuality.Cinematic) normalQuality else SpatialQuality.Cinematic },
                        act = { action ->
                            val id = marked?.id
                            if (id != null && creatureActionsNow != null) when (action) {
                                CreatureAction.Approve -> creatureActionsNow.approve(id)
                                CreatureAction.RejectPlan -> creatureActionsNow.rejectPlan(id)
                                CreatureAction.Retry -> creatureActionsNow.resolveEscalation(id, true)
                                CreatureAction.Stop -> creatureActionsNow.resolveEscalation(id, false)
                            }
                        },
                    ),
                    workspace = isDesktopApp(),
                )
            }
            // The draft uses a small pick target on the actual curve, above the render surface.
            if (editingCopy && onStrand != null && selected != null && surfaceSize.height > 0) {
                val aspect = surfaceSize.width.toFloat() / surfaceSize.height
                val positions = frame.bodies.associate { it.id to it.position }
                for (link in scene.connections.filter { it.to == selected }) {
                    val from = positions[link.from] ?: continue
                    val to = positions[link.to] ?: continue
                    val points = spatialHyphaPoints("link:" + link.from + ":" + link.to, from, to)
                    val (x, y) = renderCamera.screenOf(points[points.size / 2], aspect) ?: continue
                    if (x !in .04f..0.96f || y !in .04f..0.96f) continue
                    val fromName = (scene.creatures + scene.nucleus).firstOrNull { it.id == link.from }?.taskLabel ?: link.from
                    HudIconButton(HudGlyph.Link, stringResource(Res.string.hive_inspect_strand, fromName), { onStrand(link.from) },
                        Modifier.offset {
                            IntOffset((x * surfaceSize.width).roundToInt() - 20.dp.roundToPx(),
                                (y * surfaceSize.height).roundToInt() - 20.dp.roundToPx())
                        },
                    )
                }
            }
            // A card across each gap between two dense clusters of the memory network (docs/Memory-Web.md): only in the Memory place, and only for a live
            // run (not a draft). Each holds just that gap's controls and goes when the gap closes or the keeper dismisses it.
            val uiRecorder = LocalUiEventRecorder.current
            val recordScope = rememberCoroutineScope()
            // While a pointer, finger or focus ring is on a bridge card, or a note is ringed, the notes around it keep their places when a new layout
            // arrives, and ease to it a moment after the release (aive_memory::pin).
            var heldCards by remember { mutableStateOf(emptySet<String>()) }
            val pinIds: List<String>? = (heldCards.takeIf { camera.mode == SpatialCameraMode.Memory }?.firstOrNull()
                ?.let { id -> bridges.firstOrNull { it.id == id }?.let { it.a.nodeIds + it.b.nodeIds } })
                ?: memoryId?.let { listOf(it) }
            val pinKey = pinIds?.joinToString("|")
            androidx.compose.runtime.DisposableEffect(pinKey) {
                val target = pinIds?.let { ids -> layoutPin.onScreen()?.let { layout -> pinCenterAndRadius(layout, ids) } }
                if (target != null) layoutPin.hold(target.first, target.second, target.third)
                onDispose {
                    if (target != null) {
                        layoutPin.release(currentEpochMillis())
                        recordScope.launch {
                            kotlinx.coroutines.delay(PIN_SETTLE_MILLIS + 50)
                            if (layoutPin.finish(currentEpochMillis())) settleBump++
                        }
                    }
                }
            }
            val searchYields = sheetYieldsToPlaceOrNote(isDesktopApp(), LocalWorldPlace.current?.open != null, memoryId != null)
            // Suggestion cards give way like the search line does: drawn under a phone's panel they showed through it.
            if (camera.mode == SpatialCameraMode.Memory && controller != null && !editingCopy && memory != null && surfaceSize.height > 0) {
                val aspect = surfaceSize.width.toFloat() / surfaceSize.height
                val sporePositions = remember(memory) { memory?.geometry?.spores.orEmpty().associate { it.id to it.position } }
                BridgeCardLayer(
                    gaps = bridges,
                    positions = sporePositions,
                    surface = surfaceSize,
                    screenOf = { point -> renderCamera.screenOf(point, aspect) },
                    specialists = scene.creatures.map { it.id to it.label },
                    titleOf = { id -> bridgeTitles[id] ?: id },
                    onHeld = { heldCards = it },
                    hidden = searchYields,
                    synthesize = { gap, owner -> controller.synthesizeBridge(run.id.value, gap.a.hub, gap.b.hub, gap.linkWeight, owner) },
                    record = { kind, payload, x, y ->
                        if (uiRecorder != null) recordScope.launch {
                            try {
                                uiRecorder(run.id, kind, payload, x, y)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                appLog("Run journal", "A UI event was not recorded: ${failure::class.simpleName}: ${failure.message}".take(300))
                            }
                        }
                    },
                )
            }
            // A note, read: floats over the world in the HUD's own glass (at the right on a desktop window, a sheet over the bar elsewhere),
            // so the world keeps its whole window and what the hive says below is never drawn through it.
            // In the Memory place a line finds notes by their words; what it finds opens like a tapped one.
            // On a phone the line gives way to an open place's panel and to a note being read (they stand where it would).
            if (camera.mode == SpatialCameraMode.Memory && controller != null && (memory?.size ?: 0) > 0 && !searchYields) {
                val pickNote: (String) -> Unit = { id ->
                    memoryId = id
                    standingAt(id)?.let { camera = camera.focus(it, explicit = true) }
                }
                // On a desktop window it is one of the popup windows in the left column (with the note, the places and the card); the phone's stands over its header.
                val size = memory?.size ?: 0
                val search: suspend (String) -> List<com.hereliesaz.geministrator.memory.WebTitle> = { query ->
                    noteRead { controller.webSearchForRun(run.id.value, query) }.orEmpty()
                }
                if (isDesktopApp()) {
                    PresentDialog(DialogId.Search, { }) { MemorySearchCard(size, search, onPick = pickNote, modifier = Modifier.fillMaxWidth()) }
                } else MemorySearchCard(
                    size, search,
                    onPick = pickNote,
                    // Below the whole header (the title and the trail), not over it.
                    modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter).belowHudBand().padding(start = 12.dp, end = 12.dp),
                )
            }
            openNote?.takeIf { it.node.id == memoryId }?.let { note ->
                val onSelect = { id: String -> memoryId = id }
                val earlier = openHistory?.takeIf { it.first == note.node.id }?.second.orEmpty()
                // On a desktop window the dock is the left column (DesktopWindowStack): the note stands there with the other popup windows.
                PresentDialog(DialogId.Note, { memoryId = null }) { NotePanel(note, onSelect = onSelect, onClose = { memoryId = null }, earlier = earlier) }
            }
            }
        }
    }
}

/** How the web names a memory's note: this, then the memory's id. */
private const val MEMORY_NOTE = "node:"

/** What [read] answers of the Memory Web's notes, off the main thread; null when the bank could not be read, which the log then says. */
private suspend fun <T> noteRead(read: suspend () -> T): T? = try {
    withContext(Dispatchers.Default) { read() }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    appLog("Memory web", "The notes could not be read: ${failure::class.simpleName}: ${failure.message}".take(300))
    null
}

/**
 * Whether a sheet that would stand where an open place's panel or a note being read stands must give way. On a phone these all
 * stand over the same edge and used to draw through each other (the creature's card, the memory search line, the place's dialog,
 * the note); a desktop window has room for them side by side.
 */
internal fun sheetYieldsToPlaceOrNote(desktop: Boolean, placeOpen: Boolean, noteOpen: Boolean, queenOpen: Boolean = false): Boolean = !desktop && (placeOpen || noteOpen || queenOpen)

/** How near and how far the zoom slider reaches, in world units from the orbit centre. */
private const val HUD_NEAR = 2.5f
private const val HUD_FAR = 40f

/** A state's colour in the HUD: teal when done, red when failed, amber while working, grey otherwise. */
private fun hudStateColor(state: String): androidx.compose.ui.graphics.Color = when {
    state.contains("Complet", true) || state.contains("Succe", true) -> androidx.compose.ui.graphics.Color(0xFF5BD1B0)
    state.contains("Fail", true) || state.contains("Error", true) -> androidx.compose.ui.graphics.Color(0xFFE5574F)
    state.contains("Run", true) || state.contains("Work", true) -> androidx.compose.ui.graphics.Color(0xFFF0B25D)
    else -> androidx.compose.ui.graphics.Color(0xFF9DB3AF)
}
