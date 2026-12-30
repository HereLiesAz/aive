package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.confirm_remove_model
import com.hereliesaz.geministrator.resources.memstage_sectioner
import com.hereliesaz.geministrator.resources.memstage_salience
import com.hereliesaz.geministrator.resources.memstage_nouns
import com.hereliesaz.geministrator.resources.memstage_verbs
import com.hereliesaz.geministrator.resources.memstage_phrases
import com.hereliesaz.geministrator.resources.memstage_summaries
import com.hereliesaz.geministrator.resources.memstage_categories
import com.hereliesaz.geministrator.resources.memstage_links
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.memory.MemoryAttentionChoice
import com.hereliesaz.geministrator.memory.MemoryEngineKind
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettings
import com.hereliesaz.geministrator.memory.MemoryMicroAgentRole
import com.hereliesaz.geministrator.memory.MemoryModelRow
import com.hereliesaz.geministrator.memory.MemoryModelState
import com.hereliesaz.geministrator.memory.MemoryPolicyField
import com.hereliesaz.geministrator.memory.MemoryStageEngine
import com.hereliesaz.geministrator.memory.RunningAttention
import com.hereliesaz.geministrator.memory.StageNote
import com.hereliesaz.geministrator.memory.afterModelChange
import com.hereliesaz.geministrator.memory.configurableStages
import com.hereliesaz.geministrator.memory.memoryModelRows
import com.hereliesaz.geministrator.memory.offeredEngines
import com.hereliesaz.geministrator.memory.stageNote
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.memmodel_attention_agents
import com.hereliesaz.geministrator.resources.memmodel_attention_agents_none
import com.hereliesaz.geministrator.resources.memmodel_attention_even
import com.hereliesaz.geministrator.resources.memmodel_attention_held
import com.hereliesaz.geministrator.resources.memmodel_attention_high
import com.hereliesaz.geministrator.resources.memmodel_attention_hold
import com.hereliesaz.geministrator.resources.memmodel_attention_lead
import com.hereliesaz.geministrator.resources.memmodel_attention_low
import com.hereliesaz.geministrator.resources.memmodel_attention_now
import com.hereliesaz.geministrator.resources.memmodel_attention_title
import com.hereliesaz.geministrator.resources.memmodel_embedder_missing
import com.hereliesaz.geministrator.resources.memmodel_embedder_off
import com.hereliesaz.geministrator.resources.memmodel_embedder_on
import com.hereliesaz.geministrator.resources.memmodel_engine_hosted
import com.hereliesaz.geministrator.resources.memmodel_engine_local
import com.hereliesaz.geministrator.resources.memmodel_engine_programmatic
import com.hereliesaz.geministrator.resources.memmodel_engines_lead
import com.hereliesaz.geministrator.resources.memmodel_engines_title
import com.hereliesaz.geministrator.resources.memmodel_failed
import com.hereliesaz.geministrator.resources.memmodel_fell_back
import com.hereliesaz.geministrator.resources.memmodel_install
import com.hereliesaz.geministrator.resources.memmodel_less
import com.hereliesaz.geministrator.resources.memmodel_models_lead
import com.hereliesaz.geministrator.resources.memmodel_models_none
import com.hereliesaz.geministrator.resources.memmodel_models_title
import com.hereliesaz.geministrator.resources.memmodel_more
import com.hereliesaz.geministrator.resources.memmodel_policy_attempts
import com.hereliesaz.geministrator.resources.memmodel_policy_lead
import com.hereliesaz.geministrator.resources.memmodel_policy_packet_chars
import com.hereliesaz.geministrator.resources.memmodel_policy_packet_items
import com.hereliesaz.geministrator.resources.memmodel_policy_similarity
import com.hereliesaz.geministrator.resources.memmodel_policy_title
import com.hereliesaz.geministrator.resources.memmodel_remove
import com.hereliesaz.geministrator.resources.memmodel_row
import com.hereliesaz.geministrator.resources.memmodel_stage_now
import com.hereliesaz.geministrator.resources.memmodel_stage_running
import com.hereliesaz.geministrator.resources.memmodel_state_installed
import com.hereliesaz.geministrator.resources.memmodel_state_installing
import com.hereliesaz.geministrator.resources.memmodel_state_not_installed
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/*
 * The Memory place > on-device models, the engine of each stage, the consolidation settings, the default attention level and raw history
 * per neighborhood (docs/Memory-layer.md "Engines", docs/architecture/VECTOR_STORES.md "Embedders"). The rules are in memory/MemoryModelsLogic.kt.
 * Only what this platform can do is offered: with no model manager (the web) there is no model list and no on-device engine.
 */

/** One line of feedback, kept as a resource and its arguments so it is worded when drawn. */
private class Told(val res: StringResource, val args: List<Any> = emptyList())

/** The Memory place > Models: the on-device models and whether each is installed. The page's own header names it. */
@Composable
internal fun MemoryModelsList(controller: MemoryLayerController) {
    val scope = rememberLoggedScope()
    val manager = controller.localModels
    val statuses by (manager?.models ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
    val rows = memoryModelRows(statuses)
    var told by remember { mutableStateOf<Pair<String, Told>?>(null) }
    // The dialog's frame carries the glass (DialogFrame); the page has no background of its own.
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.memmodel_models_lead), style = deviceDim)
        if (manager == null) {
            Text(stringResource(Res.string.memmodel_models_none), style = deviceDim)
        } else {
            rows.forEach { row ->
                val state = when (row.state) {
                    MemoryModelState.Installed -> stringResource(Res.string.memmodel_state_installed)
                    MemoryModelState.Installing -> stringResource(Res.string.memmodel_state_installing)
                    MemoryModelState.NotInstalled -> stringResource(Res.string.memmodel_state_not_installed)
                }
                // A model that serves a stage is named for the job, not by the file it is downloaded as.
                val stage = MemoryMicroAgentRole.entries.firstOrNull { it.name == row.id }
                val name = stage?.let { stageLabel(it) } ?: row.name
                SectionItem {
                Text(if (stage != null) name else stringResource(Res.string.memmodel_row, row.eyebrow, row.name), style = deviceDim)
                Text(state, style = deviceDim)
                row.error?.let { Text(stringResource(Res.string.memmodel_failed, plainFailureLine(it)), style = deviceDim) }
                if (row.canInstall) {
                    HudAction(stringResource(Res.string.memmodel_install), {
                        told = null
                        scope.launch { told = changeModel(controller, row, install = true)?.let { row.id to it } }
                    }, tag = "memory-model-install-${row.id}")
                }
                if (row.canRemove) {
                    ConfirmAction(stringResource(Res.string.memmodel_remove), stringResource(Res.string.confirm_remove_model, name), "memory-model-remove-${row.id}") {
                        told = null
                        scope.launch { told = changeModel(controller, row, install = false)?.let { row.id to it } }
                    }
                }
                // What the last tap came to, under the model it was about.
                told?.takeIf { it.first == row.id }?.second?.let { Text(stringResource(it.res, *it.args.toTypedArray()), style = deviceDim) }
                }
            }
        }
    }
}

/** The Memory place > Engines: which engine does each stage (plain code, an installed model, or a hosted model). */
@Composable
internal fun MemoryEnginesList(controller: MemoryLayerController, settings: MemoryLayerSettings) {
    val scope = rememberLoggedScope()
    val manager = controller.localModels
    val statuses by (manager?.models ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
    val assembly by controller.engines.collectAsState()
    val embedderInstalled = memoryModelRows(statuses).any { it.isEmbedder && it.state == MemoryModelState.Installed }
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.memmodel_engines_lead), style = deviceDim)
        configurableStages().forEach { role ->
            val chosen = settings.engineFor(role)
            SectionItem {
            val choices = offeredEngines(role, hasLocalModels = manager != null)
            Text(stringResource(Res.string.memmodel_stage_now, stageLabel(role), engineLabel(chosen.kind)), style = deviceDim)
            assembly.resolved[role]?.let { running ->
                if (running != chosen.kind) Text(stringResource(Res.string.memmodel_stage_running, engineLabel(running)), style = deviceDim)
            }
            when (val note = stageNote(role, chosen.kind, assembly, embedderInstalled)) {
                is StageNote.FellBack -> Text(stringResource(Res.string.memmodel_fell_back, note.reason), style = deviceDim)
                StageNote.EmbedderMissing -> Text(stringResource(Res.string.memmodel_embedder_missing), style = deviceDim)
                null -> Unit
            }
            choices.filter { it != chosen.kind }.forEach { kind ->
                HudAction(engineLabel(kind), {
                    scope.launch { controller.updateSettings { it.withEngine(role, MemoryStageEngine(kind)) } }
                }, tag = "memory-engine-${role.name}-${kind.name}")
            }
            }
        }
    }
}

/** The consolidation numbers, a screen of Recall and consolidation. */
@Composable
internal fun MemoryConsolidationControls(controller: MemoryLayerController, settings: MemoryLayerSettings) {
    val scope = rememberLoggedScope()
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.memmodel_policy_lead), style = deviceDim)
        MemoryPolicyField.entries.forEach { field ->
            val value = field.read(settings.policy)
            SectionItem {
            Text(
                when (field) {
                    MemoryPolicyField.Attempts -> stringResource(Res.string.memmodel_policy_attempts, value.toInt())
                    MemoryPolicyField.PacketItems -> stringResource(Res.string.memmodel_policy_packet_items, value.toInt())
                    MemoryPolicyField.PacketChars -> stringResource(Res.string.memmodel_policy_packet_chars, value.toInt())
                    MemoryPolicyField.Similarity -> stringResource(Res.string.memmodel_policy_similarity, kotlin.math.round(value * 100f).toInt())
                },
                style = deviceDim,
            )
            HudAction(stringResource(Res.string.memmodel_less), {
                scope.launch { controller.updateSettings { it.copy(policy = field.nudge(it.policy, -1)) } }
            }, enabled = field.canNudge(settings.policy, -1), tag = "memory-policy-${field.name}-less")
            HudAction(stringResource(Res.string.memmodel_more), {
                scope.launch { controller.updateSettings { it.copy(policy = field.nudge(it.policy, +1)) } }
            }, enabled = field.canNudge(settings.policy, +1), tag = "memory-policy-${field.name}-more")
            }
        }
    }
}

/** The default attention level and the level of each agent at work, a screen of Recall and consolidation. */
@Composable
internal fun MemoryAttentionControls(controller: MemoryLayerController, settings: MemoryLayerSettings) {
    val attention = MemoryAttentionChoice.nearest(settings.attentionLevel)
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.memmodel_attention_lead), style = deviceDim)
        Text(stringResource(Res.string.memmodel_attention_now, attentionLabel(attention)), style = deviceDim)
        MemoryAttentionChoice.entries.filter { it != attention }.forEach { choice ->
            HudAction(attentionLabel(choice), { controller.setDefaultAttentionLevel(choice.level) }, tag = "memory-attention-${choice.name.lowercase()}")
        }
        RunningAttentionControls(controller)
    }
}

/** Each working agent's own level: set for as long as it works, or held back until its work brings it up again. */
@Composable
private fun RunningAttentionControls(controller: MemoryLayerController) {
    val scope = rememberLoggedScope()
    var turned by remember { mutableIntStateOf(0) }
    // A held-back level climbs as its agent uses tokens, so it is read again while the page is open.
    val agents by produceState(emptyList<RunningAttention>(), controller, turned) {
        while (true) {
            value = controller.runningAttention()
            delay(2_000)
        }
    }
    SectionHeader(stringResource(Res.string.memmodel_attention_agents))
    if (agents.isEmpty()) Text(stringResource(Res.string.memmodel_attention_agents_none), style = deviceDim)
    agents.forEach { agent ->
        val normal = MemoryAttentionChoice.nearest(agent.baseline)
        SectionItem {
            Text(
                BuiltInRoles.all.firstOrNull { it.id.value == agent.roleId }?.name ?: agent.roleId ?: agent.taskRunId,
                style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk),
            )
            Text(agent.objective, style = deviceDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (agent.heldBack) stringResource(Res.string.memmodel_attention_held) else stringResource(Res.string.memmodel_attention_now, attentionLabel(normal)), style = deviceDim)
            MemoryAttentionChoice.entries.filter { it != normal }.forEach { choice ->
                HudAction(attentionLabel(choice), {
                    scope.launch { controller.setAttentionLevel(agent.taskRunId, choice.level); turned++ }
                }, tag = "memory-attention-${agent.taskRunId}-${choice.name.lowercase()}")
            }
            if (!agent.heldBack) HudAction(stringResource(Res.string.memmodel_attention_hold), {
                scope.launch { controller.suppressAttention(agent.taskRunId, 0f); turned++ }
            }, tag = "memory-attention-${agent.taskRunId}-hold")
        }
    }
}

/** Installs or removes [row]'s model, then makes the stage it serves follow, so the choice takes effect (the layer is rebuilt). */
private suspend fun changeModel(controller: MemoryLayerController, row: MemoryModelRow, install: Boolean): Told? = withContext(NonCancellable) {
    // Not cancelled with the page: a model left half-way would be installed and unused, or removed and still chosen.
    val manager = controller.localModels ?: return@withContext null
    try {
        if (install) manager.install(row.id) else manager.remove(row.id)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        return@withContext Told(Res.string.memmodel_failed, listOf(plainFailureLineOutsideComposition(failure.message)))
    }
    val status = manager.models.value.firstOrNull { it.id == row.id }
    if (install && (status == null || !status.installed)) {
        return@withContext status?.error?.let { Told(Res.string.memmodel_failed, listOf(plainFailureLineOutsideComposition(it))) }
    }
    controller.updateSettings { it.afterModelChange(row.id, installed = install) }
    if (row.isEmbedder) Told(if (install) Res.string.memmodel_embedder_on else Res.string.memmodel_embedder_off) else null
}

/** A memory stage in plain words. */
@Composable
internal fun stageLabel(role: MemoryMicroAgentRole): String = stringResource(stageLabelResource(role))

internal fun stageLabelResource(role: MemoryMicroAgentRole): StringResource = when (role) {
    MemoryMicroAgentRole.Sectioner -> Res.string.memstage_sectioner
    MemoryMicroAgentRole.SalienceFilter -> Res.string.memstage_salience
    MemoryMicroAgentRole.NounTagger -> Res.string.memstage_nouns
    MemoryMicroAgentRole.VerbTagger -> Res.string.memstage_verbs
    MemoryMicroAgentRole.PhraseSynthesizer -> Res.string.memstage_phrases
    MemoryMicroAgentRole.SummarySynthesizer -> Res.string.memstage_summaries
    MemoryMicroAgentRole.CategoryClassifier -> Res.string.memstage_categories
    MemoryMicroAgentRole.AssociationLinker -> Res.string.memstage_links
}

@Composable
private fun engineLabel(kind: MemoryEngineKind): String = when (kind) {
    MemoryEngineKind.Programmatic -> stringResource(Res.string.memmodel_engine_programmatic)
    MemoryEngineKind.LocalModel -> stringResource(Res.string.memmodel_engine_local)
    MemoryEngineKind.HostedModel -> stringResource(Res.string.memmodel_engine_hosted)
}

@Composable
internal fun attentionLabel(choice: MemoryAttentionChoice): String = when (choice) {
    MemoryAttentionChoice.Low -> stringResource(Res.string.memmodel_attention_low)
    MemoryAttentionChoice.Even -> stringResource(Res.string.memmodel_attention_even)
    MemoryAttentionChoice.High -> stringResource(Res.string.memmodel_attention_high)
}
