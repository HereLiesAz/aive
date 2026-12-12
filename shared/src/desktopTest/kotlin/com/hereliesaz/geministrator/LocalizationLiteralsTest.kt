package com.hereliesaz.geministrator

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * User-facing text belongs in string resources (docs/LOCALIZATION.md). A source scan, in the style of
 * [LinkSemanticsLintTest]: for each file under `src/commonMain/kotlin`, count the string literals that hold a letter
 * and are passed to `Text(`, `HudAction(`, `HudCaption(`, `HudField(` or `HudIconButton(` (on the call's line, or the next
 * when the call ends its line; `tag =` and `testTag(` literals are ignored). The counts are checked in at
 * `shared/localization-literals-baseline.txt` and may only fall: a new literal fails the test, and so does a file whose
 * count fell without its baseline line being lowered, so the gain is kept.
 *
 * To update the baseline after moving strings to resources (or after a deliberate exception), run
 * `UPDATE_LOCALIZATION_BASELINE=1 ./gradlew :shared:desktopTest --tests '*LocalizationLiteralsTest'` and commit the file.
 */
class LocalizationLiteralsTest {
    private val root = File("src/commonMain/kotlin")
    private val baselineFile = File("localization-literals-baseline.txt")

    private val call = Regex("""\b(Text|HudAction|HudCaption|HudField|HudIconButton)\(""")
    private val literal = Regex(""""((?:[^"\\]|\\.)*)"""")
    private val tagArgument = Regex("""\b(?:tag|testTag)\s*=\s*"(?:[^"\\]|\\.)*"""")
    private val testTagCall = Regex("""testTag\("(?:[^"\\]|\\.)*"\)""")
    private val template = Regex("""\$\{[^}]*\}|\$[A-Za-z_][A-Za-z0-9_]*""")

    private fun literalsIn(file: File): Int {
        val lines = file.readLines()
        var count = 0
        lines.forEachIndexed { i, line ->
            val trimmed = line.trimStart()
            if (trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*")) return@forEachIndexed
            for (m in call.findAll(line)) {
                var rest = line.substring(m.range.last + 1)
                if (rest.isBlank() && i + 1 < lines.size) rest = lines[i + 1]
                rest = testTagCall.replace(tagArgument.replace(rest, ""), "")
                count += literal.findAll(rest).count { hit -> template.replace(hit.groupValues[1], "").any(Char::isLetter) }
            }
        }
        return count
    }

    private fun scan(): Map<String, Int> =
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .associate { it.relativeTo(root).invariantSeparatorsPath to literalsIn(it) }
            .filterValues { it > 0 }
            .toSortedMap()

    private fun baseline(): Map<String, Int> =
        baselineFile.readLines().filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { it.substringBeforeLast('=') to it.substringAfterLast('=').trim().toInt() }

    @Test
    fun uiLiteralsDoNotGrowAndTheBaselineStaysTight() {
        val found = scan()
        if (System.getenv("UPDATE_LOCALIZATION_BASELINE") == "1") {
            val header = baselineFile.readLines().takeWhile { it.startsWith("#") }
            baselineFile.writeText((header + found.map { (path, n) -> "$path=$n" }).joinToString("\n") + "\n")
            return
        }
        val allowed = baseline()
        assertTrue(found.isNotEmpty() && allowed.isNotEmpty(), "expected to find the UI sources and the baseline")
        val grew = found.filter { (path, n) -> n > (allowed[path] ?: 0) }
            .map { (path, n) -> "$path: $n literals (baseline ${allowed[path] ?: 0}): put the text in strings.xml and use stringResource" }
        val fell = allowed.filter { (path, n) -> (found[path] ?: 0) < n }
            .map { (path, n) -> "$path: ${found[path] ?: 0} literals, baseline $n: lower the baseline line (see the header of the file)" }
        assertEquals(emptyList<String>(), grew, "UI string literals that are not resources")
        assertEquals(emptyList<String>(), fell, "baseline lines that can be lowered")
    }
}
