package com.hereliesaz.geministrator

import androidx.compose.ui.semantics.Role
import com.hereliesaz.geministrator.resources.memory_web_caption
import com.hereliesaz.geministrator.resources.memory_web_search_hint
import com.hereliesaz.geministrator.resources.memory_web_search_field
import com.hereliesaz.geministrator.resources.memory_web_nothing_found
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryWeb
import com.hereliesaz.geministrator.memory.MemoryWebLayout
import com.hereliesaz.geministrator.memory.WebGraph
import com.hereliesaz.geministrator.memory.WebGroup
import com.hereliesaz.geministrator.memory.WebLayout
import com.hereliesaz.geministrator.memory.WebNode
import com.hereliesaz.geministrator.memory.WebNote
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.memory_web_backlinks
import com.hereliesaz.geministrator.resources.memory_web_close
import com.hereliesaz.geministrator.resources.memory_web_group_category
import com.hereliesaz.geministrator.resources.memory_web_group_context
import com.hereliesaz.geministrator.resources.memory_web_group_contrast
import com.hereliesaz.geministrator.resources.memory_web_group_generalization
import com.hereliesaz.geministrator.resources.memory_web_group_habit
import com.hereliesaz.geministrator.resources.memory_web_group_keeper
import com.hereliesaz.geministrator.resources.memory_web_group_phrase
import com.hereliesaz.geministrator.resources.memory_web_group_procedure
import com.hereliesaz.geministrator.resources.memory_web_group_source
import com.hereliesaz.geministrator.resources.memory_web_group_summary
import com.hereliesaz.geministrator.resources.memory_web_group_tag
import com.hereliesaz.geministrator.resources.memory_web_links
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

private const val LINKS_SHOWN = 24

/** The colour of each family of the layer; the legend, the map and the note chips all use these. */
internal fun webGroupColor(group: WebGroup): Color = when (group) {
    WebGroup.Source -> Azphalt.hues[10]
    WebGroup.Context -> Azphalt.hues[9]
    WebGroup.Tag -> Azphalt.hues[1]
    WebGroup.Phrase -> Azphalt.hues[2]
    WebGroup.Summary -> Azphalt.hues[3]
    WebGroup.Category -> Azphalt.hues[4]
    WebGroup.Generalization -> Azphalt.hues[5]
    WebGroup.Contrast -> Azphalt.hues[6]
    WebGroup.Keeper -> Azphalt.hues[7]
    WebGroup.Habit -> Azphalt.hues[0]
    WebGroup.Procedure -> Azphalt.hues[8]
}

@Composable
private fun webGroupLabel(group: WebGroup): String = stringResource(
    when (group) {
        WebGroup.Source -> Res.string.memory_web_group_source
        WebGroup.Context -> Res.string.memory_web_group_context
        WebGroup.Tag -> Res.string.memory_web_group_tag
        WebGroup.Phrase -> Res.string.memory_web_group_phrase
        WebGroup.Summary -> Res.string.memory_web_group_summary
        WebGroup.Category -> Res.string.memory_web_group_category
        WebGroup.Generalization -> Res.string.memory_web_group_generalization
        WebGroup.Contrast -> Res.string.memory_web_group_contrast
        WebGroup.Keeper -> Res.string.memory_web_group_keeper
        WebGroup.Habit -> Res.string.memory_web_group_habit
        WebGroup.Procedure -> Res.string.memory_web_group_procedure
    },
)

/** One note, read, in the HUD's glass: what it is, its words, where it came from, then what it links to and what links to it. It scrolls past a bounded height. */
@Composable
internal fun NotePanel(note: WebNote, onSelect: (String) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val node = note.node
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier.fillMaxWidth().sheetHeight().frosted(shape).scrollWithArrows().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            HudBackButton(onClose, tag = "web-note-back")
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(webGroupColor(node.group)))
            androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
            Text("${webGroupLabel(node.group)} · ${node.kind}".uppercase(), style = hudCaps(10), modifier = Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            HudIconButton(HudGlyph.Close, stringResource(Res.string.memory_web_close), onClose, tag = "web-note-close")
        }
        Text(node.title, style = TextStyle(fontFamily = hudSerif(androidx.compose.ui.text.font.FontWeight.Medium), fontSize = 22.sp, color = HudInk), maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        SelectionContainer { Text(node.text, style = TextStyle(fontFamily = hudSerif(), fontSize = 16.sp, lineHeight = 22.sp, color = HudInk.copy(alpha = .9f))) }
        node.sources.take(6).forEach { Text(it, style = hudCaps(9), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
        LinkSection(stringResource(Res.string.memory_web_links), note.outgoing, onSelect)
        LinkSection(stringResource(Res.string.memory_web_backlinks), note.backlinks, onSelect)
    }
}

@Composable
private fun LinkSection(title: String, links: List<com.hereliesaz.geministrator.memory.WebLink>, onSelect: (String) -> Unit) {
    if (links.isEmpty()) return
    Text("$title (${links.size})".uppercase(), style = hudCaps(10), modifier = Modifier.padding(top = 8.dp))
    links.take(LINKS_SHOWN).forEach { link ->
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onSelect(link.target) }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(link.title.take(60), style = TextStyle(fontFamily = hudSerif(), fontSize = 16.sp, color = HudInk, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), modifier = Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(link.relation.uppercase(), style = hudCaps(9))
        }
    }
}

/** The notes that hold [query] (title first, then text), at most [limit]; none for a blank query. */
internal fun memoryMatches(notes: Collection<WebNote>, query: String, limit: Int = 8): List<WebNote> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    val (inTitle, inText) = notes.filter { it.node.title.contains(q, ignoreCase = true) || it.node.text.contains(q, ignoreCase = true) }
        .partition { it.node.title.contains(q, ignoreCase = true) }
    return (inTitle.sortedByDescending { it.node.size } + inText.sortedByDescending { it.node.size }).take(limit)
}

/** A line to search the memory network by, in the HUD's glass: what it finds opens as a note. */
@Composable
internal fun MemorySearchCard(notes: Collection<WebNote>, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    var query by remember { mutableStateOf("") }
    val found = remember(notes, query) { memoryMatches(notes, query) }
    HudCard(modifier) {
        HudCaption(stringResource(Res.string.memory_web_caption, notes.size))
        HudField(query, { query = it }, stringResource(Res.string.memory_web_search_hint), stringResource(Res.string.memory_web_search_field))
        found.forEach { match ->
            Text(
                match.node.title,
                style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onPick(match.node.id) }.padding(vertical = 8.dp).testTag("memory-match-${match.node.id}"),
            )
        }
        if (query.isNotBlank() && found.isEmpty()) Text(stringResource(Res.string.memory_web_nothing_found), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, color = HudDim))
    }
}
