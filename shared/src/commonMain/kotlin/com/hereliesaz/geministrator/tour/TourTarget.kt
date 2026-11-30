package com.hereliesaz.geministrator.tour

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * The closed kinds of observable event a lesson step may wait for (docs: the tutorial design, 6.4).
 * [wire] is the spelling in a lesson payload. Only [Tapped] and [Opened] are observed by the overlay layer itself;
 * the others are observed by the follow creature from stores and the run's journal (the planner and engine work).
 */
enum class ExpectKind(val wire: String) {
    Tapped("tapped"),
    Opened("opened"),
    KeeperSection("keeperSection"),
    StoryView("storyView"),
    Approved("approved"),
    SourceConnected("sourceConnected"),
    SpendCapSet("spendCapSet"),
    SourcePinned("sourcePinned"),
    Paused("paused"),
    ViewedLong("viewedLong"),

    /** Things the swarm does, read from the run itself ([RunSignal]); a step waits on the hive, not on a tap. */
    RunHatched("runHatched"),
    RunHandedOff("runHandedOff"),
    RunArtifact("runArtifact"),
    RunDone("runDone"),
    QueenSpoke("queenSpoke"),

    /** A creature raised a need: it is waiting on the keeper (a question, an approval, or a step that stopped). */
    RunNeedRaised("runNeedRaised"),

    /** Two creatures disagreed and the queen opened a dispute (a dispute note reached Messages). */
    RunDisputeOpened("runDisputeOpened");

    companion object {
        fun fromWire(text: String): ExpectKind? = entries.firstOrNull { it.wire == text }
    }
}

/**
 * Every real control the tutorial overlay can point at: a closed set with stable semantic ids (never a position, never
 * a label text). A control is registered by tagging it with [tourTarget]. This enum is the registry: lesson validators
 * check a payload's target id against [registeredIds], and a source scan test asserts every id here is tagged on a
 * control in commonMain. It lists what CAN be pointed at; it is not an order of anything to teach.
 */
enum class TourTargetId(
    /** Key of the string resource holding the control's visible name (also in the UI word index). */
    val labelKey: String,
    /** Plain "where it lives", given to the planner as reference. */
    val place: String,
    /** Targets that must have been introduced before this one can be taught. */
    val needs: Set<TourTargetId> = emptySet(),
    /** True when the control is on screen on every screen of the shell. */
    val alwaysVisible: Boolean = false,
    /** The kinds of event that can be observed for this control. */
    val observable: Set<ExpectKind> = setOf(ExpectKind.Tapped),
) {
    PROMPTS(
        labelKey = "tour_target_prompts",
        place = "under the world, when the queen or a creature asks the keeper something",
        observable = setOf(ExpectKind.Tapped),
    ),
    GOAL_FIELD(
        labelKey = "first_hive_objective",
        place = "under the world while nothing is running, where the keeper writes the objective",
    ),
    FEED_IT_BUTTON(
        labelKey = "first_hive_feed",
        place = "under the world, beside the objective field",
    ),
    HIVE_PAUSE(
        labelKey = "hive_pause_run",
        place = "under the world while a swarm runs",
    ),
    HIVE_STOP(
        labelKey = "hive_stop_run",
        place = "under the world while a swarm runs",
    ),
    MEMORY_BUTTON(
        labelKey = "spatial_memory_view",
        place = "above the world; it swings the camera over the memory network",
    ),
    HIVE_CREATURES(
        labelKey = "tour_target_creatures",
        place = "the world, where its creatures hatch and work",
        observable = setOf(
            ExpectKind.RunHatched, ExpectKind.RunHandedOff, ExpectKind.RunArtifact, ExpectKind.RunDone,
            ExpectKind.RunNeedRaised, ExpectKind.RunDisputeOpened,
        ),
    );

    companion object {
        /** The ids a lesson may name. */
        val registeredIds: Set<String> = entries.map { it.name }.toSet()

        fun fromId(id: String): TourTargetId? = entries.firstOrNull { it.name == id }
    }
}

/** One registry row as the validators and the planner packet see it: plain data, no Compose. */
data class TargetRow(
    val id: String,
    val label: String,
    val needs: Set<String>,
    val alwaysVisible: Boolean,
    val observable: Set<ExpectKind>,
)

/** The registry as rows; [labelOf] resolves a string resource key to its text (null: the row is dropped). */
fun tourTargetRows(labelOf: (String) -> String?): List<TargetRow> = TourTargetId.entries.mapNotNull { t ->
    val label = labelOf(t.labelKey) ?: return@mapNotNull null
    TargetRow(t.name, label, t.needs.map { it.name }.toSet(), t.alwaysVisible, t.observable)
}

/** An observed fact about the real screen. Booleans only: never a field's value. */
sealed interface TourEvent {
    data class Tapped(val id: TourTargetId) : TourEvent
    data class Opened(val id: TourTargetId) : TourEvent

    /** The hive did something the keeper can watch (see [runSignals]). */
    data class Run(val signal: RunSignal) : TourEvent
}

/**
 * Where tagged controls report their window bounds and taps. Bounds are always kept (cheap); taps and "opened" are
 * reported only while [tracking] is on (a tour is active). It never reads a control's content and never acts for the
 * keeper.
 */
object TourTargetRegistry {
    private val bounds = mutableStateMapOf<TourTargetId, Rect>()
    private val trackingState = mutableStateOf(false)

    /** The overlay's listener for tap and open reports. */
    internal var observer: ((TourEvent) -> Unit)? = null

    var tracking: Boolean
        get() = trackingState.value
        internal set(value) {
            trackingState.value = value
        }

    /** Where the control is now, or null while it is not on screen. */
    fun boundsOf(id: TourTargetId): Rect? = bounds[id]

    /** The first of [ids] that is on screen now (a phone and a wide layout host one control in different places). */
    fun firstPresent(ids: List<TourTargetId>): TourTargetId? = ids.firstOrNull { bounds[it] != null }

    internal fun register(id: TourTargetId, rect: Rect) {
        if (bounds[id] != rect) bounds[id] = rect
    }

    internal fun unregister(id: TourTargetId) {
        bounds.remove(id)
    }

    internal fun reportTapped(id: TourTargetId) {
        if (tracking) observer?.invoke(TourEvent.Tapped(id))
    }

    internal fun reportOpened(id: TourTargetId) {
        if (tracking) observer?.invoke(TourEvent.Opened(id))
    }
}

/**
 * Tags a real control with its stable tutorial id. Invisible: it draws nothing, changes no layout, consumes no pointer
 * event and no focus, and adds no semantics. It only reports the control's bounds, that it entered the tree, and that
 * a press-and-release happened on it (the last two only while a tour is active).
 */
fun Modifier.tourTarget(id: TourTargetId): Modifier = composed {
    DisposableEffect(id) {
        TourTargetRegistry.reportOpened(id)
        onDispose { TourTargetRegistry.unregister(id) }
    }
    Modifier
        .onGloballyPositioned { coordinates ->
            // Always recorded (one equality check and, only when it moved, one map write), so a tour that starts
            // while the control is already on screen can find it without a new layout pass.
            TourTargetRegistry.register(id, coordinates.boundsInWindow())
        }
        .pointerInput(id) {
            awaitEachGesture {
                // The initial pass sees the press before the control does, and nothing is consumed here.
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val up = waitForUpOrCancellation(pass = PointerEventPass.Initial)
                if (up != null) TourTargetRegistry.reportTapped(id)
            }
        }
}
