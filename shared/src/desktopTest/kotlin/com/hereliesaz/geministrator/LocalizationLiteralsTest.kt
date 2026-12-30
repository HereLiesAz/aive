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
 *
 * The names of controls have a stricter check and no baseline ([controlNamesComeFromResources]): what is passed to a control as its label,
 * and what a screen reader says for a tap, wherever in the call it stands and however many lines the call takes.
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

    /** The controls whose text arguments name them, and the modifiers that take a click label. */
    private val control = Regex(
        """\b(?:Text|HudAction|HudCaption|HudField|HudIconButton|HudSwitch|ChoiceRow|ChoiceItem|TapItem|NavRow|PageHeader|ConfirmAction|MenuScreen|DialogFrame|""" +
            """DeviceSwitch|ToolSwitch|ComputeSwitch|OptionRow|ModelRow|GrantRow|Stepper|tappable|clickable)\(""",
    )
    private val declaration = Regex("""\bfun [\w.<> ]*$""")
    private val namedLabel = Regex("""\b(?:label|clickLabel|onClickLabel|contentDescription|stateDescription|description|title|summary|placeholder|question)\s*=\s*$""")
    private val clickLabelFunction = Regex("""\bfun [^\n(]*[cC]lickLabel\(""")
    /** What stands before a literal that is not text: a tag, or a pattern some call works with. */
    private val notText = Regex("""(?:\b(?:tag|testTag|key)\s*=\s*|\b(?:testTag|Regex|split|replace|removePrefix|removeSuffix|substringBefore|substringAfter)\()$""")
    /** A block whose value is what the call is given; any other block (a tap's action, a slot of content) is not part of the name. */
    private val valueBlock = Regex("""(?:\blet|\brun|\belse|\bif \([^{}]*\)|joinToString(?:\([^()]*\))?)\s*$""")
    /** Test tags are lower-case words joined by hyphens, and stand among a control's plain arguments. */
    private val tagShape = Regex("""[a-z0-9.:_-]*""")

    /** One string of a source: where its quotes are, and its text without the templates. */
    private class Literal(val from: Int, val to: Int, val text: String)

    /** [source] with every comment, character and string body blanked (so brackets can be counted), and its strings. Raw strings are blanked and not listed. */
    private fun masked(source: String): Pair<String, List<Literal>> {
        val out = StringBuilder(source)
        val found = mutableListOf<Literal>()
        fun blank(from: Int, to: Int) { for (k in from until minOf(to, source.length)) if (source[k] != '\n') out.setCharAt(k, ' ') }
        fun after(mark: String, from: Int) = source.indexOf(mark, from).let { if (it < 0) source.length else it + mark.length }
        var i = 0
        while (i < source.length) {
            val end = when {
                source.startsWith("//", i) -> after("\n", i)
                source.startsWith("/*", i) -> after("*/", i + 2)
                // A raw string may end in quotes of its own: the last three close it.
                source.startsWith("\"\"\"", i) -> after("\"\"\"", i + 3).let { end -> end + (end until source.length).takeWhile { source[it] == '"' }.size }
                source[i] == '\'' -> after("'", if (source.getOrNull(i + 1) == '\\') i + 3 else i + 2)
                else -> -1
            }
            if (end >= 0) { blank(i, end); i = end; continue }
            if (source[i] != '"') { i++; continue }
            val text = StringBuilder()
            var j = i + 1
            while (j < source.length && source[j] != '"') when {
                source[j] == '\\' -> { text.append('.'); j += 2 }
                source.startsWith("\${", j) -> j = templateEnd(source, j + 2)
                source[j] == '$' && source.getOrNull(j + 1)?.let { it.isLetter() || it == '_' } == true -> {
                    j++
                    while (j < source.length && (source[j].isLetterOrDigit() || source[j] == '_')) j++
                }
                else -> { text.append(source[j]); j++ }
            }
            found += Literal(i, j, text.toString())
            blank(i + 1, j)
            i = j + 1
        }
        return out.toString() to found
    }

    /** The position after the brace that closes a template opened just before [from]; strings inside it are skipped. */
    private fun templateEnd(source: String, from: Int): Int {
        var depth = 1
        var k = from
        while (k < source.length && depth > 0) {
            when (source[k]) {
                '{' -> depth++
                '}' -> depth--
                '"' -> { k++; while (k < source.length && source[k] != '"') k += if (source[k] == '\\') 2 else 1 }
            }
            k++
        }
        return k
    }

    /** Where the bracket at [open] closes. */
    private fun closing(code: String, open: Int, opens: Char, closes: Char): Int {
        var depth = 0
        for (k in open until code.length) {
            if (code[k] == opens) depth++ else if (code[k] == closes) depth--
            if (depth == 0) return k
        }
        return code.length
    }

    /** Whether everything opened between [from] and [to] and still open there gives a value ([valueBlock]). */
    private fun isValue(code: String, from: Int, to: Int): Boolean {
        val open = ArrayDeque<Int>()
        for (k in from until to) if (code[k] == '{') open.addLast(k) else if (code[k] == '}') open.removeLastOrNull()
        return open.all { valueBlock.containsMatchIn(code.substring(maxOf(from, it - 120), it)) }
    }

    /** The control names in [source] that are literals, each as `line: text`. */
    private fun literalNames(source: String): List<String> {
        val (code, strings) = masked(source)
        if ("@Composable" !in code && !clickLabelFunction.containsMatchIn(code)) return emptyList()
        val hits = sortedMapOf<Int, Literal>()
        for (m in control.findAll(code)) {
            if (declaration.containsMatchIn(code.substring(maxOf(0, m.range.first - 60), m.range.first))) continue
            val open = m.range.last
            val close = closing(code, open, '(', ')')
            strings.filter { it.from in open..close && isValue(code, open, it.from) && !notText.containsMatchIn(code.substring(open, it.from)) }
                .forEach { hits[it.from] = it }
        }
        strings.filter { namedLabel.containsMatchIn(code.substring(maxOf(0, it.from - 60), it.from)) }.forEach { hits[it.from] = it }
        for (m in clickLabelFunction.findAll(code)) {
            val signature = closing(code, m.range.last, '(', ')')
            val lineEnd = code.indexOf('\n', signature).let { if (it < 0) code.length else it }
            val brace = code.indexOf('{', signature).takeIf { it in signature until lineEnd }
            val end = if (brace == null) lineEnd else closing(code, brace, '{', '}')
            strings.filter { it.from in signature..end }.forEach { hits[it.from] = it }
        }
        return hits.values.filter { hit -> hit.text.any(Char::isLetter) && !tagShape.matches(hit.text) }
            .map { "${source.substring(0, it.from).count { c -> c == '\n' } + 1}: ${source.substring(it.from, minOf(it.to + 1, source.length))}" }
    }

    @Test
    fun controlNamesComeFromResources() {
        val found = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.sortedBy { it.path }
            .flatMap { file -> literalNames(file.readText()).map { "${file.relativeTo(root).invariantSeparatorsPath}:$it" } }.toList()
        assertEquals(emptyList<String>(), found, "names of controls that are not resources: put the text in strings.xml and use stringResource")
    }

    @Test
    fun theCheckSeesANameWhereverItIsGivenAndLeavesTagsAndActionsAlone() {
        val d = "$"
        val source = """
            @Composable fun Screen() {
                HudSwitch(
                    on,
                    { log.add("The keeper switched it") },
                    "$d{schedule.name} on", tag = "schedule-on-$d{schedule.id}",
                )
                Stepper(stringResource(Res.string.every), "$d{hours} h", less, more)
                Modifier.tappable({ go() }, label = "Open it")
                Text(name?.let { "Named $d{it}" } ?: "")
                ConfirmAction(stringResource(Res.string.remove), stringResource(Res.string.sure), "row-remove-$d{id}") { remove("All of it") }
                // HudAction("Not code", {})
            }
            fun Ref.clickLabel(name: String): String = when (this) {
                is Ref.Note -> "Show $d{name}"
            }
        """.trimIndent()
        assertEquals(
            listOf("5: \"$d{schedule.name} on\"", "7: \"$d{hours} h\"", "8: \"Open it\"", "9: \"Named $d{it}\"", "14: \"Show $d{name}\""),
            literalNames(source),
        )
    }
}
