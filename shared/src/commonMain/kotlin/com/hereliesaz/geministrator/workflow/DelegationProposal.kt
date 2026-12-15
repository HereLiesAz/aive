package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.control.ControlRedaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json

/**
 * A specialist may not hand work to a peer. What it may do is PROPOSE a step to the keeper: text only, held here until the keeper approves it
 * (which adds an ordinary step, behind its own approval gate, through the same amendment path as any approved plan) or declines it. Nothing in
 * this file starts, queues or sends anything to a peer.
 */
internal data class DelegationProposal(
    val id: String,
    val project: String,
    val run: String,
    val senderRole: String,
    val recipientRole: String,
    val title: String,
    val objective: String,
    /** Why the last approval did not go through, so the keeper is told rather than left with a card that does nothing. */
    val problem: String? = null,
)

/** The strict parse of `PROPOSE-STEP <role-id>`, a `TITLE <words>` line, then the objective; anything else is not a proposal. */
internal data class ParsedDelegation(val roleId: String, val title: String, val objective: String) {
    companion object {
        const val MAX_TITLE = 60
        const val MAX_OBJECTIVE = 600
        const val MAX_TOTAL = 1_500
        private val rolePattern = Regex("[A-Za-z0-9_.:-]{1,128}")

        fun parse(content: String): ParsedDelegation? {
            if (content.length > MAX_TOTAL) return null
            val lines = content.lines()
            val header = lines.firstOrNull()?.trimEnd() ?: return null
            if (!header.startsWith("PROPOSE-STEP ")) return null
            val role = header.removePrefix("PROPOSE-STEP ").trim()
            if (!rolePattern.matches(role)) return null
            val titleLine = lines.getOrNull(1)?.trim() ?: return null
            if (!titleLine.startsWith("TITLE ")) return null
            val title = titleLine.removePrefix("TITLE ").trim()
            val objective = lines.drop(2).joinToString("\n").trim()
            if (title.isEmpty() || title.length > MAX_TITLE || title.any { it.isISOControl() }) return null
            if (objective.isEmpty() || objective.length > MAX_OBJECTIVE) return null
            return ParsedDelegation(role, title, objective)
        }
    }
}

/** The keeper's pending proposals: bounded, deduplicated, in memory only (a restart simply forgets what was never approved). */
internal class DelegationProposalBox {
    private val state = MutableStateFlow<List<DelegationProposal>>(emptyList())
    val pending: StateFlow<List<DelegationProposal>> get() = state

    /** Adds a proposal from [senderRole]'s session; false when it repeats one already waiting or the box is full. */
    fun submit(project: String, run: String, senderRole: String, parsed: ParsedDelegation): Boolean {
        if (senderRole == parsed.roleId) return false
        val clean = DelegationProposal(
            id = Sha256.hex(Json.encodeToString(listOf(project, run, senderRole, parsed.roleId, parsed.title, parsed.objective)).encodeToByteArray()),
            project = project, run = run, senderRole = ControlRedaction.scrub(senderRole).take(60), recipientRole = ControlRedaction.scrub(parsed.roleId).take(60),
            title = ControlRedaction.scrub(parsed.title).take(ParsedDelegation.MAX_TITLE), objective = ControlRedaction.scrub(parsed.objective).take(ParsedDelegation.MAX_OBJECTIVE),
        )
        var added = false
        state.value = state.value.let { list ->
            if (list.any { it.id == clean.id } || list.size >= MAX_PENDING) list else { added = true; list + clean }
        }
        return added
    }

    fun get(id: String): DelegationProposal? = state.value.firstOrNull { it.id == id }
    fun remove(id: String) { state.value = state.value.filterNot { it.id == id } }
    fun markProblem(id: String, problem: String) { state.value = state.value.map { if (it.id == id) it.copy(problem = problem.take(200)) else it } }
    fun clear() { state.value = emptyList() }

    companion object { const val MAX_PENDING = 8 }
}
