package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.queen_level_helpful
import com.hereliesaz.geministrator.resources.queen_level_helpful_what
import com.hereliesaz.geministrator.resources.queen_level_quiet
import com.hereliesaz.geministrator.resources.queen_level_quiet_what
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.queen.QueenLevel

/** How much the queen says while a swarm runs, kept on this device ([QueenLevelStore]); a change applies at her next note. */
internal class QueenActions(val level: () -> QueenLevel, val set: (QueenLevel) -> Unit)

/** What each level means, in a sentence. */
internal fun queenLevelWords(level: QueenLevel): Pair<org.jetbrains.compose.resources.StringResource, org.jetbrains.compose.resources.StringResource> = when (level) {
    QueenLevel.Quiet -> Res.string.queen_level_quiet to Res.string.queen_level_quiet_what
    QueenLevel.Helpful -> Res.string.queen_level_helpful to Res.string.queen_level_helpful_what
}

@Composable
internal fun QueenSection(queen: QueenActions) {
    var level by remember { mutableStateOf(queen.level()) }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (option in QueenLevel.entries) {
            val (nameRes, whatRes) = queenLevelWords(option)
            val name = stringResource(nameRes)
            val what = stringResource(whatRes)
            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { queen.set(option); level = option }.padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = if (level == option) HudInk else HudDim), modifier = Modifier.weight(1f))
                    if (level == option) Glyph(HudGlyph.Check, 16.dp)
                }
                Text(what, style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
            }
        }
    }
}
