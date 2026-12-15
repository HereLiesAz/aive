package com.hereliesaz.geministrator.memory

import kotlin.math.round

/*
 * The pure rules behind Settings > Memory > Models and engines (MemoryModelsPanel.kt): which on-device models are listed and in what
 * state, which engines a stage may be given, what an install or removal does to the stage's engine, the bounds of the consolidation
 * policy fields, and the default attention levels. Nothing here draws or touches a platform.
 */

/** The embedder is the AssociationLinker's model; its status id is the role name (DesktopMemoryLocalModels, AndroidMemoryLocalModels). */
val MEMORY_EMBEDDER_ID: String = MemoryMicroAgentRole.AssociationLinker.name

enum class MemoryModelState { Installed, Installing, NotInstalled, NotReleased }

/** One line of the Models list. */
data class MemoryModelRow(
    val id: String,
    val eyebrow: String,
    val name: String,
    val state: MemoryModelState,
    val error: String? = null,
) {
    val isEmbedder: Boolean get() = id == MEMORY_EMBEDDER_ID
    val canInstall: Boolean get() = state == MemoryModelState.NotInstalled
    val canRemove: Boolean get() = state == MemoryModelState.Installed
}

/**
 * The Models list: every status the platform's manager reports, the embedder first, then clerks; and each generative clerk with no
 * release yet, shown as not released (MemoryClerkCatalog.RELEASED is empty until one is registered), so the keeper sees why there is
 * nothing to install. [released] says whether a role has a release.
 */
fun memoryModelRows(
    statuses: List<MemoryLocalModelStatus>,
    released: (MemoryMicroAgentRole) -> Boolean = { MemoryClerkCatalog.released(it) != null },
): List<MemoryModelRow> {
    val listed = statuses.map { status ->
        MemoryModelRow(
            id = status.id,
            eyebrow = status.eyebrow,
            name = status.name,
            state = when {
                status.installing -> MemoryModelState.Installing
                status.installed -> MemoryModelState.Installed
                else -> MemoryModelState.NotInstalled
            },
            error = status.error,
        )
    }
    val unreleased = MemoryMicroAgentRole.entries
        .filter { it != MemoryMicroAgentRole.AssociationLinker && !released(it) && statuses.none { s -> s.id == it.name } }
        .map { role -> MemoryModelRow(role.name, role.name, role.stageWords(), MemoryModelState.NotReleased) }
    return listed.sortedByDescending { it.isEmbedder } + unreleased
}

/**
 * What an install ([installed] true) or removal does to the stage the model serves, so the choice takes effect: installing the
 * embedder turns the neural embedding space on (AgentMemoryLayer.embedderFor reads the AssociationLinker's local agent), removing it
 * returns the stage to the built-in space. Only a stage still on its default (Programmatic, when installing) or on the model being
 * removed (LocalModel, when removing) is changed; a hosted choice is never overridden. Ids that are not memory stages (the
 * small-task model) change nothing.
 */
fun MemoryLayerSettings.afterModelChange(id: String, installed: Boolean): MemoryLayerSettings {
    val role = MemoryMicroAgentRole.entries.firstOrNull { it.name == id } ?: return this
    val current = engineFor(role).kind
    return when {
        installed && current == MemoryEngineKind.Programmatic -> withEngine(role, MemoryStageEngine(MemoryEngineKind.LocalModel))
        !installed && current == MemoryEngineKind.LocalModel -> withEngine(role, MemoryStageEngine(MemoryEngineKind.Programmatic))
        else -> this
    }
}

/**
 * The engines a stage may be given here. Local needs a model manager on this platform and, for a generative clerk, a release;
 * hosted is never offered for the embedding stage; programmatic is always there.
 */
fun offeredEngines(role: MemoryMicroAgentRole, hasLocalModels: Boolean, clerkReleased: Boolean): List<MemoryEngineKind> =
    MemoryEngineKind.entries.filter { kind ->
        kind in MemoryLayerSettings.supportedEngines(role) && when (kind) {
            MemoryEngineKind.Programmatic -> true
            MemoryEngineKind.LocalModel -> hasLocalModels && (role == MemoryMicroAgentRole.AssociationLinker || clerkReleased)
            MemoryEngineKind.HostedModel -> true
        }
    }

/** The stages the keeper can set, in the order the pipeline reads them. */
fun configurableStages(): List<MemoryMicroAgentRole> =
    MemoryMicroAgentRole.entries.filter { it in MemoryMicroAgentRouter.REQUIRED_ROLES }

/**
 * The line under a stage that is not doing what was chosen: the fallback reason the assembly recorded, or, for the embedder set to a
 * local model that is not installed, that the built-in space answers until it is. Null when there is nothing to say.
 */
fun stageNote(
    role: MemoryMicroAgentRole,
    chosen: MemoryEngineKind,
    assembly: MemoryEngineAssembly,
    embedderInstalled: Boolean,
): StageNote? {
    assembly.fallbacks[role]?.let { return StageNote.FellBack(it) }
    if (role == MemoryMicroAgentRole.AssociationLinker && chosen == MemoryEngineKind.LocalModel && !embedderInstalled) return StageNote.EmbedderMissing
    return null
}

sealed interface StageNote {
    /** The assembly's own reason, as recorded. */
    data class FellBack(val reason: String) : StageNote
    data object EmbedderMissing : StageNote
}

/** A consolidation policy field the keeper may tune, with the bounds that keep MemoryConsolidationPolicy's own checks satisfied. */
enum class MemoryPolicyField(val min: Float, val max: Float, val step: Float) {
    Attempts(1f, 10f, 1f),
    PacketItems(4f, 64f, 4f),
    PacketChars(2_000f, 32_000f, 2_000f),
    SimilarityToCondense(0.5f, 1f, 0.02f),
    BatchSize(2f, 8f, 1f),
    ;

    fun read(policy: MemoryConsolidationPolicy): Float = when (this) {
        Attempts -> policy.maxAttempts.toFloat()
        PacketItems -> policy.maxPacketItems.toFloat()
        PacketChars -> policy.maxPacketChars.toFloat()
        SimilarityToCondense -> policy.minimumSimilarityWeight
        BatchSize -> policy.condensationBatchSize.toFloat()
    }

    /** [policy] with this field set to [value], held inside the bounds. */
    fun write(policy: MemoryConsolidationPolicy, value: Float): MemoryConsolidationPolicy {
        val v = value.coerceIn(min, max)
        return when (this) {
            Attempts -> policy.copy(maxAttempts = v.toInt())
            PacketItems -> policy.copy(maxPacketItems = v.toInt())
            PacketChars -> policy.copy(maxPacketChars = v.toInt())
            SimilarityToCondense -> policy.copy(minimumSimilarityWeight = round(v * 100f) / 100f)
            BatchSize -> policy.copy(condensationBatchSize = v.toInt())
        }
    }

    /** One step up (+1) or down (-1). */
    fun nudge(policy: MemoryConsolidationPolicy, direction: Int): MemoryConsolidationPolicy =
        write(policy, read(policy) + step * direction)

    fun canNudge(policy: MemoryConsolidationPolicy, direction: Int): Boolean =
        if (direction > 0) read(policy) < max - step / 2 else read(policy) > min + step / 2
}

/** The default attention levels offered: how readily memory comes to mind in a session with no level of its own. */
enum class MemoryAttentionChoice(val level: Float) {
    Low(0.25f),
    Even(0.5f),
    High(0.75f),
    ;

    companion object {
        /** The choice nearest [level]. */
        fun nearest(level: Float): MemoryAttentionChoice = entries.minBy { kotlin.math.abs(it.level - level) }
    }
}
