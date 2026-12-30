package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.orchestration.OrchestrationPlan
import com.hereliesaz.geministrator.template.BuiltInTemplates
import com.hereliesaz.geministrator.template.StepInstantiation
import com.hereliesaz.geministrator.template.TemplateCatalog
import com.hereliesaz.geministrator.template.TemplateKind
import com.hereliesaz.geministrator.workflow.WorkflowGraphValidator
import com.hereliesaz.geministrator.workflow.WorkflowRunFactory
import com.hereliesaz.geministrator.workflow.humanReadable
import com.russhwolf.settings.Settings
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/*
 * Blockers (docs/Step-Templates.md). A blocker is something that has to be created or obtained for THIS hive to be
 * complete: a document, a page, a table, files on a branch, a read or a change of a connected tool. It is typed data on
 * the run, not a model's opinion: an id, one plain sentence, optionally the id of a starting template from the closed
 * catalog, optionally the step that makes it, and a state. The planner can name them in its plan, the queen can add
 * them in the middle of a run, the keeper can add and change them, and the Nanny's findings can carry them to the next
 * hive. Nothing here calls a model, and nothing here adds a screen: the queen says what is missing in Messages, and
 * the hive is not called reached while one is open (see hiveReached).
 */

@Serializable
enum class BlockerState { Open, InProgress, Done, Dropped }

/** Who put a blocker on the hive, so Messages can say it in plain words. */
@Serializable
enum class BlockerOrigin { Planner, Queen, Nanny, Keeper }

@Serializable
data class Blocker(
    val id: String,
    /** One plain line, from the planner, the queen, the keeper or the Nanny; shown on its own quoted line, never as her sentence. */
    val sentence: String,
    /** A template or preset of the closed catalog ([BuiltInTemplates.byId]) to start from, or null for none. */
    val templateId: String? = null,
    /** The step of the swarm that makes it, once there is one. */
    val stepId: String? = null,
    val state: BlockerState = BlockerState.Open,
    val origin: BlockerOrigin = BlockerOrigin.Planner,
    /** The step that is waiting on this blocker (a step held for an input it does not have); its Work tab (which leads to the swarm editor) is where the keeper can supply it. */
    val forStep: String? = null,
) {
    /** True while the hive is held: the blocker is open or being made. */
    val unmet: Boolean get() = state == BlockerState.Open || state == BlockerState.InProgress
}

/** The result of giving a blocker a step made from its starting template. */
sealed interface BlockerAssignment {
    data class Assigned(val definition: WorkflowDefinition, val blocker: Blocker) : BlockerAssignment
    data class Rejected(val reason: String) : BlockerAssignment
}

@Serializable
private data class BlockerTemplateFact(val id: String, val effectful: Boolean)

/** The closed catalog, as far as a starting template is checked against it. */
private fun blockerTemplates(): List<BlockerTemplateFact> = BuiltInTemplates.byId.values.map { BlockerTemplateFact(it.id, it.effectful) }

@Serializable
private data class BlockerStartingAsk(val templateId: String?, val byKeeper: Boolean, val templates: List<BlockerTemplateFact>)

@Serializable
private data class BlockerParsed(val sentence: String, val templateId: String?, val stepId: String?)

@Serializable
private data class BlockerPlanAsk(val stepIds: List<String>, val blockers: List<String>, val templates: List<BlockerTemplateFact>)

@Serializable
private data class BlockerWanted(
    val id: String,
    val sentence: String,
    val templateId: String?,
    val stepId: String?,
    val byKeeper: Boolean,
    val origin: BlockerOrigin?,
    val forStep: String?,
)

@Serializable
private data class BlockerAddAsk(val existing: List<Blocker>, val wanted: BlockerWanted, val templates: List<BlockerTemplateFact>)

/** What became of the blocker at [at]: its state, and the step it now follows when that is new. */
@Serializable
private data class BlockerChange(val at: Int, val state: BlockerState, val stepId: String?)

@Serializable
private data class BlockerRunAsk(val swarm: LifecycleSwarm, val blockers: List<Blocker>)

@Serializable
private data class BlockerFinding(val subject: String, val observation: String, val taskId: String?)

@Serializable
private data class BlockerFindingsAsk(val existing: List<Blocker>, val findings: List<BlockerFinding>, val stepIds: List<String>)

@Serializable
private data class BlockerLiveAsk(val swarm: LifecycleSwarm, val blockers: List<Blocker>, val findings: List<BlockerFinding>)

@Serializable
private data class BlockerLived(val added: List<Blocker>, val changes: List<BlockerChange>)

@Serializable
private data class BlockerPortFact(val name: String, val required: Boolean)

@Serializable
private data class BlockerStartingStep(val effectful: Boolean, val inputs: List<BlockerPortFact>)

@Serializable
private data class BlockerStepAsk(val blocker: Blocker, val template: BlockerStartingStep?, val stepIds: List<String>, val byKeeper: Boolean)

@Serializable
private data class BlockerStepAnswer(val refused: String?, val stepId: String, val name: String, val port: String?)

private fun blockerFinding(finding: NannyFinding): BlockerFinding = BlockerFinding(finding.subject, finding.observation, finding.taskId)

private fun withChanges(blockers: List<Blocker>, changes: List<BlockerChange>): List<Blocker> {
    if (changes.isEmpty()) return blockers
    val out = blockers.toMutableList()
    changes.forEach { out[it.at] = out[it.at].copy(state = it.state, stepId = it.stepId ?: out[it.at].stepId) }
    return out
}

/** [definition] and [run], each step held for a missing input carrying the sentence that says so. */
private fun heldSwarm(definition: WorkflowDefinition, run: WorkflowRun): LifecycleSwarm =
    lifecycleSwarm(definition, run) { task ->
        if (run.taskRuns[task.id]?.blockingReason?.code != WorkflowRunFactory.CONTRACT_INPUT_MISSING) return@lifecycleSwarm null
        val needs = task.contract?.let(StepInstantiation::missingInputs).orEmpty()
        if (needs.isEmpty()) null else queenText(task.name, 60) + " needs its " + needs.joinToString(", ")
    }

/** Which blockers are added and what state each is in is the queen's rule, in Rust (`lifecycle/blockers.rs`). */
object Blockers {
    const val MAX = 8

    /**
     * The starting template, kept only when it is in the closed catalog; for the queen only one that changes nothing
     * outside its own output (a keeper may name any). Anything else becomes "none".
     */
    fun startingTemplate(templateId: String?, byKeeper: Boolean): String? =
        askQueenRules("lifecycle.startingTemplate", BlockerStartingAsk(templateId, byKeeper, blockerTemplates()))

    /** `sentence`, `sentence => template-id` or `sentence => template-id @ step-id` as its three parts (the last two may be null). */
    fun parse(raw: String): Triple<String, String?, String?> {
        val parsed = askQueenRules<String, BlockerParsed>("lifecycle.parseBlocker", raw)
        return Triple(parsed.sentence, parsed.templateId, parsed.stepId)
    }

    /** The blockers the planner named in [plan]: bounded, cleaned, no repeats; unknown templates and steps are dropped. */
    fun nominated(plan: OrchestrationPlan): List<Blocker> =
        askQueenRules("lifecycle.nominatedBlockers", BlockerPlanAsk(plan.steps.map { it.id }, plan.blockers, blockerTemplates()))

    /**
     * [existing] with one more blocker, or [existing] when the sentence is blank, already there, or the list is full.
     * An empty [id] gets the next free `b<n>`.
     */
    fun add(
        existing: List<Blocker>,
        id: String,
        sentence: String,
        templateId: String?,
        stepId: String?,
        byKeeper: Boolean,
        origin: BlockerOrigin? = null,
        forStep: String? = null,
    ): List<Blocker> {
        val wanted = BlockerWanted(id, sentence, templateId, stepId, byKeeper, origin, forStep)
        val added = askQueenRules<BlockerAddAsk, Blocker?>("lifecycle.addBlocker", BlockerAddAsk(existing, wanted, blockerTemplates()))
        return if (added == null) existing else existing + added
    }

    /** The keeper's own mark on blocker [id]: only Done or Dropped (the other states follow the run); unchanged for anything else or for no such blocker. */
    fun keeperMark(existing: List<Blocker>, id: String, state: BlockerState): List<Blocker> =
        if (askQueenRules<BlockerState, Boolean>("lifecycle.keeperMarks", state)) setState(existing, id, state) else existing

    /** [existing] with blocker [id] in [state]; unchanged when there is none. The keeper's mark (Done, Dropped) holds. */
    fun setState(existing: List<Blocker>, id: String, state: BlockerState): List<Blocker> =
        existing.map { if (it.id == id) it.copy(state = state) else it }

    /**
     * What each blocker's state is now, from the run (pure). Done and Dropped are marks that hold. Otherwise a blocker with a
     * step follows that step: finished means Done, working means InProgress, failed or stopped means Open again; a
     * step the swarm no longer has leaves the blocker as it was. One with no step of its own is resolved by what the
     * creatures hand in.
     */
    fun resolved(blockers: List<Blocker>, definition: WorkflowDefinition, run: WorkflowRun): List<Blocker> {
        if (blockers.isEmpty()) return blockers
        val changes = askQueenRules<BlockerRunAsk, List<BlockerChange>>(
            "lifecycle.resolveBlockers",
            BlockerRunAsk(lifecycleSwarm(definition, run), blockers),
        )
        return withChanges(blockers, changes)
    }

    /**
     * The queen's own addition in the middle of a run: a step held because a required input has no value means something
     * this hive needs is missing. One blocker per such step, never re-added (not even after the keeper dropped it); the
     * step's own Work tab, which leads to the swarm editor where its inputs are set, is where it is changed. No model.
     */
    fun fromHeldSteps(existing: List<Blocker>, definition: WorkflowDefinition, run: WorkflowRun): List<Blocker> {
        val added = askQueenRules<BlockerRunAsk, List<Blocker>>("lifecycle.heldBlockers", BlockerRunAsk(heldSwarm(definition, run), existing))
        return if (added.isEmpty()) existing else existing + added
    }

    /** The Nanny's findings that name something missing, added once each (also not after the keeper dropped it). */
    fun fromNannyFindings(existing: List<Blocker>, findings: List<NannyFinding>, definition: WorkflowDefinition? = null): List<Blocker> {
        if (findings.isEmpty()) return existing
        val added = askQueenRules<BlockerFindingsAsk, List<Blocker>>(
            "lifecycle.nannyBlockers",
            BlockerFindingsAsk(existing, findings.map(::blockerFinding), definition?.tasks?.map { it.id.value }.orEmpty()),
        )
        return if (added.isEmpty()) existing else existing + added
    }

    /** The blockers as the run stands now: what the queen and the Nanny found added, then what the creatures made resolved. */
    fun live(existing: List<Blocker>, definition: WorkflowDefinition, run: WorkflowRun, findings: List<NannyFinding>): List<Blocker> {
        val lived = askQueenRules<BlockerLiveAsk, BlockerLived>(
            "lifecycle.liveBlockers",
            BlockerLiveAsk(heldSwarm(definition, run), existing, findings.map(::blockerFinding)),
        )
        return withChanges(if (lived.added.isEmpty()) existing else existing + lived.added, lived.changes)
    }

    /** The blockers that still hold the hive. */
    fun unmet(blockers: List<Blocker>): List<Blocker> = blockers.filter { it.unmet }

    /**
     * What a finished hive hands to the next one (the carry-forward): every blocker still unmet, open again and without a
     * step, so the next swarm is planned knowing what is still missing. A Nanny finding that names something missing is
     * added the same way, through [add].
     */
    fun carryForward(finished: List<Blocker>): List<Blocker> =
        askQueenRules<List<Blocker>, List<Int>>("lifecycle.carryForward", finished)
            .map { finished[it].copy(state = BlockerState.Open, stepId = null) }

    /**
     * Gives [blocker] a step made from its starting template: the template's own contract, the version the catalog has now,
     * its first required input set to the blocker's sentence. The queen may do this only for a template that changes
     * nothing outside its output ([byKeeper] false); an effectful one is the keeper's, and it carries its approval. The
     * swarm is checked by the existing validation; a swarm that fails it is not changed.
     */
    fun assignStep(
        definition: WorkflowDefinition,
        blocker: Blocker,
        catalog: TemplateCatalog? = null,
        byKeeper: Boolean = false,
    ): BlockerAssignment {
        val template = blocker.templateId?.let { BuiltInTemplates.byId[it] }
        val facts = template?.let { t -> BlockerStartingStep(t.effectful, t.inputs.map { BlockerPortFact(it.name, it.required) }) }
        val seat = askQueenRules<BlockerStepAsk, BlockerStepAnswer>(
            "lifecycle.blockerStep",
            BlockerStepAsk(blocker, facts, definition.tasks.map { it.id.value }, byKeeper),
        )
        when (seat.refused) {
            null -> Unit
            "NoTemplate" -> return BlockerAssignment.Rejected("This blocker has no starting template.")
            "UnknownTemplate" -> return BlockerAssignment.Rejected("Unknown starting template.")
            "Effectful" -> return BlockerAssignment.Rejected("Only the user may start a step that changes something.")
            "HasStep" -> return BlockerAssignment.Rejected("This blocker already has a step.")
            else -> error("unknown refusal ${seat.refused}")
        }
        val made = checkNotNull(template)
        val inputs = seat.port?.let { mapOf(it to blocker.sentence) }.orEmpty()
        val base = catalog?.current(TemplateKind.Step, made.id) ?: made.base()
        val task = StepInstantiation.task(made, base, TaskDefinitionId(seat.stepId), seat.name, inputs)
        val candidate = definition.copy(tasks = definition.tasks + task)
        val errors = WorkflowGraphValidator.validate(candidate)
        if (errors.isNotEmpty()) return BlockerAssignment.Rejected(errors.joinToString(" ") { it.humanReadable() })
        return BlockerAssignment.Assigned(candidate, blocker.copy(stepId = seat.stepId, state = BlockerState.InProgress))
    }
}

/**
 * What she says once in Messages about each blocker: one still unmet is said as what is missing (in her own words when she
 * or the Nanny found it in the middle of the run), one the creatures have made as made. The blocker's own words are on a
 * quoted line, never in her sentence. A blocker links to its step when it has one, else to the step that waits on it (its
 * Work tab, which leads to where its inputs are set), else to the Story. Stable ids.
 */
internal fun blockerNotes(runId: String, definition: WorkflowDefinition, run: WorkflowRun, blockers: List<Blocker>): List<QueenNote> {
    if (blockers.isEmpty()) return emptyList()
    val swarm = lifecycleSwarm(definition, run).copy(runId = runId)
    return askQueenRules<BlockerRunAsk, List<LifecycleNote>>("lifecycle.blockerNotes", BlockerRunAsk(swarm, blockers)).map { it.note() }
}

/** What the app keeps of every run's blockers across a restart: one JSON value, run id to its blockers. Unreadable reads as none. */
object BlockerBook {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = MapSerializer(String.serializer(), ListSerializer(Blocker.serializer()))

    fun encode(book: Map<String, List<Blocker>>): String = json.encodeToString(serializer, book)

    fun decode(text: String?): Map<String, List<Blocker>> {
        if (text.isNullOrBlank()) return emptyMap()
        return try {
            json.decodeFromString(serializer, text)
        } catch (_: Exception) {
            emptyMap()
        }
    }
}

/** [BlockerBook] in a Settings store (the one the workflow persistence keeps beside the runs). Callers hand it a store that may hold long values. */
class BlockerStore(private val settings: Settings, private val key: String = DEFAULT_KEY) {
    fun load(): Map<String, List<Blocker>> = BlockerBook.decode(settings.getStringOrNull(key))

    fun save(book: Map<String, List<Blocker>>) {
        settings.putString(key, BlockerBook.encode(book))
    }

    companion object {
        const val DEFAULT_KEY = "aive.blockers.v1"
    }
}
