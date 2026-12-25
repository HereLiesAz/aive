package com.hereliesaz.geministrator.providers.cli

/** How a run ended, as the script reported it. [Malformed] is the parser's own verdict on output it could not read. */
enum class CliRunStatus { Ok, Failed, Refused, Malformed }

/** What one run printed, read from its fenced result block. Every text is bounded; none is trusted. */
data class CliRunResult(
    val status: CliRunStatus,
    val exitCode: Int,
    val reason: String,
    val branch: String,
    val commit: String,
    /** The CLI's final message, read from its stdout with the reader for its output format. */
    val answer: String,
    val answerIsError: Boolean,
    val stderrTail: String,
    /** `git diff` of the commit against the base; empty when nothing changed. */
    val patch: String,
    val patchTruncated: Boolean,
    /** The CLI printed more than one result block brings back: [answer] is a part of what it said. */
    val answerTruncated: Boolean = false,
    /** The tokens and cost the CLI reported for the run, or null when it reported none. */
    val usage: CliEvent.Usage? = null,
)

/** What a probe found for each program name (`null`: not found) and whether the script ran at all. */
data class CliProbe(val ready: Boolean, val found: Map<String, String?>)

/** What an install script reported. */
data class CliInstallOutcome(val ok: Boolean, val summary: String)

/**
 * Reads the output of [CliRunScript]'s scripts. Pure and total: any input, including none, a block cut short, a block with
 * another run's nonce or text a CLI printed that looks like a marker, gives a value and never throws. Only lines that carry
 * this run's nonce count as markers, and the nonce is unknown to the CLI (it is not in its environment, arguments or prompt).
 */
object CliRunResultParser {
    private const val MAX_ANSWER_CHARS = 60_000
    private const val MAX_CUT_ANSWER_CHARS = 19_000
    private const val MAX_STDERR_CHARS = 4_000
    private const val MAX_PATCH_CHARS = 100_000
    private const val MAX_FIELD_CHARS = 300
    private const val MAX_INPUT_CHARS = 400_000

    fun parse(output: String?, nonce: String, format: CliOutputFormat): CliRunResult {
        return try {
            parseUnchecked(output.orEmpty().take(MAX_INPUT_CHARS), nonce, format)
        } catch (failure: Exception) {
            malformed("The runtime's result could not be read.")
        }
    }

    private fun parseUnchecked(text: String, nonce: String, format: CliOutputFormat): CliRunResult {
        if (nonce.isBlank()) return malformed("No nonce to read the result with.")
        val lines = text.replace("\r\n", "\n").split('\n')
        val begin = "AIVE-RESULT-BEGIN $nonce"
        val end = "AIVE-RESULT-END $nonce"
        val start = lines.indexOfLast { it == begin }
        if (start < 0) return malformed("The runtime printed no result (its output may have been cut short).")
        val stop = lines.withIndex().firstOrNull { it.index > start && it.value == end }?.index
            ?: return malformed("The runtime's result was cut short.")
        val block = lines.subList(start + 1, stop)

        val fields = mutableMapOf<String, String>()
        var index = 0
        while (index < block.size && !block[index].startsWith("AIVE-")) {
            val line = block[index]
            val eq = line.indexOf('=')
            if (eq > 0) fields[line.substring(0, eq)] = line.substring(eq + 1).take(MAX_FIELD_CHARS)
            index += 1
        }
        fun section(name: String): String {
            val open = "AIVE-$name-BEGIN $nonce"
            val close = "AIVE-$name-END $nonce"
            val from = block.indexOf(open)
            if (from < 0) return ""
            val to = block.withIndex().firstOrNull { it.index > from && it.value == close }?.index ?: return ""
            // The script adds one newline before the end marker.
            return block.subList(from + 1, to).joinToString("\n").removeSuffix("\n")
        }

        val status = when (fields["status"]) {
            "ok" -> CliRunStatus.Ok
            "refused" -> CliRunStatus.Refused
            "failed" -> CliRunStatus.Failed
            else -> return malformed("The runtime's result has no status.")
        }
        val exit = fields["exit"]?.trim()?.toIntOrNull() ?: -1
        val stdout = section("ANSWER").takeLast(MAX_ANSWER_CHARS)
        val reader = CliOutputReader(format)
        val events = stdout.split('\n').flatMap { reader.read(it) }
        val final = reader.finish(if (status == CliRunStatus.Ok) 0 else exit)
        val patch = section("PATCH").take(MAX_PATCH_CHARS)
        val truncated = fields["answer-truncated"] == "1"
        // A JSON answer cut with no whole line left that carries it: there is nothing to show, and saying nothing would read as success.
        val lost = truncated && format != CliOutputFormat.PlainText && final.text.isBlank()
        val answer = when {
            lost -> "The answer was too long to bring back from the phone."
            truncated && format == CliOutputFormat.PlainText -> "[Only the end of a longer answer is shown.]\n" + final.text.takeLast(MAX_CUT_ANSWER_CHARS)
            else -> final.text
        }
        val usages = events.filterIsInstance<CliEvent.Usage>()
        return CliRunResult(
            status = status,
            exitCode = exit,
            reason = oneLine(fields["reason"].orEmpty()),
            branch = fields["branch"].orEmpty().filter { it.isLetterOrDigit() || it in "/._-" }.take(120),
            commit = fields["commit"].orEmpty().filter { it in "0123456789abcdef" }.take(64),
            answer = answer,
            // A change that came back is still worth keeping; with none, the lost answer was all the run had to give.
            answerIsError = final.isError || (lost && patch.isBlank()),
            stderrTail = section("STDERR").takeLast(MAX_STDERR_CHARS),
            patch = patch,
            patchTruncated = fields["patch-truncated"] == "1",
            answerTruncated = truncated,
            usage = if (usages.isEmpty()) null else CliEvent.Usage(
                inputTokens = sumOrNull(usages.map { it.inputTokens }),
                outputTokens = sumOrNull(usages.map { it.outputTokens }),
                costUsd = usages.mapNotNull { it.costUsd }.takeIf { it.isNotEmpty() }?.sum(),
            ),
        )
    }

    private fun sumOrNull(values: List<Long?>): Long? = values.filterNotNull().takeIf { it.isNotEmpty() }?.sum()

    /** Which programs a probe script found. A probe that did not print its ready line (bash did not run it) is not ready. */
    fun parseProbe(output: String?, nonce: String): CliProbe {
        return try {
            val lines = output.orEmpty().take(MAX_INPUT_CHARS).split('\n').map { it.trimEnd('\r') }
            val found = linkedMapOf<String, String?>()
            lines.forEach { line ->
                val parts = line.split(' ', limit = 4)
                if (parts.size >= 3 && parts[1] == nonce) {
                    when (parts[0]) {
                        "AIVE-FOUND" -> if (parts.size == 4 && parts[3].startsWith("/")) found[parts[2]] = parts[3].take(MAX_FIELD_CHARS)
                        "AIVE-MISSING" -> found.getOrPut(parts[2]) { null }
                    }
                }
            }
            CliProbe(ready = lines.any { it == "AIVE-READY $nonce" }, found = found)
        } catch (failure: Exception) {
            CliProbe(ready = false, found = emptyMap())
        }
    }

    const val NO_INSTALL_RESULT = "The install printed no result."

    /** What an install script said: exit 0 is installed; no npm is a plain message. */
    fun parseInstall(output: String?, nonce: String): CliInstallOutcome {
        return try {
            val lines = output.orEmpty().take(MAX_INPUT_CHARS).split('\n').map { it.trimEnd('\r') }
            if (lines.any { it == "AIVE-NONPM $nonce" }) return CliInstallOutcome(false, "npm is not in the Linux runtime yet.")
            val at = lines.indexOfLast { it.startsWith("AIVE-INSTALL $nonce ") }
            if (at < 0) return CliInstallOutcome(false, NO_INSTALL_RESULT)
            val code = lines[at].substringAfterLast(' ').toIntOrNull() ?: -1
            val body = lines.drop(at + 1).takeWhile { it != "AIVE-INSTALL-END $nonce" }
            // What failed is at the end of an installer's output, after its progress chatter: the error lines if there are any, else the
            // last of it. Cutting from the start would keep the chatter and lose the reason.
            val errors = body.filter { line -> ERROR_LINE.containsMatchIn(line) }
            val tail = oneLine((if (errors.isNotEmpty()) errors else body.takeLast(LAST_LINES)).joinToString(" "), fromEnd = true)
            if (code == 0) CliInstallOutcome(true, "Installed.") else CliInstallOutcome(false, "exit $code: ${tail.ifBlank { "no output" }}")
        } catch (failure: Exception) {
            CliInstallOutcome(false, "The install result could not be read.")
        }
    }

    private fun oneLine(text: String, fromEnd: Boolean = false): String {
        val flat = text.map { if (it.isISOControl()) ' ' else it }.joinToString("").replace(Regex("\\s+"), " ").trim()
        return if (fromEnd) flat.takeLast(MAX_FIELD_CHARS) else flat.take(MAX_FIELD_CHARS)
    }

    /** apt's and npm's own error lines ("E: Unable to locate package", "Err:1 ...", "npm ERR! ...", "dpkg: error ..."). */
    private val ERROR_LINE = Regex("^(E:|Err:|W: Failed|npm ERR|dpkg: error)|\\bE404\\b|\\bENOTFOUND\\b|\\bETIMEDOUT\\b|\\bEAI_AGAIN\\b")

    private const val LAST_LINES = 6

    private fun malformed(reason: String) = CliRunResult(
        status = CliRunStatus.Malformed, exitCode = -1, reason = reason, branch = "", commit = "", answer = "", answerIsError = true,
        stderrTail = "", patch = "", patchTruncated = false,
    )
}
