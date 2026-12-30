package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import kotlinx.serialization.Serializable

/** The id prefix of a teaching run's workflow; the lesson-failed line is worded only for a run whose id starts with it. */
const val TEACHING_WORKFLOW_ID_PREFIX: String = "tutorial"

@Serializable
private data class TutorialFailureAsk(val swarm: LifecycleSwarm, val teachingPrefix: String)

/**
 * What the queen says in Messages when a step could not do its work and nothing else already says so (pure, from the run):
 * - an optional creature that failed for good and was set aside ([com.hereliesaz.geministrator.workflow.OPTIONAL_STEP_SKIPPED]): one line naming the step, leading to its creature;
 * - in a teaching run, the first lesson creature that failed or was escalated: one line naming the lesson and its tries, leading to its
 *   creature's Needs, where Retry and its Source are.
 * Each is one plain line with the existing place to fix it as its link; no text from the run is in the sentence (the name is a bounded slot).
 */
internal fun tutorialFailureNotes(definition: WorkflowDefinition, run: WorkflowRun): List<QueenNote> =
    askQueenRules<TutorialFailureAsk, List<LifecycleNote>>(
        "lifecycle.tutorialFailureNotes",
        TutorialFailureAsk(lifecycleSwarm(definition, run), TEACHING_WORKFLOW_ID_PREFIX),
    ).map { it.note() }
