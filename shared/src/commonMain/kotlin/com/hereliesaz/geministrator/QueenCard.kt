package com.hereliesaz.geministrator

import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.resources.queen_card_role
import com.hereliesaz.geministrator.resources.queen_card_name
import com.hereliesaz.geministrator.resources.queen_card_how_much
import com.hereliesaz.geministrator.resources.queen_card_more
import androidx.compose.runtime.remember
import com.hereliesaz.geministrator.resources.queen_card_close
import com.hereliesaz.geministrator.resources.queen_card_about
import com.hereliesaz.geministrator.resources.Res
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

/** The pages the queen's card opens from its list of rarer options (section pages, as Settings uses). */
private enum class QueenPage { HowMuch }

/**
 * The queen's card: who she is, then one short list of her options as section pages (the rare ones; the swarm's Rest and Stop are the chat's own
 * controls and are not repeated here). Today one page: how much she says.
 */
@Composable
internal fun QueenCard(queen: QueenActions, onClose: () -> Unit, modifier: Modifier = Modifier) {
    var page by remember { mutableStateOf<QueenPage?>(null) }
    HudCard(modifier.sheetHeight().scrollWithArrows()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HudBackButton({ if (page != null) page = null else onClose() }, tag = "queen-card-back")
            Column(Modifier.weight(1f)) {
                Text(stringResource(Res.string.queen_card_name), style = TextStyle(fontFamily = hudSerif(), fontSize = 24.sp, color = HudInk))
                Text(stringResource(Res.string.queen_card_role), style = hudCaps(10))
            }
            HudIconButton(HudGlyph.Close, stringResource(Res.string.queen_card_close), onClose, tag = "queen-card-close")
        }
        when (page) {
            null -> {
                Text(
                    stringResource(Res.string.queen_card_about),
                    style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim),
                )
                HudCaption(stringResource(Res.string.queen_card_more))
                NavRow(stringResource(Res.string.queen_card_how_much), stringResource(queenLevelWords(queen.level()).first), { page = QueenPage.HowMuch }, tag = "queen-page-how-much")
            }
            QueenPage.HowMuch -> {
                HudCaption(stringResource(Res.string.queen_card_how_much))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { QueenSection(queen) }
            }
        }
    }
}
