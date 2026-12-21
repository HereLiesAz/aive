package com.hereliesaz.geministrator

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed as isPointerShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.IntSize
import kotlin.math.exp

/** Degrees of orbit (or pan units) per unit of a trackpad's scroll. */
private const val TRACKPAD_GAIN = 8f

/**
 * The keeper's hands on the world, as Compose sees them, for a surface that draws the world as something Compose lays out (the desktop's
 * rendered picture, the web's canvas behind the page): drag orbits (right with the hand, the view follows), shift-drag or a right or middle drag pans, a press and release
 * without moving picks, the wheel zooms (on a mouse; on a trackpad two fingers orbit, shift pans, ctrl or a pinch zooms: [PointerScheme]), and the keyboard does the same (Tab walks the creatures, Escape lets go). The HUD is drawn over
 * the world, so a press that lands on one of its controls never reaches here.
 */
@Composable
internal fun Modifier.spatialControls(
    input: (SpatialRenderInput) -> Unit, frame: () -> SpatialRenderFrame?, camera: () -> SpatialRenderCamera, size: IntSize,
): Modifier {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val latestInput by rememberUpdatedState(input)
    val latestFrame by rememberUpdatedState(frame)
    val latestCamera by rememberUpdatedState(camera)
    val latestSize by rememberUpdatedState(size)
    return this
        .focusRequester(focus).focusable()
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val request = when (event.key) {
                Key.DirectionLeft -> SpatialRenderInput("orbit", x = 8f)
                Key.DirectionRight -> SpatialRenderInput("orbit", x = -8f)
                Key.DirectionUp -> SpatialRenderInput("orbit", y = 8f)
                Key.DirectionDown -> SpatialRenderInput("orbit", y = -8f)
                Key.Plus, Key.Equals, Key.NumPadAdd -> SpatialRenderInput("zoom", x = .88f)
                Key.Minus, Key.NumPadSubtract -> SpatialRenderInput("zoom", x = 1.12f)
                Key.Tab -> SpatialRenderInput("cycle", x = if (event.isShiftPressed) -1f else 1f)
                Key.Escape -> SpatialRenderInput("empty")
                else -> return@onPreviewKeyEvent false
            }
            latestInput(request)
            // Escape also hands the keyboard back, so Tab never traps a keeper in the world.
            if (event.key == Key.Escape) focusManager.clearFocus()
            true
        }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                var pressed = false; var dragging = false; var panning = false
                var start = Offset.Zero; var last = Offset.Zero
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull() ?: continue
                    when (event.type) {
                        PointerEventType.Press -> {
                            focus.requestFocus()
                            pressed = true; dragging = false
                            start = change.position; last = change.position
                            latestSize.let { sz -> if (sz.width > 0 && sz.height > 0) spatialGrabPoint(change.position.x, change.position.y, sz.width.toFloat(), sz.height.toFloat())
                                .let { latestInput(SpatialRenderInput("grabStart", x = it.first, y = it.second)) } }
                            panning = event.buttons.isSecondaryPressed || event.buttons.isTertiaryPressed || event.keyboardModifiers.isPointerShiftPressed
                        }
                        PointerEventType.Move -> if (pressed) {
                            if ((change.position - start).getDistance() >= 3f) dragging = true
                            if (dragging) {
                                val dx = change.position.x - last.x; val dy = change.position.y - last.y
                                val size = latestSize
                                if (!panning && size.width > 0 && size.height > 0) {
                                    // Taking hold of the globe: the point under the finger stays under it (spatialGrabTurn).
                                    val to = spatialGrabPoint(change.position.x, change.position.y, size.width.toFloat(), size.height.toFloat())
                                    latestInput(SpatialRenderInput("grab", x2 = to.first, y2 = to.second))
                                } else if (panning) latestCamera().basis().let { view ->
                                    val delta = view.right * (-dx * .012f) + view.up * (dy * .012f)
                                    latestInput(SpatialRenderInput("pan", x = delta.x, y = delta.y, z = delta.z))
                                }
                            }
                            last = change.position
                        }
                        PointerEventType.Release -> if (pressed) {
                            pressed = false
                            val size = latestSize
                            if (!dragging && !panning && size.width > 0 && size.height > 0) {
                                val hit = latestFrame()?.pick(latestCamera(), change.position.x * 2f / size.width - 1f,
                                    1f - change.position.y * 2f / size.height, size.width.toFloat() / size.height)
                                latestInput(hit?.let { SpatialRenderInput(if (it.form == "Spore") "memory" else "agent", it.id) } ?: SpatialRenderInput("empty"))
                            }
                        }
                        PointerEventType.Scroll -> if (!change.isConsumed) {
                            // A HUD panel under the pointer has already taken the wheel (keepWheelFromWorld): it never also zooms the world.
                            change.consume()
                            val d = change.scrollDelta
                            when (val move = scrollMove(PointerSchemes.current, d.x, d.y, event.keyboardModifiers.isPointerShiftPressed, event.keyboardModifiers.isCtrlPressed)) {
                                is SpatialScrollMove.Zoom -> latestInput(SpatialRenderInput("zoom", x = exp((move.dy * .12).coerceIn(-1.0, 1.0)).toFloat()))
                                is SpatialScrollMove.Orbit -> latestInput(SpatialRenderInput("orbit", x = move.dx * TRACKPAD_GAIN, y = move.dy * TRACKPAD_GAIN))
                                is SpatialScrollMove.Pan -> latestCamera().basis().let { view ->
                                    val delta = view.right * (-move.dx * .012f * TRACKPAD_GAIN) + view.up * (move.dy * .012f * TRACKPAD_GAIN)
                                    latestInput(SpatialRenderInput("pan", x = delta.x, y = delta.y, z = delta.z))
                                }
                            }
                        }
                    }
                }
            }
        }
}
