package com.hereliesaz.geministrator.queen

/*
 * The Antagonists' rules are the native core's (`aive_core::antagonist`): the counts, when they look, who may put a case and
 * what a takeover brings. Kotlin passes what the run records and takes the answer.
 */

/** What the run records of one Antagonist. */
internal data class SeatFacts(val ended: Boolean, val taken: Boolean, val caseOpen: Boolean, val cases: Int)

/** What a case is made against. */
internal data class HostFacts(
    val antagonist: Boolean, val nanny: Boolean, val agent: Boolean, val enabled: Boolean, val spokenFor: Boolean,
    val unstartedWork: Boolean,
)

/** One takeover, as far as tokens are concerned. */
internal data class BroughtTokens(val ceiling: Long?, val hostSpent: Long, val hostSpentAtGrant: Long)

internal expect fun antagonistCountNatively(roles: List<String>): Int
internal expect fun antagonistRecordsKeptNatively(antagonists: Int): Int
/** [reviews] are each recorded look as (tasks ended, whether it was the last one), oldest first. */
internal expect fun antagonistReviewDueNatively(ended: Boolean, settled: Int, reviews: List<Pair<Int, Boolean>>): Boolean
internal expect fun antagonistSpentNatively(seat: SeatFacts): String?
internal expect fun antagonistCaseRefusalNatively(seat: SeatFacts, host: HostFacts?): String?
internal expect fun antagonistGrantRefusalNatively(seat: SeatFacts, host: HostFacts?): String?
internal expect fun antagonistCeilingNatively(hostBudget: Long?, hostSpent: Long, ownBudget: Long?): Long?
internal expect fun antagonistTokenBudgetNatively(own: Long?, takeovers: List<BroughtTokens>): Long?
