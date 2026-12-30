package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.memory.procedural.HabitInvocation
import com.hereliesaz.geministrator.memory.procedural.RoleInstructionApproval
import com.hereliesaz.geministrator.memory.procedural.RoleInstructionProposalLedger
import com.hereliesaz.geministrator.queen.askQueenRules
import com.hereliesaz.geministrator.workflow.improvement.ImprovementApplier
import com.hereliesaz.geministrator.workflow.improvement.ImprovementKind
import com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal
import com.hereliesaz.geministrator.workflow.improvement.ImprovementSource
import com.hereliesaz.geministrator.workflow.improvement.ImprovementStore
import com.hereliesaz.geministrator.workflow.improvement.ProposalStatus
import com.hereliesaz.geministrator.workflow.improvement.SelfImprovementLoop
import com.hereliesaz.geministrator.workflow.improvement.improvementLimits
import com.hereliesaz.geministrator.workflow.schedule.WorkflowScheduleStore
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/** A role-instruction proposal in the ledger of the mechanism that made it. */
@Serializable
private data class ImprovementLedgerDraft(val id: String, val createdAtEpochMillis: Long)

@Serializable
private data class ImprovementRoute(
    val status: ProposalStatus,
    val source: ImprovementSource,
    val sourceRef: String?,
    val createdAtEpochMillis: Long,
    val drafts: List<ImprovementLedgerDraft>,
)

@Serializable
private data class ImprovementStepWaits(val id: TaskDefinitionId, val dependsOn: Set<TaskDefinitionId>)

@Serializable
private data class ImprovementRemoval(val step: String, val tasks: List<ImprovementStepWaits>)

@Serializable
private data class ImprovementRetirement(val candidate: Boolean, val currentVersion: Int?, val version: Int)

/** What a decision made on the Improvement screen came to. The screen words it; nothing here does. */
internal sealed interface AdoptionResult {
    /** Applied and recorded. */
    data object Done : AdoptionResult

    /** A kind the app does not apply by itself: recorded as noted, for the keeper to do by hand. */
    data object Noted : AdoptionResult

    /** The role changed since the proposal was drafted; it was set aside and nothing was applied. */
    data object Stale : AdoptionResult

    /** It is no longer waiting (already decided, or no longer in the ledger); nothing was applied. */
    data object AlreadyDecided : AdoptionResult

    /** It cannot be applied as written; nothing was applied. */
    data class Cannot(val why: String) : AdoptionResult

    /** Applying it would leave the self-improvement loop breaking its own rules ([LoopIntegrity]); nothing was applied. */
    data class BreaksLoop(val violations: List<String>) : AdoptionResult

    /** The text is not what it was when adopted, or the hive is gone, so it cannot be put back. */
    data object RevertConflict : AdoptionResult

    /** The save failed; nothing was recorded as adopted. */
    data class SaveFailed(val reason: String) : AdoptionResult

    /** It was applied, but the ledger no longer held it as waiting, so the change is not on record. */
    data object NotRecorded : AdoptionResult
}

/**
 * Adopts, reverts and dismisses what the Improvement screen lists (docs/architecture/SELF_IMPROVEMENT.md §3a). One
 * decision runs at a time: a second one on the same proposal (a double tap) waits, then finds it already decided and
 * changes nothing. Roles and hives are read when the decision runs, not when the screen was drawn, so an edit made in
 * between is never written over; and a proposal is recorded as decided only after the change was saved.
 */
internal class ImprovementAdoption(
    private val store: ImprovementStore,
    private val host: WorkflowLibraryHost?,
    /** Replaces the instructions of one installed role (the Mind's save path); throws when it could not be saved. */
    private val saveRole: suspend (roleId: String, instructions: String) -> Unit,
    private val roleLedger: () -> RoleInstructionProposalLedger = { RoleInstructionProposalsHost.ledger },
    private val now: () -> Long = ::currentEpochMillis,
    /** The keeper's adopted template revisions (the lineage of step templates and roles); null when none is kept. */
    private val templates: com.hereliesaz.geministrator.template.TemplateStore? = null,
    /** How the swarm decides; null while no runtime is at hand. */
    private val decisionRules: com.hereliesaz.geministrator.queen.DecisionRuleStore? = null,
) {
    private val decisions = Mutex()

    private suspend fun roles(): List<RoleDefinition> = host?.installedRoles().orEmpty()

    private suspend fun authoredHives(): List<WorkflowDefinition> =
        host?.entries()?.filter { it.origin == WorkflowLibraryOrigin.Authored }?.map { it.definition }.orEmpty()

    private suspend fun waiting(id: String, status: ProposalStatus): ImprovementProposal? =
        store.state().proposals.firstOrNull { it.id == id && it.status == status }

    private fun recorded(applied: AdoptionResult, decided: Boolean): AdoptionResult = if (decided) applied else AdoptionResult.NotRecorded

    private suspend fun save(action: suspend () -> Unit): AdoptionResult.SaveFailed? =
        try {
            action()
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            AdoptionResult.SaveFailed(plainFailureLineOutsideComposition(failure.message))
        }

    suspend fun adopt(id: String): AdoptionResult = decisions.withLock {
        // Undecided, or turned down or put back before: any of those can be adopted.
        val proposal = store.state().proposals.firstOrNull { it.id == id && it.status in improvementLimits.adoptable }
            ?: return@withLock AdoptionResult.AlreadyDecided
        val was = proposal.status
        val roles = roles()
        val hives = authoredHives()
        val at = now()
        val drafts = if (proposal.source == ImprovementSource.RoleHistory) {
            roleLedger().state.value.proposals.map { ImprovementLedgerDraft(it.id, it.createdAtEpochMillis) }
        } else {
            emptyList()
        }
        val route = askQueenRules<ImprovementRoute, String>(
            "improvement.adoptRoute",
            ImprovementRoute(was, proposal.source, proposal.sourceRef, proposal.createdAtEpochMillis, drafts),
        )
        if (route != "Plan") {
            // Decided by the mechanism that made it: its own check that the role is still as it was drafted against.
            val ledger = roleLedger()
            val before = roles.firstOrNull { it.id.value == proposal.target }?.instructions
            suspend fun drafted() = store.merge { com.hereliesaz.geministrator.workflow.improvement.ProposalMirrors.roleHistory(it, ledger.state.value, at) }
            // Drafted again since the keeper read it: they read the new text before it is applied.
            if (route == "Redrafted") {
                drafted()
                return@withLock AdoptionResult.Stale
            }
            return@withLock when (val result = ledger.evaluate(proposal.sourceRef!!, roles)) {
                is RoleInstructionApproval.Applied -> {
                    save { saveRole(proposal.target, result.role.instructions) }?.let { return@withLock it }
                    ledger.markApproved(proposal.sourceRef!!)
                    // The approval is now visible to the mirror too, which may record the same adoption first: either way it is on record.
                    val decided = store.decide(proposal.id) {
                        it.copy(status = ProposalStatus.Adopted, decidedAtEpochMillis = at, appliedBefore = before, appliedAfter = result.role.instructions)
                    } || waiting(proposal.id, ProposalStatus.Adopted)?.appliedAfter == result.role.instructions
                    appLog("Improvement", "Adopted: ${proposal.summary}")
                    recorded(AdoptionResult.Done, decided)
                }
                RoleInstructionApproval.Stale -> {
                    drafted()
                    AdoptionResult.Stale
                }
                RoleInstructionApproval.NotFound -> AdoptionResult.Stale
            }
        }
        when (val plan = ImprovementApplier.plan(proposal, roles, hives, templates?.revisions().orEmpty(), at, decisionRules?.rules())) {
            is ImprovementApplier.Plan.TemplateRevision -> {
                val store = templates ?: return@withLock AdoptionResult.Cannot("No template store is available.")
                if (plan.stale) {
                    this.store.decide(proposal.id, was) { it.copy(status = ProposalStatus.Superseded, decidedAtEpochMillis = at, note = "The template changed since it was drafted.") }
                    return@withLock AdoptionResult.Stale
                }
                // The keeper's adoption is the selection: the revision is recorded only if its version is still free.
                val recordedRevision = try {
                    store.adopt(plan.revision)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    return@withLock AdoptionResult.SaveFailed(plainFailureLineOutsideComposition(failure.message))
                }
                if (!recordedRevision) return@withLock AdoptionResult.Stale
                val decided = this.store.decide(proposal.id, was) { it.copy(status = ProposalStatus.Adopted, decidedAtEpochMillis = at, appliedBefore = plan.before, appliedAfter = plan.after) }
                appLog("Improvement", "Adopted: ${proposal.summary} (${plan.kind.label} ${plan.templateId})")
                recorded(AdoptionResult.Done, decided)
            }
            is ImprovementApplier.Plan.RoleInstructions -> {
                save { saveRole(plan.roleId, plan.after) }?.let { return@withLock it }
                val decided = store.decide(proposal.id, was) { it.copy(status = ProposalStatus.Adopted, decidedAtEpochMillis = at, appliedBefore = plan.before, appliedAfter = plan.after) }
                appLog("Improvement", "Adopted: ${proposal.summary} (role ${plan.roleId})")
                recorded(AdoptionResult.Done, decided)
            }
            is ImprovementApplier.Plan.HiveStepObjective -> {
                val hive = hives.first { it.id.value == plan.hiveId }
                val library = host ?: return@withLock AdoptionResult.Cannot("No swarm library is available.")
                // The loop is held to its own rules: a change that would make it hold something up, change something or
                // stop examining itself is refused, with the reasons, before anything is saved.
                ImprovementApplier.loopViolations(hive, plan, roles).takeIf { it.isNotEmpty() }?.let { return@withLock AdoptionResult.BreaksLoop(it) }
                save { library.saveAuthored(ImprovementApplier.applyTo(hive, plan)) }?.let { return@withLock it }
                val decided = store.decide(proposal.id, was) { it.copy(status = ProposalStatus.Adopted, decidedAtEpochMillis = at, appliedBefore = plan.before, appliedAfter = plan.after) }
                appLog("Improvement", "Adopted: ${proposal.summary} (${plan.hiveId}/${plan.taskId})")
                recorded(AdoptionResult.Done, decided)
            }
            is ImprovementApplier.Plan.DecisionRule -> {
                val rules = decisionRules ?: return@withLock AdoptionResult.Cannot("The decision rules are not available.")
                save { rules.setDisputeRounds(plan.after) }?.let { return@withLock it }
                val decided = store.decide(proposal.id, was) { it.copy(status = ProposalStatus.Adopted, decidedAtEpochMillis = at, appliedBefore = "${plan.before}", appliedAfter = "${plan.after}") }
                appLog("Improvement", "Adopted: ${proposal.summary} (${plan.rule})")
                recorded(AdoptionResult.Done, decided)
            }
            is ImprovementApplier.Plan.Manual -> {
                val decided = store.decide(proposal.id, was) { it.copy(status = ProposalStatus.Adopted, decidedAtEpochMillis = at, note = plan.why) }
                appLog("Improvement", "Noted: ${proposal.summary}")
                recorded(AdoptionResult.Noted, decided)
            }
            is ImprovementApplier.Plan.Cannot -> AdoptionResult.Cannot(plan.why)
        }
    }

    /**
     * Adopts the habit offered as [id] by adding its step to the hive [hiveId]: [step] makes the task (`HabitInvocation`), and the offer is
     * recorded as adopted only once the hive that holds it is saved, with the step that was added, so [revert] can take it out again.
     */
    suspend fun adoptHabit(id: String, hiveId: String, step: suspend (ImprovementProposal) -> HabitInvocation.Result): AdoptionResult = decisions.withLock {
        val proposal = store.state().proposals.firstOrNull { it.id == id && it.kind == ImprovementKind.HabitTask && it.status in improvementLimits.adoptable }
            ?: return@withLock AdoptionResult.AlreadyDecided
        val library = host ?: return@withLock AdoptionResult.Cannot("No swarm library is available.")
        val hive = authoredHives().firstOrNull { it.id.value == hiveId } ?: return@withLock AdoptionResult.Cannot("No hive '$hiveId' of yours is on this device.")
        val task = when (val made = step(proposal)) {
            is HabitInvocation.Result.Refused -> return@withLock AdoptionResult.Cannot(made.reason)
            is HabitInvocation.Result.Proposed -> made.task
        }
        val held = hive.tasks.mapTo(hashSetOf()) { it.id }
        var saved = hive
        save { saved = library.addProposedTasks(hive.id, listOf(task)) }?.let { return@withLock it }
        // The library gives the step a fresh id when its own is taken.
        val added = saved.tasks.first { it.id !in held && it.name == task.name }.id.value
        val decided = store.decide(proposal.id, proposal.status) {
            it.copy(status = ProposalStatus.Adopted, decidedAtEpochMillis = now(), appliedBefore = "", appliedAfter = "$hiveId/$added")
        }
        appLog("Improvement", "Adopted: ${proposal.summary} ($hiveId/$added)")
        recorded(AdoptionResult.Done, decided)
    }

    suspend fun revert(id: String): AdoptionResult = decisions.withLock {
        val proposal = waiting(id, ProposalStatus.Adopted) ?: return@withLock AdoptionResult.AlreadyDecided
        val before = proposal.appliedBefore
        if (before == null) {
            return@withLock recorded(AdoptionResult.Done, store.decide(proposal.id, ProposalStatus.Adopted) { it.copy(status = ProposalStatus.Reverted, decidedAtEpochMillis = now()) })
        }
        val at = now()
        when (proposal.kind) {
            ImprovementKind.TaskTemplate -> {
                // Retiring archives the branch (it stays in the lineage); only the newest line can be put back.
                val store = templates ?: return@withLock AdoptionResult.RevertConflict
                val revision = store.revisions().lastOrNull { it.proposalId == proposal.id } ?: return@withLock AdoptionResult.RevertConflict
                val catalog = com.hereliesaz.geministrator.template.TemplateCatalog(
                    com.hereliesaz.geministrator.template.BuiltInTemplates.bases(roles()),
                    store.revisions(),
                )
                val stillCurrent = askQueenRules<ImprovementRetirement, Boolean>(
                    "improvement.canRetire",
                    ImprovementRetirement(
                        candidate = revision.status == com.hereliesaz.geministrator.template.TemplateStatus.Candidate,
                        currentVersion = catalog.current(revision.kind, revision.templateId)?.version,
                        version = revision.version,
                    ),
                )
                if (!stillCurrent) return@withLock AdoptionResult.RevertConflict
                save {
                    store.merge { all ->
                        com.hereliesaz.geministrator.template.TemplateCatalog.retire(all, revision.kind, revision.templateId, revision.version)
                    }
                }?.let { return@withLock it }
            }
            ImprovementKind.RoleInstruction -> {
                val current = roles().firstOrNull { it.id.value == proposal.target }?.instructions
                if (!ImprovementApplier.canRevert(proposal, current)) return@withLock AdoptionResult.RevertConflict
                save { saveRole(proposal.target, before) }?.let { return@withLock it }
            }
            ImprovementKind.DecisionRule -> {
                val rules = decisionRules ?: return@withLock AdoptionResult.RevertConflict
                val value = before.toIntOrNull() ?: return@withLock AdoptionResult.RevertConflict
                // Changed again since: the newer change is not undone by taking this one back.
                if (!ImprovementApplier.canRevert(proposal, "${rules.rules().disputeRounds}")) return@withLock AdoptionResult.RevertConflict
                save { rules.setDisputeRounds(value) }?.let { return@withLock it }
            }
            ImprovementKind.HabitTask -> {
                val added = proposal.appliedAfter ?: return@withLock AdoptionResult.RevertConflict
                val hive = authoredHives().firstOrNull { it.id.value == added.substringBefore('/') } ?: return@withLock AdoptionResult.RevertConflict
                val step = added.substringAfter('/')
                // The step, and the approval put in front of it when the habit asks for one.
                val out = askQueenRules<ImprovementRemoval, List<String>?>(
                    "improvement.habitRemoval",
                    ImprovementRemoval(step, hive.tasks.map { ImprovementStepWaits(it.id, it.dependsOn) }),
                ) ?: return@withLock AdoptionResult.RevertConflict
                val kept = hive.tasks.filterNot { it.id.value in out }
                val library = host ?: return@withLock AdoptionResult.RevertConflict
                save { library.saveAuthored(hive.copy(tasks = kept)) }?.let { return@withLock it }
            }
            else -> {
                val hiveId = proposal.target.substringBefore('/')
                val taskId = proposal.target.substringAfter('/', "")
                val hive = authoredHives().firstOrNull { it.id.value == hiveId } ?: return@withLock AdoptionResult.RevertConflict
                val current = hive.tasks.firstOrNull { it.id.value == taskId }?.objective
                if (!ImprovementApplier.canRevert(proposal, current)) return@withLock AdoptionResult.RevertConflict
                val library = host ?: return@withLock AdoptionResult.RevertConflict
                save { library.saveAuthored(hive.copy(tasks = hive.tasks.map { if (it.id.value == taskId) it.copy(objective = before) else it })) }?.let { return@withLock it }
            }
        }
        val decided = store.decide(proposal.id, ProposalStatus.Adopted) { it.copy(status = ProposalStatus.Reverted, decidedAtEpochMillis = at) }
        appLog("Improvement", "Reverted: ${proposal.summary}")
        recorded(AdoptionResult.Done, decided)
    }

    /**
     * The keeper's selection of a new template generation: an adopted proposal whose revision is still a candidate beside
     * its parent becomes the generation new steps use, once it has a new generation's worth of evidence behind it. The
     * parent keeps its place in the lineage; Revert retires the selected branch and the parent runs again.
     */
    suspend fun select(id: String): AdoptionResult = decisions.withLock {
        val proposal = waiting(id, ProposalStatus.Adopted) ?: return@withLock AdoptionResult.AlreadyDecided
        if (proposal.kind != ImprovementKind.TaskTemplate) return@withLock AdoptionResult.AlreadyDecided
        val kept = templates ?: return@withLock AdoptionResult.Cannot("No template store is available.")
        val revision = kept.revisions().firstOrNull { it.proposalId == proposal.id && it.status == com.hereliesaz.geministrator.template.TemplateStatus.Candidate }
            ?: return@withLock AdoptionResult.AlreadyDecided
        // The evidence was counted by the code that drafted the proposal, never read from the Nanny's words.
        val evidence = try {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                .decodeFromString(com.hereliesaz.geministrator.template.TemplateRevisionDraft.serializer(), proposal.newText).evidenceSteps
        } catch (_: Exception) {
            0
        }
        var selected = false
        val at = now()
        val failed = save {
            kept.merge { all ->
                val next = com.hereliesaz.geministrator.template.TemplateCatalog.select(all, revision.kind, revision.templateId, revision.version, evidence, at)
                selected = next != null
                next ?: all
            }
        }
        if (failed != null) return@withLock failed
        if (!selected) return@withLock AdoptionResult.Cannot("A new generation needs at least ${com.hereliesaz.geministrator.template.GENETIC_MIN_STEPS} steps of evidence; there are $evidence.")
        appLog("Improvement", "Selected: ${proposal.summary} (${revision.kind.label} ${revision.templateId})")
        AdoptionResult.Done
    }

    suspend fun dismiss(id: String): AdoptionResult = decisions.withLock {
        val proposal = waiting(id, ProposalStatus.Proposed) ?: return@withLock AdoptionResult.AlreadyDecided
        if (!store.decide(proposal.id) { it.copy(status = ProposalStatus.Dismissed, decidedAtEpochMillis = now()) }) return@withLock AdoptionResult.AlreadyDecided
        // A proposal from run history is dismissed there too, so its lines are never offered again.
        if (proposal.source == ImprovementSource.RoleHistory) proposal.sourceRef?.let { roleLedger().dismiss(it) }
        AdoptionResult.Done
    }

    companion object {
        /**
         * Asks the ticker to start the loop's schedule once, at its next look. It is **not** turned on: a schedule that was
         * off stays off, and one that is on keeps its own cadence. False when there is no such schedule.
         */
        suspend fun runCycleNow(schedules: WorkflowScheduleStore): Boolean {
            val schedule = schedules.all().firstOrNull { it.id == SelfImprovementLoop.SCHEDULE_ID } ?: return false
            schedules.put(schedule.copy(runNowRequested = true))
            return true
        }
    }
}
