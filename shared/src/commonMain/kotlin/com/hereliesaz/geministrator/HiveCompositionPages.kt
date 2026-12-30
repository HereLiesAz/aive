package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.hereliesaz.geministrator.azphalt.WorkflowCompositionComponent
import com.hereliesaz.geministrator.distributed.slices
import com.hereliesaz.geministrator.domain.MAX_WORK_SLICES
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.keeperName
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.hive_edit_compose_count
import com.hereliesaz.geministrator.resources.hive_edit_compose_from
import com.hereliesaz.geministrator.resources.hive_edit_compose_none
import com.hereliesaz.geministrator.resources.hive_edit_compose_one
import com.hereliesaz.geministrator.resources.hive_edit_compose_steps
import com.hereliesaz.geministrator.resources.hive_edit_fold
import com.hereliesaz.geministrator.resources.hive_edit_ready_chat
import com.hereliesaz.geministrator.resources.hive_edit_ready_fetch
import com.hereliesaz.geministrator.resources.hive_edit_ready_status
import com.hereliesaz.geministrator.resources.hive_edit_ready_steps
import com.hereliesaz.geministrator.resources.hive_edit_ready_tests
import com.hereliesaz.geministrator.resources.hive_edit_rehearse_again
import com.hereliesaz.geministrator.resources.hive_edit_rehearse_at
import com.hereliesaz.geministrator.resources.hive_edit_rehearse_done
import com.hereliesaz.geministrator.resources.hive_edit_rehearse_skipped
import com.hereliesaz.geministrator.resources.hive_edit_rehearse_working
import com.hereliesaz.geministrator.resources.hive_edit_runs_hive
import com.hereliesaz.geministrator.resources.hive_edit_split
import com.hereliesaz.geministrator.resources.hive_edit_split_fewer
import com.hereliesaz.geministrator.resources.hive_edit_split_into
import com.hereliesaz.geministrator.resources.hive_edit_split_more
import com.hereliesaz.geministrator.resources.hive_edit_split_whole
import com.hereliesaz.geministrator.resources.hive_edit_take_out
import com.hereliesaz.geministrator.resources.hive_edit_unfold
import com.hereliesaz.geministrator.resources.places_loading
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/*
 * The hive editor's pages for moving whole parts of a copy (HiveCompositions.kt): several steps at once, another hive put in, a hive looked
 * into, a step split between devices, and the rehearsal. The editor keeps the state; these draw it and say what was asked for.
 */

/** How many hives the list shows before the rest are asked for. */
private const val HIVES_SHOWN = 12

/** The steps to take out or fold together. Each verb shows once enough steps are chosen for it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HiveSeveralPage(
    steps: List<TaskDefinition>, name: (TaskDefinitionId) -> String,
    onTakeOut: (Set<TaskDefinitionId>) -> Unit, onFold: ((Set<TaskDefinitionId>) -> Unit)?,
) {
    var chosen by remember { mutableStateOf(emptySet<TaskDefinitionId>()) }
    // A step an Undo took away is no longer chosen.
    val here = chosen.filterTo(mutableSetOf()) { id -> steps.any { it.id == id } }
    Column {
        for (step in steps) {
            val label = name(step.id)
            ChoiceItem(
                step.id in here, { chosen = if (step.id in here) here - step.id else here + step.id }, label,
                tag = "hive-edit-several-${step.id.value}", role = Role.Checkbox,
            ) { Text(label, color = HudInk) }
        }
        FlowRow {
            if (here.isNotEmpty()) HudAction(stringResource(Res.string.hive_edit_take_out), { onTakeOut(here) }, tag = "hive-edit-take-out")
            if (here.size > 1 && onFold != null) HudAction(stringResource(Res.string.hive_edit_fold), { onFold(here) }, tag = "hive-edit-fold")
        }
    }
}

/** The hives and fragments a copy can take in. [replacing] offers only a hive's own steps, since they take a step's place. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HiveComponentsPage(
    components: List<WorkflowCompositionComponent>?, replacing: Boolean,
    onNest: (WorkflowDefinition) -> Unit, onInline: (WorkflowDefinition) -> Unit,
) {
    if (components == null) { Text(stringResource(Res.string.places_loading), color = HudDim); return }
    val hives = remember(components) { components.mapNotNull { component -> component.asHive()?.let { component to it } } }
    if (hives.isEmpty()) Text(stringResource(Res.string.hive_edit_compose_none), color = HudDim)
    StepThrough(hives, HIVES_SHOWN, "hive-edit-hives-more") { (component, hive) ->
        SectionItem {
            Text(component.name, color = HudInk)
            val from = component.packageId
            Text(
                if (from == null) stringResource(Res.string.hive_edit_compose_count, hive.tasks.size)
                else stringResource(Res.string.hive_edit_compose_from, hive.tasks.size, from),
                style = deviceDim,
            )
            FlowRow {
                // A fragment is not a hive this device keeps, so it cannot run on its own as one step.
                if (!replacing && component.workflow != null) {
                    HudAction(stringResource(Res.string.hive_edit_compose_one), { onNest(hive) }, tag = "hive-edit-nest-${component.id}")
                }
                HudAction(
                    stringResource(if (replacing) Res.string.hive_edit_unfold else Res.string.hive_edit_compose_steps), { onInline(hive) },
                    tag = "hive-edit-inline-${component.id}",
                )
            }
        }
    }
}

/** What is inside a nested hive: its steps, each hive among them openable in turn. [onUnfold] is null deeper down, where the copy has no step to unfold. */
@Composable
internal fun HiveInsidePage(hive: WorkflowDefinition, onOpen: (TaskDefinition) -> Unit, onUnfold: (() -> Unit)?) {
    Column {
        if (onUnfold != null) HudAction(stringResource(Res.string.hive_edit_unfold), onUnfold, tag = "hive-edit-unfold")
        for (step in hive.tasks) {
            if (step.nestedHive() != null) NavRow(step.name, stringResource(Res.string.hive_edit_runs_hive), { onOpen(step) }, tag = "hive-edit-inside-${step.id.value}")
            else SectionItem {
                Text(step.name, color = HudInk)
                Text(step.objective, style = deviceDim, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}

/** Where the rehearsal has got to, in words: the world behind the panel acts it out. */
@Composable
internal fun HiveRehearsalPage(frames: List<WorkflowRun>, at: Int, name: (TaskDefinitionId) -> String, onAgain: () -> Unit) {
    val frame = frames.getOrNull(at) ?: return
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(stringResource(Res.string.hive_edit_rehearse_at, at + 1, frames.size), color = HudDim)
        val working = frame.taskRuns.filterValues { it.status == TaskRunStatus.Running }.keys
        val skipped = frame.taskRuns.filterValues { it.status == TaskRunStatus.Cancelled }.keys
        if (working.isNotEmpty()) Text(stringResource(Res.string.hive_edit_rehearse_working, working.map(name).joinToString(", ")), color = HudInk)
        if (skipped.isNotEmpty()) Text(stringResource(Res.string.hive_edit_rehearse_skipped, skipped.map(name).joinToString(", ")), color = HudDim)
        if (frame.status == WorkflowRunStatus.Completed) Text(stringResource(Res.string.hive_edit_rehearse_done), color = HudInk)
    }
    if (at == frames.lastIndex) HudAction(stringResource(Res.string.hive_edit_rehearse_again), onAgain, glyph = HudGlyph.Play, tag = "hive-edit-rehearse-again")
}

/** The steps a role's agent does not run: those of roles that run a script or an action, and the ready ones that need no role. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HiveNewcomers(roles: List<RoleDefinition>, enabled: Boolean, onAdd: (TerrariumNewcomer) -> Unit) {
    val running = remember(roles) { terrariumAddableRoles(roles).filter { it.executionSource != RoleExecutionSource.Agent } }
    FlowRow {
        for (role in running) {
            HudAction(role.keeperName(), { onAdd(TerrariumNewcomer.FromRole(role)) }, enabled = enabled, tag = "hive-edit-add-${role.id.value}")
        }
    }
    HudCaption(stringResource(Res.string.hive_edit_ready_steps))
    FlowRow {
        for (step in TerrariumStep.entries) {
            HudAction(stringResource(step.label()), { onAdd(TerrariumNewcomer.Step(step)) }, enabled = enabled, tag = "hive-edit-add-${step.idStem}")
        }
        HudAction(stringResource(Res.string.hive_edit_ready_chat), { onAdd(TerrariumNewcomer.PostToChat) }, enabled = enabled, tag = "hive-edit-add-chat-post")
    }
}

private fun TerrariumStep.label(): StringResource = when (this) {
    TerrariumStep.Tests -> Res.string.hive_edit_ready_tests
    TerrariumStep.RepositoryStatus -> Res.string.hive_edit_ready_status
    TerrariumStep.RepositoryFetch -> Res.string.hive_edit_ready_fetch
}

/** How many devices a step's script is divided between. Shown only for a step that can be divided. */
@Composable
internal fun HiveSplit(step: TaskDefinition, onSplit: (Int) -> Unit) {
    val parts = step.slices()
    HudCaption(stringResource(Res.string.hive_edit_split))
    Text(
        if (parts == 1) stringResource(Res.string.hive_edit_split_whole) else stringResource(Res.string.hive_edit_split_into, parts),
        style = deviceDim, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (parts > 1) HudIconButton(HudGlyph.Minus, stringResource(Res.string.hive_edit_split_fewer), { onSplit(parts - 1) }, tag = "hive-edit-split-fewer")
        Text("$parts", color = HudInk)
        if (parts < MAX_WORK_SLICES) HudIconButton(HudGlyph.Plus, stringResource(Res.string.hive_edit_split_more), { onSplit(parts + 1) }, tag = "hive-edit-split-more")
    }
}
