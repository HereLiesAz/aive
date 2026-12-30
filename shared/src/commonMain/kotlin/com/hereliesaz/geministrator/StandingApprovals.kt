package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.standing_ask_keep
import com.hereliesaz.geministrator.resources.standing_ask_stop
import com.hereliesaz.geministrator.resources.standing_ask_text
import com.hereliesaz.geministrator.resources.standing_ask_title
import com.hereliesaz.geministrator.resources.standing_count
import com.hereliesaz.geministrator.resources.standing_fewer
import com.hereliesaz.geministrator.resources.standing_more
import com.hereliesaz.geministrator.resources.standing_none
import com.hereliesaz.geministrator.resources.standing_on
import com.hereliesaz.geministrator.resources.standing_revoke
import com.hereliesaz.geministrator.resources.standing_revoke_question
import com.hereliesaz.geministrator.workflow.MAX_DELEGATION_THRESHOLD
import com.hereliesaz.geministrator.workflow.MIN_DELEGATION_THRESHOLD
import com.hereliesaz.geministrator.workflow.ProgressiveDelegationState
import com.hereliesaz.geministrator.workflow.ProgressiveDelegationStore
import org.jetbrains.compose.resources.stringResource

/*
 * Plans the keeper no longer approves by hand (docs/THREAT_MODEL.md, Progressive delegation). The offer is a card among the asks, made once
 * after a streak of approvals; what was accepted is listed under Evolve, Decisions, where it is taken back. Without it a swarm that starts
 * on a schedule stops at every plan until the keeper comes. DelegationPolicy alone says what may be offered.
 */

/** The offer waiting on the keeper, as a card; null when there is none. [provider] names a Source for the keeper. */
@Composable
internal fun standingApprovalAsk(
    state: ProgressiveDelegationState, provider: (String) -> String, accept: () -> Unit, decline: () -> Unit,
): PlatformAsk? {
    val offer = state.pendingOfferRecord ?: return null
    return PlatformAsk(
        id = "standing-${offer.key.roleId}-${offer.key.providerId}",
        title = stringResource(Res.string.standing_ask_title),
        text = stringResource(Res.string.standing_ask_text, offer.consecutiveApprovals, offer.roleName, provider(offer.key.providerId)),
        actions = listOf(
            PlatformAskAction(stringResource(Res.string.standing_ask_stop), accept),
            PlatformAskAction(stringResource(Res.string.standing_ask_keep), decline),
        ),
    )
}

/** A Source's name for the keeper; its ID where the catalog does not know it. */
internal fun sourceNameOf(id: String): String = ProviderCatalog.entry(id)?.displayName ?: id

/** Every plan that is approved without asking, each taken back here, and how many approvals in a row earn the offer. */
@Composable
internal fun StandingApprovals(store: ProgressiveDelegationStore, provider: (String) -> String) {
    val state by store.state.collectAsState()
    if (state.delegations.isEmpty()) Text(stringResource(Res.string.standing_none), style = deviceDim)
    for (record in state.delegations) SectionItem {
        Text(stringResource(Res.string.standing_on, record.roleName, provider(record.key.providerId)), color = HudInk)
        ConfirmAction(
            stringResource(Res.string.standing_revoke), stringResource(Res.string.standing_revoke_question),
            "standing-revoke-${record.key.roleId}-${record.key.providerId}",
        ) { store.revoke(record.key) }
    }
    Text(stringResource(Res.string.standing_count, state.threshold), style = deviceDim)
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (state.threshold > MIN_DELEGATION_THRESHOLD) {
            HudIconButton(HudGlyph.Minus, stringResource(Res.string.standing_fewer), { store.setThreshold(state.threshold - 1) }, tag = "standing-fewer")
        }
        Text("${state.threshold}", color = HudInk)
        if (state.threshold < MAX_DELEGATION_THRESHOLD) {
            HudIconButton(HudGlyph.Plus, stringResource(Res.string.standing_more), { store.setThreshold(state.threshold + 1) }, tag = "standing-more")
        }
    }
}
