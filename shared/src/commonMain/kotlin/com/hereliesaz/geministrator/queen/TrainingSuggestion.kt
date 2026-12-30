package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.keeperName
import com.hereliesaz.geministrator.domain.RoleDefinition
import kotlinx.serialization.Serializable

/** One finished use of a role in a run: [domain] is the project the run belonged to (the one place the app already groups work by). */
data class RoleUse(val roleId: String, val runId: String, val domain: String)

/**
 * A generic role has been used at least this many times, over at least [TRAIN_SUGGEST_MIN_RUNS] runs, in one domain.
 *
 * Why these numbers: the offer is a courtesy about a habit, so it must be reachable by someone who has just started using the app.
 * Two runs show a repeat (one run can use a role several times and prove nothing), and three finished steps is enough that the
 * keeper has seen the role do the same kind of work more than once. Five uses over three runs (the earlier thresholds) took a
 * reinstalled app most of a week of use to reach, so the offer was never seen. The keeper still approves any adoption.
 */
const val TRAIN_SUGGEST_MIN_USES: Int = 3
const val TRAIN_SUGGEST_MIN_RUNS: Int = 2

/**
 * The roles she could suggest training a specialist for, from [uses] alone: no model. A role qualifies when it is a generic
 * enabled role (no parents, not hatched from a run, not a transient draft) that has no specialist yet, and one domain holds at
 * least [TRAIN_SUGGEST_MIN_USES] uses over [TRAIN_SUGGEST_MIN_RUNS] runs. Most used first. It only leads to the swarm library's
 * entry for the role (see [QueenLink.Library]), where the existing "Train a specialist" control is; adoption is still gated behind the
 * keeper's approval.
 */
internal fun trainingCandidates(uses: List<RoleUse>, roles: Collection<RoleDefinition>): List<QueenCandidate> {
    if (uses.isEmpty()) return emptyList()
    val ask = TrainingSuggestionAsk(
        uses = uses.map { TrainingUseWire(it.roleId, it.runId, it.domain) },
        roles = roles.map { role ->
            TrainingRoleWire(role.id.value, role.enabled, role.parents.map { it.value }, role.hatchedFromRunId != null, role.keeperName())
        },
        minUses = TRAIN_SUGGEST_MIN_USES,
        minRuns = TRAIN_SUGGEST_MIN_RUNS,
        draftSuffix = TRAINING_DRAFT_SUFFIX,
    )
    return askQueenRules<TrainingSuggestionAsk, List<TrainingCandidateWire>>("training.candidates", ask).map {
        QueenCandidate(QueenAction.TrainSpecialist, it.roleId, QueenVoice.SuggestTrainSpecialist, it.args, outside = false)
    }
}

@Serializable
private data class TrainingUseWire(val roleId: String, val runId: String, val domain: String)

@Serializable
private data class TrainingRoleWire(val id: String, val enabled: Boolean, val parents: List<String>, val hatched: Boolean, val keeperName: String)

@Serializable
private data class TrainingSuggestionAsk(
    val uses: List<TrainingUseWire>,
    val roles: List<TrainingRoleWire>,
    val minUses: Int,
    val minRuns: Int,
    val draftSuffix: String,
)

@Serializable
private data class TrainingCandidateWire(val roleId: String, val args: List<String>)
