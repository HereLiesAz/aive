package com.hereliesaz.geministrator

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** One back control (docs/UI-Conventions.md), held by a source scan in the style of [OneDialogStyleTest]: only DialogFrame.kt draws a back glyph. */
class OneBackControlTest {
    private fun lines(): List<Triple<String, Int, String>> =
        File("src/commonMain/kotlin/com/hereliesaz/geministrator").walkTopDown().filter { it.extension == "kt" }
            .flatMap { f -> f.readLines().mapIndexed { i, l -> Triple(f.name, i + 1, l) } }.toList()

    private fun code(l: Triple<String, Int, String>) = !l.third.trimStart().startsWith("*") && !l.third.trimStart().startsWith("//")

    @Test
    fun onlyTheDialogFrameDrawsTheBackGlyph() {
        val users = lines().filter { code(it) && "HudGlyph.ChevronLeft" in it.third && "HudGlyph.ChevronLeft ->" !in it.third }.map { it.first }.distinct()
        assertEquals(listOf("DialogFrame.kt"), users, "every back is HudBackButton")
    }

    @Test
    fun noOtherArrowOrBackGlyphExists() {
        val hits = lines().filter { code(it) && ("ArrowBack" in it.third || "HudGlyph.Back" in it.third || "←" in it.third) }.map { it.first to it.second }
        assertTrue(hits.isEmpty(), "no old arrow: $hits")
    }
}
