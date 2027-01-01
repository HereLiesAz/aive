package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.workflow.ArgumentKind
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.log_group_app
import com.hereliesaz.geministrator.resources.log_argument_dispute
import com.hereliesaz.geministrator.resources.log_argument_messages
import com.hereliesaz.geministrator.resources.log_argument_ruling
import com.hereliesaz.geministrator.resources.log_argument_takeover
import com.hereliesaz.geministrator.resources.log_group_thought
import com.hereliesaz.geministrator.resources.log_tree_close
import com.hereliesaz.geministrator.resources.log_tree_open
import com.hereliesaz.geministrator.resources.queen_card_name
import org.jetbrains.compose.resources.stringResource


/**
 * The chat as a tree (see [buildChatTree]): each node is one row (a status glyph, its name, what it last said, and its time, the time of everything under
 * it while it is folded), and opens in place to its lines and the nodes below it. It starts folded except the nodes that wait on you and the latest
 * active one, which follows the live run. Tapping a row also selects that creature in the world, and selecting one in the world opens and scrolls to
 * its node (the world's own selection, [WorldLog.selectedId]). The Hive crumb means "go to the latest" ([WorldLog.goLatest]): the tree folds back to the live
 * node. Lines of the same quiet voice, three or more in a row, fold under one row with a count. The side margin is [ChatMargins]' (the panel pads it once, the rows do not), the depth indent too, and the gaps between messages are [ChatSpacing]'s.
 */
@Composable
internal fun ChatTreeView(log: WorldLog, lines: List<LogLine>, presentation: LiveWorkflowPresentation?, follow: (LogTarget) -> Unit, modifier: Modifier = Modifier) {
    val steps = chatStepsOf(presentation, log.clock())
    val tree = buildChatTree(
        lines, steps, stringResource(Res.string.queen_card_name), chatQueenStatusOf(presentation?.run?.status),
        queenAsking = presentation?.run?.status == WorkflowRunStatus.AwaitingHuman,
    )
    val defaults = chatDefaultOpen(tree)
    val active = chatActiveId(tree)
    // What the keeper opened or shut by hand wins over the default; a key is a node's id, or "<node id>#<n>" for the n-th folded run of lines in it.
    // The rail of the run's timeline reads the same map ([ChatTreeState]), so opening a node here opens its span there and the other way round.
    val treeState = LocalChatTreeState.current ?: remember { ChatTreeState() }
    val chosen = treeState.chosen
    fun isOpen(key: String) = treeState.isOpen(key, defaults)
    var wholeOpen by remember { mutableStateOf<LogLine?>(null) }
    val spots = remember { mutableMapOf<String, BringIntoViewRequester>() }
    val mailbox = LocalWorldMailbox.current
    // The mailbox link filters the chat to what needs the keeper and the way to it; one tap on the chip, or on the link, brings the rest back.
    val shown = if (mailbox?.filtering == true) chatFilter(tree) { it.asking } else tree
    val queenSelection = LocalQueenSelection.current
    val selected = log.selectedId

    // A creature selected in the world opens its node, and the ones above it, and the chat brings it into view.
    LaunchedEffect(selected) {
        val id = selected ?: return@LaunchedEffect
        if (tree.find(id) == null) return@LaunchedEffect
        chatAncestors(tree, id).forEach { chosen[it] = true }
        chosen[id] = true
        withFrameNanos { }
        withFrameNanos { }
        spots[id]?.bringIntoView()
    }
    // "Go to now" (the Hive crumb): what was opened or shut by hand is let go, so the tree stands as it does for the live run, and the live node is in view.
    LaunchedEffect(log.latestTick) {
        if (log.latestTick == 0) return@LaunchedEffect
        chosen.clear()
        withFrameNanos { }
        withFrameNanos { }
        spots[active]?.bringIntoView()
    }

    @Composable
    fun EntryLine(line: LogLine, title: String?) {
        Column(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(vertical = ChatSpacing.ENTRY_PADDING)) {
                LogLineContent(line, wholeOpen == line, { wholeOpen = if (wholeOpen == line) null else line }, follow, hideSpeaker = title)
            }
            SectionDivider()
        }
    }

    @Composable
    fun Level(node: ChatNode) {
        val key = node.id
        val open = isOpen(key)
        val spot = spots.getOrPut(key) { BringIntoViewRequester() }
        val lit = if (node.isQueen) queenSelection?.open == true else selected == node.id
        val shut = stringResource(Res.string.log_tree_close, node.title)
        val unfold = stringResource(Res.string.log_tree_open, node.title)
        TreeRow(
            glyph = node.status.glyph, title = node.title, summary = node.summary.takeUnless { open }, millis = node.millis, badge = null,
            bold = node.id == active, lit = lit, open = open, label = if (open) shut else unfold, modifier = Modifier.bringIntoViewRequester(spot),
        ) {
            val opening = !open
            chosen[key] = opening
            // Opening a row also selects the creature in the world; shutting one leaves the selection where it is.
            if (opening) { if (node.isQueen) queenSelection?.open = true else log.select(node.id) }
        }
        if (open) Column(Modifier.guide().padding(start = ChatMargins.INDENT)) {
            node.entries.forEachIndexed { n, entry ->
                when (entry) {
                    is ChatEntry.One -> EntryLine(entry.line, node.title)
                    is ChatEntry.Argument -> {
                        // Shut until the keeper opens it; open, every turn is whole under its speaker's name.
                        val aKey = "$key!${entry.argument.id}"
                        val aOpen = isOpen(aKey)
                        val word = argumentTitle(entry.argument)
                        TreeRow(
                            glyph = "", title = word, summary = null, millis = null, badge = entry.count, bold = false, lit = false, open = aOpen,
                            label = stringResource(if (aOpen) Res.string.log_tree_close else Res.string.log_tree_open, word),
                        ) { chosen[aKey] = !aOpen }
                        if (aOpen) Column(Modifier.guide().padding(start = ChatMargins.INDENT)) { entry.lines.forEach { EntryLine(it, null) } }
                    }
                    is ChatEntry.Group -> {
                        val gKey = "$key#$n"
                        val gOpen = isOpen(gKey)
                        val word = stringResource(if (entry.voice == LogVoice.Thought) Res.string.log_group_thought else Res.string.log_group_app)
                        TreeRow(
                            glyph = "", title = word, summary = null, millis = null, badge = entry.count, bold = false, lit = false, open = gOpen,
                            label = stringResource(if (gOpen) Res.string.log_tree_close else Res.string.log_tree_open, word),
                        ) { chosen[gKey] = !gOpen }
                        if (gOpen) Column(Modifier.guide().padding(start = ChatMargins.INDENT)) { entry.lines.forEach { EntryLine(it, node.title) } }
                    }
                }
            }
            node.children.forEach { Level(it) }
        }
    }

    Column(modifier) { Level(shown) }
}

/** What an argument's row is called. */
@Composable
private fun argumentTitle(argument: LogArgument): String {
    val names = argument.names.joinToString(", ")
    return when (ArgumentKind.entries.firstOrNull { it.name == argument.kind }) {
        ArgumentKind.Takeover -> stringResource(Res.string.log_argument_takeover, names)
        ArgumentKind.Dispute -> stringResource(Res.string.log_argument_dispute, names)
        ArgumentKind.Ruling -> stringResource(Res.string.log_argument_ruling, names)
        ArgumentKind.Messages, null -> stringResource(Res.string.log_argument_messages, names)
    }
}

/** The thin line down the left of a node's contents that joins what is under it to its row. */
private fun Modifier.guide(): Modifier = drawBehind {
    val x = (ChatMargins.INDENT / 2).toPx()
    drawLine(HudInk.copy(alpha = 0.28f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
}

/**
 * One row of the tree, on one line: the status [glyph], an optional count [badge] (a square with the number), the [title], a short [summary] of what it
 * last said (cut to the width), and its [millis] at the right. [bold] marks the active node, [lit] the one selected in the world, [open] whether it stands open.
 */
@Composable
private fun TreeRow(
    glyph: String, title: String, summary: String?, millis: Long?, badge: Int?, bold: Boolean, lit: Boolean, open: Boolean, label: String,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().background(if (lit) HudInk.copy(alpha = 0.12f) else Color.Transparent, RectangleShape).tappable(onClick, label = label),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            glyph, style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = HudInk, textAlign = TextAlign.Center, shadow = readable),
            modifier = Modifier.width(24.dp),
        )
        badge?.let {
            Box(Modifier.border(1.5.dp, HudInk.copy(alpha = 0.9f), RectangleShape).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                Text(it.toString(), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = HudInk))
            }
            Box(Modifier.width(8.dp))
        }
        Text(
            title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = summary == null),
            style = TextStyle(fontFamily = hudSerif(if (bold) FontWeight.Bold else FontWeight.Medium), fontSize = 17.sp, color = HudInk, shadow = readable),
        )
        if (summary != null) Text(
            summary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 8.dp),
            style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 13.sp, color = HudDim, shadow = readable),
        )
        millis?.let {
            Text(formatElapsed(it), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 13.sp, color = HudDim, shadow = readable), modifier = Modifier.padding(start = 8.dp))
        }
        Text(if (open) "▾" else "▸", style = TextStyle(fontSize = 16.sp, color = HudInk, textAlign = TextAlign.Center), modifier = Modifier.width(28.dp))
    }
}
