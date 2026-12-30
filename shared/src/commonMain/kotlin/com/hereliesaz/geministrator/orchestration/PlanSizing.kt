package com.hereliesaz.geministrator.orchestration

import com.hereliesaz.geministrator.intro.TutorialRouter
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

/*
 * One creature or a swarm (docs/Orchestration_layer.md, Sizing the plan). The queen decides how many creatures a goal
 * needs and the keeper approves or overrides it on the plan approval card. Everything here is a pure function of the
 * goal text and the plan: it makes no model call. The rules are hers, in aive-queen (`plan.*`).
 */

/** What the keeper may ask for instead of the plan the queen proposed. */
@Serializable
enum class PlanSizeChoice {
    One,
    Swarm,
    ;

    val opposite: PlanSizeChoice get() = if (this == One) Swarm else One
}

/** The one-line reason a swarm needs more than one creature, in the order the queen prefers to give it. */
@Serializable
enum class SwarmReason { NeedsApproval, DifferentKinds, SideBySide, Separate }

/** How big a plan is, as the approval card says it. */
@Serializable
data class PlanSize(
    val creatures: Int,
    /** Why more than one; null for a single creature. */
    val reason: SwarmReason?,
    /** The plan has more creatures than the goal's length justifies (see [PlanSizing.bigForSmallGoal]). */
    val bigForSmallGoal: Boolean,
) {
    val single: Boolean get() = creatures <= 1
    val choice: PlanSizeChoice get() = if (single) PlanSizeChoice.One else PlanSizeChoice.Swarm
}

@Serializable
private data class PlanSizeAsk(val objective: String, val creatures: Int, val tutorial: Boolean)

@Serializable
private data class PlanMeasureAsk(val objective: String, val tutorial: Boolean, val steps: List<PlanShapeStep>)

object PlanSizing {
    fun goalWords(objective: String): Int = askQueenRules("plan.goalWords", objective)

    /**
     * True when [creatures] is more than a goal of this length justifies: a goal under twelve words and more than three
     * creatures. A goal to be taught the app is short and wide ("Teach me how to use the Aive"), so its length says nothing
     * about its size and it is never flagged.
     */
    fun bigForSmallGoal(objective: String, creatures: Int): Boolean =
        askQueenRules("plan.bigForSmallGoal", PlanSizeAsk(objective, creatures, TutorialRouter.isTutorialGoal(objective)))

    fun measure(objective: String, plan: OrchestrationPlan): PlanSize = askQueenRules(
        "plan.measure",
        PlanMeasureAsk(objective, TutorialRouter.isTutorialGoal(objective), plan.steps.planShape()),
    )

    /** Why the steps are more than one creature: an approval between them, different kinds of work, steps that can run together, else simply separate pieces of work. */
    fun reasonFor(steps: List<OrchestrationPlanStep>): SwarmReason = askQueenRules("plan.sizeReason", steps.planShape())

    /** The sentence added to the planner's packet when the keeper asks for [choice] instead of what the queen proposed. */
    fun overrideInstruction(choice: PlanSizeChoice): String = askQueenRules("plan.overrideInstruction", choice)

    /** The Story words for a size, e.g. "one creature" or "3 creatures". */
    fun words(creatures: Int): String = if (creatures == 1) "one creature" else "$creatures creatures"

    /** The one Story line for the queen's choice and, when the keeper changed it, the override. */
    fun storyLine(proposed: Int, overrideTo: PlanSizeChoice?, finalCreatures: Int, flagged: Boolean): String = buildString {
        append("Size: the queen proposed ").append(words(proposed))
        if (flagged) append(" and flagged it as a big plan for a small goal")
        if (overrideTo != null) {
            append("; you asked for ").append(if (overrideTo == PlanSizeChoice.One) "one creature" else "a swarm")
            append(" instead and the plan was made again with ").append(words(finalCreatures))
        }
    }
}

/**
 * The planner's size rule, added once to the instruction for a new plan. The marker phrase at its start is what the
 * test counts, so it must not be repeated in any other planner text.
 */
val SMALLEST_PLAN_INSTRUCTION: String by lazy {
    askQueenRules<List<String>, String>("plan.smallestPlanInstruction", emptyList())
}

/**
 * The keeper's request, made on the plan approval card, to see the other size. Set by the screen before it answers the
 * decision with "do not start"; the launch then plans once more with [PlanSizing.overrideInstruction].
 */
class PlanResize {
    var requested: Boolean = false
}
