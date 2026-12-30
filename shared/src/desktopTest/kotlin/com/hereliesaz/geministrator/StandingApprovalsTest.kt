package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.hereliesaz.geministrator.workflow.DelegableGateKind
import com.hereliesaz.geministrator.workflow.DelegationKey
import com.hereliesaz.geministrator.workflow.ProgressiveDelegationStore
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The engine counted approvals and kept an offer that no screen showed, so a scheduled hive stopped at every plan. */
@OptIn(ExperimentalTestApi::class)
class StandingApprovalsTest {
    private val key = DelegationKey("researcher", DelegableGateKind.PlanApproval, "anthropic")

    @Test
    fun theOfferIsACardAndWhatWasAcceptedCanBeTakenBack() = runComposeUiTest {
        val store = ProgressiveDelegationStore(MapSettings())
        store.setThreshold(2)
        repeat(2) { store.recordApproval(key, "Researcher") }
        setContent {
            LoadAzphaltFonts()
            val state by store.state.collectAsState()
            val ask = standingApprovalAsk(state, { it }, accept = { store.accept(key, 1L) }, decline = { store.decline(key) })
            Column {
                WorldAskCards(WorldAsks(platform = listOfNotNull(ask)))
                StandingApprovals(store) { it }
            }
        }
        onNodeWithTag("platform-ask-standing-researcher-anthropic-0").assertIsDisplayed().performClick()
        waitForIdle()
        assertTrue(store.isDelegated(key))
        onNodeWithTag("platform-ask-standing-researcher-anthropic-0").assertDoesNotExist()

        onNodeWithTag("standing-revoke-researcher-anthropic").performClick()
        assertTrue(store.isDelegated(key), "it asks first")
        onNodeWithTag("standing-revoke-researcher-anthropic-confirm").performClick()
        waitForIdle()
        assertFalse(store.isDelegated(key))

        onNodeWithTag("standing-fewer").assertDoesNotExist()
        onNodeWithTag("standing-more").performClick()
        assertEquals(3, store.state.value.threshold)
    }
}
