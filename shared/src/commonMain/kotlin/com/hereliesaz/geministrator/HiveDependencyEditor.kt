package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.hive_dep_any_outcome
import com.hereliesaz.geministrator.resources.hive_dep_failure_of
import com.hereliesaz.geministrator.resources.hive_edit_already_prerequisite
import com.hereliesaz.geministrator.resources.hive_edit_save_failed
import com.hereliesaz.geministrator.resources.hive_edit_strand_locked
import com.hereliesaz.geministrator.resources.hive_dep_editing_copy
import com.hereliesaz.geministrator.resources.hive_dep_pick_which_step_should_wait
import com.hereliesaz.geministrator.resources.hive_dep_add_strand
import com.hereliesaz.geministrator.resources.hive_dep_no_prerequisites
import com.hereliesaz.geministrator.resources.hive_dep_add_prerequisite
import com.hereliesaz.geministrator.resources.hive_dep_pick
import com.hereliesaz.geministrator.resources.hive_dep_waits
import com.hereliesaz.geministrator.resources.hive_dep_back
import com.hereliesaz.geministrator.resources.hive_dep_waits_for
import com.hereliesaz.geministrator.resources.hive_dep_remove
import com.hereliesaz.geministrator.resources.hive_dep_kept
import com.hereliesaz.geministrator.resources.hive_dep_list_hide
import com.hereliesaz.geministrator.resources.hive_dep_list_show
import com.hereliesaz.geministrator.resources.hive_dep_new_name
import com.hereliesaz.geministrator.resources.hive_dep_saving
import com.hereliesaz.geministrator.resources.hive_dep_save
import com.hereliesaz.geministrator.resources.hive_dep_cancel
import com.hereliesaz.geministrator.resources.hive_dep_undo
import com.hereliesaz.geministrator.resources.hive_edit_add_step
import com.hereliesaz.geministrator.resources.hive_edit_adding_hide
import com.hereliesaz.geministrator.resources.hive_edit_card_copied
import com.hereliesaz.geministrator.resources.hive_edit_card_refused
import com.hereliesaz.geministrator.resources.hive_edit_copy_card
import com.hereliesaz.geministrator.resources.hive_edit_duplicate
import com.hereliesaz.geministrator.resources.hive_edit_new_step_hint
import com.hereliesaz.geministrator.resources.hive_edit_remove_step
import com.hereliesaz.geministrator.resources.hive_edit_rename
import com.hereliesaz.geministrator.resources.hive_edit_rename_hint
import com.hereliesaz.geministrator.resources.Res
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationship
import com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationshipKind
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.workflow.humanReadable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class HiveEditorSeed(val definition: WorkflowDefinition, val roles: List<RoleDefinition>)

internal class HiveEditorActions(
    val load: suspend (String) -> HiveEditorSeed?,
    val save: suspend (WorkflowDefinition, String) -> Unit,
)

/** Show direct editable edges, not the live projection's transitive/approval-shortcut tethers. */
internal fun draftStrands(definition: WorkflowDefinition, visible: Set<String>): List<H2g2TerrariumRelationship> =
    definition.tasks.filter { it.id.value in visible }.flatMap { task ->
        task.dependsOn.filter { it.value in visible }.map { prerequisite ->
            H2g2TerrariumRelationship(
                from = prerequisite.value, to = task.id.value,
                kind = H2g2TerrariumRelationshipKind.Dependency, active = false,
            )
        }
    }

@Composable
internal fun HiveDependencyEditor(
    seed: HiveEditorSeed,
    actions: HiveEditorActions,
    onCancel: () -> Unit,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val draft = remember(seed) { HiveDependencyDraft(seed.definition) }
    val definition = draft.definition
    // These follow the draft, so a renamed, added, duplicated or removed step is what the panel and the picture show.
    val eligible = remember(definition) { definition.tasks.filter { it.effectiveExecutor().isTerrariumCreature() } }
    val tasks = remember(definition) { definition.tasks.associateBy { it.id } }
    val duplicateNames = remember(definition) { definition.tasks.groupingBy { it.name }.eachCount() }
    fun name(id: TaskDefinitionId): String = tasks[id]?.let {
        if ((duplicateNames[it.name] ?: 0) > 1) "${it.name} (${id.value})" else it.name
    } ?: id.value

    var selected by remember(seed) { mutableStateOf<TaskDefinitionId?>(null) }
    var picking by remember(seed) { mutableStateOf(false) }
    var pending by remember(seed) { mutableStateOf<TaskDefinitionId?>(null) }
    var strandPicked by remember(seed) { mutableStateOf<TaskDefinitionId?>(null) }
    var listOpen by remember(seed) { mutableStateOf(false) }
    var name by remember(seed) { mutableStateOf("${seed.definition.name} copy") }
    var feedback by remember(seed) { mutableStateOf<HiveFeedback?>(null) }
    var saving by remember(seed) { mutableStateOf(false) }
    var renderFailed by remember(seed) { mutableStateOf(false) }
    var newName by remember(seed) { mutableStateOf("") }
    var renaming by remember(seed) { mutableStateOf("") }
    var adding by remember(seed) { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val cardCopied = stringResource(Res.string.hive_edit_card_copied)
    val cardTooBig = stringResource(Res.string.hive_edit_card_refused)
    val scope = rememberLoggedScope()
    val downstream = definition.tasks.firstOrNull { it.id == selected }
    // One structural edit of the copy ([HiveStructureEdits]): refused ones say why and change nothing.
    fun editCopy(change: (WorkflowDefinition) -> HiveEdit, afterwards: () -> Unit = {}) {
        if (saving) return
        when (val result = draft.edit(change)) {
            is HiveEdit.Valid -> { feedback = null; afterwards() }
            is HiveEdit.Refused -> feedback = HiveFeedback(result.reason, result.args)
        }
    }

    fun pick(id: TaskDefinitionId) {
        if (saving || eligible.none { it.id == id }) return
        feedback = null
        if (picking) {
            val target = selected ?: return
            pending = when (val test = draft.preview(target, id, add = true)) {
                is HiveStrandChange.Valid -> id
                is HiveStrandChange.Invalid -> { feedback = HiveFeedback(null, raw = test.error.humanReadable()); null }
                HiveStrandChange.Unavailable -> { feedback = HiveFeedback(Res.string.hive_edit_already_prerequisite); null }
            }
        } else {
            selected = id
            strandPicked = null
            pending = null
            listOpen = false
        }
    }

    fun change(target: TaskDefinitionId, prerequisite: TaskDefinitionId, add: Boolean) {
        feedback = when (val result = draft.apply(target, prerequisite, add)) {
            is HiveStrandChange.Valid -> null
            is HiveStrandChange.Invalid -> HiveFeedback(null, raw = result.error.humanReadable())
            HiveStrandChange.Unavailable -> HiveFeedback(Res.string.hive_edit_strand_locked)
        }
        strandPicked = null
        pending = null
        picking = false
        listOpen = false
    }

    val preview = remember(definition, selected, pending) {
        val from = pending
        val to = selected
        if (from != null && to != null) (draft.preview(to, from, add = true) as? HiveStrandChange.Valid)?.definition ?: definition
        else definition
    }
    // Renderer-only input. No runtime ever sees this record, and authoring mode disables memory
    // reads, spatial persistence and live HUD actions in SpatialHiveField.
    val display = remember(seed) {
        WorkflowRun(
            id = WorkflowRunId("draft:${seed.definition.id.value}"),
            projectId = ProjectId("draft"), workflowDefinitionId = seed.definition.id, objective = "",
            status = WorkflowRunStatus.Created, taskRuns = emptyMap(), createdAtEpochMillis = 0, updatedAtEpochMillis = 0,
        )
    }
    val projection = remember(definition, display) { projectWorkflowTerrarium(definition, display, seed.roles) }
    val visible = remember(projection) { projection.subjects.mapTo(mutableSetOf()) { it.node.id } }
    val strands = remember(preview, visible) { draftStrands(preview, visible) }
    val tissue = remember { TissueScene(emptyList(), emptyMap(), null) }

    // System Back steps out one level: of picking a prerequisite first, then of the editor. It never leaves the app from here.
    PlatformBackHandler(enabled = true) {
        when (hiveEditorBack(picking, saving)) {
            HiveEditorBack.Stay -> Unit
            HiveEditorBack.LeavePicking -> { picking = false; pending = null; listOpen = false; feedback = null }
            HiveEditorBack.Cancel -> onCancel()
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        if (spatialHiveSupported && !renderFailed) {
            SpatialHiveField(
                projection, strands, tissue, display, selected?.value,
                onAgent = { pick(TaskDefinitionId(it)) },
                onEmpty = { if (!picking && !saving) { selected = null; strandPicked = null } },
                onFailure = { renderFailed = true },
                onNativeCoreUnavailable = { renderFailed = true },
                editingCopy = true,
                previewStrand = pending?.let { from -> selected?.let { to -> from.value to to.value } },
                onStrand = if (picking || saving) null else { from: String ->
                    strandPicked = TaskDefinitionId(from); feedback = null
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        val seeList = listOpen || renderFailed || !spatialHiveSupported
        val wide = maxWidth >= 840.dp
        HudCard(Modifier.align(if (wide) Alignment.BottomEnd else Alignment.BottomCenter).safeDrawingPadding().imePadding()
            .padding(horizontal = 12.dp, vertical = 10.dp).widthIn(max = if (wide) DialogWidths.DependencyWide else DialogWidths.DependencyNarrow)) {
            Column(Modifier.heightIn(max = maxHeight * 0.53f).scrollWithArrows()) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    HudBackButton(onCancel, tag = "hive-edit-back")
                    HudCaption(stringResource(Res.string.hive_dep_editing_copy))
                }
                if (downstream == null) {
                    Text(stringResource(Res.string.hive_dep_pick_which_step_should_wait), color = HudInk)
                } else if (picking) {
                    val from = pending
                    if (from == null) Text(stringResource(Res.string.hive_dep_pick, name(downstream.id)), color = HudInk)
                    else {
                        Text(stringResource(Res.string.hive_dep_waits, name(downstream.id), name(from)), color = HudInk)
                        HudAction(stringResource(Res.string.hive_dep_add_strand), { change(downstream.id, from, add = true) }, enabled = !saving)
                    }
                    HudAction(stringResource(Res.string.hive_dep_back, name(downstream.id)), {
                        picking = false; pending = null; listOpen = false; feedback = null
                    }, enabled = !saving)
                } else {
                    Text(stringResource(Res.string.hive_dep_waits_for, name(downstream.id)), color = HudInk)
                    val condition = downstream.condition
                    val conditionWords = when (condition) {
                        TaskCondition.Always -> null
                        is TaskCondition.OnAnyOutcome -> stringResource(Res.string.hive_dep_any_outcome, name(condition.ofTask))
                        is TaskCondition.OnFailure -> stringResource(Res.string.hive_dep_failure_of, name(condition.ofTask))
                    }
                    if (conditionWords != null) Text(conditionWords, color = HudDim)
                    if (downstream.dependsOn.isEmpty() && conditionWords == null) Text(stringResource(Res.string.hive_dep_no_prerequisites), color = HudDim)
                    for (from in downstream.dependsOn) {
                        if (eligible.any { it.id == from }) {
                            HudAction(name(from), { strandPicked = from; feedback = null }, enabled = !saving,
                                tag = "hive-edit-strand-${from.value}")
                            if (strandPicked == from) {
                                HudAction(stringResource(Res.string.hive_dep_remove, name(from)), { change(downstream.id, from, add = false) },
                                    enabled = !saving, tag = "hive-edit-remove-${from.value}")
                            }
                        } else {
                            Text(stringResource(Res.string.hive_dep_kept, name(from)), color = HudDim)
                        }
                    }
                    HudAction(stringResource(Res.string.hive_dep_add_prerequisite), { picking = true; strandPicked = null; feedback = null }, enabled = !saving, tag = "hive-edit-prerequisite")
                    HudField(renaming, { renaming = it }, stringResource(Res.string.hive_edit_rename_hint), stringResource(Res.string.hive_edit_rename_hint))
                    Row {
                        HudAction(stringResource(Res.string.hive_edit_rename), {
                            editCopy({ HiveStructureEdits.rename(it, downstream.id, renaming, seed.roles) }) { renaming = "" }
                        }, enabled = !saving && renaming.isNotBlank(), tag = "hive-edit-rename")
                        HudAction(stringResource(Res.string.hive_edit_duplicate), {
                            editCopy({ HiveStructureEdits.duplicate(it, downstream.id, seed.roles) })
                        }, enabled = !saving, tag = "hive-edit-duplicate")
                        HudAction(stringResource(Res.string.hive_edit_remove_step), {
                            editCopy({ HiveStructureEdits.remove(it, downstream.id, seed.roles) }) { selected = null; strandPicked = null }
                        }, enabled = !saving, tag = "hive-edit-remove-step")
                    }
                }
                HudAction(stringResource(if (adding) Res.string.hive_edit_adding_hide else Res.string.hive_edit_add_step), { adding = !adding }, enabled = !saving, tag = "hive-edit-add-step")
                if (adding) {
                    HudField(newName, { newName = it }, stringResource(Res.string.hive_edit_new_step_hint), stringResource(Res.string.hive_edit_new_step_hint))
                    // Only roles that run as an agent: scripts, deployments and repository work are made in the app, as over the control API.
                    for (role in seed.roles.filter { it.enabled && it.executionSource == com.hereliesaz.geministrator.domain.RoleExecutionSource.Agent }) {
                        HudAction(role.name, {
                            editCopy({ HiveStructureEdits.add(it, role, newName.ifBlank { role.name }, setOfNotNull(selected), seed.roles) }) { newName = ""; adding = false }
                        }, enabled = !saving, tag = "hive-edit-add-${role.id.value}")
                    }
                }
                HudAction(stringResource(Res.string.hive_edit_copy_card), {
                    when (val card = com.hereliesaz.geministrator.a2a.A2aHiveCard.export(definition, seed.roles)) {
                        is com.hereliesaz.geministrator.a2a.HiveCardExport.Ready -> {
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(card.text)); feedback = HiveFeedback(null, raw = cardCopied)
                        }
                        is com.hereliesaz.geministrator.a2a.HiveCardExport.Refused -> feedback = HiveFeedback(null, raw = cardTooBig)
                    }
                }, enabled = !saving, tag = "hive-edit-copy-card")
                if (spatialHiveSupported && !renderFailed) {
                    HudAction(stringResource(if (listOpen) Res.string.hive_dep_list_hide else Res.string.hive_dep_list_show), { listOpen = !listOpen }, enabled = !saving)
                }
                if (seeList) {
                    for (task in eligible) {
                        if (!picking || (task.id != selected && task.id !in downstream?.dependsOn.orEmpty())) {
                            HudAction(name(task.id), { pick(task.id) }, enabled = !saving, tag = "hive-edit-pick-${task.id.value}")
                        }
                    }
                }
                feedback?.let { Text(it.text(), color = HudInk, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                HudField(name, { if (!saving) name = it }, stringResource(Res.string.hive_dep_new_name), stringResource(Res.string.hive_dep_new_name))
                Row {
                    HudAction(stringResource(Res.string.hive_dep_cancel), onCancel, enabled = !saving)
                    HudAction(stringResource(Res.string.hive_dep_undo), { draft.undo(); strandPicked = null; pending = null; picking = false; feedback = null }, enabled = !saving && draft.canUndo)
                }
                HudAction(stringResource(if (saving) Res.string.hive_dep_saving else Res.string.hive_dep_save), {
                    if (!saving) {
                        saving = true
                        feedback = null
                        scope.launch {
                            try {
                                actions.save(definition, name.trim())
                                onSaved()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                feedback = HiveFeedback(Res.string.hive_edit_save_failed)
                            } finally {
                                saving = false
                            }
                        }
                    }
                }, enabled = !saving && definition != seed.definition && name.isNotBlank() && !picking, tag = "hive-edit-save")
            }
        }
    }
}

/** What system Back does in the editor. */
internal enum class HiveEditorBack { Stay, LeavePicking, Cancel }

/** Back waits while the copy is being saved; otherwise it leaves picking a prerequisite, and only then the editor. */
internal fun hiveEditorBack(picking: Boolean, saving: Boolean): HiveEditorBack = when {
    saving -> HiveEditorBack.Stay
    picking -> HiveEditorBack.LeavePicking
    else -> HiveEditorBack.Cancel
}

/** What the editor says under its controls: a string resource with its arguments, or words that arrive already made (an error from the graph check). */
private class HiveFeedback(val res: org.jetbrains.compose.resources.StringResource?, val args: List<Any> = emptyList(), val raw: String = "")

@Composable
private fun HiveFeedback.text(): String = if (res != null) stringResource(res, *args.toTypedArray()) else raw
