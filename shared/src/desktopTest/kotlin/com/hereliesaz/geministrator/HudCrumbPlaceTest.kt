package com.hereliesaz.geministrator

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test

/** The breadcrumb names where the keeper is, not always the Swarm. */
@OptIn(ExperimentalTestApi::class)
class HudCrumbPlaceTest {
    private val places = listOf(HudPlace.Swarm, HudPlace.Memory)

    @Test
    fun anotherPlaceIsNamed() = runComposeUiTest {
        setContent { LoadAzphaltFonts(); IdleHud(places, HudPlace.Memory, {}) }
        // The rail's words are in capitals, so these match the crumb alone.
        onNodeWithText("Memory").assertExists()
        onNodeWithText("Swarm").assertDoesNotExist()
    }

    @Test
    fun openSettingsIsNamed() = runComposeUiTest {
        setContent { LoadAzphaltFonts(); CompositionLocalProvider(LocalSettingsOpen provides true) { IdleHud(places, HudPlace.Swarm, {}) } }
        onNodeWithText("Settings").assertExists()
        onNodeWithText("Swarm").assertDoesNotExist()
    }

    @Test
    fun theSwarmIsNamedInTheSwarm() = runComposeUiTest {
        setContent { LoadAzphaltFonts(); IdleHud(places, HudPlace.Swarm, {}) }
        onNodeWithText("Swarm").assertExists()
    }
}
