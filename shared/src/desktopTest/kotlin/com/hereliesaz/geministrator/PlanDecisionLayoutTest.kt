package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.orchestration.OrchestrationPlan
import com.hereliesaz.geministrator.orchestration.OrchestrationPlanStep
import com.hereliesaz.geministrator.orchestration.PlanDecision
import com.hereliesaz.geministrator.orchestration.PlanReviewOutcome
import kotlin.test.Test
import kotlin.test.assertTrue

/** The plan the keeper is asked to start is drawn inside the chat's own scrolling column, and must have height there. */
class PlanDecisionLayoutTest {
    @Test
    fun thePlanHasRoomInsideAScrollingColumn() {
        var height = 0
        val step = OrchestrationPlanStep("a", "Survey", "Read everything there is to read. ".repeat(40), "researcher")
        val decision = PlanDecision("goal", "Reviewer", PlanReviewOutcome(OrchestrationPlan(listOf(step)), emptyList()))
        ImageComposeScene(width = 440, height = 900, density = Density(1f)) {
            LoadAzphaltFonts()
            Column(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                PlanDecisionContent(decision, onStart = {}, onDecline = {}, modifier = Modifier.onSizeChanged { height = it.height })
            }
        }.use { scene ->
            scene.render(0L)
            scene.render(100_000_000L)
        }
        // Without the steps the card is its title, verdict and buttons, well under this.
        assertTrue(height > 300, "the card is only $height tall")
    }
}
