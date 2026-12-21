package com.hereliesaz.geministrator

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The affordance convention (docs/UI-Conventions.md), held by a source scan in the style of [LinkSemanticsLintTest]: a tap target is drawn
 * with the shared kit (`tappable`, `TapItem`, `ChoiceItem`, `HudAction`, `HudSwitch`), nothing is rounded, and no Material button, switch,
 * checkbox or radio button is used in the shared UI.
 */
class AffordanceLintTest {
    private fun sources(): List<File> =
        File("src/commonMain/kotlin/com/hereliesaz/geministrator").walkTopDown().filter { it.extension == "kt" }.toList()

    private fun lines(): List<Pair<String, String>> = sources().flatMap { f -> f.readLines().map { f.name to it } }

    @Test
    fun noRoundedShapeAnywhereInTheSharedUi() {
        val hits = lines().filter { (_, l) -> "RoundedCornerShape" in l || "CircleShape" in l || "CutCornerShape" in l }
        assertTrue(hits.isEmpty(), "square corners only: $hits")
    }

    @Test
    fun noMaterialControlInTheSharedUi() {
        val control = Regex("""(^|[^A-Za-z.])(Button|TextButton|OutlinedButton|IconButton|Switch|Checkbox|RadioButton)\(""")
        val hits = lines().filter { (name, l) -> name != "WorldHud.kt" && control.containsMatchIn(l) && !l.trimStart().startsWith("*") && !l.trimStart().startsWith("//") }
        assertTrue(hits.isEmpty(), "use HudAction, HudSwitch, ChoiceRow or TapItem: $hits")
    }

    @Test
    fun plainClickableIsOnlyTheMailboxScrim() {
        val hits = lines().filter { (name, l) -> name != "SectionKit.kt" && ".clickable(" in l }.map { it.first }
        assertEquals(listOf("WorldMailbox.kt", "WorldMailbox.kt"), hits, "a tap target is `tappable`, not `clickable`; the scrim that shuts the mailbox and the card that swallows its taps are the two exceptions")
    }
}
