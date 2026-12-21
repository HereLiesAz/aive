package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.keeperName
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.timeline_fork_allowance
import com.hereliesaz.geministrator.resources.timeline_fork_allowance_hint
import com.hereliesaz.geministrator.resources.timeline_fork_budget
import com.hereliesaz.geministrator.resources.timeline_fork_budget_hint
import com.hereliesaz.geministrator.resources.timeline_fork_cancel
import com.hereliesaz.geministrator.resources.timeline_fork_go
import com.hereliesaz.geministrator.resources.timeline_fork_intro
import com.hereliesaz.geministrator.resources.timeline_fork_nothing
import com.hereliesaz.geministrator.resources.timeline_fork_objective
import com.hereliesaz.geministrator.resources.timeline_fork_objective_hint
import com.hereliesaz.geministrator.resources.timeline_fork_title
import com.hereliesaz.geministrator.workflow.ForkRequest
import org.jetbrains.compose.resources.stringResource

/**
 * The fork form (docs/Keepers-Room.md, "The timeline"): what the keeper changes for the branch that starts from [tick]: the objective, a token
 * allowance for each step, a token budget per role. An empty field changes nothing; at least one must be filled. No handle: it is a dialog
 * (docs/UI-Conventions.md). The request is built by [forkRequestOf], which is pure.
 */
@Composable
internal fun TimelineForkCard(presentation: LiveWorkflowPresentation, tick: Long, onFork: (ForkRequest) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    var objective by remember { mutableStateOf("") }
    var allowance by remember { mutableStateOf("") }
    val budgets = remember { mutableStateMapOf<String, String>() }
    var empty by remember { mutableStateOf(false) }
    val roles = remember(presentation.definition, presentation.roles) {
        val used = presentation.definition.tasks.mapNotNull { it.roleId }.distinct()
        used.mapNotNull { id -> presentation.roles.firstOrNull { it.id == id } }
    }
    HudCard(modifier) {
        Text(stringResource(Res.string.timeline_fork_title, tick), style = TextStyle(fontFamily = hudSerif(), fontSize = 22.sp, color = HudInk, fontWeight = FontWeight.Medium))
        Text(stringResource(Res.string.timeline_fork_intro), style = TextStyle(fontFamily = hudSerif(), fontSize = 15.sp, color = HudDim))
        HudCaption(stringResource(Res.string.timeline_fork_objective))
        HudField(objective, { objective = it; empty = false }, stringResource(Res.string.timeline_fork_objective_hint), stringResource(Res.string.timeline_fork_objective))
        HudCaption(stringResource(Res.string.timeline_fork_allowance))
        HudField(allowance, { allowance = it.filter(Char::isDigit); empty = false }, stringResource(Res.string.timeline_fork_allowance_hint), stringResource(Res.string.timeline_fork_allowance))
        roles.forEach { role ->
            val name = role.keeperName()
            HudCaption(stringResource(Res.string.timeline_fork_budget, name))
            HudField(
                budgets[role.id.value].orEmpty(), { budgets[role.id.value] = it.filter(Char::isDigit); empty = false },
                stringResource(Res.string.timeline_fork_budget_hint), stringResource(Res.string.timeline_fork_budget, name),
            )
        }
        if (empty) Text(stringResource(Res.string.timeline_fork_nothing), style = TextStyle(fontFamily = hudSerif(), fontSize = 15.sp, color = HudInk))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudAction(stringResource(Res.string.timeline_fork_go), {
                val request = forkRequestOf(tick, objective, allowance, budgets.mapKeys { RoleDefinitionId(it.key) })
                if (request == null) empty = true else onFork(request)
            }, tag = "timeline-fork-go")
            HudAction(stringResource(Res.string.timeline_fork_cancel), onCancel, tag = "timeline-fork-cancel")
        }
    }
}

/**
 * The request the form's text means, or null when it changes nothing. A blank or non-numeric field is unchanged; a number that is 0 is kept
 * so the Rust check refuses it in words, rather than being silently dropped.
 */
internal fun forkRequestOf(tick: Long, objective: String, allowance: String, budgets: Map<RoleDefinitionId, String>): ForkRequest? {
    val roleBudgets = budgets.mapNotNull { (role, text) -> text.trim().toLongOrNull()?.let { role to it } }.toMap()
    val step = allowance.trim().toLongOrNull()
    val aim = objective.trim().takeIf { it.isNotEmpty() }
    if (roleBudgets.isEmpty() && step == null && aim == null) return null
    return ForkRequest(parentTick = tick, roleBudgets = roleBudgets, stepAllowance = step, objective = aim)
}
