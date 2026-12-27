package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.hatch_a_breed
import com.hereliesaz.geministrator.resources.hatch_join
import com.hereliesaz.geministrator.resources.hatch_line
import com.hereliesaz.geministrator.resources.hatch_new_kind
import com.hereliesaz.geministrator.resources.hatch_nothing
import com.hereliesaz.geministrator.resources.hatch_stranger
import com.hereliesaz.geministrator.resources.hatch_the_swarm
import com.hereliesaz.geministrator.resources.adopt_already_decided
import com.hereliesaz.geministrator.resources.adopt_breaks_loop
import com.hereliesaz.geministrator.resources.adopt_cannot
import com.hereliesaz.geministrator.resources.adopt_not_recorded
import com.hereliesaz.geministrator.resources.adopt_noted
import com.hereliesaz.geministrator.resources.adopt_revert_conflict
import com.hereliesaz.geministrator.resources.adopt_save_failed
import com.hereliesaz.geministrator.resources.adopt_stale
import com.hereliesaz.geministrator.resources.places_nothing_waiting
import com.hereliesaz.geministrator.resources.places_waiting
import com.hereliesaz.geministrator.resources.places_decisions
import com.hereliesaz.geministrator.resources.places_decisions_empty
import com.hereliesaz.geministrator.resources.places_adopted_mark
import com.hereliesaz.geministrator.resources.places_blocker_field
import com.hereliesaz.geministrator.resources.places_blocker_hint
import com.hereliesaz.geministrator.resources.places_child_authority
import com.hereliesaz.geministrator.resources.places_child_tools
import com.hereliesaz.geministrator.resources.places_hive_not_opened
import com.hereliesaz.geministrator.resources.places_hive_unavailable
import com.hereliesaz.geministrator.resources.places_more_swarm
import com.hereliesaz.geministrator.resources.places_more_memory
import com.hereliesaz.geministrator.resources.places_not_decided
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
import com.hereliesaz.geministrator.resources.places_still_missing
import com.hereliesaz.geministrator.resources.places_done
import com.hereliesaz.geministrator.resources.places_drop
import com.hereliesaz.geministrator.resources.places_not_added_it_is_already_ther
import com.hereliesaz.geministrator.resources.places_choose_your_first_creature
import com.hereliesaz.geministrator.resources.places_every_agent_wears_it_until_y
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.keeperName
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.bisociate_from_here
import com.hereliesaz.geministrator.resources.hud_place_evolve
import com.hereliesaz.geministrator.resources.hud_place_swarm
import com.hereliesaz.geministrator.resources.world_evolve_adopt
import com.hereliesaz.geministrator.resources.world_evolve_use
import com.hereliesaz.geministrator.resources.world_evolve_dismiss
import com.hereliesaz.geministrator.resources.world_evolve_revert
import com.hereliesaz.geministrator.resources.world_evolve_seen
import com.hereliesaz.geministrator.resources.world_merge_placeholder
import com.hereliesaz.geministrator.resources.world_orchestrate_placeholder
import com.hereliesaz.geministrator.resources.world_work_done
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
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * The HUD's places beyond the swarm and the memory. Each is drawn only while there is something to do in it, and each does what it
 * says: Work lists the hives this keeper has run and opens one; Train starts a training swarm for the selected creature's role.
 */
internal class WorldPlaceActions(
    /** Every project with its runs, newest first. */
    val runs: suspend () -> List<Pair<Project, List<WorkflowRun>>>,
    val openRun: (WorkflowRunId) -> Unit,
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
    /** What the stable hatched when a run cleared and the keeper has not yet seen, in words; null when nothing waits. Read in composition (the stable is state). */
    val hatching: () -> HatchingParts? = { null },
    /** The keeper has seen it. */
    val dismissHatching: () -> Unit = {},
    /** What the improvement loop, the role history and the habits layer propose (the queen's own suggestions are Asks): waiting, and adopted (so it can be put back). */
    val proposals: suspend () -> List<ProposalRow> = { emptyList() },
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
    /** Formatted summary of the Queen's append-only score breakdown for Evolve; null when no scores exist yet. */
    val queenScoreSummary: suspend () -> String? = { null },
)

/** What a hatching says, as its parts: which generation, who it came of, what hatched (a breed by name, or a new kind), and a stranger if one came. */
internal data class HatchingParts(val generation: Int, val parents: List<String>, val child: HatchedChild, val stranger: String?)

internal sealed interface HatchedChild {
    data class Breed(val name: String) : HatchedChild
    data object NewKind : HatchedChild
    data object Nothing : HatchedChild
}

/** [hatching] as parts, the breeds named from [catalog] (a breed it does not know is "a bred creature"). Said by [words]. */
internal fun hatchingParts(hatching: Hatching, catalog: BreedCatalog, unknownName: String = "a bred creature"): HatchingParts {
    fun name(key: String): String = catalog[key]?.name ?: unknownName
    return HatchingParts(
        generation = hatching.generation,
        parents = hatching.parents.map(::name),
        child = hatching.child?.let { if (catalog[it] != null) HatchedChild.Breed(name(it)) else HatchedChild.NewKind } ?: HatchedChild.Nothing,
        stranger = hatching.stranger?.let(::name),
    )
}

/** The parts in the person's language: "Generation 3: Sentinel and Weaver hatched a Weaver." */
@Composable
internal fun HatchingParts.words(): String {
    val who = parents.reduceOrNull { a, b -> stringResource(Res.string.hatch_join, a, b) } ?: stringResource(Res.string.hatch_the_swarm)
    val what = when (child) {
        is HatchedChild.Breed -> stringResource(Res.string.hatch_a_breed, child.name)
        HatchedChild.NewKind -> stringResource(Res.string.hatch_new_kind)
        HatchedChild.Nothing -> stringResource(Res.string.hatch_nothing)
    }
    val guest = stranger?.let { stringResource(Res.string.hatch_stranger, it) }.orEmpty()
    return stringResource(Res.string.hatch_line, generation, who, what, guest)
}

/** One proposal as Evolve lists it. [adopted] ones offer to be put back; the others to be adopted or dismissed. */
internal data class ProposalRow(val id: String, val kind: String, val summary: String, val expected: String, val adopted: Boolean, /** An adopted new generation of a template, still a candidate beside its parent: it can be put in use. */ val candidate: Boolean = false)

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
internal data class EvolveChild(val roleId: String, val name: String, val parents: List<String>, val description: String, val lines: List<Pair<org.jetbrains.compose.resources.StringResource, String>>)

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
 * agents, tools, remote agents, the Store); Train is its field. Each section is its own screen (SectionMenu).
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
            val more: @Composable () -> Unit = { settings?.let { SectionMenu(stringResource(Res.string.places_more_swarm), it, SettingsGroup.Swarm, null) } }
            if (actions != null) WorkPanel(actions, liveRunId, onClose, modifier, onEditHive, startInOrchestrate, more)
            else if (settings != null && settings.sectionsIn(SettingsGroup.Swarm).isNotEmpty()) PlaceCard(modifier, stringResource(Res.string.hud_place_swarm), onClose) { more() }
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
 * The hives this keeper has run, newest first: the one on show is in full ink, and tapping another opens it. A search line appears once
 * there are enough to look through; **Merge** (with two or more runs) picks runs to continue from together and asks what the merged hive should do.
 */
@Composable
private fun WorkPanel(
    actions: WorldPlaceActions, liveRunId: WorkflowRunId?, onClose: () -> Unit,
    modifier: Modifier, onEditHive: (HiveEditorSeed) -> Unit, startInOrchestrate: Boolean, extra: @Composable () -> Unit = {},
) {
    val kept by produceState<List<Pair<Project, WorkflowRun>>>(emptyList(), liveRunId) {
        value = try {
            actions.runs().flatMap { (project, runs) -> runs.map { project to it } }.sortedByDescending { it.second.updatedAtEpochMillis }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
    val hives by produceState<List<HiveChoice>>(emptyList(), actions) {
        value = try {
            actions.hives()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
    var orchestrating by remember { mutableStateOf(startInOrchestrate) }
    var chosen by remember { mutableStateOf<HiveChoice?>(null) }
    var hiveObjective by remember { mutableStateOf("") }
    var openingEditor by remember { mutableStateOf(false) }
    var editorError by remember { mutableStateOf<String?>(null) }
    val hiveUnavailable = stringResource(Res.string.places_hive_unavailable)
    val hiveNotOpened = stringResource(Res.string.places_hive_not_opened)
    val editorScope = rememberLoggedScope()
    val placeState = LocalWorldPlace.current
    var query by remember { mutableStateOf("") }
    var merging by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<List<WorkflowRunId>>(emptyList()) }
    var objective by remember { mutableStateOf("") }
    val shown = shownRuns(kept, query)
    PlaceCard(modifier, stringResource(Res.string.hud_place_swarm), onClose, actions = {
        if (hives.isNotEmpty()) HudAction(if (orchestrating) stringResource(Res.string.world_work_done) else stringResource(Res.string.world_work_orchestrate), { orchestrating = !orchestrating; chosen = null; hiveObjective = "" }, tag = "work-orchestrate")
        if (kept.size >= 2) HudAction(if (merging) stringResource(Res.string.world_work_done) else stringResource(Res.string.world_work_merge), { merging = !merging; picked = emptyList(); objective = "" }, tag = "work-merge")
    }) {
        // Orchestrate: pick a hive, say what it should do, and it starts (planned and reviewed first where it holds an Orchestrator).
        if (orchestrating) {
            Column(Modifier.listScroll(240.dp)) {
                for (hive in hives) ChoiceItem(chosen?.id == hive.id, { chosen = hive; editorError = null }, hive.name, tag = "work-hive-${hive.id}") {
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
                                    if (seed != null && chosen?.id == hive.id && orchestrating) onEditHive(seed)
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
        if (liveRunId != null) StillMissing(actions, liveRunId)
        if (kept.size > SEARCH_FROM) HudField(query, { query = it }, stringResource(Res.string.world_work_search), stringResource(Res.string.world_work_search))
        Column(Modifier.listScroll(320.dp)) {
            for ((project, run) in shown) {
                val isPicked = run.id in picked
                val openOrPick = { if (merging) picked = if (isPicked) picked - run.id else picked + run.id else { actions.openRun(run.id); onClose() } }
                val lines: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
                    Text(
                        project.name,
                        style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = if (run.id == liveRunId || isPicked) HudInk else HudInk.copy(alpha = .8f)),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(runStatusWord(run.status).uppercase() + "  ·  " + run.objective.lineSequence().firstOrNull().orEmpty(), style = hudCaps(9), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!merging && run.objective.isNotBlank()) HudAction(stringResource(Res.string.bisociate_from_here), { BisociateSeed.offer(run.objective); placeState?.openMemory(SettingsSection.MemoryWrite) }, tag = "work-bisociate-${run.id.value}")
                }
                if (merging) ChoiceItem(isPicked, openOrPick, project.name, tag = "work-run-${run.id.value}", content = lines)
                else TapItem(openOrPick, project.name, tag = "work-run-${run.id.value}", content = lines)
            }
        }
        // Two or more runs picked: what the merged hive should do, sent with the send glyph.
        val first = kept.firstOrNull { it.second.id == picked.firstOrNull() }?.first
        if (merging && picked.size >= 2 && first != null) {
            val send = stringResource(Res.string.world_train_send)
            val submit = { if (objective.isNotBlank()) { actions.launchFrom(first, objective.trim(), picked); onClose() } }
            HudField(
                objective, { objective = it }, stringResource(Res.string.world_merge_placeholder), send, onSend = submit,
                trailing = { Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (objective.isNotBlank()) HudIconButton(HudGlyph.Send, send, submit, tag = "work-merge-send") } },
            )
        }
        extra()
    }
}

/**
 * What the live hive still needs (its blockers): each unmet one with **Done** and **Drop**, and a line to name another. The queen and the
 * Nanny add them as they find them; this is where the keeper settles them or adds their own. Drawn only for the hive on show.
 */
@Composable
private fun StillMissing(actions: WorldPlaceActions, runId: WorkflowRunId) {
    var revision by remember { mutableIntStateOf(0) }
    val blockers by produceState<List<com.hereliesaz.geministrator.queen.Blocker>>(emptyList(), runId, revision) {
        value = try {
            actions.blockers(runId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
    val scope = rememberLoggedScope()
    var line by remember(runId) { mutableStateOf("") }
    var outcome by remember(runId) { mutableStateOf<Boolean?>(null) }
    val send = stringResource(Res.string.world_train_send)
    val add = {
        val clean = line.trim()
        if (clean.isNotEmpty()) scope.launch {
            outcome = try { actions.addBlocker(runId, clean) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { false }
            if (outcome == true) { line = ""; revision++ }
        }
    }
    fun settle(id: String, state: com.hereliesaz.geministrator.queen.BlockerState) {
        scope.launch {
            try { actions.settleBlocker(runId, id, state) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { }
            revision++
        }
    }
    val unmet = blockers.filter { it.unmet }
    var replanning by remember(runId) { mutableStateOf(false) }
    var replanResult by remember(runId) { mutableStateOf<String?>(null) }
    val replanDone = stringResource(Res.string.places_replanned)
    val replanFailed = stringResource(Res.string.places_replan_failed)
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        actions.replan?.let { replan ->
            if (!replanning) HudAction(stringResource(Res.string.places_replan), {
                replanning = true
                replanResult = null
                scope.launch {
                    replanResult = try { replan(runId) ?: replanDone } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { replanFailed }
                    replanning = false
                    revision++
                }
            }, tag = "replan")
            replanResult?.let { Text(it, style = hudCaps(9)) }
        }
        actions.revise?.let { revise ->
            var objection by remember(runId) { mutableStateOf("") }
            var reviseResult by remember(runId) { mutableStateOf<String?>(null) }
            var revising by remember(runId) { mutableStateOf(false) }
            val reviseDone = stringResource(Res.string.places_revised)
            val reviseFailed = stringResource(Res.string.places_revise_failed)
            val reviseSend = {
                val clean = objection.trim()
                if (clean.isNotEmpty() && !revising) {
                    revising = true
                    reviseResult = null
                    scope.launch {
                        reviseResult = try { revise(clean)?.also { } ?: reviseDone } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { reviseFailed }
                        if (reviseResult == reviseDone) objection = ""
                        revising = false
                        revision++
                    }
                }
            }
            HudField(
                objection, { objection = it }, stringResource(Res.string.places_revise_hint), stringResource(Res.string.places_revise_hint), onSend = reviseSend,
                trailing = { Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (objection.isNotBlank() && !revising) HudIconButton(HudGlyph.Send, stringResource(Res.string.places_revise), reviseSend, tag = "revise-send") } },
            )
            reviseResult?.let { Text(it, style = hudCaps(9)) }
        }
        if (unmet.isNotEmpty()) HudCaption(stringResource(Res.string.places_still_missing))
        for (blocker in unmet) Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(blocker.sentence, style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
            androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                HudAction(stringResource(Res.string.places_done), { settle(blocker.id, com.hereliesaz.geministrator.queen.BlockerState.Done) }, glyph = HudGlyph.Check, tag = "blocker-done-${blocker.id}")
                HudAction(stringResource(Res.string.places_drop), { settle(blocker.id, com.hereliesaz.geministrator.queen.BlockerState.Dropped) }, tag = "blocker-drop-${blocker.id}")
            }
        }
        HudField(
            line, { line = it; outcome = null }, stringResource(Res.string.places_blocker_hint), stringResource(Res.string.places_blocker_field), onSend = add,
            trailing = { Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (line.isNotBlank()) HudIconButton(HudGlyph.Send, send, add, tag = "blocker-add") } },
        )
        if (outcome == false) Text(stringResource(Res.string.places_not_added_it_is_already_ther), style = hudCaps(9))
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
internal fun evolveChildrenOf(roles: List<RoleDefinition>): List<EvolveChild> {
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
        )
    }
}

/**
 * How many things wait on the keeper in Decisions: children to adopt, proposals to decide or put in use, a first creature to choose and a
 * hatching not yet seen. The rail badges Evolve with it.
 */
internal fun decisionsWaiting(children: Int, proposals: List<ProposalRow>, choosingStarter: Boolean, hatched: Boolean): Int =
    children + proposals.count { !it.adopted || it.candidate } + (if (choosingStarter) 1 else 0) + (if (hatched) 1 else 0)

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
    var said by remember { mutableStateOf<String?>(null) }
    val couldNotDecide = stringResource(Res.string.places_not_decided)
    val scope = rememberLoggedScope()
    val hatched = actions.hatching()?.words()
    val stableActions = LocalStable.current
    val choosingStarter = stableActions?.let { needsStarter(it.stable(), it.catalog()) } == true
    PlaceCard(modifier, stringResource(Res.string.hud_place_evolve), onClose) {
        // Nothing but the list stands on Evolve's first screen: what waits on the keeper has a screen of its own.
        val waiting = decisionsWaiting(children.size, proposals, choosingStarter, hatched != null)
        val summary = if (waiting > 0) stringResource(Res.string.places_waiting, waiting) else stringResource(Res.string.places_nothing_waiting)
        ways(MenuScreen(stringResource(Res.string.places_decisions), summary, "evolve-open-decisions") {
            if (waiting == 0) Text(stringResource(Res.string.places_decisions_empty), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
            scoreSummary?.let { summary ->
                Text(summary, style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 13.sp, lineHeight = 18.sp, color = HudDim), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
            }
            // The first creature: one breed the keeper keeps, free and without limit; every agent wears it until given another.
            if (stableActions != null && choosingStarter) Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(stringResource(Res.string.places_choose_your_first_creature), style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
                Text(stringResource(Res.string.places_every_agent_wears_it_until_y), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim))
                Column(Modifier.listScroll(300.dp)) {
                    for (choice in starterChoices(stableActions.catalog())) StableCreatureRow(choice, chosen = false, enabled = true, tag = "starter-${choice.key}") {
                        stableActions.chooseStarter(choice.key); state?.let { it.revision++ }
                    }
                }
            }
            // What the stable hatched when a run cleared: said once, then seen.
            hatched?.let { words ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(words, style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
                    HudAction(stringResource(Res.string.world_evolve_seen), { actions.dismissHatching(); state?.let { it.revision++ } }, glyph = HudGlyph.Check, tag = "evolve-hatching-seen")
                }
            }
            Column {
                for (child in children) SectionItem {
                    Text(child.name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (child.parents.isNotEmpty()) Text(stringResource(Res.string.world_evolve_of, child.parents.joinToString(" · ")).uppercase(), style = hudCaps(9), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (child.description.isNotBlank()) Text(child.description, style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    for ((label, text) in child.lines) Text("${stringResource(label)}: $text", style = hudCaps(9), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    HudAction(stringResource(Res.string.world_evolve_adopt), {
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
                            }
                        }
                    }, glyph = HudGlyph.Check, tag = "evolve-adopt-${child.roleId}")
                }
                for (p in proposals) Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(p.summary, style = TextStyle(fontFamily = hudSerif(), fontSize = 18.sp, color = HudInk), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(p.kind.uppercase() + if (p.adopted) stringResource(Res.string.places_adopted_mark) else "", style = hudCaps(9), maxLines = 1)
                    if (p.expected.isNotBlank()) Text(p.expected, style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val verbs = if (p.adopted) listOfNotNull(ProposalVerb.Use.takeIf { p.candidate }, ProposalVerb.Revert) else listOf(ProposalVerb.Adopt, ProposalVerb.Dismiss)
                        for (verb in verbs) HudAction(
                            when (verb) { ProposalVerb.Adopt -> stringResource(Res.string.world_evolve_adopt); ProposalVerb.Dismiss -> stringResource(Res.string.world_evolve_dismiss); ProposalVerb.Revert -> stringResource(Res.string.world_evolve_revert); ProposalVerb.Use -> stringResource(Res.string.world_evolve_use) },
                            {
                                scope.launch {
                                    said = try {
                                        actions.decide(p.id, verb)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        couldNotDecide
                                    }
                                    reload++
                                    state?.let { it.revision++ }
                                }
                            },
                            tag = "evolve-${verb.name.lowercase()}-${p.id}",
                        )
                    }
                }
            }
            said?.let { Text(it, style = hudCaps(9)) }
        })
    }
}
