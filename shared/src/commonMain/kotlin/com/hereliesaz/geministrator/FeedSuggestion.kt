package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.WorkflowRunStatus

/** What the feed can tell about the hive: how its last swarm ended, what it was for, which step failed, and the repository (`owner/name`) in view. */
internal data class FeedContext(
    val status: WorkflowRunStatus? = null,
    val objective: String? = null,
    val failedStep: String? = null,
    val repository: String? = null,
)

/** The things the feed can suggest; the screen gives each its wording. */
internal enum class FeedIdea { Generic, ReadRepository, MissingTests, FailingBuild, WhyFailed, RetryStep, CheckWork, CarryOn, WriteUp, TakeFurther }

/** One suggestion: the idea, the number of its wording where several exist, and what it names (a repository, a step, an objective). */
internal data class FeedPick(val idea: FeedIdea, val variant: Int = 0, val subject: String? = null)

/**
 * What to suggest for [context], in the order they would be offered. A first feeding with a repository in view suggests work on that repository,
 * otherwise four general starts; a swarm that failed suggests finding out why (and trying its failed step again); one that was stopped
 * suggests carrying on; one that finished suggests checking its work, writing it up, or taking its objective further.
 */
internal fun feedIdeas(context: FeedContext): List<FeedPick> {
    val repository = context.repository?.takeIf { it.isNotBlank() }
    val objective = shortObjective(context.objective)
    return when (context.status) {
        null -> if (repository != null) listOf(
            FeedPick(FeedIdea.ReadRepository, subject = repository), FeedPick(FeedIdea.MissingTests, subject = repository),
            FeedPick(FeedIdea.FailingBuild, subject = repository),
        ) else List(4) { FeedPick(FeedIdea.Generic, variant = it) }
        com.hereliesaz.geministrator.domain.WorkflowRunStatus.Failed -> listOfNotNull(
            FeedPick(FeedIdea.WhyFailed),
            context.failedStep?.takeIf { it.isNotBlank() }?.let { FeedPick(FeedIdea.RetryStep, subject = it) },
            FeedPick(FeedIdea.CarryOn),
        )
        com.hereliesaz.geministrator.domain.WorkflowRunStatus.Cancelled -> listOf(FeedPick(FeedIdea.CarryOn), FeedPick(FeedIdea.WriteUp))
        else -> listOfNotNull(
            FeedPick(FeedIdea.CheckWork), FeedPick(FeedIdea.WriteUp),
            objective?.let { FeedPick(FeedIdea.TakeFurther, subject = it) },
        )
    }
}

/** The first line of an objective, cut to [max] characters with an ellipsis; null when there is nothing to name. */
internal fun shortObjective(objective: String?, max: Int = 60): String? {
    val line = objective?.lineSequence()?.firstOrNull()?.trim().orEmpty()
    if (line.isEmpty()) return null
    return if (line.length <= max) line else line.take(max - 1).trimEnd() + "\u2026"
}

/** One of [options], chosen by [seed] so a hive keeps its suggestion while it is on screen. `String.hashCode` is the same on every platform. Null when empty. */
internal fun <T> pickBySeed(seed: String, options: List<T>): T? =
    if (options.isEmpty()) null else options[(seed.hashCode() and Int.MAX_VALUE) % options.size]
