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
    /** The proposer's own step, when the proposal uses what that step makes ([ProposalGround]): the added step waits for it. */
    val dependsOnStep: String? = null,
)

/**
 * What a proposer's step was given, kept so exact code can tell whether a step it proposes needs that step's work. Only a step that is
 * waited for hands its output on, so the proposed step waits for the proposer's when its title or objective
 * - names that step, by an id or name of more than one word, or
 * - names a specific thing (a path, an identifier, a figure) that was nowhere in what the proposer was given, so it can only come from
 *   the proposer's own work.
 * A proposal that says only what the proposer was told is as good without it, and waits for nothing.
 */
internal class ProposalGround(val stepId: String, stepName: String?, given: List<String>) {
    private val names = listOfNotNull(stepId, stepName).map { it.trim().lowercase() }.filter { name -> name.any { it == ' ' || it == '-' || it == '_' } }
    private val givenReferences: Set<String> = given.flatMapTo(mutableSetOf()) { references(it) }

    fun dependencyOf(parsed: ParsedDelegation): String? {
        val text = parsed.title + "\n" + parsed.objective
        val named = names.any { Regex("(?<![a-z0-9_-])" + Regex.escape(it) + "(?![a-z0-9_-])").containsMatchIn(text.lowercase()) }
        return stepId.takeIf { named || references(text).any { found -> givenReferences.none { found in it } } }
    }

    companion object {
        fun from(request: com.hereliesaz.geministrator.providers.AgentTaskRequest): ProposalGround? {
            val step = request.orchestrationContext.taskDefinitionId?.value ?: return null
            val blocks = request.promptContext.stablePrefix + request.promptContext.dynamicContext
            return ProposalGround(
                step, request.orchestrationContext.taskName,
                listOf(request.objective, request.roleInstructions) + request.acceptanceCriteria.map { it.description } +
                    blocks.flatMap { listOf(it.label, it.content) } +
                    request.contextArtifacts.flatMap { listOfNotNull(it.label, it.uri, it.textContent) },
            )
        }

        private val word = Regex("[A-Za-z0-9_][A-Za-z0-9_./:#-]*")
        private val camelCase = Regex("[a-z][A-Z]")

        /** The words of [text] that point at one thing: a path, a file, an identifier or a figure, never an ordinary word. */
        fun references(text: String): Set<String> = word.findAll(text).map { it.value.trimEnd('.', '/', ':', '#', '-') }
            .filter { found ->
                found.length >= 3 && (found.any { it.isDigit() || it == '_' || it == '/' } || (found.length >= 4 && '.' in found) || camelCase.containsMatchIn(found))
            }
            .mapTo(mutableSetOf()) { it.lowercase() }
    }
}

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
    fun submit(project: String, run: String, senderRole: String, parsed: ParsedDelegation, dependsOnStep: String? = null): Boolean {
        if (senderRole == parsed.roleId) return false
        val clean = DelegationProposal(
            id = Sha256.hex(Json.encodeToString(listOf(project, run, senderRole, parsed.roleId, parsed.title, parsed.objective)).encodeToByteArray()),
            project = project, run = run, senderRole = ControlRedaction.scrub(senderRole).take(60), recipientRole = ControlRedaction.scrub(parsed.roleId).take(60),
            title = ControlRedaction.scrub(parsed.title).take(ParsedDelegation.MAX_TITLE), objective = ControlRedaction.scrub(parsed.objective).take(ParsedDelegation.MAX_OBJECTIVE),
            dependsOnStep = dependsOnStep,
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
