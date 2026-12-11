package com.hereliesaz.geministrator

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a screen reader finds on the HUD: names, roles, a slider's progress, 48dp touch areas, and the Sources' move actions. */
@OptIn(ExperimentalTestApi::class)
class HudSemanticsTest {
    private fun model(zoom: Float = .25f) = HudModel(
        place = HudPlace.Colony, crumb = "", labels = emptyList(), card = null, drag = HudDrag.Orbit, zoom = zoom, qualityLabel = "Balanced", anchor = null,
        places = listOf(HudPlace.Colony, HudPlace.Train, HudPlace.Memory, HudPlace.Evolve),
    )

    private fun role(r: Role) = SemanticsMatcher("role is $r") { it.config.getOrNull(SemanticsProperties.Role) == r }

    @Test
    fun railItemsAreTabsAndTheLitOneIsSelected() = runComposeUiTest {
        setContent { HudRail(model().places, HudPlace.Train, {}) }
        val tabs = onAllNodes(role(Role.Tab)).fetchSemanticsNodes()
        assertEquals(4, tabs.size)
        val selected = tabs.filter { it.config.getOrNull(SemanticsProperties.Selected) == true }
        assertEquals(1, selected.size)
    }

    @Test
    fun theViewPanelNamesEveryControlAndTheSliderReportsItsProgress() = runComposeUiTest {
        setContent { LoadAzphaltFonts(); WorldHud(model(zoom = .25f), HudCommands({}, {}, {}, {}, {}, {}, {}), workspace = true) }
        onNodeWithContentDescription("Camera controls").assert(role(Role.Button)).performClick()
        for (name in listOf("Fit the view", "Pan", "Orbit", "Zoom out", "Zoom in")) {
            onNodeWithContentDescription(name).assert(role(Role.Button)).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
        val slider = onNodeWithContentDescription("Zoom").fetchSemanticsNode().config
        val range = slider[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(.25f, range.current)
        assertEquals(0f..1f, range.range)
        assertTrue(SemanticsActions.SetProgress in slider, "the slider can be set without a drag")
    }

    @Test
    fun aHudIconButtonHasANameARoleAndA48dpTarget() = runComposeUiTest {
        setContent { HudIconButton(HudGlyph.Close, "Close the mailbox", {}, tag = "x") }
        onNodeWithTag("x").assert(hasContentDescription("Close the mailbox")).assert(role(Role.Button)).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun aHudActionIsAtLeast48dpHigh() = runComposeUiTest {
        setContent { HudAction("Keep", {}, tag = "k") }
        onNodeWithTag("k").assert(role(Role.Button)).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun movedByMovesOnePlaceAndStopsAtTheEnds() {
        val order = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), movedBy(order, "a", 1))
        assertEquals(listOf("a", "c", "b"), movedBy(order, "c", -1))
        assertEquals(order, movedBy(order, "a", -1))
        assertEquals(order, movedBy(order, "c", 1))
        assertEquals(order, movedBy(order, "zzz", 1))
    }
}

