package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TaskDefinitionId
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
import com.hereliesaz.geministrator.tour.TourTargetId
import com.hereliesaz.geministrator.tour.tourTarget
import androidx.compose.ui.unit.dp
import com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationship
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryWeb
import com.hereliesaz.geministrator.memory.WebNote
import com.hereliesaz.geministrator.resources.Res
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import com.hereliesaz.geministrator.resources.spatial_action_approve
import com.hereliesaz.geministrator.resources.spatial_action_reject_plan
import com.hereliesaz.geministrator.resources.spatial_action_retry
import com.hereliesaz.geministrator.resources.spatial_action_stop
import com.hereliesaz.geministrator.resources.spatial_colony_view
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
) {
    val controller = LocalSpatialHiveMemory.current
    key(run.id, controller) {
        val revision = controller?.webRevision?.collectAsState()?.value ?: 0L
        val memory by produceState<SpatialMemoryRead?>(null, controller, revision) {
            val source = controller ?: return@produceState
            try {
                val bank = source.webSourceForRun(run.id.value)
                value = withContext(Dispatchers.Default) {
                    val graph = MemoryWeb.graph(bank)
                    SpatialMemoryRead(
                        projectSpatialMemory(graph), MemoryWeb.notes(graph).associateBy { it.node.id },
                        bank.snapshot.episodes, graph.nodes, bank.snapshot.queue.mapTo(mutableSetOf()) { it.episodeId.value },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                value = null
            }
        }
        val settings = remember { Settings() }
        val layout = remember(settings) { SpatialHiveLayoutStore(settings) }
        val store = remember(settings) { SpatialTissueStore(settings) }
        val emptyMemory = remember { SpatialMemoryProjection(emptyList(), emptyList()) }
        val scene = remember(projection, relationships, tissue, run, memory) {
            projectSpatialHive(projection, relationships, tissue, run, layout, memory?.geometry ?: emptyMemory)
        }
        var journal by remember { mutableStateOf(SpatialTissueJournal(run.id.value)) }
        LaunchedEffect(scene.runId, scene.creatures.map { it.id }) {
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
        var clock by remember { mutableStateOf(currentEpochMillis()) }
        // The memory clerks (tardigrades) have two animations: collecting a finished creature's spores, and walking up and down the network
        // otherwise. The renderer places each every frame from the clock; the world is rebuilt only when the set of clerks changes.
        // Reduced motion shows none.
        var colonyFocusId by remember { mutableStateOf<String?>(null) }
        var quality by remember { mutableStateOf(SpatialQuality.Balanced) }
        var memoryId by remember { mutableStateOf<String?>(null) }
        // A selected note, not a creature, is what is marked while one is open.
        val marked = if (memoryId != null) null else (listOf(scene.nucleus) + scene.creatures).firstOrNull { it.id == colonyFocusId }
        val marker = marked?.let { SelectionMarker("marker:" + it.id, spatialSeed("marker"), it.position, 1.35f * when (it.form) {
            SpatialForm.Nucleus -> 1.6f
            SpatialForm.Site -> .19f
            SpatialForm.Antagonist -> .9f
            SpatialForm.Egg, SpatialForm.WitheredEgg -> .4f
            else -> .43f + (it.morphologySeed and 255) / 255f * .2f
        }) }
        // A selected note is ringed where it lies in the network, though no spore is drawn.
        val sporeMarker = memory?.geometry?.spores?.firstOrNull { it.id == memoryId }?.let { SelectionMarker("marker:" + it.id, spatialSeed("marker"), it.position, .16f) }
        val movers = (if (reducedMotion) emptyList() else moverPlan(
            clock, bursts, scene.creatures.associate { it.id to it.position },
            memory?.geometry?.spores.orEmpty().associate { it.id to it.position }, memory?.geometry?.associations.orEmpty(),
        )) + listOfNotNull(marker ?: sporeMarker)
        val frame = remember(scene, journal, movers, quality) { scene.renderFrame(journal, movers, quality) }
        val moverOffsets = movers.map { it.positionAt(clock) }
        val parsing = remember(run, memory) {
            memory?.let { read -> run.taskRuns.mapValues { (_, task) -> contextParse(task, read.episodes, read.queued) } }.orEmpty()
        }
        val pulses = remember(run, reports) { transferPulses(run, reports) }
        val beatRates = remember(run, frame, reducedMotion, parsing) {
            if (reducedMotion) emptyMap() else frame.bodies.mapNotNull { body ->
                pulseRateHz(run.taskRuns[TaskDefinitionId(body.id)], parsing[TaskDefinitionId(body.id)])?.let { body.id to it }
            }.toMap()
        }
        // A sender that has finished still sends at the top rate it reached when its pulses were delivered.
        val pulseRates = remember(run, frame, reducedMotion, parsing) {
            if (reducedMotion) emptyMap() else frame.bodies.mapNotNull { body ->
                val task = run.taskRuns[TaskDefinitionId(body.id)]
                (pulseRateHz(task, task?.let { parsing[it.taskDefinitionId] }) ?: PULSE_MAX_HZ.takeIf { task?.status == TaskRunStatus.Completed })?.let { body.id to it }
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
                    ?: frame.bodies.firstOrNull { it.id == colonyFocusId }?.position ?: camera.target.gaze
            },
        )
        val reduced = AzphaltMotion.reduceMotion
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
                    val next = camera.advance(elapsed, reduced)
                    if (next != camera) camera = next
                    motionPhase = advanceSpatialMotion(motionPhase, elapsed, reduced)
                    for ((id, rate) in currentBeatRates) beatPhases[id] = advanceBeat(beatPhases[id] ?: 0f, rate, elapsed, reduced).phase
                    clock = currentEpochMillis()
                    focusPosition = advanceSpatialFocus(focusPosition, focusGoal, elapsed, reduced)
                }
            }
        }
        Column(modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AzphaltPill(stringResource(Res.string.spatial_colony_view), "spatial-colony-view", onClick = { memoryId = null; camera = camera.colony() })
                AzphaltPill(stringResource(Res.string.spatial_memory_view), "spatial-memory-view", onClick = { camera = camera.memory(frame.spores.map { it.position }) }, modifier = Modifier.tourTarget(TourTargetId.MEMORY_BUTTON))
                // The world's build level: balanced keeps a phone smooth; cinematic adds motes, tendrils and detail.
                AzphaltPill(
                    stringResource(if (quality == SpatialQuality.Balanced) Res.string.spatial_quality_balanced else Res.string.spatial_quality_cinematic),
                    "spatial-quality",
                    onClick = { quality = if (quality == SpatialQuality.Balanced) SpatialQuality.Cinematic else SpatialQuality.Balanced },
                )
            }
            // Who is selected, and what it is doing: in the layout, so it is seen on every surface.
            val captioned = marked ?: scene.nucleus
            Text(
                listOfNotNull(captioned.label.takeIf { it.isNotBlank() }, captioned.taskLabel?.takeIf { it.isNotBlank() }, captioned.state.name).joinToString(" · "),
                color = androidx.compose.ui.graphics.Color(0xFFE9F1EF), maxLines = 1,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
            )
            // Where Compose cannot be drawn over the 3D surface (the desktop, the web), what the selected creature waits on the keeper
            // for is a row here instead of floating beside it.
            val actionsHere = LocalSpatialCreatureActions.current
            val waitingHere = creatureActionsFor(marked?.let { run.taskRuns[TaskDefinitionId(it.id)] })
            if (!composeDrawsOverSpatialSurface() && actionsHere != null && marked != null && waitingHere.isNotEmpty()) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CreatureActionPills(waitingHere, actionsHere, marked.id)
                }
            }
            val lights = spatialLights(clock, scene, frame, sporeUses, pulses, beatRates, beatPhases.toMap(), bursts = bursts, pulseRates = pulseRates)
            var surfaceSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
            var surfaceOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            val fit = remember(frame, surfaceSize) {
                if (surfaceSize.height > 0) fitDistance(frame, surfaceSize.width.toFloat() / surfaceSize.height) else 0f
            }
            val renderCamera = camera.renderCamera(if (reduced) 0f else motionPhase, if (reduced) focusGoal else focusPosition, fit).copy(highlight = marked?.position)
            Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { surfaceSize = it }
                .onGloballyPositioned { surfaceOrigin = it.positionInWindow() }) {
            fun selectAgent(id: String) {
                memoryId = null
                colonyFocusId = id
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
                    "empty" -> { memoryId = null; colonyFocusId = null; camera = camera.clearFocus(); onEmpty() }
                    "orbit" -> camera = camera.orbit(input.x, input.y)
                    "pan" -> camera = camera.pan(SpatialPoint(input.x, input.y, input.z))
                    "zoom" -> camera = camera.zoom(input.x)
                    "error" -> onFailure()
                }
            }, modifier = Modifier.fillMaxSize())
            // The tour rings the creature the hive just acted on. Its bounds are where the creature is on this surface, in the window.
            val spotlight = com.hereliesaz.geministrator.tour.CreatureSpots.focus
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
            // What the selected creature waits on the keeper for, beside the creature itself: the same decisions as its panel.
            val creatureActions = LocalSpatialCreatureActions.current
            val selectedBody = frame.bodies.firstOrNull { it.id == colonyFocusId }
            val waitingOn = creatureActionsFor(selectedBody?.let { run.taskRuns[TaskDefinitionId(it.id)] })
            val anchor = if (composeDrawsOverSpatialSurface() && creatureActions != null && selectedBody != null && waitingOn.isNotEmpty() && surfaceSize.height > 0) {
                renderCamera.screenOf(selectedBody.position, surfaceSize.width.toFloat() / surfaceSize.height)
            } else null
            if (anchor != null && selectedBody != null) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                val x = (anchor.first * surfaceSize.width).toInt()
                val y = (anchor.second * surfaceSize.height).toInt()
                val gap = with(density) { 28.dp.roundToPx() }
                Column(
                    Modifier.offset { androidx.compose.ui.unit.IntOffset(
                        (x + gap).coerceIn(0, (surfaceSize.width - with(density) { 150.dp.roundToPx() }).coerceAtLeast(0)),
                        (y - gap).coerceIn(0, (surfaceSize.height - with(density) { 96.dp.roundToPx() }).coerceAtLeast(0)),
                    ) },
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CreatureActionPills(waitingOn, creatureActions!!, selectedBody.id)
                }
            }
            }
            memoryId?.let { id -> memory?.notes?.get(id) }?.let { note ->
                Column(Modifier.weight(.65f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp)) {
                    NotePanel(note, onSelect = { id -> if (memory?.notes?.containsKey(id) == true) memoryId = id },
                        onClose = { memoryId = null })
                }
            }
        }
    }
}

/** What a creature waits on the keeper for, as pills: Approve, Send the plan back, Retry or Stop. */
@Composable
private fun CreatureActionPills(waitingOn: List<CreatureAction>, creatureActions: SpatialCreatureActions, id: String) {
    waitingOn.forEach { action ->
        AzphaltPill(
            stringResource(when (action) {
                CreatureAction.Approve -> Res.string.spatial_action_approve
                CreatureAction.RejectPlan -> Res.string.spatial_action_reject_plan
                CreatureAction.Retry -> Res.string.spatial_action_retry
                CreatureAction.Stop -> Res.string.spatial_action_stop
            }),
            "spatial-action-${action.name}-$id",
            onClick = {
                when (action) {
                    CreatureAction.Approve -> creatureActions.approve(id)
                    CreatureAction.RejectPlan -> creatureActions.rejectPlan(id)
                    CreatureAction.Retry -> creatureActions.resolveEscalation(id, true)
                    CreatureAction.Stop -> creatureActions.resolveEscalation(id, false)
                }
            },
        )
    }
}
