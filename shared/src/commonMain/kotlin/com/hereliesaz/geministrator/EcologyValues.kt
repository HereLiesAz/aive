package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleDefinitionId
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

    /* The values below are also the app's own to use; each default is the constant the rule was written with. */
    val echoSelfAbsorbed: Int get() = overrides[ECHO_SELF_ABSORBED_NAME] ?: ECHO_SELF_ABSORBED
    val echoFevered: Int get() = overrides[ECHO_FEVERED_NAME] ?: ECHO_FEVERED
    val echoSeptic: Int get() = overrides[ECHO_SEPTIC_NAME] ?: ECHO_SEPTIC
    val echoContagion: Int get() = overrides[ECHO_CONTAGION_NAME] ?: ECHO_CONTAGION
    val nearCloneKinship: Int get() = overrides[NEAR_CLONE_KINSHIP_NAME] ?: NEAR_CLONE_KINSHIP
    val echoStrangerBelow: Int get() = overrides[ECHO_STRANGER_BELOW_NAME] ?: ECHO_STRANGER_BELOW
    val echoStrangerFrom: Int get() = overrides[ECHO_STRANGER_FROM_NAME] ?: ECHO_STRANGER_FROM
    val criticismPerPoint: Int get() = overrides[CRITICISM_PER_POINT_NAME] ?: ECHO_CRITICISM_PER_POINT
    val criticismBelow: Int get() = overrides[CRITICISM_BELOW_NAME] ?: ECHO_CRITICISM_BELOW
    val inheritShare: Int get() = overrides[INHERIT_SHARE_NAME] ?: BIRTH_INHERIT_SHARE
    val kinshipSource: Int get() = overrides[KINSHIP_SOURCE_NAME] ?: KINSHIP_SOURCE
    val kinshipModel: Int get() = overrides[KINSHIP_MODEL_NAME] ?: KINSHIP_MODEL
    val kinshipInstructions: Int get() = overrides[KINSHIP_INSTRUCTIONS_NAME] ?: KINSHIP_INSTRUCTIONS
    val kinshipContract: Int get() = overrides[KINSHIP_CONTRACT_NAME] ?: KINSHIP_CONTRACT
    val integrityRetry: Int get() = overrides[INTEGRITY_RETRY_NAME] ?: INTEGRITY_RETRY
    val integrityFailure: Int get() = overrides[INTEGRITY_FAILURE_NAME] ?: INTEGRITY_FAILURE
    val integritySeptic: Int get() = overrides[INTEGRITY_SEPTIC_NAME] ?: INTEGRITY_SEPTIC
    val integritySynapse: Int get() = overrides[INTEGRITY_SYNAPSE_NAME] ?: INTEGRITY_SYNAPSE
    val hatchParents: Int get() = overrides[HATCH_PARENTS_NAME] ?: MAX_HATCH_PARENTS
    val pollenParents: Int get() = overrides[POLLEN_PARENTS_NAME] ?: MAX_POLLEN_PARENTS
    val pollenBlock: Int get() = overrides[POLLEN_BLOCK_NAME] ?: POLLEN_BLOCK
    val overdrivenProducers: Int get() = overrides[OVERDRIVEN_PRODUCERS_NAME] ?: OVERDRIVEN_PRODUCERS
    val lowBudgetPercent: Int get() = overrides[LOW_BUDGET_PERCENT_NAME] ?: LOW_BUDGET_PERCENT
    val feverRequests: Int get() = overrides[FEVER_REQUESTS_NAME] ?: FEVER_REQUESTS
    val feverSlowness: Int get() = overrides[FEVER_SLOWNESS_NAME] ?: FEVER_SLOWNESS
    val feverMinRecords: Int get() = overrides[FEVER_MIN_RECORDS_NAME] ?: FEVER_MIN_RECORDS
    val feverFailedTasks: Int get() = overrides[FEVER_FAILED_TASKS_NAME] ?: FEVER_FAILED_TASKS
    val stallMinutes: Int get() = overrides[STALL_MINUTES_NAME] ?: STALL_MINUTES
    val suggestCooldownMinutes: Int get() = overrides[SUGGEST_COOLDOWN_NAME] ?: SUGGEST_COOLDOWN_MINUTES
    val suggestDismissedDays: Int get() = overrides[SUGGEST_DISMISSED_NAME] ?: SUGGEST_DISMISSED_DAYS
    val peerWeightRelevance: Int get() = overrides[PEER_WEIGHT_RELEVANCE_NAME] ?: PEER_WEIGHT_RELEVANCE
    val peerWeightHistory: Int get() = overrides[PEER_WEIGHT_HISTORY_NAME] ?: PEER_WEIGHT_HISTORY
    val peerWeightCapacity: Int get() = overrides[PEER_WEIGHT_CAPACITY_NAME] ?: PEER_WEIGHT_CAPACITY
    val peerExploreBudget: Int get() = overrides[PEER_EXPLORE_NAME] ?: PEER_EXPLORE_BUDGET
    val peerProvenBudget: Int get() = overrides[PEER_PROVEN_NAME] ?: PEER_PROVEN_BUDGET
    val peerHistoryHalf: Int get() = overrides[PEER_HISTORY_HALF_NAME] ?: PEER_HISTORY_HALF
    val peerMaxPending: Int get() = overrides[PEER_MAX_PENDING_NAME] ?: PEER_MAX_PENDING
    val peerWakes: Int get() = overrides[PEER_WAKES_NAME] ?: PEER_WAKES
    val peerWakeCooldownSeconds: Int get() = overrides[PEER_COOLDOWN_NAME] ?: PEER_WAKE_COOLDOWN_SECONDS
    val peerWakeWindowMinutes: Int get() = overrides[PEER_WINDOW_NAME] ?: PEER_WAKE_WINDOW_MINUTES

    /* Used only by the Rust rules, which hold the defaults (`dispute.rounds`: the keeper's adopted rounds): null until set. */
    val mutationEchoPercent: Int? get() = overrides[MUTATION_ECHO_PERCENT_NAME]
    val disputeRounds: Int? get() = overrides[DISPUTE_ROUNDS_NAME]
    val disputeMinimumRounds: Int? get() = overrides[DISPUTE_MINIMUM_ROUNDS_NAME]
    val retryBaseMillis: Int? get() = overrides[RETRY_BASE_NAME]
    val retryMaxMillis: Int? get() = overrides[RETRY_MAX_NAME]
    val warnBudgetPercent: Int? get() = overrides[WARN_BUDGET_NAME]
    val warnCostPacePercent: Int? get() = overrides[WARN_COST_PACE_NAME]
    val warnStepsLeftPercent: Int? get() = overrides[WARN_STEPS_LEFT_NAME]
    val warnFailedAttempts: Int? get() = overrides[WARN_FAILED_ATTEMPTS_NAME]
    val warnBlockedSteps: Int? get() = overrides[WARN_BLOCKED_STEPS_NAME]
    val choiceExplorePercent: Int? get() = overrides[CHOICE_EXPLORE_NAME]
    val choiceMinResults: Int? get() = overrides[CHOICE_MIN_RESULTS_NAME]
    val planSteps: Int? get() = overrides[PLAN_STEPS_NAME]
    val planGoalClauses: Int? get() = overrides[PLAN_GOAL_CLAUSES_NAME]
    val planReviewRounds: Int? get() = overrides[PLAN_REVIEW_ROUNDS_NAME]
    val planRevisionRounds: Int? get() = overrides[PLAN_REVISION_ROUNDS_NAME]
    val planResearchFacts: Int? get() = overrides[PLAN_RESEARCH_FACTS_NAME]
    val trainingRounds: Int? get() = overrides[TRAINING_ROUNDS_NAME]
    val trainingTasks: Int? get() = overrides[TRAINING_TASKS_NAME]

    /** Every value as it stands, by name. Those only the Rust rules use are here only when set. */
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
        ECHO_SELF_ABSORBED_NAME to echoSelfAbsorbed,
        ECHO_FEVERED_NAME to echoFevered,
        ECHO_SEPTIC_NAME to echoSeptic,
        ECHO_CONTAGION_NAME to echoContagion,
        NEAR_CLONE_KINSHIP_NAME to nearCloneKinship,
        ECHO_STRANGER_BELOW_NAME to echoStrangerBelow,
        ECHO_STRANGER_FROM_NAME to echoStrangerFrom,
        CRITICISM_PER_POINT_NAME to criticismPerPoint,
        CRITICISM_BELOW_NAME to criticismBelow,
        INHERIT_SHARE_NAME to inheritShare,
        KINSHIP_SOURCE_NAME to kinshipSource,
        KINSHIP_MODEL_NAME to kinshipModel,
        KINSHIP_INSTRUCTIONS_NAME to kinshipInstructions,
        KINSHIP_CONTRACT_NAME to kinshipContract,
        INTEGRITY_RETRY_NAME to integrityRetry,
        INTEGRITY_FAILURE_NAME to integrityFailure,
        INTEGRITY_SEPTIC_NAME to integritySeptic,
        INTEGRITY_SYNAPSE_NAME to integritySynapse,
        HATCH_PARENTS_NAME to hatchParents,
        POLLEN_PARENTS_NAME to pollenParents,
        POLLEN_BLOCK_NAME to pollenBlock,
        OVERDRIVEN_PRODUCERS_NAME to overdrivenProducers,
        LOW_BUDGET_PERCENT_NAME to lowBudgetPercent,
        FEVER_REQUESTS_NAME to feverRequests,
        FEVER_SLOWNESS_NAME to feverSlowness,
        FEVER_MIN_RECORDS_NAME to feverMinRecords,
        FEVER_FAILED_TASKS_NAME to feverFailedTasks,
        STALL_MINUTES_NAME to stallMinutes,
        SUGGEST_COOLDOWN_NAME to suggestCooldownMinutes,
        SUGGEST_DISMISSED_NAME to suggestDismissedDays,
        PEER_WEIGHT_RELEVANCE_NAME to peerWeightRelevance,
        PEER_WEIGHT_HISTORY_NAME to peerWeightHistory,
        PEER_WEIGHT_CAPACITY_NAME to peerWeightCapacity,
        PEER_EXPLORE_NAME to peerExploreBudget,
        PEER_PROVEN_NAME to peerProvenBudget,
        PEER_HISTORY_HALF_NAME to peerHistoryHalf,
        PEER_MAX_PENDING_NAME to peerMaxPending,
        PEER_WAKES_NAME to peerWakes,
        PEER_COOLDOWN_NAME to peerWakeCooldownSeconds,
        PEER_WINDOW_NAME to peerWakeWindowMinutes,
    ) + listOfNotNull(
        mutationChance?.let { MUTATION_CHANCE_NAME to it },
        echoThatAdds?.let { MUTATION_ECHO_NAME to it },
        mutationEchoPercent?.let { MUTATION_ECHO_PERCENT_NAME to it },
        disputeRounds?.let { DISPUTE_ROUNDS_NAME to it },
        disputeMinimumRounds?.let { DISPUTE_MINIMUM_ROUNDS_NAME to it },
        retryBaseMillis?.let { RETRY_BASE_NAME to it },
        retryMaxMillis?.let { RETRY_MAX_NAME to it },
        warnBudgetPercent?.let { WARN_BUDGET_NAME to it },
        warnCostPacePercent?.let { WARN_COST_PACE_NAME to it },
        warnStepsLeftPercent?.let { WARN_STEPS_LEFT_NAME to it },
        warnFailedAttempts?.let { WARN_FAILED_ATTEMPTS_NAME to it },
        warnBlockedSteps?.let { WARN_BLOCKED_STEPS_NAME to it },
        choiceExplorePercent?.let { CHOICE_EXPLORE_NAME to it },
        choiceMinResults?.let { CHOICE_MIN_RESULTS_NAME to it },
        planSteps?.let { PLAN_STEPS_NAME to it },
        planGoalClauses?.let { PLAN_GOAL_CLAUSES_NAME to it },
        planReviewRounds?.let { PLAN_REVIEW_ROUNDS_NAME to it },
        planRevisionRounds?.let { PLAN_REVISION_ROUNDS_NAME to it },
        planResearchFacts?.let { PLAN_RESEARCH_FACTS_NAME to it },
        trainingRounds?.let { TRAINING_ROUNDS_NAME to it },
        trainingTasks?.let { TRAINING_TASKS_NAME to it },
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
        const val ECHO_SELF_ABSORBED_NAME = "echo.selfAbsorbed"
        const val ECHO_FEVERED_NAME = "echo.fevered"
        const val ECHO_SEPTIC_NAME = "echo.septic"
        const val ECHO_CONTAGION_NAME = "echo.contagion"
        const val NEAR_CLONE_KINSHIP_NAME = "kinship.nearClone"
        const val ECHO_STRANGER_BELOW_NAME = "echo.strangerBelow"
        const val ECHO_STRANGER_FROM_NAME = "echo.strangerFrom"
        const val CRITICISM_PER_POINT_NAME = "echo.criticismPerPoint"
        const val CRITICISM_BELOW_NAME = "echo.criticismBelow"
        const val INHERIT_SHARE_NAME = "birth.inheritShare"
        const val KINSHIP_SOURCE_NAME = "kinship.source"
        const val KINSHIP_MODEL_NAME = "kinship.model"
        const val KINSHIP_INSTRUCTIONS_NAME = "kinship.instructions"
        const val KINSHIP_CONTRACT_NAME = "kinship.contract"
        const val INTEGRITY_RETRY_NAME = "integrity.retry"
        const val INTEGRITY_FAILURE_NAME = "integrity.failure"
        const val INTEGRITY_SEPTIC_NAME = "integrity.septic"
        const val INTEGRITY_SYNAPSE_NAME = "integrity.synapse"
        const val HATCH_PARENTS_NAME = "birth.hatchParents"
        const val POLLEN_PARENTS_NAME = "birth.pollenParents"
        const val POLLEN_BLOCK_NAME = "birth.pollenBlock"
        const val OVERDRIVEN_PRODUCERS_NAME = "life.overdrivenProducers"
        const val LOW_BUDGET_PERCENT_NAME = "life.lowBudgetPercent"
        const val FEVER_REQUESTS_NAME = "life.feverRequests"
        const val FEVER_SLOWNESS_NAME = "life.feverSlowness"
        const val FEVER_MIN_RECORDS_NAME = "life.feverMinRecords"
        const val FEVER_FAILED_TASKS_NAME = "life.feverFailedTasks"
        const val STALL_MINUTES_NAME = "warn.stallMinutes"
        const val SUGGEST_COOLDOWN_NAME = "suggest.cooldownMinutes"
        const val SUGGEST_DISMISSED_NAME = "suggest.dismissedDays"
        const val PEER_WEIGHT_RELEVANCE_NAME = "peer.weightRelevance"
        const val PEER_WEIGHT_HISTORY_NAME = "peer.weightHistory"
        const val PEER_WEIGHT_CAPACITY_NAME = "peer.weightCapacity"
        const val PEER_EXPLORE_NAME = "peer.exploreBudget"
        const val PEER_PROVEN_NAME = "peer.provenBudget"
        const val PEER_HISTORY_HALF_NAME = "peer.historyHalf"
        const val PEER_MAX_PENDING_NAME = "peer.maxPending"
        const val PEER_WAKES_NAME = "peer.wakes"
        const val PEER_COOLDOWN_NAME = "peer.wakeCooldownSeconds"
        const val PEER_WINDOW_NAME = "peer.wakeWindowMinutes"
        const val MUTATION_ECHO_PERCENT_NAME = "mutation.echoPercent"
        const val DISPUTE_ROUNDS_NAME = "dispute.rounds"
        const val DISPUTE_MINIMUM_ROUNDS_NAME = "dispute.minimumRounds"
        const val RETRY_BASE_NAME = "retry.baseMillis"
        const val RETRY_MAX_NAME = "retry.maxMillis"
        const val WARN_BUDGET_NAME = "warn.budgetPercent"
        const val WARN_COST_PACE_NAME = "warn.costPacePercent"
        const val WARN_STEPS_LEFT_NAME = "warn.costPaceStepsLeftPercent"
        const val WARN_FAILED_ATTEMPTS_NAME = "warn.failedAttempts"
        const val WARN_BLOCKED_STEPS_NAME = "warn.blockedSteps"
        const val CHOICE_EXPLORE_NAME = "choice.explorePercent"
        const val CHOICE_MIN_RESULTS_NAME = "choice.minResults"
        const val PLAN_STEPS_NAME = "plan.steps"
        const val PLAN_GOAL_CLAUSES_NAME = "plan.goalClauses"
        const val PLAN_REVIEW_ROUNDS_NAME = "plan.reviewRounds"
        const val PLAN_REVISION_ROUNDS_NAME = "plan.revisionRounds"
        const val PLAN_RESEARCH_FACTS_NAME = "plan.researchFacts"
        const val TRAINING_ROUNDS_NAME = "training.rounds"
        const val TRAINING_TASKS_NAME = "training.tasks"
    }
}

/** Echo, in hundredths, for each percent of genes shared above the kinship at which a child is inbred. */
internal const val INBREEDING_RATE = 150

/** Echo, in hundredths, for reading its own output, a near-clone's, and what each point of unlikeness takes off. */
internal const val ECHO_OWN_OUTPUT = 60
internal const val ECHO_NEAR_CLONE = 40
internal const val ECHO_STRANGER_PER_POINT = 4

/** Echo, in hundredths, past which a creature counts as self-absorbed, and past which it is fevered and ignores criticism. */
internal const val ECHO_SELF_ABSORBED = 3_000
internal const val ECHO_FEVERED = 6_000

/** Echo, in hundredths, a reader gains from a septic producer's output. */
internal const val ECHO_CONTAGION = 300

/** Kinship below which a read is a stranger's, and the kinship each point of which takes Echo off. */
internal const val ECHO_STRANGER_BELOW = 85
internal const val ECHO_STRANGER_FROM = 90

/** Echo, in hundredths, a returned criticism takes off for each point of kinship its reviewer is short of [ECHO_CRITICISM_BELOW]. */
internal const val ECHO_CRITICISM_PER_POINT = 15
internal const val ECHO_CRITICISM_BELOW = 90

/** The percent of its contributors' mean Echo that a hybrid child that is no near-clone inherits. */
internal const val BIRTH_INHERIT_SHARE = 25

/** What each part of two matching configurations adds to their kinship. */
internal const val KINSHIP_SOURCE = 20
internal const val KINSHIP_MODEL = 30
internal const val KINSHIP_INSTRUCTIONS = 30
internal const val KINSHIP_CONTRACT = 20

/** Integrity lost for each retry, for having failed, for each septic input and for each partner past capacity. */
internal const val INTEGRITY_RETRY = 15
internal const val INTEGRITY_FAILURE = 40
internal const val INTEGRITY_SEPTIC = 2
internal const val INTEGRITY_SYNAPSE = 2

/** Minutes a run stands unchanged before it is a stall. */
internal const val STALL_MINUTES = 10

/** The queen's pause between suggestions, and how long a dismissed one stays dismissed. */
internal const val SUGGEST_COOLDOWN_MINUTES = 15
internal const val SUGGEST_DISMISSED_DAYS = 14

/** Who is asked for help (`workflow/PeerAttention.kt`): the weights and budgets are percents of a score. */
internal const val PEER_WEIGHT_RELEVANCE = 60
internal const val PEER_WEIGHT_HISTORY = 15
internal const val PEER_WEIGHT_CAPACITY = 25
internal const val PEER_EXPLORE_BUDGET = 10
internal const val PEER_PROVEN_BUDGET = 10
internal const val PEER_HISTORY_HALF = 3
internal const val PEER_MAX_PENDING = 4
internal const val PEER_WAKES = 3
internal const val PEER_WAKE_COOLDOWN_SECONDS = 60
internal const val PEER_WAKE_WINDOW_MINUTES = 60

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

/** What a creature holds that an agent queen may set. */
@Serializable
internal enum class CreatureHolding { Echo, Reserve }

/** Her setting of [role]'s Echo or reserve to [number] when it stood at [was], in hundredths. */
@Serializable
internal data class CreatureSet(
    val atEpochMillis: Long,
    val holding: CreatureHolding,
    val role: RoleDefinitionId,
    val number: Int,
    val was: Int,
)

/**
 * Her settings of Echo and reserve. Both are replayed from the settled runs (`EchoHistory`, `TrophicHistory`), which take
 * each in at its time. The app installs what it kept (`queen/AuthorityBook.kt`).
 */
internal object CreatureSetBook {
    @Volatile
    private var sets: List<CreatureSet> = emptyList()

    fun install(kept: List<CreatureSet>) {
        sets = kept
    }

    /** Those of [holding] made after [after], up to [upTo], oldest first. */
    fun between(holding: CreatureHolding, after: Long, upTo: Long): List<CreatureSet> =
        sets.filter { it.holding == holding && it.atEpochMillis > after && it.atEpochMillis <= upTo }.sortedBy { it.atEpochMillis }
}
