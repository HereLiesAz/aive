package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun

/** How many of her latest changes in a run Messages shows; the log holds them all. */
private const val SHOWN = 12

/** The changes that set a number; each is told as "I set this to that. It was the other." */
private val NUMBER_OPS = setOf("value.set", "swarm.atOnce", "creature.echo", "creature.reserve")

/** What she changed herself in [run], and what she asked for and was refused, one note each. */
internal fun authorityNotes(
    definition: WorkflowDefinition, run: WorkflowRun, roles: List<RoleDefinition>, acts: List<QueenAct>,
): List<QueenNote> = acts.withIndex().toList().takeLast(SHOWN).map { (index, act) ->
    val change = act.change
    val named = change.step?.let { id -> definition.tasks.firstOrNull { it.id.value == id }?.name ?: id }
        ?: change.creature?.let { id -> (run.roleSnapshot + roles).firstOrNull { it.id.value == id }?.name ?: change.name ?: id }
        ?: change.value
        ?: change.op
    val args = if (act.refused == null && change.op in NUMBER_OPS) {
        val set = if (change.op.startsWith("creature.")) "$named (${change.op})" else named
        listOf(queenSlot(set), change.number.toString(), change.was.toString())
    } else {
        listOf(queenSlot(named))
    }
    val wording = change.objective ?: change.instructions ?: change.name
    QueenNote(
        id = queenNoteId(run.id.value, "authority", index.toString()),
        voice = act.refused?.let(::refusedVoice) ?: doneVoice(change.op),
        args = args,
        quotes = listOfNotNull(
            change.why.takeIf { it.isNotEmpty() }?.let { QueenQuote(QueenQuoteLabel.QueenReason, queenQuoteText(it, 300)) },
            wording?.takeIf { act.refused == null }?.let { QueenQuote(QueenQuoteLabel.QueenWording, queenQuoteText(it, 300)) },
        ),
    )
}

private fun doneVoice(op: String): QueenVoice = when (op) {
    "step.reword" -> QueenVoice.ActStepReworded
    "step.assign" -> QueenVoice.ActStepAssigned
    "step.wait" -> QueenVoice.ActStepWaits
    "step.add" -> QueenVoice.ActStepAdded
    "step.redo" -> QueenVoice.ActStepRedone
    "swarm.rest" -> QueenVoice.ActSwarmRested
    "swarm.resume" -> QueenVoice.ActSwarmResumed
    "swarm.stop" -> QueenVoice.ActSwarmStopped
    "creature.instructions" -> QueenVoice.ActCreatureInstructed
    "creature.describe" -> QueenVoice.ActCreatureDescribed
    "creature.source" -> QueenVoice.ActCreatureMoved
    "creature.sleep" -> QueenVoice.ActCreatureSlept
    "creature.wake" -> QueenVoice.ActCreatureWoken
    "creature.make" -> QueenVoice.ActCreatureMade
    else -> QueenVoice.ActValueSet
}

private fun refusedVoice(reason: QueenRefusalReason): QueenVoice = when (reason) {
    QueenRefusalReason.Scoring -> QueenVoice.ActRefusedScoring
    QueenRefusalReason.Approvals -> QueenVoice.ActRefusedApprovals
    QueenRefusalReason.Permissions -> QueenVoice.ActRefusedPermissions
    QueenRefusalReason.Tools -> QueenVoice.ActRefusedTools
    QueenRefusalReason.Spend -> QueenVoice.ActRefusedSpend
    QueenRefusalReason.Rule -> QueenVoice.ActRefusedRule
    QueenRefusalReason.Outside -> QueenVoice.ActRefusedOutside
    QueenRefusalReason.NotPossible -> QueenVoice.ActRefusedNotPossible
    QueenRefusalReason.Unknown -> QueenVoice.ActRefusedUnknown
}
