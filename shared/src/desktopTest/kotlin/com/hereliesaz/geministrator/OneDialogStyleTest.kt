package com.hereliesaz.geministrator

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One dialog style (docs/UI-Conventions.md, "One dialog style"), held by a source scan in the style of [AffordanceLintTest]: glass is drawn only by the one
 * surface (`dialogSurface`, in DialogFrame.kt) and the HUD rail, and no page or card paints a background of its own over it.
 */
class OneDialogStyleTest {
    private fun lines(): List<Triple<String, Int, String>> =
        File("src/commonMain/kotlin/com/hereliesaz/geministrator").walkTopDown().filter { it.extension == "kt" }
            .flatMap { f -> f.readLines().mapIndexed { i, l -> Triple(f.name, i + 1, l) } }.toList()

    private fun code(l: Triple<String, Int, String>) = !l.third.trimStart().startsWith("*") && !l.third.trimStart().startsWith("//")

    @Test
    fun glassIsOnlyTheDialogSurfaceAndTheRail() {
        val hits = lines().filter { code(it) && ".frosted(" in it.third && !it.third.contains("fun Modifier.frosted") }.map { it.first }
        assertEquals(listOf("DialogFrame.kt", "WorldHud.kt"), hits.sorted(), "dialogs and cards wear `dialogSurface()`; only the HUD rail is plain glass")
    }

    @Test
    fun noPageOrCardPaintsADarkBackgroundOfItsOwn() {
        val hits = lines().filter { code(it) && ("background(Color.Black" in it.third || "CHAT_SCRIM_TOP_ALPHA / 255f" in it.third) }.map { it.first to it.second }
        assertTrue(hits.isEmpty(), "the frame carries the scrim: $hits")
    }

    @Test
    fun theScrimIsTheChatsSoItsTextHoldsTheSameContrast() {
        assertEquals(CHAT_SCRIM_TOP_ALPHA, Math.round(DialogScrim.alpha * 255f))
    }

    @Test
    fun theOutlineIsDrawnInOnePlaceOnly() {
        val outlineTokens = listOf("HudLine", "GlassLine", "GlassEdge", "DialogOutline")
        val edges = lines().filter { code(it) && ("border(" in it.third || "BorderStroke(" in it.third) && outlineTokens.any { t -> t in it.third } }
            .map { it.first }
        assertEquals(listOf("DialogFrame.kt"), edges.distinct(), "the hairline outline is `dialogSurface`'s alone; others use a control edge or a separation line")
        assertTrue(lines().none { code(it) && it.first == "FrostedGlass.kt" && ("border(" in it.third || "BorderStroke(" in it.third) }, "glass draws no edge")
    }

    @Test
    fun theTimelineRailWearsNoOutline() {
        val body = File("src/commonMain/kotlin/com/hereliesaz/geministrator/RunTimeline.kt").readLines().filter { !it.trimStart().startsWith("*") && !it.trimStart().startsWith("//") }
        val worn = body.filter { l -> listOf("dialogSurface", "HudCard", "frosted", "DialogOutline", "HudLine", "border(", "DialogFrame").any { it in l } }
        assertTrue(worn.isEmpty(), "the timeline is bare line work: $worn")
    }
}
