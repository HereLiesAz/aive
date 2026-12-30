package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.mcp.CodeExecutionToolSource
import com.hereliesaz.geministrator.mcp.McpCommandLine
import com.hereliesaz.geministrator.mcp.McpHost
import com.hereliesaz.geministrator.mcp.McpRegistryDirectory
import com.hereliesaz.geministrator.mcp.McpRegistryLead
import com.hereliesaz.geministrator.research.ResearchSettings
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.affordance_off
import com.hereliesaz.geministrator.resources.affordance_on
import com.hereliesaz.geministrator.resources.tools_menu_add_summary
import com.hereliesaz.geministrator.resources.tools_menu_builtin
import com.hereliesaz.geministrator.resources.common_remove
import com.hereliesaz.geministrator.resources.mcp_add
import com.hereliesaz.geministrator.resources.mcp_add_server
import com.hereliesaz.geministrator.resources.mcp_always_allow
import com.hereliesaz.geministrator.resources.mcp_ask_each_run
import com.hereliesaz.geministrator.resources.mcp_by_address
import com.hereliesaz.geministrator.resources.mcp_by_command
import com.hereliesaz.geministrator.resources.mcp_check
import com.hereliesaz.geministrator.resources.mcp_from_package
import com.hereliesaz.geministrator.resources.mcp_check_failed
import com.hereliesaz.geministrator.resources.mcp_checking
import com.hereliesaz.geministrator.resources.mcp_registry_no_results
import com.hereliesaz.geministrator.resources.mcp_registry_search
import com.hereliesaz.geministrator.resources.mcp_registry_search_query
import com.hereliesaz.geministrator.resources.mcp_registry_searching
import com.hereliesaz.geministrator.resources.mcp_registry_unavailable
import com.hereliesaz.geministrator.resources.mcp_registry_unverified
import com.hereliesaz.geministrator.resources.mcp_registry_use_address
import com.hereliesaz.geministrator.resources.mcp_remove_body
import com.hereliesaz.geministrator.resources.mcp_remove_title
import com.hereliesaz.geministrator.resources.mcp_research
import com.hereliesaz.geministrator.resources.mcp_research_detail
import com.hereliesaz.geministrator.resources.mcp_script_sandbox
import com.hereliesaz.geministrator.resources.mcp_script_sandbox_detail
import com.hereliesaz.geministrator.resources.mcp_server_command
import com.hereliesaz.geministrator.resources.mcp_server_command_note
import com.hereliesaz.geministrator.resources.mcp_server_name
import com.hereliesaz.geministrator.resources.mcp_server_token
import com.hereliesaz.geministrator.resources.mcp_server_url
import com.hereliesaz.geministrator.resources.mcp_servers_lead
import com.hereliesaz.geministrator.resources.mcp_status_allowed
import com.hereliesaz.geministrator.resources.mcp_status_asks
import com.hereliesaz.geministrator.resources.mcp_tool_count
import com.hereliesaz.geministrator.resources.confirm_cancel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * What the keeper can do about the tools agents may call: the MCP servers (add, check, allow, remove) where the platform has a host, the
 * script sandbox over them where it has one, and the queen's research. A token typed here goes straight to the platform's credential
 * store (docs/architecture/MCP_HOST.md); nothing secret is kept in general settings. So does a password or key kept for the agents
 * ([secretsScreen]).
 */
internal class ToolsActions(
    val host: McpHost,
    val codeExecution: CodeExecutionToolSource? = null,
    val research: ResearchSettings? = null,
)

@Composable
internal fun ToolsSection(tools: ToolsActions) {
    val host = tools.host
    val scope = rememberLoggedScope()
    val servers by host.servers.collectAsState()
    var removing by remember { mutableStateOf<String?>(null) }
    var checks by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val openScreen = remember { mutableStateOf<String?>(null) }
    val checkingText = stringResource(Res.string.mcp_checking)
    val sandbox = tools.codeExecution?.takeIf(CodeExecutionToolSource::available)
    val research = tools.research
    val sandboxOn = sandbox?.settings?.enabled?.collectAsState()?.value
    val researchOn = research?.enabled?.collectAsState()?.value
    val serverRows = servers.map { server ->
        val status = stringResource(if (server.alwaysAllowed) Res.string.mcp_status_allowed else Res.string.mcp_status_asks)
        MenuScreen(server.name, listOfNotNull(status, server.location, checks[server.id]).joinToString("  ·  "), "mcp-server-${server.id}") {
            Text(server.location, style = toolsDim)
            server.packageId?.let { Text(stringResource(Res.string.mcp_from_package, it, server.packageVersion.orEmpty()), style = toolsDim) }
            HudCaption(status)
            checks[server.id]?.let { Text(it, style = toolsDim) }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                HudAction(stringResource(Res.string.mcp_check), {
                    checks = checks + (server.id to checkingText)
                    scope.launch {
                        val line = host.check(server.id).fold(
                            onSuccess = { found -> getString(Res.string.mcp_tool_count, found.size) },
                            onFailure = { failure -> getString(Res.string.mcp_check_failed, plainFailureLineOutsideComposition(failure.message)) },
                        )
                        checks = checks + (server.id to line)
                    }
                }, tag = "mcp-check-${server.id}")
                HudAction(
                    stringResource(if (server.alwaysAllowed) Res.string.mcp_ask_each_run else Res.string.mcp_always_allow),
                    { scope.launch { host.setAlwaysAllowed(server.id, !server.alwaysAllowed) } }, tag = "mcp-allow-${server.id}",
                )
                HudAction(stringResource(Res.string.common_remove), { removing = server.id }, glyph = HudGlyph.Close, tag = "mcp-remove-${server.id}")
            }
            // Removing takes the server's tools from the agents and deletes its token, so it asks once, in place.
            if (removing == server.id) {
                Text(stringResource(Res.string.mcp_remove_title, server.name), style = toolsInk)
                Text(stringResource(Res.string.mcp_remove_body), style = toolsDim)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    HudAction(stringResource(Res.string.common_remove), { removing = null; scope.launch { host.remove(server.id) } }, tag = "mcp-remove-confirm-${server.id}")
                    HudAction(stringResource(Res.string.confirm_cancel), { removing = null }, tag = "mcp-remove-cancel-${server.id}")
                }
            }
        }
    }
    val switchNames = listOfNotNull(
        sandboxOn?.let { stringResource(Res.string.mcp_script_sandbox) + " " + stringResource(if (it) Res.string.affordance_on else Res.string.affordance_off) },
        researchOn?.let { stringResource(Res.string.mcp_research) + " " + stringResource(if (it) Res.string.affordance_on else Res.string.affordance_off) },
    )
    val switches = MenuScreen(stringResource(Res.string.tools_menu_builtin), switchNames.joinToString("  ·  "), "mcp-switches") {
        if (sandbox != null) {
            val on by sandbox.settings.enabled.collectAsState()
            ToolSwitch(stringResource(Res.string.mcp_script_sandbox), stringResource(Res.string.mcp_script_sandbox_detail), on, "mcp-script-sandbox") { sandbox.settings.setEnabled(it) }
        }
        if (research != null) {
            val on by research.enabled.collectAsState()
            ToolSwitch(stringResource(Res.string.mcp_research), stringResource(Res.string.mcp_research_detail), on, "mcp-research") { research.setEnabled(it) }
        }
    }.takeIf { switchNames.isNotEmpty() }
    val add = MenuScreen(stringResource(Res.string.mcp_add_server), stringResource(Res.string.tools_menu_add_summary), "mcp-add-open") {
        Text(stringResource(Res.string.mcp_servers_lead), style = toolsDim)
        AddServer(host) { openScreen.value = null }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SubScreens(serverRows + listOfNotNull(add, secretsScreen(host), switches), openTag = openScreen)
    }
}

@Composable
private fun ToolSwitch(name: String, detail: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    SectionItem {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), modifier = Modifier.weight(1f))
            HudSwitch(on, onChange, name, tag = tag)
        }
        Text(detail, style = toolsDim)
    }
}

/** Adding one: by address (every platform) or by command (where the device can start one), with the catalog's suggestions to start from. */
@Composable
private fun AddServer(host: McpHost, onAdded: () -> Unit) {
    val scope = rememberLoggedScope()
    var byCommand by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    // The catalog is searched only when the keeper asks; its suggestions never connect anything.
    val catalog = remember { McpRegistryDirectory() }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<McpRegistryLead>?>(null) }
    var catalogDown by remember { mutableStateOf(false) }
    val search = {
        if (!searching && query.trim().length in 3..120) {
            searching = true
            catalogDown = false
            val asked = query
            scope.launch {
                try {
                    val found = catalog.search(asked)
                    if (query == asked) results = found
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (query == asked) { results = null; catalogDown = true }
                } finally {
                    searching = false
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (host.stdioSupported) {
            // The other way of adding, offered; the way in use is the form below it.
            HudAction(
                stringResource(if (byCommand) Res.string.mcp_by_address else Res.string.mcp_by_command), { byCommand = !byCommand },
                glyph = HudGlyph.Arrow, tag = "mcp-mode",
            )
        }
        val searchLabel = stringResource(Res.string.mcp_registry_search_query)
        HudField(
            query, { query = it; results = null; catalogDown = false }, searchLabel, searchLabel, onSend = search,
            trailing = {
                if (query.trim().length in 3..120) HudIconButton(
                    HudGlyph.Search,
                    stringResource(if (searching) Res.string.mcp_registry_searching else Res.string.mcp_registry_search), search, tag = "mcp-registry-search",
                )
            },
        )
        if (catalogDown) Text(stringResource(Res.string.mcp_registry_unavailable), style = toolsDim)
        if (results?.isEmpty() == true) Text(stringResource(Res.string.mcp_registry_no_results), style = toolsDim)
        results?.forEach { lead ->
            SectionItem {
                Text(lead.name, style = toolsInk)
                Text(listOf(lead.version, lead.description, lead.url).filter(String::isNotBlank).joinToString(" · "), style = toolsDim)
                HudCaption(stringResource(Res.string.mcp_registry_unverified))
                HudAction(stringResource(Res.string.mcp_registry_use_address), {
                    // Credentials belong to the old destination, never a catalog suggestion.
                    token = ""; command = ""; name = lead.name; url = lead.url; byCommand = false; problem = null
                }, tag = "mcp-catalog-${lead.url}")
            }
        }
        val nameLabel = stringResource(Res.string.mcp_server_name)
        HudField(name, { name = it; problem = null }, nameLabel, nameLabel)
        if (byCommand && host.stdioSupported) {
            val commandLabel = stringResource(Res.string.mcp_server_command)
            HudField(command, { command = it; problem = null }, commandLabel, commandLabel)
            Text(stringResource(Res.string.mcp_server_command_note), style = toolsDim)
        } else {
            val urlLabel = stringResource(Res.string.mcp_server_url)
            HudField(url, { url = it; problem = null }, urlLabel, urlLabel)
            val tokenLabel = stringResource(Res.string.mcp_server_token)
            HudField(token, { token = it; problem = null }, tokenLabel, tokenLabel, hidden = true)
        }
        problem?.let { Text(it, style = toolsInk) }
        HudAction(stringResource(Res.string.mcp_add), {
            scope.launch {
                try {
                    if (byCommand && host.stdioSupported) host.addStdioServer(name, McpCommandLine.split(command)) else host.addHttpServer(name, url, token)
                    name = ""; url = ""; token = ""; command = ""
                    onAdded()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    problem = plainFailureLineOutsideComposition(failure.message)
                }
            }
        }, glyph = HudGlyph.Check, tag = "mcp-add")
    }
}

internal val toolsInk: TextStyle
    @Composable get() = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 15.sp, lineHeight = 22.sp, color = HudInk)

internal val toolsDim: TextStyle
    @Composable get() = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim)
