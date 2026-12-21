package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.hud_cd_mailbox
import com.hereliesaz.geministrator.resources.hud_cd_mailbox_waiting
import com.hereliesaz.geministrator.resources.mailbox_clear_filter
import com.hereliesaz.geministrator.resources.mailbox_needs_you
import com.hereliesaz.geministrator.resources.mailbox_nothing_is_waiting_for_you
import org.jetbrains.compose.resources.stringResource

/**
 * The mailbox is a link into the chat, not a place of its own. It counts what waits on the keeper for the badge (the chat sets [asking]: asks, the plan,
 * the queen's cards, an agent's question; the live field sets [creatures] and [pick]) and holds the two states the link changes in the chat: whether the
 * chat is open at all ([detent], the one place the chat's height and closing live; [ChatDetents.HIDDEN] is closed) and whether the chat shows only what
 * needs the keeper ([filtering]: the nodes that wait on an answer and the ones above them, see [chatFilter]).
 */
internal class WorldMailbox {
    /** What in the chat waits for an answer, each by its title. */
    var asking by mutableStateOf<List<String>>(emptyList())

    /** Creatures that wait on the keeper. */
    var creatures by mutableStateOf<List<HudWaiting>>(emptyList())

    /** Goes to a creature. */
    var pick: (String) -> Unit = {}

    /** The chat's height detent, or [ChatDetents.COLLAPSED] (folded) or [ChatDetents.HIDDEN] (closed). */
    var detent by mutableStateOf(ChatDetents.DEFAULT)

    /** The chat shows only what needs the keeper, with the nodes above it. */
    var filtering by mutableStateOf(false)

    /** The number on the badge: everything that needs an answer. */
    val waiting: Int get() = asking.size + creatures.size

    /** The back arrow at the chat's top left: shown only while the chat is filtered, and it returns to the full chat. */
    val showsBack: Boolean get() = filtering

    fun clearFilter() { filtering = false }

    val hidden: Boolean get() = detent == ChatDetents.HIDDEN

    /** The queen was focused (she is the chat's speaker): a closed or folded chat opens, unfiltered, at the default; an open chat stays as it is. */
    fun focusQueen() {
        if (detent == ChatDetents.HIDDEN || detent == ChatDetents.COLLAPSED) { detent = ChatDetents.afterAsk(detent); filtering = false }
    }

    /**
     * A tap on the envelope. A closed chat opens, filtered to what needs the keeper when anything does; a filtered chat goes back to everything;
     * an open, unfiltered chat filters when something waits (and stays as it is when nothing does).
     */
    fun tap() {
        when {
            hidden -> { detent = ChatDetents.afterAsk(detent); filtering = waiting > 0 }
            filtering -> filtering = false
            else -> { detent = ChatDetents.afterAsk(detent); filtering = waiting > 0 }
        }
    }
}

internal val LocalWorldMailbox = compositionLocalOf<WorldMailbox?> { null }

/** The envelope at the top right of the screen, with the number of messages waiting on the keeper when there are any. */
@Composable
internal fun MailboxButton() {
    val mailbox = LocalWorldMailbox.current ?: return
    val waiting = mailbox.waiting
    val name = stringResource(Res.string.hud_cd_mailbox)
    val count = if (waiting > 0) stringResource(Res.string.hud_cd_mailbox_waiting, waiting) else null
    // The envelope is drawn 20dp inside a 48dp touch area (it was 38dp).
    Box(
        Modifier.size(48.dp).tappable({ mailbox.tap() }, label = name)
            .semantics { contentDescription = name; if (count != null) stateDescription = count },
        contentAlignment = Alignment.Center,
    ) {
        Glyph(HudGlyph.Mail, 20.dp, if (mailbox.filtering) HudInk else HudInk.copy(alpha = .85f))
        if (waiting > 0) {
            Box(
                Modifier.align(Alignment.TopEnd).size(17.dp).background(Color(0xFFE8895A), RectangleShape),
                contentAlignment = Alignment.Center,
            ) { Text(if (waiting > 9) "9+" else waiting.toString(), style = TextStyle(fontSize = 10.sp, color = Color(0xFF1B0F08))) }
        }
    }
}

/**
 * At the top of the chat while it is filtered: what is shown ("Needs you" and how many), and one tap clears it. With nothing waiting it says so.
 * The count is the badge's.
 */
@Composable
internal fun NeedsYouChip() {
    val mailbox = LocalWorldMailbox.current ?: return
    if (!mailbox.showsBack) return
    val label = stringResource(Res.string.mailbox_needs_you)
    Row(verticalAlignment = Alignment.CenterVertically) {
        // The way back to the full chat is the dialogs' own back arrow, at the top left; the chip is the label and clears it too.
        HudBackButton({ mailbox.clearFilter() }, tag = "chat-filter-back")
        Box(Modifier.border(1.5.dp, HudInk.copy(alpha = 0.9f), RectangleShape).tappable({ mailbox.clearFilter() }, label = stringResource(Res.string.mailbox_clear_filter)).padding(horizontal = 8.dp)) {
            Text("${label.uppercase()} ${mailbox.waiting}  ✕", style = hudCaps(10, HudInk))
        }
    }
    if (mailbox.waiting == 0) Text(stringResource(Res.string.mailbox_nothing_is_waiting_for_you), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 15.sp, lineHeight = 22.sp, color = HudDim))
}
