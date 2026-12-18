package com.hereliesaz.geministrator

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Source scan for the HUD's accessibility floor: every clickable in the four HUD files names a role, and an icon-only
 * button never takes a literal for its description (it is a string resource, so it is read aloud in the person's language).
 */
class HudAccessibilityScanTest {
    private val root = File("src/commonMain/kotlin/com/hereliesaz/geministrator")
    private val hudFiles = listOf("WorldHud.kt", "WorldPlaces.kt", "WorldAsks.kt", "SettingsPanel.kt")

    private fun code(name: String): List<String> {
        val file = File(root, name)
        assertTrue(file.exists(), "missing ${file.absolutePath}")
        return file.readLines().filterNot { val t = it.trim(); t.startsWith("*") || t.startsWith("//") || t.startsWith("/*") }
    }

    @Test
    fun everyClickableInTheHudNamesARole() {
        val hits = hudFiles.flatMap { name ->
            code(name).filter { Regex("""clickable\(|\.clickable *\{|combinedClickable|selectable\(|toggleable\(""").containsMatchIn(it) && "role =" !in it }
                .map { "$name: ${it.trim()}" }
        }
        assertEquals(emptyList(), hits, "a clickable with no role reads as plain text to a screen reader")
    }

    @Test
    fun iconButtonsTakeTheirDescriptionFromAResource() {
        val hits = root.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().filter { Regex("""HudIconButton\(\s*[A-Za-z.]+,\s*"""").containsMatchIn(it) }.map { "${f.name}: ${it.trim()}" }
        }.toList()
        assertEquals(emptyList(), hits, "an icon-only button's description must be a string resource")
    }
}
