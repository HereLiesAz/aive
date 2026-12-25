package com.hereliesaz.geministrator.workflow

/**
 * The one way a plan allows a change to a hook or build pipeline file: a line of its own, `May change: <path>[, <path>]`, naming each
 * path exactly. A path merely mentioned in prose allows nothing: "do not touch x" mentions x too. Everything that writes such a line
 * or decides on one uses this object, so the planner, the plan a person reads and the check that follows approval agree.
 */
object MayChangeLines {
    private val line = Regex("""^\s*(?:(?:[-*+]|\d+[.)])\s+)?may change:(.*)$""", RegexOption.IGNORE_CASE)

    /** What a model that writes step objectives is told about these lines. */
    const val PLANNER_RULE: String =
        "Only when a step cannot be done without changing a hook or build pipeline file (anything under .github, .githooks, .husky or " +
            ".circleci, or a CI configuration such as .gitlab-ci.yml or Jenkinsfile), end that step's objective with a line of its own " +
            "reading `May change: ` followed by the exact repository-relative paths, comma separated. That line does not count toward " +
            "any word limit, and the person approves exactly those files. Never add it otherwise, and never name a folder or a pattern."

    /** The paths [text]'s "May change:" lines list, in order, each bare or in backticks. */
    fun paths(text: String): Set<String> =
        text.lineSequence().mapNotNull { line.find(it) }
            .flatMap { it.groupValues[1].split(',') }
            .map { it.trim().removeSurrounding("`") }
            .filter { it.isNotEmpty() }
            .toSet()

    /** [text] without its "May change:" lines. */
    fun strip(text: String): String = text.lineSequence().filterNot { line.containsMatchIn(it) }.joinToString("\n")

    /** The line that lists [paths]. */
    fun render(paths: Collection<String>): String = "May change: " + paths.joinToString(", ")
}
