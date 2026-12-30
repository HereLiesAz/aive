package com.hereliesaz.geministrator

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.WebEdge
import com.hereliesaz.geministrator.memory.WebGraph
import com.hereliesaz.geministrator.memory.WebLayout
import com.hereliesaz.geministrator.memory.WebNode
import com.hereliesaz.geministrator.memory.WebNote
import com.hereliesaz.geministrator.memory.WebPoint
import com.hereliesaz.geministrator.memory.webLayoutNatively
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.mempanel_inspect_failed
import com.hereliesaz.geministrator.resources.mempanel_inspect_none
import com.hereliesaz.geministrator.resources.notelist_some
import com.hereliesaz.geministrator.resources.notemap_closer
import com.hereliesaz.geministrator.resources.notemap_described
import com.hereliesaz.geministrator.resources.notemap_farther
import com.hereliesaz.geministrator.resources.notemap_lead
import com.hereliesaz.geministrator.resources.notemap_whole
import com.hereliesaz.geministrator.resources.places_loading
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/*
 * The shown swarm's memory notes as two pages of the Memory place: a list, heaviest first, and a flat map (docs/Memory-Web.md). Both read the
 * graph the world draws and open the same note; neither keeps anything of its own.
 */

/** The most the map draws, the heaviest notes and the strongest links between them. */
internal const val MAP_NOTES = 1_200
internal const val MAP_LINKS = 3_000

/** How many of the heaviest notes on the map are named. */
private const val MAP_NAMES = 12

/** How near a tap must be to a note, in dp. */
private const val MAP_REACH_DP = 24f

/** [nodes] with the heaviest first; the title settles a tie. */
internal fun notesByWeight(nodes: List<WebNode>): List<WebNode> =
    nodes.sortedWith(compareByDescending<WebNode> { it.size }.thenBy { it.title })

/** The part of [graph] the map draws: the heaviest [notes] and, among them, the strongest [links]. */
internal fun mapGraph(graph: WebGraph, notes: Int = MAP_NOTES, links: Int = MAP_LINKS): WebGraph {
    val kept = notesByWeight(graph.nodes).take(notes)
    val ids = kept.mapTo(hashSetOf()) { it.id }
    val edges: List<WebEdge> = graph.edges.filter { it.from in ids && it.to in ids }.sortedByDescending { it.weight }.take(links)
    return WebGraph(kept, edges)
}

/** Where the map is looked at from: how close, and how far its centre has been dragged, in pixels. */
internal data class MemoryMapView(val zoom: Float = 1f, val panX: Float = 0f, val panY: Float = 0f) {
    /** Pixels to one unit of the layout, for a map of [width] by [height] whose layout fits inside [radius]. */
    fun scale(width: Float, height: Float, radius: Float): Float = min(width, height) / 2f * FIT / max(radius, MIN_RADIUS) * zoom

    fun place(point: WebPoint, width: Float, height: Float, radius: Float): Offset {
        val scale = scale(width, height, radius)
        return Offset(width / 2f + panX + point.x * scale, height / 2f + panY + point.y * scale)
    }

    /** Dragged by ([dx], [dy]) and brought [by] times closer, keeping what is under ([x], [y]), measured from the map's centre, where it is. */
    fun moved(dx: Float, dy: Float, by: Float = 1f, x: Float = 0f, y: Float = 0f): MemoryMapView {
        val next = (zoom * by).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val ratio = next / zoom
        return MemoryMapView(next, x - (x - panX) * ratio + dx, y - (y - panY) * ratio + dy)
    }

    /** The note nearest ([x], [y]) of those within [reach] pixels, or null. */
    fun nearest(notes: List<WebNode>, layout: WebLayout, width: Float, height: Float, x: Float, y: Float, reach: Float): String? =
        notes.mapNotNull { note ->
            val at = layout.positions[note.id]?.let { place(it, width, height, layout.fitRadius) } ?: return@mapNotNull null
            val away = sqrt((at.x - x) * (at.x - x) + (at.y - y) * (at.y - y))
            if (away <= reach) note.id to away else null
        }.minByOrNull { it.second }?.first

    companion object {
        const val MIN_ZOOM = .5f
        const val MAX_ZOOM = 40f
        private const val FIT = .92f
        private const val MIN_RADIUS = .001f
    }
}

/** What a page has read of the bank: [graph], how many notes there are in all, and the map's layout where one was asked for. */
private class ReadWeb(val graph: WebGraph, val size: Int, val layout: WebLayout?)

private suspend fun readWeb(controller: MemoryLayerController, bank: String, laidOut: Boolean): ReadWeb = withContext(Dispatchers.Default) {
    val web = controller.hiveWebForRun(bank, emptyList())
    val layout = if (!laidOut || web.spatial.nodes.isEmpty()) null
    else controller.cachedMycelialLayout(bank, web.spatial)
        ?: webLayoutNatively(web.spatial, spatialLayoutIterations(web.spatial.nodes.size)).also { controller.saveMycelialLayout(bank, it) }
    ReadWeb(web.spatial, web.size, layout)
}

/** Reads what [read] answers, off the main thread's hands; a failure is logged and is a failure, not nothing. */
private suspend fun <T> webResult(read: suspend () -> T): Result<T> = try {
    Result.success(read())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    appLog("Memory web", "The notes could not be read: ${failure::class.simpleName}: ${failure.message}".take(300))
    Result.failure(failure)
}

/** Reads the shown swarm's web and draws [content] over it, or the note the keeper opened from it. */
@Composable
private fun WebPage(keeper: MemoryKeeperActions, laidOut: Boolean, content: @Composable (ReadWeb, (String) -> Unit) -> Unit) {
    val controller = keeper.controller
    val bank = shownBank(controller)
    val revision by controller.webRevision.collectAsState()
    var opened by remember(bank) { mutableStateOf<String?>(null) }
    val read by produceState<Result<ReadWeb>?>(null, controller, bank, revision) {
        value = bank?.let { shown -> webResult { readWeb(controller, shown, laidOut) } } ?: Result.success(ReadWeb(WebGraph(emptyList(), emptyList()), 0, null))
    }
    // Null while it is read; a success holding null is a note that is no longer there.
    val note by produceState<Result<WebNote?>?>(null, controller, bank, opened, revision) {
        val id = opened
        if (value?.getOrNull()?.node?.id != id) value = null
        value = if (id == null || bank == null) null else webResult { withContext(Dispatchers.Default) { controller.webNoteForRun(bank, id) } }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (opened != null) {
            val shown = note
            val words = shown?.getOrNull()
            PageHeader(words?.node?.title.orEmpty(), tag = "memory-note-back") { opened = null }
            when {
                shown == null -> Text(stringResource(Res.string.places_loading), style = deviceDim)
                words == null -> Text(stringResource(Res.string.mempanel_inspect_failed), style = deviceDim)
                else -> {
                    Text("${webGroupLabel(words.node.group)} · ${words.node.kind}".uppercase(), style = hudCaps(10))
                    NoteWords(words, onSelect = { opened = it })
                }
            }
        } else {
            ShownSwarm(controller)
            val web = read
            when {
                web == null -> Text(stringResource(Res.string.places_loading), style = deviceDim)
                web.isFailure -> Text(stringResource(Res.string.mempanel_inspect_failed), style = deviceDim)
                else -> {
                    val held = web.getOrThrow()
                    if (held.graph.nodes.isEmpty()) Text(stringResource(Res.string.mempanel_inspect_none), style = deviceDim)
                    else content(held) { opened = it }
                }
            }
        }
    }
}

/** The shown swarm's notes in a list, the heaviest first. */
@Composable
internal fun MemoryNotesList(keeper: MemoryKeeperActions) = WebPage(keeper, laidOut = false) { web, open ->
    val notes = remember(web) { notesByWeight(web.graph.nodes) }
    if (web.size > notes.size) Text(stringResource(Res.string.notelist_some, notes.size, web.size), style = deviceDim)
    StepThrough(notes, step = 24, tag = "memory-notes-more") { note ->
        TapItem({ open(note.id) }, note.title, tag = "memory-note-${note.id}") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(8.dp).background(webGroupColor(note.group)))
                Text(note.title, style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(webGroupLabel(note.group).uppercase(), style = hudCaps(9))
        }
    }
}

/** The shown swarm's notes on a flat map: drag it, pinch or use the buttons to come closer, tap a note to read it. The colours are named under it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MemoryNotesMap(keeper: MemoryKeeperActions) = WebPage(keeper, laidOut = true) { web, open ->
    val layout = web.layout ?: return@WebPage
    val drawn = remember(web) { mapGraph(web.graph) }
    var view by remember(web) { mutableStateOf(MemoryMapView()) }
    val onOpen by rememberUpdatedState(open)
    val measurer = rememberTextMeasurer()
    val nameStyle = hudCaps(9).copy(color = HudInk)
    val described = stringResource(Res.string.notemap_described, drawn.nodes.size)
    Text(stringResource(Res.string.notemap_lead), style = deviceDim)
    Canvas(
        Modifier.fillMaxWidth().height(360.dp).clipToBounds().testTag("memory-map").semantics { contentDescription = described }
            .pointerInput(web) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    view = view.moved(pan.x, pan.y, zoom, centroid.x - size.width / 2f, centroid.y - size.height / 2f)
                }
            }
            .pointerInput(web) {
                detectTapGestures { at ->
                    view.nearest(drawn.nodes, layout, size.width.toFloat(), size.height.toFloat(), at.x, at.y, MAP_REACH_DP.dp.toPx())?.let(onOpen)
                }
            },
    ) {
        val at = drawn.nodes.mapNotNull { note -> layout.positions[note.id]?.let { note.id to view.place(it, size.width, size.height, layout.fitRadius) } }.toMap()
        drawn.edges.forEach { edge ->
            val from = at[edge.from]
            val to = at[edge.to]
            if (from != null && to != null) drawLine(HudDim.copy(alpha = .15f + .35f * edge.weight.coerceIn(0f, 1f)), from, to, strokeWidth = 1.dp.toPx())
        }
        // The lightest first, so a heavy note is never hidden under a light one.
        drawn.nodes.asReversed().forEach { note ->
            val centre = at[note.id] ?: return@forEach
            val side = (4f + 8f * note.size.coerceIn(0f, 1f)).dp.toPx()
            drawRect(webGroupColor(note.group), Offset(centre.x - side / 2f, centre.y - side / 2f), Size(side, side))
        }
        drawn.nodes.take(MAP_NAMES).forEach { note ->
            val centre = at[note.id] ?: return@forEach
            val name = measurer.measure(note.title, nameStyle, overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = 120.dp.roundToPx()))
            drawText(name, topLeft = Offset(centre.x + 8.dp.toPx(), centre.y - name.size.height / 2f))
        }
    }
    Row {
        HudIconButton(HudGlyph.ZoomIn, stringResource(Res.string.notemap_closer), { view = view.moved(0f, 0f, 1.5f) }, tag = "memory-map-closer")
        HudIconButton(HudGlyph.ZoomOut, stringResource(Res.string.notemap_farther), { view = view.moved(0f, 0f, 1f / 1.5f) }, tag = "memory-map-farther")
        HudIconButton(HudGlyph.Target, stringResource(Res.string.notemap_whole), { view = MemoryMapView() }, tag = "memory-map-whole")
    }
    val families = remember(drawn) { drawn.nodes.map { it.group }.distinct().sorted() }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        families.forEach { group ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(8.dp).background(webGroupColor(group)))
                Text(webGroupLabel(group).uppercase(), style = hudCaps(9))
            }
        }
    }
}
