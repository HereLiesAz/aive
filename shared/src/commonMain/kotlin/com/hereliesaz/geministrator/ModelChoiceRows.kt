package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.model_choice_field_id
import com.hereliesaz.geministrator.resources.model_choice_field_name
import com.hereliesaz.geministrator.resources.model_choice_field_thinking
import com.hereliesaz.geministrator.resources.model_choice_high
import com.hereliesaz.geministrator.resources.model_choice_list_empty
import com.hereliesaz.geministrator.resources.model_choice_list_failed
import com.hereliesaz.geministrator.resources.model_choice_listing
import com.hereliesaz.geministrator.resources.model_choice_low
import com.hereliesaz.geministrator.resources.model_choice_max
import com.hereliesaz.geministrator.resources.model_choice_medium
import com.hereliesaz.geministrator.resources.model_choice_minimal
import com.hereliesaz.geministrator.resources.model_choice_more
import com.hereliesaz.geministrator.resources.model_choice_needs_model
import com.hereliesaz.geministrator.resources.model_choice_no_match
import com.hereliesaz.geministrator.resources.model_choice_no_thinking
import com.hereliesaz.geministrator.resources.model_choice_off
import com.hereliesaz.geministrator.resources.model_choice_price
import com.hereliesaz.geministrator.resources.model_choice_problem_model_page
import com.hereliesaz.geministrator.resources.model_choice_problem_thinking
import com.hereliesaz.geministrator.resources.model_choice_problem_thinking_page
import com.hereliesaz.geministrator.resources.model_choice_refused_name
import com.hereliesaz.geministrator.resources.model_choice_thinking
import com.hereliesaz.geministrator.resources.model_choice_thinking_status
import com.hereliesaz.geministrator.resources.model_choice_title
import com.hereliesaz.geministrator.resources.model_choice_undocumented
import com.hereliesaz.geministrator.resources.model_choice_use
import com.hereliesaz.geministrator.resources.model_choice_usual
import com.hereliesaz.geministrator.resources.model_choice_usual_named
import com.hereliesaz.geministrator.resources.model_choice_usual_thinking
import com.hereliesaz.geministrator.resources.model_choice_web_note
import com.hereliesaz.geministrator.resources.model_choice_xhigh
import com.hereliesaz.geministrator.workflow.OpenCodeAgentWorkflow
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.stringResource

/** How many models are drawn at once: a service may list hundreds, and the field narrows them. */
internal const val MODELS_SHOWN = 24

/** The models of [listed] that [typed] is part of, by id or name; all of them for a blank one. The [chosen] one comes first. */
internal fun modelsMatching(listed: List<ListedModel>, typed: String, chosen: String?): List<ListedModel> {
    val part = typed.trim()
    return listed.filter { it.id.contains(part, ignoreCase = true) || it.name.contains(part, ignoreCase = true) }.sortedBy { it.id != chosen }
}

/** The model [sourceId] uses when none is chosen, where the app decides that; null where the program or the site does. */
private fun usualModel(sourceId: String): String? = when {
    sourceId == OPENCODE_ACTIONS_ID -> OpenCodeAgentWorkflow.DEFAULT_MODEL
    modelChoiceKind(sourceId) == ModelChoiceKind.Api -> ModelListHost.lister?.usualModel(sourceId)
    else -> null
}

/** Asks an API Source for its models; null for any other, and where the platform has no way to ask. */
private fun apiModels(sourceId: String): (suspend () -> List<ListedModel>)? {
    if (modelChoiceKind(sourceId) != ModelChoiceKind.Api) return null
    val lister = ModelListHost.lister ?: return null
    return { lister.models(sourceId) }
}

@Composable
private fun thinkingLabel(word: String): String = when (ThinkingAmount.of(word)) {
    ThinkingAmount.Off -> stringResource(Res.string.model_choice_off)
    ThinkingAmount.Minimal -> stringResource(Res.string.model_choice_minimal)
    ThinkingAmount.Low -> stringResource(Res.string.model_choice_low)
    ThinkingAmount.Medium -> stringResource(Res.string.model_choice_medium)
    ThinkingAmount.High -> stringResource(Res.string.model_choice_high)
    ThinkingAmount.XHigh -> stringResource(Res.string.model_choice_xhigh)
    ThinkingAmount.Max -> stringResource(Res.string.model_choice_max)
    // A command-line agent's own word, or a name from a chat site's page.
    null -> word
}

/**
 * One way in's model and amount of thinking ([ModelChoices]): a row that says what is chosen and opens to choose. It stands with that way
 * in's other controls (docs/Keepers-Room.md, Sources). [list] asks for the models when the row is opened; without one, a model is typed.
 * Draws nothing for a Source with nothing to choose.
 */
@Composable
internal fun ModelChoiceRows(
    sourceId: String,
    title: String = stringResource(Res.string.model_choice_title),
    note: String? = null,
    list: (suspend () -> List<ListedModel>)? = apiModels(sourceId),
) {
    val kind = modelChoiceKind(sourceId) ?: return
    val choice = ModelChoices.of(sourceId)
    val problem = ModelChoices.problem(sourceId)
    val usual = usualModel(sourceId)
    val usualLabel = if (usual == null) stringResource(Res.string.model_choice_usual) else stringResource(Res.string.model_choice_usual_named, usual)
    var open by remember(sourceId) { mutableStateOf(false) }
    val status = listOfNotNull(
        choice.model ?: usualLabel,
        choice.thinking?.let { stringResource(Res.string.model_choice_thinking_status, thinkingLabel(it).lowercase()) },
    ).joinToString("  ·  ")
    val state = if (problem != null) OptionState.Failed else if (choice.isDefault) OptionState.Off else OptionState.On
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OptionRow(title, status, state, "model-choice-$sourceId", { open = !open })
        problem?.let {
            Text(
                stringResource(
                    when (it) {
                        ModelChoiceProblem.ThinkingRefused -> Res.string.model_choice_problem_thinking
                        ModelChoiceProblem.ModelNotOnPage -> Res.string.model_choice_problem_model_page
                        ModelChoiceProblem.ThinkingNotOnPage -> Res.string.model_choice_problem_thinking_page
                    },
                ),
                style = deviceDim,
            )
        }
        if (open) ModelChoiceBody(sourceId, kind, choice, usual, usualLabel, note, list)
    }
}

@Composable
private fun ModelChoiceBody(
    sourceId: String, kind: ModelChoiceKind, choice: ModelChoice, usual: String?, usualLabel: String, note: String?,
    list: (suspend () -> List<ListedModel>)?,
) {
    var listed by remember(sourceId) { mutableStateOf<List<ListedModel>?>(null) }
    var failure by remember(sourceId) { mutableStateOf<String?>(null) }
    LaunchedEffect(sourceId, list != null) {
        if (list == null) return@LaunchedEffect
        try {
            listed = list()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            failure = ControlRedaction.scrub(failed.message ?: failed::class.simpleName.orEmpty()).take(240).trimEnd('.') + "."
        }
    }
    Column(Modifier.fillMaxWidth().padding(start = 26.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        note?.let { Text(it, style = deviceDim) }
        if (kind == ModelChoiceKind.Web) Text(stringResource(Res.string.model_choice_web_note), style = deviceDim)
        ChoiceRow(usualLabel, choice.model == null, { ModelChoices.setModel(sourceId, null) }, tag = "model-usual-$sourceId")
        val models = listed.orEmpty()
        // A model that was typed, or that the list no longer has, is still the one chosen.
        choice.model?.takeIf { chosen -> models.none { it.id == chosen } }?.let { ChoiceRow(it, true, {}, tag = "model-chosen-$sourceId") }
        TypedChoice(
            sourceId, "model", stringResource(if (kind == ModelChoiceKind.Web) Res.string.model_choice_field_name else Res.string.model_choice_field_id),
            { ModelChoices.setModel(sourceId, it) },
        ) { typed ->
            when {
                failure != null -> Text(stringResource(Res.string.model_choice_list_failed, failure.orEmpty()), style = deviceDim)
                list != null && listed == null -> Text(stringResource(Res.string.model_choice_listing), style = deviceDim)
                listed?.isEmpty() == true -> Text(stringResource(Res.string.model_choice_list_empty), style = deviceDim)
                models.isNotEmpty() -> {
                    val matching = modelsMatching(models, typed, choice.model)
                    matching.take(MODELS_SHOWN).forEach { model ->
                        val label = if (model.name == model.id) model.id else "${model.name}  ·  ${model.id}"
                        ChoiceRow(label, model.id == choice.model, { ModelChoices.setModel(sourceId, model.id) }, tag = "model-$sourceId-${model.id}")
                    }
                    if (matching.isEmpty()) Text(stringResource(Res.string.model_choice_no_match), style = deviceDim)
                    if (matching.size > MODELS_SHOWN) Text(stringResource(Res.string.model_choice_more, matching.size - MODELS_SHOWN), style = deviceDim)
                }
            }
        }
        if (kind == ModelChoiceKind.Api && choice.model != null) Text(stringResource(Res.string.model_choice_price), style = deviceDim)
        ThinkingRows(sourceId, kind, choice, models.firstOrNull { it.id == (choice.model ?: usual) })
    }
}

@Composable
private fun ThinkingRows(sourceId: String, kind: ModelChoiceKind, choice: ModelChoice, listed: ListedModel?) {
    val offer = thinkingOffer(sourceId, listed)
    // An amount chosen for another model stays in view, so that it can be seen and undone.
    val words = (offer.words + listOfNotNull(choice.thinking)).distinct()
    if (kind != ModelChoiceKind.Web && words.isEmpty()) {
        if (listed?.thinking != null) Text(stringResource(Res.string.model_choice_no_thinking), style = deviceDim)
        return
    }
    HudCaption(stringResource(Res.string.model_choice_thinking), Modifier.padding(top = 8.dp))
    ChoiceRow(stringResource(Res.string.model_choice_usual_thinking), choice.thinking == null, { ModelChoices.setThinking(sourceId, null) }, tag = "thinking-usual-$sourceId")
    words.forEach { word ->
        ChoiceRow(thinkingLabel(word), choice.thinking == word, { ModelChoices.setThinking(sourceId, word) }, tag = "thinking-$sourceId-$word")
    }
    if (kind == ModelChoiceKind.Web) TypedChoice(sourceId, "thinking", stringResource(Res.string.model_choice_field_thinking), { ModelChoices.setThinking(sourceId, it) })
    if (!offer.documented) Text(stringResource(Res.string.model_choice_undocumented), style = deviceDim)
    if (choice.model == null && CliAgentSpecs.byId(sourceId)?.models?.thinkingNeedsModel == true) Text(stringResource(Res.string.model_choice_needs_model), style = deviceDim)
}

/** A field whose text can be used as the choice; [matches] draws what is offered for the text so far. [use] is false for text it could not take. */
@Composable
private fun TypedChoice(sourceId: String, tag: String, label: String, use: (String) -> Boolean, matches: @Composable (typed: String) -> Unit = {}) {
    var typed by remember(sourceId, tag) { mutableStateOf("") }
    var refused by remember(sourceId, tag) { mutableStateOf(false) }
    val submit: () -> Unit = {
        if (typed.isNotBlank()) {
            refused = !use(typed)
            if (!refused) typed = ""
        }
    }
    HudField(typed, { typed = it; refused = false }, label, label, onSend = submit)
    if (typed.isNotBlank()) HudAction(stringResource(Res.string.model_choice_use, typed.trim()), submit, glyph = HudGlyph.Check, tag = "$tag-use-$sourceId")
    if (refused) Text(stringResource(Res.string.model_choice_refused_name), style = deviceDim)
    matches(typed)
}
