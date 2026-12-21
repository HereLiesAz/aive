package com.hereliesaz.geministrator.memory.procedural

/**
 * How a model writes a decision about a habit in its own output (docs/architecture/HABITS_AS_MEMORY.md,
 * section 4 and 5): one line per decision, in the same spirit as the `VERDICT:` line a gate states.
 *
 * ~~~text
 * HABIT-DECISION: github-action:ci.yml | stands | The same inputs failed because the runner image changed.
 * HABIT-DECISION: github-action:ci.yml | supersedes | It now needs the integration job first.
 * HABIT-DECISION: github-action:ci.yml | overrides | It deploys to the wrong stage. | Use the v2 job. | github-action:ci-v2.yml
 * ~~~
 *
 * The native core reads the lines ([parseHabitDecisionsNatively]): text and nothing else. It does not decide whether a decision is
 * recorded; that is [com.hereliesaz.geministrator.workflow.HabitDecisionObserver]'s rule (never after untrusted content),
 * and the receipt's own bounds. A line that does not parse is ignored, not guessed at.
 */
object HabitDecisions {
    data class Decision(
        val operation: String,
        val outcome: ProcedureDeliberationOutcome,
        val text: String,
        val alternative: String?,
        val alternativeOperation: String?,
    )

    /** The instruction a task's objective may carry so its agent states a decision in a form this reads. */
    const val INSTRUCTION: String =
        "To record a decision about a habit, write one line: `HABIT-DECISION: <operation> | stands|supersedes|overrides | <your reason>`; " +
            "for overrides add ` | <what to do instead>` and, if it is a named operation, ` | <that operation>`."
}
