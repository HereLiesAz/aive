package com.hereliesaz.geministrator

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import kotlin.test.Test
import kotlin.test.assertEquals

/** The breadcrumb reads as one line: links are tall touch boxes, and must not ride above the chevrons and the current part. */
@OptIn(ExperimentalTestApi::class)
class CrumbTrailTest {
    private fun SemanticsNodeInteraction.baseline(): Float {
        val top = fetchSemanticsNode().boundsInRoot.top
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return top + layouts.single().firstBaseline
    }

    @Test
    fun linksChevronsAndTheCurrentPartShareABaseline() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalRefNavigator provides RefNavigator()) {
                CrumbTrail(listOf("Hive" to Ref.Hive, "Swarm" to Ref.Place(HudPlace.Swarm), "Queen" to null))
            }
        }
        val current = onNodeWithText("Queen").baseline()
        assertEquals(current, onNodeWithText("Hive").baseline(), 1f)
        assertEquals(current, onNodeWithText("Swarm").baseline(), 1f)
        assertEquals(current, onAllNodesWithText("\u203a")[0].baseline(), 1f)
    }
}
