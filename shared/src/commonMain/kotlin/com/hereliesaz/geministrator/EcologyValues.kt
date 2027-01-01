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
    val resonanceStart: Int get() = overrides[RESONANCE_START_NAME] ?: RESONANCE_START
    val resonanceRead: Int get() = overrides[RESONANCE_READ_NAME] ?: RESONANCE_READ
    val resonanceApproval: Int get() = overrides[RESONANCE_APPROVAL_NAME] ?: RESONANCE_APPROVAL
    val resonanceBarren: Int get() = overrides[RESONANCE_BARREN_NAME] ?: RESONANCE_BARREN_RUN
    val resonanceResonant: Int get() = overrides[RESONANCE_RESONANT_NAME] ?: RESONANCE_RESONANT
    val resonanceFaint: Int get() = overrides[RESONANCE_FAINT_NAME] ?: RESONANCE_FAINT

    /** The generator's amount of mutation; null leaves the Rust value. */
    val mutationChance: Int? get() = overrides[MUTATION_CHANCE_NAME]



    /*
     * How Echo is counted, and what it does, is fixed: nothing sets these, since a value that raises a line or takes
     * Echo off faster erases what was measured. An epoch kept from before is not read for them.
     */
    val inbreedingKinship: Int get() = INBREEDING_KINSHIP
    val inbreedingRate: Int get() = INBREEDING_RATE
    val echoOwnOutput: Int get() = ECHO_OWN_OUTPUT
    val echoNearClone: Int get() = ECHO_NEAR_CLONE
    val echoStrangerPerPoint: Int get() = ECHO_STRANGER_PER_POINT
    val echoSelfAbsorbed: Int get() = ECHO_SELF_ABSORBED
    val echoFevered: Int get() = ECHO_FEVERED
    val echoSeptic: Int get() = ECHO_SEPTIC
    val echoContagion: Int get() = ECHO_CONTAGION
    val nearCloneKinship: Int get() = NEAR_CLONE_KINSHIP
    val echoStrangerBelow: Int get() = ECHO_STRANGER_BELOW
    val echoStrangerFrom: Int get() = ECHO_STRANGER_FROM
    val criticismPerPoint: Int get() = ECHO_CRITICISM_PER_POINT
    val criticismBelow: Int get() = ECHO_CRITICISM_BELOW
    val inheritShare: Int get() = BIRTH_INHERIT_SHARE
    val kinshipSource: Int get() = KINSHIP_SOURCE
    val kinshipModel: Int get() = KINSHIP_MODEL
    val kinshipInstructions: Int get() = KINSHIP_INSTRUCTIONS
    val kinshipContract: Int get() = KINSHIP_CONTRACT
    val integritySeptic: Int get() = INTEGRITY_SEPTIC

    /* The values below are also the app's own to use; each default is the constant the rule was written with. */
    val integrityRetry: Int get() = overrides[INTEGRITY_RETRY_NAME] ?: INTEGRITY_RETRY
    val integrityFailure: Int get() = overrides[INTEGRITY_FAILURE_NAME] ?: INTEGRITY_FAILURE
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
        RESONANCE_START_NAME to resonanceStart,
        RESONANCE_READ_NAME to resonanceRead,
        RESONANCE_APPROVAL_NAME to resonanceApproval,
        RESONANCE_BARREN_NAME to resonanceBarren,
        RESONANCE_RESONANT_NAME to resonanceResonant,
        RESONANCE_FAINT_NAME to resonanceFaint,
        INTEGRITY_RETRY_NAME to integrityRetry,
        INTEGRITY_FAILURE_NAME to integrityFailure,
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
        const val RESONANCE_START_NAME = "resonance.start"
        const val RESONANCE_READ_NAME = "resonance.read"
        const val RESONANCE_APPROVAL_NAME = "resonance.approval"
        const val RESONANCE_BARREN_NAME = "resonance.barren"
        const val RESONANCE_RESONANT_NAME = "resonance.resonant"
        const val RESONANCE_FAINT_NAME = "resonance.faint"
        const val MUTATION_CHANCE_NAME = "mutation.chance"
        const val INTEGRITY_RETRY_NAME = "integrity.retry"
        const val INTEGRITY_FAILURE_NAME = "integrity.failure"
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
