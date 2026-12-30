package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.HallMonitorPauseReviewState
import com.hereliesaz.geministrator.decodeHallMonitorReportPayload
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.HallMonitorReport
import com.hereliesaz.geministrator.domain.HallMonitorRole
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.pauseInboxKey
import kotlinx.serialization.Serializable

/** Where the Nanny's report has got, read from the run alone. */
enum class NannyPhase { None, Checking, AwaitingReview, SentBack, Rejected, Frozen }

internal fun hasNanny(definition: WorkflowDefinition, run: WorkflowRun): Boolean =
    askQueenRules("nanny.hasNanny", nannyScene(definition, run))

@Serializable
private data class NannyArtifactAt(val taskId: String, val index: Int)

/** The Nanny's newest completed report. */
internal fun latestReport(run: WorkflowRun): ArtifactRef? {
    val at = askQueenRules<NannyRun, NannyArtifactAt?>("nanny.latestReport", run.nannyRun()) ?: return null
    return run.taskRuns[TaskDefinitionId(at.taskId)]?.artifacts?.getOrNull(at.index)
}

/** The phase of the Nanny's work in [run]; [NannyPhase.None] when the swarm has no Nanny. */
fun nannyPhase(definition: WorkflowDefinition, run: WorkflowRun): NannyPhase =
    NannyPhase.valueOf(askQueenRules<NannyScene, String>("nanny.phase", nannyScene(definition, run)))

private fun decodedReport(run: WorkflowRun, review: HallMonitorPauseReviewState?): HallMonitorReport? {
    val pause = run.globalPause ?: return null
    val text = review?.reportText?.takeIf { it.isNotBlank() }
        ?: run.taskRuns.values.flatMap { it.artifacts }.firstOrNull { it.id == pause.reportArtifactId }?.textContent
        ?: return null
    return runCatching { decodeHallMonitorReportPayload(text) }.getOrNull()
}

@Serializable
private data class NannyTrial(val id: String, val status: String?, val workflowRunId: String, val title: String)

@Serializable
private data class NannyReviews(
    val orchestratorStatus: String,
    val orchestratorReviewText: String?,
    val userStatus: String,
    val trials: List<NannyTrial>,
)

@Serializable
private data class NannyRelayAsk(
    val steps: List<NannyStep>,
    val run: NannyRun,
    val row: String?,
    val pauseReportArtifactId: String?,
    val observations: List<String>?,
    val review: NannyReviews?,
)

@Serializable
private data class NannyQuote(val label: String, val text: String)

@Serializable
private data class NannyNote(
    val id: String,
    val voice: String,
    val args: List<String>,
    val story: Boolean,
    val runId: String?,
    val quotes: List<NannyQuote>,
    val attachedTo: String?,
)

/**
 * The queen relaying the Nanny, in her own voice. Silent without a Nanny step. Before a freeze the
 * notes are rows of their own; while frozen they are sentences on the freeze row, since the freeze
 * is the only row. Finding and review text is quoted on its own line and never put in a sentence.
 */
fun nannyRelay(definition: WorkflowDefinition, run: WorkflowRun, review: HallMonitorPauseReviewState? = null): List<QueenNote> {
    val pause = run.globalPause
    val asked = NannyRelayAsk(
        steps = definition.nannySteps(),
        run = run.nannyRun(),
        row = pause?.let { pauseInboxKey(run, it) },
        pauseReportArtifactId = pause?.reportArtifactId?.value,
        observations = decodedReport(run, review)?.findings?.map { it.observation },
        review = review?.let { state ->
            NannyReviews(
                orchestratorStatus = state.orchestratorStatus.name,
                orchestratorReviewText = state.orchestratorReviewText,
                userStatus = state.userStatus.name,
                trials = state.solutionTrials.map { NannyTrial(it.id, it.status?.name, it.workflowRunId.value, it.solutionTitle) },
            )
        },
    )
    return askQueenRules<NannyRelayAsk, List<NannyNote>>("nanny.relay", asked).map { note ->
        QueenNote(
            id = note.id,
            voice = QueenVoice.valueOf(note.voice),
            args = note.args,
            link = when {
                note.runId != null -> QueenLink.Run(note.runId)
                note.story -> QueenLink.Story
                else -> null
            },
            quotes = note.quotes.map { QueenQuote(QueenQuoteLabel.valueOf(it.label), it.text) },
            attachedTo = note.attachedTo,
        )
    }
}

/** A disagreement between the Nanny and the Antagonist, read from the run alone: [key] is stable for one report. */
class NannyDisputeCase(val key: String, val dispute: Dispute, val parties: List<Disputant>)

@Serializable
private data class NannyChoice(val id: String, val summary: String, val safe: Boolean)

@Serializable
private data class NannyFact(val id: String, val text: String)

@Serializable
private data class NannyCase(val key: String, val question: String, val options: List<NannyChoice>, val facts: List<NannyFact>)

/**
 * The Antagonist has rejected the Nanny's report: two creatures disagree about whether it stands. Null in every other phase
 * (a revise request is the normal back and forth between them, not a dispute). Options and facts are fixed words, never
 * the report's own text; only setting the report aside or asking for a revision keeps every gate.
 */
fun nannyDispute(definition: WorkflowDefinition, run: WorkflowRun): NannyDisputeCase? {
    val case = askQueenRules<NannyScene, NannyCase?>("nanny.dispute", nannyScene(definition, run)) ?: return null
    return NannyDisputeCase(
        key = case.key,
        dispute = Dispute(
            question = case.question,
            options = case.options.map { DisputeOption(it.id, it.summary, safe = it.safe) },
            facts = case.facts.associate { it.id to it.text },
        ),
        parties = listOf(
            Disputant(HallMonitorRole.id.value, HallMonitorRole.definition.name),
            Disputant(BuiltInRoles.Antagonist.id.value, BuiltInRoles.Antagonist.name),
        ),
    )
}
