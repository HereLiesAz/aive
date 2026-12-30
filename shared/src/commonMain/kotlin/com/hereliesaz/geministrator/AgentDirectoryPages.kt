package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.a2a.A2aAgentConnections
import com.hereliesaz.geministrator.a2a.A2aDrifterSeed
import com.hereliesaz.geministrator.a2a.A2aDrifterSeeds
import com.hereliesaz.geministrator.a2a.A2aDrifters
import com.hereliesaz.geministrator.a2a.AgentDirectory
import com.hereliesaz.geministrator.a2a.AgentDirectoryEntry
import com.hereliesaz.geministrator.a2a.AgentDirectoryResults
import com.hereliesaz.geministrator.a2a.orphanRowFacts
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.agents_find_claims_name
import com.hereliesaz.geministrator.resources.agents_find_connected
import com.hereliesaz.geministrator.resources.agents_find_down
import com.hereliesaz.geministrator.resources.agents_find_field
import com.hereliesaz.geministrator.resources.agents_find_go
import com.hereliesaz.geministrator.resources.agents_find_lead
import com.hereliesaz.geministrator.resources.agents_find_looking
import com.hereliesaz.geministrator.resources.agents_find_needs_key
import com.hereliesaz.geministrator.resources.agents_find_nothing
import com.hereliesaz.geministrator.resources.agents_find_runs_at
import com.hereliesaz.geministrator.resources.agents_find_skills
import com.hereliesaz.geministrator.resources.agents_find_thinks_with
import com.hereliesaz.geministrator.resources.agents_suggested_hide
import com.hereliesaz.geministrator.resources.agents_suggested_lead
import com.hereliesaz.geministrator.resources.agents_suggested_none
import com.hereliesaz.geministrator.resources.agents_suggested_run_by
import com.hereliesaz.geministrator.resources.more_agent_let_in
import com.hereliesaz.geministrator.resources.more_agent_reading_card
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** The directory's shortest search; a shorter one finds nothing ([AgentDirectory.search]). */
private const val SHORTEST_SEARCH = 2

private val agentName: TextStyle @Composable get() = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk)

/**
 * Finding a remote agent by what it can do. A search asks the public directory; nothing it finds is contacted until the keeper lets it in,
 * and then its card is read first as for an address they typed. What a row says is what the agent's publisher says of it.
 */
@Composable
internal fun FindAgent(agents: AgentsActions, directory: AgentDirectory) {
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<AgentDirectoryResults?>(null) }
    var looking by remember { mutableStateOf(false) }
    val scope = rememberLoggedScope()
    val search: () -> Unit = {
        if (!looking && query.trim().length >= SHORTEST_SEARCH) {
            looking = true
            scope.launch { try { found = directory.search(query) } finally { looking = false } }
        }
    }
    Text(stringResource(Res.string.agents_find_lead), style = deviceDim)
    HudField(
        query, { query = it }, stringResource(Res.string.agents_find_field), stringResource(Res.string.agents_find_field), onSend = search,
        trailing = { if (query.trim().length >= SHORTEST_SEARCH) HudIconButton(HudGlyph.Search, stringResource(Res.string.agents_find_go), search, tag = "agent-find-go") },
    )
    if (looking) Text(stringResource(Res.string.agents_find_looking), style = deviceDim)
    val results = found?.takeUnless { looking } ?: return
    if (results.unavailableSources.isNotEmpty()) Text(stringResource(Res.string.agents_find_down, results.unavailableSources.joinToString(", ")), style = deviceDim)
    if (results.entries.isEmpty() && results.unavailableSources.isEmpty()) Text(stringResource(Res.string.agents_find_nothing), style = deviceDim)
    results.entries.forEach { entry -> key(entry.cardUrl) { FoundAgent(entry, agents) } }
}

@Composable
private fun FoundAgent(entry: AgentDirectoryEntry, agents: AgentsActions) {
    val connected by A2aAgentConnections.connections.collectAsState()
    val facts = remember(entry) { orphanRowFacts(entry) }
    SectionItem {
        Text(entry.name, style = agentName)
        if (entry.description.isNotBlank()) Text(entry.description, style = deviceDim)
        if (entry.skills.isNotEmpty()) Text(stringResource(Res.string.agents_find_skills, entry.skills.joinToString(", ")), style = deviceDim)
        Text(stringResource(Res.string.agents_find_runs_at, facts.hostLine), style = hudCaps(9))
        facts.declaredSource?.let { Text(stringResource(Res.string.agents_find_thinks_with, it), style = hudCaps(9)) }
        if (facts.keylessDeclared == false) Text(stringResource(Res.string.agents_find_needs_key), style = hudCaps(9))
        entry.ansName?.let { Text(stringResource(Res.string.agents_find_claims_name, it), style = hudCaps(9)) }
        Text(entry.source, style = hudCaps(9))
        if (connected.any { it.cardUrl == entry.cardUrl }) Text(stringResource(Res.string.agents_find_connected), style = hudCaps(9))
        else LetAgentIn(agents, entry.cardUrl)
    }
}

/** Reads the card at [cardUrl] and connects the agent; what went wrong is said under the button. */
@Composable
private fun LetAgentIn(agents: AgentsActions, cardUrl: String) {
    var busy by remember(cardUrl) { mutableStateOf(false) }
    var said by remember(cardUrl) { mutableStateOf<String?>(null) }
    val scope = rememberLoggedScope()
    HudAction(
        stringResource(if (busy) Res.string.more_agent_reading_card else Res.string.more_agent_let_in),
        {
            busy = true
            said = null
            scope.launch { try { said = connectAgent(agents, cardUrl, "") } finally { busy = false } }
        },
        enabled = !busy, glyph = HudGlyph.Check, tag = "agent-let-in-" + A2aDrifters.hostOf(cardUrl),
    )
    said?.let { Text(it, style = deviceDim) }
}

/** The agents the app suggests ([A2aDrifterSeeds]): the ones neither connected nor hidden on this device. Nothing is fetched to draw them. */
@Composable
internal fun SuggestedAgents(agents: AgentsActions) {
    val pending = pendingSuggestions()
    Text(stringResource(Res.string.agents_suggested_lead), style = deviceDim)
    if (pending.isEmpty()) Text(stringResource(Res.string.agents_suggested_none), style = deviceDim)
    pending.forEach { seed ->
        key(seed.cardUrl) {
            SectionItem {
                Text(seed.name, style = agentName)
                Text(seed.about, style = deviceDim)
                Text(stringResource(Res.string.agents_suggested_run_by, seed.runBy), style = hudCaps(9))
                Row {
                    Column(Modifier.weight(1f)) { LetAgentIn(agents, seed.cardUrl) }
                    HudIconButton(HudGlyph.Close, stringResource(Res.string.agents_suggested_hide, seed.name), { A2aDrifterSeeds.dismiss(seed.cardUrl) }, tag = "agent-hide-" + A2aDrifters.hostOf(seed.cardUrl))
                }
            }
        }
    }
}

/** The suggestions still to show, read again when one is hidden or an agent is connected. */
@Composable
internal fun pendingSuggestions(): List<A2aDrifterSeed> {
    val hidden by A2aDrifterSeeds.dismissed.collectAsState()
    val connected by A2aAgentConnections.connections.collectAsState()
    return remember(hidden, connected) { A2aDrifterSeeds.pending(connected) }
}
