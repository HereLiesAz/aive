package com.hereliesaz.geministrator

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The one place every dialog and floating panel gets its width. No two share one: they are not meant to overlap, but a distinct width
 * makes each easy to tell apart if they ever do. Steps are a few dp; docs/UI-Dialog-Widths.md lists them.
 */
internal object DialogWidths {
    val SideColumn: Dp = 320.dp
    val SideCard: Dp = 328.dp
    val DependencyWide: Dp = 384.dp
    val Startup: Dp = 440.dp
    val DependencyNarrow: Dp = 464.dp
    val Place: Dp = 480.dp
    val Queen: Dp = 488.dp
    val Note: Dp = 496.dp
    val Creature: Dp = 504.dp
    val View: Dp = 512.dp
    val Search: Dp = 520.dp
    val Fork: Dp = 472.dp
    val TourClosing: Dp = 528.dp
    val TourStep: Dp = 536.dp
    val Mailbox: Dp = 568.dp
    val Chat: Dp = 640.dp
    val Rail: Dp = 648.dp

    /** Every width, for the distinctness check. */
    val all: List<Dp> = listOf(
        SideColumn, SideCard, DependencyWide, Startup, DependencyNarrow, Place, Queen, Note, Creature, View, Search, Fork,
        TourClosing, TourStep, Mailbox, Chat, Rail,
    )

    /** The width of docked dialog [id]. */
    fun of(id: DialogId): Dp = when (id) {
        DialogId.Place -> Place
        DialogId.Queen -> Queen
        DialogId.Note -> Note
        DialogId.Creature -> Creature
        DialogId.View -> View
        DialogId.Search -> Search
        DialogId.Fork -> Fork
    }
}
