package com.hereliesaz.geministrator

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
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
import com.hereliesaz.geministrator.resources.memory_web_count
import com.hereliesaz.geministrator.resources.memory_web_empty
import com.hereliesaz.geministrator.resources.memory_web_export_change
import com.hereliesaz.geministrator.resources.memory_web_export_choose
import com.hereliesaz.geministrator.resources.memory_web_export_current
import com.hereliesaz.geministrator.resources.memory_web_export_failed
import com.hereliesaz.geministrator.resources.memory_web_export_go
import com.hereliesaz.geministrator.resources.memory_web_export_hint
import com.hereliesaz.geministrator.resources.memory_web_export_none
import com.hereliesaz.geministrator.resources.memory_web_export_title
import com.hereliesaz.geministrator.resources.memory_web_exported
import com.hereliesaz.geministrator.resources.memory_web_exported_partial
import com.hereliesaz.geministrator.resources.memory_web_filter
import com.hereliesaz.geministrator.resources.memory_web_fit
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
import com.hereliesaz.geministrator.resources.memory_web_laying_out
import com.hereliesaz.geministrator.resources.memory_web_lead
import com.hereliesaz.geministrator.resources.memory_web_links
import com.hereliesaz.geministrator.resources.memory_web_map
import com.hereliesaz.geministrator.resources.memory_web_map_description
import com.hereliesaz.geministrator.resources.memory_web_more
import com.hereliesaz.geministrator.resources.memory_web_notes
import com.hereliesaz.geministrator.resources.memory_web_write_failed
import com.hereliesaz.geministrator.resources.memory_web_write_hint
import com.hereliesaz.geministrator.resources.memory_web_write_label
import com.hereliesaz.geministrator.resources.memory_web_write_save
import com.hereliesaz.geministrator.resources.memory_web_write_title
import com.hereliesaz.geministrator.resources.memory_web_written
import com.hereliesaz.geministrator.resources.memory_web_zoom_in
import com.hereliesaz.geministrator.resources.memory_web_zoom_out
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

/** One note, read: what it is, its words, where it came from, then what it links to and what links to it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NotePanel(note: WebNote, onSelect: (String) -> Unit, onClose: () -> Unit) {
    val node = note.node
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Azphalt.Ink).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        androidx.compose.foundation.layout.Row(
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(6.dp)).background(webGroupColor(node.group)))
            Text("${webGroupLabel(node.group)} · ${node.kind}".uppercase(), style = AzphaltType.eyebrow, color = Azphalt.White)
        }
        Text(node.title, style = AzphaltType.lead, color = Azphalt.White)
        SelectionContainer { Text(node.text, style = AzphaltType.body, color = Azphalt.White) }
        node.sources.take(6).forEach { Text(it, style = AzphaltType.eyebrow, color = Azphalt.White.copy(alpha = 0.6f)) }
        LinkSection(stringResource(Res.string.memory_web_links), note.outgoing, onSelect)
        LinkSection(stringResource(Res.string.memory_web_backlinks), note.backlinks, onSelect)
        AzphaltPill(stringResource(Res.string.memory_web_close), "web-note-close", onClick = onClose)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkSection(title: String, links: List<com.hereliesaz.geministrator.memory.WebLink>, onSelect: (String) -> Unit) {
    if (links.isEmpty()) return
    Text("$title (${links.size})".uppercase(), style = AzphaltType.eyebrow, color = Azphalt.White)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        links.take(LINKS_SHOWN).forEachIndexed { index, link ->
            AzphaltPill(label = link.title.take(40), seed = "web-link-$title-$index", endCap = link.relation, onClick = { onSelect(link.target) })
        }
    }
}
