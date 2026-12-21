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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.webLayoutNatively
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
import com.russhwolf.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** Reuses the live memory controller. Never changes its selected bank to follow the hive. */
internal val LocalSpatialHiveMemory = staticCompositionLocalOf<MemoryLayerController?> { null }

private data class SpatialMemoryRead(
    val geometry: SpatialMemoryProjection, val notes: Map<String, WebNote>,
    /** What the burst of a finished task is made from: the bank's episodes and nodes, and the episodes still queued to be parsed. */
    val episodes: List<com.hereliesaz.geministrator.memory.MemoryEpisode> = emptyList(),
    val nodes: List<com.hereliesaz.geministrator.memory.WebNode> = emptyList(),
    val queued: Set<String> = emptySet(),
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
        val memory by produceState<SpatialMemoryRead?>(null, controller, revision) {
            val source = controller ?: return@produceState
            try {
                // Opening the bank reads the store (SQLite), and this runs at every change of the web's revision: off the main thread, with the rest.
                value = withContext(Dispatchers.Default) {
                    // One crossing: the whole graph, the graph the world draws and every note (the notes need the whole graph, the world the bounded one).
                    val read = source.hiveWebForRun(run.id.value)
                    val bank = read.source
                    val web = read.web
                    val prepared = web.spatial
                    // An approximate layout from the one sleep made, if there is one close enough to this web (docs/architecture/SLEEP.md); else it is computed here.
                    val finished = source.cachedMycelialLayout(run.id.value, prepared)
                        ?: prepared.takeIf { it.nodes.isNotEmpty() }?.let { memoryWeb ->
                            // None close enough: compute it here and keep it, so the next hive finds one.
                            webLayoutNatively(memoryWeb, iterations = spatialLayoutIterations(memoryWeb.nodes.size))
                                .also { source.saveMycelialLayout(run.id.value, it) }
                        }
                    SpatialMemoryRead(
                        projectSpatialMemory(prepared, finished), web.notes,
                        bank.snapshot.episodes, web.graph.nodes, bank.snapshot.queue.mapTo(mutableSetOf()) { it.episodeId.value },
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
        // The run's own records, drawn as light (SpatialSignals.kt, SpatialLights.kt): none of it is evidence of anything.
        val reports = LocalModelUsageReports.current
        val sporeUses = remember(run, reports) { memorySporeUses(run, reports) }
        // A finished task bursts once all its context has been parsed into memory, and keeps pulsing until then.
        val runEvents = LocalSpatialRunEvents.current
        val bursts = remember(run, runEvents, memory) {
            memory?.let { completionBursts(run, runEvents, it.episodes, it.nodes, it.queued) }.orEmpty()
        }
        val reducedMotion = AzphaltMotion.reduceMotion
        val motionScale = AzphaltMotion.motionScale
        var clock by remember { mutableStateOf(currentEpochMillis()) }
        // The memory clerks (tardigrades) have two animations: collecting a finished creature's spores, and walking up and down the network
        // otherwise. The renderer places each every frame from the clock; the world is rebuilt only when the set of clerks changes.
        // Reduced motion shows none.
        var colonyFocusId by remember { mutableStateOf<String?>(null) }
        // What the world is built with when the keeper has not asked for Cinematic: the device's default to begin with, then what it can bear
        // (it steps down if it cannot keep up, and a smooth phone with the memory to spare steps up): see AdaptiveQuality.
        val adaptiveQuality = remember { AdaptiveQuality(defaultSpatialQuality()) }
        var normalQuality by remember { mutableStateOf(defaultSpatialQuality()) }
        var quality by remember { mutableStateOf(normalQuality) }
        var hudDrag by remember { mutableStateOf(HudDrag.Orbit) }
        var grabbed by remember { mutableStateOf<SpatialPoint?>(null) }
        var grabbedFrom by remember { mutableStateOf(0f to 0f) }
        var memoryId by remember { mutableStateOf<String?>(null) }
        // A selected note, not a creature, is what is marked while one is open.
        val marked = if (memoryId != null) null else (listOf(scene.nucleus) + scene.creatures).firstOrNull { it.id == colonyFocusId }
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
            clock, bursts, scene.creatures.associate { it.id to it.position },
            memory?.geometry?.spores.orEmpty().associate { it.id to it.position }, memory?.geometry?.associations.orEmpty(),
            blueSpores(clock, sporeUses, memory?.geometry?.spores.orEmpty().map { it.id }.toSet()),
        )) + listOfNotNull(marker ?: sporeMarker)
        // Where the keeper is looking: the selected creature, or the selected note. Discrete (it changes with a selection, not with the camera),
        // so the world's mesh is not rebuilt as the view moves.
        val focusPoint = marked?.position ?: memory?.geometry?.spores?.firstOrNull { it.id == memoryId }?.position
        // A strained device builds the world Lean whatever it could bear; the keeper's own Cinematic is left alone.
        val builtQuality = if (DeviceResources.auto && DeviceResources.levers.leanWorld && quality == SpatialQuality.Balanced) SpatialQuality.Lean else quality
        val frameOrFailure = remember(scene, journal, movers, builtQuality, previewStrand, focusPoint) { scene.renderFrameOrNativeFailure(journal, movers, builtQuality, previewStrand, focusPoint) }
        val frame = frameOrFailure.getOrNull()
        if (frame == null) {
            val reason = frameOrFailure.exceptionOrNull()?.message ?: "Aive native core unavailable"
            val report by rememberUpdatedState(onNativeCoreUnavailable)
            LaunchedEffect(reason) { report(reason) }
            return
        }
        val moverOffsets = movers.map { it.positionAt(clock) }
        val parsing = remember(run, memory) {
            memory?.let { read -> run.taskRuns.mapValues { (_, task) -> contextParse(task, read.episodes, read.queued) } }.orEmpty()
        }
        val pulses = remember(run, reports) { transferPulses(run, reports) }
        val beatRates = remember(run, frame, reducedMotion, motionScale, parsing, settingUp) {
            if (reducedMotion || editingCopy) emptyMap() else frame.bodies.mapNotNull { body ->
                pulseRateHz(run.taskRuns[TaskDefinitionId(body.id)], parsing[TaskDefinitionId(body.id)])?.let { body.id to it * motionScale }
            }.toMap() + listOfNotNull(queenPulseRateHz(run, settingUp)?.let { scene.nucleus.id to it * motionScale })
        }
        // A sender that has finished still sends at the top rate it reached when its pulses were delivered.
        val pulseRates = remember(run, frame, reducedMotion, motionScale, parsing) {
            if (reducedMotion || editingCopy) emptyMap() else frame.bodies.mapNotNull { body ->
                val task = run.taskRuns[TaskDefinitionId(body.id)]
                (pulseRateHz(task, task?.let { parsing[it.taskDefinitionId] }) ?: PULSE_MAX_HZ.takeIf { task?.status == TaskRunStatus.Completed })?.let { body.id to it * motionScale }
            }.toMap()
        }
        val beatPhases = remember { mutableMapOf<String, Float>() }
        val currentBeatRates by rememberUpdatedState(beatRates)
        var camera by remember { mutableStateOf(SpatialCameraState()) }
        var focusPosition by remember { mutableStateOf(SpatialPoint.Origin) }
        val focusGoal by rememberUpdatedState(
            if (camera.mode == SpatialCameraMode.Memory) {
                frame.spores.firstOrNull { it.id == memoryId }?.position ?: camera.target.gaze
            } else {
                frame.spores.firstOrNull { it.id == memoryId }?.position
                    ?: frame.bodies.firstOrNull { it.id == colonyFocusId }?.position
                    // Nothing selected: the queen is the subject, so the one thing in focus is a body, never empty water at the gaze.
                    ?: frame.bodies.firstOrNull { it.form == "Nucleus" }?.position ?: camera.target.gaze
            },
        )
        val reduced = AzphaltMotion.reduceMotion
        var surfaceSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        // How far back this surface needs the camera to hold the colony (the notes too, in memory): the camera's destination, travelled to.
        // The lens: the window is a crop of the sensor at a fixed scale, and its size picks the focal length (SpatialLens), so the field the colony must fit follows from both.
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
        var motionPhase by remember { mutableStateOf(0f) }
        val widest by rememberUpdatedState(onWidest)
        LaunchedEffect(driver) {
            driver?.commands?.collect { command ->
                if (command == SpatialCameraCommand.Centre) { memoryId = null; colonyFocusId = null }
                camera = camera.applying(command) { widest() }
            }
        }
        LaunchedEffect(selected) {
            colonyFocusId = selected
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
            while (true) {
                withFrameNanos { now ->
                    val elapsed = if (previous == 0L) 0f else ((now - previous) / 1_000_000_000f).coerceIn(0f, .1f)
                    previous = now
                    val next = camera.withFit(currentFit).avoiding(obstacles).advance(elapsed, AzphaltMotion.motionScale)
                    if (next != camera) camera = next
                    motionPhase = advanceSpatialMotion(motionPhase, elapsed, reduced)
                    for ((id, rate) in currentBeatRates) beatPhases[id] = advanceBeat(beatPhases[id] ?: 0f, rate, elapsed, reduced).phase
                    clock = currentEpochMillis()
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
        // The frame's light, worked out natively every frame; a native core that stops answering is reported like a world that could not be built.
        val lightsOrFailure = spatialLightsOrNativeFailure(clock, scene, frame, sporeUses, pulses, beatRates, beatPhases.toMap(), bursts = bursts, pulseRates = pulseRates)
        val lights = lightsOrFailure.getOrNull()
        if (lights == null) {
            val lightReason = lightsOrFailure.exceptionOrNull()?.message ?: "Aive native core unavailable"
            val reportLight by rememberUpdatedState(onNativeCoreUnavailable)
            LaunchedEffect(lightReason) { reportLight(lightReason) }
            return
        }
        Column(modifier.fillMaxSize()) {
            var surfaceOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            val renderCamera = camera.renderCamera(if (reduced) 0f else motionPhase, if (reduced) focusGoal else focusPosition).copy(highlight = marked?.position, focalMm = focalMm, tanHalf = tanHalf, density = density)
            Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { surfaceSize = it }
                .onGloballyPositioned { surfaceOrigin = it.positionInWindow() }) {
            val queenSelection = LocalQueenSelection.current
            fun selectAgent(id: String) {
                memoryId = null
                colonyFocusId = id
                // The nucleus is the queen: her card opens beside whatever the creature card shows.
                queenSelection?.open = id == scene.nucleus.id
                frame.bodies.firstOrNull { it.id == id }?.let { camera = camera.focus(it.position, explicit = true) }
                onAgent(id)
            }
            SpatialHiveSurface(frame, renderCamera, lights = lights, moverOffsets = moverOffsets, onInput = { input ->
                if (frame.accepts(input)) when (input.type) {
                    "agent" -> selectAgent(input.id)
                    // Tab and Shift+Tab walk the creatures in the hive's order, as the prototype's keyboard does.
                    "cycle" -> frame.cycledFrom(colonyFocusId, if (input.x < 0f) -1 else 1)?.let(::selectAgent)
                    "memory" -> {
                        memoryId = input.id
                        frame.spores.firstOrNull { it.id == input.id }?.let { camera = camera.focus(it.position, explicit = true) }
                    }
                    "empty" -> { memoryId = null; colonyFocusId = null; queenSelection?.open = false; camera = camera.clearFocus(); onEmpty() }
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
                    val (memoryTitle, memorySubtitle) = hudMemoryLabel(memory?.geometry?.spores?.size ?: sporeSpots.size)
                    renderCamera.screenOf(centre, aspect)?.takeIf { it.first in .03f..0.97f && it.second in .06f..0.94f }?.let { (x, y) -> labels += HudLabel("memory", x, y, memoryTitle, memorySubtitle) }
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
                            LocalCumulativeEcho.current, LocalCumulativeTrophic.current, LocalOperationalTraits.current,
                            LocalPeerEvents.current,
                        ),
                        title = cr.label.ifBlank { cr.id }, subtitle = cr.taskLabel.orEmpty().replace('_', ' '),
                        // The role's own description; a step with no role says nothing here rather than repeat its name.
                        description = facts.about, state = stateWord,
                        stateColor = hudStateColor(facts.status?.name ?: cr.state.name), focus = if (facts.status == TaskRunStatus.Failed && facts.focus.isNotEmpty()) plainFailureLine(facts.focus) else facts.focus,
                        linked = scene.connections.count { it.from == cr.id || it.to == cr.id }, actions = waitingNow,
                        notes = memory?.let { memoryNoteRefs(run, cr.id, reports, it.episodes, it.nodes, it.notes) }.orEmpty(),
                        canMessage = canMessageTask(run.taskRuns[TaskDefinitionId(cr.id)], run.status.isFinished()),
                        canRerun = run.status.isFinished() && run.taskRuns[TaskDefinitionId(cr.id)]?.status.let { it == TaskRunStatus.Completed || it == TaskRunStatus.Failed },
                    )
                }
                val distance = camera.pose.distance.coerceIn(HUD_NEAR, HUD_FAR)
                val creatureActionsNow = LocalSpatialCreatureActions.current.takeUnless { editingCopy }
                val worldPlace = LocalWorldPlace.current
                WorldHud(
                    HudModel(
                        place = worldPlace?.open ?: if (camera.mode == SpatialCameraMode.Memory) HudPlace.Memory else HudPlace.Colony,
                        places = if (editingCopy) emptyList() else worldPlace?.available?.let { open -> HudPlace.entries.filter { it in open } } ?: listOf(HudPlace.Colony, HudPlace.Memory),
                        crumb = marked?.label?.ifBlank { null } ?: scene.nucleus.label, labels = if (queenCardOver) emptyList() else labels, card = card, drag = hudDrag,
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
                                HudPlace.Colony -> { worldPlace?.toggle(HudPlace.Colony); memoryId = null; camera = camera.colony() }
                                HudPlace.Memory -> { worldPlace?.toggle(HudPlace.Memory); camera = camera.memory(frame.spores.map { it.position }) }
                                // Every place is a dialog over the world, the camera moves for the colony and the memory; the same button closes the one it opened.
                                else -> worldPlace?.toggle(place)
                            }
                        },
                        fit = { memoryId = null; camera = camera.colony() },
                        zoomBy = { camera = camera.zoom(it, zoomAllowed) },
                        zoomTo = { v -> camera = camera.zoom(HUD_NEAR * kotlin.math.exp((1f - v) * kotlin.math.ln(HUD_FAR / HUD_NEAR)) / camera.pose.distance, zoomAllowed) },
                        drag = { hudDrag = it },
                        rerun = creatureActionsNow?.rerunFrom?.let { go -> { marked?.id?.let(go) } },
                        message = creatureActionsNow?.message?.let { go -> { text -> marked?.id?.let { id -> go(id, text) } } },
                        pick = ::selectAgent,
                        closeCard = { memoryId = null; colonyFocusId = null; queenSelection?.open = false; camera = camera.clearFocus(); onEmpty() },
                        openNote = { id ->
                            if (memory?.notes?.containsKey(id) == true) {
                                memoryId = id
                                frame.spores.firstOrNull { it.id == id }?.let { camera = camera.focus(it.position, explicit = true) }
                            }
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
            // A note, read: floats over the world in the HUD's own glass (at the right on a desktop window, a sheet over the bar elsewhere),
            // so the world keeps its whole window and what the hive says below is never drawn through it.
            // In the Memory place a line finds notes by their words; what it finds opens like a tapped one.
            // On a phone the line gives way to an open place's panel and to a note being read (they stand where it would).
            val searchYields = sheetYieldsToPlaceOrNote(isDesktopApp(), LocalWorldPlace.current?.open != null, memoryId != null)
            if (camera.mode == SpatialCameraMode.Memory && memory?.notes?.isNotEmpty() == true && !searchYields) {
                val pickNote: (String) -> Unit = { id ->
                    memoryId = id
                    frame.spores.firstOrNull { it.id == id }?.let { camera = camera.focus(it.position, explicit = true) }
                }
                // On a desktop window it is one of the popup windows in the left column (with the note, the places and the card); the phone's stands over its header.
                if (isDesktopApp()) {
                    val allNotes = memory?.notes?.values.orEmpty()
                    PresentDialog(DialogId.Search, { }) { MemorySearchCard(allNotes, onPick = pickNote, modifier = Modifier.fillMaxWidth()) }
                } else MemorySearchCard(
                    memory?.notes?.values.orEmpty(),
                    onPick = pickNote,
                    // Below the whole header (the title and the trail), not over it.
                    modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter).windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Top)).padding(start = 12.dp, end = 12.dp, top = memorySearchTop(false)),
                )
            }
            memoryId?.let { id -> memory?.notes?.get(id) }?.let { note ->
                val onSelect = { id: String -> if (memory?.notes?.containsKey(id) == true) memoryId = id }
                // On a desktop window the dock is the left column (DesktopWindowStack): the note stands there with the other popup windows.
                PresentDialog(DialogId.Note, { memoryId = null }) { NotePanel(note, onSelect = onSelect, onClose = { memoryId = null }) }
            }
            }
        }
    }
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
