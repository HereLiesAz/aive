package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.a2a.A2aAgentConnections
import com.hereliesaz.geministrator.mcp.KeptSecret
import com.hereliesaz.geministrator.mcp.KeptSecrets
import com.hereliesaz.geministrator.mcp.McpHost
import com.hereliesaz.geministrator.providers.cli.LocalCliAgentHost
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.common_remove
import com.hereliesaz.geministrator.resources.confirm_cancel
import com.hereliesaz.geministrator.resources.secrets_add
import com.hereliesaz.geministrator.resources.secrets_agents_note
import com.hereliesaz.geministrator.resources.secrets_go_to
import com.hereliesaz.geministrator.resources.secrets_go_to_tool
import com.hereliesaz.geministrator.resources.secrets_keep
import com.hereliesaz.geministrator.resources.secrets_lead
import com.hereliesaz.geministrator.resources.secrets_name
import com.hereliesaz.geministrator.resources.secrets_none
import com.hereliesaz.geministrator.resources.secrets_note
import com.hereliesaz.geministrator.resources.secrets_remove_body
import com.hereliesaz.geministrator.resources.secrets_remove_title
import com.hereliesaz.geministrator.resources.secrets_title
import com.hereliesaz.geministrator.resources.secrets_value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The passwords and keys the keeper holds here for the agents (docs/architecture/MCP_HOST.md, "Secrets"): keep one, say which servers and
 * agents may have it, remove it. A value is typed once, hidden, and never shown again.
 */
@Composable
internal fun secretsScreen(host: McpHost): MenuScreen {
    val kept by host.secrets.all.collectAsState()
    val summary = if (kept.isEmpty()) stringResource(Res.string.secrets_none) else kept.joinToString("  ·  ", transform = KeptSecret::name)
    return MenuScreen(stringResource(Res.string.secrets_title), summary, "secrets") {
        Text(stringResource(Res.string.secrets_lead), style = toolsDim)
        val cliHost = LocalCliAgentHost.current
        val clis by produceState(emptyList<Pair<String, String>>(), cliHost) {
            value = cliHost?.let { agents -> runCatchingCancellable { agents.statuses() }.getOrNull() }.orEmpty()
                .filter { it.enabled }.map { it.spec.id to it.spec.displayName }
        }
        val remote by A2aAgentConnections.connections.collectAsState()
        val agents = clis + remote.map { it.providerId to it.name }
        if (kept.isNotEmpty() && agents.isNotEmpty()) Text(stringResource(Res.string.secrets_agents_note), style = toolsDim)
        kept.forEach { secret -> SecretItem(host, secret, agents) }
        SectionHeader(stringResource(Res.string.secrets_add))
        KeepSecretForm(host)
    }
}

/** [agents] are the command-line and remote agents that could be given it: provider id and name. */
@Composable
private fun SecretItem(host: McpHost, secret: KeptSecret, agents: List<Pair<String, String>>) {
    val scope = rememberLoggedScope()
    val servers by host.servers.collectAsState()
    var removing by remember(secret.name) { mutableStateOf(false) }
    SectionItem {
        Text(secret.name, style = toolsInk)
        if (secret.note.isNotEmpty()) Text(secret.note, style = toolsDim)
        servers.forEach { server ->
            GrantRow(stringResource(Res.string.secrets_go_to, server.name), secret.goesTo(server.id), "secret-${secret.name}-${server.id}") { on ->
                scope.launch { host.allowSecret(secret.name, server.id, on) }
            }
            // What "Always" on a question granted: one tool of the server.
            secret.grants.filter { it.startsWith("${server.id}/") }.sorted().forEach { grant ->
                GrantRow(stringResource(Res.string.secrets_go_to_tool, grant.substringAfter('/'), server.name), true, "secret-${secret.name}-$grant") {
                    scope.launch { host.secrets.allow(secret.name, grant, false) }
                }
            }
        }
        agents.forEach { (id, name) ->
            GrantRow(stringResource(Res.string.secrets_go_to, name), secret.goesTo(id), "secret-${secret.name}-$id") { on ->
                scope.launch { host.secrets.allow(secret.name, id, on) }
            }
        }
        if (!removing) {
            HudAction(stringResource(Res.string.common_remove), { removing = true }, glyph = HudGlyph.Close, tag = "secret-remove-${secret.name}")
        } else {
            Text(stringResource(Res.string.secrets_remove_title, secret.name), style = toolsInk)
            Text(stringResource(Res.string.secrets_remove_body), style = toolsDim)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                HudAction(stringResource(Res.string.common_remove), { scope.launch { host.secrets.remove(secret.name) } }, tag = "secret-remove-confirm-${secret.name}")
                HudAction(stringResource(Res.string.confirm_cancel), { removing = false }, tag = "secret-remove-cancel-${secret.name}")
            }
        }
    }
}

@Composable
private fun GrantRow(words: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(words, style = toolsDim, modifier = Modifier.weight(1f))
        HudSwitch(on, onChange, words, tag = tag)
    }
}

/** Keeps a secret under a name of the keeper's choosing; a name already in use takes the new value. */
@Composable
private fun KeepSecretForm(host: McpHost) {
    val scope = rememberLoggedScope()
    var name by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val nameLabel = stringResource(Res.string.secrets_name)
    HudField(name, { name = it; problem = null }, nameLabel, nameLabel)
    val noteLabel = stringResource(Res.string.secrets_note)
    HudField(note, { note = it }, noteLabel, noteLabel)
    val valueLabel = stringResource(Res.string.secrets_value)
    HudField(value, { value = it; problem = null }, valueLabel, valueLabel, hidden = true)
    problem?.let { Text(it, style = toolsInk) }
    if (name.isNotBlank() && value.isNotBlank()) HudAction(stringResource(Res.string.secrets_keep), {
        scope.launch {
            try {
                host.secrets.put(KeptSecrets.nameFrom(name), value, note)
                name = ""; note = ""; value = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = plainFailureLineOutsideComposition(failure.message)
            }
        }
    }, glyph = HudGlyph.Check, tag = "secret-keep")
}
