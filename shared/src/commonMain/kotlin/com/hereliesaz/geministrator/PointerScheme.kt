package com.hereliesaz.geministrator

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.russhwolf.settings.Settings

/**
 * What the keeper's hand is: a mouse (its wheel zooms) or a trackpad (two fingers orbit, shift pans, ctrl or a pinch zooms). Dragging
 * orbits with either. A wheel and two fingers both arrive as scrolls, so the app cannot tell them apart; the keeper says which.
 */
internal enum class PointerScheme { Mouse, Trackpad }

/** The keeper's choice, kept on this device. */
internal object PointerSchemes {
    private const val KEY = "aive.view.pointer-scheme.v1"
    private val settings: Settings? by lazy { runCatching { Settings() }.getOrNull() }

    var current: PointerScheme by mutableStateOf(
        runCatching { settings?.getStringOrNull(KEY)?.let(PointerScheme::valueOf) }.getOrNull() ?: PointerScheme.Mouse,
    )
        private set

    fun set(scheme: PointerScheme) {
        current = scheme
        runCatching { settings?.putString(KEY, scheme.name) }
    }
}

/** The camera moves a scroll makes under [scheme]: orbit, pan or zoom, from the scroll's own deltas and the keys held. Pure, so it is tested. */
internal fun scrollMove(scheme: PointerScheme, dx: Float, dy: Float, shift: Boolean, ctrl: Boolean): SpatialScrollMove = when {
    scheme == PointerScheme.Mouse -> SpatialScrollMove.Zoom(dy)
    ctrl -> SpatialScrollMove.Zoom(dy)
    shift -> SpatialScrollMove.Pan(-dx, -dy)
    else -> SpatialScrollMove.Orbit(-dx, -dy)
}

internal sealed interface SpatialScrollMove {
    data class Zoom(val dy: Float) : SpatialScrollMove
    data class Pan(val dx: Float, val dy: Float) : SpatialScrollMove
    data class Orbit(val dx: Float, val dy: Float) : SpatialScrollMove
}
