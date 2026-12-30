package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.procedural.ActionHabits
import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.HabitStepReplay
import com.hereliesaz.geministrator.memory.procedural.ProcedureOperationDescriptor
import com.hereliesaz.geministrator.memory.procedural.ProcedurePattern
import com.hereliesaz.geministrator.memory.procedural.ProcedureSideEffect
import com.hereliesaz.geministrator.memory.procedural.ReplayLedgerState

/*
 * The pure parts of the Habits panel in Settings > Memory (MemoryHabitsPanel.kt): which habits a search shows, which can be approved to replay,
 * and how a discovered pattern becomes the names and read-only descriptors a candidate needs. Nothing here reads memory or draws.
 */
internal object MemoryHabitsPanelLogic {
    /** The procedure name rule of ProcedureCandidateProposalService.propose. */
    private val NAME = Regex("[a-z][a-z0-9.-]{0,79}")

    /** The operation id rule of ProcedureOperationDescriptor. */
    private val OPERATION_ID = Regex("[a-z][a-z0-9.-]{0,127}")

    /** True when [habit] matches the keeper's search: its operation, a flag's words, or the newest decision's words. An empty search matches all. */
    fun matches(habit: FormedHabit, query: String): Boolean {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return true
        return habit.operation.lowercase().contains(needle) ||
            habit.flags.newest.any { it.text.lowercase().contains(needle) } ||
            (habit.lastDeliberation?.text?.lowercase()?.contains(needle) == true)
    }

    /**
     * The habits whose continued use is the keeper's to decide: ready to replay, and asking first because they handled something that looks
     * like a credential ([ActionHabits.needsApproval]). One already approved stays listed, so that it can be revoked. Any other habit replays
     * without asking.
     */
    fun replayCandidates(habits: List<FormedHabit>, state: ReplayLedgerState): List<FormedHabit> = habits.filter {
        ActionHabits.isAction(it.operation) && it.offered &&
            (state.continuedUseApproved(it.operation) || (ActionHabits.needsApproval(it) && HabitStepReplay.eligible(it, state)))
    }

    /** Whether the keeper has approved [habit]'s continued use: its reruns are then added without a fresh approval task. */
    fun continuedUseApproved(habit: FormedHabit, state: ReplayLedgerState): Boolean = state.continuedUseApproved(habit.operation)

    /** How many habits replay now: active text habits (no approval needed), plus step habits whose continued use the keeper approved. */
    fun approvedCount(habits: List<FormedHabit>, state: ReplayLedgerState): Int {
        val text = state.habits.count { it.status == com.hereliesaz.geministrator.memory.procedural.ReplayStatus.Active }
        val steps = habits.count { state.continuedUseApproved(it.operation) }
        return text + steps
    }

    /** A task id for a proposal from [operation]: letters, digits and dashes only. */
    fun taskIdFor(operation: String): String = "habit-" + operation.replace(Regex("[^A-Za-z0-9-]"), "-")

    /** [text] lower-cased and made into a symbolic identifier: letters, digits, dots and dashes, starting with a letter. Empty when nothing is left. */
    fun slug(text: String): String {
        val cleaned = text.lowercase().replace(Regex("[^a-z0-9.-]+"), "-").trim('-', '.')
        val start = cleaned.indexOfFirst { it in 'a'..'z' }
        return if (start < 0) "" else cleaned.substring(start)
    }

    /** True when [name] is acceptable as a procedure name. */
    fun validName(name: String): Boolean = NAME.matches(name)

    /** A name offered for [pattern]: its task ids in order, joined, cut to fit. A fallback when none can be made. */
    fun suggestedName(pattern: ProcedurePattern): String {
        val joined = slug(pattern.steps.joinToString("-") { slug(it.taskDefinitionId) }.trim('-')).take(80).trimEnd('-', '.')
        return if (validName(joined)) joined else "pattern"
    }

    /** One line saying what [pattern] does: its steps in order. */
    fun stepsLine(pattern: ProcedurePattern): String = pattern.steps.joinToString(" then ") { it.taskDefinitionId }

    /** A pattern can become a candidate only when no attempt of it conflicted or failed and it has steps. */
    fun proposable(pattern: ProcedurePattern): Boolean =
        pattern.steps.isNotEmpty() && pattern.steps.size <= 32 && pattern.conflictingOrFailedAttempts == 0

    /**
     * The read-only operation descriptors a candidate for [pattern] is built from, one per step, or null when a step cannot be named as a
     * symbolic operation. They declare no parameters and no side effect beyond reading: the controller refuses a candidate with any other.
     */
    fun descriptorsFor(pattern: ProcedurePattern): Map<String, ProcedureOperationDescriptor>? {
        val out = linkedMapOf<String, ProcedureOperationDescriptor>()
        for (step in pattern.steps) {
            val id = slug(step.taskDefinitionId).take(128).trimEnd('-', '.')
            if (!OPERATION_ID.matches(id)) return null
            out[step.taskDefinitionId] = ProcedureOperationDescriptor(
                taskDefinitionId = step.taskDefinitionId,
                executorKind = step.executorKind,
                operationId = id,
                sideEffect = ProcedureSideEffect.ReadOnly,
            )
        }
        return out
    }
}
