package com.hereliesaz.geministrator

import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.resources.queen_card_role
import com.hereliesaz.geministrator.resources.queen_card_name
import com.hereliesaz.geministrator.resources.queen_card_how_much
import com.hereliesaz.geministrator.resources.queen_card_about_title
import com.hereliesaz.geministrator.resources.queen_card_about_lead
import com.hereliesaz.geministrator.resources.queen_card_close
import com.hereliesaz.geministrator.resources.queen_card_about
import com.hereliesaz.geministrator.resources.Res
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

/**
 * The queen's card: rows only, each a screen of its own. About says who she is; How much she says sets that. (The swarm's Rest and Stop are
 * the chat's own controls and are not repeated here.)
 */
@Composable
internal fun QueenCard(queen: QueenActions, onClose: () -> Unit, modifier: Modifier = Modifier, mood: Mood? = null) {
    CompositionLocalProvider(LocalBackSurface provides BackSurface.Queen) {
    DialogFrame(stringResource(Res.string.queen_card_name), modifier, onClose = onClose, wash = moodWash(mood)) {
        SubScreens(
            listOf(
                MenuScreen(stringResource(Res.string.queen_card_about_title), stringResource(Res.string.queen_card_about_lead), "queen-page-about") {
                    Text(stringResource(Res.string.queen_card_role), style = hudCaps(10))
                    Text(
                        stringResource(Res.string.queen_card_about),
                        style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim),
                    )
                },
                MenuScreen(stringResource(Res.string.queen_card_how_much), stringResource(queenLevelWords(queen.level()).first), "queen-page-how-much") {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { QueenSection(queen) }
                },
            ),
        )
    }
    }
}
