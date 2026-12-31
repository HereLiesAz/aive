package com.hereliesaz.geministrator

import kotlin.concurrent.Volatile
import kotlinx.serialization.Serializable

/**
 * The values the ecology's rules use, as an agent queen may set them (docs/architecture/REWARD_LEARNING.md, "Ruled
 * 2026-12-30"). The names, bounds and what each is are in the queen's Rust (`aive-queen/src/authority.rs`). What a score,
 * a verdict or a mark moves is not among them.
 */
internal data class EcologyValues(private val overrides: Map<String, Int> = emptyMap()) {
    val trophicStart: Int get() = overrides[TROPHIC_START_NAME] ?: TROPHIC_START
    val trophicRead: Int get() = overrides[TROPHIC_READ_NAME] ?: TROPHIC_READ
    val trophicApproval: Int get() = overrides[TROPHIC_APPROVAL_NAME] ?: TROPHIC_APPROVAL
    val trophicBarren: Int get() = overrides[TROPHIC_BARREN_NAME] ?: TROPHIC_BARREN_RUN
    val trophicFed: Int get() = overrides[TROPHIC_FED_NAME] ?: TROPHIC_FED
    val trophicHungry: Int get() = overrides[TROPHIC_HUNGRY_NAME] ?: TROPHIC_HUNGRY

    /** The generator's amount of mutation and the Echo past which it adds no more; null leaves the Rust values. */
    val mutationChance: Int? get() = overrides[MUTATION_CHANCE_NAME]
    val echoThatAdds: Int? get() = overrides[MUTATION_ECHO_NAME]

    val inbreedingKinship: Int get() = overrides[KINSHIP_NAME] ?: INBREEDING_KINSHIP
    val inbreedingRate: Int get() = overrides[INBREEDING_RATE_NAME] ?: INBREEDING_RATE

    val echoOwnOutput: Int get() = overrides[ECHO_OWN_NAME] ?: ECHO_OWN_OUTPUT
    val echoNearClone: Int get() = overrides[ECHO_NEAR_CLONE_NAME] ?: ECHO_NEAR_CLONE
    val echoStrangerPerPoint: Int get() = overrides[ECHO_STRANGER_NAME] ?: ECHO_STRANGER_PER_POINT

    /** Every value as it stands, by name. The two of mutation only when set: the Rust rules hold their own. */
    fun named(): Map<String, Int> = mapOf(
        TROPHIC_START_NAME to trophicStart,
        TROPHIC_READ_NAME to trophicRead,
        TROPHIC_APPROVAL_NAME to trophicApproval,
        TROPHIC_BARREN_NAME to trophicBarren,
        TROPHIC_FED_NAME to trophicFed,
        TROPHIC_HUNGRY_NAME to trophicHungry,
        KINSHIP_NAME to inbreedingKinship,
        INBREEDING_RATE_NAME to inbreedingRate,
        ECHO_OWN_NAME to echoOwnOutput,
        ECHO_NEAR_CLONE_NAME to echoNearClone,
        ECHO_STRANGER_NAME to echoStrangerPerPoint,
    ) + listOfNotNull(
        mutationChance?.let { MUTATION_CHANCE_NAME to it },
        echoThatAdds?.let { MUTATION_ECHO_NAME to it },
    )

    companion object {
        const val TROPHIC_START_NAME = "trophic.start"
        const val TROPHIC_READ_NAME = "trophic.read"
        const val TROPHIC_APPROVAL_NAME = "trophic.approval"
        const val TROPHIC_BARREN_NAME = "trophic.barren"
        const val TROPHIC_FED_NAME = "trophic.fed"
        const val TROPHIC_HUNGRY_NAME = "trophic.hungry"
        const val MUTATION_CHANCE_NAME = "mutation.chance"
        const val MUTATION_ECHO_NAME = "mutation.echoThatAdds"
        const val KINSHIP_NAME = "inbreeding.kinship"
        const val INBREEDING_RATE_NAME = "inbreeding.rate"
        const val ECHO_OWN_NAME = "echo.ownOutput"
        const val ECHO_NEAR_CLONE_NAME = "echo.nearClone"
        const val ECHO_STRANGER_NAME = "echo.strangerPerPoint"
    }
}

/** Echo, in hundredths, for each percent of genes shared above the kinship at which a child is inbred. */
internal const val INBREEDING_RATE = 150

/** Echo, in hundredths, for reading its own output, a near-clone's, and what each point of unlikeness takes off. */
internal const val ECHO_OWN_OUTPUT = 60
internal const val ECHO_NEAR_CLONE = 40
internal const val ECHO_STRANGER_PER_POINT = 4

/** The values from [atEpochMillis] on: everything changed up to then. */
@Serializable
internal data class EcologyEpoch(val atEpochMillis: Long, val values: Map<String, Int>)

/**
 * The values in force. A swarm is read with the values that stood when it was made, so a change moves nothing that is
 * already on record. The app installs what it kept (`queen/AuthorityBook.kt`).
 */
internal object EcologyValueBook {
    @Volatile
    private var epochs: List<EcologyEpoch> = emptyList()

    fun install(kept: List<EcologyEpoch>) {
        epochs = kept
    }

    fun at(epochMillis: Long): EcologyValues =
        epochs.lastOrNull { it.atEpochMillis <= epochMillis }?.let { EcologyValues(it.values) } ?: EcologyValues()

    fun now(): EcologyValues = epochs.lastOrNull()?.let { EcologyValues(it.values) } ?: EcologyValues()
}
