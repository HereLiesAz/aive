package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.HallMonitorRole
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.workflow.HourlySpend
import kotlinx.serialization.Serializable

@Serializable
private data class RolePin(val id: String, val pin: String?)

@Serializable
private data class OrchestratorPinAsk(val orchestratorId: String, val roles: List<RolePin>)

/** The Source the keeper pinned on the queen's role (the orchestrator), or null when none. A pinned Source never switches silently. */
fun orchestratorPin(roles: Collection<RoleDefinition>): String? = askQueenRules(
    "planning.orchestratorPin",
    OrchestratorPinAsk(BuiltInRoles.Orchestrator.id.value, roles.map { RolePin(it.id.value, it.preferredProviderId?.value) }),
)

@Serializable
private data class VoicePromptAsk(val roleName: String, val roleText: String, val prompt: String)

/** The prompt a creature's voice sends: its own role text first, then the queen's question (data to judge). */
fun voicePrompt(roleName: String, roleText: String, prompt: String): String =
    askQueenRules("planning.voicePrompt", VoicePromptAsk(roleName, roleText, prompt))

/** [base] speaking as one creature: the same model, with that creature's role text in front. */
fun voiceModel(base: QueenModel, roleName: String, roleText: String): QueenModel = object : QueenModel {
    override val uses: List<ModelUse> get() = base.uses
    override suspend fun answer(prompt: String): String = base.answer(voicePrompt(roleName, roleText, prompt))
}

/**
 * The voices of the creatures that may be in a dispute today (the Nanny and the Antagonist), by role id, each answering through
 * [base] with its own role text (the keeper's edited copy when there is one). Their answers are read by [parseApproachAnswer]:
 * one that is neither agree nor disagree, or that cites an unlisted fact, is not taken as agreement.
 */
fun disputeVoices(base: QueenModel, roles: Collection<RoleDefinition>): Map<String, QueenModel> {
    fun voice(default: RoleDefinition): Pair<String, QueenModel> {
        val role = roles.firstOrNull { it.id == default.id } ?: default
        return default.id.value to voiceModel(base, role.name, role.instructions)
    }
    return mapOf(voice(HallMonitorRole.definition), voice(BuiltInRoles.Antagonist))
}

@Serializable
private data class HourlyCapAsk(val hourlyCapUsd: Double?, val knownUsd: Double, val unpricedUsage: Boolean)

/** True when the keeper's hourly spend cap leaves room for one more call: no cap, or known spend under it with nothing unpriced. */
fun hourlyCapAllows(hourlyCapUsd: Double?, spent: HourlySpend): Boolean =
    askQueenRules("planning.hourlyCapAllows", HourlyCapAsk(hourlyCapUsd, spent.knownUsd, spent.unpricedUsage))

/** [base] that refuses (throws, so the dispute goes to the keeper) when [allows] says the keeper's caps do not. */
fun cappedModel(base: QueenModel, allows: suspend () -> Boolean): QueenModel = object : QueenModel {
    override val uses: List<ModelUse> get() = base.uses

    override suspend fun answer(prompt: String): String {
        if (!allows()) error("Your spend cap leaves no room for the queen to answer")
        return base.answer(prompt)
    }
}

/** Builds the models for one dispute from the current roles (read fresh, so a pin the keeper just set is honoured). Null: she is away. */
fun interface DisputeModelSource {
    suspend fun models(roles: List<RoleDefinition>): com.hereliesaz.geministrator.DisputeModels?
}
