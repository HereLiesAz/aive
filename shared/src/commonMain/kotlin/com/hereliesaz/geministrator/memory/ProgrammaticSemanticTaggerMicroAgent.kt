package com.hereliesaz.geministrator.memory

/**
 * The noun and verb tagging stages with a model behind them: a packet of nothing but code, paths and commands goes to the built-in clerk,
 * which reads those exactly; any other goes to the model.
 */
class ProgrammaticSemanticTaggerMicroAgent(
    private val fallback: MemoryMicroAgent,
    nowEpochMillis: () -> Long = ::programmaticNowEpochMillis,
) : MemoryMicroAgent {
    override val role: MemoryMicroAgentRole = fallback.role
    override val model: MemoryMicroAgentModelSpec = fallback.model
    private val builtIn = ProgrammaticMemoryClerks.forRole(role, nowEpochMillis)

    init {
        require(role == MemoryMicroAgentRole.NounTagger || role == MemoryMicroAgentRole.VerbTagger) {
            "ProgrammaticSemanticTaggerMicroAgent can wrap only NounTagger or VerbTagger"
        }
    }

    override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch {
        require(packet.stage == MemoryConsolidationStage.Tags)
        val technical = packet.items.all { it.kind == "node:${MemoryNodeKind.Context.name}" && it.text.looksStronglyTechnical() }
        return (if (technical) builtIn else fallback).process(packet)
    }
}

internal fun Collection<MemoryMicroAgent>.withProgrammaticSemanticFastPaths(): List<MemoryMicroAgent> = map { agent ->
    when (agent.role) {
        MemoryMicroAgentRole.NounTagger,
        MemoryMicroAgentRole.VerbTagger,
        -> if (agent is ProgrammaticSemanticTaggerMicroAgent || agent is ProgrammaticMemoryMicroAgent) {
            agent
        } else {
            ProgrammaticSemanticTaggerMicroAgent(agent)
        }
        else -> agent
    }
}
