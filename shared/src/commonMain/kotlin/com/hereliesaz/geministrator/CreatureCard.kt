package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.card_artifact_many
import com.hereliesaz.geministrator.resources.card_artifact_one
import com.hereliesaz.geministrator.resources.card_fact_attempt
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
import com.hereliesaz.geministrator.resources.card_measure_reserve
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.hereliesaz.geministrator.resources.card_focus
import com.hereliesaz.geministrator.resources.card_capabilities
import com.hereliesaz.geministrator.resources.card_rerun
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
import com.hereliesaz.geministrator.resources.card_body
import com.hereliesaz.geministrator.resources.card_linked
import com.hereliesaz.geministrator.resources.card_peer_notes
import com.hereliesaz.geministrator.resources.card_peer_notes_line
import com.hereliesaz.geministrator.resources.card_more_notes
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.places_child_tools
import com.hereliesaz.geministrator.resources.places_child_authority
import com.hereliesaz.geministrator.resources.hud_cd_card_sheet
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.background
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import com.hereliesaz.geministrator.resources.card_open_sheet
import com.hereliesaz.geministrator.resources.card_shut_sheet
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.hereliesaz.geministrator.domain.BuiltInRoles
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
)

/** The role's fields the keeper may set: its standing instructions and the Source it prefers (null: any). */
internal data class RoleEditFacts(val roleId: String, val keeperInstructions: String, val preferredProviderId: String?)

/** What editing a role needs from the app: the Sources there are to choose from, and the save (false when it could not be kept). */
internal class RoleEditActions(
    val providers: List<Pair<String, String>>,
    val save: suspend (roleId: String, keeperInstructions: String, preferredProviderId: String?) -> Boolean,
)

internal val LocalRoleEditor = androidx.compose.runtime.staticCompositionLocalOf<RoleEditActions?> { null }

internal fun creatureCardFacts(
    run: WorkflowRun, taskId: String, roles: Collection<RoleDefinition>, reports: List<ProviderUsageRecorded>,
    echo: Map<RoleDefinitionId, Int>, trophic: Map<RoleDefinitionId, Int>, traits: Map<RoleDefinitionId, OperationalTraits>,
    peerEvents: List<com.hereliesaz.geministrator.workflow.CognitiveEvent> = emptyList(),
): CreatureCardFacts {
    val definition = run.definitionSnapshot ?: return CreatureCardFacts()
    val id = TaskDefinitionId(taskId)
    val needs = creatureNeeds(id, definition, run, roles, reports, echo, trophic, traits)
    val taskRun = run.taskRuns[id]
    val roleId = taskRun?.assignedRoleId ?: definition.tasks.firstOrNull { it.id == id }?.roleId
    val role = roleId?.let { r -> run.roleSnapshot.firstOrNull { it.id == r } ?: BuiltInRoles.all.firstOrNull { it.id == r } }
    val measures = listOfNotNull(
        needs?.let { CardMeasure(Res.string.card_measure_integrity, it.integrity, "") },
        needs?.echoHundredths?.let { CardMeasure(Res.string.card_measure_echo, (it / 100).coerceIn(0, 100), echoStateOf(it / 100).name) },
        needs?.trophicHundredths?.let { CardMeasure(Res.string.card_measure_reserve, (it / 100).coerceIn(0, 100), trophicStateOf(it).name) },
        needs?.budget?.let { CardMeasure(Res.string.card_measure_budget, it.coerceIn(0, 100), "") },
    )
    val roleLines = listOfNotNull(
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
    val edit = role?.takeIf { it.executionSource == com.hereliesaz.geministrator.domain.RoleExecutionSource.Agent }
        ?.let { RoleEditFacts(it.id.value, it.keeperInstructions, it.preferredProviderId?.value) }
    val collaboration = com.hereliesaz.geministrator.workflow.creatureCollaboration(roleId?.value, peerEvents).takeUnless { it.isEmpty }
    return CreatureCardFacts(measures, roleLines, stepLines, edit, collaboration)
}

/** A memory note the creature is linked to: one it was given (Read) or one its finish produced (Wrote). */
internal data class MemoryNoteRef(val id: String, val title: String, val wrote: Boolean)

/**
 * The notes a creature is linked to by the run's own records (nothing inferred): the notes its finish released ([releasedSpores], through
 * the episodes its task run made) and the notes the packer delivered to its model, as the provider reported them ([reportedMemoryReads]).
 * A note it both wrote and was given counts once, as written. Only notes the memory network holds are listed.
 */
internal fun memoryNoteRefs(
    run: WorkflowRun, taskId: String, reports: List<ProviderUsageRecorded>,
    episodes: List<com.hereliesaz.geministrator.memory.MemoryEpisode>, nodes: List<com.hereliesaz.geministrator.memory.WebNode>,
    notes: Map<String, com.hereliesaz.geministrator.memory.WebNote>,
): List<MemoryNoteRef> {
    val id = TaskDefinitionId(taskId)
    val wrote = run.taskRuns[id]?.let { releasedSpores(it, episodes, nodes) }.orEmpty()
    val read = reportedMemoryReads(run, reports)[id].orEmpty().mapNotNull(::sporeIdOfAddress).filter { it !in wrote }
    return (wrote.sorted().map { it to true } + read.sorted().map { it to false })
        .mapNotNull { (note, written) -> notes[note]?.let { MemoryNoteRef(note, it.node.title, written) } }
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
internal fun <T> SideTabRail(tabs: List<T>, shown: T, label: @Composable (T) -> String, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    Column(modifier.width(IntrinsicSize.Max), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (t in tabs) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = t == shown, role = Role.Tab) { onPick(t) }, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(1.dp).height(20.dp).background(if (t == shown) HudInk else androidx.compose.ui.graphics.Color.Transparent))
            Text(label(t).uppercase(), style = hudCaps(10, if (t == shown) HudInk else HudDim), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** The tabs rail and the open tab's content, under the card's header. The actions waiting on the keeper stay below on every tab. */
@Composable
internal fun CreatureCardBody(card: HudCard, c: HudCommands, startOn: CardTab = CardTab.Overview) {
    val editor = LocalRoleEditor.current
    val tabs = cardTabs(card.facts, canEdit = editor != null, hasNotes = card.notes.isNotEmpty())
    var tab by remember(card.id) { mutableStateOf(startOn) }
    val shown = tab.takeIf { it in tabs } ?: CardTab.Overview
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
    if (tabs.size > 1) { SideTabRail(tabs, shown, { stringResource(it.title) }) { tab = it }; Spacer(Modifier.width(14.dp)) }
    Column(Modifier.weight(1f)) {
    Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(1.dp).background(HudLine))
    when (shown) {
        CardTab.Overview -> {
            if (card.description.isNotBlank()) Text(card.description, style = TextStyle(fontFamily = hudSerif(FontWeight.Normal), fontSize = 17.sp, color = HudInk.copy(alpha = .9f)), modifier = Modifier.padding(vertical = 14.dp))
            CardLine(stringResource(Res.string.card_line_state)) {
                Box(Modifier.width(7.dp).height(7.dp).background(card.stateColor, androidx.compose.foundation.shape.CircleShape)); Spacer(Modifier.width(8.dp))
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
        }
        CardTab.Steps -> card.facts.stepLines.forEach { fact -> CardLine(stringResource(fact.label)) { Text(fact.valueRes?.let { stringResource(it, fact.value) } ?: fact.value, style = cardSerif) } }
        CardTab.Role -> if (editor != null) card.facts.edit?.let { RoleEditor(it, editor) }
        CardTab.Memory -> Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            card.notes.take(MAX_NOTES_SHOWN).forEach { note ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { c.openNote(note.id) }, verticalAlignment = Alignment.CenterVertically) {
                    Text(note.title, style = cardSerif.copy(fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(stringResource(if (note.wrote) Res.string.card_note_wrote else Res.string.card_note_read), style = hudCaps(9), modifier = Modifier.padding(start = 10.dp))
                }
            }
            if (card.notes.size > MAX_NOTES_SHOWN) Text(stringResource(Res.string.card_more_notes, card.notes.size - MAX_NOTES_SHOWN), style = hudCaps(9), modifier = Modifier.padding(top = 4.dp))
        }
    }
    }
    }
    if (card.canRerun && c.rerun != null) {
        Spacer(Modifier.height(12.dp))
        HudAction(stringResource(Res.string.card_rerun), { c.rerun.invoke() }, glyph = HudGlyph.Play, tag = "card-rerun")
    }
    if (card.canMessage && c.message != null) AssignWork(c.message)
    if (card.actions.isNotEmpty()) {
        Spacer(Modifier.height(16.dp))
        Text(stringResource(Res.string.card_needs_you), style = TextStyle(fontFamily = hudSerif(), fontSize = 20.sp, color = HudInk))
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { card.actions.forEach { ActionButton(it, c) } }
    }
}

/** Words for a working creature: what to do next, sent to its live session. Kept in the field only until sent, and not sent empty. */
@Composable
private fun AssignWork(send: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }
    fun go() { val words = text.trim(); if (words.isNotEmpty()) { send(words); text = ""; sent = true } }
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text(stringResource(Res.string.card_assign), style = TextStyle(fontFamily = hudSerif(), fontSize = 20.sp, color = HudInk))
        HudField(text, { text = it.take(MAX_ASSIGN_CHARS); sent = false }, stringResource(Res.string.card_assign_hint), stringResource(Res.string.card_assign_field), onSend = ::go)
        if (text.isNotBlank()) HudAction(stringResource(Res.string.card_send), ::go, glyph = HudGlyph.Arrow, tag = "card-assign")
        if (sent) Text(stringResource(Res.string.card_sent), style = hudCaps(9), modifier = Modifier.padding(top = 4.dp))
    }
}

/** The longest message sent to a creature at once. */
internal const val MAX_ASSIGN_CHARS = 4_000

/**
 * The card on a phone, tablet or the web, as in the keeper's mockup: a sheet over the rail with a drag handle. Shut it is a peek (the name,
 * what it is, a chevron); sweep the handle left, or tap it, and it opens to the whole card, and sweep right shuts it again. A creature that waits
 * on the keeper opens already, so what it asks is never hidden.
 */
@Composable
internal fun CreatureCardSheet(card: HudCard, c: HudCommands, modifier: Modifier = Modifier, body: @Composable () -> Unit) {
    var expanded by remember(card.id) { mutableStateOf(card.actions.isNotEmpty()) }
    Column(modifier.fillMaxWidth().frosted(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))) {
        val sheetName = stringResource(Res.string.hud_cd_card_sheet)
        val openLabel = stringResource(Res.string.card_open_sheet)
        val shutLabel = stringResource(Res.string.card_shut_sheet)
        Box(
            // Sweep the handle sideways: left opens the card, right shuts it. A vertical drag is never taken here, so it scrolls the card.
            Modifier.fillMaxWidth().sideSwipe(follow = false) { side -> if (side == SwipeSide.Left) expanded = true else if (side == SwipeSide.Right) expanded = false }
                .heightIn(min = 48.dp).clickable(onClickLabel = sheetName, role = Role.Button) { expanded = !expanded }
                .semantics {
                    contentDescription = sheetName
                    customActions = listOf(
                        CustomAccessibilityAction(openLabel) { expanded = true; true },
                        CustomAccessibilityAction(shutLabel) { expanded = false; true },
                    )
                },
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.width(40.dp).height(4.dp).background(HudDim.copy(alpha = .6f), androidx.compose.foundation.shape.RoundedCornerShape(2.dp))) }
        if (expanded) {
            Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).scrollWithArrows().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) { body() }
        } else {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = true }.padding(start = 20.dp, end = 16.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(card.title, style = TextStyle(fontFamily = hudSerif(), fontSize = 24.sp, color = HudInk), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(card.subtitle.uppercase(), style = hudCaps(9), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (card.description.isNotBlank()) Text(
                    card.description, style = TextStyle(fontFamily = hudSerif(FontWeight.Normal, italic = true), fontSize = 15.sp, color = HudInk.copy(alpha = .85f)),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1.3f).padding(horizontal = 12.dp),
                )
                Glyph(HudGlyph.Chevron, 16.dp, HudDim)
            }
        }
    }
}

@Composable
private fun CardLine(label: String, content: @Composable () -> Unit) {
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(HudLine))
        Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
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

/** The role's two settings: the keeper's standing instructions and the Source it prefers. Keep is drawn once something differs. */
@Composable
private fun RoleEditor(edit: RoleEditFacts, editor: RoleEditActions) {
    var text by remember(edit) { mutableStateOf(edit.keeperInstructions) }
    var provider by remember(edit) { mutableStateOf(edit.preferredProviderId) }
    var outcome by remember(edit) { mutableStateOf<Boolean?>(null) }
    val scope = rememberLoggedScope()
    val changed = text.trim() != edit.keeperInstructions || provider != edit.preferredProviderId
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(stringResource(Res.string.card_instructions), style = TextStyle(fontFamily = hudSerif(), fontSize = 20.sp, color = HudInk))
        HudField(text, { text = it.take(com.hereliesaz.geministrator.domain.KeeperInstructions.MAX_CHARS); outcome = null }, stringResource(Res.string.card_role_hint), stringResource(Res.string.card_role_field))
        Text(stringResource(Res.string.card_works_with), style = TextStyle(fontFamily = hudSerif(), fontSize = 20.sp, color = HudInk), modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
        (listOf<Pair<String?, String>>(null to stringResource(Res.string.card_any_source)) + editor.providers.map { it.first to it.second }).forEach { (id, name) ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { provider = id; outcome = null }, verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = if (provider == id) HudInk else HudDim), modifier = Modifier.weight(1f))
                if (provider == id) Glyph(HudGlyph.Check, 16.dp)
            }
        }
        Text(stringResource(Res.string.card_applies_later), style = hudCaps(9), modifier = Modifier.padding(top = 6.dp))
        BodyChooser(edit.roleId)
        if (changed) HudAction(stringResource(Res.string.card_keep), {
            scope.launch { outcome = runCatching { editor.save(edit.roleId, text.trim(), provider) }.getOrDefault(false) }
        }, glyph = HudGlyph.Check, tag = "role-keep")
        when (outcome) {
            true -> Text(stringResource(Res.string.card_kept), style = hudCaps(9))
            false -> Text(stringResource(Res.string.card_not_kept), style = hudCaps(9))
            null -> Unit
        }
    }
}

/** Which creature this role's agents wear: the keeper's choice from the stable, never the role's own. Applies at once; nothing else is touched. */
@Composable
private fun BodyChooser(roleId: String) {
    val stable = LocalStable.current ?: return
    val role = RoleDefinitionId(roleId)
    val state = stable.stable()
    if (state.starter == null) return
    val worn = state.creatureOf(role)
    Text(stringResource(Res.string.card_body), style = TextStyle(fontFamily = hudSerif(), fontSize = 20.sp, color = HudInk), modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
    heldCreatures(state, stable.catalog(), role).forEach { creature ->
        StableCreatureRow(creature, chosen = creature.key == worn, enabled = creature.count != 0, tag = "body-${creature.key}") { stable.assign(roleId, creature.key) }
    }
}
