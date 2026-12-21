package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import com.hereliesaz.geministrator.resources.mailbox_close
import com.hereliesaz.geministrator.resources.mailbox_messages
import com.hereliesaz.geministrator.resources.mailbox_needs_you
import com.hereliesaz.geministrator.resources.mailbox_nothing_is_waiting_for_you
import com.hereliesaz.geministrator.resources.mailbox_in_the_chat
import com.hereliesaz.geministrator.resources.mailbox_everything_said
import com.hereliesaz.geministrator.resources.mailbox_nothing_has_been_said_yet
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.hud_cd_mailbox
import com.hereliesaz.geministrator.resources.hud_cd_mailbox_waiting
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The mailbox: what waits on the keeper, counted in one place for the badge, and the dialog that shows it with every message said. The pieces
 * are set by where they are known: the chat sets [asking] (asks, the plan, the queen's cards, an agent's question), the live field sets
 * [creatures] (the creatures that wait on an answer) and [pick] (the way to one).
 */
internal class WorldMailbox {
    /** What in the chat waits for an answer, each by its title. */
    var asking by mutableStateOf<List<String>>(emptyList())

    /** Creatures that wait on the keeper. */
    var creatures by mutableStateOf<List<HudWaiting>>(emptyList())

    /** Goes to a creature (closes the dialog first). */
    var pick: (String) -> Unit = {}

    var open by mutableStateOf(false)

    /** The chat line a tapped message asked to be shown at; the chat takes it, scrolls there and clears it. */
    var jumpLine by mutableStateOf<LogLine?>(null)

    /** Counts the asks to be shown: the chat scrolls to the cards that wait on an answer each time it changes. */
    var jumpCards by mutableStateOf(0)

    /** Shuts the mailbox and opens the chat at [line]. */
    fun showLine(line: LogLine) { open = false; jumpLine = line }

    /** Shuts the mailbox and opens the chat at the cards that wait on an answer. */
    fun showCards() { open = false; jumpCards++ }

    /** The number on the badge: everything that needs an answer. */
    val waiting: Int get() = asking.size + creatures.size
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
        Modifier.size(48.dp).tappable({ mailbox.open = true }, label = name)
            .semantics { contentDescription = name; if (count != null) stateDescription = count },
        contentAlignment = Alignment.Center,
    ) {
        Glyph(HudGlyph.Mail, 20.dp, if (mailbox.open) HudInk else HudInk.copy(alpha = .85f))
        if (waiting > 0) {
            Box(
                Modifier.align(Alignment.TopEnd).size(17.dp).background(Color(0xFFE8895A), RectangleShape),
                contentAlignment = Alignment.Center,
            ) { Text(if (waiting > 9) "9+" else waiting.toString(), style = TextStyle(fontSize = 10.sp, color = Color(0xFF1B0F08))) }
        }
    }
}

/**
 * Every message there is: first what needs an answer (a creature that waits, and what waits in the chat), then the whole history said, oldest
 * first. A tap outside, or Close, shuts it.
 */
@Composable
internal fun MailboxDialog(log: WorldLog) {
    val mailbox = LocalWorldMailbox.current ?: return
    if (!mailbox.open) return
    val shut = { mailbox.open = false }
    Box(Modifier.fillMaxSize().background(Color(0x99041416)).clickable(onClick = shut), contentAlignment = Alignment.Center) {
        // The card swallows taps so only the dimmed edge closes it.
        Column(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).padding(top = hudBandBottom(false)).padding(16.dp).widthIn(max = DialogWidths.Mailbox).heightIn(max = 640.dp).clickable(enabled = false) {},
        ) {
            HudCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    HudBackButton(shut, tag = "mailbox-back")
                    Text(stringResource(Res.string.mailbox_messages), style = hudCaps(10, HudInk), modifier = Modifier.weight(1f))
                    HudIconButton(HudGlyph.Close, stringResource(Res.string.mailbox_close), shut, tag = "mailbox-close")
                }
                Column(Modifier.heightIn(max = 520.dp).scrollWithArrows(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HudCaption(stringResource(Res.string.mailbox_needs_you))
                    if (mailbox.waiting == 0) Text(stringResource(Res.string.mailbox_nothing_is_waiting_for_you), style = mailboxText)
                    mailbox.creatures.forEach { w ->
                        TapItem({ shut(); mailbox.pick(w.id) }, w.title, tag = "mailbox-creature-${w.id}") {
                            RefText(w.title, Ref.Creature(w.id), TextStyle(fontFamily = hudSerif(), fontSize = 18.sp, color = HudInk), maxLines = 1, afterGo = shut)
                            Text(w.subtitle.uppercase(), style = hudCaps(9))
                        }
                    }
                    mailbox.asking.forEach { title ->
                        TapItem({ mailbox.showCards() }, title) {
                            Text(title, style = TextStyle(fontFamily = hudSerif(), fontSize = 18.sp, color = HudInk), maxLines = 2)
                            Text(stringResource(Res.string.mailbox_in_the_chat), style = hudCaps(9))
                        }
                    }
                    HudCaption(stringResource(Res.string.mailbox_everything_said))
                    if (log.lines.isEmpty()) Text(stringResource(Res.string.mailbox_nothing_has_been_said_yet), style = mailboxText)
                    // A tap on a message takes you to it in the chat, where it was said.
                    WorldLogView(log, Modifier.fillMaxWidth().border(0.dp, Color.Transparent), onJump = mailbox::showLine)
                }
            }
        }
    }
}

private val mailboxText: TextStyle
    @Composable get() = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 15.sp, lineHeight = 22.sp, color = HudDim)
