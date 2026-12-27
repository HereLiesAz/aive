package com.hereliesaz.geministrator

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** An event's card is where a fork starts; the event the run stands at has nothing to fork from. */
class TimelineEventCardTest {
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun forkingIsARowOnTheEventsCard() = runComposeUiTest {
        var forked = false
        setContent {
            LoadAzphaltFonts()
            TimelineEventCard(TimelineEvent(3L, null), 5L, onFork = { forked = true }, onClose = {})
        }
        onNodeWithTag("timeline-fork-here").assertIsDisplayed().performClick()
        waitForIdle()
        assertTrue(forked)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun withNothingToForkFromThereIsNoRow() = runComposeUiTest {
        setContent {
            LoadAzphaltFonts()
            TimelineEventCard(TimelineEvent(5L, null), 5L, onFork = null, onClose = {})
        }
        onNodeWithTag("timeline-fork-here").assertDoesNotExist()
    }
}
