package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp

/*
 * The one menu shape: a menu's first screen is rows, each opening a screen of its own, and whatever is open there is one header (back, the
 * screen's name, close), the frame's. A screen opened inside a frame hands the frame its name and way back with [PageHeader]; it draws none.
 */

/** A screen a menu lists: its row ([title], [summary], [tag]) and what it shows. */
internal class MenuScreen(val title: String, val summary: String?, val tag: String, val content: @Composable () -> Unit)

/** One screen open inside a frame: what the frame's header says while it is, and where its back goes. */
internal class PageEntry(title: String, val tag: String, val back: () -> Unit) {
    var title by mutableStateOf(title)
}

/** The screens open inside one frame, outermost first. */
internal class PageStack {
    val entries = mutableStateListOf<PageEntry>()
    val top: PageEntry? get() = entries.lastOrNull()
}

/** The stack of the frame the content being composed stands in; null where it stands in none. */
internal val LocalPageStack = compositionLocalOf<PageStack?> { null }

/**
 * Says that what follows is a screen of its own called [title], and [onBack] leaves it: the frame's header shows both, and system Back,
 * Escape and the sweep do the same. Outside a frame it draws the header itself.
 */
@Composable
internal fun PageHeader(title: String, tag: String = "settings-back", onBack: () -> Unit) {
    BackFromHere(onBack)
    val stack = LocalPageStack.current
    if (stack == null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HudBackButton(onBack, tag = tag)
            Text(title, style = TextStyle(fontFamily = hudSerif(), fontSize = 24.sp, color = HudInk), modifier = Modifier.weight(1f))
        }
        return
    }
    val latest = rememberUpdatedState(onBack)
    val entry = remember(stack, tag) { PageEntry(title, tag) { latest.value() } }
    SideEffect { entry.title = title }
    DisposableEffect(stack, entry) { stack.entries.add(entry); onDispose { stack.entries.remove(entry) } }
}

/**
 * [screens] as rows, and the one opened in their place. The rows are all there is: what is not for every screen goes in one of them.
 * [startOn] is the tag of a screen open from the start. [openTag] is the screen on show; a menu that has to shut one itself, or must keep
 * it while something else stands in its place, holds it.
 */
@Composable
internal fun SubScreens(screens: List<MenuScreen>, startOn: String? = null, openTag: MutableState<String?> = remember { mutableStateOf(startOn) }) {
    val open = screens.firstOrNull { it.tag == openTag.value }
    if (open == null) {
        screens.forEach { screen -> NavRow(screen.title, screen.summary, { openTag.value = screen.tag }, tag = screen.tag) }
    } else {
        PageHeader(open.title) { openTag.value = null }
        key(open.tag) { open.content() }
    }
}
