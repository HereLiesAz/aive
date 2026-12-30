package com.hereliesaz.aive

/** Version-tolerant matching for the installed Gemini UI. */
internal object InstalledGeminiBridgeHeuristics {
    private val inputHints = listOf(
        "ask gemini", "enter a prompt", "message", "prompt", "ask",
    )
    private val sendWords = setOf("send", "submit")
    private val copyWords = setOf("copy")

    /** Words that make a button some other one: "Send feedback", "Copy link", or a copy of less than the whole answer. */
    private val otherButtonWords = setOf("feedback", "link", "prompt", "code", "table", "report")
    private val generatingHints = listOf(
        "stop response", "stop generating", "cancel response", "stop generation",
    )
    private val chromeStrings = listOf(
        "Enter a prompt here", "Listening", "Tap to talk", "Ask Gemini",
    )

    fun extractResponse(snapshot: String, prompt: String): String {
        var text = snapshot
        if (prompt.isNotBlank()) text = text.replace(prompt, "").trim()
        chromeStrings.forEach { chrome -> text = text.replace(chrome, "", ignoreCase = true) }
        return text.trim()
    }

    fun isInputHint(hint: String?): Boolean = matches(hint, inputHints)
    fun isSendHint(hint: String?): Boolean = isButton(hint, sendWords)
    fun isCopyHint(hint: String?): Boolean = isButton(hint, copyWords)
    fun isGeneratingHint(hint: String?): Boolean = matches(hint, generatingHints)

    /**
     * Whether the clipboard text [clip] is the answer on the screen ([snapshot]). A tap on Copy that did nothing leaves whatever the person
     * copied before, a password perhaps, and that must never be taken for the answer. At least half of it, line by line, has to be on
     * the screen; only letters and digits are compared, because the copy has formatting marks the screen does not show.
     */
    fun isOnScreen(clip: String, snapshot: String): Boolean {
        val screen = lettersAndDigits(snapshot)
        val lines = clip.lines().map(::lettersAndDigits).filter(String::isNotEmpty)
        val all = lines.sumOf(String::length)
        return all > 0 && lines.filter { it in screen }.sumOf(String::length) * 2 >= all
    }

    private fun lettersAndDigits(text: String): String = text.lowercase().filter(Char::isLetterOrDigit)

    /** A button is known by whole words of a short label, so "Current" is not "run" and a sentence that says "send" is not a button. */
    private fun isButton(hint: String?, names: Set<String>): Boolean {
        val words = hint?.lowercase()?.split(Regex("[^\\p{L}\\p{N}]+"))?.filter(String::isNotEmpty).orEmpty()
        return words.size in 1..MAX_BUTTON_WORDS && words.any { it in names } && words.none { it in otherButtonWords }
    }

    private const val MAX_BUTTON_WORDS = 4

    private fun matches(hint: String?, needles: List<String>): Boolean {
        val normalized = hint?.lowercase() ?: return false
        return needles.any(normalized::contains)
    }
}
