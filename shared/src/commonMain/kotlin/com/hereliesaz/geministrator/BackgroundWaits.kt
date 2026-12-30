package com.hereliesaz.geministrator

import androidx.compose.runtime.Composable
import com.hereliesaz.geministrator.agentui.awaitsKeeperAnswer
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.background_wait_show
import com.hereliesaz.geministrator.resources.background_wait_title
import com.hereliesaz.geministrator.workflow.isTerminal
import org.jetbrains.compose.resources.stringResource

/**
 * Whether [swarm] waits on the keeper for anything but an agent's question, which Messages asks as it is: a plan or step to approve, an
 * escalation, a spent budget, a spend stop, the Nanny's report or a takeover. A freeze the queen is still reading waits on nobody yet.
 */
internal fun waitsBesidesQuestions(swarm: LiveWorkflowPresentation): Boolean {
    val run = swarm.run
    if (swarm.queen.any { it.takeover != null }) return true
    return when {
        run.status.isTerminal() -> false
        run.globalPause != null -> nannyWaitsOnKeeper(swarm.queen)
        run.spendPause != null -> true
        else -> run.taskRuns.values.any { creatureNeedsYou(it) && !it.awaitsKeeperAnswer() }
    }
}

/** The card that says a [swarm] in the background waits, by name. [show] puts it on show, where its own cards take the answer. */
@Composable
internal fun backgroundWaitAsk(swarm: LiveWorkflowPresentation, show: () -> Unit): PlatformAsk = PlatformAsk(
    id = "background-${swarm.run.id.value}",
    title = stringResource(Res.string.background_wait_title),
    text = swarm.run.objective,
    actions = listOf(PlatformAskAction(stringResource(Res.string.background_wait_show), show)),
)
