package com.hereliesaz.geministrator.queen

/*
 * The Antagonists' rules are the native core's (`aive_core::antagonist`): the counts, when they look, who may put a case and
 * what a takeover brings. Kotlin passes what the run records and what the user chose, and takes the answer.
 */

/** How often a swarm has an Antagonist. The creatures to each are the native core's. */
internal enum class AntagonistFrequency { High, Medium, Low }

/** How many attempts each Antagonist has. The number of them is the native core's. */
internal enum class AntagonistAttempts { Standard, Aggressive }

/** What the user chose for the Antagonists. The takeovers each has are no choice: one. */
internal data class AntagonistChoices(
    val frequency: AntagonistFrequency = AntagonistFrequency.High,
    val attempts: AntagonistAttempts = AntagonistAttempts.Standard,
)

/**
 * The choices in force. The app's settings publish here when they load and when they change (`AntagonistSettingsStore`), so a
 * swarm is held to the current ones at its next cycle. Tests and anything that never loaded settings see the defaults.
 */
internal object AntagonistChoicesInUse {
    @kotlin.concurrent.Volatile
    var current: AntagonistChoices = AntagonistChoices()
}

/** What the run records of one Antagonist: [taken] is whether it holds its takeover, [cases] the ones it has put. */
internal data class SeatFacts(val ended: Boolean, val taken: Boolean, val caseOpen: Boolean, val cases: Int)

/** What a case is made against. */
internal data class HostFacts(
    val antagonist: Boolean, val nanny: Boolean, val agent: Boolean, val enabled: Boolean, val spokenFor: Boolean,
    val unstartedWork: Boolean,
)

/** One takeover, as far as tokens are concerned. */
internal data class BroughtTokens(val ceiling: Long?, val hostSpent: Long, val hostSpentAtGrant: Long)

/** The creatures each Antagonist is had for. */
internal expect fun antagonistCreaturesPerNatively(frequency: AntagonistFrequency): Int
/** The cases each Antagonist may put. */
internal expect fun antagonistCasesNatively(attempts: AntagonistAttempts): Int
internal expect fun antagonistCountNatively(roles: List<String>, frequency: AntagonistFrequency): Int
internal expect fun antagonistRecordsKeptNatively(antagonists: Int): Int
/** [reviews] are each recorded look as (tasks ended, whether it was the last one), oldest first. */
internal expect fun antagonistReviewDueNatively(ended: Boolean, settled: Int, reviews: List<Pair<Int, Boolean>>): Boolean
internal expect fun antagonistSpentNatively(seat: SeatFacts, attempts: AntagonistAttempts): String?
internal expect fun antagonistCaseRefusalNatively(seat: SeatFacts, host: HostFacts?, attempts: AntagonistAttempts): String?
internal expect fun antagonistGrantRefusalNatively(seat: SeatFacts, host: HostFacts?): String?
internal expect fun antagonistCeilingNatively(hostBudget: Long?, hostSpent: Long, ownBudget: Long?): Long?
internal expect fun antagonistTokenBudgetNatively(own: Long?, takeovers: List<BroughtTokens>): Long?
