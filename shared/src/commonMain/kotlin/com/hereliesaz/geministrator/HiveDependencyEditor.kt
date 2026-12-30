package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.idTail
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
import com.hereliesaz.geministrator.resources.hive_dep_waits_for
import com.hereliesaz.geministrator.resources.hive_dep_remove
import com.hereliesaz.geministrator.resources.hive_dep_kept
import com.hereliesaz.geministrator.resources.hive_dep_new_name
import com.hereliesaz.geministrator.resources.hive_dep_saving
import com.hereliesaz.geministrator.resources.hive_dep_save
import com.hereliesaz.geministrator.resources.hive_dep_undo
import com.hereliesaz.geministrator.resources.hive_edit_add_step
import com.hereliesaz.geministrator.resources.hive_edit_card_copied
import com.hereliesaz.geministrator.resources.hive_edit_card_refused
import com.hereliesaz.geministrator.resources.hive_edit_copy_card
import com.hereliesaz.geministrator.resources.hive_edit_duplicate
import com.hereliesaz.geministrator.resources.hive_edit_new_step_hint
import com.hereliesaz.geministrator.resources.hive_edit_remove_step
import com.hereliesaz.geministrator.resources.hive_edit_rename
import com.hereliesaz.geministrator.resources.hive_edit_rename_hint
import com.hereliesaz.geministrator.resources.hive_edit_choose_step
import com.hereliesaz.geministrator.resources.hive_edit_keep_title
import com.hereliesaz.geministrator.resources.hive_edit_keep_lead
import com.hereliesaz.geministrator.resources.hive_edit_discard_title
import com.hereliesaz.geministrator.resources.hive_edit_discard_text
import com.hereliesaz.geministrator.resources.hive_edit_discard
import com.hereliesaz.geministrator.resources.hive_edit_selected_step
import com.hereliesaz.geministrator.resources.hive_edit_add_after
import com.hereliesaz.geministrator.resources.hive_edit_add_unattached
import com.hereliesaz.geministrator.resources.hive_edit_no_roles
import com.hereliesaz.geministrator.resources.hive_edit_several
import com.hereliesaz.geministrator.resources.hive_edit_several_lead
import com.hereliesaz.geministrator.resources.hive_edit_compose
import com.hereliesaz.geministrator.resources.hive_edit_compose_lead
import com.hereliesaz.geministrator.resources.hive_edit_compose_failed
import com.hereliesaz.geministrator.resources.hive_edit_give
import com.hereliesaz.geministrator.resources.hive_edit_open
import com.hereliesaz.geministrator.resources.hive_edit_open_missing
import com.hereliesaz.geministrator.resources.hive_edit_rehearse
import com.hereliesaz.geministrator.resources.hive_edit_rehearse_lead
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.hereliesaz.geministrator.azphalt.WorkflowCompositionComponent
import com.hereliesaz.geministrator.distributed.isSplittable
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.domain.keeperName
import com.hereliesaz.geministrator.workflow.humanReadable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.hereliesaz.geministrator.resources.hive_edit_job
import com.hereliesaz.geministrator.resources.hive_edit_role
import com.hereliesaz.geministrator.resources.hive_edit_objective
import com.hereliesaz.geministrator.resources.hive_edit_objective_hint
import com.hereliesaz.geministrator.resources.hive_edit_criteria
import com.hereliesaz.geministrator.resources.hive_edit_criteria_hint
import com.hereliesaz.geministrator.resources.hive_edit_job_apply
import com.hereliesaz.geministrator.resources.hive_edit_share_card
import com.hereliesaz.geministrator.resources.hive_edit_share_failed

internal data class HiveEditorSeed(
    val definition: WorkflowDefinition,
    val roles: List<RoleDefinition>,
    /** What a creature's card asked for, done as the copy opens; null opens the copy on its rows. */
    val start: HiveEditorStart? = null,
)

/** What a creature's own card can ask of a copy of its hive. The hive that is running is never reshaped. */
internal enum class HiveVerb { Connect, Bud, Release, Open }

internal data class HiveEditorStart(val step: TaskDefinitionId, val verb: HiveVerb)

internal class HiveEditorActions(
    val load: suspend (String) -> HiveEditorSeed?,
    val save: suspend (WorkflowDefinition, String) -> Unit,
    /** Composing a copy from other hives, and looking into the hives inside it; null where there are none to read. */
    val library: HiveLibrary? = null,
    /** Every role the keeper has, for a copy opened from a creature's card; the run itself knows only its own. */
    val roles: suspend () -> List<RoleDefinition> = { emptyList() },
)

/** How long each beat of a rehearsal is shown. */
private const val REHEARSAL_BEAT_MILLIS = 1_100L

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
    // Whether the hive is drawn behind the panel. A test of the panel alone says no: the field's frame loop never goes idle.
    world: Boolean = spatialHiveSupported,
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
    var screen by remember(seed) { mutableStateOf(HiveEditorScreen.Root) }
    var pending by remember(seed) { mutableStateOf<TaskDefinitionId?>(null) }
    var strandPicked by remember(seed) { mutableStateOf<TaskDefinitionId?>(null) }
    var name by remember(seed) { mutableStateOf("${seed.definition.name} copy") }
    var feedback by remember(seed) { mutableStateOf<HiveFeedback?>(null) }
    var saving by remember(seed) { mutableStateOf(false) }
    var renderFailed by remember(seed) { mutableStateOf(false) }
    var newName by remember(seed) { mutableStateOf("") }
    var renaming by remember(seed) { mutableStateOf("") }
    // The hives inside this copy that are only here so far: folded from its steps, or put in from the app's own.
    val made = remember(seed) { mutableMapOf<WorkflowDefinitionId, WorkflowDefinition>() }
    var components by remember(seed) { mutableStateOf<List<WorkflowCompositionComponent>?>(null) }
    var opened by remember(seed) { mutableStateOf<List<WorkflowDefinition>>(emptyList()) }
    var frames by remember(seed) { mutableStateOf<List<WorkflowRun>>(emptyList()) }
    var frameAt by remember(seed) { mutableStateOf(0) }
    var rehearsals by remember(seed) { mutableStateOf(0) }
    val library = actions.library
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val share = LocalShareText.current
    val cardCopied = stringResource(Res.string.hive_edit_card_copied)
    val cardTooBig = stringResource(Res.string.hive_edit_card_refused)
    val scope = rememberLoggedScope()
    val downstream = definition.tasks.firstOrNull { it.id == selected }
    // A step's screens need a step: an Undo that takes it away leaves the rows showing.
    val shown = if (downstream == null && screen.ofStep) HiveEditorScreen.Root else screen
    val picking = shown == HiveEditorScreen.Prerequisite
    // Renderer-only input. No runtime ever sees this record, and authoring mode disables memory
    // reads, spatial persistence and live HUD actions in SpatialHiveField.
    val display = remember(seed) {
        WorkflowRun(
            id = WorkflowRunId("draft:${seed.definition.id.value}"),
            projectId = ProjectId("draft"), workflowDefinitionId = seed.definition.id, objective = "",
            status = WorkflowRunStatus.Created, taskRuns = emptyMap(), createdAtEpochMillis = 0, updatedAtEpochMillis = 0,
        )
    }
    fun go(to: HiveEditorScreen) {
        screen = to
        pending = null
        strandPicked = null
        feedback = null
        if (to != HiveEditorScreen.Inside) opened = emptyList()
    }
    // One structural edit of the copy ([HiveStructureEdits]): refused ones say why and change nothing.
    fun editCopy(change: (WorkflowDefinition) -> HiveEdit, afterwards: () -> Unit = {}) {
        if (saving) return
        when (val result = draft.edit(change)) {
            is HiveEdit.Valid -> { feedback = null; afterwards() }
            is HiveEdit.Refused -> feedback = HiveFeedback(result.reason, result.args)
        }
    }

    // Looks into the hive a step runs inside itself, from the copy or from a hive already opened.
    fun lookInto(step: TaskDefinition) {
        val id = step.nestedHive() ?: return
        scope.launch {
            val hive = try {
                made[id] ?: library?.find?.invoke(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                appLog("HiveEditor", "Reading a nested hive failed: ${failure.message}")
                null
            }
            if (hive == null) {
                feedback = HiveFeedback(Res.string.hive_edit_open_missing)
            } else {
                val path = opened + hive
                go(HiveEditorScreen.Inside)
                opened = path
            }
        }
    }

    // Puts [hive] into the copy, and keeps it for the save: the app's own hives are not among those this device has stored.
    fun compose(hive: WorkflowDefinition, change: (WorkflowDefinition) -> HiveEdit) {
        editCopy(change) {
            made[hive.id] = hive
            go(HiveEditorScreen.Root)
        }
    }

    fun rehearse() {
        frames = rehearsalFrames(definition, display)
        frameAt = 0
        rehearsals += 1
    }

    fun pick(id: TaskDefinitionId) {
        if (saving || eligible.none { it.id == id }) return
        feedback = null
        // Read from the state at the time of the tap, never from what was composed.
        if (screen == HiveEditorScreen.Prerequisite) {
            val target = selected ?: return
            pending = when (val test = draft.preview(target, id, add = true)) {
                is HiveStrandChange.Valid -> id
                is HiveStrandChange.Invalid -> { feedback = HiveFeedback(null, raw = test.error.humanReadable()); null }
                HiveStrandChange.Unavailable -> { feedback = HiveFeedback(Res.string.hive_edit_already_prerequisite); null }
            }
        } else {
            selected = id
            go(HiveEditorScreen.Step)
        }
    }

    fun change(target: TaskDefinitionId, prerequisite: TaskDefinitionId, add: Boolean) {
        val result = draft.apply(target, prerequisite, add)
        go(HiveEditorScreen.Step)
        feedback = when (result) {
            is HiveStrandChange.Valid -> null
            is HiveStrandChange.Invalid -> HiveFeedback(null, raw = result.error.humanReadable())
            HiveStrandChange.Unavailable -> HiveFeedback(Res.string.hive_edit_strand_locked)
        }
    }

    val preview = remember(definition, selected, pending) {
        val from = pending
        val to = selected
        if (from != null && to != null) (draft.preview(to, from, add = true) as? HiveStrandChange.Valid)?.definition ?: definition
        else definition
    }
    // The world shows the copy, or the hive opened inside it, or the beat of the rehearsal.
    val inside = if (shown == HiveEditorScreen.Inside) opened.lastOrNull() else null
    val acting = if (shown == HiveEditorScreen.Rehearse) frames.getOrNull(frameAt) else null
    val played = acting ?: if (inside == null) display else remember(inside, display) {
        display.copy(id = WorkflowRunId("draft:${inside.id.value}"), workflowDefinitionId = inside.id)
    }
    val pictured = inside ?: definition
    val projection = remember(pictured, played) { projectWorkflowTerrarium(pictured, played, seed.roles) }
    val visible = remember(projection) { projection.subjects.mapTo(mutableSetOf()) { it.node.id } }
    val strands = remember(preview, inside, visible) { draftStrands(inside ?: preview, visible) }
    val tissue = remember { TissueScene(emptyList(), emptyMap(), null) }

    LaunchedEffect(rehearsals) {
        while (frameAt < frames.lastIndex) {
            delay(REHEARSAL_BEAT_MILLIS)
            frameAt += 1
        }
    }
    // What a creature's card asked for: the copy opens with it done, or saying why it cannot be.
    LaunchedEffect(seed) {
        val start = seed.start ?: return@LaunchedEffect
        if (eligible.none { it.id == start.step }) return@LaunchedEffect
        selected = start.step
        when (start.verb) {
            HiveVerb.Connect -> go(HiveEditorScreen.Prerequisite)
            HiveVerb.Open -> {
                go(HiveEditorScreen.Step)
                eligible.firstOrNull { it.id == start.step }?.let { lookInto(it) }
            }
            HiveVerb.Bud -> {
                go(HiveEditorScreen.Step)
                editCopy({ HiveCompositions.bud(it, start.step, seed.roles) }) { selected = draft.definition.tasks.last().id }
            }
            HiveVerb.Release -> {
                go(HiveEditorScreen.Step)
                editCopy({ HiveCompositions.takeOut(it, setOf(start.step), seed.roles) }) { selected = null; go(HiveEditorScreen.Root) }
            }
        }
    }
    LaunchedEffect(shown == HiveEditorScreen.Compose || shown == HiveEditorScreen.Give, library) {
        if (components != null || library == null || (shown != HiveEditorScreen.Compose && shown != HiveEditorScreen.Give)) return@LaunchedEffect
        try {
            components = library.components()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            appLog("HiveEditor", "Reading the hives to compose from failed: ${failure.message}")
            go(HiveEditorScreen.Root)
            feedback = HiveFeedback(Res.string.hive_edit_compose_failed)
        }
    }

    // The one way back, for the header's arrow and system Back alike: one level up, and from the rows out of the editor, asking first where
    // the copy was changed.
    fun back() {
        when (hiveEditorBack(shown, saving, changed = definition != seed.definition)) {
            HiveEditorBack.Stay -> Unit
            HiveEditorBack.Up -> {
                if (shown == HiveEditorScreen.Inside && opened.size > 1) {
                    opened = opened.dropLast(1)
                } else {
                    go(if (shown.ofStep && shown != HiveEditorScreen.Step) HiveEditorScreen.Step else HiveEditorScreen.Root)
                }
            }
            HiveEditorBack.Confirm -> go(HiveEditorScreen.Discard)
            HiveEditorBack.Cancel -> onCancel()
        }
    }
    PlatformBackHandler(enabled = true) { back() }

    BoxWithConstraints(modifier.fillMaxSize()) {
        if (world && !renderFailed) {
            SpatialHiveField(
                projection, strands, tissue, played, selected?.value.takeIf { inside == null && acting == null },
                onAgent = { id ->
                    when {
                        acting != null -> Unit
                        inside != null -> inside.tasks.firstOrNull { it.id.value == id }?.let { lookInto(it) }
                        else -> pick(TaskDefinitionId(id))
                    }
                },
                onEmpty = { if (screen != HiveEditorScreen.Prerequisite && inside == null && acting == null && !saving) { selected = null; strandPicked = null; if (screen == HiveEditorScreen.Step) screen = HiveEditorScreen.Root } },
                onFailure = { renderFailed = true },
                onNativeCoreUnavailable = { renderFailed = true },
                editingCopy = true,
                previewStrand = pending?.let { from -> selected?.let { to -> from.value to to.value } },
                onStrand = if (picking || saving || inside != null || acting != null) null else { from: String ->
                    if (selected != null) screen = HiveEditorScreen.Step
                    strandPicked = TaskDefinitionId(from); feedback = null
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        val wide = maxWidth >= 840.dp
        val title = when (shown) {
            HiveEditorScreen.Root -> stringResource(Res.string.hive_dep_editing_copy)
            HiveEditorScreen.Steps -> stringResource(Res.string.hive_edit_choose_step)
            HiveEditorScreen.Step -> downstream?.let { name(it.id) }.orEmpty()
            HiveEditorScreen.Prerequisite -> stringResource(Res.string.hive_dep_add_prerequisite)
            HiveEditorScreen.Job -> stringResource(Res.string.hive_edit_job)
            HiveEditorScreen.Role -> stringResource(Res.string.hive_edit_role)
            HiveEditorScreen.Add -> stringResource(Res.string.hive_edit_add_step)
            HiveEditorScreen.Several -> stringResource(Res.string.hive_edit_several)
            HiveEditorScreen.Compose -> stringResource(Res.string.hive_edit_compose)
            HiveEditorScreen.Give -> stringResource(Res.string.hive_edit_give)
            HiveEditorScreen.Inside -> inside?.name.orEmpty()
            HiveEditorScreen.Rehearse -> stringResource(Res.string.hive_edit_rehearse)
            HiveEditorScreen.Keep -> stringResource(Res.string.hive_edit_keep_title)
            HiveEditorScreen.Discard -> stringResource(Res.string.hive_edit_discard_title)
        }
        DialogFrame(
            title,
            Modifier.align(if (wide) Alignment.BottomEnd else Alignment.BottomCenter).safeDrawingPadding().imePadding()
                .padding(horizontal = 12.dp, vertical = 10.dp).widthIn(max = if (wide) DialogWidths.DependencyWide else DialogWidths.DependencyNarrow)
                .heightIn(max = maxHeight * 0.53f),
        ) {
            PageHeader(title, tag = "hive-edit-back") { back() }
            when (shown) {
                HiveEditorScreen.Root -> Column {
                    if (downstream != null) NavRow(
                        stringResource(Res.string.hive_edit_selected_step), name(downstream.id), { go(HiveEditorScreen.Step) }, tag = "hive-edit-selected",
                    )
                    NavRow(
                        stringResource(Res.string.hive_edit_choose_step), stringResource(Res.string.hive_dep_pick_which_step_should_wait),
                        { go(HiveEditorScreen.Steps) }, tag = "hive-edit-steps",
                    )
                    NavRow(
                        stringResource(Res.string.hive_edit_add_step),
                        downstream?.let { stringResource(Res.string.hive_edit_add_after, name(it.id)) } ?: stringResource(Res.string.hive_edit_add_unattached),
                        { go(HiveEditorScreen.Add) }, tag = "hive-edit-add-step",
                    )
                    if (library != null) NavRow(
                        stringResource(Res.string.hive_edit_compose), stringResource(Res.string.hive_edit_compose_lead),
                        { go(HiveEditorScreen.Compose) }, tag = "hive-edit-compose",
                    )
                    NavRow(
                        stringResource(Res.string.hive_edit_several), stringResource(Res.string.hive_edit_several_lead),
                        { go(HiveEditorScreen.Several) }, tag = "hive-edit-several",
                    )
                    NavRow(
                        stringResource(Res.string.hive_edit_rehearse), stringResource(Res.string.hive_edit_rehearse_lead),
                        { go(HiveEditorScreen.Rehearse); rehearse() }, tag = "hive-edit-rehearse",
                    )
                    NavRow(
                        stringResource(Res.string.hive_edit_keep_title), stringResource(Res.string.hive_edit_keep_lead),
                        { go(HiveEditorScreen.Keep) }, tag = "hive-edit-keep",
                    )
                }
                HiveEditorScreen.Steps -> for (task in eligible) {
                    HudAction(name(task.id), { pick(task.id) }, enabled = !saving, tag = "hive-edit-pick-${task.id.value}")
                }
                HiveEditorScreen.Prerequisite -> if (downstream != null) {
                    val from = pending
                    if (from == null) Text(stringResource(Res.string.hive_dep_pick, name(downstream.id)), color = HudInk)
                    else {
                        Text(stringResource(Res.string.hive_dep_waits, name(downstream.id), name(from)), color = HudInk)
                        HudAction(stringResource(Res.string.hive_dep_add_strand), { change(downstream.id, from, add = true) }, enabled = !saving, tag = "hive-edit-add-strand")
                    }
                    for (task in eligible) {
                        if (task.id != selected && task.id !in downstream.dependsOn) {
                            HudAction(name(task.id), { pick(task.id) }, enabled = !saving, tag = "hive-edit-pick-${task.id.value}")
                        }
                    }
                }
                HiveEditorScreen.Step -> if (downstream != null) {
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
                    HudAction(stringResource(Res.string.hive_dep_add_prerequisite), { go(HiveEditorScreen.Prerequisite) }, enabled = !saving, tag = "hive-edit-prerequisite")
                    NavRow(stringResource(Res.string.hive_edit_job), downstream.objective.take(JOB_PREVIEW_CHARS), { go(HiveEditorScreen.Job) }, tag = "hive-edit-job")
                    if (downstream.effectiveExecutor().isAgent) NavRow(
                        stringResource(Res.string.hive_edit_role), seed.roles.firstOrNull { it.id == downstream.roleId }?.keeperName(),
                        { go(HiveEditorScreen.Role) }, tag = "hive-edit-role",
                    )
                    HudField(renaming, { renaming = it }, stringResource(Res.string.hive_edit_rename_hint), stringResource(Res.string.hive_edit_rename_hint))
                    Row {
                        HudAction(stringResource(Res.string.hive_edit_rename), {
                            editCopy({ HiveStructureEdits.rename(it, downstream.id, renaming, seed.roles) }) { renaming = "" }
                        }, enabled = !saving && renaming.isNotBlank(), tag = "hive-edit-rename")
                        HudAction(stringResource(Res.string.hive_edit_duplicate), {
                            editCopy({ HiveStructureEdits.duplicate(it, downstream.id, seed.roles) })
                        }, enabled = !saving, tag = "hive-edit-duplicate")
                        HudAction(stringResource(Res.string.hive_edit_remove_step), {
                            editCopy({ HiveStructureEdits.remove(it, downstream.id, seed.roles) }) { selected = null; go(HiveEditorScreen.Root) }
                        }, enabled = !saving, tag = "hive-edit-remove-step")
                    }
                    if (downstream.nestedHive() != null) {
                        HudAction(stringResource(Res.string.hive_edit_open), { lookInto(downstream) }, enabled = !saving, tag = "hive-edit-open")
                    }
                    if (library != null && downstream.effectiveExecutor() is TaskExecutor.RoleAgent) {
                        HudAction(stringResource(Res.string.hive_edit_give), { go(HiveEditorScreen.Give) }, enabled = !saving, tag = "hive-edit-give")
                    }
                    if (downstream.isSplittable(seed.roles.firstOrNull { it.id == downstream.roleId })) HiveSplit(downstream) { parts ->
                        editCopy({ HiveCompositions.split(it, downstream.id, parts, seed.roles) })
                    }
                }
                HiveEditorScreen.Job -> if (downstream != null) {
                    // They follow the step, so an Undo shows the words it brought back.
                    var objective by remember(downstream.id, downstream.objective) { mutableStateOf(downstream.objective) }
                    var criteria by remember(downstream.id, downstream.acceptanceCriteria) { mutableStateOf(downstream.acceptanceCriteria.joinToString("\n") { it.description }) }
                    HudCaption(stringResource(Res.string.hive_edit_objective))
                    HudField(objective, { objective = it }, stringResource(Res.string.hive_edit_objective_hint), stringResource(Res.string.hive_edit_objective))
                    HudCaption(stringResource(Res.string.hive_edit_criteria))
                    HudField(criteria, { criteria = it }, stringResource(Res.string.hive_edit_criteria_hint), stringResource(Res.string.hive_edit_criteria))
                    HudAction(stringResource(Res.string.hive_edit_job_apply), {
                        editCopy({ HiveStructureEdits.job(it, downstream.id, objective, criteria.lines(), seed.roles) }) { go(HiveEditorScreen.Step) }
                    }, enabled = !saving && objective.isNotBlank(), tag = "hive-edit-job-apply")
                }
                HiveEditorScreen.Role -> if (downstream != null) {
                    val roles = seed.roles.filter { it.enabled && it.executionSource == com.hereliesaz.geministrator.domain.RoleExecutionSource.Agent }
                    if (roles.isEmpty()) Text(stringResource(Res.string.hive_edit_no_roles), color = HudDim)
                    for (role in roles) {
                        ChoiceRow(role.keeperName(), role.id == downstream.roleId, {
                            editCopy({ HiveStructureEdits.recast(it, downstream.id, role, seed.roles) }) { go(HiveEditorScreen.Step) }
                        }, tag = "hive-edit-role-${role.id.value}")
                    }
                }
                HiveEditorScreen.Several -> HiveSeveralPage(
                    eligible, { name(it) },
                    onTakeOut = { ids -> editCopy({ HiveCompositions.takeOut(it, ids, seed.roles) }) { if (selected in ids) selected = null } },
                    // Only where the hive the steps are folded into can be saved with the copy.
                    onFold = if (library == null) null else { ids ->
                        when (val fold = HiveCompositions.fold(definition, ids, WorkflowDefinitionId("inside-${idTail()}"))) {
                            is HiveFold.Refused -> { feedback = HiveFeedback(fold.why.reason, fold.why.args) }
                            is HiveFold.Folded -> editCopy({ HiveEdit.Valid(fold.parent) }) {
                                made[fold.inside.id] = fold.inside
                                if (selected in ids) selected = null
                            }
                        }
                    },
                )
                HiveEditorScreen.Compose -> HiveComponentsPage(
                    components, replacing = false,
                    onNest = { hive -> compose(hive) { HiveCompositions.nest(it, hive, selected, seed.roles) } },
                    onInline = { hive -> compose(hive) { HiveCompositions.inline(it, hive, selected, seed.roles) } },
                )
                HiveEditorScreen.Give -> if (downstream != null) HiveComponentsPage(
                    components, replacing = true, onNest = {},
                    onInline = { hive -> compose(hive) { HiveCompositions.replace(it, downstream.id, hive, seed.roles) } },
                )
                HiveEditorScreen.Inside -> if (inside != null && downstream != null) HiveInsidePage(
                    inside, onOpen = { lookInto(it) },
                    onUnfold = if (opened.size > 1) null else { -> compose(inside) { HiveCompositions.replace(it, downstream.id, inside, seed.roles) } },
                )
                HiveEditorScreen.Rehearse -> HiveRehearsalPage(frames, frameAt, { name(it) }, onAgain = { rehearse() })
                HiveEditorScreen.Add -> {
                    HudField(newName, { newName = it }, stringResource(Res.string.hive_edit_new_step_hint), stringResource(Res.string.hive_edit_new_step_hint))
                    // Only roles that run as an agent: scripts, deployments and repository work are made in the app, as over the control API.
                    val roles = seed.roles.filter { it.enabled && it.executionSource == com.hereliesaz.geministrator.domain.RoleExecutionSource.Agent }
                    if (roles.isEmpty()) Text(stringResource(Res.string.hive_edit_no_roles), color = HudDim)
                    for (role in roles) {
                        HudAction(role.keeperName(), {
                            editCopy({ HiveStructureEdits.add(it, role, newName.ifBlank { role.keeperName() }, setOfNotNull(selected), seed.roles) }) {
                                newName = ""; go(HiveEditorScreen.Root)
                            }
                        }, enabled = !saving, tag = "hive-edit-add-${role.id.value}")
                    }
                    HiveNewcomers(seed.roles, enabled = !saving) { newcomer ->
                        editCopy({ HiveCompositions.add(it, newcomer, selected, newName, seed.roles) }) { newName = ""; go(HiveEditorScreen.Root) }
                    }
                }
                HiveEditorScreen.Keep -> {
                    HudField(name, { if (!saving) name = it }, stringResource(Res.string.hive_dep_new_name), stringResource(Res.string.hive_dep_new_name))
                    HudAction(stringResource(if (saving) Res.string.hive_dep_saving else Res.string.hive_dep_save), {
                        if (!saving) {
                            saving = true
                            feedback = null
                            scope.launch {
                                try {
                                    if (library == null) actions.save(definition, name.trim())
                                    else library.save(definition, name.trim(), HiveCompositions.inside(definition, made))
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
                    }, enabled = !saving && definition != seed.definition && name.isNotBlank(), tag = "hive-edit-save")
                    HudAction(stringResource(Res.string.hive_edit_copy_card), {
                        when (val card = com.hereliesaz.geministrator.a2a.A2aHiveCard.export(definition, seed.roles)) {
                            is com.hereliesaz.geministrator.a2a.HiveCardExport.Ready -> {
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(card.text)); feedback = HiveFeedback(null, raw = cardCopied)
                            }
                            is com.hereliesaz.geministrator.a2a.HiveCardExport.Refused -> feedback = HiveFeedback(null, raw = cardTooBig)
                        }
                    }, enabled = !saving, tag = "hive-edit-copy-card")
                    if (share != null) HudAction(stringResource(Res.string.hive_edit_share_card), {
                        feedback = when (val card = com.hereliesaz.geministrator.a2a.A2aHiveCard.export(definition, seed.roles)) {
                            is com.hereliesaz.geministrator.a2a.HiveCardExport.Ready ->
                                if (runCatching { share(card.text) }.isSuccess) null else HiveFeedback(Res.string.hive_edit_share_failed)
                            is com.hereliesaz.geministrator.a2a.HiveCardExport.Refused -> HiveFeedback(null, raw = cardTooBig)
                        }
                    }, enabled = !saving, tag = "hive-edit-share-card")
                }
                HiveEditorScreen.Discard -> {
                    Text(stringResource(Res.string.hive_edit_discard_text), color = HudInk)
                    HudAction(stringResource(Res.string.hive_edit_discard), onCancel, tag = "hive-edit-discard")
                }
            }
            // Undo serves every screen that changes the copy, and the feedback answers whichever one was used.
            if (draft.canUndo && shown != HiveEditorScreen.Discard && shown != HiveEditorScreen.Rehearse && shown != HiveEditorScreen.Inside) {
                HudAction(stringResource(Res.string.hive_dep_undo), {
                    draft.undo()
                    if (screen == HiveEditorScreen.Prerequisite) screen = HiveEditorScreen.Step
                    pending = null; strandPicked = null; feedback = null
                }, enabled = !saving, tag = "hive-edit-undo")
            }
            feedback?.let { Text(it.text(), color = HudInk, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        }
    }
}

/** The editor's screens: its rows, and what they lead to. */
internal enum class HiveEditorScreen(
    /** Whether the screen is about the selected step, so it needs one. */
    val ofStep: Boolean = false,
) { Root, Steps, Step(true), Job(true), Role(true), Prerequisite(true), Add, Several, Compose, Give(true), Inside(true), Rehearse, Keep, Discard }

/** How much of a step's objective its row shows. */
private const val JOB_PREVIEW_CHARS = 80

/** What Back does in the editor. */
internal enum class HiveEditorBack { Stay, Up, Confirm, Cancel }

/** Back waits while the copy is being saved; otherwise it steps up one level, and from the rows asks before dropping a changed copy. */
internal fun hiveEditorBack(screen: HiveEditorScreen, saving: Boolean, changed: Boolean): HiveEditorBack = when {
    saving -> HiveEditorBack.Stay
    screen != HiveEditorScreen.Root -> HiveEditorBack.Up
    changed -> HiveEditorBack.Confirm
    else -> HiveEditorBack.Cancel
}

/** What the editor says under its controls: a string resource with its arguments, or words that arrive already made (an error from the graph check). */
private class HiveFeedback(val res: org.jetbrains.compose.resources.StringResource?, val args: List<Any> = emptyList(), val raw: String = "")

@Composable
private fun HiveFeedback.text(): String = if (res != null) stringResource(res, *args.toTypedArray()) else raw
