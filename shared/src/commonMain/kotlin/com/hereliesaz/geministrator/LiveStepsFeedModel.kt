package com.hereliesaz.geministrator


import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hereliesaz.conveyance.Weight
import com.hereliesaz.conveyance.compose.Motion
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.steps_starting_run
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The bookkeeping behind [LiveStepsFeed], kept free of Compose so it can be unit tested.
 *
 * Each [push] produces the complete set of rows the feed should animate toward in ONE motion:
 * the new line at the bottom slot, every retained line one slot higher than before, and -- once
 * the feed is full -- the oldest line marked [LiveStepRow.exiting] at slot -1. Rows that finished
 * exiting on a previous push are dropped (they are already fully transparent).
 */
class LiveStepsFeedModel(val maxRows: Int = 5) {
    init {
        require(maxRows > 0) { "maxRows must be positive" }
    }

    private data class Line(val id: Long, val text: String)

    private data class State(
        val nextId: Long = 0L,
        val lines: List<Line> = emptyList(),
        val rows: List<LiveStepRow> = emptyList(),
    )

    // Pushes arrive from background dispatchers (the on-device planner runs on Default), so the
    // whole transition is one atomic compare-and-set over an immutable snapshot.
    private val state = MutableStateFlow(State())
    private val _rows = MutableStateFlow<List<LiveStepRow>>(emptyList())
    val rows: StateFlow<List<LiveStepRow>> = _rows.asStateFlow()

    /** Appends [text] as the newest line. Blank and consecutive duplicate lines are ignored. */
    fun push(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        state.update { current ->
            if (current.lines.lastOrNull()?.text == clean) return@update current
            val appended = current.lines + Line(current.nextId, clean)
            val evicted = if (appended.size > maxRows) appended.first() else null
            val kept = if (evicted != null) appended.drop(1) else appended
            val base = maxRows - kept.size
            val visible = kept.mapIndexed { index, line ->
                LiveStepRow(line.id, line.text, slot = base + index, exiting = false)
            }
            State(
                nextId = current.nextId + 1,
                lines = kept,
                rows = listOfNotNull(evicted?.let { LiveStepRow(it.id, it.text, slot = -1, exiting = true) }) + visible,
            )
        }
        publishLatest()
    }

    fun clear() {
        state.update { State(nextId = it.nextId) }
        publishLatest()
    }

    /**
     * Copies the latest snapshot to [rows]. A plain `_rows.value = state.value.rows` can lose a
     * race: a caller that read an older snapshot may write it after a newer one was published.
     * Here a caller returns only once its compare-and-set succeeded and the snapshot it published
     * was still the latest afterwards; any caller that overwrote a newer value retries, so the
     * last caller to return leaves [rows] matching the state.
     */
    private fun publishLatest() {
        while (true) {
            val shown = _rows.value
            val snapshot = state.value
            if (_rows.compareAndSet(shown, snapshot.rows) && state.value === snapshot) return
        }
    }
}


/**
 * One row of the live-steps feed.
 *
 * [slot] is the row's resting position, 0 = top, `maxRows - 1` = bottom. Rows are bottom-anchored:
 * the newest line always rests in the bottom slot and older lines sit above it. An [exiting] row
 * was just evicted from the top; its slot is -1 (one row above the feed) and it should be drawn
 * fading out while it travels there.
 */
data class LiveStepRow(
    val id: Long,
    val text: String,
    val slot: Int,
    val exiting: Boolean,
)
