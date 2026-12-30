package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.agent_answer_number
import com.hereliesaz.geministrator.resources.agent_answer_other
import com.hereliesaz.geministrator.resources.agent_answer_send
import com.hereliesaz.geministrator.resources.agent_answer_too_long
import com.hereliesaz.geministrator.resources.agent_answer_too_many
import androidx.compose.ui.semantics.Role
import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.resources.agent_question_your_answer
import com.hereliesaz.geministrator.resources.agent_question_send
import com.hereliesaz.geministrator.resources.agent_question_asks
import com.hereliesaz.geministrator.resources.agent_question_answer_to
import com.hereliesaz.geministrator.resources.agent_question_swarm
import com.hereliesaz.geministrator.resources.Res
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.agentui.AgentUi
import com.hereliesaz.geministrator.agentui.AgentUiComponent
import com.hereliesaz.geministrator.agentui.AgentUiParse
import com.hereliesaz.geministrator.agentui.AgentUiRequest
import com.hereliesaz.geministrator.agentui.AgentUiTextStyle
import com.hereliesaz.geministrator.agentui.AgentUiValue
import com.hereliesaz.geministrator.agentui.awaitsKeeperAnswer
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * What an agent asked the keeper mid-task (docs/Agent-UI.md), as cards in the Asks stack: the form it described, drawn from the host's
 * own few components (text, choices, short fields, buttons, a table), or its words with a line to answer in. [taskId] is the creature's
 * step in the run [runId]; [message] is the question as the agent sent it; [swarm] names the swarm when it is not the one on show.
 */
internal class AgentQuestion(val runId: String, val taskId: String, val who: String, val message: String, val swarm: String? = null)

/** The questions the creatures of [live] are waiting on, then those of the swarms in the [background], oldest step first in each. */
internal fun agentQuestionsOf(live: LiveWorkflowPresentation?, background: List<LiveWorkflowPresentation> = emptyList()): List<AgentQuestion> =
    (listOfNotNull(live) + background).flatMap { swarm ->
        swarm.definition.tasks.mapNotNull { task ->
            val taskRun = swarm.run.taskRuns[task.id]?.takeIf { it.awaitsKeeperAnswer() } ?: return@mapNotNull null
            val question = taskRun.keeperQuestion ?: return@mapNotNull null
            AgentQuestion(swarm.run.id.value, task.id.value, task.name, question, swarm = swarm.run.objective.takeIf { swarm !== live })
        }
    }

/** The host's own Send, for a question that names no button. */
private val OwnSend = AgentUiComponent.Action("aive-send", "", AgentUiRequest.DEFAULT_ACTION, primary = true)

/** The answer to [request] for [action] with what the keeper gave, ready to send; the words for what is wrong when it cannot be. */
internal fun encodeAgentAnswer(request: AgentUiRequest, action: AgentUiComponent.Action, values: Map<String, AgentUiValue>): Result<String> =
    runCatching { AgentUi.encodeAnswer(request, action, values, timestampNow()) }
        .recoverCatching { failure -> throw AgentAnswerProblem(agentAnswerProblem(failure.message.orEmpty()), failure) }

/** Why an answer cannot be sent: the kind of problem, said in the person's language where it is shown. */
internal class AgentAnswerProblem(val kind: AgentAnswerProblemKind, cause: Throwable) : IllegalArgumentException(kind.name, cause)

internal enum class AgentAnswerProblemKind(val words: org.jetbrains.compose.resources.StringResource) {
    NotANumber(Res.string.agent_answer_number), TooLong(Res.string.agent_answer_too_long),
    TooMany(Res.string.agent_answer_too_many), Other(Res.string.agent_answer_other),
}

internal fun agentAnswerProblem(raw: String): AgentAnswerProblemKind = when {
    "is not a number" in raw -> AgentAnswerProblemKind.NotANumber
    "too long" in raw -> AgentAnswerProblemKind.TooLong
    "at most" in raw -> AgentAnswerProblemKind.TooMany
    else -> AgentAnswerProblemKind.Other
}

@OptIn(ExperimentalTime::class)
private fun timestampNow(): String = Clock.System.now().toString()

@Composable
internal fun AgentQuestionCards(live: LiveWorkflowPresentation?, asks: WorldAsks?) {
    val answer = asks?.answerQuestion ?: return
    val gone = remember { mutableStateMapOf<Triple<String, String, String>, Boolean>() }
    agentQuestionsOf(live, asks?.background.orEmpty()).forEach { question ->
        val asked = AgentUi.questionKey(question.message)
        val mine = Triple(question.runId, question.taskId, asked)
        // Keyed by who asks what, so what is typed into one card never moves into another's when one is answered and gone.
        key(question.runId, question.taskId, asked) {
            if (gone[mine] != true) {
                HudCard(Modifier.heightIn(max = 420.dp).scrollWithArrows()) {
                    AgentQuestionCard(question) { text -> answer(question.runId, question.taskId, asked, text).also { if (it == null) gone[mine] = true } }
                }
            }
        }
    }
}

/** One question: [send] takes the answer's text and returns null once it was taken, else why not. */
@Composable
internal fun AgentQuestionCard(question: AgentQuestion, send: suspend (String) -> String?) {
    val parsed = remember(question.message) { AgentUi.parseStored(question.message) }
    var problem by remember { mutableStateOf<String?>(null) }
    val problemWords = AgentAnswerProblemKind.entries.associateWith { stringResource(it.words) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberLoggedScope()
    fun submit(text: String) {
        busy = true
        scope.launch {
            problem = send(text)
            busy = false
        }
    }
    HudCaption(stringResource(Res.string.agent_question_asks, question.who))
    question.swarm?.let { Text(stringResource(Res.string.agent_question_swarm, it), style = hudCaps(10)) }
    when (parsed) {
        is AgentUiParse.Request -> {
            val request = parsed.request.let { r -> if (r.actions().isEmpty()) r.copy(components = r.components + (OwnSend.id to OwnSend)) else r }
            val values = remember(question.message) { mutableStateMapOf<String, AgentUiValue>() }
            if (request.lead.isNotBlank()) Text(request.lead, style = askText)
            AgentUiNode(request, request.rootId, values, enabled = !busy) { action ->
                encodeAgentAnswer(request, action, values).fold({ submit(it) }, { problem = (it as? AgentAnswerProblem)?.let { p -> problemWords[p.kind] } ?: it.message })
            }
        }
        is AgentUiParse.Invalid, AgentUiParse.None -> {
            val text = (parsed as? AgentUiParse.Invalid)?.text ?: question.message
            var typed by remember { mutableStateOf("") }
            // An agent that sent a form was told how answers come back; one that asked in plain words (a remote agent) gets the keeper's words alone.
            fun reply(): String = if (AgentUi.isRequest(question.message)) AgentUi.encodePlainAnswer(typed) else typed.trim()
            Text(text, style = askText)
            HudField(typed, { typed = it }, stringResource(Res.string.agent_question_your_answer), stringResource(Res.string.agent_question_answer_to, question.who), onSend = { if (typed.isNotBlank() && !busy) submit(reply()) })
            if (typed.isNotBlank() && !busy) HudAction(stringResource(Res.string.agent_question_send), { submit(reply()) }, tag = "agent-question-send")
        }
    }
    problem?.let { Text(it, style = askText) }
}

@Composable
private fun AgentUiNode(
    request: AgentUiRequest, id: String, values: MutableMap<String, AgentUiValue>, enabled: Boolean, onAction: (AgentUiComponent.Action) -> Unit,
) {
    when (val component = request.components[id]) {
        null -> Unit
        is AgentUiComponent.Text -> Text(
            component.text,
            style = when (component.style) {
                AgentUiTextStyle.Heading -> TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk)
                AgentUiTextStyle.Body -> askText
                AgentUiTextStyle.Caption -> hudCaps(10)
            },
        )
        is AgentUiComponent.Column -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { component.children.forEach { AgentUiNode(request, it, values, enabled, onAction) } }
        is AgentUiComponent.Row -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { component.children.forEach { AgentUiNode(request, it, values, enabled, onAction) } }
        is AgentUiComponent.Choice -> {
            val chosen = (values[component.id] as? AgentUiValue.Choices)?.values ?: component.initial
            Column(Modifier.fillMaxWidth()) {
                component.options.forEach { option ->
                    val on = option.value in chosen
                    ChoiceItem(
                        on,
                        {
                            values[component.id] = AgentUiValue.Choices(
                                when {
                                    component.maxSelections == 1 -> listOf(option.value)
                                    on -> chosen - option.value
                                    else -> (chosen + option.value).takeLast(component.maxSelections)
                                },
                            )
                        },
                        option.label, enabled = enabled, role = if (component.maxSelections == 1) Role.RadioButton else Role.Checkbox,
                    ) {
                        Text(option.label, style = TextStyle(fontFamily = hudSerif(if (on) FontWeight.Bold else FontWeight.Medium), fontSize = 17.sp, color = HudInk))
                    }
                }
            }
        }
        is AgentUiComponent.Field -> {
            val text = (values[component.id] as? AgentUiValue.Text)?.text ?: component.initial
            HudField(text, { values[component.id] = AgentUiValue.Text(it) }, component.label, component.label)
        }
        is AgentUiComponent.Action -> {
            val label = (request.components[component.childId] as? AgentUiComponent.Text)?.text ?: stringResource(Res.string.agent_answer_send)
            HudAction(label, { onAction(component) }, enabled = enabled, tag = "agent-question-${component.name}")
        }
        is AgentUiComponent.Table -> Column(Modifier.fillMaxWidth()) {
            Text(component.columns.joinToString("   ") { it.uppercase() }, style = hudCaps(10))
            component.rows.forEach { row -> Text(row.joinToString("   "), style = askText) }
        }
    }
}
