package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.commands.CommandDecision
import com.hereliesaz.geministrator.commands.CommandRequest
import com.hereliesaz.geministrator.commands.PromptingCommandGate
import com.hereliesaz.geministrator.mcp.McpConsentDecision
import com.hereliesaz.geministrator.mcp.McpElicitationAction
import com.hereliesaz.geministrator.mcp.McpElicitationField
import com.hereliesaz.geministrator.mcp.McpElicitationFieldKind
import com.hereliesaz.geministrator.mcp.McpElicitationRequest
import com.hereliesaz.geministrator.mcp.McpElicitationResponse
import com.hereliesaz.geministrator.mcp.McpFieldInput
import com.hereliesaz.geministrator.mcp.McpFieldProblem
import com.hereliesaz.geministrator.mcp.PromptingMcpConsentGate
import com.hereliesaz.geministrator.mcp.PromptingMcpElicitationGate
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.command_consent_hive
import com.hereliesaz.geministrator.resources.command_consent_note
import com.hereliesaz.geministrator.resources.command_consent_once
import com.hereliesaz.geministrator.resources.command_consent_role
import com.hereliesaz.geministrator.resources.command_consent_title
import com.hereliesaz.geministrator.resources.command_consent_where
import com.hereliesaz.geministrator.resources.mcp_consent_allow_always
import com.hereliesaz.geministrator.resources.mcp_consent_allow_run
import com.hereliesaz.geministrator.resources.mcp_consent_body
import com.hereliesaz.geministrator.resources.mcp_consent_deny
import com.hereliesaz.geministrator.resources.mcp_consent_title
import com.hereliesaz.geministrator.resources.mcp_elicit_cancel
import com.hereliesaz.geministrator.resources.mcp_elicit_decline
import com.hereliesaz.geministrator.resources.mcp_elicit_field_secret
import com.hereliesaz.geministrator.resources.mcp_elicit_form_lead
import com.hereliesaz.geministrator.resources.mcp_elicit_no_secrets
import com.hereliesaz.geministrator.resources.mcp_elicit_off
import com.hereliesaz.geministrator.resources.mcp_elicit_on
import com.hereliesaz.geministrator.resources.mcp_elicit_required
import com.hereliesaz.geministrator.resources.mcp_elicit_send
import com.hereliesaz.geministrator.resources.mcp_elicit_title
import com.hereliesaz.geministrator.resources.mcp_elicit_url_continue
import com.hereliesaz.geministrator.resources.mcp_elicit_url_lead
import com.hereliesaz.geministrator.resources.mcp_elicit_url_note
import com.hereliesaz.geministrator.resources.mcp_elicit_url_open
import com.hereliesaz.geministrator.resources.mcp_elicit_url_site
import com.hereliesaz.geministrator.resources.mcp_elicit_url_suspicious
import com.hereliesaz.geministrator.resources.mcp_elicit_url_title
import com.hereliesaz.geministrator.resources.mcp_field_above_maximum
import com.hereliesaz.geministrator.resources.mcp_field_bad_date
import com.hereliesaz.geministrator.resources.mcp_field_bad_date_time
import com.hereliesaz.geministrator.resources.mcp_field_bad_email
import com.hereliesaz.geministrator.resources.mcp_field_bad_uri
import com.hereliesaz.geministrator.resources.mcp_field_below_minimum
import com.hereliesaz.geministrator.resources.mcp_field_not_a_choice
import com.hereliesaz.geministrator.resources.mcp_field_not_a_number
import com.hereliesaz.geministrator.resources.mcp_field_not_an_integer
import com.hereliesaz.geministrator.resources.mcp_field_required
import com.hereliesaz.geministrator.resources.mcp_field_too_few
import com.hereliesaz.geministrator.resources.mcp_field_too_long
import com.hereliesaz.geministrator.resources.mcp_field_too_many
import com.hereliesaz.geministrator.resources.mcp_field_too_short
import com.hereliesaz.geministrator.resources.secret_ask_note
import com.hereliesaz.geministrator.resources.secret_ask_purpose
import com.hereliesaz.geministrator.resources.secret_ask_title
import com.hereliesaz.geministrator.resources.secret_consent_body
import com.hereliesaz.geministrator.resources.secret_consent_title
import com.hereliesaz.geministrator.resources.secrets_keep
import com.hereliesaz.geministrator.resources.secrets_value
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The questions an MCP server puts to the keeper while a tool call waits (docs/architecture/MCP_HOST.md): whether it may be called
 * (consent) and what it asks to be told (elicitation). Each is a card in the world's Asks stack, in the HUD's language; the call
 * holds until it is answered, as it did when these were dialogs, and the gates hold the question, so a layout change loses nothing.
 */
internal class WorldAsks(
    val mcpConsent: PromptingMcpConsentGate? = null,
    val mcpElicitation: PromptingMcpElicitationGate? = null,
    val platform: List<PlatformAsk> = emptyList(),
    /** Sends the keeper's answer to an agent's question: the run, the step, the question's key, the answer text; null once it was taken, else why not. */
    val answerQuestion: (suspend (runId: String, taskId: String, questionKey: String, answer: String) -> String?)? = null,
    /** What the platform says in the message box: each is logged once, with its link. */
    val platformNotes: List<PlatformNote> = emptyList(),
    /** Whether the update check has given a definite answer (an offer, or none): until then no update notice is taken out of the log. */
    val updateSettled: Boolean = false,
    /** The live swarms not on show: their agents' questions are asked here too. */
    val background: List<LiveWorkflowPresentation> = emptyList(),
    /** An agent's command waiting to be allowed. */
    val commands: PromptingCommandGate? = null,
)

/**
 * A question or notice the platform has for the keeper (an update to install, a crash report that was sent): a title, a sentence, and
 * the verbs that answer it, the last of which dismisses. [id] is stable for the same ask, so the stack keeps its place.
 */
class PlatformAsk(val id: String, val title: String, val text: String, val actions: List<PlatformAskAction>)

/** One verb of a [PlatformAsk]. */
class PlatformAskAction(val label: String, val onClick: () -> Unit)

/** An agent's command, shown whole: nothing runs until one of these is pressed. */
@Composable
private fun CommandAsk(gate: PromptingCommandGate?) {
    val pending by (gate?.pending ?: NoPendingCommand).collectAsState()
    val current = pending ?: return
    if (gate == null) return
    // The answer goes to the command that was on the card, never to one that took its place.
    fun answer(decision: CommandDecision) {
        gate.answer(current, decision)
    }
    HudCard {
        HudCaption(stringResource(Res.string.command_consent_title, current.roleName))
        // A long command scrolls inside the card, so the answers always stay on screen and none of it is cut.
        Column(Modifier.heightIn(max = 240.dp).scrollWithArrows(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (current.hiveName.isNotEmpty()) Text(stringResource(Res.string.command_consent_hive, current.hiveName), style = askText)
            Text(stringResource(Res.string.command_consent_where, current.folder), style = askText)
            Text(current.command, style = askText.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.testTag("command-consent-text"))
            Text(stringResource(Res.string.command_consent_note), style = askText)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            HudAction(stringResource(Res.string.mcp_consent_deny), { answer(CommandDecision.Deny) }, tag = "command-consent-deny")
            HudAction(stringResource(Res.string.command_consent_once), { answer(CommandDecision.Once) }, tag = "command-consent-once")
            if (current.mayAllowRole) {
                HudAction(stringResource(Res.string.command_consent_role, current.roleName), { answer(CommandDecision.RoleForHive) }, tag = "command-consent-role")
            }
        }
    }
}

/** The pending MCP questions, one card each. Draws nothing when none is pending. */
@Composable
internal fun WorldAskCards(asks: WorldAsks?) {
    val consent by (asks?.mcpConsent?.pending ?: NoPendingConsent).collectAsState()
    val elicitation by (asks?.mcpElicitation?.pending ?: NoPendingElicitation).collectAsState()
    asks?.platform?.forEach { ask ->
        HudCard {
            HudCaption(ask.title)
            Text(ask.text, style = askText)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ask.actions.forEachIndexed { index, action -> HudAction(action.label, action.onClick, tag = "platform-ask-${ask.id}-$index") }
            }
        }
    }
    CommandAsk(asks?.commands)
    consent?.let { current ->
        val gate = asks?.mcpConsent ?: return@let
        HudCard {
            val secret = current.secret
            HudCaption(if (secret == null) stringResource(Res.string.mcp_consent_title, current.serverName) else stringResource(Res.string.secret_consent_title, secret, current.serverName))
            // A long argument scrolls inside the card, so the three answers always stay on screen.
            Text(
                if (secret == null) stringResource(Res.string.mcp_consent_body, current.toolName, current.serverName, current.serverLocation, current.argumentsPreview)
                else stringResource(Res.string.secret_consent_body, current.toolName, secret, current.serverName, current.serverLocation, current.argumentsPreview),
                style = askText, modifier = Modifier.heightIn(max = 240.dp).scrollWithArrows(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                HudAction(stringResource(Res.string.mcp_consent_deny), { gate.answer(McpConsentDecision.Deny) }, tag = "mcp-consent-deny")
                HudAction(stringResource(Res.string.mcp_consent_allow_run), { gate.answer(McpConsentDecision.AllowForRun) }, tag = "mcp-consent-allow-run")
                HudAction(stringResource(Res.string.mcp_consent_allow_always), { gate.answer(McpConsentDecision.AllowAlways) }, tag = "mcp-consent-allow-always")
            }
        }
    }
    elicitation?.let { current ->
        val gate = asks?.mcpElicitation ?: return@let
        when (current) {
            is McpElicitationRequest.Form -> FormAsk(current, gate::answer)
            is McpElicitationRequest.Link -> LinkAsk(current, gate::answer)
            is McpElicitationRequest.Secret -> SecretAsk(current, gate::answer)
        }
    }
}

internal val NoPendingConsent = kotlinx.coroutines.flow.MutableStateFlow<com.hereliesaz.geministrator.mcp.McpConsentRequest?>(null)
internal val NoPendingCommand = kotlinx.coroutines.flow.MutableStateFlow<CommandRequest?>(null)
internal val NoPendingElicitation = kotlinx.coroutines.flow.MutableStateFlow<McpElicitationRequest?>(null)

internal val askText: TextStyle
    @Composable get() = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 15.sp, lineHeight = 22.sp, color = HudInk)

private val askDim: TextStyle
    @Composable get() = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim)

/** The frame every elicitation shares: a caption, what the server said, and the answers (send, decline, cancel). */
@Composable
private fun AskFrame(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDecline: () -> Unit,
    onCancel: () -> Unit,
    body: @Composable () -> Unit,
) {
    HudCard {
        HudCaption(title)
        Column(Modifier.heightIn(max = 360.dp).scrollWithArrows(), verticalArrangement = Arrangement.spacedBy(8.dp)) { body() }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            HudAction(confirmLabel, onConfirm, tag = "mcp-elicit-confirm")
            HudAction(stringResource(Res.string.mcp_elicit_decline), onDecline, tag = "mcp-elicit-decline")
            HudAction(stringResource(Res.string.mcp_elicit_cancel), onCancel, tag = "mcp-elicit-cancel")
        }
    }
}

@Composable
private fun FormAsk(request: McpElicitationRequest.Form, answer: (McpElicitationResponse) -> Unit) {
    var inputs by remember(request) { mutableStateOf(request.initialInputs()) }
    var tried by remember(request) { mutableStateOf(false) }
    val problems = request.problems(inputs)
    AskFrame(
        title = stringResource(Res.string.mcp_elicit_title, request.serverName),
        confirmLabel = stringResource(Res.string.mcp_elicit_send),
        onConfirm = {
            tried = true
            request.content(inputs)?.let { answer(McpElicitationResponse(McpElicitationAction.Accept, it)) }
        },
        onDecline = { answer(McpElicitationResponse.Decline) },
        onCancel = { answer(McpElicitationResponse.Cancel) },
    ) {
        Text(stringResource(Res.string.mcp_elicit_form_lead, request.serverName, request.serverLocation, request.toolName), style = askText)
        if (request.message.isNotBlank()) Text("“${request.message}”", style = askText.copy(fontWeight = FontWeight.Bold))
        Text(stringResource(Res.string.mcp_elicit_no_secrets), style = askText.copy(fontWeight = FontWeight.Bold))
        request.fields.forEach { field ->
            AskField(
                field = field,
                input = inputs[field.key],
                problem = problems[field.key]?.takeIf { tried }?.let { stringResource(it.label()) },
                onChange = { inputs = inputs + (field.key to it) },
            )
        }
    }
}

@Composable
private fun AskField(field: McpElicitationField, input: McpFieldInput?, problem: String?, onChange: (McpFieldInput) -> Unit) {
    val label = if (field.required) stringResource(Res.string.mcp_elicit_required, field.title) else field.title
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        when (field.kind) {
            McpElicitationFieldKind.Text, McpElicitationFieldKind.Number, McpElicitationFieldKind.Integer -> HudField(
                value = (input as? McpFieldInput.Text)?.text.orEmpty(),
                onChange = { onChange(McpFieldInput.Text(it.take(McpElicitationRequest.MAX_TEXT_CHARS))) },
                placeholder = label, description = label,
            )
            McpElicitationFieldKind.Flag -> {
                val on = (input as? McpFieldInput.Flag)?.on ?: false
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HudSwitch(on, { onChange(McpFieldInput.Flag(it)) }, "$label: " + stringResource(if (on) Res.string.mcp_elicit_on else Res.string.mcp_elicit_off))
                    Text(label, style = askText)
                }
            }
            McpElicitationFieldKind.SingleChoice, McpElicitationFieldKind.MultiChoice -> {
                val chosen = (input as? McpFieldInput.Choices)?.values.orEmpty()
                val multi = field.kind == McpElicitationFieldKind.MultiChoice
                Text(label, style = askText.copy(fontWeight = FontWeight.Bold))
                field.choices.forEach { choice ->
                    val selected = choice.value in chosen
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // The mark is drawn when chosen; its slot is always there, so the labels stay in line.
                        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { if (selected) Glyph(HudGlyph.Check, 16.dp, HudInk) }
                        Spacer(Modifier.width(6.dp))
                        HudAction(choice.label, {
                            onChange(
                                McpFieldInput.Choices(
                                    when {
                                        multi && selected -> chosen - choice.value
                                        multi -> chosen + choice.value
                                        selected && !field.required -> emptySet()
                                        else -> setOf(choice.value)
                                    },
                                ),
                            )
                        }, tag = "mcp-elicit-${field.key}-${choice.value}")
                    }
                }
            }
        }
        problem?.let { Text(it, style = askText) }
        field.description?.takeIf(String::isNotBlank)?.let { Text(it, style = askDim) }
        if (field.looksSecret) Text(stringResource(Res.string.mcp_elicit_field_secret), style = askText.copy(fontWeight = FontWeight.Bold))
    }
}

/** An agent asks for a password or key: typed hidden, kept on the device, and only its name goes back. */
@Composable
private fun SecretAsk(request: McpElicitationRequest.Secret, answer: (McpElicitationResponse) -> Unit) {
    var value by remember(request) { mutableStateOf("") }
    AskFrame(
        title = stringResource(Res.string.secret_ask_title, request.secret),
        confirmLabel = stringResource(Res.string.secrets_keep),
        onConfirm = { if (value.isNotBlank()) answer(McpElicitationRequest.Secret.answer(value)) },
        onDecline = { answer(McpElicitationResponse.Decline) },
        onCancel = { answer(McpElicitationResponse.Cancel) },
    ) {
        if (request.message.isNotBlank()) Text(stringResource(Res.string.secret_ask_purpose, request.message), style = askText)
        Text(stringResource(Res.string.secret_ask_note), style = askDim)
        val label = stringResource(Res.string.secrets_value)
        HudField(value, { value = it.take(McpElicitationRequest.MAX_TEXT_CHARS) }, label, label, hidden = true)
    }
}

@Composable
private fun LinkAsk(request: McpElicitationRequest.Link, answer: (McpElicitationResponse) -> Unit) {
    val uriHandler = LocalUriHandler.current
    var opened by remember(request) { mutableStateOf(false) }
    AskFrame(
        title = stringResource(Res.string.mcp_elicit_url_title, request.serverName),
        confirmLabel = stringResource(if (opened) Res.string.mcp_elicit_url_continue else Res.string.mcp_elicit_url_open),
        onConfirm = {
            if (!opened) {
                // Only on the keeper's explicit tap, in the system browser; never fetched or read here.
                runCatching { uriHandler.openUri(request.url) }
                opened = true
            } else {
                answer(McpElicitationResponse(McpElicitationAction.Accept))
            }
        },
        onDecline = { answer(McpElicitationResponse.Decline) },
        onCancel = { answer(McpElicitationResponse.Cancel) },
    ) {
        Text(stringResource(Res.string.mcp_elicit_url_lead, request.serverName, request.serverLocation, request.toolName), style = askText)
        if (request.message.isNotBlank()) Text("“${request.message}”", style = askText.copy(fontWeight = FontWeight.Bold))
        Text(stringResource(Res.string.mcp_elicit_url_site, request.host), style = askText.copy(fontWeight = FontWeight.Black))
        // The full address as plain, unlinked text, with the host set apart against look-alikes.
        Text(
            buildAnnotatedString {
                val at = request.url.indexOf(request.host)
                if (at < 0) {
                    append(request.url)
                } else {
                    append(request.url.substring(0, at))
                    withStyle(SpanStyle(fontWeight = FontWeight.Black)) { append(request.host) }
                    append(request.url.substring(at + request.host.length))
                }
            },
            style = askText,
        )
        if (request.suspicious) Text(stringResource(Res.string.mcp_elicit_url_suspicious), style = askText.copy(fontWeight = FontWeight.Bold))
        Text(stringResource(Res.string.mcp_elicit_url_note), style = askDim)
    }
}

private fun McpFieldProblem.label(): StringResource = when (this) {
    McpFieldProblem.Required -> Res.string.mcp_field_required
    McpFieldProblem.TooShort -> Res.string.mcp_field_too_short
    McpFieldProblem.TooLong -> Res.string.mcp_field_too_long
    McpFieldProblem.NotANumber -> Res.string.mcp_field_not_a_number
    McpFieldProblem.NotAnInteger -> Res.string.mcp_field_not_an_integer
    McpFieldProblem.BelowMinimum -> Res.string.mcp_field_below_minimum
    McpFieldProblem.AboveMaximum -> Res.string.mcp_field_above_maximum
    McpFieldProblem.NotAChoice -> Res.string.mcp_field_not_a_choice
    McpFieldProblem.TooFewChoices -> Res.string.mcp_field_too_few
    McpFieldProblem.TooManyChoices -> Res.string.mcp_field_too_many
    McpFieldProblem.BadEmail -> Res.string.mcp_field_bad_email
    McpFieldProblem.BadUri -> Res.string.mcp_field_bad_uri
    McpFieldProblem.BadDate -> Res.string.mcp_field_bad_date
    McpFieldProblem.BadDateTime -> Res.string.mcp_field_bad_date_time
}
