package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.rowlead_offers
import com.hereliesaz.geministrator.resources.rowlead_formation
import com.hereliesaz.geministrator.resources.rowlead_formed
import com.hereliesaz.geministrator.resources.rowlead_replay
import com.hereliesaz.geministrator.resources.rowlead_library
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettings
import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.FormedSequence
import com.hereliesaz.geministrator.memory.procedural.HabitInvocation
import com.hereliesaz.geministrator.memory.procedural.HabitOffers
import com.hereliesaz.geministrator.memory.procedural.ProcedureDeliberationOutcome
import com.hereliesaz.geministrator.memory.procedural.ProcedurePattern
import com.hereliesaz.geministrator.memory.procedural.ReplayStatus
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.hereliesaz.geministrator.memory.procedural.HabitFormationSettings
import com.hereliesaz.geministrator.resources.habits_replay_restarted
import com.hereliesaz.geministrator.resources.habits_formation_line
import com.hereliesaz.geministrator.resources.habits_formation_runs_less
import com.hereliesaz.geministrator.resources.habits_formation_runs_more
import com.hereliesaz.geministrator.resources.habits_formation_share_less
import com.hereliesaz.geministrator.resources.habits_formation_share_more
import com.hereliesaz.geministrator.resources.habits_formation_window_less
import com.hereliesaz.geministrator.resources.habits_formation_window_more
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.habits_add_failed
import com.hereliesaz.geministrator.resources.habits_add_to
import com.hereliesaz.geministrator.resources.habits_added
import com.hereliesaz.geministrator.resources.habits_alternative_hint
import com.hereliesaz.geministrator.resources.habits_alternative_label
import com.hereliesaz.geministrator.resources.habits_alternative_operation_hint
import com.hereliesaz.geministrator.resources.habits_alternative_operation_label
import com.hereliesaz.geministrator.resources.habits_continued_approve
import com.hereliesaz.geministrator.resources.habits_continued_off
import com.hereliesaz.geministrator.resources.habits_continued_on
import com.hereliesaz.geministrator.resources.habits_continued_revoke
import com.hereliesaz.geministrator.resources.habits_replay_text_ready
import com.hereliesaz.geministrator.resources.habits_approve
import com.hereliesaz.geministrator.resources.habits_candidate_bad_name
import com.hereliesaz.geministrator.resources.habits_candidate_name_hint
import com.hereliesaz.geministrator.resources.habits_candidate_name_label
import com.hereliesaz.geministrator.resources.habits_candidate_refused
import com.hereliesaz.geministrator.resources.habits_candidate_save
import com.hereliesaz.geministrator.resources.habits_candidate_saved
import com.hereliesaz.geministrator.resources.habits_close
import com.hereliesaz.geministrator.resources.habits_discover
import com.hereliesaz.geministrator.resources.habits_export
import com.hereliesaz.geministrator.resources.habits_export_done
import com.hereliesaz.geministrator.resources.habits_export_no_folder
import com.hereliesaz.geministrator.resources.habits_export_unavailable
import com.hereliesaz.geministrator.resources.habits_failed
import com.hereliesaz.geministrator.resources.habits_find_hint
import com.hereliesaz.geministrator.resources.habits_find_label
import com.hereliesaz.geministrator.resources.habits_flag
import com.hereliesaz.geministrator.resources.habits_import
import com.hereliesaz.geministrator.resources.habits_import_cancel
import com.hereliesaz.geministrator.resources.habits_import_confirm
import com.hereliesaz.geministrator.resources.habits_import_done
import com.hereliesaz.geministrator.resources.habits_import_failed
import com.hereliesaz.geministrator.resources.habits_import_unavailable
import com.hereliesaz.geministrator.resources.habits_import_yes
import com.hereliesaz.geministrator.resources.habits_lead
import com.hereliesaz.geministrator.resources.habits_library_lead
import com.hereliesaz.geministrator.resources.habits_library_title
import com.hereliesaz.geministrator.resources.habits_no_authored
import com.hereliesaz.geministrator.resources.habits_no_match
import com.hereliesaz.geministrator.resources.habits_none
import com.hereliesaz.geministrator.resources.habits_not_recorded
import com.hereliesaz.geministrator.resources.habits_note_hint
import com.hereliesaz.geministrator.resources.habits_note_label
import com.hereliesaz.geministrator.resources.habits_override
import com.hereliesaz.geministrator.resources.habits_pattern_line
import com.hereliesaz.geministrator.resources.habits_pattern_make
import com.hereliesaz.geministrator.resources.habits_pattern_order_only
import com.hereliesaz.geministrator.resources.habits_patterns_none
import com.hereliesaz.geministrator.resources.habits_propose
import com.hereliesaz.geministrator.resources.habits_proposed
import com.hereliesaz.geministrator.resources.habits_recorded
import com.hereliesaz.geministrator.resources.habits_refused
import com.hereliesaz.geministrator.resources.habits_replay_lead
import com.hereliesaz.geministrator.resources.habits_replay_set_aside
import com.hereliesaz.geministrator.resources.habits_replay_step_line
import com.hereliesaz.geministrator.resources.habits_replay_summary
import com.hereliesaz.geministrator.resources.habits_replay_text_line
import com.hereliesaz.geministrator.resources.habits_replay_title
import com.hereliesaz.geministrator.resources.habits_replay_unreadable
import com.hereliesaz.geministrator.resources.habits_replay_unsaved
import com.hereliesaz.geministrator.resources.habits_revoke
import com.hereliesaz.geministrator.resources.habits_sequence_line
import com.hereliesaz.geministrator.resources.habits_sequence_propose
import com.hereliesaz.geministrator.resources.habits_sequences_title
import com.hereliesaz.geministrator.resources.habits_stands
import com.hereliesaz.geministrator.resources.habits_stats
import com.hereliesaz.geministrator.resources.mempanel_bank_none
import com.hereliesaz.geministrator.resources.memhabits_formation_row
import com.hereliesaz.geministrator.resources.memhabits_formed_row
import com.hereliesaz.geministrator.resources.memhabits_offers_row
import com.hereliesaz.geministrator.resources.memhabits_replay_none
import com.hereliesaz.geministrator.resources.habits_unread
import com.hereliesaz.geministrator.resources.habits_words_open
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import com.hereliesaz.geministrator.resources.habits_then

/*
 * Settings > Memory > Habits (docs/architecture/HABITS_AS_MEMORY.md, docs/architecture/PROCEDURAL_MEMORY.md), a row to each screen: the habits
 * offered as steps; the habits and sequences the swarms have formed, with your own words on them; Approve and Revoke for replay; the formation
 * numbers; and the procedure library, a list of patterns found in what the swarms did that you can turn into a candidate, with an export and an
 * import of procedures. Nothing here hides or blocks a habit, and what cannot be read is said, never shown as none. Habit learning is always on.
 */

private val habitsTitle: TextStyle
    @Composable get() = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk)

private enum class HabitWords { Flag, Stands, Override }

/** Runs [read]; null when it went, else the line to show in place of what it could not read. */
private suspend fun unreadLine(read: suspend () -> Unit): String? = try {
    read()
    null
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    getString(Res.string.habits_unread, plainFailureLineOutsideComposition(failure.message))
}

/** The Habits page: rows, each a screen. With no swarm yet, the rows that need one say so and so do their screens. */
@Composable
internal fun MemoryHabitsPanel(keeper: MemoryKeeperActions, offers: HabitOfferActions? = null) {
    val controller = keeper.controller
    val bank = shownBank(controller)
    val revision by controller.webRevision.collectAsState()
    val noSwarm = stringResource(Res.string.mempanel_bank_none)
    val needsSwarm = noSwarm.takeIf { bank == null }

    /** A screen about the shown swarm: it names it, and says so when there is none. */
    @Composable
    fun ofSwarm(content: @Composable (String) -> Unit) {
        if (bank == null) {
            Text(noSwarm, style = deviceDim)
        } else {
            ShownSwarm(controller)
            content(bank)
        }
    }

    SubScreens(
        listOfNotNull(
            offers?.let {
                MenuScreen(stringResource(Res.string.memhabits_offers_row), stringResource(Res.string.rowlead_offers), "memory-page-offers") { HabitOffersPanel(it) }
            },
            MenuScreen(stringResource(Res.string.memhabits_formed_row), needsSwarm ?: stringResource(Res.string.rowlead_formed), "memory-page-habits") {
                ofSwarm { FormedHabits(controller, it, revision) }
            },
            MenuScreen(stringResource(Res.string.habits_replay_title), needsSwarm ?: stringResource(Res.string.rowlead_replay), "memory-page-replay") {
                ofSwarm { ReplayScreen(controller, it, revision) }
            },
            // The formation numbers are yours whatever has formed so far, so they need no swarm.
            MenuScreen(stringResource(Res.string.memhabits_formation_row), stringResource(Res.string.rowlead_formation), "memory-page-formation") { FormationSettingsRows() },
            MenuScreen(stringResource(Res.string.habits_library_title), needsSwarm ?: stringResource(Res.string.rowlead_library), "memory-page-library") {
                ofSwarm { ProcedureLibrary(keeper, controller, it, revision) }
            },
        ),
    )
}

/** The habits and sequences the shown swarm formed, and the steps proposed from them, ready to add to a hive. */
@OptIn(ExperimentalTime::class)
@Composable
private fun FormedHabits(controller: MemoryLayerController, bank: String, revision: Long) {
    val scope = rememberLoggedScope()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.habits_lead), style = deviceDim)

        var refresh by remember { mutableIntStateOf(0) }
        var habits by remember { mutableStateOf<List<FormedHabit>>(emptyList()) }
        var sequences by remember { mutableStateOf<List<FormedSequence>>(emptyList()) }
        // Each habit's facts, worked out by the native core ([MemoryLayerController.habitDescriptions]), by operation.
        var descriptions by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
        var unread by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(bank, revision, refresh) {
            unread = unreadLine {
                habits = controller.formedHabits(bank)
                sequences = controller.formedSequences(bank)
                descriptions = controller.habitDescriptions(bank, Clock.System.now().toEpochMilliseconds())
            }
        }
        var open by remember { mutableStateOf<String?>(null) }
        var message by remember { mutableStateOf<String?>(null) }
        var query by remember { mutableStateOf("") }
        // A proposed task the keeper is looking at, and the swarms of their own it could be added to.
        var proposal by remember { mutableStateOf<List<TaskDefinition>?>(null) }
        val host = LocalWorkflowLibraryHost.current
        var authored by remember { mutableStateOf<List<WorkflowLibraryEntry>>(emptyList()) }
        var unlisted by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(proposal, host) {
            unlisted = null
            authored = if (proposal == null || host == null) {
                emptyList()
            } else {
                var read = emptyList<WorkflowLibraryEntry>()
                // A library that cannot be read is not one with no swarm in it: say why.
                unlisted = unreadLine { read = host.entries() }
                read.filter { it.origin == WorkflowLibraryOrigin.Authored }
            }
        }

        unread?.let { Text(it, style = deviceDim) }
        if (habits.isEmpty()) {
            if (unread == null) Text(stringResource(Res.string.habits_none), style = deviceDim)
        } else {
            val stats = HabitOffers.stats(habits, sequences)
            Text(
                stringResource(Res.string.habits_stats, stats.habits.toString(), stats.offered.toString(), stats.uses.toString(), stats.failedUses.toString()),
                style = deviceDim,
            )
            HudField(query, { query = it }, stringResource(Res.string.habits_find_hint), stringResource(Res.string.habits_find_label))
        }
        val shown = habits.filter { MemoryHabitsPanelLogic.matches(it, query) }
        if (habits.isNotEmpty() && shown.isEmpty()) Text(stringResource(Res.string.habits_no_match), style = deviceDim)

        shown.forEach { habit ->
            SectionItem {
            SelectionContainer { Text(descriptions[habit.operation].orEmpty(), style = deviceDim) }
            if (open != habit.operation) {
                HudAction(stringResource(Res.string.habits_words_open), { open = habit.operation; message = null }, tag = "habit-open-${habit.operation}")
                HudAction(stringResource(Res.string.habits_propose), {
                    scope.launch {
                        val failed = unreadLine {
                            message = when (val result = controller.proposeHabitTask(bank, habit.operation, MemoryHabitsPanelLogic.taskIdFor(habit.operation))) {
                                is HabitInvocation.Result.Proposed -> {
                                    proposal = listOf(result.task)
                                    getString(Res.string.habits_proposed, result.task.name, result.task.objective)
                                }
                                is HabitInvocation.Result.Refused -> {
                                    proposal = null
                                    getString(Res.string.habits_refused, result.reason)
                                }
                            }
                        }
                        if (failed != null) message = failed
                    }
                }, tag = "habit-propose-${habit.operation}")
            } else {
                HabitWordsEditor(
                    onRecord = { kind, note, alternative, alternativeOperation ->
                        scope.launch {
                            val recorded = when (kind) {
                                HabitWords.Flag -> controller.flagHabit(bank, habit.operation, note)
                                HabitWords.Stands -> controller.deliberateHabit(bank, habit.operation, ProcedureDeliberationOutcome.Stands, "keeper", note)
                                HabitWords.Override -> controller.deliberateHabit(
                                    bank, habit.operation, ProcedureDeliberationOutcome.Overrides, "keeper", note,
                                    alternative.ifBlank { null }, alternativeOperation.ifBlank { null },
                                )
                            }
                            message = getString(if (recorded) Res.string.habits_recorded else Res.string.habits_not_recorded)
                            if (recorded) {
                                open = null
                                refresh++
                            }
                        }
                    },
                    onClose = { open = null },
                )
            }
            }
        }

        if (sequences.isNotEmpty()) {
            Text(stringResource(Res.string.habits_sequences_title), style = habitsTitle)
            sequences.forEach { sequence ->
                SectionItem {
                val inOrder = sequence.operations.reduceOrNull { before, next -> stringResource(Res.string.habits_then, before, next) }.orEmpty()
                Text(
                    stringResource(
                        Res.string.habits_sequence_line,
                        inOrder, sequence.runs.toString(), sequence.cleanRuns.toString(),
                    ),
                    style = deviceDim,
                )
                HudAction(stringResource(Res.string.habits_sequence_propose), {
                    message = null
                    when (val result = HabitInvocation.proposeSequence(sequence, habits, "habit")) {
                        is HabitInvocation.SequenceResult.Proposed -> {
                            proposal = result.tasks
                            scope.launch {
                                message = getString(Res.string.habits_proposed,
                                    result.tasks.map { it.name }.reduceOrNull { before, next -> getString(Res.string.habits_then, before, next) }.orEmpty(), result.tasks.first().objective)
                            }
                        }
                        is HabitInvocation.SequenceResult.Refused -> {
                            proposal = null
                            scope.launch { message = getString(Res.string.habits_refused, result.reason) }
                        }
                    }
                }, tag = "habit-sequence-propose-${sequence.operations.first()}")
                }
            }
        }

        message?.let { Text(it, style = deviceDim) }
        val tasks = proposal
        if (tasks != null && host != null) {
            unlisted?.let { Text(it, style = deviceDim) }
            if (authored.isEmpty() && unlisted == null) Text(stringResource(Res.string.habits_no_authored), style = deviceDim)
            authored.forEach { entry ->
                SectionItem {
                HudAction(stringResource(Res.string.habits_add_to, entry.definition.name), {
                    scope.launch {
                        message = try {
                            host.addProposedTasks(entry.definition.id, tasks)
                            proposal = null
                            getString(Res.string.habits_added, tasks.size.toString(), entry.definition.name)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            getString(Res.string.habits_add_failed, plainFailureLineOutsideComposition(error.message))
                        }
                    }
                }, tag = "habit-add-${entry.definition.id.value}")
                }
            }
        }
    }
}

@Composable
private fun HabitWordsEditor(
    onRecord: (kind: HabitWords, note: String, alternative: String, alternativeOperation: String) -> Unit,
    onClose: () -> Unit,
) {
    var note by remember { mutableStateOf("") }
    var alternative by remember { mutableStateOf("") }
    var alternativeOperation by remember { mutableStateOf("") }
    HudField(note, { note = it }, stringResource(Res.string.habits_note_hint), stringResource(Res.string.habits_note_label))
    HudField(alternative, { alternative = it }, stringResource(Res.string.habits_alternative_hint), stringResource(Res.string.habits_alternative_label))
    HudField(
        alternativeOperation, { alternativeOperation = it },
        stringResource(Res.string.habits_alternative_operation_hint), stringResource(Res.string.habits_alternative_operation_label),
    )
    HudAction(stringResource(Res.string.habits_flag), { onRecord(HabitWords.Flag, note, "", "") }, tag = "habit-flag")
    HudAction(stringResource(Res.string.habits_stands), { onRecord(HabitWords.Stands, note, "", "") }, tag = "habit-stands")
    HudAction(stringResource(Res.string.habits_override), { onRecord(HabitWords.Override, note, alternative, alternativeOperation) }, tag = "habit-override")
    HudAction(stringResource(Res.string.habits_close), onClose, tag = "habit-close")
}

@OptIn(ExperimentalTime::class)
@Composable
private fun ReplayScreen(controller: MemoryLayerController, bank: String, revision: Long) {
    var habits by remember(bank) { mutableStateOf<List<FormedHabit>>(emptyList()) }
    var unread by remember(bank) { mutableStateOf<String?>(null) }
    LaunchedEffect(bank, revision) { unread = unreadLine { habits = controller.formedHabits(bank) } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        unread?.let { Text(it, style = deviceDim) }
        ReplayApprovals(habits)
    }
}

/**
 * Approve and Revoke for replay. A text habit the swarm generalised replays without asking until it is revoked. So does a step, except one that
 * handled something that looks like a credential: that one waits behind an approval task each time until its continued use is approved here.
 */
@OptIn(ExperimentalTime::class)
@Composable
private fun ReplayApprovals(habits: List<FormedHabit>) {
    val ledger = HabitReplayHost.ledger
    val state by ledger.state.collectAsState()
    val problem by ledger.problem.collectAsState()
    problem?.let { why ->
        val said = plainFailureLine(why)
        Text(stringResource(if (ledger.readable == null) Res.string.habits_replay_unreadable else Res.string.habits_replay_unsaved, said), style = deviceDim)
    }
    if (ledger.readable == null) return
    val candidates = MemoryHabitsPanelLogic.replayCandidates(habits, state)
    if (state.habits.isEmpty() && candidates.isEmpty()) {
        Text(stringResource(Res.string.memhabits_replay_none), style = deviceDim)
        return
    }
    val misses = state.habits.sumOf { it.matcherMisses } + state.operationMatcherMisses
    Text(stringResource(Res.string.habits_replay_lead), style = deviceDim)
    Text(
        stringResource(
            Res.string.habits_replay_summary,
            MemoryHabitsPanelLogic.approvedCount(habits, state).toString(), state.replays.toString(), state.tokensAvoided.toString(), misses.toString(),
        ),
        style = deviceDim,
    )
    state.habits.forEach { habit ->
        SectionItem {
        val on = habit.status == ReplayStatus.Active
        val status = when {
            habit.status != ReplayStatus.Active -> stringResource(Res.string.habits_replay_set_aside, habit.reason ?: habit.status.name.lowercase())
            habit.lastDeclineAtEpochMillis != null -> stringResource(Res.string.habits_replay_restarted, habit.acceptedSinceDecline.toString(), ledger.formationSettings().minRuns.toString())
            else -> stringResource(Res.string.habits_replay_text_ready)
        }
        Text(
            stringResource(
                Res.string.habits_replay_text_line,
                habit.id, habit.version.toString(), habit.template.sourceRuns.toString(), status, habit.replays.toString(), habit.tokensAvoided.toString(),
            ),
            style = deviceDim,
        )
        HudAction(
            stringResource(if (on) Res.string.habits_revoke else Res.string.habits_approve),
            { if (on) ledger.revoke(habit.id) else ledger.reinstate(habit.id) },
            tag = "habit-replay-${habit.id}",
        )
        }
    }
    candidates.forEach { habit ->
        SectionItem {
        val on = MemoryHabitsPanelLogic.continuedUseApproved(habit, state)
        val preview = (HabitInvocation.propose(habit, com.hereliesaz.geministrator.domain.TaskDefinitionId("preview")) as? HabitInvocation.Result.Proposed)
            ?.task?.objective ?: habit.operation
        Text(
            stringResource(
                Res.string.habits_replay_step_line,
                habit.operation, preview,
                stringResource(if (on) Res.string.habits_continued_on else Res.string.habits_continued_off),
            ),
            style = deviceDim,
        )
        HudAction(
            stringResource(if (on) Res.string.habits_continued_revoke else Res.string.habits_continued_approve),
            { if (on) ledger.revokeContinuedUse(habit.operation) else ledger.approveContinuedUse(habit.operation) },
            tag = "habit-replay-steps-${habit.operation}",
        )
        }
    }
}

/** The procedure library: patterns found in what the swarms did, to turn into a candidate, and an export and an import of procedures. */
@Composable
private fun ProcedureLibrary(
    keeper: MemoryKeeperActions,
    controller: MemoryLayerController,
    bank: String,
    revision: Long,
) {
    val scope = rememberLoggedScope()
    var patterns by remember { mutableStateOf<List<ProcedurePattern>?>(null) }
    var draft by remember { mutableStateOf<ProcedurePattern?>(null) }
    var draftName by remember { mutableStateOf("") }
    var pendingImport by remember { mutableStateOf<String?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // What was found belongs to the memory it was found in.
    LaunchedEffect(bank, revision) { patterns = null; draft = null }

    fun work(block: suspend () -> String?) {
        if (busy) return
        busy = true
        scope.launch {
            said = try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                getString(Res.string.habits_failed)
            } finally {
                busy = false
            }
        }
    }

    Text(stringResource(Res.string.habits_library_lead), style = deviceDim)
    HudAction(stringResource(Res.string.habits_discover), {
        work {
            patterns = controller.discoverProceduralPatterns()
            null
        }
    }, enabled = !busy, tag = "habit-discover")
    val found = patterns
    if (found != null) {
        if (found.isEmpty()) Text(stringResource(Res.string.habits_patterns_none), style = deviceDim)
        found.forEach { pattern ->
            SectionItem {
            val order = if (pattern.observedOrderOnly) " " + stringResource(Res.string.habits_pattern_order_only) else ""
            Text(
                stringResource(
                    Res.string.habits_pattern_line,
                    MemoryHabitsPanelLogic.stepsLine(pattern), pattern.reportedCompletions.toString(), pattern.conflictingOrFailedAttempts.toString(),
                ) + order,
                style = deviceDim,
            )
            if (MemoryHabitsPanelLogic.proposable(pattern) && draft != pattern) {
                HudAction(stringResource(Res.string.habits_pattern_make), {
                    draft = pattern
                    draftName = MemoryHabitsPanelLogic.suggestedName(pattern)
                    said = null
                }, enabled = !busy, tag = "habit-pattern-make-${found.indexOf(pattern)}")
            }
            }
        }
    }
    val chosen = draft
    if (chosen != null) SectionItem {
        HudField(draftName, { draftName = it }, stringResource(Res.string.habits_candidate_name_hint), stringResource(Res.string.habits_candidate_name_label))
        HudAction(stringResource(Res.string.habits_candidate_save), {
            val descriptors = MemoryHabitsPanelLogic.descriptorsFor(chosen)
            if (!MemoryHabitsPanelLogic.validName(draftName)) {
                work { getString(Res.string.habits_candidate_bad_name) }
            } else if (descriptors == null) {
                work { getString(Res.string.habits_candidate_refused) }
            } else {
                val name = draftName
                work {
                    try {
                        val ref = controller.proposeProceduralCandidate(chosen, name, descriptors)
                        draft = null
                        getString(Res.string.habits_candidate_saved, ref.displayId)
                    } catch (refused: IllegalArgumentException) {
                        getString(Res.string.habits_candidate_refused)
                    }
                }
            }
        }, enabled = !busy, tag = "habit-candidate-save")
        HudAction(stringResource(Res.string.habits_close), { draft = null }, tag = "habit-candidate-close")
    }

    // Export and import of procedures.
    SectionItem {
    HudAction(stringResource(Res.string.habits_export), {
        work {
            val folder = ArtifactFolderSettings.folder(MemoryWebExport.FOLDER_KEY)
                ?: keeper.folders?.chooseFolder()?.also { ArtifactFolderSettings.setFolder(MemoryWebExport.FOLDER_KEY, it) }
                ?: return@work getString(Res.string.habits_export_no_folder)
            val service = keeper.folders ?: return@work getString(Res.string.habits_export_unavailable)
            val stamp = MemoryWebExport.stampOf(keeper.now())
            val written = service.write(folder.ref, MemoryWebExport.subfolderFor(stamp), "procedures.json", controller.exportProceduresJson())
            if (written == null) getString(Res.string.habits_failed) else getString(Res.string.habits_export_done, folder.displayName)
        }
    }, enabled = !busy, tag = "habit-export")
    HudAction(stringResource(Res.string.habits_import), {
        work {
            val files = keeper.files ?: return@work getString(Res.string.habits_import_unavailable)
            val picked = files.chooseAndRead() ?: return@work null
            pendingImport = picked.content
            null
        }
    }, enabled = !busy, tag = "habit-import")
    val toImport = pendingImport
    if (toImport != null) {
        Text(stringResource(Res.string.habits_import_confirm), style = deviceDim)
        HudAction(stringResource(Res.string.habits_import_yes), {
            pendingImport = null
            work {
                try {
                    controller.importProceduresJson(toImport)
                    patterns = null
                    getString(Res.string.habits_import_done)
                } catch (invalid: IllegalArgumentException) {
                    getString(Res.string.habits_import_failed)
                } catch (invalid: IllegalStateException) {
                    getString(Res.string.habits_import_failed)
                }
            }
        }, enabled = !busy, tag = "habit-import-yes")
        HudAction(stringResource(Res.string.habits_import_cancel), { pendingImport = null }, tag = "habit-import-cancel")
    }
    }
    said?.let { Text(it, style = deviceDim) }
}

/** The keeper's own numbers for how a text habit forms. The defaults are 3 runs, 40% and 8 runs; every run stays in the ledger whatever these say. */
@Composable
private fun FormationSettingsRows() {
    val bridgeSettings = MemoryRuntimeBridge.habitFormationSettings()
    var current by remember { mutableStateOf(bridgeSettings) }
    fun change(next: () -> HabitFormationSettings) {
        runCatching { next() }.getOrNull()?.let { updated ->
            MemoryRuntimeBridge.updateHabitFormation(updated)
            current = updated
        }
    }
    SectionItem {
    Text(
        stringResource(
            Res.string.habits_formation_line,
            current.minRuns.toString(), (current.minSkeletonShare * 100).toInt().toString(), current.runsPerClass.toString(),
        ),
        style = deviceDim,
    )
    HudAction(stringResource(Res.string.habits_formation_runs_less), { change { current.copy(minRuns = current.minRuns - 1) } }, tag = "habit-formation-runs-less")
    HudAction(stringResource(Res.string.habits_formation_runs_more), { change { current.copy(minRuns = current.minRuns + 1, runsPerClass = maxOf(current.runsPerClass, current.minRuns + 1)) } }, tag = "habit-formation-runs-more")
    HudAction(stringResource(Res.string.habits_formation_share_less), { change { current.copy(minSkeletonShare = current.minSkeletonShare - 0.05) } }, tag = "habit-formation-share-less")
    HudAction(stringResource(Res.string.habits_formation_share_more), { change { current.copy(minSkeletonShare = current.minSkeletonShare + 0.05) } }, tag = "habit-formation-share-more")
    HudAction(stringResource(Res.string.habits_formation_window_less), { change { current.copy(runsPerClass = current.runsPerClass - 1) } }, tag = "habit-formation-window-less")
    HudAction(stringResource(Res.string.habits_formation_window_more), { change { current.copy(runsPerClass = current.runsPerClass + 1) } }, tag = "habit-formation-window-more")
    }
}
