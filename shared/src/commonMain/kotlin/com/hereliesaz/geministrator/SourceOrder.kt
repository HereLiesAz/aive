package com.hereliesaz.geministrator

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The order the keeper put their Sources in (long-press and drag under Sources › Enabled). It is the order work is ATTEMPTED in: the
 * first Source is asked first, and when it fails the next is, down the list. Sources the keeper never placed come after every placed
 * one, in the app's own order. With no order stored, nothing here changes: the app spreads work and prefers keyed Sources as before.
 *
 * Kept in the app's durable UI state, so it survives restarts. Read on first use; a store that cannot be reached reads as "no order".
 */
object SourceOrder {
    private const val KEY = "sources.order"

    private var override: DurableUiStateStore? = null
    private var loaded = false
    private var ids: List<String> by mutableStateOf(emptyList())

    private fun store(): DurableUiStateStore? = override ?: runCatching { DurableUiState.store }.getOrNull()

    private fun load() {
        if (loaded) return
        loaded = true
        ids = runCatching { store()?.getString(KEY)?.split(',')?.filter(String::isNotBlank)?.distinct() }.getOrNull().orEmpty()
    }

    /** Tests: read [store] (null: the app's own) and forget what was loaded. */
    internal fun useStore(store: DurableUiStateStore?) {
        override = store
        loaded = false
        ids = emptyList()
    }

    /** The placed Source ids, first attempted first. Read in composition, it recomposes when the order changes. */
    val placed: List<String>
        get() {
            load()
            return ids
        }

    /** The keeper has placed at least one Source. */
    val isSet: Boolean get() = placed.isNotEmpty()

    /** Saves [order] as the keeper's order. */
    fun set(order: List<String>) {
        load()
        val next = order.distinct()
        if (next == ids) return
        ids = next
        runCatching { store()?.putString(KEY, next.joinToString(",")) }
    }

    /** Forgets what the keeper placed: back to the app's own order. */
    fun clear() = set(emptyList())

    /**
     * [items] in the keeper's order (a stable sort: placed ones by their place, the rest after them in the order given). Pure over
     * [placed], so a list with nothing placed comes back unchanged.
     */
    fun <T> ordered(items: List<T>, idOf: (T) -> String): List<T> = orderBy(placed, items, idOf)
}

/** [items] sorted by their place in [placed]; the unplaced keep their given order after the placed. */
internal fun <T> orderBy(placed: List<String>, items: List<T>, idOf: (T) -> String): List<T> {
    if (placed.isEmpty()) return items
    val rank = placed.withIndex().associate { (index, id) -> id to index }
    return items.sortedBy { rank[idOf(it)] ?: Int.MAX_VALUE }
}

/** The full order after the keeper arranges [visible] (the Sources on screen, top first): those, then the already [placed] ones not on screen, which keep their places. */
internal fun mergedOrder(placed: List<String>, visible: List<String>): List<String> =
    visible + placed.filter { it !in visible }

/**
 * Where a row at [index] that has been dragged [offsetY] pixels (down positive) now belongs, given every row's height in [heights]:
 * one place at a time, when it has passed the middle of its neighbour. Pure, so the drag is testable without a screen.
 */
internal fun dragTarget(index: Int, offsetY: Float, heights: List<Int>): Int {
    if (index !in heights.indices) return index
    if (offsetY > 0f && index < heights.lastIndex && offsetY > heights[index + 1] / 2f) return index + 1
    if (offsetY < 0f && index > 0 && -offsetY > heights[index - 1] / 2f) return index - 1
    return index
}

/** [order] with [id] moved [by] places (negative is up), stopping at either end; unchanged when [id] is not in it. The keyboard and screen-reader way to do what the drag does. */
internal fun movedBy(order: List<String>, id: String, by: Int): List<String> {
    val at = order.indexOf(id)
    if (at < 0) return order
    val to = (at + by).coerceIn(0, order.lastIndex)
    return if (to == at) order else order.toMutableList().apply { add(to, removeAt(at)) }
}
