package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.memory.MemoryAttentionChoice
import com.hereliesaz.geministrator.memory.MemoryAttentionState
import com.hereliesaz.geministrator.memory.MemoryEngineKind
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettings
import com.hereliesaz.geministrator.memory.MemoryModelRow
import com.hereliesaz.geministrator.memory.MemoryModelState
import com.hereliesaz.geministrator.memory.MemoryPolicyField
import com.hereliesaz.geministrator.memory.MemoryRawRetention
import com.hereliesaz.geministrator.memory.MemoryStageEngine
import com.hereliesaz.geministrator.memory.RawRetentionChoice
import com.hereliesaz.geministrator.memory.StageNote
import com.hereliesaz.geministrator.memory.afterModelChange
import com.hereliesaz.geministrator.memory.configurableStages
import com.hereliesaz.geministrator.memory.memoryModelRows
import com.hereliesaz.geministrator.memory.offeredEngines
import com.hereliesaz.geministrator.memory.stageNote
import com.hereliesaz.geministrator.memory.stageWords
import com.hereliesaz.geministrator.memory.MemoryClerkCatalog
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.memmodel_attention_even
import com.hereliesaz.geministrator.resources.memmodel_attention_high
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
import com.hereliesaz.geministrator.resources.memmodel_hood_confirm
import com.hereliesaz.geministrator.resources.memmodel_hood_days
import com.hereliesaz.geministrator.resources.memmodel_hood_follow
import com.hereliesaz.geministrator.resources.memmodel_hood_follows
import com.hereliesaz.geministrator.resources.memmodel_hood_keep_all
import com.hereliesaz.geministrator.resources.memmodel_hood_lead
import com.hereliesaz.geministrator.resources.memmodel_hood_no
import com.hereliesaz.geministrator.resources.memmodel_hood_none
import com.hereliesaz.geministrator.resources.memmodel_hood_own
import com.hereliesaz.geministrator.resources.memmodel_hood_title
import com.hereliesaz.geministrator.resources.memmodel_hood_year
import com.hereliesaz.geministrator.resources.memmodel_hood_yes
import com.hereliesaz.geministrator.resources.memmodel_install
import com.hereliesaz.geministrator.resources.memmodel_less
import com.hereliesaz.geministrator.resources.memmodel_models_lead
import com.hereliesaz.geministrator.resources.memmodel_models_none
import com.hereliesaz.geministrator.resources.memmodel_models_title
import com.hereliesaz.geministrator.resources.memmodel_more
import com.hereliesaz.geministrator.resources.memmodel_policy_attempts
import com.hereliesaz.geministrator.resources.memmodel_policy_batch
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
import com.hereliesaz.geministrator.resources.memmodel_state_not_released
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/*
 * Settings > Memory > on-device models, the engine of each stage, the consolidation settings, the default attention level and raw history
 * per neighborhood (docs/Memory-layer.md "Engines", docs/architecture/VECTOR_STORES.md "Embedders"). The rules are in memory/MemoryModelsLogic.kt.
 * Only what this platform can do is offered: with no model manager (the web) there is no model list and no on-device engine.
 */

private val modelsTitle: TextStyle
    @Composable get() = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk)

/** One line of feedback, kept as a resource and its arguments so it is worded when drawn. */
private class Told(val res: StringResource, val args: List<Any> = emptyList())

@Composable
internal fun MemoryModelsPanel(controller: MemoryLayerController, settings: MemoryLayerSettings) {
    val scope = rememberLoggedScope()
    val manager = controller.localModels
    val statuses by (manager?.models ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
    val assembly by controller.engines.collectAsState()
    val rows = memoryModelRows(statuses)
    var told by remember { mutableStateOf<Told?>(null) }
    var attention by remember { mutableStateOf(MemoryAttentionChoice.nearest(MemoryAttentionState().baselineLevel)) }
    val embedderInstalled = rows.any { it.isEmbedder && it.state == MemoryModelState.Installed }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Models.
        Text(stringResource(Res.string.memmodel_models_title), style = modelsTitle)
        Text(stringResource(Res.string.memmodel_models_lead), style = deviceDim)
        if (manager == null) {
            Text(stringResource(Res.string.memmodel_models_none), style = deviceDim)
        } else {
            rows.forEach { row ->
                val state = when (row.state) {
                    MemoryModelState.Installed -> stringResource(Res.string.memmodel_state_installed)
                    MemoryModelState.Installing -> stringResource(Res.string.memmodel_state_installing)
                    MemoryModelState.NotInstalled -> stringResource(Res.string.memmodel_state_not_installed)
                    MemoryModelState.NotReleased -> stringResource(Res.string.memmodel_state_not_released)
                }
                Text(stringResource(Res.string.memmodel_row, row.eyebrow, row.name), style = deviceDim)
                Text(state, style = deviceDim)
                row.error?.let { Text(stringResource(Res.string.memmodel_failed, it), style = deviceDim) }
                if (row.canInstall) {
                    HudAction(stringResource(Res.string.memmodel_install), {
                        scope.launch { told = changeModel(controller, row, install = true) }
                    }, tag = "memory-model-install-${row.id}")
                }
                if (row.canRemove) {
                    HudAction(stringResource(Res.string.memmodel_remove), {
                        scope.launch { told = changeModel(controller, row, install = false) }
                    }, tag = "memory-model-remove-${row.id}")
                }
            }
            told?.let { Text(stringResource(it.res, *it.args.toTypedArray()), style = deviceDim) }
        }

        // Engines.
        Text(stringResource(Res.string.memmodel_engines_title), style = modelsTitle)
        Text(stringResource(Res.string.memmodel_engines_lead), style = deviceDim)
        configurableStages().forEach { role ->
            val chosen = settings.engineFor(role)
            val choices = offeredEngines(role, hasLocalModels = manager != null, clerkReleased = MemoryClerkCatalog.released(role) != null)
            Text(stringResource(Res.string.memmodel_stage_now, role.stageWords(), engineLabel(chosen.kind)), style = deviceDim)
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

        // Consolidation policy.
        Text(stringResource(Res.string.memmodel_policy_title), style = modelsTitle)
        Text(stringResource(Res.string.memmodel_policy_lead), style = deviceDim)
        MemoryPolicyField.entries.forEach { field ->
            val value = field.read(settings.policy)
            Text(
                when (field) {
                    MemoryPolicyField.Attempts -> stringResource(Res.string.memmodel_policy_attempts, value.toInt())
                    MemoryPolicyField.PacketItems -> stringResource(Res.string.memmodel_policy_packet_items, value.toInt())
                    MemoryPolicyField.PacketChars -> stringResource(Res.string.memmodel_policy_packet_chars, value.toInt())
                    MemoryPolicyField.SimilarityToCondense -> stringResource(Res.string.memmodel_policy_similarity, (value * 100f).toInt())
                    MemoryPolicyField.BatchSize -> stringResource(Res.string.memmodel_policy_batch, value.toInt())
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

        // Default attention level.
        Text(stringResource(Res.string.memmodel_attention_title), style = modelsTitle)
        Text(stringResource(Res.string.memmodel_attention_lead), style = deviceDim)
        Text(stringResource(Res.string.memmodel_attention_now, attentionLabel(attention)), style = deviceDim)
        MemoryAttentionChoice.entries.filter { it != attention }.forEach { choice ->
            HudAction(attentionLabel(choice), {
                controller.setDefaultAttentionLevel(choice.level)
                attention = choice
            }, tag = "memory-attention-${choice.name.lowercase()}")
        }

        NeighborhoodRetention(controller, settings)
    }
}

/** Installs or removes [row]'s model, then makes the stage it serves follow, so the choice takes effect (the layer is rebuilt). */
private suspend fun changeModel(controller: MemoryLayerController, row: MemoryModelRow, install: Boolean): Told? {
    val manager = controller.localModels ?: return null
    try {
        if (install) manager.install(row.id) else manager.remove(row.id)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        return Told(Res.string.memmodel_failed, listOf(plainFailureLineOutsideComposition(failure.message)))
    }
    val status = manager.models.value.firstOrNull { it.id == row.id }
    if (install && (status == null || !status.installed)) {
        return status?.error?.let { Told(Res.string.memmodel_failed, listOf(it)) }
    }
    controller.updateSettings { it.afterModelChange(row.id, installed = install) }
    return if (row.isEmbedder) Told(if (install) Res.string.memmodel_embedder_on else Res.string.memmodel_embedder_off) else null
}

@Composable
private fun engineLabel(kind: MemoryEngineKind): String = when (kind) {
    MemoryEngineKind.Programmatic -> stringResource(Res.string.memmodel_engine_programmatic)
    MemoryEngineKind.LocalModel -> stringResource(Res.string.memmodel_engine_local)
    MemoryEngineKind.HostedModel -> stringResource(Res.string.memmodel_engine_hosted)
}

@Composable
private fun attentionLabel(choice: MemoryAttentionChoice): String = when (choice) {
    MemoryAttentionChoice.Low -> stringResource(Res.string.memmodel_attention_low)
    MemoryAttentionChoice.Even -> stringResource(Res.string.memmodel_attention_even)
    MemoryAttentionChoice.High -> stringResource(Res.string.memmodel_attention_high)
}

/** Raw history kept for a different time in one neighborhood than in the rest (setProjectRawRetention). */
@Composable
private fun NeighborhoodRetention(controller: MemoryLayerController, settings: MemoryLayerSettings) {
    val scope = rememberLoggedScope()
    val banks by controller.knownBanks.collectAsState()
    val hoods by produceState(emptyList<String>(), banks, settings.rawRetentionByProject) {
        value = (banks.mapNotNull { runCatching { controller.lineage.projectOf(it) }.getOrNull() } + settings.rawRetentionByProject.keys).distinct().sorted()
    }
    var asking by remember { mutableStateOf<Pair<String, RawRetentionChoice>?>(null) }

    Text(stringResource(Res.string.memmodel_hood_title), style = modelsTitle)
    Text(stringResource(Res.string.memmodel_hood_lead), style = deviceDim)
    if (hoods.isEmpty()) Text(stringResource(Res.string.memmodel_hood_none), style = deviceDim)
    hoods.forEach { hood ->
        val own = settings.rawRetentionByProject[hood]
        val chosen = own?.let { RawRetentionChoice.of(it) }
        Text(
            if (own == null) stringResource(Res.string.memmodel_hood_follows, hood)
            else stringResource(Res.string.memmodel_hood_own, hood, retentionLabel(own, chosen)),
            style = deviceDim,
        )
        if (own != null) {
            HudAction(stringResource(Res.string.memmodel_hood_follow), {
                scope.launch { controller.setProjectRawRetention(hood, null) }
            }, tag = "memory-hood-follow-$hood")
        }
        RawRetentionChoice.entries.filter { it != chosen }.forEach { choice ->
            HudAction(retentionChoiceLabel(choice), {
                if (choice == RawRetentionChoice.KeepAll) scope.launch { controller.setProjectRawRetention(hood, MemoryRawRetention.KeepAll) }
                else asking = hood to choice
            }, tag = "memory-hood-${choice.name.lowercase()}-$hood")
        }
    }
    asking?.let { (hood, choice) ->
        Text(stringResource(Res.string.memmodel_hood_confirm, hood, choice.days ?: 0), style = deviceDim)
        HudAction(stringResource(Res.string.memmodel_hood_yes), {
            asking = null
            scope.launch { controller.setProjectRawRetention(hood, choice.toRetention()) }
        }, tag = "memory-hood-yes")
        HudAction(stringResource(Res.string.memmodel_hood_no), { asking = null }, tag = "memory-hood-no")
    }
}

@Composable
private fun retentionChoiceLabel(choice: RawRetentionChoice): String = when (choice) {
    RawRetentionChoice.KeepAll -> stringResource(Res.string.memmodel_hood_keep_all)
    RawRetentionChoice.Days365 -> stringResource(Res.string.memmodel_hood_year)
    else -> stringResource(Res.string.memmodel_hood_days, choice.days ?: 0)
}

@Composable
private fun retentionLabel(retention: MemoryRawRetention, choice: RawRetentionChoice?): String =
    if (choice != null) retentionChoiceLabel(choice) else retention.describe()
