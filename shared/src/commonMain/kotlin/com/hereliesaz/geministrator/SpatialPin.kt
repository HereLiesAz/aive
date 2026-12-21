package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.PinState
import com.hereliesaz.geministrator.memory.WebLayout
import com.hereliesaz.geministrator.memory.WebPoint
import com.hereliesaz.geministrator.memory.pinHoldNatively
import com.hereliesaz.geministrator.memory.pinResolveNatively
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow

/** How long the notes around a released touch take to ease to the layout (docs/Memory-Web.md, pin on touch). */
internal const val PIN_SETTLE_MILLIS = 400L

/** A touched note holds the notes within this share of the layout's radius. */
private const val NODE_PIN_RADIUS_SHARE = .15f

/** A touched card holds its clusters' notes and a margin of this much beyond the farthest. */
private const val CARD_PIN_MARGIN = 1.1f

/**
 * Where a hold on [ids] stands in [layout]: the middle of those of them it places, and the radius that takes in all of them with a margin
 * (never less than [NODE_PIN_RADIUS_SHARE] of the layout's own, so a lone note holds its neighbours). Null when none is placed.
 */
internal fun pinCenterAndRadius(layout: WebLayout, ids: Collection<String>): Triple<Float, Float, Float>? {
    val placed = ids.mapNotNull { layout.positions[it] }.filter { it.x.isFinite() && it.y.isFinite() }
    if (placed.isEmpty()) return null
    val cx = placed.sumOf { it.x.toDouble() }.toFloat() / placed.size
    val cy = placed.sumOf { it.y.toDouble() }.toFloat() / placed.size
    val spread = placed.maxOf { sqrt((it.x - cx) * (it.x - cx) + (it.y - cy) * (it.y - cy)) }
    return Triple(cx, cy, max(spread * CARD_PIN_MARGIN, layout.radius * NODE_PIN_RADIUS_SHARE))
}

/**
 * The hold the hive keeps on the memory network's layout while a pointer, finger or focus ring is on a note or a bridge card, so a streamed
 * card or a new layout never moves the target from under the finger. The arithmetic is Rust's (`aive_memory::pin`); this keeps the state. Safe
 * to call from the producer that makes the layout (off the main thread) and from the UI.
 */
internal class LayoutPin {
    private val state = MutableStateFlow<PinState?>(null)
    private val shown = MutableStateFlow<WebLayout?>(null)

    /** A layout was held back at least once since the last [finish]: one more layout is owed once the hold is over. */
    private val owed = MutableStateFlow(false)

    /** What the layout produced for the world: [layout] with the hold applied at [nowEpochMillis]; remembered as what is on screen. */
    fun apply(layout: WebLayout, nowEpochMillis: Long): WebLayout {
        val pin = state.value
        val result = if (pin == null) layout else {
            val outcome = pinResolveNatively(pin, layout.positions, nowEpochMillis)
            if (outcome.moved) owed.value = true
            if (outcome.settled) state.value = null
            WebLayout(outcome.positions, layout.radius, layout.fitRadius)
        }
        shown.value = result
        return result
    }

    /** Holds the notes around ([centerX], [centerY]) where they are on screen now. Nothing is held before the first layout is shown. */
    fun hold(centerX: Float, centerY: Float, radius: Float) {
        val layout = shown.value ?: return
        state.value = pinHoldNatively(centerX, centerY, radius, PIN_SETTLE_MILLIS, layout.positions)
    }

    /** The layout on screen, for placing a hold. */
    fun onScreen(): WebLayout? = shown.value

    /** Lets go at [nowEpochMillis] (the pointer is up, the focus ring gone). The first release stands. */
    fun release(nowEpochMillis: Long) {
        val pin = state.value ?: return
        if (pin.releasedAtEpochMillis == null) state.value = pin.copy(releasedAtEpochMillis = nowEpochMillis)
    }

    /**
     * Whether, [PIN_SETTLE_MILLIS] after a release, the world still owes a layout (one was held back meanwhile): true once, and the hold is
     * dropped. False while a hold lasts or when nothing was held back.
     */
    fun finish(nowEpochMillis: Long): Boolean {
        val pin = state.value
        if (pin != null) {
            val at = pin.releasedAtEpochMillis ?: return false
            if (nowEpochMillis - at < pin.settleMillis) return false
            state.value = null
        }
        return owed.getAndSet(false)
    }
}

private fun MutableStateFlow<Boolean>.getAndSet(next: Boolean): Boolean {
    val was = value
    value = next
    return was
}
