package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.habitoffers_adopted
import com.hereliesaz.geministrator.resources.habitoffers_lead
import com.hereliesaz.geministrator.resources.habits_add_to
import com.hereliesaz.geministrator.resources.habits_no_authored
import com.hereliesaz.geministrator.resources.habits_unread
import com.hereliesaz.geministrator.resources.memhabits_offers_none
import com.hereliesaz.geministrator.resources.places_not_decided
import com.hereliesaz.geministrator.resources.world_evolve_adopt
import com.hereliesaz.geministrator.resources.world_evolve_dismiss
import com.hereliesaz.geministrator.resources.world_evolve_revert
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The habits the swarms formed that are offered as a step in a hive, with the keeper's decision on each. They used to be listed in Evolve beside
 * the role proposals; a habit is memory, so the offer and its Adopt, Dismiss and Undo live on a screen of the Memory place's Habits page and nowhere else.
 * [offers] is what waits and what was adopted (so it can be put back). Adopt asks which of the keeper's own [hives] takes the step, and
 * [adoptInto] adds it there. [decide] and [adoptInto] return null when it went, else a few words on why it did not.
 */
internal class HabitOfferActions(
    val offers: suspend () -> List<ProposalRow>,
    val decide: suspend (id: String, verb: ProposalVerb) -> String?,
    val hives: suspend () -> List<HiveChoice>,
    val adoptInto: suspend (id: String, hiveId: String) -> String?,
)

@Composable
internal fun HabitOffersPanel(actions: HabitOfferActions) {
    var reload by remember { mutableIntStateOf(0) }
    val read by produceState<Result<List<ProposalRow>>?>(null, reload) {
        value = try {
            Result.success(actions.offers())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }
    val rows = read ?: return
    val waiting = rows.getOrNull()
    if (waiting == null) {
        Text(stringResource(Res.string.habits_unread, plainFailureLine(rows.exceptionOrNull()?.message)), style = deviceDim)
        return
    }
    if (waiting.isEmpty()) {
        Text(stringResource(Res.string.memhabits_offers_none), style = deviceDim)
        return
    }
    var said by remember { mutableStateOf<String?>(null) }
    val couldNotDecide = stringResource(Res.string.places_not_decided)
    val scope = rememberLoggedScope()
    // The offer being adopted, and the hives its step could go in.
    var adopting by remember { mutableStateOf<Pair<String, List<HiveChoice>>?>(null) }
    fun decided(action: suspend () -> String?) {
        scope.launch {
            said = try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                couldNotDecide
            }
            reload++
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.habitoffers_lead), style = deviceDim)
        for (row in waiting) SectionItem {
            Text(row.summary, style = TextStyle(fontFamily = hudSerif(), fontSize = 18.sp, color = HudInk))
            if (row.adopted) Text(stringResource(Res.string.habitoffers_adopted).uppercase(), style = hudCaps(9), maxLines = 1)
            if (row.expected.isNotBlank()) Text(row.expected, style = deviceDim)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val verbs = if (row.adopted) listOf(ProposalVerb.Revert) else listOf(ProposalVerb.Adopt, ProposalVerb.Dismiss)
                for (verb in verbs) HudAction(
                    stringResource(when (verb) {
                        ProposalVerb.Adopt -> Res.string.world_evolve_adopt
                        ProposalVerb.Dismiss -> Res.string.world_evolve_dismiss
                        else -> Res.string.world_evolve_revert
                    }),
                    {
                        decided {
                            adopting = if (verb == ProposalVerb.Adopt) row.id to actions.hives() else null
                            if (verb == ProposalVerb.Adopt) null else actions.decide(row.id, verb)
                        }
                    },
                    tag = "habit-offer-${verb.name.lowercase()}-${row.id}",
                )
            }
            adopting?.takeIf { it.first == row.id && !row.adopted }?.second?.let { hives ->
                if (hives.isEmpty()) Text(stringResource(Res.string.habits_no_authored), style = deviceDim)
                for (hive in hives) HudAction(
                    stringResource(Res.string.habits_add_to, hive.name),
                    {
                        decided {
                            adopting = null
                            actions.adoptInto(row.id, hive.id)
                        }
                    },
                    tag = "habit-offer-into-${hive.id}-${row.id}",
                )
            }
        }
        said?.let { Text(it, style = hudCaps(9)) }
    }
}
