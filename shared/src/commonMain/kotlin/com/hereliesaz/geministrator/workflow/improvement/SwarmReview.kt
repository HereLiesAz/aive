package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

/*
 * The queen's review of an ended swarm, and the mark each creature takes from it (the owner, 2026-12-30): a swarm that
 * performed poorly is scored harshly, with smaller penalties for the creatures that did well in it; no two creatures of a
 * reviewed swarm get the same mark; and a swarm that ends, finished or stopped, without her completing its review costs every
 * creature 10. A queen with no model reviews by rules instead. She gives an order, never numbers, so two marks cannot be equal. The keeper's verdict is a score of its own,
 * added beside hers: it never replaces her judgment or changes her marks, and she is told it as something she did not know
 * (the owner, 2026-12-30). Closing the app is no ending: an unfinished swarm is paused, and a review cut off, or one no host
 * was there to ask her for, is taken up at the next opening with nothing marked until then. The penalty is written only once
 * she was asked and could not complete it. A swarm that is taken up again and ends differently owes a new review.
 *
 * A guest scorer, off until the person turns it on, is an agent asked to score the ended swarm in the same shape: good or poor
 * and an order. Its marks are kept apart and added to nothing; its only score is the verdict the keeper may give its scoring,
 * and one that cannot be asked costs nobody anything.
 *
 * The marks, the order's rules, what she is asked and how her answer is read are in Rust (`rust/crates/aive-queen`, `review`).
 * The app keeps the record, scrubs keys out of the swarm's words and out of hers, and asks her.
 */

/** One creature's place in a review, with the queen's line on its work. */
@Serializable
data class ReviewedCreature(val roleId: String, val why: String)

/** A swarm's review. [order] is best first, and empty where she could not complete it. */
@Serializable
data class SwarmReview(
    val runId: String,
    /** When the swarm ended; reviews are read in this order, whenever they were written. */
    val atEpochMillis: Long,
    /** The swarm as it ended ([endedSignature]); a review of another ending does not count. */
    val ended: String = "",
    /** Every creature the swarm had; each is owed a place. */
    val creatures: List<String>,
    val order: List<ReviewedCreature> = emptyList(),
    /** Her own judgment of the result. */
    val poor: Boolean = false,
    /** What the swarm was for, so the review can be read back later. */
    val objective: String = "",
)

/** A creature's mark for one swarm; [why] is null while the swarm is unreviewed. */
data class CreatureMark(val points: Int, val why: String?)

/** A guest scorer's scoring of one swarm; [marks] are best first, and [approved] is the keeper's verdict on it, if any. */
data class GuestScoring(val poor: Boolean, val marks: Map<RoleDefinitionId, CreatureMark>, val approved: Boolean?)

/** The keeper's verdict on a guest scorer's scoring of one ending of a swarm. */
@Serializable
data class GuestVerdict(val runId: String, val ended: String, val approved: Boolean, val atEpochMillis: Long)

/** What every swarm's verdict and review come to now, the two kept apart. */
data class SwarmMarks(
    /** The swarms the keeper's latest verdict calls poor. */
    val keeperPoor: Set<String> = emptySet(),
    /** The swarms her own review calls poor. */
    val queenPoor: Set<String> = emptySet(),
    /** Each reviewed or owed swarm's marks, by run id, oldest first. */
    val marks: Map<String, Map<RoleDefinitionId, CreatureMark>> = emptyMap(),
    /** What each creature's steps have scored as they happened; nobody's judgment, and added to none of the marks. */
    val automatic: Map<RoleDefinitionId, Int> = emptyMap(),
    /** The guest scorer's scorings, by run id, oldest first; added to none of the above. */
    val guest: Map<String, GuestScoring> = emptyMap(),
) {
    fun pointsOf(runId: String): Map<RoleDefinitionId, Int> = marks[runId].orEmpty().mapValues { it.value.points }
}

/** A step of an ended run as the review's rules read it; [text] and [blocking] go only where she is shown them. */
@Serializable
private data class ReviewTask(
    val taskId: String,
    val roleId: String?,
    val status: String,
    val attempt: Int,
    val text: String? = null,
    val blocking: String? = null,
)

private fun WorkflowRun.reviewTasks(): List<ReviewTask> =
    taskRuns.values.map { ReviewTask(it.taskDefinitionId.value, it.assignedRoleId?.value, it.status.name, it.attempt) }

/** How each of [runs] ended: each step's attempt and status. It changes when the swarm is taken up again. */
internal fun endedSignatures(runs: List<WorkflowRun>): List<String> =
    askQueenRules("review.endedSignatures", runs.map { it.reviewTasks() })

/** How [run] ended ([endedSignatures]). */
internal fun endedSignature(run: WorkflowRun): String = endedSignatures(listOf(run)).single()

@Serializable
private data class ReviewEndedRun(
    val id: String,
    val updatedAtEpochMillis: Long,
    val objective: String,
    val tasks: List<ReviewTask>,
)

private fun WorkflowRun.reviewEnded(): ReviewEndedRun = ReviewEndedRun(id.value, updatedAtEpochMillis, objective, reviewTasks())

/** The review [run] owes, as it is kept when she cannot complete it. */
internal fun owedReview(run: WorkflowRun): SwarmReview = askQueenRules("review.owed", run.reviewEnded())

@Serializable
private data class ReviewByRules(val run: ReviewEndedRun, val status: String)

/** The review a queen with no model gives [run]: every creature placed by what its steps came to. */
internal fun reviewByRules(run: WorkflowRun): SwarmReview {
    return askQueenRules("review.byRules", ReviewByRules(run.reviewEnded(), run.status.name))
}

/** What decides whether a run owes a review. */
@Serializable
private data class ReviewOwing(val reviewOwed: Boolean, val status: String, val hasDefinition: Boolean)

private fun WorkflowRun.reviewOwing(): ReviewOwing = ReviewOwing(reviewOwed, status.name, definitionSnapshot != null)

/** Those of [runs] that have ended and owe a review. */
internal fun owingReview(runs: List<WorkflowRun>): List<WorkflowRun> =
    askQueenRules<List<ReviewOwing>, List<Int>>("review.owing", runs.map { it.reviewOwing() }).map { runs[it] }

@Serializable
private data class ReviewKept(val runId: String, val ended: String)

@Serializable
private data class ReviewDueAsk(val owing: ReviewOwing, val run: ReviewEndedRun, val kept: List<ReviewKept>)

/**
 * The review to ask her for now, as it is kept when she cannot complete it: null where [run] owes none, had no creature, or
 * [kept] holds a review of this ending.
 */
internal fun dueReview(run: WorkflowRun, kept: List<SwarmReview>): SwarmReview? = askQueenRules(
    "review.due",
    ReviewDueAsk(run.reviewOwing(), run.reviewEnded(), kept.map { ReviewKept(it.runId, it.ended) }),
)

/** A stored run and the runs it continues. */
@Serializable
private data class ReviewLineage(val id: String, val parents: List<String>)

@Serializable
private data class ReviewNestedAsk(val runId: String, val prefix: String, val stored: List<ReviewLineage>)

/** The swarms [run] ran inside itself, however deep, among [stored]; [prefix] begins the id of a run made inside another. */
internal fun nestedSwarms(run: WorkflowRun, stored: List<WorkflowRun>, prefix: String): List<WorkflowRun> =
    askQueenRules<ReviewNestedAsk, List<Int>>(
        "review.nested",
        ReviewNestedAsk(
            run.id.value,
            prefix,
            stored.map { child -> ReviewLineage(child.id.value, child.parentWorkflowRunIds.map { it.value }) },
        ),
    ).map { stored[it] }

@Serializable
private data class ReviewVerdictLine(val runId: String, val approved: Boolean, val atEpochMillis: Long)

@Serializable
private data class ReviewLedger(
    val reviews: List<SwarmReview>,
    val verdicts: List<ReviewVerdictLine>,
    val doubted: List<Doubt> = emptyList(),
    val places: List<SwarmPlaces> = emptyList(),
    val guestReviews: List<SwarmReview> = emptyList(),
    val guestVerdicts: List<GuestVerdict> = emptyList(),
)

/** The places of one swarm, for saying which to look at first when it fell short. */
@Serializable
internal data class SwarmPlaces(val runId: String, val places: List<PlaceLines>)

private fun QueenScoreState.verdictLines(): List<ReviewVerdictLine> =
    scores.mapNotNull { line -> line.approved?.let { ReviewVerdictLine(line.runId, it, line.atEpochMillis) } }

private fun QueenScoreState.reviewLedger(
    doubted: Map<String, String> = emptyMap(), places: List<SwarmPlaces> = emptyList(),
): ReviewLedger = ReviewLedger(
    reviews, verdictLines(), doubted.map { Doubt(it.key, it.value) }, places, guestReviews, guestVerdicts,
)

/** A swarm in doubt, and why: "check" (a swarm continuing it failed one) or "reverted" (what it committed was taken back). */
@Serializable
private data class Doubt(val runId: String, val why: String)

/** A later swarm continuing [parents], whose test or CI step failed at [atEpochMillis]. */
@Serializable
internal data class LaterFailure(val parents: List<String>, val atEpochMillis: Long)

@Serializable
private data class ReviewDoubtsAsk(
    val later: List<LaterFailure>,
    val verdicts: List<ReviewVerdictLine>,
    val commits: List<FileCommit>,
    val seen: List<FileSeen>,
)

/**
 * The swarms [later] failures and the files in [files] give reason to doubt, each with why: marked only, and settled by a
 * verdict the keeper gives afterwards.
 */
internal fun swarmsInDoubt(later: List<LaterFailure>, state: QueenScoreState, files: FileRecords = FileRecords()): Map<String, String> =
    askQueenRules<ReviewDoubtsAsk, List<Doubt>>(
        "review.doubted", ReviewDoubtsAsk(later, state.verdictLines(), files.commits, files.seen),
    ).associate { it.runId to it.why }

@Serializable
private data class ReviewStepScore(val workerRef: String, val points: Int)

@Serializable
private data class ReviewAutomatic(val roleId: String, val points: Int)

private fun QueenScoreState.automaticScores(): Map<RoleDefinitionId, Int> = askQueenRules<List<ReviewStepScore>, List<ReviewAutomatic>>(
    "review.automatic",
    scores.filter { it.area == ScoreArea.WorkerChoice }
        .mapNotNull { line -> line.workerRef?.let { ReviewStepScore(it, line.points) } },
).associate { RoleDefinitionId(it.roleId) to it.points }

@Serializable
private data class ReviewMark(val roleId: String, val points: Int, val why: String?)

@Serializable
private data class ReviewSwarmMarked(val runId: String, val marks: List<ReviewMark>)

@Serializable
private data class ReviewGuestMarked(val runId: String, val poor: Boolean, val marks: List<ReviewMark>, val approved: Boolean?)

@Serializable
private data class ReviewMarks(
    val keeperPoor: List<String>,
    val queenPoor: List<String>,
    val swarms: List<ReviewSwarmMarked>,
    val guest: List<ReviewGuestMarked>,
)

private fun List<ReviewMark>.byRole(): Map<RoleDefinitionId, CreatureMark> =
    associate { RoleDefinitionId(it.roleId) to CreatureMark(it.points, it.why) }

internal fun QueenScoreState.swarmMarks(): SwarmMarks {
    val read = askQueenRules<ReviewLedger, ReviewMarks>("review.marks", reviewLedger())
    return SwarmMarks(
        keeperPoor = read.keeperPoor.toSet(),
        queenPoor = read.queenPoor.toSet(),
        marks = read.swarms.associate { swarm -> swarm.runId to swarm.marks.byRole() },
        automatic = automaticScores(),
        guest = read.guest.associate { it.runId to GuestScoring(it.poor, it.marks.byRole(), it.approved) },
    )
}

/**
 * Her earlier reviews as her planning packet carries them, oldest news first: what she gave, and after it, apart from it, what
 * the keeper judged. A verdict on an older swarm brings that swarm back to her.
 */
internal fun reviewsForPlanning(
    state: QueenScoreState, doubted: Map<String, String> = emptyMap(), places: List<SwarmPlaces> = emptyList(),
): List<String> = askQueenRules("review.forPlanning", state.reviewLedger(doubted, places))

/**
 * The creatures a swarm owes a review: every role that had a step. Never the queen, and never the Antagonist, which is not a
 * creature (the owner, 2026-12-30), even where it took a step over.
 */
internal fun reviewCreatures(run: WorkflowRun): List<String> = askQueenRules("review.creatures", run.reviewTasks())

@Serializable
private data class ReviewRole(val id: String, val name: String)

@Serializable
private data class ReviewAsked(
    val objective: String,
    val status: String,
    val findings: String?,
    val tasks: List<ReviewTask>,
    val roles: List<ReviewRole>,
    val creatures: List<String>,
)

/** The questions to put to her, in turn, until one is answered with a full order, and how long each answer may take. */
@Serializable
internal data class SwarmReviewAsks(val prompts: List<String>, val timeoutMillis: Long)

/** What she is asked about [run]. The swarm's own words in it are data, with keys scrubbed out here. */
internal fun swarmReviewAsks(run: WorkflowRun, roles: List<RoleDefinition>, creatures: List<String>): SwarmReviewAsks =
    askQueenRules("review.asks", reviewAsked(run, roles, creatures))

/** What a guest scorer is asked about [run]: the swarm as she is shown it, and neither her review nor the keeper's verdict. */
internal fun guestScoringAsks(run: WorkflowRun, roles: List<RoleDefinition>, creatures: List<String>): SwarmReviewAsks =
    askQueenRules("review.guestAsks", reviewAsked(run, roles, creatures))

@Serializable
private data class ReviewGuestJudge(
    val reviews: List<SwarmReview>,
    val verdicts: List<GuestVerdict>,
    val runId: String,
    val approved: Boolean,
    val atEpochMillis: Long,
)

/** The keeper's verdict on the guest's latest scoring of [runId], to keep; null where there is none or it already stands. */
internal fun guestVerdictFor(state: QueenScoreState, runId: String, approved: Boolean, atEpochMillis: Long): GuestVerdict? =
    askQueenRules<ReviewGuestJudge, GuestVerdict?>(
        "review.guestVerdict",
        ReviewGuestJudge(state.guestReviews, state.guestVerdicts, runId, approved, atEpochMillis),
    )

private fun reviewAsked(run: WorkflowRun, roles: List<RoleDefinition>, creatures: List<String>): ReviewAsked =
    ReviewAsked(
        objective = scrubbed(run.objective),
        status = run.status.name,
        findings = run.antagonistReviews.lastOrNull()?.findings?.let(::scrubbed),
        tasks = run.taskRuns.values.map { task ->
            ReviewTask(
                taskId = task.taskDefinitionId.value,
                roleId = task.assignedRoleId?.value,
                status = task.status.name,
                attempt = task.attempt,
                text = task.artifacts.firstNotNullOfOrNull { it.textContent }?.let(::scrubbed),
                blocking = task.blockingReason?.message?.let(::scrubbed),
            )
        },
        roles = roles.filter { it.id.value in creatures }.map { ReviewRole(it.id.value, scrubbed(it.name)) },
        creatures = creatures,
    )

/** The first question of [swarmReviewAsks]. */
internal fun swarmReviewPrompt(run: WorkflowRun, roles: List<RoleDefinition>, creatures: List<String>): String =
    swarmReviewAsks(run, roles, creatures).prompts.first()

private fun scrubbed(text: String): String = ControlRedaction.scrub(text)

/** How much of her line on a creature's work is kept. */
private const val REVIEW_WHY_MAX = 200

@Serializable
private data class ReviewReplyAsk(val reply: String, val creatures: List<String>)

@Serializable
private data class ReviewReply(val poor: Boolean, val order: List<ReviewedCreature>)

/** Her completed review out of [reply]: whether poor, and the order. Null unless every creature has exactly one place. */
internal fun parseSwarmReview(reply: String, creatures: List<String>): Pair<Boolean, List<ReviewedCreature>>? =
    askQueenRules<ReviewReplyAsk, ReviewReply?>("review.parse", ReviewReplyAsk(reply, creatures))?.let { given ->
        given.poor to given.order.map {
            it.copy(why = scrubbed(it.why).replace('\n', ' ').replace('\r', ' ').take(REVIEW_WHY_MAX))
        }
    }
