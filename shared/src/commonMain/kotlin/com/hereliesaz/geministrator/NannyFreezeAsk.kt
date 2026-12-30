package com.hereliesaz.geministrator

import androidx.compose.runtime.Composable
import com.hereliesaz.geministrator.queen.QueenNote
import com.hereliesaz.geministrator.queen.QueenVoice
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.nanny_ask_agree
import com.hereliesaz.geministrator.resources.nanny_ask_disagree
import com.hereliesaz.geministrator.resources.nanny_ask_text
import com.hereliesaz.geministrator.resources.queen_title_nanny
import org.jetbrains.compose.resources.stringResource

/** Whether the frozen swarm waits on the keeper's own review: the queen says "you decide" exactly while it does. */
internal fun nannyWaitsOnKeeper(queen: List<QueenNote>): Boolean = queen.any { it.voice == QueenVoice.NannyYouDecide }

/** What the Nanny found, in her report's words, to show on the card that asks about it; null when her report could not be read. */
internal fun nannyFindingShown(queen: List<QueenNote>): String? =
    queen.firstOrNull { it.voice == QueenVoice.NannyFroze }?.quotes?.firstOrNull()?.text?.takeIf(String::isNotBlank)

/**
 * The keeper's review of the report the Nanny froze the swarm over, as a card among the other asks. It is the only way out of the freeze
 * besides stopping the swarm: either answer lets it go on once the queen has read the report too, and nothing she recommends is applied.
 * Null while nothing waits on the keeper.
 */
@Composable
internal fun nannyFreezeAsk(reportId: String, queen: List<QueenNote>, decide: (agreed: Boolean) -> Unit): PlatformAsk? {
    if (!nannyWaitsOnKeeper(queen)) return null
    val text = stringResource(Res.string.nanny_ask_text)
    return PlatformAsk(
        id = "nanny-freeze-$reportId",
        title = stringResource(Res.string.queen_title_nanny),
        text = nannyFindingShown(queen)?.let { "\u201C$it\u201D\n$text" } ?: text,
        actions = listOf(
            PlatformAskAction(stringResource(Res.string.nanny_ask_agree)) { decide(true) },
            PlatformAskAction(stringResource(Res.string.nanny_ask_disagree)) { decide(false) },
        ),
    )
}
