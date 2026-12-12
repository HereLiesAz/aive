package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedSuggestionTest {
    @Test
    fun aFirstFeedingWithNoRepositorySuggestsFourGeneralStarts() =
        assertEquals(List(4) { FeedPick(FeedIdea.Generic, variant = it) }, feedIdeas(FeedContext()))

    @Test
    fun aFirstFeedingWithARepositoryNamesIt() = assertEquals(
        listOf(
            FeedPick(FeedIdea.ReadRepository, subject = "acme/app"), FeedPick(FeedIdea.MissingTests, subject = "acme/app"),
            FeedPick(FeedIdea.FailingBuild, subject = "acme/app"),
        ),
        feedIdeas(FeedContext(repository = "acme/app")),
    )

    @Test
    fun aBlankRepositoryIsNoRepository() = assertEquals(feedIdeas(FeedContext()), feedIdeas(FeedContext(repository = "  ")))

    @Test
    fun aFailedSwarmSuggestsFindingOutWhyAndTryingItsFailedStepAgain() = assertEquals(
        listOf(FeedPick(FeedIdea.WhyFailed), FeedPick(FeedIdea.RetryStep, subject = "Build"), FeedPick(FeedIdea.CarryOn)),
        feedIdeas(FeedContext(status = WorkflowRunStatus.Failed, failedStep = "Build")),
    )

    @Test
    fun aFailedSwarmWithNoNamedStepOmitsTheRetry() = assertEquals(
        listOf(FeedPick(FeedIdea.WhyFailed), FeedPick(FeedIdea.CarryOn)),
        feedIdeas(FeedContext(status = WorkflowRunStatus.Failed)),
    )

    @Test
    fun aStoppedSwarmSuggestsCarryingOn() = assertEquals(
        listOf(FeedPick(FeedIdea.CarryOn), FeedPick(FeedIdea.WriteUp)), feedIdeas(FeedContext(status = WorkflowRunStatus.Cancelled)),
    )

    @Test
    fun aFinishedSwarmSuggestsCheckingWritingUpAndTakingItsObjectiveFurther() = assertEquals(
        listOf(FeedPick(FeedIdea.CheckWork), FeedPick(FeedIdea.WriteUp), FeedPick(FeedIdea.TakeFurther, subject = "Tidy the docs")),
        feedIdeas(FeedContext(status = WorkflowRunStatus.Completed, objective = "Tidy the docs\nand the changelog")),
    )

    @Test
    fun aFinishedSwarmWithNoObjectiveOmitsTakingItFurther() =
        assertEquals(listOf(FeedPick(FeedIdea.CheckWork), FeedPick(FeedIdea.WriteUp)), feedIdeas(FeedContext(status = WorkflowRunStatus.Completed)))

    @Test
    fun anObjectiveIsItsFirstLineCutWithAnEllipsis() {
        assertNull(shortObjective(null))
        assertNull(shortObjective("   \nsecond line"))
        assertEquals("short", shortObjective("short\nmore"))
        // 10 characters allowed: the first nine, then the ellipsis.
        assertEquals("abcdefghi…", shortObjective("abcdefghijklmnop", max = 10))
    }

    @Test
    fun theSeedPicksByItsHash() {
        val options = listOf("zero", "one", "two", "three")
        // "" hashes to 0 and "a" to 97 (String.hashCode is the same on every platform): 0 % 4 = 0, 97 % 4 = 1.
        assertEquals("zero", pickBySeed("", options))
        assertEquals("one", pickBySeed("a", options))
        // "polygenelubricants" hashes to Int.MIN_VALUE; masked to 0 it picks the first.
        assertEquals("zero", pickBySeed("polygenelubricants", options))
        assertNull(pickBySeed("any", emptyList<String>()))
    }

    @Test
    fun theLogKeepsRoomUnderItsLastLine() = assertTrue(ChatDetents.BOTTOM_SPACE >= 16.dp)
}
