package com.hereliesaz.geministrator.orchestration

import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A plan with three parents (docs/Orchestration_layer.md, Plan parents). The queen drafts the plan and two other planners,
 * each with a lens of its own and a Source other than hers where one is linked, draft it too. The queen then writes the
 * child from the three drafts, tagging every step with the parents it came from. Code checks the child like any plan, and if
 * it fails, the most unusual draft that passes is kept instead. The result goes to the plan reviewer as before: the parents
 * only raise the plan, they never approve it.
 *
 * The choice between drafts follows "The Alien Space of Science" (arXiv:2603.01092): a plan has to cohere (it passes every
 * rule code can tick) and, of those that do, the one least like the others is preferred, because a planner that samples
 * the usual shape every time keeps writing the usual plan. Nothing here is random.
 */
const val QUEEN_ORIGIN = "queen"

/** What each of the two planners is asked to be, besides a planner. */
enum class PlannerLens(val origin: String) {
    Fewest("planner-fewest"),
    Unusual("planner-unusual"),
    ;

    /** Her words for it, added to the planner's instruction. */
    val instruction: String get() = planLensInstructions[ordinal]
}

/** In the order of [PlannerLens]. */
private val planLensInstructions: List<String> by lazy {
    askQueenRules<List<String>, List<String>>("plan.lensInstructions", emptyList())
}

/** One parent's plan and who drafted it. */
data class PlanDraft(val origin: String, val plan: OrchestrationPlan)

/**
 * The plan that goes to review, with its parents. [draftsMade] is how many drafts there were (1 means the queen alone),
 * [calls] the planning calls made to raise it, and [merged] whether the queen's merge was kept.
 */
data class ParentedPlan(
    val plan: OrchestrationPlan,
    val drafts: List<PlanDraft>,
    val calls: Int,
    val merged: Boolean,
    val keptOrigin: String? = null,
) {
    /** One plain line for the Story; null when the queen drafted alone. */
    fun storyLine(): String? {
        if (drafts.size < 2) return null
        val names = drafts.joinToString(", ") { it.origin }
        return if (merged) {
            val from = drafts.joinToString(", ") { draft -> "${draft.origin} ${plan.steps.count { draft.origin in it.parents }}" }
            "Parents: ${drafts.size} drafts ($names) were merged into this plan; steps from each: $from"
        } else {
            "Parents: ${drafts.size} drafts ($names) were made; the merge did not pass the rules, so the ${keptOrigin ?: QUEEN_ORIGIN} draft was kept"
        }
    }
}

private val parentsJson = Json { encodeDefaults = false }

@Serializable
private data class PlanDraftText(val origin: String, val plan: String)

@Serializable
private data class PlanParentsAsk(val origins: List<String>, val parents: List<List<String>>)

@Serializable
private data class PlanJudgedDraft(val steps: List<PlanShapeStep>, val unmet: Int)

@Serializable
private data class PlanChooseAsk(val childUnmet: Int?, val drafts: List<PlanJudgedDraft>)

@Serializable
private data class PlanPairOfShapes(val a: List<PlanShapeStep>, val b: List<PlanShapeStep>)

/** [plan] with each step's parents held to the names of [drafts]. */
private fun keepNamedParents(plan: OrchestrationPlan, drafts: List<PlanDraft>): OrchestrationPlan {
    val kept = askQueenRules<PlanParentsAsk, List<List<String>>>(
        "plan.keptParents",
        PlanParentsAsk(drafts.map { it.origin }, plan.steps.map { it.parents }),
    )
    return plan.copy(steps = plan.steps.mapIndexed { i, step -> step.copy(parents = kept[i]) })
}

/**
 * The plan to review, raised from the queen's [queenDraft] and the drafts of her companions ([OrchestrationAgentRuntime.planners]).
 * [unmet] counts the rules code finds unmet in a plan; a plan with none passes. A companion that fails is no parent; a merge that
 * fails or does not pass leaves the most unusual draft that does. With no companions this is [queenDraft] unchanged.
 */
suspend fun planFromParents(
    packet: OrchestrationPacket,
    queen: OrchestrationAgentRuntime,
    queenDraft: OrchestrationPlan,
    unmet: (OrchestrationPlan) -> Int,
): ParentedPlan {
    val companions = queen.planners
    val queenOnly = ParentedPlan(queenDraft, listOf(PlanDraft(QUEEN_ORIGIN, queenDraft)), calls = 1, merged = false, keptOrigin = QUEEN_ORIGIN)
    if (companions.isEmpty()) return queenOnly
    val asked = PlannerLens.entries.zip(companions)
    val others = coroutineScope {
        asked.map { (lens, runtime) ->
            async {
                try {
                    PlanDraft(lens.origin, runtime.plan(packet.copy(instruction = packet.instruction + " " + lens.instruction)))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
        }.awaitAll().filterNotNull()
    }
    var calls = 1 + asked.size
    if (others.isEmpty()) return queenOnly.copy(calls = calls)
    val drafts = listOf(PlanDraft(QUEEN_ORIGIN, queenDraft)) + others

    val child = try {
        calls += 1
        keepNamedParents(queen.plan(packet.copy(instruction = packet.instruction + mergeInstruction(drafts))), drafts)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    // Null is the queen's merge: it passes every rule. Else the most unusual draft that does, or the one that fails least.
    val choice = askQueenRules<PlanChooseAsk, Int?>(
        "plan.chooseParent",
        PlanChooseAsk(child?.let(unmet), drafts.map { PlanJudgedDraft(it.plan.steps.planShape(), unmet(it.plan)) }),
    )
    if (choice == null) return ParentedPlan(checkNotNull(child), drafts, calls, merged = true)
    val kept = drafts[choice]
    return ParentedPlan(kept.plan, drafts, calls, merged = false, keptOrigin = kept.origin)
}

/** What the queen is told when she writes the child: the drafts, and that each step must say which of them it comes from. */
internal fun mergeInstruction(drafts: List<PlanDraft>): String = askQueenRules(
    "plan.mergeInstruction",
    drafts.map { PlanDraftText(it.origin, parentsJson.encodeToString(OrchestrationPlan.serializer(), it.plan)) },
)

/** How unlike two plans are: 0 for the same shape, 1 for nothing in common. */
internal fun distance(a: OrchestrationPlan, b: OrchestrationPlan): Double =
    askQueenRules("plan.distance", PlanPairOfShapes(a.steps.planShape(), b.steps.planShape()))
