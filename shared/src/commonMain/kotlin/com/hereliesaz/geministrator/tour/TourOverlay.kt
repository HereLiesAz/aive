package com.hereliesaz.geministrator.tour

import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Modifier
import com.hereliesaz.geministrator.abovePrompts
import com.hereliesaz.geministrator.belowHudBand
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import com.hereliesaz.geministrator.AzphaltMotion
import com.hereliesaz.geministrator.DialogWidths
import com.hereliesaz.geministrator.HudAction
import com.hereliesaz.geministrator.HudCard
import com.hereliesaz.geministrator.HudGlyph
import com.hereliesaz.geministrator.HudInk
import com.hereliesaz.geministrator.HudLine
import com.hereliesaz.geministrator.LocalHudBottomInset
import com.hereliesaz.geministrator.dialogSurface
import com.hereliesaz.geministrator.frosted
import com.hereliesaz.geministrator.hudCaps
import com.hereliesaz.geministrator.hudSerif
import com.hereliesaz.geministrator.PlatformBackHandler
import com.hereliesaz.geministrator.azphaltLiveRegion
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.tour_back
import com.hereliesaz.geministrator.resources.tour_stage_withered
import com.hereliesaz.geministrator.resources.tour_stage_waiting
import com.hereliesaz.geministrator.resources.tour_stage_working
import com.hereliesaz.geministrator.resources.tour_stage_checking
import com.hereliesaz.geministrator.resources.tour_stage_retrying
import com.hereliesaz.geministrator.resources.tour_stage_needs_you
import com.hereliesaz.geministrator.resources.tour_stage_done
import com.hereliesaz.geministrator.resources.tour_stage_failed
import com.hereliesaz.geministrator.resources.tour_stage_cancelled
import com.hereliesaz.geministrator.resources.tour_hive_egg_growth
import com.hereliesaz.geministrator.resources.tour_hive_more
import com.hereliesaz.geministrator.resources.tour_failed_line
import com.hereliesaz.geministrator.resources.tour_hide
import com.hereliesaz.geministrator.resources.tour_preparing_line
import com.hereliesaz.geministrator.resources.tour_got_it
import com.hereliesaz.geministrator.resources.tour_know_this
import com.hereliesaz.geministrator.resources.tour_less
import com.hereliesaz.geministrator.resources.tour_more
import com.hereliesaz.geministrator.resources.tour_pause
import com.hereliesaz.geministrator.resources.tour_paused_line
import com.hereliesaz.geministrator.resources.tour_reply_lost
import com.hereliesaz.geministrator.resources.tour_reply_show
import com.hereliesaz.geministrator.resources.tour_reply_sort_of
import com.hereliesaz.geministrator.resources.tour_reply_yes
import com.hereliesaz.geministrator.resources.tour_resume
import com.hereliesaz.geministrator.resources.tour_state_description
import com.hereliesaz.geministrator.resources.tour_step_count
import com.hereliesaz.geministrator.resources.tour_stop
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/**
 * Escape hides the tour layer on desktop and the web. Applied to the shell's root so it works wherever focus is; it
 * only consumes Escape while a tour is showing, and never traps focus.
 */
fun Modifier.tourEscapeKey(): Modifier = onPreviewKeyEvent { event ->
    if ((TourController.active || TourController.closingOpen) && event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
        TourController.escape()
        true
    } else false
}

/**
 * The tutorial layer, drawn last at the shell root. It dims the real screen, rings one registered control, and shows
 * one plain sentence with fixed controls. It is a hint layer, not a modal: touches pass through the dimming to the real
 * controls, focus is never trapped (the card is ordinary focusable controls beside the app), and the layer never taps,
 * types or navigates for the keeper and never reads a field's value. With no tour running it draws nothing.
 */
@Composable
fun TourOverlayHost() {
    val state = TourController.state
    val preparation = TourController.preparation
    // No lesson yet: say what is happening (writing the tour, or that it could not be written) instead of drawing nothing.
    if (preparation != TourPreparation.None && (state == null || (state.lessons.isEmpty() && state.phase != TourPhase.Dismissed))) {
        PreparationLine(failed = preparation == TourPreparation.Failed)
        return
    }
    if (state == null || state.phase == TourPhase.Dismissed) return
    // After the last step the layer is gone, except while the closing question (do you feel you know what you are doing now) is open.
    val closing = state.finished && state.checkInLine != null
    if (state.finished && !closing) return
    PlatformBackHandler(enabled = true) { TourController.escape() }
    // The checkpoint allowance: after it, the "if missed" line shows once.
    // Keyed on the lesson's arrival too: one written after its step began still gets its "if missed" line.
    LaunchedEffect(state.index, state.phase, state.current != null) {
        if (state.phase == TourPhase.Showing && state.current != null) {
            delay(TeachingLimits.CHECKPOINT_WAIT_MILLIS)
            TourController.dispatch(TourAction.WaitElapsed)
        }
    }
    if (state.phase == TourPhase.Paused) {
        PausedLine()
        return
    }
    if (closing) {
        ClosingCard(state.checkInLine.orEmpty())
        return
    }
    val step = state.current ?: return
    TourLayer(state, step)
}

/** The tour's words: the HUD's serif, in its ink, so a lesson reads as the rest of the world does. */
private val tourBody: TextStyle
    @Composable get() = TextStyle(fontFamily = hudSerif(FontWeight.Normal), fontSize = 17.sp, lineHeight = 24.sp, color = HudInk)

/** One line on the HUD's glass with an action at its end: the tour's quiet states (writing, paused). */
@Composable
private fun TourPill(line: String, action: @Composable () -> Unit) {
    val shape = RectangleShape
    Box(Modifier.fillMaxSize().padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + LocalHudBottomInset.current), contentAlignment = Alignment.BottomEnd) {
        Row(
            Modifier.dialogSurface().padding(start = 18.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(line.uppercase(), style = hudCaps(10, HudInk))
            action()
        }
    }
}

/** The closing question on its own card: the same check-in line and the same four quick replies, with Stop to hide it. */
@Composable
private fun ClosingCard(line: String) {
    Box(Modifier.fillMaxSize().padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + LocalHudBottomInset.current), contentAlignment = Alignment.BottomCenter) {
        HudCard(Modifier.widthIn(max = DialogWidths.TourClosing)) {
            Text(plain(line), style = tourBody)
            CheckInReplies()
            HudAction(stringResource(Res.string.tour_stop), { TourController.escape() }, tag = "tour-stop")
        }
    }
}

/**
 * One line on the step's own card about the swarm the tour sits beside: the creature the tour is on, else the first still going
 * on, its stage, and how many more there are. It rides the card instead of floating over the page, so it never covers the
 * breadcrumb, the creature count, a creature's sheet or the keeper's messages. Null when there are no creatures yet.
 */
@Composable
private fun hiveLineText(lines: List<CreatureLine>, focus: String?): String? {
    if (lines.isEmpty()) return null
    val finished = setOf(CreatureStage.Done, CreatureStage.Cancelled, CreatureStage.Withered)
    val line = lines.firstOrNull { it.id == focus } ?: lines.firstOrNull { it.stage !in finished } ?: lines.first()
    val stage = when (line.stage) {
        CreatureStage.Egg -> stringResource(Res.string.tour_hive_egg_growth, ((line.growth ?: 0f) * 100).toInt())
        CreatureStage.Withered -> stringResource(Res.string.tour_stage_withered)
        CreatureStage.Waiting -> stringResource(Res.string.tour_stage_waiting)
        CreatureStage.Working -> stringResource(Res.string.tour_stage_working)
        CreatureStage.Checking -> stringResource(Res.string.tour_stage_checking)
        CreatureStage.Retrying -> stringResource(Res.string.tour_stage_retrying)
        CreatureStage.NeedsYou -> stringResource(Res.string.tour_stage_needs_you)
        CreatureStage.Done -> stringResource(Res.string.tour_stage_done)
        CreatureStage.Failed -> stringResource(Res.string.tour_stage_failed)
        CreatureStage.Cancelled -> stringResource(Res.string.tour_stage_cancelled)
    }
    val more = if (lines.size > 1) ", " + stringResource(Res.string.tour_hive_more, lines.size - 1) else ""
    return "${plain(line.name)} · $stage$more"
}

@Composable
private fun PreparationLine(failed: Boolean) {
    TourPill(stringResource(if (failed) Res.string.tour_failed_line else Res.string.tour_preparing_line)) {
        HudAction(
            stringResource(if (failed) Res.string.tour_hide else Res.string.tour_stop),
            {
                TourController.preparation = TourPreparation.None
                if (!failed) TourController.escape()
            },
            tag = "tour-prep-hide",
        )
    }
}

@Composable
private fun PausedLine() {
    TourPill(stringResource(Res.string.tour_paused_line)) {
        HudAction(stringResource(Res.string.tour_resume), { TourController.dispatch(TourAction.Resume) }, glyph = HudGlyph.Play, tag = "tour-resume")
    }
}

@Composable
private fun TourLayer(state: TourState, step: LessonPayload) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val targetId = TourTargetId.fromId(step.target)
    // Pointed at the hive, the ring goes to the creature the hive just acted on when it is on screen.
    val creatureBounds: Rect? = if (targetId == TourTargetId.HIVE_CREATURES) CreatureSpots.focus?.let { CreatureSpots.boundsOf(it) } else null
    val windowBounds: Rect? = creatureBounds ?: targetId?.let { TourTargetRegistry.boundsOf(it) }
    val hole = windowBounds?.translate(-origin.x, -origin.y)?.inflate(6f)
    var height by remember { mutableStateOf(0f) }
    val pulse = pulseAlpha()
    val ringColor = HudInk
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned {
                origin = it.positionInWindow()
                height = it.size.height.toFloat()
            }
            // Drawing only: no pointer handling, so every touch reaches the real screen.
            .drawBehind {
                val dim = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(Offset.Zero, size))
                    if (hole != null) addRoundRect(RoundRect(hole, CornerRadius(14f, 14f)))
                }
                // Nothing to point at (the target is off screen): no scrim, so the screen stays readable under the caption.
                if (hole != null) drawPath(dim, Color(0x99051518))
                if (hole != null) {
                    drawRoundRect(
                        color = ringColor.copy(alpha = pulse),
                        topLeft = hole.topLeft,
                        size = Size(hole.width, hole.height),
                        cornerRadius = CornerRadius(14f, 14f),
                        style = Stroke(width = 3f),
                    )
                }
            },
        // The card sits on the half of the screen away from the ring, so the control stays clear.
        contentAlignment = if (hole != null && hole.center.y > height / 2f) Alignment.TopCenter else Alignment.BottomCenter,
    ) {
        // On the top half the card hangs below the header, so the breadcrumb and the page title stay readable under it.
        val onTop = hole != null && hole.center.y > height / 2f
        // At the bottom it stands above the prompts and the rail (LocalHudBottomInset), never over the field or the places.
        Box((if (onTop) Modifier.belowHudBand() else Modifier.abovePrompts())) { TourCard(state, step) }
    }
}

/** A still ring under reduce motion; otherwise a slow pulse. */
@Composable
private fun pulseAlpha(): Float {
    if (AzphaltMotion.reduceMotion) return 1f
    val clock = rememberInfiniteTransition(label = "tour-ring")
    val alpha by clock.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
        label = "tour-ring-alpha",
    )
    return alpha
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TourCard(state: TourState, step: LessonPayload) {
    val count = stringResource(Res.string.tour_step_count, state.stepNumber, state.stepTotal)
    val stateText = stringResource(Res.string.tour_state_description, state.stepNumber, state.stepTotal)
    HudCard(Modifier.padding(16.dp).widthIn(max = DialogWidths.TourStep)) {
        // The step is announced on its own; the buttons below stay separate, reachable controls.
        Column(
            Modifier.azphaltLiveRegion().semantics { stateDescription = stateText },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text((step.voice?.let { plain(it, 40) + " · " + count } ?: count).uppercase(), style = hudCaps(10))
            // Generated text is untrusted: plain Text only, never parsed or linked.
            Text(plain(state.note ?: step.sentence), style = tourBody)
        }
        hiveLineText(TourController.hive, CreatureSpots.focus)?.let { line ->
            Text(line.uppercase(), style = hudCaps(10), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (state.explainOpen) Text(plain(step.explain), style = tourBody)
        if (state.missedShown) Text(plain(step.ifMissed), style = tourBody)
        state.checkInLine?.let { line ->
            Text(plain(line), style = tourBody)
            CheckInReplies()
        }
        FlowRow(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            if (state.index > 0) HudAction(stringResource(Res.string.tour_back), { TourController.dispatch(TourAction.Back) }, tag = "tour-back")
            HudAction(
                stringResource(if (state.explainOpen) Res.string.tour_less else Res.string.tour_more),
                { TourController.dispatch(TourAction.ToggleExplain) }, tag = "tour-more",
            )
            HudAction(stringResource(Res.string.tour_got_it), { TourController.dispatch(TourAction.Next) }, glyph = HudGlyph.Check, tag = "tour-got-it")
            // Pause and "I know this" are secondary: shown with the longer explanation, so a step has three buttons, not six.
            if (state.explainOpen) {
                HudAction(stringResource(Res.string.tour_know_this), { TourController.dispatch(TourAction.KnowThis) }, tag = "tour-know-this")
                HudAction(stringResource(Res.string.tour_pause), { TourController.dispatch(TourAction.Pause) }, tag = "tour-pause")
            }
            HudAction(stringResource(Res.string.tour_stop), { TourController.escape() }, tag = "tour-stop")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CheckInReplies() {
    FlowRow(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        HudAction(stringResource(Res.string.tour_reply_yes), { TourController.reply(CheckInReply.Yes) }, tag = "tour-yes")
        HudAction(stringResource(Res.string.tour_reply_sort_of), { TourController.reply(CheckInReply.SortOf) }, tag = "tour-sort-of")
        HudAction(stringResource(Res.string.tour_reply_lost), { TourController.reply(CheckInReply.Lost) }, tag = "tour-lost")
        HudAction(stringResource(Res.string.tour_reply_show), { TourController.reply(CheckInReply.ShowMe) }, tag = "tour-show")
    }
}

/**
 * Control characters out and a length cap, so a model's text can never break the card; it is shown as literal text. A model that
 * escapes an apostrophe or a quote the way a shell or a JSON writer does leaves a stray backslash the keeper would read, so an
 * escaped apostrophe or quote reads as the plain character.
 */
internal fun plain(text: String, maxChars: Int = TeachingLimits.PAYLOAD_MAX_CHARS): String =
    text.filter { it == '\n' || !it.isISOControl() }.replace("\\'", "'").replace("\\\"", "\"").take(maxChars)
