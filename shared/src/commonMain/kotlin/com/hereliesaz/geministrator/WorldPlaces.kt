package com.hereliesaz.geministrator

import kotlinx.coroutines.flow.emptyFlow
import com.hereliesaz.geministrator.workflow.improvement.ProposalStatus
import com.hereliesaz.geministrator.workflow.improvement.ImprovementSource
import com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal
import com.hereliesaz.geministrator.workflow.improvement.LoopObligation
import com.hereliesaz.geministrator.resources.born_of_poor
import com.hereliesaz.geministrator.resources.adopt_already_decided
import com.hereliesaz.geministrator.resources.adopt_breaks_loop
import com.hereliesaz.geministrator.resources.adopt_cannot
import com.hereliesaz.geministrator.resources.adopt_not_recorded
import com.hereliesaz.geministrator.resources.adopt_noted
import com.hereliesaz.geministrator.resources.adopt_revert_conflict
import com.hereliesaz.geministrator.resources.adopt_save_failed
import com.hereliesaz.geministrator.resources.adopt_stale
import com.hereliesaz.geministrator.resources.files_lead
import com.hereliesaz.geministrator.resources.files_title
import com.hereliesaz.geministrator.resources.places_nothing_waiting
import com.hereliesaz.geministrator.resources.places_waiting
import com.hereliesaz.geministrator.resources.places_decisions
import com.hereliesaz.geministrator.resources.places_decisions_empty
import com.hereliesaz.geministrator.resources.places_blocker_field
import com.hereliesaz.geministrator.resources.places_blocker_hint
import com.hereliesaz.geministrator.resources.places_child_authority
import com.hereliesaz.geministrator.resources.places_child_tools
import com.hereliesaz.geministrator.resources.places_hive_not_opened
import com.hereliesaz.geministrator.resources.places_hive_unavailable
import com.hereliesaz.geministrator.resources.places_more_swarm
import com.hereliesaz.geministrator.resources.places_more_memory
import com.hereliesaz.geministrator.resources.places_not_decided
import com.hereliesaz.geministrator.resources.places_not_adopted
import com.hereliesaz.geministrator.resources.places_adopt_and_use
import com.hereliesaz.geministrator.resources.places_suggestions_adopted_empty
import com.hereliesaz.geministrator.resources.places_suggestions_adopted
import com.hereliesaz.geministrator.resources.places_suggestions_available_empty
import com.hereliesaz.geministrator.resources.places_suggestions_available
import com.hereliesaz.geministrator.resources.places_suggestions_new_empty
import com.hereliesaz.geministrator.resources.places_suggestions_new
import com.hereliesaz.geministrator.resources.places_queen_score
import com.hereliesaz.geministrator.resources.places_loop_overdue
import com.hereliesaz.geministrator.resources.places_loop_skipped
import com.hereliesaz.geministrator.resources.standing_title
import com.hereliesaz.geministrator.resources.standing_summary
import com.hereliesaz.geministrator.resources.places_queen_score_summary
import com.hereliesaz.geministrator.resources.places_replan_failed
import com.hereliesaz.geministrator.resources.places_revise_failed
import com.hereliesaz.geministrator.resources.places_ways_in
import androidx.compose.ui.semantics.Role
import com.hereliesaz.geministrator.resources.places_edit_a_copy
import com.hereliesaz.geministrator.resources.places_revised
import com.hereliesaz.geministrator.resources.places_revise_hint
import com.hereliesaz.geministrator.resources.places_revise
import com.hereliesaz.geministrator.resources.places_replanned
import com.hereliesaz.geministrator.resources.places_replan
import com.hereliesaz.geministrator.resources.places_replanning
import com.hereliesaz.geministrator.resources.places_loading
import com.hereliesaz.geministrator.resources.places_orchestrate_lead
import com.hereliesaz.geministrator.resources.places_no_hives_to_start
import com.hereliesaz.geministrator.resources.places_merge_lead
import com.hereliesaz.geministrator.resources.places_past_hives
import com.hereliesaz.geministrator.resources.places_past_hives_count
import com.hereliesaz.geministrator.resources.places_archive_hive
import com.hereliesaz.geministrator.resources.places_archive_refused
import com.hereliesaz.geministrator.resources.places_archived_hives
import com.hereliesaz.geministrator.resources.places_archived_lead
import com.hereliesaz.geministrator.resources.places_restore_hive
import com.hereliesaz.geministrator.resources.places_no_past_hives
import com.hereliesaz.geministrator.resources.places_no_match
import com.hereliesaz.geministrator.resources.places_missing_and_replan
import com.hereliesaz.geministrator.resources.places_missing_count
import com.hereliesaz.geministrator.resources.places_nothing_missing
import com.hereliesaz.geministrator.resources.places_add_missing
import com.hereliesaz.geministrator.resources.places_still_missing
import com.hereliesaz.geministrator.resources.places_done
import com.hereliesaz.geministrator.resources.places_drop
import com.hereliesaz.geministrator.resources.places_not_added_it_is_already_ther
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.domain.keeperDescription
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.keeperName
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.workflow.isTerminal
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.workflow.improvement.ConfidenceChecked
import com.hereliesaz.geministrator.resources.hud_place_evolve
import com.hereliesaz.geministrator.resources.hud_place_swarm
import com.hereliesaz.geministrator.resources.world_evolve_adopt
import com.hereliesaz.geministrator.resources.world_evolve_use
import com.hereliesaz.geministrator.resources.world_evolve_dismiss
import com.hereliesaz.geministrator.resources.world_evolve_revert
import com.hereliesaz.geministrator.resources.world_merge_placeholder
import com.hereliesaz.geministrator.resources.world_orchestrate_placeholder
import com.hereliesaz.geministrator.resources.world_work_merge
import com.hereliesaz.geministrator.resources.world_work_orchestrate
import com.hereliesaz.geministrator.resources.world_work_search
import com.hereliesaz.geministrator.resources.world_evolve_of
import com.hereliesaz.geministrator.resources.world_run_awaiting
import com.hereliesaz.geministrator.resources.world_run_cancelled
import com.hereliesaz.geministrator.resources.world_run_completed
import com.hereliesaz.geministrator.resources.world_run_created
import com.hereliesaz.geministrator.resources.world_run_failed
import com.hereliesaz.geministrator.resources.world_run_running
import com.hereliesaz.geministrator.resources.world_train_caption
import com.hereliesaz.geministrator.resources.world_train_failed
import com.hereliesaz.geministrator.resources.world_train_placeholder
import com.hereliesaz.geministrator.resources.world_train_send
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.resources.affordance_on
import com.hereliesaz.geministrator.resources.affordance_off
import com.hereliesaz.geministrator.resources.places_family
import com.hereliesaz.geministrator.resources.places_family_summary
import com.hereliesaz.geministrator.resources.places_silent_roles
import com.hereliesaz.geministrator.resources.places_silent_roles_switch
import com.hereliesaz.geministrator.resources.places_silent_roles_note
import com.hereliesaz.geministrator.resources.guest_judge_good
import com.hereliesaz.geministrator.resources.guest_judge_poor
import com.hereliesaz.geministrator.resources.guest_judge_title
import com.hereliesaz.geministrator.resources.guest_judged_good
import com.hereliesaz.geministrator.resources.guest_judged_poor
import com.hereliesaz.geministrator.resources.guest_scored_good
import com.hereliesaz.geministrator.resources.guest_scored_line
import com.hereliesaz.geministrator.resources.guest_scored_poor
import com.hereliesaz.geministrator.resources.run_confidence
import com.hereliesaz.geministrator.resources.confidence_checked
import com.hereliesaz.geministrator.resources.run_doubted
import com.hereliesaz.geministrator.resources.run_doubted_reverted
import com.hereliesaz.geministrator.resources.run_verdict_stands_good
import com.hereliesaz.geministrator.resources.run_verdict_stands_poor
import com.hereliesaz.geministrator.resources.run_verdict_title
import androidx.compose.runtime.MutableState

/**
 * The HUD's places beyond the swarm and the memory. Each is drawn only while there is something to do in it, and each does what it
 * says: Work lists the hives this keeper has run and opens one; Train starts a training swarm for the selected creature's role.
 */
internal class WorldPlaceActions(
    /** Every project with its runs, newest first. */
    val runs: suspend () -> List<Pair<Project, List<WorkflowRun>>>,
    val openRun: (WorkflowRunId) -> Unit,
    /** Puts a hive away (true) or brings it back; false when it could not be. Null where hives cannot be archived. */
    val archive: (suspend (ProjectId, Boolean) -> Boolean)? = null,
    /** Start a training swarm for the role and the few words naming what to get good at; false when it cannot start. */
    val train: suspend (roleId: String, domain: String) -> Boolean,
    /** Feed the hive in [project] with [objective], continuing from every run in [continues] (two or more merge their lines of work). */
    val launchFrom: (project: Project, objective: String, continues: List<WorkflowRunId>) -> Unit = { _, _, _ -> },
    /** The children a finished run hatched that the keeper has not adopted: born disabled, they join the roster only when adopted. */
    /** The hives that can be started by name: the ones that come with the app and the ones the keeper saved. */
    val hives: suspend () -> List<HiveChoice> = { emptyList() },
    /** Starts the hive [hiveId] on [objective]. A hive that holds an Orchestrator is planned and reviewed first, as any goal is. */
    val orchestrate: (hiveId: String, objective: String) -> Unit = { _, _ -> },
    val editor: HiveEditorActions? = null,
    val children: suspend () -> List<EvolveChild> = { emptyList() },
    /** What the improvement loop, the role history and the habits layer propose (the queen's own suggestions are Asks): waiting, and adopted (so it can be put back). */
    val proposals: suspend () -> List<ProposalRow> = { emptyList() },
    /** Whether the improvement loop has examined itself lately ([LoopObligation]). */
    val loopStanding: suspend () -> LoopObligation.Standing = { LoopObligation.Standing.NeverRan },
    /** Changes whenever [proposals] may answer differently. */
    val proposalChanges: StateFlow<Int> = MutableStateFlow(0),
    /** Decides a proposal: adopt, dismiss or put an adopted one back. Null when it went; else a few words on why it did not. */
    val decide: suspend (id: String, verb: ProposalVerb) -> String? = { _, _ -> null },
    /** Adopts the child [roleId]: it is enabled and joins the roster for the runs that start after. False when it could not be. */
    val adopt: suspend (roleId: String) -> Boolean = { false },
    /** What the live hive still needs, as the run stands; the keeper can add to it and settle each. */
    val blockers: suspend (WorkflowRunId) -> List<com.hereliesaz.geministrator.queen.Blocker> = { emptyList() },
    val addBlocker: suspend (WorkflowRunId, String) -> Boolean = { _, _ -> false },
    /** Marks a blocker Done or Dropped. */
    val settleBlocker: suspend (WorkflowRunId, String, com.hereliesaz.geministrator.queen.BlockerState) -> Boolean = { _, _, _ -> false },
    /** The keeper asks for a re-plan of the running hive: null when steps were added, else a few words on why not. Null function when none is wired. */
    val replan: (suspend (WorkflowRunId) -> String?)? = null,
    /** The keeper's objection to the running hive, put to the queen as a revision through the negotiation loop: null when steps were added, else a few words on why not. Null function when none is wired. */
    val revise: (suspend (String) -> String?)? = null,
    /** The newest observed peer-note events (read about every few seconds for the creature card); empty where none are served. */
    val peerEvents: suspend () -> List<com.hereliesaz.geministrator.workflow.CognitiveEvent> = { emptyList() },
    /** Whether a hatched role nobody's work uses is switched off when a swarm ends; null where it cannot be set. */
    val pruneSilent: MutableState<Boolean>? = null,
    /** The keeper's verdict on an earlier run, given from Past hives; null where none is kept. */
    val verdict: RunVerdictActions? = null,
    /** The disputes being settled at this moment; null where none are served. */
    val disputes: kotlinx.coroutines.flow.StateFlow<List<DisputeInProgress>>? = null,
    /** Formatted summary of the Queen's append-only score breakdown for Evolve; null when no scores exist yet. */
    val queenScoreSummary: suspend () -> String? = { null },
    /** The plans that are approved without asking; null where none can be. */
    val standing: com.hereliesaz.geministrator.workflow.ProgressiveDelegationStore? = null,
    /** Who descends from whom (FamilyLines.kt); empty where nothing has been born. */
    val family: suspend () -> FamilyBook = { FamilyBook() },
)

/**
 * One proposal as Evolve lists it. [adopted] ones offer to be put back, [shelved] ones (dismissed or put back before) to be adopted
 * after all, and the rest to be adopted or dismissed.
 */
internal data class ProposalRow(val id: String, val kind: String, val summary: String, val expected: String, val adopted: Boolean, /** An adopted new generation of a template, still a candidate beside its parent: it can be put in use. */ val candidate: Boolean = false, val shelved: Boolean = false)

/**
 * Evolve's suggestions, newest first: everything but what the Queen and the habit offers show elsewhere, and what was superseded.
 * Dismissed and reverted ones stay, shelved.
 */
internal fun evolveRows(proposals: List<ImprovementProposal>, candidates: Set<String>): List<ProposalRow> = proposals
    .filter { it.source != ImprovementSource.Queen && it.source != ImprovementSource.Habit && it.status != ProposalStatus.Superseded }
    .sortedByDescending { it.createdAtEpochMillis }
    .map {
        ProposalRow(
            it.id, it.kind.label, it.summary, it.expectedEffect, adopted = it.status == ProposalStatus.Adopted, candidate = it.id in candidates,
            shelved = it.status == ProposalStatus.Dismissed || it.status == ProposalStatus.Reverted,
        )
    }

/** The sides of the suggestions screen: not yet decided, turned down or put back, and in place. */
internal enum class SuggestionTab(val title: StringResource, val empty: StringResource) {
    New(Res.string.places_suggestions_new, Res.string.places_suggestions_new_empty),
    Available(Res.string.places_suggestions_available, Res.string.places_suggestions_available_empty),
    Adopted(Res.string.places_suggestions_adopted, Res.string.places_suggestions_adopted_empty),
}

internal fun suggestionTabOf(row: ProposalRow): SuggestionTab =
    if (row.adopted) SuggestionTab.Adopted else if (row.shelved) SuggestionTab.Available else SuggestionTab.New

internal enum class ProposalVerb { Adopt, Dismiss, Revert, Use }

/** What an adoption's result says to the keeper, in a few words; null when it simply went. */
internal suspend fun AdoptionResult.keeperWords(): String? = when (this) {
    AdoptionResult.Done -> null
    AdoptionResult.Noted -> getString(Res.string.adopt_noted)
    AdoptionResult.Stale -> getString(Res.string.adopt_stale)
    AdoptionResult.AlreadyDecided -> getString(Res.string.adopt_already_decided)
    is AdoptionResult.Cannot -> getString(Res.string.adopt_cannot, why)
    is AdoptionResult.BreaksLoop -> getString(Res.string.adopt_breaks_loop)
    AdoptionResult.RevertConflict -> getString(Res.string.adopt_revert_conflict)
    is AdoptionResult.SaveFailed -> getString(Res.string.adopt_save_failed, reason)
    AdoptionResult.NotRecorded -> getString(Res.string.adopt_not_recorded)
}

/** A hive to start by name: what it is called and what it does. */
internal data class HiveChoice(val id: String, val name: String, val description: String)

/** A child role a finished run hatched: the name the keeper would know it by, who it came of, and what it is made of (only what it has). */
internal data class EvolveChild(val roleId: String, val name: String, val parents: List<String>, val description: String, val lines: List<Pair<org.jetbrains.compose.resources.StringResource, String>>, val ofPoor: Boolean = false)

/** The creature the Train place would train: its role's id and the name the keeper knows it by. */
internal data class TrainTarget(val roleId: String, val name: String)

/**
 * A place's dialog: the HUD's card, as tall as its content and no taller than the room above the prompts (and the keyboard) leaves it,
 * with the whole of its content scrolling as one when there is more.
 */
@Composable
private fun PlaceCard(
    modifier: Modifier, title: String, onClose: (() -> Unit)? = null,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}, content: @Composable () -> Unit,
) {
    DialogFrame(title, modifier, onClose = onClose, actions = actions) { content() }
}

/** Which place's panel is open over the world, and which places there is something to do in right now. */
internal class WorldPlaceState {
    var open by mutableStateOf<HudPlace?>(null)
    var available by mutableStateOf(setOf(HudPlace.Swarm))

    /** Bumped when something the places show changed under them (a child adopted), so what decides which places are offered looks again. */
    var revision by mutableIntStateOf(0)

    /** The Memory page to open on when the Memory place opens (a link from elsewhere names it); cleared when the place shuts. */
    var memorySection by mutableStateOf<SettingsSection?>(null)

    /** The Evolve page a link from elsewhere named (the Sources, the Store); cleared when the place shuts. */
    var evolveSection by mutableStateOf<SettingsSection?>(null)

    /** Counts the links followed, so a second one to the page already named opens it again. */
    var jumps by mutableIntStateOf(0)
        private set

    fun toggle(place: HudPlace) { open = if (open == place) null else place }

    /** Opens the Memory place on [section]: the one way into a memory control from anywhere else in the app. */
    fun openMemory(section: SettingsSection) { memorySection = section; jumps++; open = HudPlace.Memory }

    /** Opens the Evolve place on [section]. */
    fun openEvolve(section: SettingsSection) { evolveSection = section; jumps++; open = HudPlace.Evolve }
}

internal val LocalWorldPlace = staticCompositionLocalOf<WorldPlaceState?> { null }

/**
 * The panel of the open place, over the world. Each place's dialog holds what belongs to it: the swarm its hives and what they need
 * (repositories, schedules, artifacts), the memory its settings, evolve what the swarm learns and every way into a model (Sources, local
 * agents, tools, remote agents, the Store); Train is its field. Each is a side tab of the place's window (SectionMenu, TabScreens).
 */
@Composable
internal fun WorldPlacePanel(
    place: HudPlace, actions: WorldPlaceActions?, settings: SettingsActions?, liveRunId: WorkflowRunId?, trainTarget: TrainTarget?,
    onClose: () -> Unit, modifier: Modifier = Modifier, onEditHive: (HiveEditorSeed) -> Unit = {}, startInOrchestrate: Boolean = false,
) {
    // On a desktop window the place stands in no dock: its pages register their way back under this.
    CompositionLocalProvider(LocalBackSurface provides BackSurface.Place) {
    when (place) {
        HudPlace.Swarm -> {
            if (actions != null) WorkPanel(actions, liveRunId, onClose, modifier, onEditHive, startInOrchestrate, settings)
            else if (settings != null && settings.sectionsIn(SettingsGroup.Swarm).isNotEmpty()) PlaceCard(modifier, stringResource(Res.string.hud_place_swarm), onClose) {
                SectionMenu(stringResource(Res.string.places_more_swarm), settings, SettingsGroup.Swarm, null)
            }
        }
        HudPlace.Train -> if (actions != null && trainTarget != null) TrainPanel(actions, trainTarget, onClose, modifier)
        HudPlace.Memory -> if (settings != null && settings.sectionsIn(SettingsGroup.Memory).isNotEmpty()) {
            val state = LocalWorldPlace.current
            // A link that named a page opens on it; the name is spent once the place shuts, so the rail's own Memory opens on the index.
            DisposableEffect(state) { onDispose { state?.memorySection = null } }
            // The Memory menu is a framed dialog itself (SectionMenu): its header stays put while a page scrolls under it.
            SectionMenu(stringResource(Res.string.places_more_memory), settings, SettingsGroup.Memory, onClose, modifier, startOn = state?.memorySection, jump = state?.jumps ?: 0)
        }
        HudPlace.Evolve -> {
            // Opens on what a link named, else on what needs attention: a package file waiting (the Store), or the Sources when they failed.
            val state = LocalWorldPlace.current
            DisposableEffect(state) { onDispose { state?.evolveSection = null } }
            val start = state?.evolveSection
                ?: if (settings?.store?.pendingImport != null) SettingsSection.Store else if (settings?.problem == true) SettingsSection.Sources else null
            val ways: @Composable (MenuScreen?) -> Unit = { extra ->
                SectionMenu(stringResource(Res.string.places_ways_in), settings ?: SettingsActions(), SettingsGroup.Evolve, null, startOn = start, extra = extra, jump = state?.jumps ?: 0)
            }
            if (actions != null) EvolvePanel(actions, onClose, modifier, ways)
            else if (settings != null) PlaceCard(modifier, stringResource(Res.string.hud_place_evolve), onClose) { ways(null) }
        }
    }
    }
}

@Composable
private fun runStatusWord(status: WorkflowRunStatus): String = stringResource(when (status) {
    WorkflowRunStatus.Created -> Res.string.world_run_created
    WorkflowRunStatus.Running -> Res.string.world_run_running
    WorkflowRunStatus.AwaitingHuman -> Res.string.world_run_awaiting
    WorkflowRunStatus.Completed -> Res.string.world_run_completed
    WorkflowRunStatus.Failed -> Res.string.world_run_failed
    WorkflowRunStatus.Cancelled -> Res.string.world_run_cancelled
})

/** The runs whose project name or objective hold every word of [query] (blank keeps all). */
internal fun filterRuns(runs: List<Pair<Project, WorkflowRun>>, query: String): List<Pair<Project, WorkflowRun>> {
    val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return runs
    return runs.filter { (project, run) -> val hay = (project.name + " " + run.objective).lowercase(); words.all { it in hay } }
}

/**
 * The Swarm window, as side tabs: Orchestrate starts a hive; Merge (with two or more past hives) continues from several at once; Past hives
 * searches and opens what was run; Still missing and re-plan is about the hive on show; then what belongs to the hives (repositories,
 * schedules, artifacts). [startInOrchestrate] opens on Orchestrate (coming back from the hive editor).
 */
@Composable
private fun WorkPanel(
    actions: WorldPlaceActions, liveRunId: WorkflowRunId?, onClose: () -> Unit,
    modifier: Modifier, onEditHive: (HiveEditorSeed) -> Unit, startInOrchestrate: Boolean, settings: SettingsActions?,
) {
    // Null while they are still being read. Read again after a hive is archived or brought back.
    var archived by remember { mutableIntStateOf(0) }
    val every by produceState<List<Pair<Project, WorkflowRun>>?>(null, liveRunId, archived) {
        value = try {
            actions.runs().flatMap { (project, runs) -> runs.map { project to it } }
                // The ones still going first: there can be several, and this list is where the keeper goes from one to another.
                .sortedWith(compareBy<Pair<Project, WorkflowRun>> { it.second.status.isTerminal() }.thenByDescending { it.second.updatedAtEpochMillis })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
    val kept = every?.filter { it.first.archivedAtEpochMillis == null }
    val putAway = every?.filter { it.first.archivedAtEpochMillis != null }.orEmpty()
    val hives by produceState<List<HiveChoice>?>(null, actions) {
        value = try {
            actions.hives()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
    // What is asked of the live hive is kept here, not on its screen: a re-plan under way goes on when the keeper steps back to the rows.
    val asked = remember(liveRunId) { StillMissingState() }
    val askScope = rememberLoggedScope()
    val unmet by produceState<List<com.hereliesaz.geministrator.queen.Blocker>?>(null, liveRunId, asked.revision) {
        value = if (liveRunId == null) emptyList() else try {
            actions.blockers(liveRunId).filter { it.unmet }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
    val loading = stringResource(Res.string.places_loading)
    val orchestrate = MenuScreen(
        stringResource(Res.string.world_work_orchestrate),
        hives?.let { stringResource(if (it.isEmpty()) Res.string.places_no_hives_to_start else Res.string.places_orchestrate_lead) } ?: loading,
        "work-orchestrate",
    ) { StartHive(actions, hives, onEditHive, onClose) }
    val merge = if ((kept?.size ?: 0) < 2) null else MenuScreen(
        stringResource(Res.string.world_work_merge), stringResource(Res.string.places_merge_lead), "work-merge",
    ) { MergeHives(actions, kept.orEmpty(), liveRunId, onClose) }
    val past = MenuScreen(
        stringResource(Res.string.places_past_hives),
        kept?.let { if (it.isEmpty()) stringResource(Res.string.places_no_past_hives) else stringResource(Res.string.places_past_hives_count, it.size) } ?: loading,
        "work-past",
    ) { PastHives(actions, kept, liveRunId, onClose) { archived++ } }
    // Listed only while something is in it.
    val archive = if (putAway.isEmpty() || actions.archive == null) null else MenuScreen(
        stringResource(Res.string.places_archived_hives), stringResource(Res.string.places_archived_lead), "work-archived",
    ) { ArchivedHives(actions, putAway) { archived++ } }
    val missing = if (liveRunId == null) null else MenuScreen(
        stringResource(Res.string.places_missing_and_replan),
        unmet?.let { if (it.isEmpty()) stringResource(Res.string.places_nothing_missing) else stringResource(Res.string.places_missing_count, it.size) } ?: loading,
        "work-missing",
    ) { StillMissing(actions, liveRunId, unmet, asked, askScope) }
    val files = remember(kept) { kept?.let(::hiveFiles) }
    val fileScreen = MenuScreen(
        stringResource(Res.string.files_title), stringResource(Res.string.files_lead), "work-files",
    ) { FilesScreen(files) }
    val sections = settings?.let { there ->
        there.sectionsIn(SettingsGroup.Swarm).map { section ->
            MenuScreen(stringResource(section.title), sectionSummary(section, there), sectionTag(section)) {
                SectionScreen(section, there)
            }
        }
    }.orEmpty()
    val chosen = remember { mutableStateOf("work-orchestrate".takeIf { startInOrchestrate }) }
    PlaceCard(modifier, stringResource(Res.string.hud_place_swarm), onClose) {
        TabScreens(listOfNotNull(orchestrate, merge, past, archive, fileScreen, missing) + sections, chosen)
    }
}

/** Orchestrate: pick a hive, say what it should do, and it starts (planned and reviewed first where it holds an Orchestrator). */
@Composable
private fun StartHive(actions: WorldPlaceActions, hives: List<HiveChoice>?, onEditHive: (HiveEditorSeed) -> Unit, onClose: () -> Unit) {
    var chosen by remember { mutableStateOf<HiveChoice?>(null) }
    var hiveObjective by remember { mutableStateOf("") }
    var openingEditor by remember { mutableStateOf(false) }
    var editorError by remember { mutableStateOf<String?>(null) }
    val hiveUnavailable = stringResource(Res.string.places_hive_unavailable)
    val hiveNotOpened = stringResource(Res.string.places_hive_not_opened)
    // Leaving this screen cancels a copy still being opened.
    val editorScope = rememberLoggedScope()
    if (hives == null) Text(stringResource(Res.string.places_loading), style = deviceDim)
    else if (hives.isEmpty()) Text(stringResource(Res.string.places_no_hives_to_start), style = deviceDim)
    Column {
        for (hive in hives.orEmpty()) ChoiceItem(chosen?.id == hive.id, { chosen = hive; editorError = null }, hive.name, tag = "work-hive-${hive.id}") {
            Text(hive.name, style = TextStyle(fontFamily = hudSerif(if (chosen?.id == hive.id) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Medium), fontSize = 18.sp, color = HudInk), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (hive.description.isNotBlank()) Text(hive.description, style = hudCaps(9), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    chosen?.let { hive ->
        val editor = actions.editor
        if (editor != null) {
            HudAction(stringResource(Res.string.places_edit_a_copy), {
                if (!openingEditor) {
                    openingEditor = true
                    editorError = null
                    editorScope.launch {
                        try {
                            val seed = editor.load(hive.id)
                            if (seed != null && chosen?.id == hive.id) onEditHive(seed)
                            else if (seed == null) editorError = hiveUnavailable
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            editorError = hiveNotOpened
                        } finally {
                            openingEditor = false
                        }
                    }
                }
            }, enabled = !openingEditor, tag = "work-edit-hive-copy")
            editorError?.let { Text(it, color = HudInk) }
        }
        val send = stringResource(Res.string.world_train_send)
        val go = { if (!openingEditor && hiveObjective.isNotBlank()) { actions.orchestrate(hive.id, hiveObjective.trim()); onClose() } }
        HudField(
            hiveObjective, { hiveObjective = it }, stringResource(Res.string.world_orchestrate_placeholder, hive.name), send, onSend = go,
            trailing = { Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (!openingEditor && hiveObjective.isNotBlank()) HudIconButton(HudGlyph.Send, send, go, tag = "work-orchestrate-send") } },
        )
    }
}

/** One past hive's two lines: its project, then how it stands and what it was asked. */
@Composable
private fun RunLines(project: Project, run: WorkflowRun, lit: Boolean) {
    Text(
        project.name,
        style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = if (lit) HudInk else HudInk.copy(alpha = .8f)),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
    Text(runStatusWord(run.status).uppercase() + "  ·  " + run.objective.lineSequence().firstOrNull().orEmpty(), style = hudCaps(9), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The search line (once there are enough to look through) and the line said when nothing is listed. */
@Composable
private fun RunSearch(kept: List<Pair<Project, WorkflowRun>>?, query: String, onQuery: (String) -> Unit) {
    if (kept == null) Text(stringResource(Res.string.places_loading), style = deviceDim)
    else if (kept.isEmpty()) Text(stringResource(Res.string.places_no_past_hives), style = deviceDim)
    else {
        if (kept.size > SEARCH_FROM) HudField(query, onQuery, stringResource(Res.string.world_work_search), stringResource(Res.string.world_work_search))
        if (shownRuns(kept, query).isEmpty()) Text(stringResource(Res.string.places_no_match), style = deviceDim)
    }
}

/** The hives this keeper has run, those still going first, then newest first: the one on show is in full ink, and tapping another opens it. An ended one takes a verdict here, or a change of one. */
@Composable
private fun PastHives(
    actions: WorldPlaceActions, kept: List<Pair<Project, WorkflowRun>>?, liveRunId: WorkflowRunId?, onClose: () -> Unit, onArchived: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    RunSearch(kept, query) { query = it }
    val shown = shownRuns(kept.orEmpty(), query)
    // How the verdict stands on each ended swarm, read again after each one given.
    var given by remember { mutableIntStateOf(0) }
    val ended = shown.map { it.second }.filter { it.status.isTerminal() }.map { it.id }
    val scored by remember(actions) { actions.verdict?.scored ?: emptyFlow() }.collectAsState(0)
    val standings by produceState<Map<WorkflowRunId, RunStanding>>(emptyMap(), actions, ended, given, scored) {
        value = actions.verdict?.let { verdict -> ended.mapNotNull { id -> verdict.standing(id)?.let { id to it } }.toMap() }.orEmpty()
    }
    val doubted by produceState(emptyMap<String, String>(), actions, ended, given) { value = actions.verdict?.doubted?.invoke().orEmpty() }
    val checked by produceState<ConfidenceChecked?>(null, actions, ended, given, scored) { value = actions.verdict?.checked?.invoke() }
    var judging by remember { mutableStateOf<WorkflowRunId?>(null) }
    var judgingGuest by remember { mutableStateOf<WorkflowRunId?>(null) }
    val scope = rememberLoggedScope()
    // A hive is archived whole, so the control stands once, under the first swarm of it that is listed.
    val archiveAt = shown.distinctBy { it.first.id }.map { it.second.id }.toSet()
    var refused by remember { mutableStateOf<ProjectId?>(null) }
    Column {
        checked?.let {
            Text(
                stringResource(Res.string.confidence_checked, it.lower.held, it.lower.of, it.upper.held, it.upper.of),
                style = hudCaps(9),
            )
        }
        for ((project, run) in shown) {
            TapItem({ actions.openRun(run.id); onClose() }, project.name, tag = "work-run-${run.id.value}") { RunLines(project, run, run.id == liveRunId) }
            val verdict = actions.verdict
            val standing = standings[run.id]
            doubted[run.id.value]?.let { why ->
                val doubt = if (why == "reverted") Res.string.run_doubted_reverted else Res.string.run_doubted
                Text(stringResource(doubt), style = hudCaps(9))
            }
            standing?.confidence?.let { Text(stringResource(Res.string.run_confidence, it), style = hudCaps(9)) }
            if (verdict != null && standing != null) {
                val ask = when (standing.approved) {
                    null -> Res.string.run_verdict_title
                    true -> Res.string.run_verdict_stands_good
                    false -> Res.string.run_verdict_stands_poor
                }
                if (judging != run.id) HudAction(stringResource(ask), { judging = run.id }, tag = "work-judge-${run.id.value}")
                else RunVerdictWords("work-verdict-${run.id.value}") { approved -> scope.launch { verdict.give(run.id, approved); judging = null; given++ } }
            }
            val guest = standing?.guest
            if (verdict != null && guest != null) {
                GuestScoringRows(guest, run.id.value, judging = judgingGuest == run.id, onJudge = { judgingGuest = run.id }) { approved ->
                    scope.launch { verdict.giveGuest(run.id, approved); judgingGuest = null; given++ }
                }
            }
            val archive = actions.archive
            if (archive != null && run.id in archiveAt) {
                HudAction(stringResource(Res.string.places_archive_hive), {
                    scope.launch {
                        if (archive(project.id, true)) { refused = null; onArchived() } else refused = project.id
                    }
                }, tag = "work-archive-${project.id.value}")
                if (refused == project.id) Text(stringResource(Res.string.places_archive_refused), style = hudCaps(9))
            }
        }
    }
}

/** What a guest scorer made of one ended swarm, and the keeper's verdict on that scoring, which is the only score it has. */
@Composable
private fun GuestScoringRows(
    guest: GuestStanding, runTag: String, judging: Boolean, onJudge: () -> Unit, give: (approved: Boolean) -> Unit,
) {
    Text(stringResource(if (guest.poor) Res.string.guest_scored_poor else Res.string.guest_scored_good), style = hudCaps(9))
    for (line in guest.lines) {
        Text(stringResource(Res.string.guest_scored_line, line.creature, signedMark(line.points), line.why), style = deviceDim)
    }
    val ask = when (guest.approved) {
        null -> Res.string.guest_judge_title
        true -> Res.string.guest_judged_good
        false -> Res.string.guest_judged_poor
    }
    if (!judging) {
        HudAction(stringResource(ask), onJudge, tag = "work-judge-guest-$runTag")
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(ChatMargins.CONTROL_GAP)) {
            HudAction(stringResource(Res.string.guest_judge_good), { give(true) }, tag = "work-guest-verdict-$runTag-good")
            HudAction(stringResource(Res.string.guest_judge_poor), { give(false) }, tag = "work-guest-verdict-$runTag-poor")
        }
    }
}

/** The hives the keeper put away, each once, with the way back. */
@Composable
private fun ArchivedHives(actions: WorldPlaceActions, putAway: List<Pair<Project, WorkflowRun>>, onRestored: () -> Unit) {
    val scope = rememberLoggedScope()
    Column {
        for ((project, run) in putAway.distinctBy { it.first.id }) SectionItem {
            RunLines(project, run, lit = false)
            HudAction(stringResource(Res.string.places_restore_hive), {
                scope.launch { if (actions.archive?.invoke(project.id, false) == true) onRestored() }
            }, tag = "work-restore-${project.id.value}")
        }
    }
}

/** Merge: pick two or more past hives and say what the merged one should do; it starts in the first one's project. */
@Composable
private fun MergeHives(actions: WorldPlaceActions, kept: List<Pair<Project, WorkflowRun>>, liveRunId: WorkflowRunId?, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<List<WorkflowRunId>>(emptyList()) }
    var objective by remember { mutableStateOf("") }
    RunSearch(kept, query) { query = it }
    Column {
        for ((project, run) in shownRuns(kept, query)) {
            val isPicked = run.id in picked
            ChoiceItem(isPicked, { picked = if (isPicked) picked - run.id else picked + run.id }, project.name, tag = "work-run-${run.id.value}") {
                RunLines(project, run, run.id == liveRunId || isPicked)
            }
        }
    }
    // Two or more picked: what the merged hive should do, sent with the send glyph.
    val first = kept.firstOrNull { it.second.id == picked.firstOrNull() }?.first
    if (picked.size >= 2 && first != null) {
        val send = stringResource(Res.string.world_train_send)
        val submit = { if (objective.isNotBlank()) { actions.launchFrom(first, objective.trim(), picked); onClose() } }
        HudField(
            objective, { objective = it }, stringResource(Res.string.world_merge_placeholder), send, onSend = submit,
            trailing = { Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (objective.isNotBlank()) HudIconButton(HudGlyph.Send, send, submit, tag = "work-merge-send") } },
        )
    }
}

/** What the keeper has typed to the live hive and what came of it, kept while its screen is left and opened again. */
private class StillMissingState {
    var revision by mutableIntStateOf(0)
    var line by mutableStateOf("")
    var added by mutableStateOf<Boolean?>(null)
    var replanning by mutableStateOf(false)
    var replanResult by mutableStateOf<String?>(null)
    var objection by mutableStateOf("")
    var reviseResult by mutableStateOf<String?>(null)
    var revising by mutableStateOf(false)
}

/**
 * What the live hive still needs: a re-plan, an objection to its plan, each unmet blocker with **Done** and **Drop**, and a line to name
 * another. The queen and the Nanny add blockers as they find them; this is where the keeper settles them or adds their own.
 */
@Composable
private fun StillMissing(
    actions: WorldPlaceActions, runId: WorkflowRunId, unmet: List<com.hereliesaz.geministrator.queen.Blocker>?,
    asked: StillMissingState, scope: CoroutineScope,
) {
    val send = stringResource(Res.string.world_train_send)
    val add = {
        val clean = asked.line.trim()
        if (clean.isNotEmpty()) scope.launch {
            asked.added = try { actions.addBlocker(runId, clean) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { false }
            if (asked.added == true) { asked.line = ""; asked.revision++ }
        }
    }
    fun settle(id: String, state: com.hereliesaz.geministrator.queen.BlockerState) {
        scope.launch {
            try { actions.settleBlocker(runId, id, state) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { }
            asked.revision++
        }
    }
    val replanDone = stringResource(Res.string.places_replanned)
    val replanFailed = stringResource(Res.string.places_replan_failed)
    Column(Modifier.fillMaxWidth()) {
        actions.replan?.let { replan ->
            HudCaption(stringResource(Res.string.places_replan))
            if (asked.replanning) Text(stringResource(Res.string.places_replanning), style = deviceDim)
            else HudAction(stringResource(Res.string.places_replan), {
                asked.replanning = true
                asked.replanResult = null
                scope.launch {
                    asked.replanResult = try { replan(runId) ?: replanDone } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { replanFailed }
                    asked.replanning = false
                    asked.revision++
                }
            }, tag = "replan")
            asked.replanResult?.let { Text(it, style = hudCaps(9)) }
        }
        actions.revise?.let { revise ->
            val reviseDone = stringResource(Res.string.places_revised)
            val reviseFailed = stringResource(Res.string.places_revise_failed)
            val reviseSend = {
                val clean = asked.objection.trim()
                if (clean.isNotEmpty() && !asked.revising) {
                    asked.revising = true
                    asked.reviseResult = null
                    scope.launch {
                        asked.reviseResult = try { revise(clean) ?: reviseDone } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { reviseFailed }
                        if (asked.reviseResult == reviseDone) asked.objection = ""
                        asked.revising = false
                        asked.revision++
                    }
                }
            }
            HudCaption(stringResource(Res.string.places_revise), Modifier.padding(top = 10.dp))
            HudField(
                asked.objection, { asked.objection = it }, stringResource(Res.string.places_revise_hint), stringResource(Res.string.places_revise_hint), onSend = reviseSend,
                trailing = { Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (asked.objection.isNotBlank() && !asked.revising) HudIconButton(HudGlyph.Send, stringResource(Res.string.places_revise), reviseSend, tag = "revise-send") } },
            )
            asked.reviseResult?.let { Text(it, style = hudCaps(9)) }
        }
        HudCaption(stringResource(Res.string.places_still_missing), Modifier.padding(top = 10.dp))
        if (unmet == null) Text(stringResource(Res.string.places_loading), style = deviceDim)
        else if (unmet.isEmpty()) Text(stringResource(Res.string.places_nothing_missing), style = deviceDim)
        for (blocker in unmet.orEmpty()) Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(blocker.sentence, style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
            androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                HudAction(stringResource(Res.string.places_done), { settle(blocker.id, com.hereliesaz.geministrator.queen.BlockerState.Done) }, glyph = HudGlyph.Check, tag = "blocker-done-${blocker.id}")
                HudAction(stringResource(Res.string.places_drop), { settle(blocker.id, com.hereliesaz.geministrator.queen.BlockerState.Dropped) }, tag = "blocker-drop-${blocker.id}")
            }
        }
        HudCaption(stringResource(Res.string.places_add_missing), Modifier.padding(top = 10.dp))
        HudField(
            asked.line, { asked.line = it; asked.added = null }, stringResource(Res.string.places_blocker_hint), stringResource(Res.string.places_blocker_field), onSend = add,
            trailing = { Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (asked.line.isNotBlank()) HudIconButton(HudGlyph.Send, send, add, tag = "blocker-add") } },
        )
        if (asked.added == false) Text(stringResource(Res.string.places_not_added_it_is_already_ther), style = hudCaps(9))
    }
}

private const val SEARCH_FROM = 4

private const val MAX_RUNS_SHOWN = 12

/** The rows the hive list draws from [runs] (newest first): every run is searched, and the newest that match are shown. */
internal fun shownRuns(runs: List<Pair<Project, WorkflowRun>>, query: String): List<Pair<Project, WorkflowRun>> =
    filterRuns(runs, query).take(MAX_RUNS_SHOWN)

/**
 * Starts a training swarm on [scope] rather than the caller's own, and runs [announce] when it began: the Train dialog shuts itself once
 * the new run is on show, which would cancel a start and a message of its own.
 */
internal suspend fun trainAnnounced(scope: CoroutineScope, start: suspend () -> Boolean, announce: suspend () -> Unit): Boolean =
    scope.async { start().also { began -> if (began) announce() } }.await()

/** Train the selected creature's role: one line for what it should get good at, sent with the send glyph. */
@Composable
private fun TrainPanel(actions: WorldPlaceActions, target: TrainTarget, onClose: () -> Unit, modifier: Modifier) {
    var domain by remember(target.roleId) { mutableStateOf("") }
    var outcome by remember(target.roleId) { mutableStateOf<Boolean?>(null) }
    // One start at a time: a second send while the first is pending would open a second run.
    var sending by remember(target.roleId) { mutableStateOf(false) }
    val scope = rememberLoggedScope()
    val send = stringResource(Res.string.world_train_send)
    val submit = {
        val clean = domain.trim()
        if (clean.isNotEmpty() && !sending) scope.launch {
            sending = true
            outcome = try {
                actions.train(target.roleId, clean)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            // That it began is said in the world's notice: this dialog shuts as soon as the training run is on show.
            if (outcome == true) domain = ""
            sending = false
        }
    }
    PlaceCard(modifier, stringResource(Res.string.world_train_caption, target.name), onClose) {
        HudField(
            domain, { domain = it; outcome = null }, stringResource(Res.string.world_train_placeholder), send, onSend = submit,
            trailing = { Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (domain.isNotBlank()) HudIconButton(HudGlyph.Send, send, submit, tag = "world-train-send") } },
        )
        when (outcome) {
            false -> Text(stringResource(Res.string.world_train_failed), style = hudCaps(9))
            true, null -> Unit
        }
    }
}

/** The roles that are children no one has adopted: born of one or more roles, and disabled. A disabled founder (no parents) is not one. */
internal fun evolveChildrenOf(roles: List<RoleDefinition>, poorSwarms: Set<String> = emptySet()): List<EvolveChild> {
    val byId = roles.associateBy { it.id }
    return roles.filter { !it.enabled && it.parents.isNotEmpty() }.map { child ->
        EvolveChild(
            roleId = child.id.value,
            name = child.keeperName(),
            parents = child.parents.mapNotNull { byId[it]?.keeperName() },
            description = child.keeperDescription(),
            lines = listOfNotNull(
                child.authorities.takeIf { it.isNotEmpty() }?.let { Res.string.places_child_authority to it.map { a -> a.name.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ") }.sorted().joinToString(", ") },
                child.toolCeiling.takeIf { it.isNotEmpty() }?.let { Res.string.places_child_tools to it.sorted().joinToString(", ") },
            ),
            ofPoor = child.hatchedFromRunId in poorSwarms,
        )
    }
}

/**
 * How many things wait on the keeper in Decisions: children to adopt, and proposals to decide or put in use. The rail badges Evolve with it.
 */
internal fun decisionsWaiting(children: Int, proposals: List<ProposalRow>): Int =
    children + proposals.count { suggestionTabOf(it) == SuggestionTab.New || it.candidate }

/**
 * Evolve: the children the swarms hatched, waiting to be adopted. A child is born of one or two roles when a run clears, and is disabled
 * until the keeper adopts it (breeding is the adoption: the child joins the roster for the runs that start after).
 */
@Composable
private fun EvolvePanel(
    actions: WorldPlaceActions, onClose: () -> Unit, modifier: Modifier, ways: @Composable (MenuScreen?) -> Unit,
) {
    val state = LocalWorldPlace.current
    var reload by remember { mutableIntStateOf(0) }
    val children by produceState<List<EvolveChild>>(emptyList(), reload) {
        value = try {
            actions.children()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
    val proposalChanges by actions.proposalChanges.collectAsState()
    val proposals by produceState<List<ProposalRow>>(emptyList(), reload, proposalChanges) {
        value = try {
            actions.proposals()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
    val scoreSummary by produceState<String?>(null, reload) {
        value = try {
            actions.queenScoreSummary()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    val loop by produceState(LoopObligation.Standing.NeverRan, reload, proposalChanges) {
        value = try {
            actions.loopStanding()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            LoopObligation.Standing.NeverRan
        }
    }
    val family by produceState(FamilyBook(), reload) {
        value = try {
            actions.family()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            FamilyBook()
        }
    }
    val couldNotDecide = stringResource(Res.string.places_not_decided)
    val couldNotAdopt = stringResource(Res.string.places_not_adopted)
    val scope = rememberLoggedScope()
    PlaceCard(modifier, stringResource(Res.string.hud_place_evolve), onClose) {
        // Nothing but the list stands on Evolve's first screen: what waits on the keeper has a screen of its own.
        val waiting = decisionsWaiting(children.size, proposals)
        val summary = if (waiting > 0) stringResource(Res.string.places_waiting, waiting) else stringResource(Res.string.places_nothing_waiting)
        val decisions = stringResource(Res.string.places_decisions) + if (waiting > 0) " $waiting" else ""
        ways(MenuScreen(decisions, null, "evolve-open-decisions") {
            if (waiting == 0) Text(stringResource(Res.string.places_decisions_empty), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
            // Said only where it is owed: a loop that has never run has nothing to have examined.
            when (loop) {
                LoopObligation.Standing.Overdue -> Res.string.places_loop_overdue
                LoopObligation.Standing.LastCycleSkippedItself -> Res.string.places_loop_skipped
                LoopObligation.Standing.Examined, LoopObligation.Standing.NeverRan -> null
            }?.let { Text(stringResource(it), style = deviceDim) }
            val openScreen = remember { mutableStateOf<String?>(null) }
            val score = scoreSummary?.let { words ->
                MenuScreen(stringResource(Res.string.places_queen_score), stringResource(Res.string.places_queen_score_summary), "evolve-open-score") {
                    Text(words, style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 13.sp, lineHeight = 18.sp, color = HudDim), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                }
            }
            // Listed while there is anything in it, and kept while it is on show, so the last answer's message is still read there.
            val queue = MenuScreen(stringResource(Res.string.places_adopt_and_use), summary, "evolve-open-waiting") {
                // What the last answer came to, and about which thing: said beside its control, and gone with this screen.
                var said by remember { mutableStateOf<Pair<String, String>?>(null) }
                // Hatched children wait with the new suggestions. It opens on what waits: a candidate to put in use is under Adopted.
                var picked by remember { mutableStateOf<SuggestionTab?>(null) }
                val grouped = proposals.groupBy(::suggestionTabOf)
                val counts = SuggestionTab.entries.associateWith { grouped[it].orEmpty().size + if (it == SuggestionTab.New) children.size else 0 }
                val shown = picked ?: if (counts[SuggestionTab.New] == 0 && proposals.any { it.candidate }) SuggestionTab.Adopted else SuggestionTab.New
                val rows = grouped[shown].orEmpty()
                val newborn = if (shown == SuggestionTab.New) children else emptyList()
                // Words about something that has left this side are said at the top of it.
                val standing = newborn.map { it.roleId } + rows.map { it.id }
                said?.takeIf { it.first !in standing }?.let { Text(it.second, style = hudCaps(9)) }
                Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                    SideTabRail(SuggestionTab.entries, shown, { stringResource(it.title) + " " + counts[it] }, tag = { "evolve-tab-${it.name.lowercase()}" }) { picked = it }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                    Column {
                        if (rows.isEmpty() && newborn.isEmpty()) {
                            Text(stringResource(shown.empty), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
                        }
                        for (child in newborn) SectionItem {
                            Text(child.name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (child.parents.isNotEmpty()) Text(stringResource(Res.string.world_evolve_of, child.parents.joinToString(" · ")).uppercase(), style = hudCaps(9), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (child.description.isNotBlank()) Text(child.description, style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim), maxLines = 3, overflow = TextOverflow.Ellipsis)
                            for ((label, text) in child.lines) Text("${stringResource(label)}: $text", style = hudCaps(9), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (child.ofPoor) Text(stringResource(Res.string.born_of_poor), style = hudCaps(9))
                            HudAction(stringResource(Res.string.world_evolve_adopt), {
                                said = null
                                scope.launch {
                                    val adopted = try {
                                        actions.adopt(child.roleId)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        false
                                    }
                                    if (adopted) {
                                        reload++
                                        state?.let { it.revision++ }
                                    } else {
                                        said = child.roleId to couldNotAdopt
                                    }
                                }
                            }, glyph = HudGlyph.Check, tag = "evolve-adopt-${child.roleId}")
                            said?.takeIf { it.first == child.roleId }?.let { Text(it.second, style = hudCaps(9)) }
                        }
                        for (p in rows) Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(p.summary, style = TextStyle(fontFamily = hudSerif(), fontSize = 18.sp, color = HudInk), maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text(p.kind.uppercase(), style = hudCaps(9), maxLines = 1)
                            if (p.expected.isNotBlank()) Text(p.expected, style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim), maxLines = 3, overflow = TextOverflow.Ellipsis)
                            androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                val verbs = when (shown) {
                                    SuggestionTab.New -> listOf(ProposalVerb.Adopt, ProposalVerb.Dismiss)
                                    SuggestionTab.Available -> listOf(ProposalVerb.Adopt)
                                    SuggestionTab.Adopted -> listOfNotNull(ProposalVerb.Use.takeIf { p.candidate }, ProposalVerb.Revert)
                                }
                                for (verb in verbs) HudAction(
                                    when (verb) { ProposalVerb.Adopt -> stringResource(Res.string.world_evolve_adopt); ProposalVerb.Dismiss -> stringResource(Res.string.world_evolve_dismiss); ProposalVerb.Revert -> stringResource(Res.string.world_evolve_revert); ProposalVerb.Use -> stringResource(Res.string.world_evolve_use) },
                                    {
                                        said = null
                                        scope.launch {
                                            val words = try {
                                                actions.decide(p.id, verb)
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (_: Exception) {
                                                couldNotDecide
                                            }
                                            said = words?.let { p.id to it }
                                            reload++
                                            state?.let { it.revision++ }
                                        }
                                    },
                                    tag = "evolve-${verb.name.lowercase()}-${p.id}",
                                )
                            }
                            said?.takeIf { it.first == p.id }?.let { Text(it.second, style = hudCaps(9)) }
                        }
                    }
                    }
                }
            }.takeIf { children.isNotEmpty() || proposals.isNotEmpty() || openScreen.value == "evolve-open-waiting" }
            val silent = actions.pruneSilent?.let { setting ->
                MenuScreen(stringResource(Res.string.places_silent_roles), stringResource(if (setting.value) Res.string.affordance_on else Res.string.affordance_off), "evolve-open-silent") {
                    val name = stringResource(Res.string.places_silent_roles_switch)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), modifier = Modifier.weight(1f))
                        HudSwitch(setting.value, { setting.value = it }, name, tag = "evolve-prune-silent")
                    }
                    Text(stringResource(Res.string.places_silent_roles_note), style = deviceDim)
                }
            }
            val standing = actions.standing?.let { store ->
                MenuScreen(stringResource(Res.string.standing_title), stringResource(Res.string.standing_summary), "evolve-open-standing") {
                    StandingApprovals(store) { sourceNameOf(it) }
                }
            }
            val lines = family.takeIf { it.members.isNotEmpty() }?.let { book ->
                MenuScreen(stringResource(Res.string.places_family), stringResource(Res.string.places_family_summary, book.members.size), "evolve-open-family") {
                    FamilyLines(book)
                }
            }
            SubScreens(listOfNotNull(queue, standing, score, lines, silent), openTag = openScreen)
        })
    }
}
