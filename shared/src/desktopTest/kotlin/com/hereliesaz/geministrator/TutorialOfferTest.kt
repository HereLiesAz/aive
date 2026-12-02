package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.intro.TutorialRouter
import com.hereliesaz.geministrator.intro.TutorialScope
import kotlin.test.Test
import kotlin.test.assertEquals

/** The goal a first-run "show me" feeds the swarm must be one the tutorial layer reads as asking to be taught the whole app. */
class TutorialOfferTest {
    @Test
    fun theFirstRunGoalStartsTheTutorialForTheWholeApp() {
        assertEquals(TutorialScope.Broad, TutorialRouter.classify(TUTORIAL_GOAL))
    }
}
