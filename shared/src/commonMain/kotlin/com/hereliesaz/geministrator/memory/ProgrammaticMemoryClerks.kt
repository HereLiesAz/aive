package com.hereliesaz.geministrator.memory

import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * The built-in clerks, one for every stage that has one: no download, no inference, same contract. They are the native core's
 * (rust/crates/aive-memory/src/consolidate); here each is only handed its packet.
 *
 * A clerk adds and never judges. Tags are words of the chat, phrases are what the chat says, and a summary is made of the text it
 * summarizes; nothing is dropped, rated true or preferred. A model-backed clerk can replace any single stage.
 */
object ProgrammaticMemoryClerks {
    const val MODEL_PREFIX: String = "programmatic/"

    fun all(nowEpochMillis: () -> Long = ::programmaticNowEpochMillis): List<MemoryMicroAgent> =
        MemoryMicroAgentRouter.REQUIRED_ROLES.map { forRole(it, nowEpochMillis) }

    fun forRole(
        role: MemoryMicroAgentRole,
        nowEpochMillis: () -> Long = ::programmaticNowEpochMillis,
    ): MemoryMicroAgent = BuiltInClerk(role, nowEpochMillis)

    /** Spec for a built-in clerk. It has no artifact; the deployment manifest is only a placeholder. */
    fun modelSpec(role: MemoryMicroAgentRole): MemoryMicroAgentModelSpec = MemoryMicroAgentModelSpec(
        modelId = MODEL_PREFIX + role.name,
        requirements = if (role == MemoryMicroAgentRole.AssociationLinker) {
            MemoryModelRequirements.embeddings()
        } else {
            MemoryModelRequirements.generation()
        },
    )
}

/** Marker for clerks that run without a model; the technical tagging fast path does not wrap them. */
interface ProgrammaticMemoryMicroAgent : MemoryMicroAgent

private class BuiltInClerk(
    override val role: MemoryMicroAgentRole,
    private val nowEpochMillis: () -> Long,
) : ProgrammaticMemoryMicroAgent {
    override val model: MemoryMicroAgentModelSpec = ProgrammaticMemoryClerks.modelSpec(role)

    override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch {
        if (role in READS_LANGUAGE) MemoryLanguage.load()
        return checkNotNull(consolidateClerkNatively(role, packet, nowEpochMillis())) { "The native core has the $role clerk" }
    }

    private companion object {
        /** The clerks that need the WordNet and the part-of-speech tagger. */
        val READS_LANGUAGE = setOf(
            MemoryMicroAgentRole.NounTagger,
            MemoryMicroAgentRole.VerbTagger,
            MemoryMicroAgentRole.CategoryClassifier,
        )
    }
}

/** Tag metadata: the words two tags must share to be the same tag. */
internal const val TAG_KEY = "conceptKey"

/** On a verb's tag: the [TAG_KEY] of what each pair says the verb of, joined by [TAG_LIST_SEPARATOR]. */
internal const val TAG_OBJECTS = "objectKeys"

/** On a verb's tag: the words of each pair, in the order of [TAG_OBJECTS]. */
internal const val TAG_PHRASES = "objectPhrases"

/** On a verb's tag: which of its source sections each pair is from, in the order of [TAG_OBJECTS]. */
internal const val TAG_PLACES = "objectSections"
internal const val TAG_LIST_SEPARATOR = " | "

@OptIn(ExperimentalTime::class)
internal fun programmaticNowEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()
