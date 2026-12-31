package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.domain.HallMonitorAction
import com.hereliesaz.geministrator.domain.HallMonitorScope
import com.hereliesaz.geministrator.queen.QueenLink
import com.hereliesaz.geministrator.queen.QueenNote
import com.hereliesaz.geministrator.queen.QueenQuoteLabel
import com.hereliesaz.geministrator.queen.QueenRelay
import com.hereliesaz.geministrator.queen.QueenVoice
import com.hereliesaz.geministrator.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The string for one of the queen's voices. Exhaustive: a new voice does not compile until it has words. */
private fun voiceResource(voice: QueenVoice): StringResource = when (voice) {
        QueenVoice.StatusWorking -> Res.string.queen_say_status_working
        QueenVoice.StatusWorkingClear -> Res.string.queen_say_status_working_clear
        QueenVoice.StatusIdle -> Res.string.queen_say_status_idle
        QueenVoice.StatusIdleClear -> Res.string.queen_say_status_idle_clear
        QueenVoice.NannyChecking -> Res.string.queen_say_nanny_checking
        QueenVoice.FinishedAll -> Res.string.queen_say_finished_all
        QueenVoice.FinishedAllCost -> Res.string.queen_say_finished_all_cost
        QueenVoice.FinishedFailed -> Res.string.queen_say_finished_failed
        QueenVoice.FinishedFailedNoStep -> Res.string.queen_say_finished_failed_no_step
        QueenVoice.FinishedStopped -> Res.string.queen_say_finished_stopped
        QueenVoice.WaitsOne -> Res.string.queen_say_waits_one
        QueenVoice.WaitsMany -> Res.string.queen_say_waits_many
        QueenVoice.WaitEscalation -> Res.string.queen_say_wait_escalation
        QueenVoice.WaitBudget -> Res.string.queen_say_wait_budget
        QueenVoice.WatchRepeatedFailure -> Res.string.queen_say_watch_repeated_failure
        QueenVoice.WatchBudget -> Res.string.queen_say_watch_budget
        QueenVoice.WatchFailedOver -> Res.string.queen_say_watch_failed_over
        QueenVoice.WatchSlow -> Res.string.queen_say_watch_slow
        QueenVoice.WatchTimedOut -> Res.string.queen_say_watch_timed_out
        QueenVoice.AllowanceStopRun -> Res.string.queen_say_allowance_stop_run
        QueenVoice.AllowanceStopHour -> Res.string.queen_say_allowance_stop_hour
        QueenVoice.AllowanceStopUnpriced -> Res.string.queen_say_allowance_stop_unpriced
        QueenVoice.NannyReport -> Res.string.queen_say_nanny_report
        QueenVoice.NannyRevise -> Res.string.queen_say_nanny_revise
        QueenVoice.NannyRejected -> Res.string.queen_say_nanny_rejected
        QueenVoice.NannyFroze -> Res.string.queen_say_nanny_froze
        QueenVoice.NannyMoreFindings -> Res.string.queen_say_nanny_more_findings
        QueenVoice.QueenReading -> Res.string.queen_say_queen_reading
        QueenVoice.QueenApproves -> Res.string.queen_say_queen_approves
        QueenVoice.QueenRejects -> Res.string.queen_say_queen_rejects
        QueenVoice.QueenCouldNotRead -> Res.string.queen_say_queen_could_not_read
        QueenVoice.NannyYouDecide -> Res.string.queen_say_nanny_you_decide
        QueenVoice.AntagonistAsks -> Res.string.queen_say_antagonist_asks
        QueenVoice.RevisionNeedsKeeper -> Res.string.queen_say_revision_needs_keeper
        QueenVoice.DisputePersuaded -> Res.string.queen_say_dispute_persuaded
        QueenVoice.DisputeQueenSpoke -> Res.string.queen_say_dispute_queen_spoke
        QueenVoice.AnchorsAdvisory -> Res.string.queen_say_anchors_advisory
        QueenVoice.UpdatePlay -> Res.string.queen_say_update_play
        QueenVoice.UpdateGithub -> Res.string.queen_say_update_github
        QueenVoice.UpdateBlockedByPlay -> Res.string.queen_say_update_blocked_by_play
        QueenVoice.UpdateCheckFailed -> Res.string.queen_say_update_check_failed
        QueenVoice.UpdateDesktop -> Res.string.queen_say_update_desktop
        QueenVoice.UpdateDesktopPage -> Res.string.queen_say_update_desktop_page
        QueenVoice.UpdateDesktopDownloading -> Res.string.queen_say_update_desktop_downloading
        QueenVoice.UpdateDesktopReady -> Res.string.queen_say_update_desktop_ready
        QueenVoice.UpdateDesktopFailed -> Res.string.queen_say_update_desktop_failed
        QueenVoice.WebGoogleSignInBlocked -> Res.string.queen_say_web_google_sign_in_blocked
        QueenVoice.HiveRested -> Res.string.queen_say_hive_rested
        QueenVoice.HiveBlocked -> Res.string.queen_say_hive_blocked
        QueenVoice.HiveStopped -> Res.string.queen_say_hive_stopped
        QueenVoice.HiveFailedBecause -> Res.string.queen_say_hive_failed_because
        QueenVoice.PracticeRunning -> Res.string.queen_say_practice_running
        QueenVoice.PracticeDone -> Res.string.queen_say_practice_done
        QueenVoice.PracticeEnded -> Res.string.queen_say_practice_ended
        QueenVoice.ResearchConsulted -> Res.string.queen_say_research_consulted
        QueenVoice.ResearchSkipped -> Res.string.queen_say_research_skipped
        QueenVoice.MissingNoSource -> Res.string.queen_say_missing_no_source
        QueenVoice.MissingNoPlanner -> Res.string.queen_say_missing_no_planner
        QueenVoice.MissingNoReviewer -> Res.string.queen_say_missing_no_reviewer
        QueenVoice.MissingPairBroken -> Res.string.queen_say_missing_pair_broken
        QueenVoice.MissingSameSource -> Res.string.queen_say_missing_same_source
        QueenVoice.DisputeNeedsYou -> Res.string.queen_say_dispute_needs_you
        QueenVoice.DisputeNeedsYouQueenAway -> Res.string.queen_say_dispute_needs_you_queen_away
        QueenVoice.DisputeResearching -> Res.string.queen_say_dispute_researching
        QueenVoice.DisputeTesting -> Res.string.queen_say_dispute_testing
        QueenVoice.DisputeStillUnsure -> Res.string.queen_say_dispute_still_unsure
        QueenVoice.DisputeCannotInvestigate -> Res.string.queen_say_dispute_cannot_investigate
        QueenVoice.DisputeMovedSource -> Res.string.queen_say_dispute_moved_source
        // Mid-run suggestions.
        QueenVoice.SuggestRedoStep -> Res.string.queen_say_suggest_redo_step
        QueenVoice.SuggestSwapSource -> Res.string.queen_say_suggest_swap_source
        QueenVoice.SuggestRaiseBudget -> Res.string.queen_say_suggest_raise_budget
        QueenVoice.SuggestRaiseAllowance -> Res.string.queen_say_suggest_raise_allowance
        QueenVoice.SuggestRestNanny -> Res.string.queen_say_suggest_rest_nanny
        QueenVoice.SuggestRewordStep -> Res.string.queen_say_suggest_reword_step
        // The Nanny's findings handed to the queen.
        QueenVoice.SuggestNannyFinding -> Res.string.queen_say_suggest_nanny_finding
        // The training swarm.
        QueenVoice.TrainingOffer -> Res.string.queen_say_training_offer
        QueenVoice.TrainingStopped -> Res.string.queen_say_training_stopped
        QueenVoice.TrainingNeedsYou -> Res.string.queen_say_training_needs_you
        QueenVoice.WatchStalled -> Res.string.queen_say_watch_stalled
        QueenVoice.WatchRepeatedBlock -> Res.string.queen_say_watch_repeated_block
        QueenVoice.SuggestAddCheck -> Res.string.queen_say_suggest_add_check
        QueenVoice.SuggestSplitStep -> Res.string.queen_say_suggest_split_step
        QueenVoice.SuggestReorderSteps -> Res.string.queen_say_suggest_reorder_steps
        QueenVoice.SuggestAddApproval -> Res.string.queen_say_suggest_add_approval
        QueenVoice.TrainingAdopted -> Res.string.queen_say_training_adopted
        // The reviewer not asked, and her finish guidance.
        QueenVoice.MissingReviewerNoPrice -> Res.string.queen_say_missing_reviewer_no_price
        QueenVoice.MissingReviewerOverCap -> Res.string.queen_say_missing_reviewer_over_cap
        QueenVoice.MissingReviewerNoRoom -> Res.string.queen_say_missing_reviewer_no_room
        QueenVoice.MissingReviewerNoSecondSource -> Res.string.queen_say_missing_reviewer_no_second_source
        QueenVoice.FinishedNotReached -> Res.string.queen_say_finished_not_reached
        // Blockers: what the hive still needs made or obtained.
        QueenVoice.MissingBlocker -> Res.string.queen_say_missing_blocker
        QueenVoice.FinishedBlockersOpen -> Res.string.queen_say_finished_blockers_open
        QueenVoice.SuggestTrainSpecialist -> Res.string.queen_say_suggest_train_specialist
        // Blockers found or made in the middle of a run.
        QueenVoice.BlockerAddedQueen -> Res.string.queen_say_blocker_added_queen
        QueenVoice.BlockerAddedNanny -> Res.string.queen_say_blocker_added_nanny
        QueenVoice.BlockerMade -> Res.string.queen_say_blocker_made
        // A lesson that could not be written, and an optional step set aside.
        QueenVoice.TutorialLessonFailed -> Res.string.queen_say_tutorial_lesson_failed
        QueenVoice.StepSkipped -> Res.string.queen_say_step_skipped
        // The Nanny's finding about a template, passed on mid-run.
        QueenVoice.SuggestNannyTemplate -> Res.string.queen_say_suggest_nanny_template
        // A step stopped at its token allowance.
        QueenVoice.StepAllowanceStopped -> Res.string.queen_say_step_allowance_stopped
        QueenVoice.MissingQueenAway -> Res.string.queen_say_missing_queen_away
        // The queen following the keeper through the tutorial.
        QueenVoice.TutorialProgress -> Res.string.queen_say_tutorial_progress
        QueenVoice.TutorialSlower -> Res.string.queen_say_tutorial_slower
        QueenVoice.TutorialHiveYours -> Res.string.queen_say_tutorial_hive_yours
        QueenVoice.TutorialHiveYoursShaky -> Res.string.queen_say_tutorial_hive_yours_shaky
        // What she changed herself, and what was refused.
        QueenVoice.ActStepReworded -> Res.string.queen_say_act_step_reworded
        QueenVoice.ActStepAssigned -> Res.string.queen_say_act_step_assigned
        QueenVoice.ActStepWaits -> Res.string.queen_say_act_step_waits
        QueenVoice.ActStepAdded -> Res.string.queen_say_act_step_added
        QueenVoice.ActStepRedone -> Res.string.queen_say_act_step_redone
        QueenVoice.ActSwarmRested -> Res.string.queen_say_act_swarm_rested
        QueenVoice.ActSwarmResumed -> Res.string.queen_say_act_swarm_resumed
        QueenVoice.ActSwarmStopped -> Res.string.queen_say_act_swarm_stopped
        QueenVoice.ActCreatureInstructed -> Res.string.queen_say_act_creature_instructed
        QueenVoice.ActCreatureDescribed -> Res.string.queen_say_act_creature_described
        QueenVoice.ActCreatureMoved -> Res.string.queen_say_act_creature_moved
        QueenVoice.ActCreatureSlept -> Res.string.queen_say_act_creature_slept
        QueenVoice.ActCreatureWoken -> Res.string.queen_say_act_creature_woken
        QueenVoice.ActCreatureMade -> Res.string.queen_say_act_creature_made
        QueenVoice.ActValueSet -> Res.string.queen_say_act_value_set
        QueenVoice.ActRefusedScoring -> Res.string.queen_say_act_refused_scoring
        QueenVoice.ActRefusedApprovals -> Res.string.queen_say_act_refused_approvals
        QueenVoice.ActRefusedPermissions -> Res.string.queen_say_act_refused_permissions
        QueenVoice.ActRefusedTools -> Res.string.queen_say_act_refused_tools
        QueenVoice.ActRefusedSpend -> Res.string.queen_say_act_refused_spend
        QueenVoice.ActRefusedRule -> Res.string.queen_say_act_refused_rule
        QueenVoice.ActRefusedOutside -> Res.string.queen_say_act_refused_outside
        QueenVoice.ActRefusedNotPossible -> Res.string.queen_say_act_refused_not_possible
        QueenVoice.ActRefusedUnknown -> Res.string.queen_say_act_refused_unknown
}

@Composable
private fun formatVoice(res: StringResource, args: List<String>): String = when (args.size) {
    0 -> stringResource(res)
    1 -> stringResource(res, args[0])
    2 -> stringResource(res, args[0], args[1])
    3 -> stringResource(res, args[0], args[1], args[2])
    else -> stringResource(res, args[0], args[1], args[2], args[3])
}

/** The queen's sentence for [note] (with its second sentence, when it has one). Slots only; text from the run is never in it. */
@Composable
internal fun queenSentence(note: QueenNote): String {
    val args = if (note.voice == QueenVoice.WaitsOne || note.voice == QueenVoice.WaitsMany) {
        // The wait's kind becomes a phrase in her words: [count, kind, step] -> [count, phrase].
        val phrase = stringResource(
            when (InboxEntryKind.entries.firstOrNull { it.name == note.args.getOrNull(1) } ?: InboxEntryKind.TaskApproval) {
                InboxEntryKind.PlanApproval -> Res.string.queen_phrase_plan_approval
                InboxEntryKind.TaskApproval -> Res.string.queen_phrase_task_approval
                InboxEntryKind.NestedApproval -> Res.string.queen_phrase_nested_approval
                InboxEntryKind.Escalation -> Res.string.queen_phrase_escalation
                InboxEntryKind.Question -> Res.string.queen_phrase_question
                InboxEntryKind.BudgetSpent -> Res.string.queen_phrase_budget_spent
            },
            note.args.getOrElse(2) { "" },
        )
        if (note.voice == QueenVoice.WaitsOne) listOf(phrase) else listOf(note.args[0], phrase)
    } else {
        note.args
    }
    val first = formatVoice(voiceResource(note.voice), args)
    return note.extra?.let { first + " " + stringResource(voiceResource(it)) } ?: first
}

/** The heading of a row of the queen's own. */
@Composable
internal fun queenTitle(note: QueenNote): String = stringResource(
    if (note.suggestion != null) Res.string.queen_title_suggestion else if (note.takeover != null) Res.string.queen_title_takeover else when (note.voice) {
        QueenVoice.StatusWorking, QueenVoice.StatusWorkingClear, QueenVoice.StatusIdle, QueenVoice.StatusIdleClear -> Res.string.queen_title_status
        // Any swarm's ending is "finished" (it was headed "The tour is over", which was wrong for a swarm that is not the tour).
        QueenVoice.FinishedFailed, QueenVoice.FinishedFailedNoStep, QueenVoice.FinishedStopped, QueenVoice.HiveStopped, QueenVoice.HiveFailedBecause -> Res.string.queen_title_stopped
        QueenVoice.FinishedAll, QueenVoice.FinishedAllCost, QueenVoice.FinishedNotReached, QueenVoice.FinishedBlockersOpen -> Res.string.queen_title_finished
        QueenVoice.TutorialHiveYours, QueenVoice.TutorialHiveYoursShaky -> Res.string.queen_title_tutorial_done
        QueenVoice.BlockerMade -> Res.string.queen_title_blocker_made
        QueenVoice.TutorialProgress, QueenVoice.TutorialSlower -> Res.string.queen_title_tutorial
        QueenVoice.TrainingOffer, QueenVoice.TrainingStopped, QueenVoice.TrainingNeedsYou, QueenVoice.TrainingAdopted -> Res.string.queen_title_training
        QueenVoice.ActStepReworded, QueenVoice.ActStepAssigned, QueenVoice.ActStepWaits, QueenVoice.ActStepAdded, QueenVoice.ActStepRedone, QueenVoice.ActSwarmRested, QueenVoice.ActSwarmResumed, QueenVoice.ActSwarmStopped, QueenVoice.ActCreatureInstructed, QueenVoice.ActCreatureDescribed, QueenVoice.ActCreatureMoved, QueenVoice.ActCreatureSlept, QueenVoice.ActCreatureWoken, QueenVoice.ActCreatureMade, QueenVoice.ActValueSet, QueenVoice.ActRefusedScoring, QueenVoice.ActRefusedApprovals, QueenVoice.ActRefusedPermissions, QueenVoice.ActRefusedTools, QueenVoice.ActRefusedSpend, QueenVoice.ActRefusedRule, QueenVoice.ActRefusedOutside, QueenVoice.ActRefusedNotPossible, QueenVoice.ActRefusedUnknown -> Res.string.queen_title_changed
        else -> when (note.relay) {
            QueenRelay.Waits -> Res.string.queen_title_waits
            QueenRelay.Watch -> Res.string.queen_title_watch
            QueenRelay.Allowance -> Res.string.queen_title_allowance
            QueenRelay.Missing -> Res.string.queen_title_missing
            QueenRelay.Dispute -> Res.string.queen_title_dispute
            else -> Res.string.queen_title_nanny
        }
    },
)



/** The keeper's plain words for what a Nanny finding is about, never the raw enum name. */
@Composable
internal fun plainScope(scope: HallMonitorScope): String = stringResource(
    when (scope) {
        HallMonitorScope.Model -> Res.string.queen_scope_model
        HallMonitorScope.Role -> Res.string.queen_scope_role
        HallMonitorScope.Workflow -> Res.string.queen_scope_workflow
        HallMonitorScope.Swarm -> Res.string.queen_scope_swarm
        HallMonitorScope.OrchestrationLayer -> Res.string.queen_scope_orchestrationlayer
        HallMonitorScope.MemoryLayer -> Res.string.queen_scope_memorylayer
    },
)

/** The keeper's plain words for what a Nanny solution does, never the raw enum name. */
@Composable
internal fun plainAction(action: HallMonitorAction): String = stringResource(
    when (action) {
        HallMonitorAction.Retain -> Res.string.queen_action_retain
        HallMonitorAction.Remove -> Res.string.queen_action_remove
        HallMonitorAction.Rewrite -> Res.string.queen_action_rewrite
        HallMonitorAction.Replace -> Res.string.queen_action_replace
        HallMonitorAction.Split -> Res.string.queen_action_split
        HallMonitorAction.Merge -> Res.string.queen_action_merge
        HallMonitorAction.Reroute -> Res.string.queen_action_reroute
        HallMonitorAction.Restructure -> Res.string.queen_action_restructure
        HallMonitorAction.Benchmark -> Res.string.queen_action_benchmark
    },
)
