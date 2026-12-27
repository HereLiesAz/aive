package com.hereliesaz.geministrator

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.memory.BisociateAction
import com.hereliesaz.geministrator.memory.BisociationReach
import com.hereliesaz.geministrator.memory.BisociationReachStore
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.bisociate_action
import com.hereliesaz.geministrator.resources.bisociate_current
import com.hereliesaz.geministrator.resources.bisociate_field
import com.hereliesaz.geministrator.resources.bisociate_hint
import com.hereliesaz.geministrator.resources.bisociate_lead
import com.hereliesaz.geministrator.resources.bisociate_none
import com.hereliesaz.geministrator.resources.bisociate_copy_prompt
import com.hereliesaz.geministrator.resources.bisociate_hide_prompt
import com.hereliesaz.geministrator.resources.bisociate_reach_near
import com.hereliesaz.geministrator.resources.bisociate_show_prompt
import com.hereliesaz.geministrator.resources.bisociate_reach_usual
import com.hereliesaz.geministrator.resources.bisociate_reach_wide
import com.hereliesaz.geministrator.resources.bisociate_title
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/* Settings > Memory: Bisociate a note or goal (docs/Bisociation.md): type it, see the unlinked memory pairs it touches, and choose how many. */

private fun reachLabel(reach: BisociationReach): StringResource = when (reach) {
    BisociationReach.Near -> Res.string.bisociate_reach_near
    BisociationReach.Usual -> Res.string.bisociate_reach_usual
    BisociationReach.Wide -> Res.string.bisociate_reach_wide
}

/** A note or goal sent here from elsewhere (a goal row, an open memory); the panel [take]s it as its text, once, when [revision] changes. */
internal object BisociateSeed {
    private var pending: String? = null
    var revision by mutableIntStateOf(0)
        private set

    fun offer(value: String) { pending = value; revision++ }

    /** The text waiting to be taken, or null when none is: it is handed out once, so a later visit does not refill the field. */
    fun take(): String? = pending.also { pending = null }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BisociatePanel(keeper: MemoryKeeperActions) {
    val scope = rememberLoggedScope()
    var draft by remember { mutableStateOf("") }
    var reach by remember { mutableStateOf(BisociationReachStore.device.reach) }
    var lines by remember { mutableStateOf<List<String>?>(null) }
    var working by remember { mutableStateOf(false) }
    var shownPrompt by remember { mutableStateOf<String?>(null) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    // The panel sits below the import blocks of its page, so text sent here also brings it into view.
    val inView = remember { BringIntoViewRequester() }
    LaunchedEffect(BisociateSeed.revision) {
        BisociateSeed.take()?.let { draft = it; lines = null; shownPrompt = null; inView.bringIntoView() }
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(inView), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.bisociate_title), style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
        Text(stringResource(Res.string.bisociate_lead), style = deviceDim)
        Text(stringResource(Res.string.bisociate_current, stringResource(reachLabel(reach))), style = deviceDim)
        BisociationReach.entries.forEach { choice ->
            val words = stringResource(reachLabel(choice))
            ChoiceItem(reach == choice, {
                BisociationReachStore.device.reach = choice
                reach = choice
            }, words, tag = "bisociate-reach-${choice.name}", enabled = reach != choice) {
                Text(words, style = TextStyle(fontFamily = hudSerif(if (reach == choice) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Medium), fontSize = 17.sp, color = HudInk))
            }
        }
        HudField(draft, { draft = it }, stringResource(Res.string.bisociate_hint), stringResource(Res.string.bisociate_field))
        HudAction(stringResource(Res.string.bisociate_action), {
            if (!working) {
                working = true
                scope.launch {
                    try {
                        lines = runCatchingCancellable { keeper.controller.bisociate(draft, reach) }.getOrDefault(emptyList())
                    } finally {
                        working = false
                    }
                }
            }
        }, enabled = !working && draft.isNotBlank(), tag = "bisociate-run")
        lines?.let { found ->
            if (found.isEmpty()) Text(stringResource(Res.string.bisociate_none), style = deviceDim)
            else found.forEach { line ->
                SectionItem {
                Text(line, style = deviceDim)
                val open = shownPrompt == line
                HudAction(stringResource(if (open) Res.string.bisociate_hide_prompt else Res.string.bisociate_show_prompt),
                    { shownPrompt = if (open) null else line }, tag = "bisociate-prompt")
                if (open) {
                    val prompt = BisociateAction.promptFor(line)
                    Text(prompt, style = deviceDim)
                    HudAction(stringResource(Res.string.bisociate_copy_prompt),
                        { clipboard.setText(androidx.compose.ui.text.AnnotatedString(prompt)) }, tag = "bisociate-copy")
                }
                }
            }
        }
    }
}
