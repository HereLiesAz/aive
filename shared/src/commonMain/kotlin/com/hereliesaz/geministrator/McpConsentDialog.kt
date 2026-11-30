package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.mcp.CodeExecutionToolSource
import com.hereliesaz.geministrator.mcp.McpCommandLine
import com.hereliesaz.geministrator.mcp.McpConsentDecision
import com.hereliesaz.geministrator.mcp.McpHost
import com.hereliesaz.geministrator.mcp.McpRegistryDirectory
import com.hereliesaz.geministrator.mcp.McpRegistryLead
import com.hereliesaz.geministrator.mcp.PromptingMcpConsentGate
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.common_remove
import com.hereliesaz.geministrator.resources.confirm_cancel
import com.hereliesaz.geministrator.resources.credential_hide
import com.hereliesaz.geministrator.resources.credential_show
import com.hereliesaz.geministrator.resources.mcp_add
import com.hereliesaz.geministrator.resources.mcp_add_server
import com.hereliesaz.geministrator.resources.mcp_add_server_hint
import com.hereliesaz.geministrator.resources.mcp_add_server_hint_remote
import com.hereliesaz.geministrator.resources.mcp_always_allow
import com.hereliesaz.geministrator.resources.mcp_ask_each_run
import com.hereliesaz.geministrator.resources.mcp_by_address
import com.hereliesaz.geministrator.resources.mcp_by_command
import com.hereliesaz.geministrator.resources.mcp_check
import com.hereliesaz.geministrator.resources.mcp_check_failed
import com.hereliesaz.geministrator.resources.mcp_checking
import com.hereliesaz.geministrator.resources.mcp_consent_allow_always
import com.hereliesaz.geministrator.resources.mcp_consent_allow_run
import com.hereliesaz.geministrator.resources.mcp_consent_body
import com.hereliesaz.geministrator.resources.mcp_consent_deny
import com.hereliesaz.geministrator.resources.mcp_consent_open_server
import com.hereliesaz.geministrator.resources.mcp_consent_title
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
import com.hereliesaz.geministrator.resources.mcp_script_sandbox_off
import com.hereliesaz.geministrator.resources.mcp_script_sandbox_on
import com.hereliesaz.geministrator.resources.mcp_script_sandbox_turn_off
import com.hereliesaz.geministrator.resources.mcp_script_sandbox_turn_on
import com.hereliesaz.geministrator.resources.mcp_server_command
import com.hereliesaz.geministrator.resources.mcp_server_command_note
import com.hereliesaz.geministrator.resources.mcp_server_name
import com.hereliesaz.geministrator.resources.mcp_server_token
import com.hereliesaz.geministrator.resources.mcp_server_url
import com.hereliesaz.geministrator.resources.mcp_servers
import com.hereliesaz.geministrator.resources.mcp_servers_lead
import com.hereliesaz.geministrator.resources.mcp_status_allowed
import com.hereliesaz.geministrator.resources.mcp_status_asks
import com.hereliesaz.geministrator.resources.mcp_tool_count
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * The approval gate for a server's tools (docs/architecture/MCP_HOST.md, Authority): what is
 * being called, where, with what, and three answers. Shown over everything while a run waits.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun McpConsentDialog(
    gate: PromptingMcpConsentGate,
    /** True while the keeper looks at the server's row in Connections: the question stays pending, out of the way. */
    hidden: Boolean = false,
    /** Opens the server's row in Connections (the one place it is changed); null leaves the name as plain text. */
    onOpenServer: (() -> Unit)? = null,
) {
    val request by gate.pending.collectAsState()
    val current = request ?: return
    if (hidden) return
    MaterialTheme(colorScheme = GeministratorColors) {
        val (growShape, grow) = rememberGrowFromPill()
        AlertDialog(
            modifier = grow,
            onDismissRequest = { gate.answer(McpConsentDecision.Deny) },
            containerColor = Azphalt.Ink,
            titleContentColor = Azphalt.Ink.onOpposite(),
            textContentColor = Azphalt.Ink.onOpposite(),
            shape = growShape,
            title = { Text(stringResource(Res.string.mcp_consent_title, current.serverName), fontWeight = FontWeight.Black) },
            text = {
                Column {
                    // A long argument scrolls inside the dialog, so the three answers always stay on screen.
                    Text(
                        modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                        text = stringResource(
                            Res.string.mcp_consent_body,
                            current.toolName,
                            current.serverName,
                            current.serverLocation,
                            current.argumentsPreview,
                        ),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { gate.answer(McpConsentDecision.AllowForRun) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Azphalt.Yellow,
                        contentColor = Azphalt.Yellow.onOpposite(),
                    ),
                ) { Text(stringResource(Res.string.mcp_consent_allow_run)) }
            },
            dismissButton = {
                FlowRow {
                    TextButton(
                        onClick = { gate.answer(McpConsentDecision.Deny) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Azphalt.Ink.onOpposite()),
                    ) { Text(stringResource(Res.string.mcp_consent_deny)) }
                    TextButton(
                        onClick = { gate.answer(McpConsentDecision.AllowAlways) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Azphalt.Ink.onOpposite()),
                    ) { Text(stringResource(Res.string.mcp_consent_allow_always)) }
                }
            },
        )
    }
}
