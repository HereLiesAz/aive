package com.hereliesaz.geministrator.queen

/*
 * The Antagonists' rules are the native core's (`aive_core::antagonist`): the counts, when they look, who may put a case and
 * what a takeover brings. Kotlin passes what the run records and what the user set, and takes the answer.
 */

/**
 * What the user set for the Antagonists, null where they set nothing. The usual numbers and the bounds are the native core's,
 * which holds every number within them.
 */
internal data class AntagonistChoices(val creaturesPer: Int? = null, val takeovers: Int? = null, val attempts: Int? = null)

/**
 * The choices in force. The app's settings publish here when they load and when they change (`AntagonistSettingsStore`), so a
 * swarm is held to the current numbers at its next cycle. Tests and anything that never loaded settings see none.
 */
internal object AntagonistChoicesInUse {
    @kotlin.concurrent.Volatile
    var current: AntagonistChoices = AntagonistChoices()
}

/** One number as it stands, what it is when unset, and what it may be set to. */
internal data class AntagonistNumber(val value: Int, val usual: Int, val least: Int, val most: Int)

internal data class AntagonistNumbers(
    val creaturesPer: AntagonistNumber, val takeovers: AntagonistNumber, val attempts: AntagonistNumber,
)

/** What the run records of one Antagonist: [taken] is the takeovers it holds, [cases] the ones it has put. */
internal data class SeatFacts(val ended: Boolean, val taken: Int, val caseOpen: Boolean, val cases: Int)

/** What a case is made against. */
internal data class HostFacts(
    val antagonist: Boolean, val nanny: Boolean, val agent: Boolean, val enabled: Boolean, val mine: Boolean,
    val spokenFor: Boolean, val unstartedWork: Boolean,
)

/** One takeover, as far as tokens are concerned. */
internal data class BroughtTokens(val seat: Int, val ceiling: Long?, val hostSpent: Long, val hostSpentAtGrant: Long)

internal expect fun antagonistNumbersNatively(chosen: AntagonistChoices): AntagonistNumbers
internal expect fun antagonistCountNatively(roles: List<String>, chosen: AntagonistChoices): Int
/** Whether an Antagonist holding [taken] takeovers may have no more. */
internal expect fun antagonistHoldsAllNatively(taken: Int, chosen: AntagonistChoices): Boolean
internal expect fun antagonistRecordsKeptNatively(antagonists: Int): Int
/** [reviews] are each recorded look as (tasks ended, whether it was the last one), oldest first. */
internal expect fun antagonistReviewDueNatively(ended: Boolean, settled: Int, reviews: List<Pair<Int, Boolean>>): Boolean
internal expect fun antagonistSpentNatively(seat: SeatFacts, chosen: AntagonistChoices): String?
internal expect fun antagonistCaseRefusalNatively(seat: SeatFacts, host: HostFacts?, chosen: AntagonistChoices): String?
internal expect fun antagonistGrantRefusalNatively(seat: SeatFacts, host: HostFacts?, chosen: AntagonistChoices): String?
/** [again] is a further takeover by an Antagonist that holds one: it does not bring its own budget twice. */
internal expect fun antagonistCeilingNatively(hostBudget: Long?, hostSpent: Long, ownBudget: Long?, again: Boolean): Long?
internal expect fun antagonistTokenBudgetNatively(own: Long?, takeovers: List<BroughtTokens>): Long?
