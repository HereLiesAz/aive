package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.control.ControlRedaction

/** The one file a run leaves for the keeper to pull (docs/Local-CLI-Agents.md, "Run logs"): what it was, how it ended and everything it printed. */
object CliRunLog {
    /** The most of each stream that is kept, its end. */
    const val MAX_SECTION_CHARS = 1_000_000

    /** [header] lines, then each non-empty section under its name, secrets scrubbed. */
    fun compose(header: List<String>, sections: List<Pair<String, String>>): String = ControlRedaction.scrub(
        buildString {
            header.forEach { appendLine(it) }
            sections.filter { it.second.isNotBlank() }.forEach { (name, text) ->
                appendLine()
                appendLine("==== $name ====")
                if (text.length > MAX_SECTION_CHARS) appendLine("(only the end is kept)")
                appendLine(text.takeLast(MAX_SECTION_CHARS))
            }
        },
    )
}
