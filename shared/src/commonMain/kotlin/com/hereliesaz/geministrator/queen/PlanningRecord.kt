package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.orchestration.PlanSuggestion
import com.hereliesaz.geministrator.workflow.improvement.ImprovementKind
import com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal
import com.hereliesaz.geministrator.workflow.improvement.ImprovementSource
import kotlinx.serialization.Serializable

/**
 * What planning did for one run: which creatures planned and reviewed, on which Source, in how many rounds, and what code checked.
 * Plain facts, no model text. It goes on the run's Story as one line ([storyLine]).
 */
@Serializable
data class PlanningRecord(
    val plannerRole: String,
    /** The Source that drafted the plan, when known (a catalog id); null when the app chose and did not say. */
    val plannerSource: String? = null,
    val reviewerRole: String,
    val reviewerSource: String? = null,
    /** Reviews made, counting a checklist-only one. */
    val rounds: Int = 0,
    /** Why the reviewer was not asked, when it was not: the checklist was then the whole review. */
    val skipped: GateReason? = null,
    /** The rules code can tick on the plan that was kept, and how many it met. */
    val checkedByRules: Int = 0,
    val metByRules: Int = 0,
    /** Ideas beyond the requirements held for the next run. */
    val suggestions: Int = 0,
    /** How many creatures the queen chose and any override by the keeper, as one Story sentence ([com.hereliesaz.geministrator.orchestration.PlanSizing.storyLine]); null in an older record. */
    val sizeLine: String? = null,
    /** How the plan was raised from the queen's and two planners' drafts ([com.hereliesaz.geministrator.orchestration.ParentedPlan.storyLine]); null when she drafted alone or in an older record. */
    val parentsLine: String? = null,
) {
    /** One plain line for the Story. */
    fun storyLine(): String = buildString {
        append("Planning: ").append(plannerRole).append(" drafted the plan on ").append(sourceName(plannerSource)).append("; ")
        if (skipped != null) {
            append(reviewerRole).append(" was not asked (").append(skippedWords(skipped)).append(")")
        } else {
            append(reviewerRole).append(" reviewed it on ").append(sourceName(reviewerSource))
            append(" in ").append(rounds).append(if (rounds == 1) " round" else " rounds")
        }
        append("; the rules met ").append(metByRules).append(" of ").append(checkedByRules)
        if (suggestions > 0) append("; ").append(suggestions).append(if (suggestions == 1) " idea" else " ideas").append(" kept for next time")
        if (sizeLine != null) append(". ").append(sizeLine)
        if (parentsLine != null) append(". ").append(parentsLine)
    }

    private fun sourceName(id: String?): String = id?.let { ProviderCatalog.entry(it)?.displayName ?: it } ?: "a Source the app chose"

    private fun skippedWords(reason: GateReason): String = when (reason) {
        GateReason.UnpricedUnderCap -> "its model has no known price and a dollar cap is set"
        GateReason.OverHourlyCap -> "the hourly cap leaves no room"
        GateReason.NoRoom -> "no room on the Source"
        GateReason.CallLimit -> "the call limit was reached"
        GateReason.UnpricedUsage -> "some use this hour has no known price"
    }
}

/** What planning leaves for the run once the keeper starts it: its record, and the ideas the reviewer had beyond the requirements. */
@Serializable
data class PlanningNotes(val record: PlanningRecord, val suggestions: List<PlanSuggestion> = emptyList())

@Serializable
private data class SkippedReviewerAsk(val reason: GateReason?, val linkedSources: Int)

/**
 * What is missing because the reviewer was not asked, with where to fix it (pure; no model). [linkedSources] is how many
 * Sources are linked: with no room and only one, a second Source is the fix. A reached call limit is not something to fix.
 */
fun missingForSkippedReviewer(reason: GateReason?, linkedSources: Int): Missing? =
    askQueenRules("planning.missingForSkippedReviewer", SkippedReviewerAsk(reason, linkedSources))

@Serializable
private data class SuggestionRowsAsk(
    val definitionId: String,
    val suggestions: List<PlanSuggestion>,
    val existingIds: List<String>,
    val objectiveOutside: Boolean,
)

/** What her rules word for one new row; the rest of it is the same for every row. */
@Serializable
private data class SuggestionRowView(
    val id: String,
    val target: String,
    val summary: String,
    val expectedEffect: String,
    val evidence: String,
)

/**
 * The ideas the reviewer had beyond the requirements, as rows for the improvement ledger (source QueenKept, kept for the NEXT
 * run). They are only records: nothing in a row changes the running plan or any role, and none is applied without the keeper.
 * The id comes from the swarm, the kind, the step and the words, so the same idea is written once. A goal that came from outside
 * keeps only ideas that lead somewhere (no free-text kind), and marks them outside.
 */
fun planSuggestionRows(
    runId: String,
    definitionId: String,
    suggestions: List<PlanSuggestion>,
    existing: List<ImprovementProposal>,
    now: Long,
    objectiveOutside: Boolean,
): List<ImprovementProposal> =
    askQueenRules<SuggestionRowsAsk, List<SuggestionRowView>>(
        "planning.suggestionRows",
        SuggestionRowsAsk(definitionId, suggestions, existing.map { it.id }, objectiveOutside),
    ).map { row ->
        ImprovementProposal(
            id = row.id,
            cycleRunId = runId,
            kind = ImprovementKind.Other,
            target = row.target,
            summary = row.summary,
            newText = "",
            expectedEffect = row.expectedEffect,
            undo = "",
            meta = false,
            createdAtEpochMillis = now,
            source = ImprovementSource.QueenKept,
            sourceRef = definitionId,
            evidence = row.evidence,
            outside = objectiveOutside,
        )
    }
