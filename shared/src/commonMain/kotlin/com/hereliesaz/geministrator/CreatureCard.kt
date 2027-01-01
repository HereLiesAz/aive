package com.hereliesaz.geministrator

import androidx.compose.ui.graphics.RectangleShape
import com.hereliesaz.geministrator.resources.born_of_poor
import com.hereliesaz.geministrator.resources.card_artifact_many
import com.hereliesaz.geministrator.resources.card_artifact_one
import com.hereliesaz.geministrator.resources.card_fact_attempt
import com.hereliesaz.geministrator.resources.card_hold_output
import com.hereliesaz.geministrator.resources.card_output_held
import com.hereliesaz.geministrator.resources.card_output_hold_note
import com.hereliesaz.geministrator.resources.card_queen_last
import com.hereliesaz.geministrator.resources.card_automatic_score
import com.hereliesaz.geministrator.resources.card_guest_score
import com.hereliesaz.geministrator.resources.card_queen_marks
import com.hereliesaz.geministrator.resources.card_queen_unreviewed
import com.hereliesaz.geministrator.resources.card_release_output
import com.hereliesaz.geministrator.resources.card_fact_made
import com.hereliesaz.geministrator.resources.card_fact_needs
import com.hereliesaz.geministrator.resources.card_fact_prefers
import com.hereliesaz.geministrator.resources.card_fact_tokens
import com.hereliesaz.geministrator.resources.card_line_state
import com.hereliesaz.geministrator.resources.card_tab_memory
import com.hereliesaz.geministrator.resources.card_tab_overview
import com.hereliesaz.geministrator.resources.card_tab_role
import com.hereliesaz.geministrator.resources.card_tab_steps
import com.hereliesaz.geministrator.resources.card_collaboration
import com.hereliesaz.geministrator.resources.card_any_source
import com.hereliesaz.geministrator.resources.card_measure_budget
import com.hereliesaz.geministrator.resources.card_measure_echo
import com.hereliesaz.geministrator.resources.card_measure_integrity
import com.hereliesaz.geministrator.resources.card_measure_resonance
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.hereliesaz.geministrator.resources.card_focus
import com.hereliesaz.geministrator.resources.card_capabilities
import com.hereliesaz.geministrator.resources.card_rerun
import com.hereliesaz.geministrator.resources.card_fork
import com.hereliesaz.geministrator.resources.card_reshape
import com.hereliesaz.geministrator.resources.card_reshape_lead
import com.hereliesaz.geministrator.resources.card_connect
import com.hereliesaz.geministrator.resources.card_bud
import com.hereliesaz.geministrator.resources.card_release
import com.hereliesaz.geministrator.resources.hive_edit_open
import com.hereliesaz.geministrator.resources.card_needs_you
import com.hereliesaz.geministrator.resources.card_assign
import com.hereliesaz.geministrator.resources.card_send
import com.hereliesaz.geministrator.resources.card_note_wrote
import com.hereliesaz.geministrator.resources.card_note_read
import com.hereliesaz.geministrator.resources.card_assign_hint
import com.hereliesaz.geministrator.resources.card_assign_field
import com.hereliesaz.geministrator.resources.card_role_hint
import com.hereliesaz.geministrator.resources.card_role_field
import com.hereliesaz.geministrator.resources.card_sent
import com.hereliesaz.geministrator.resources.card_instructions
import com.hereliesaz.geministrator.resources.card_works_with
import com.hereliesaz.geministrator.resources.card_applies_later
import com.hereliesaz.geministrator.resources.card_keep
import com.hereliesaz.geministrator.resources.card_kept
import com.hereliesaz.geministrator.resources.card_not_kept
import com.hereliesaz.geministrator.resources.card_linked
import com.hereliesaz.geministrator.resources.card_called_in
import com.hereliesaz.geministrator.resources.card_dispute
import com.hereliesaz.geministrator.resources.card_dispute_settling
import com.hereliesaz.geministrator.resources.card_source_fever
import com.hereliesaz.geministrator.resources.card_source_slow
import com.hereliesaz.geministrator.resources.card_source_failing
import com.hereliesaz.geministrator.resources.card_left_out
import com.hereliesaz.geministrator.resources.card_left_out_line
import com.hereliesaz.geministrator.resources.card_left_out_upstream
import com.hereliesaz.geministrator.resources.card_left_out_files
import com.hereliesaz.geministrator.resources.card_left_out_notes
import com.hereliesaz.geministrator.resources.card_left_out_memory
import com.hereliesaz.geministrator.resources.card_left_out_passages
import com.hereliesaz.geministrator.resources.card_peer_notes
import com.hereliesaz.geministrator.resources.card_peer_notes_line
import com.hereliesaz.geministrator.resources.card_more_notes
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.places_child_tools
import com.hereliesaz.geministrator.resources.places_child_authority
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.background
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.LeftOutKind
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.events.ProviderUsageRecorded

/** One measured thing about a creature, 0 to 100, with the word the app already uses for where that puts it. */
/** One line of what a card says: its label, and its value (shown as it is, or as the argument of [valueRes] when that is set). */
internal data class CardFact(val label: org.jetbrains.compose.resources.StringResource, val value: String, val valueRes: org.jetbrains.compose.resources.StringResource? = null)

internal data class CardMeasure(val label: org.jetbrains.compose.resources.StringResource, val value: Int, val word: String)

/**
 * What the selected creature's card says beyond its state, every part from the run and nothing invented ([creatureNeeds]; the
 * Swarm OS rule): a measure the run has not reported is left out, never shown as zero. [roleLines] is what the role is made of; [stepLines]
 * is what its step has done.
 */
internal data class CreatureCardFacts(
    val measures: List<CardMeasure> = emptyList(),
    val roleLines: List<CardFact> = emptyList(),
    val stepLines: List<CardFact> = emptyList(),
    /** What the keeper may change about the role behind this creature; null when the creature has no role of its own. */
    val edit: RoleEditFacts? = null,
    /** Observed peer notes to and from this creature's role (events only); null when none were passed or there is nothing to say. */
    val collaboration: com.hereliesaz.geministrator.workflow.CreatureCollaboration? = null,
    /** A dispute it is in is being settled at this moment. */
    val inDispute: Boolean = false,
    /** Its Source is in trouble that is not this step's own; null when it is not, or when too little is recorded to say. */
    val sourceFever: SourceFever? = null,
    /** What did not fit its request, by kind; empty when nothing was reported. */
    val leftOut: Map<LeftOutKind, Int> = emptyMap(),
    /** It hatched from a swarm whose result is now judged poor. It works on as before. */
    val bornOfPoor: Boolean = false,
    /** The trouble that tints its card; null where there is none. */
    val mood: Mood? = null,
)

internal fun LeftOutKind.label(): org.jetbrains.compose.resources.StringResource = when (this) {
    LeftOutKind.UpstreamWork -> Res.string.card_left_out_upstream
    LeftOutKind.Files -> Res.string.card_left_out_files
    LeftOutKind.Notes -> Res.string.card_left_out_notes
    LeftOutKind.Memory -> Res.string.card_left_out_memory
    LeftOutKind.Passages -> Res.string.card_left_out_passages
}

/** The role's fields the keeper may set: its standing instructions and the Source it prefers (null: any). */
internal data class RoleEditFacts(
    val roleId: String, val keeperInstructions: String, val preferredProviderId: String?,
    /** A Source does this role's work, so it can prefer one; a script or an action does not. */
    val agent: Boolean = true,
)

/** What editing a role needs from the app: the Sources there are to choose from, and the save (false when it could not be kept). */
internal class RoleEditActions(
    val providers: List<Pair<String, String>>,
    /** How the role's work is done, what it reads and its budget; null where the role is not kept by the app. */
    val bench: RoleWorkbench? = null,
    val save: suspend (roleId: String, keeperInstructions: String, preferredProviderId: String?) -> Boolean,
)

internal val LocalRoleEditor = androidx.compose.runtime.staticCompositionLocalOf<RoleEditActions?> { null }

internal fun signedMark(points: Int): String = if (points > 0) "+$points" else points.toString()

internal fun creatureCardFacts(
    run: WorkflowRun, taskId: String, roles: Collection<RoleDefinition>, reports: List<ProviderUsageRecorded>,
    echo: Map<RoleDefinitionId, Int>, resonance: Map<RoleDefinitionId, Int>, traits: Map<RoleDefinitionId, OperationalTraits>,
    peerEvents: List<com.hereliesaz.geministrator.workflow.CognitiveEvent> = emptyList(),
    inDispute: Boolean = false,
    usualPace: Map<com.hereliesaz.geministrator.domain.AgentProviderId, Long> = emptyMap(),
    swarmMarks: com.hereliesaz.geministrator.workflow.improvement.SwarmMarks = com.hereliesaz.geministrator.workflow.improvement.SwarmMarks(),
): CreatureCardFacts {
    val definition = run.definitionSnapshot ?: return CreatureCardFacts()
    val id = TaskDefinitionId(taskId)
    val needs = creatureNeeds(id, definition, run, roles, reports, echo, resonance, traits)
    val taskRun = run.taskRuns[id]
    val roleId = taskRun?.assignedRoleId ?: definition.tasks.firstOrNull { it.id == id }?.roleId
    val role = roleId?.let { r -> run.roleSnapshot.firstOrNull { it.id == r } ?: BuiltInRoles.all.firstOrNull { it.id == r } }
    val measures = listOfNotNull(
        needs?.let { CardMeasure(Res.string.card_measure_integrity, it.integrity, "") },
        needs?.echoHundredths?.let { CardMeasure(Res.string.card_measure_echo, (it / 100).coerceIn(0, 100), echoStateOf(it, EcologyValueBook.at(run.createdAtEpochMillis)).name) },
        needs?.resonanceHundredths?.let { CardMeasure(Res.string.card_measure_resonance, (it / 100).coerceIn(0, 100), resonanceStateOf(it).name) },
        needs?.budget?.let { CardMeasure(Res.string.card_measure_budget, it.coerceIn(0, 100), "") },
    )
    val marks = roleId?.let { r -> swarmMarks.marks.values.mapNotNull { it[r] } }.orEmpty()
    val guestMarks = roleId?.let { r -> swarmMarks.guest.values.mapNotNull { it.marks[r] } }.orEmpty()
    val roleLines = listOfNotNull(
        marks.takeIf { it.isNotEmpty() }?.let { all -> CardFact(Res.string.card_queen_marks, signedMark(all.sumOf { it.points })) },
        roleId?.let { swarmMarks.automatic[it] }?.let { CardFact(Res.string.card_automatic_score, signedMark(it)) },
        guestMarks.takeIf { it.isNotEmpty() }?.let { all -> CardFact(Res.string.card_guest_score, signedMark(all.sumOf { it.points })) },
        marks.lastOrNull()?.let { last ->
            last.why?.let { CardFact(Res.string.card_queen_last, signedMark(last.points) + " · " + it) }
                ?: CardFact(Res.string.card_queen_unreviewed, signedMark(last.points))
        },
        role?.authorities?.takeIf { it.isNotEmpty() }?.let { CardFact(Res.string.places_child_authority, it.map { a -> a.name }.sorted().joinToString(", ")) },
        role?.capabilitiesRequired?.takeIf { it.isNotEmpty() }?.let { CardFact(Res.string.card_fact_needs, it.map { c -> c.name }.sorted().joinToString(", ")) },
        role?.toolCeiling?.takeIf { it.isNotEmpty() }?.let { CardFact(Res.string.places_child_tools, it.sorted().joinToString(", ")) },
        role?.preferredProviderId?.let { CardFact(Res.string.card_fact_prefers, it.value) },
    )
    val stepLines = listOfNotNull(
        taskRun?.attempt?.takeIf { it > 1 }?.let { CardFact(Res.string.card_fact_attempt, it.toString()) },
        needs?.tokensSpent?.let { CardFact(Res.string.card_fact_tokens, it.toString()) },
        taskRun?.artifacts?.size?.takeIf { it > 0 }?.let { CardFact(Res.string.card_fact_made, it.toString(), if (it == 1) Res.string.card_artifact_one else Res.string.card_artifact_many) },
    )
    val edit = role?.let {
        RoleEditFacts(
            it.id.value, it.keeperInstructions, it.preferredProviderId?.value,
            agent = it.executionSource == com.hereliesaz.geministrator.domain.RoleExecutionSource.Agent,
        )
    }
    val collaboration = com.hereliesaz.geministrator.workflow.creatureCollaboration(roleId?.value, peerEvents).takeUnless { it.isEmpty }
    return CreatureCardFacts(
        measures, roleLines, stepLines, edit, collaboration, inDispute,
        sourceFever = readSourceFever(run, reports, usualPace)[taskId], leftOut = reportedLeftOut(run, reports)[taskId].orEmpty(),
        bornOfPoor = role?.hatchedFromRunId?.let { it in swarmMarks.keeperPoor } == true,
        mood = creatureMood(taskRun, needs),
    )
}

/** A memory note the creature is linked to: one it was given (Read) or one its finish produced (Wrote). */
internal data class MemoryNoteRef(val id: String, val title: String, val wrote: Boolean)

/**
 * The notes a creature is linked to by the run's own records (nothing inferred): the notes its finish released ([RunSignals.released], through
 * the episodes its task run made) and the notes the packer delivered to its model, as the provider reported them ([RunSignals.uses]).
 * A note it both wrote and was given counts once, as written. Only notes the memory network holds are listed.
 */
internal fun memoryNoteRefs(
    taskId: String, signals: RunSignals, made: List<com.hereliesaz.geministrator.memory.WebHead>, givenTitles: Map<String, String>,
): List<MemoryNoteRef> {
    val id = TaskDefinitionId(taskId)
    val titles = made.associate { it.id to it.title }
    val wrote = signals.released[id].orEmpty()
    val read = signals.uses.filter { it.task == id && it.sporeId !in wrote }.map { it.sporeId }
    return (wrote.sorted().map { it to true } + read.sorted().map { it to false })
        .mapNotNull { (note, written) -> (titles[note] ?: givenTitles[note])?.let { MemoryNoteRef(note, it, written) } }
        .distinctBy { it.id }
}

/** The card's tabs: Overview always; Steps only once the step has something to say; Role only where the role can be edited; Memory only with notes. */
internal enum class CardTab(val title: org.jetbrains.compose.resources.StringResource) {
    Overview(Res.string.card_tab_overview), Steps(Res.string.card_tab_steps), Role(Res.string.card_tab_role), Memory(Res.string.card_tab_memory),
}

internal fun cardTabs(facts: CreatureCardFacts, canEdit: Boolean = false, hasNotes: Boolean = false): List<CardTab> =
    listOfNotNull(
        CardTab.Overview, CardTab.Steps.takeIf { facts.stepLines.isNotEmpty() }, CardTab.Role.takeIf { canEdit && facts.edit != null },
        CardTab.Memory.takeIf { hasNotes },
    )

private const val MAX_NOTES_SHOWN = 12

private val cardSerif: TextStyle @Composable get() = TextStyle(fontFamily = hudSerif(), fontSize = 16.sp, color = HudInk)

/** Tabs stood one above another down the side of a dialog, the open one marked by a rule at its edge; the content goes beside them. */
@Composable
internal fun <T> SideTabRail(tabs: List<T>, shown: T, label: @Composable (T) -> String, modifier: Modifier = Modifier, tag: (T) -> String? = { null }, onPick: (T) -> Unit) {
    Column(modifier.width(IntrinsicSize.Max), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (t in tabs) Row((tag(t)?.let { Modifier.testTag(it) } ?: Modifier).fillMaxWidth().heightIn(min = 48.dp).selectable(selected = t == shown, role = Role.Tab) { onPick(t) }, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(1.dp).height(20.dp).background(if (t == shown) HudInk else androidx.compose.ui.graphics.Color.Transparent))
            Text(label(t).uppercase(), style = hudCaps(10, if (t == shown) HudInk else HudDim), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/**
 * The tabs rail and the open tab's content, under the card's header. Only the actions waiting on the keeper stay below on every tab; running
 * again and assigning work belong to Overview.
 */
@Composable
internal fun CreatureCardBody(card: HudCard, c: HudCommands, startOn: CardTab = CardTab.Overview) {
    val editor = LocalRoleEditor.current
    val tabs = cardTabs(card.facts, canEdit = editor != null, hasNotes = card.notes.isNotEmpty())
    var tab by remember(card.id) { mutableStateOf(startOn) }
    val shown = tab.takeIf { it in tabs } ?: CardTab.Overview
    // Held here so a look at another tab keeps what was typed. Keyed to the creature: it is never sent to the next one selected.
    val assign = remember(card.id) { AssignDraft() }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
    if (tabs.size > 1) { SideTabRail(tabs, shown, { stringResource(it.title) }) { tab = it }; Spacer(Modifier.width(14.dp)) }
    Column(Modifier.weight(1f)) {
    Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(1.dp).background(HudLine))
    when (shown) {
        CardTab.Overview -> {
            if (card.description.isNotBlank()) Text(card.description, style = TextStyle(fontFamily = hudSerif(FontWeight.Normal), fontSize = 17.sp, color = HudInk.copy(alpha = .9f)), modifier = Modifier.padding(vertical = 14.dp))
            CardLine(stringResource(Res.string.card_line_state)) {
                Box(Modifier.width(7.dp).height(7.dp).background(card.stateColor, androidx.compose.ui.graphics.RectangleShape)); Spacer(Modifier.width(8.dp))
                Text(card.state, style = cardSerif)
            }
            // What it last said runs long, so it stacks under its name: beside it, the name was squeezed to a letter a line.
            if (card.focus.isNotBlank()) Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(HudLine))
                Text(stringResource(Res.string.card_focus), style = TextStyle(fontFamily = hudSerif(), fontSize = 16.sp, color = HudDim), modifier = Modifier.padding(top = 9.dp))
                Text(card.focus, style = cardSerif, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp, bottom = 9.dp))
            }
            CardLine(stringResource(Res.string.card_collaboration)) { Text(stringResource(Res.string.card_linked, card.linked), style = cardSerif) }
            // The peer notes actually seen to and from its role: counts of what happened, nothing about how well.
            card.facts.collaboration?.let { c ->
                CardLine(stringResource(Res.string.card_peer_notes)) {
                    Text(stringResource(Res.string.card_peer_notes_line, c.sent, c.answered, c.refused, c.unconfirmed, c.received, c.waitingForIt), style = cardSerif)
                }
                if (c.calledIn > 0) CardLine(stringResource(Res.string.card_called_in)) { Text(c.calledIn.toString(), style = cardSerif) }
            }
            if (card.facts.bornOfPoor) Text(stringResource(Res.string.born_of_poor), style = cardSerif, modifier = Modifier.padding(vertical = 6.dp))
            if (card.facts.inDispute) CardLine(stringResource(Res.string.card_dispute)) { Text(stringResource(Res.string.card_dispute_settling), style = cardSerif) }
            card.facts.sourceFever?.let { fever ->
                CardLine(stringResource(Res.string.card_source_fever)) {
                    Text(stringResource(if (fever == SourceFever.Slow) Res.string.card_source_slow else Res.string.card_source_failing), style = cardSerif)
                }
            }
            // Up to five kinds run long, so they stack under their name, as what it last said does.
            if (card.facts.leftOut.isNotEmpty()) Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(HudLine))
                Text(stringResource(Res.string.card_left_out), style = TextStyle(fontFamily = hudSerif(), fontSize = 16.sp, color = HudDim), modifier = Modifier.padding(top = 9.dp))
                Text(card.facts.leftOut.entries.sortedBy { it.key }.map { (kind, count) -> stringResource(Res.string.card_left_out_line, stringResource(kind.label()), count) }.joinToString(", "), style = cardSerif, modifier = Modifier.padding(top = 2.dp, bottom = 9.dp))
            }
            if (card.facts.measures.isNotEmpty() || card.facts.roleLines.isNotEmpty()) {
                Text(stringResource(Res.string.card_capabilities), style = TextStyle(fontFamily = hudSerif(), fontSize = 20.sp, color = HudInk), modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                card.facts.measures.forEach { Measure(it) }
                // What the role is made of runs long, so its line stacks: the name over the text, not squeezed beside it.
                card.facts.roleLines.forEach { (labelRes, text) ->
                    Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp)) {
                        Text(stringResource(labelRes), style = TextStyle(fontFamily = hudSerif(), fontSize = 16.sp, color = HudDim))
                        Text(text.replace(Regex("(?<=[a-z])(?=[A-Z])"), " "), style = cardSerif)
                    }
                }
            }
            if (card.canRerun && c.rerun != null) {
                Spacer(Modifier.height(12.dp))
                HudAction(stringResource(Res.string.card_rerun), { c.rerun.invoke() }, glyph = HudGlyph.Play, tag = "card-rerun")
            }
            if (card.held != null && c.hold != null) {
                Spacer(Modifier.height(12.dp))
                HudAction(stringResource(if (card.held) Res.string.card_release_output else Res.string.card_hold_output), { c.hold.invoke(!card.held) }, tag = "card-hold")
                Text(stringResource(if (card.held) Res.string.card_output_held else Res.string.card_output_hold_note), style = deviceDim)
            }
            if (card.canFork && c.fork != null) {
                Spacer(Modifier.height(12.dp))
                HudAction(stringResource(Res.string.card_fork), { c.fork.invoke() }, glyph = HudGlyph.Tree, tag = "card-fork")
            }
            if (card.verbs.isNotEmpty() && c.reshape != null) PlaceInHive(card.verbs, c.reshape)
            if (card.canMessage && c.message != null) AssignWork(assign, c.message)
        }
        CardTab.Steps -> card.facts.stepLines.forEach { fact -> CardLine(stringResource(fact.label)) { Text(fact.valueRes?.let { stringResource(it, fact.value) } ?: fact.value, style = cardSerif) } }
        CardTab.Role -> if (editor != null) card.facts.edit?.let { RoleEditor(it, editor) }
        CardTab.Memory -> Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            card.notes.take(MAX_NOTES_SHOWN).forEach { note ->
                TapItem({ c.openNote(note.id) }, note.title, tag = "card-note-${note.id}") {
                    Text(note.title, style = cardSerif.copy(fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(if (note.wrote) Res.string.card_note_wrote else Res.string.card_note_read), style = hudCaps(9))
                }
            }
            if (card.notes.size > MAX_NOTES_SHOWN) Text(stringResource(Res.string.card_more_notes, card.notes.size - MAX_NOTES_SHOWN), style = hudCaps(9), modifier = Modifier.padding(top = 4.dp))
        }
    }
    }
    }
    if (card.actions.isNotEmpty()) {
        Spacer(Modifier.height(16.dp))
        Text(stringResource(Res.string.card_needs_you), style = TextStyle(fontFamily = hudSerif(), fontSize = 20.sp, color = HudInk))
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { card.actions.forEach { ActionButton(it, c) } }
    }
}

/** The verbs of a creature's place in its hive. A hive that runs is not reshaped, so each works on a copy, and the words say so. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PlaceInHive(verbs: List<HiveVerb>, reshape: (HiveVerb) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text(stringResource(Res.string.card_reshape), style = TextStyle(fontFamily = hudSerif(), fontSize = 20.sp, color = HudInk))
        Text(stringResource(Res.string.card_reshape_lead), style = deviceDim, modifier = Modifier.padding(bottom = 6.dp))
        androidx.compose.foundation.layout.FlowRow {
            for (verb in verbs) HudAction(stringResource(verb.label()), { reshape(verb) }, tag = "card-hive-${verb.name.lowercase()}")
        }
    }
}

private fun HiveVerb.label(): org.jetbrains.compose.resources.StringResource = when (this) {
    HiveVerb.Connect -> Res.string.card_connect
    HiveVerb.Bud -> Res.string.card_bud
    HiveVerb.Release -> Res.string.card_release
    HiveVerb.Open -> Res.string.hive_edit_open
}

/** What is being typed for one creature, and whether it was sent. */
private class AssignDraft {
    var text by mutableStateOf("")
    var sent by mutableStateOf(false)
}

/** Words for a working creature: what to do next, sent to its live session. Kept in the field only until sent, and not sent empty. */
@Composable
private fun AssignWork(draft: AssignDraft, send: (String) -> Unit) {
    fun go() { val words = draft.text.trim(); if (words.isNotEmpty()) { send(words); draft.text = ""; draft.sent = true } }
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text(stringResource(Res.string.card_assign), style = TextStyle(fontFamily = hudSerif(), fontSize = 20.sp, color = HudInk))
        HudField(draft.text, { draft.text = it.take(MAX_ASSIGN_CHARS); draft.sent = false }, stringResource(Res.string.card_assign_hint), stringResource(Res.string.card_assign_field), onSend = ::go)
        if (draft.text.isNotBlank()) HudAction(stringResource(Res.string.card_send), ::go, glyph = HudGlyph.Arrow, tag = "card-assign")
        if (draft.sent) Text(stringResource(Res.string.card_sent), style = hudCaps(9), modifier = Modifier.padding(top = 4.dp))
    }
}

/** The longest message sent to a creature at once. */
internal const val MAX_ASSIGN_CHARS = 4_000

/**
 * The card on a phone, tablet or the web: a plain sheet over the rail. It has no handle: it is as tall as its content and, when the room above
 * the prompts is less, scrolls inside what it is given (the parent bounds it), so it shrinks or fills with the other dialogs and the chat.
 */
@Composable
internal fun CreatureCardSheet(card: HudCard, c: HudCommands, modifier: Modifier = Modifier, body: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().sheetHeight().dialogSurface(moodWash(card.facts.mood)).scrollWithArrows().padding(DIALOG_PAD)) { body() }
}

@Composable
private fun CardLine(label: String, content: @Composable () -> Unit) {
    SectionItem {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = TextStyle(fontFamily = hudSerif(), fontSize = 16.sp, color = HudDim), modifier = Modifier.weight(1f))
            content()
        }
    }
}

/** A name, a thin bar to its value out of 100, the value, and (where the app has one) the word for where it sits. */
@Composable
private fun Measure(m: CardMeasure) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(m.label), style = TextStyle(fontFamily = hudSerif(), fontSize = 16.sp, color = HudDim), modifier = Modifier.weight(1f))
        Box(Modifier.width(92.dp).height(3.dp).background(HudLine)) {
            Box(Modifier.width((92 * m.value.coerceIn(0, 100) / 100f).dp).height(3.dp).background(HudInk))
        }
        Text(m.value.toString(), style = TextStyle(fontFamily = hudSerif(), fontSize = 16.sp, color = HudInk), modifier = Modifier.width(46.dp).padding(start = 8.dp), maxLines = 1, softWrap = false)
    }
    if (m.word.isNotBlank()) Text(m.word.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").uppercase(), style = hudCaps(9), modifier = Modifier.padding(bottom = 2.dp))
}

/** The keeper's standing instructions for the role and the Source it prefers (Keep is drawn once something differs), then the pages of [RoleWorkbenchPages]. */
@Composable
private fun RoleEditor(edit: RoleEditFacts, editor: RoleEditActions) {
    var text by remember(edit) { mutableStateOf(edit.keeperInstructions) }
    var provider by remember(edit) { mutableStateOf(edit.preferredProviderId) }
    var outcome by remember(edit) { mutableStateOf<Boolean?>(null) }
    val scope = rememberLoggedScope()
    val changed = text.trim() != edit.keeperInstructions || provider != edit.preferredProviderId
    // While one of the pages below is open it has the tab to itself; what was typed here waits.
    val page = remember(edit.roleId) { mutableStateOf<String?>(null) }
    if (page.value == null) Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(stringResource(Res.string.card_instructions), style = TextStyle(fontFamily = hudSerif(), fontSize = 20.sp, color = HudInk))
        HudField(text, { text = it.take(com.hereliesaz.geministrator.domain.KeeperInstructions.MAX_CHARS); outcome = null }, stringResource(Res.string.card_role_hint), stringResource(Res.string.card_role_field))
        if (edit.agent) Text(stringResource(Res.string.card_works_with), style = TextStyle(fontFamily = hudSerif(), fontSize = 20.sp, color = HudInk), modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
        if (edit.agent) (listOf<Pair<String?, String>>(null to stringResource(Res.string.card_any_source)) + editor.providers.map { it.first to it.second }).forEach { (id, name) ->
            ChoiceItem(provider == id, { provider = id; outcome = null }, name, tag = "role-source-${id ?: "any"}") {
                Text(name, style = TextStyle(fontFamily = hudSerif(if (provider == id) FontWeight.Bold else FontWeight.Medium), fontSize = 17.sp, color = HudInk))
            }
        }
        Text(stringResource(Res.string.card_applies_later), style = hudCaps(9), modifier = Modifier.padding(top = 6.dp))
        if (changed) HudAction(stringResource(Res.string.card_keep), {
            scope.launch { outcome = runCatching { editor.save(edit.roleId, text.trim(), provider) }.getOrDefault(false) }
        }, glyph = HudGlyph.Check, tag = "role-keep")
        when (outcome) {
            true -> Text(stringResource(Res.string.card_kept), style = hudCaps(9))
            false -> Text(stringResource(Res.string.card_not_kept), style = hudCaps(9))
            null -> Unit
        }
    }
    editor.bench?.let { RoleWorkbenchPages(edit.roleId, it, page) }
}
