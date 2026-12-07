package com.hereliesaz.geministrator

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Whether the keeper has the queen selected. She is selectable at any time: tapped in the idle hive (before anything runs) or as the nucleus
 * of a live one. Set by the two worlds, read by the world's HUD, which draws her card.
 */
internal class QueenSelection {
    var open by mutableStateOf(false)
}

internal val LocalQueenSelection = compositionLocalOf<QueenSelection?> { null }

/** The queen's card: who she is, and the options that are hers (how much she says). Where the settings used to hold them. */
@Composable
internal fun QueenCard(queen: QueenActions, onClose: () -> Unit, modifier: Modifier = Modifier) {
    HudCard(modifier.sheetHeight().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Queen", style = TextStyle(fontFamily = hudSerif(), fontSize = 24.sp, color = HudInk))
                Text("PLANNER", style = hudCaps(10))
            }
            HudIconButton(HudGlyph.Close, "Close the queen's card", onClose, tag = "queen-card-close")
        }
        Text(
            "She drafts the swarm for your approval, has it reviewed, and tells you what needs you while it runs.",
            style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim),
        )
        HudCaption("How much she says")
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { QueenSection(queen) }
    }
}
