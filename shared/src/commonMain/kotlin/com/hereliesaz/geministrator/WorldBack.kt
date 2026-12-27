package com.hereliesaz.geministrator

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/** The surfaces over the world that Back (Android) and Escape (desktop, web) close, one at a time. */
internal enum class BackSurface {
    /** A dialog standing in a phone's dock (a place's panel, the queen's card or a note), the one opened last. */
    DockedDialog,
    Place,
    Settings,
    Queen,
    Creature,
}

/**
 * Which surface Back closes, from what is open now: a dialog in the dock, a place's panel, Settings, the queen's card, then
 * the selected creature's card. A surface showing a page of its own steps back out of it before it closes ([BackFromHere]). Null when none is open, so the platform is left to handle Back itself (on Android, leave the app).
 */
internal fun surfaceToClose(
    dockedDialog: Boolean,
    place: Boolean,
    settings: Boolean,
    queen: Boolean,
    creature: Boolean,
): BackSurface? = when {
    dockedDialog -> BackSurface.DockedDialog
    place -> BackSurface.Place
    settings -> BackSurface.Settings
    queen -> BackSurface.Queen
    creature -> BackSurface.Creature
    else -> null
}

/**
 * Escape calls [close] and is consumed while [enabled]; otherwise the key goes on to whatever else wants it (the world's own Escape lets go of a
 * creature). A key reaches only what has the keyboard, so put this on an element that is focused, or an ancestor of one.
 */
internal fun Modifier.closeOnEscape(enabled: Boolean, close: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    if (enabled && event.type == KeyEventType.KeyDown && event.key == Key.Escape) { close(); true } else false
}
