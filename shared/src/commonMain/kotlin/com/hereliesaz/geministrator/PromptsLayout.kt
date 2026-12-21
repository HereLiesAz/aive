package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp

/**
 * The insets the prompt box and the dialog dock stand on: the bottom edge of whatever is under them, the keyboard when it is open (it covers the bars
 * and the rail), else the rail of places over the system bars and the cutout. One object, read at layout time, so the box and the dock never disagree.
 *
 * It is the only place the keyboard is counted. The window itself must not also move for the keyboard (`android:windowSoftInputMode="adjustResize"` on
 * MainActivity, not the default that lets the system pan the window): a pan plus this inset is the keyboard counted twice, which stands the box and the
 * chat a keyboard's height too high with an empty gap above the keys.
 */
@Composable
internal fun promptsBottomInsets(railPad: Dp): WindowInsets =
    WindowInsets.systemBars.union(WindowInsets.displayCutout).add(WindowInsets(bottom = railPad)).union(WindowInsets.ime).only(WindowInsetsSides.Bottom)

/**
 * Where the prompts' bottom neighbour's top edge stands, measured up from the screen's bottom: the keyboard when it is open (it covers the bars and the rail),
 * else the rail of places over the system bars. [promptsBottomInsets] is this in Compose; the box and the dialog dock are both inset by it, so the box's gap
 * above its neighbour is the same 16dp with the keyboard closed or open and never depends on the chat, the detent or the dialogs.
 */
internal fun promptsInsetPx(imePx: Int, barsPx: Int, railPx: Int): Int = maxOf(imePx.coerceAtLeast(0), barsPx.coerceAtLeast(0) + railPx.coerceAtLeast(0))

/** The room the dialogs and the chat share above the box: the screen less the top reserve, the inset ([promptsInsetPx]), the box's own content and its gap. */
internal fun roomAboveBoxPx(screenPx: Int, topPx: Int, insetPx: Int, boxContentPx: Int, gapPx: Int): Int = (screenPx - topPx - insetPx - boxContentPx - gapPx).coerceAtLeast(0)

/** What one pass of the prompts' layout comes to; every number is read from the inputs and the previous pass's content height, never from its own result. */
internal data class PromptsPass(
    /** How far up from the screen's bottom the box's bottom edge stands: [promptsInsetPx]. */
    val boxBottomPx: Int,
    /** The chat's height: what it wants, within what the box's parent leaves it. */
    val chatPx: Int,
    /** The box's content (the chat and what is under it), with no inset in it. */
    val contentPx: Int,
    /** Where the prompts end, up from the screen's bottom: the inset plus the content. `LocalHudBottomInset`, the one bottom edge the HUD, dock, timeline and tour stand on. */
    val topEdgePx: Int,
    /** The room the dialogs and the chat share above the box ([roomAboveBoxPx], from the content reported by the pass before). */
    val roomAboveBoxPx: Int,
)

/**
 * One pass of the layout the world runs when the keyboard, the chat or a dialog changes: the box's inset from the screen's bottom, the chat's height
 * within the box parent's height (the screen less the inset the box is padded by), the content the box reports, and the room above the box the dock uses.
 * The chat's limit is derived from the screen and the inset, not from the box's own size or position, so a pass has no input that an earlier pass
 * produced except the content height the dock reads ([previousContentPx]); the loop settles in two passes and stays (PromptsLayoutTest runs it 50 times).
 */
internal fun promptsPass(
    screenPx: Int, topReservePx: Int, imePx: Int, barsPx: Int, railPx: Int, gapPx: Int,
    chromePx: Int, chatWantPx: Int, previousContentPx: Int,
): PromptsPass {
    val inset = promptsInsetPx(imePx, barsPx, railPx)
    val parentHeight = (screenPx - inset).coerceAtLeast(0)
    val chatRoom = (parentHeight - topReservePx - chromePx).coerceAtLeast(0)
    val chat = minOf(chatWantPx.coerceAtLeast(0), chatRoom)
    return PromptsPass(inset, chat, chat + chromePx, inset + chat + chromePx, roomAboveBoxPx(screenPx, topReservePx, inset, previousContentPx, gapPx))
}
