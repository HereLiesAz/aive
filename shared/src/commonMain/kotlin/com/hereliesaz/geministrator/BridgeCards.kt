package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.layout
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.memory.BridgeGap
import com.hereliesaz.geministrator.memory.BridgeKind
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.bridge_caption_gap
import com.hereliesaz.geministrator.resources.bridge_caption_handoff
import com.hereliesaz.geministrator.resources.bridge_dismiss
import com.hereliesaz.geministrator.resources.bridge_failed
import com.hereliesaz.geministrator.resources.bridge_no_difference
import com.hereliesaz.geministrator.resources.bridge_only_in
import com.hereliesaz.geministrator.resources.bridge_owner
import com.hereliesaz.geministrator.resources.bridge_synthesize
import com.hereliesaz.geministrator.resources.bridge_working
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private val BRIDGE_CARD_WIDTH = 280.dp

/** Writes one UI event of a run to its journal (`workflow/UiEventJournal.kt`): (run, kind, JSON payload, x, y); what the world showed or the keeper changed there. */
internal typealias UiEventRecorder = suspend (com.hereliesaz.geministrator.domain.WorkflowRunId, String, String, Double, Double) -> Unit

/** The writer the app gives the world for the shown run's journal; null where nothing is kept (a draft, a test). */
internal val LocalUiEventRecorder = androidx.compose.runtime.staticCompositionLocalOf<UiEventRecorder?> { null }

/**
 * The cards across the Memory Web's gaps (docs/Memory-Web.md): each floats where its gap is, holds only that gap's controls, and goes when the gap
 * closes or the keeper dismisses it. [gaps] are what Rust found for the web as it stands; [positions] places each note in the world;
 * [screenOf] gives the window fraction of a world point (null when it is behind the camera); [specialists] are the run's (id, label); [titleOf]
 * names a note; [synthesize] bridges a gap's two hubs, with the chosen specialist, and says whether it was done.
 * Every card emitted and every widget the keeper changes goes to [record] (the run journal's UI-event record: kind, JSON payload, x, y), and a card
 * that goes because its gap closed is recorded as gone. While a pointer or finger is down on a card, or focus is in it, [onHeld] is given the ids of
 * the cards held (so the world keeps the notes around them where they are: pin on touch).
 */
@Composable
internal fun BridgeCardLayer(
    gaps: List<BridgeGap>,
    positions: Map<String, SpatialPoint>,
    surface: IntSize,
    screenOf: (SpatialPoint) -> Pair<Float, Float>?,
    specialists: List<Pair<String, String>>,
    titleOf: (String) -> String,
    synthesize: suspend (gap: BridgeGap, owner: String?) -> Boolean,
    record: (kind: String, payloadJson: String, x: Double, y: Double) -> Unit,
    onHeld: (Set<String>) -> Unit = {},
    modifier: Modifier = Modifier,
    /** The cards give way (a phone's panel is open): nothing is drawn or touched, and what was dismissed or is being synthesized carries on. */
    hidden: Boolean = false,
) {
    var dismissed by remember { mutableStateOf(emptySet<String>()) }
    DisposableEffect(Unit) { onDispose { onHeld(emptySet()) } }
    LaunchedEffect(gaps) { dismissed = stillDismissed(dismissed, gaps) }
    val visible = visibleBridges(gaps, dismissed)
    var shown by remember { mutableStateOf(emptySet<String>()) }
    val lastAnchors = remember { HashMap<String, SpatialPoint>() }
    var touching by remember { mutableStateOf(emptySet<String>()) }
    var focused by remember { mutableStateOf(emptySet<String>()) }
    val held = (touching + focused).filterTo(HashSet()) { id -> !hidden && visible.any { it.id == id } }
    LaunchedEffect(held) { onHeld(held) }
    LaunchedEffect(visible.map { it.id }, hidden) {
        val now = visible.mapTo(HashSet()) { it.id }
        // A card no longer shown because its gap closed (a dismissal was recorded as its own change) is recorded as gone, where it stood.
        (shown - now - dismissed).forEach { id -> lastAnchors[id]?.let { record(BridgeWidget.Dissolved.kind, bridgeWidgetPayload(id, "gone"), it.x.toDouble(), it.y.toDouble()) } }
        visible.filter { !hidden && it.id !in shown }.forEach { gap ->
            val anchor = bridgeAnchor(gap, positions) ?: return@forEach
            lastAnchors[gap.id] = anchor
            record(BRIDGE_CARD_SHOWN, bridgeCardPayload(gap, anchor, bridgeOwnerChoices(gap, specialists)), anchor.x.toDouble(), anchor.y.toDouble())
        }
        // A card that could not be seen has not been shown.
        shown = if (hidden) shown.intersect(now) else now
    }
    if (surface.width <= 0 || surface.height <= 0) return
    visible.forEach { gap ->
        val anchor = bridgeAnchor(gap, positions) ?: return@forEach
        val (fx, fy) = screenOf(anchor) ?: return@forEach
        if (fx !in 0f..1f || fy !in 0f..1f) return@forEach
        Box(
            modifier
                // Left unplaced while hidden, not removed: a synthesis in flight belongs to the card.
                .layout { measurable, constraints ->
                    val card = measurable.measure(constraints)
                    layout(card.width, card.height) { if (!hidden) card.place(0, 0) }
                }
                .offset {
                    val cardWidth = BRIDGE_CARD_WIDTH.roundToPx()
                    IntOffset(
                        (fx * surface.width).roundToInt().minus(cardWidth / 2).coerceIn(0, (surface.width - cardWidth).coerceAtLeast(0)),
                        (fy * surface.height).roundToInt().minus(40.dp.roundToPx()).coerceAtLeast(0),
                    )
                }
                // After the offset, so they cover the card where it stands. Watched before the card's own controls see the event, never consumed:
                // the finger is down while any change of the event is pressed.
                .pointerInput(gap.id) {
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
                            touching = if (down) touching + gap.id else touching - gap.id
                        }
                    }
                }
                .onFocusChanged { focused = if (it.hasFocus) focused + gap.id else focused - gap.id },
        ) {
            BridgeCard(
                gap, titleOf, bridgeOwnerChoices(gap, specialists),
                synthesize = synthesize,
                record = { widget, value -> record(widget.kind, bridgeWidgetPayload(gap.id, value), anchor.x.toDouble(), anchor.y.toDouble()) },
                onDismiss = { dismissed = dismissed + gap.id },
            )
        }
    }
}

/** One gap's card: the differing terms of its two sides, who owns the handoff, and the two things to do: synthesize the bridge, or dismiss the card. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BridgeCard(
    gap: BridgeGap,
    titleOf: (String) -> String,
    choices: List<Pair<String, String>>,
    synthesize: suspend (BridgeGap, String?) -> Boolean,
    /** Every widget change, for the run journal. */
    record: (BridgeWidget, String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var owner by remember(gap.id) { mutableStateOf(choices.firstOrNull()?.first) }
    var working by remember(gap.id) { mutableStateOf(false) }
    var failed by remember(gap.id) { mutableStateOf(false) }
    val nameA = titleOf(gap.a.hub)
    val nameB = titleOf(gap.b.hub)
    HudCard(modifier.width(BRIDGE_CARD_WIDTH)) {
        HudCaption(stringResource(if (gap.kind == BridgeKind.StalledHandoff) Res.string.bridge_caption_handoff else Res.string.bridge_caption_gap))
        Text(
            "$nameA · $nameB",
            style = TextStyle(fontFamily = hudSerif(androidx.compose.ui.text.font.FontWeight.Medium), fontSize = 17.sp, color = HudInk),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        // The quick compare: what only one side says.
        TermsLine(stringResource(Res.string.bridge_only_in, nameA), gap.onlyA)
        TermsLine(stringResource(Res.string.bridge_only_in, nameB), gap.onlyB)
        if (gap.onlyA.isEmpty() && gap.onlyB.isEmpty()) Text(stringResource(Res.string.bridge_no_difference), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, color = HudDim))
        if (choices.size > 1) {
            HudCaption(stringResource(Res.string.bridge_owner))
            choices.forEach { (id, label) ->
                ChoiceItem(
                    selected = owner == id,
                    onSelect = {
                        owner = id
                        record(BridgeWidget.Owner, id)
                    },
                    label = label, tag = "bridge-owner-$id",
                ) { Text(label, style = TextStyle(fontFamily = hudSerif(), fontSize = 16.sp, color = HudInk), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        if (failed) Text(stringResource(Res.string.bridge_failed), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, color = HudInk))
        // Wraps as whole buttons: squeezed side by side, "Dismiss" came out one letter to a line.
        FlowRow {
            HudAction(
                stringResource(if (working) Res.string.bridge_working else Res.string.bridge_synthesize),
                onClick = {
                    working = true
                    failed = false
                    scope.launch {
                        val done = synthesize(gap, owner)
                        record(BridgeWidget.Synthesize, if (done) "queued:" + (owner ?: "") else "refused")
                        failed = !done
                        working = false
                    }
                },
                enabled = !working, tag = "bridge-synthesize",
            )
            val dismiss = {
                record(BridgeWidget.Dismiss, "dismissed")
                onDismiss()
            }
            HudAction(stringResource(Res.string.bridge_dismiss), onClick = dismiss, tag = "bridge-dismiss")
        }
    }
}

@Composable
private fun TermsLine(heading: String, terms: List<String>) {
    if (terms.isEmpty()) return
    HudCaption(heading)
    Text(terms.joinToString(", "), style = TextStyle(fontFamily = hudSerif(), fontSize = 16.sp, color = HudInk), maxLines = 3, overflow = TextOverflow.Ellipsis)
}
