package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.orchestration.PlanDecision
import com.hereliesaz.geministrator.orchestration.PlanVerdict
import com.hereliesaz.geministrator.orchestration.SwarmReason
import com.hereliesaz.geministrator.orchestration.worksFromLine
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.plan_decision_approved_after
import com.hereliesaz.geministrator.resources.plan_decision_approved_first
import com.hereliesaz.geministrator.resources.plan_decision_decline
import com.hereliesaz.geministrator.resources.plan_decision_needs_approval
import com.hereliesaz.geministrator.resources.plan_decision_not_approved
import com.hereliesaz.geministrator.resources.plan_decision_plan_heading
import com.hereliesaz.geministrator.resources.plan_decision_round_approved
import com.hereliesaz.geministrator.resources.plan_decision_round_changes
import com.hereliesaz.geministrator.resources.plan_decision_said_heading
import com.hereliesaz.geministrator.resources.plan_decision_start
import com.hereliesaz.geministrator.resources.plan_size_big
import com.hereliesaz.geministrator.resources.plan_size_many
import com.hereliesaz.geministrator.resources.plan_size_one
import com.hereliesaz.geministrator.resources.plan_size_reason_approval
import com.hereliesaz.geministrator.resources.plan_size_reason_kinds
import com.hereliesaz.geministrator.resources.plan_size_reason_parallel
import com.hereliesaz.geministrator.resources.plan_size_reason_separate
import com.hereliesaz.geministrator.resources.plan_size_use_one
import com.hereliesaz.geministrator.resources.plan_size_use_swarm
import com.hereliesaz.geministrator.resources.plan_decision_step
import com.hereliesaz.geministrator.resources.plan_decision_title
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource

/**
 * The keeper's final say on a reviewed plan (docs/Keepers-Room.md, the plan reviewed), shown under the
 * planning field (PlanningOverlay.kt): the plan the reviewer ended with and everything the reviewer said,
 * whether it approved or the rounds ran out. The run does not exist until the keeper starts it. Everything
 * shown is model text, so it is plain text and selectable, never rendered as markup. Sits on Ink.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun PlanDecisionContent(
    decision: PlanDecision,
    onStart: () -> Unit,
    onDecline: () -> Unit,
    onResize: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val outcome = decision.outcome
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(Res.string.plan_decision_title).uppercase(), style = hudCaps(10))
        val rounds = outcome.rounds.size
        val status = when {
            outcome.problem != null -> outcome.problem
            outcome.approved && rounds == 1 -> stringResource(Res.string.plan_decision_approved_first, decision.reviewerName)
            outcome.approved -> stringResource(Res.string.plan_decision_approved_after, decision.reviewerName, rounds)
            else -> stringResource(Res.string.plan_decision_not_approved, decision.reviewerName, rounds)
        }
        Text(status, style = TextStyle(fontFamily = hudSerif(), fontSize = 20.sp, lineHeight = 26.sp, color = HudInk))
        decision.size?.let { size ->
            val reason = when (size.reason) {
                SwarmReason.NeedsApproval -> stringResource(Res.string.plan_size_reason_approval)
                SwarmReason.DifferentKinds -> stringResource(Res.string.plan_size_reason_kinds)
                SwarmReason.SideBySide -> stringResource(Res.string.plan_size_reason_parallel)
                SwarmReason.Separate -> stringResource(Res.string.plan_size_reason_separate)
                null -> ""
            }
            Text(
                if (size.single) stringResource(Res.string.plan_size_one) else stringResource(Res.string.plan_size_many, size.creatures, reason),
                style = planBody,
            )
            if (size.bigForSmallGoal) Text(stringResource(Res.string.plan_size_big), style = planBody)
        }
        // A height of its own, not a weight: the chat that holds this card scrolls, and a weighted child of an unbounded column gets no height.
        Column(
            modifier = Modifier.heightIn(max = PLAN_MAX_HEIGHT).scrollWithArrows(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(Res.string.plan_decision_plan_heading).uppercase(), style = hudCaps(10))
                    outcome.plan.steps.forEach { step ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            val role = decision.roleNames[step.roleId] ?: step.roleId
                            Text(
                                stringResource(Res.string.plan_decision_step, step.name, role) +
                                    if (step.requiresHumanApproval) " · " + stringResource(Res.string.plan_decision_needs_approval) else "",
                                style = planBody,
                            )
                            Text(step.objective, style = planDim)
                            outcome.plan.worksFromLine(step)?.let { works ->
                                Text(works, style = planDim)
                            }
                        }
                    }
                    if (outcome.rounds.any { it.verdict.reasons.isNotBlank() }) {
                        Text(
                            stringResource(Res.string.plan_decision_said_heading).uppercase(),
                            style = hudCaps(10),
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        outcome.rounds.forEachIndexed { index, round ->
                            val heading = when (round.verdict) {
                                is PlanVerdict.Approve -> Res.string.plan_decision_round_approved
                                is PlanVerdict.Reject -> Res.string.plan_decision_round_changes
                            }
                            Text(stringResource(heading, index + 1).uppercase(), style = hudCaps(10))
                            if (round.verdict.reasons.isNotBlank()) {
                                Text(round.verdict.reasons, style = planBody)
                            }
                        }
                    }
                }
            }
        }
        // Wraps: on a phone's width three actions in one row squeezed "Do not start" into a column of single letters (seen on a phone).
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
            HudAction(stringResource(Res.string.plan_decision_start), onStart, glyph = HudGlyph.Play, tag = "plan-decision-start")
            val size = decision.size
            if (size != null && decision.resize != null) {
                HudAction(
                    stringResource(if (size.single) Res.string.plan_size_use_swarm else Res.string.plan_size_use_one),
                    {
                        decision.resize.requested = true
                        onResize()
                    },
                    tag = "plan-decision-resize",
                )
            }
            HudAction(stringResource(Res.string.plan_decision_decline), onDecline, tag = "plan-decision-decline")
        }
    }
}

/** The tallest the plan and the reviewer's words stand before they scroll. */
private val PLAN_MAX_HEIGHT = 360.dp

/** The plan card's words: the HUD's serif, its ink for what is said and its dim for what is detail. */
private val planBody: TextStyle
    @Composable get() = TextStyle(fontFamily = hudSerif(FontWeight.Normal), fontSize = 17.sp, lineHeight = 24.sp, color = HudInk)

private val planDim: TextStyle
    @Composable get() = TextStyle(fontFamily = hudSerif(FontWeight.Normal), fontSize = 15.sp, lineHeight = 21.sp, color = HudDim)
