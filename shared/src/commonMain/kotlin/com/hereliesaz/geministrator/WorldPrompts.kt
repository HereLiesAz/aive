package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.command_waiting
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.Flow
import com.hereliesaz.geministrator.resources.hive_attach_photos
import androidx.compose.ui.text.style.TextOverflow
import com.hereliesaz.geministrator.resources.hive_attach_clear
import com.hereliesaz.geministrator.resources.hive_require_review
import com.hereliesaz.geministrator.resources.hive_require_review_detail
import com.hereliesaz.geministrator.resources.hive_attach_folder
import com.hereliesaz.geministrator.resources.hive_attach_files
import com.hereliesaz.geministrator.resources.hive_attach
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsets
import com.hereliesaz.geministrator.resources.chat_close
import com.hereliesaz.geministrator.resources.log_not_in_shape
import com.hereliesaz.geministrator.resources.log_try_later
import com.hereliesaz.geministrator.resources.prompts_agent_asks
import com.hereliesaz.geministrator.resources.prompts_an_agent
import com.hereliesaz.geministrator.resources.prompts_let_agents_use
import com.hereliesaz.geministrator.resources.prompts_mcp_question
import com.hereliesaz.geministrator.resources.prompts_plan_reviewed
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.tour.TourTargetId
import com.hereliesaz.geministrator.tour.tourTarget
import com.hereliesaz.geministrator.resources.hive_feed_continue
import com.hereliesaz.geministrator.resources.hive_feed_launch
import com.hereliesaz.geministrator.resources.hive_feed_placeholder
import com.hereliesaz.geministrator.resources.hive_feed_title
import com.hereliesaz.geministrator.resources.hive_feed_use_suggestion
import com.hereliesaz.geministrator.resources.hive_lift_spend_stop
import com.hereliesaz.geministrator.resources.hive_notice_sources
import com.hereliesaz.geministrator.resources.hive_working_caption
import com.hereliesaz.geministrator.resources.hive_stop_confirm
import com.hereliesaz.geministrator.resources.hive_stop_keep
import com.hereliesaz.geministrator.resources.hive_suggest_next_1
import com.hereliesaz.geministrator.resources.hive_suggest_further
import com.hereliesaz.geministrator.resources.hive_suggest_failed_step
import com.hereliesaz.geministrator.resources.hive_suggest_failed_why
import com.hereliesaz.geministrator.resources.hive_suggest_repo_build
import com.hereliesaz.geministrator.resources.hive_suggest_repo_tests
import com.hereliesaz.geministrator.resources.hive_suggest_repo_read
import com.hereliesaz.geministrator.resources.hive_suggest_next_2
import com.hereliesaz.geministrator.resources.hive_suggest_next_3
import com.hereliesaz.geministrator.resources.hive_suggest_start_1
import com.hereliesaz.geministrator.resources.hive_suggest_start_2
import com.hereliesaz.geministrator.resources.hive_suggest_start_3
import com.hereliesaz.geministrator.resources.hive_suggest_start_4
import com.hereliesaz.geministrator.resources.hive_pause_run
import com.hereliesaz.geministrator.resources.hive_resume_run
import com.hereliesaz.geministrator.resources.hive_stop_run
import com.hereliesaz.geministrator.resources.queen_suggest_accept
import com.hereliesaz.geministrator.resources.run_verdict_good
import com.hereliesaz.geministrator.resources.run_verdict_poor
import com.hereliesaz.geministrator.resources.run_verdict_title
import com.hereliesaz.geministrator.resources.update_action_download
import com.hereliesaz.geministrator.resources.update_action_open_github
import com.hereliesaz.geministrator.resources.update_action_open_installer
import com.hereliesaz.geministrator.resources.update_action_open_play
import com.hereliesaz.geministrator.resources.queen_suggest_dismiss
import com.hereliesaz.geministrator.resources.queen_takeover_approve
import com.hereliesaz.geministrator.resources.queen_takeover_decline
import org.jetbrains.compose.resources.stringResource

/**
 * What the keeper is asked, drawn over the world, near the bottom: a notice, the plan to approve, what the queen says that waits on
 * them (the Antagonist's takeover, her suggestions), the swarm's rest and stop, and the feed. Each is the run's own call; nothing
 * here decides for the keeper.
 */
@Composable
internal fun WorldPrompts(
    liveWorkflow: LiveWorkflowPresentation?,
    plan: WorldPlanPrompt?,
    notice: String?,
    /** The world's log, kept by the world so it survives the layout changing under it. */
    log: WorldLog,
    onDismissNotice: () -> Unit,
    onLaunch: (objective: String, continues: List<WorkflowRunId>, repository: com.hereliesaz.geministrator.domain.RepositoryRef?) -> Unit,
    onQueenSuggestion: (String, Boolean) -> Unit,
    onQueenTakeover: (com.hereliesaz.geministrator.queen.QueenTakeoverRef, Boolean) -> Unit,
    /** The keeper's verdict on a finished run; null where none is kept. */
    verdict: RunVerdictActions? = null,
    onLiftSpendStop: () -> Unit,
    onPauseRun: (Boolean) -> Unit,
    onStopRun: (WorkflowRunId) -> Unit,
    /** What is typed into the feed, kept by the world so closing the chat or editing a hive does not lose it. */
    draft: FeedDraft = remember { FeedDraft() },
    /** Connecting, re-keying and switching Sources from within the world; null where the platform gives no way to. */
    settings: SettingsActions? = null,
    settingsOpen: Boolean = false,
    onSettingsOpen: (Boolean) -> Unit = {},
    /** The way to the Sources (Evolve's dialog) from a notice that a Source failed. */
    onFixSources: () -> Unit = {},
    /** What an MCP server asks mid-call: consent and input, a card each in the stack. */
    asks: WorldAsks? = null,
    /** Choosing a repository for a goal; null where there is no source to choose from. */
    repositories: RepositoryPicker? = null,
    /** Picking files, photos or a folder to put on a goal; null where the platform has no picker. */
    attach: (suspend (AttachmentKind) -> List<PromptAttachment>)? = null,
    /** What the queen is doing while the hive is set up; the feed gives way to it, so a goal sent is never met with silence. */
    launchStatus: String? = null,
    /** A desktop window has room: the dialogs (Settings, asks, the plan, the queen's cards) are drawn by [WorldPromptDialogs] in a dock of their own, not in this column. */
    dialogsApart: Boolean = false,
    /** The widest the chat stands: a phone and the default keep 640dp; a desktop window narrows it so the side columns keep theirs (see [desktopColumnWidths]). */
    chatMaxWidth: Dp = DialogWidths.Chat,
    modifier: Modifier = Modifier,
) {
    // What the app reports is logged, then cleared from where it was raised, so the same failure reported again is heard again.
    val onNotice by rememberUpdatedState(onDismissNotice)
    LaunchedEffect(notice) {
        if (notice != null) {
            // The way to the Sources is the button above the chat while a Source has failed; the line does not offer it again.
            log.add(LogVoice.App, notice, once = true)
            onNotice()
        }
    }
    // The queen's own words that ask nothing of the keeper; the ones that do stay as the prompts below.
    // Each of her suggestions is also a message of its own; its Go ahead and No thanks live on its card alone, never twice.
    val said = liveWorkflow?.queen.orEmpty().filter { it.takeover == null }.map { n -> QueenSaid(n.id, queenSentence(n), n.voice.isStatus()) }
    // The two sentences the log says itself (a failure said plainly), in the person's language.
    val logNotInShape = stringResource(Res.string.log_not_in_shape)
    val logTryLater = stringResource(Res.string.log_try_later)
    SideEffect { log.words = LogWords(logNotInShape, logTryLater) }
    // What the platform says (a newer version): said once in the message box, with its one way in.
    val platformSaid = asks?.platformNotes.orEmpty().map { n ->
        val label = n.action?.let { stringResource(it.label()) }
        Triple(n, queenSentence(n.note), label)
    }
    // An update notice that is no longer current (a newer version, the app updated, the error cleared) leaves the log: only once the update
    // state is known, so the checking before the first result never wipes a notice that is still current.
    val updateSettled = asks?.updateSettled == true
    LaunchedEffect(platformSaid.map { it.first.note.id to it.second }, updateSettled) {
        val current = platformSaid.firstOrNull { it.first.updateKind }?.first?.note?.id
        if (current != null || updateSettled) log.retire(PLATFORM_UPDATE_KIND, current)
        platformSaid.forEach { (n, sentence, label) ->
            val kind = PLATFORM_UPDATE_KIND.takeIf { n.updateKind }
            // A line put back from the saved log is already there: it is not said twice.
            if (kind != null && log.holds(kind, n.note.id)) {
                log.queenHeard.add(n.note.id)
                // A saved line keeps no way in, so it gets its own back.
                label?.let { log.relink(kind, n.note.id, LogTarget.Action(n.note.id, it, n.onAction)) }
                return@forEach
            }
            if (log.queenHeard.add(n.note.id)) log.add(LogVoice.Queen, sentence, "Queen", target = label?.let { LogTarget.Action(n.note.id, it, n.onAction) }, kind = kind, kindId = kind?.let { n.note.id })
        }
    }
    // Her "done so far" line is one living status: each new one takes the place of the last.
    LaunchedEffect(said) { said.forEach { (id, sentence, status) -> if (log.queenHeard.add(id)) log.add(LogVoice.Queen, sentence, "Queen", living = if (status) "queen-status" else null) } }
    LaunchedEffect(liveWorkflow?.run?.id) { liveWorkflow?.run?.objective?.let(log::keeperSaid) }
    // Why the swarm stopped on spend is said, so the button that lifts the stop is never offered without its reason.
    val spendReason = liveWorkflow?.run?.spendPause?.reason
    LaunchedEffect(spendReason) { spendReason?.let { log.add(LogVoice.App, it, target = LogTarget.Sources, once = true) } }
    LaunchedEffect(liveWorkflow) { log.agentsSaid(liveWorkflow) }
    // Their reasoning, steps and the notes they pass one another, and the app's own journal, join the log as they are recorded.
    val activity by com.hereliesaz.geministrator.workflow.SessionActivityFeeds.Shared.feeds.collectAsState()
    LaunchedEffect(activity, liveWorkflow) { log.activitySaid(activity, liveWorkflow) }
    val arguments by com.hereliesaz.geministrator.workflow.ArgumentFeed.Shared.turns.collectAsState()
    LaunchedEffect(arguments, liveWorkflow) { log.argumentsSaid(arguments, liveWorkflow) }
    val journal by com.hereliesaz.geministrator.log.AppLog.Shared.lines.collectAsState()
    LaunchedEffect(journal) { log.appLogged(journal) }
    // What waits on an answer, for the mailbox's badge: the platform's asks, an MCP server's consent and question, an agent's question, the
    // reviewed plan and the queen's cards that ask something.
    val mailbox = LocalWorldMailbox.current
    val consentWaiting by (asks?.mcpConsent?.pending ?: NoPendingConsent).collectAsState()
    val elicitationWaiting by (asks?.mcpElicitation?.pending ?: NoPendingElicitation).collectAsState()
    val commandWaiting by (asks?.commands?.pending ?: NoPendingCommand).collectAsState()
    val queenAsking = liveWorkflow?.queen.orEmpty().filter { it.takeover != null || it.suggestion != null }.map { queenTitle(it) }
    val asking = asks?.platform.orEmpty().map { it.title } +
        listOfNotNull(
            consentWaiting?.let { stringResource(Res.string.prompts_let_agents_use, it.serverName) },
            elicitationWaiting?.let { stringResource(Res.string.prompts_mcp_question) },
            commandWaiting?.let { stringResource(Res.string.command_waiting, it.roleName) },
        ) +
        agentQuestionsOf(liveWorkflow, asks?.background.orEmpty()).map { stringResource(Res.string.prompts_agent_asks, it.who.ifBlank { stringResource(Res.string.prompts_an_agent) }) } +
        listOfNotNull(plan?.let { stringResource(Res.string.prompts_plan_reviewed) }) + queenAsking
    androidx.compose.runtime.SideEffect { mailbox?.asking = asking }
    val run = liveWorkflow?.run
    val running = run != null && run.status !in setOf(WorkflowRunStatus.Completed, WorkflowRunStatus.Failed, WorkflowRunStatus.Cancelled)
    val settingsInline = settingsOpen && !dialogsApart
    val showWorking = !running && plan == null && launchStatus != null
    val showField = !running && plan == null && launchStatus == null
    // The chat's open state is one value, the mailbox's [WorldMailbox.detent]: closed ([ChatDetents.HIDDEN]) it draws nothing here (the log, the box and the
    // footer are gone and the room is the world's), but what feeds the badge above keeps running. Settings opened inline needs the column, so it shows.
    val chatState = mailbox ?: remember { WorldMailbox() }
    val hiddenChat = chatState.detent == ChatDetents.HIDDEN && !settingsInline
    // Something that needs the keeper arriving (an ask, or a creature that waits) opens a closed or folded chat; the queen being focused does too (she is its
    // speaker). Selecting any other creature, or opening a place, does not.
    var waitedBefore by remember { mutableStateOf(chatState.waiting) }
    LaunchedEffect(chatState.waiting) {
        if (chatState.waiting > waitedBefore && !dialogsApart) chatState.detent = ChatDetents.afterAsk(chatState.detent)
        waitedBefore = chatState.waiting
    }
    val queenSelection = LocalQueenSelection.current
    LaunchedEffect(queenSelection?.open) { if (queenSelection?.open == true) chatState.focusQueen() }
    val sharedWindows = LocalDialogs.current.takeUnless { dialogsApart }
    LaunchedEffect(hiddenChat) { if (hiddenChat) sharedWindows?.chatHeight = 0.dp }
    if (hiddenChat) return
    BoxWithConstraints(modifier.widthIn(max = chatMaxWidth).fillMaxWidth().tourTarget(TourTargetId.PROMPTS)) {
    // The chat is everything the app has to say, in the order it was said, and the keeper can scroll back through all of it. It takes at
    // most 60% of the screen to begin with; its handle settles it at another detent (ChatDetents). The controls under it (the feed, or
    // Rest and Stop) are never pushed off.
    var detent by chatState::detent
    var sized by remember { mutableStateOf(false) }
    val folded = detent == ChatDetents.COLLAPSED
    // The chat never reaches the HUD's top, and it shares the room with the windows standing over it: they ask for theirs, and the chat
    // (down to a floor) gives way, then takes the height back when they close. Folded, only the log goes; the asks and cards that share
    // its column keep the room they had.
    // Where the dialogs stand apart (a desktop window) the chat is the middle column alone and yields no height to anything.
    val windows = LocalDialogs.current.takeUnless { dialogsApart }
    val windowsWant = windows?.wantedHeight ?: 0.dp
    val windowsFloor = windows?.floorHeight ?: 0.dp
    // The box is padded by the bottom inset only, so the status bar, the cutout and the band above are taken off here ([hudBandTop]): the chat never reaches the HUD's top band.
    val room = (maxHeight - hudBandTop() - ChatDetents.CHROME).coerceAtLeast(0.dp)
    val chatMax = ChatDetents.height(if (folded) ChatDetents.DEFAULT else detent, room, windowsWant, windowsFloor)
    val chatMin = if (sized && !folded) ChatDetents.minHeight(detent, room, windowsWant, windowsFloor) else 0.dp
    // Read here: inside the Column below, BoxWithConstraints' own receiver is shut out (a DSL marker), so maxHeight cannot be named there.
    val density = androidx.compose.ui.platform.LocalDensity.current
    // While the handle is dragged the chat takes the finger's height outright; on release it settles at a detent and this clears.
    var dragHeight by remember { mutableStateOf<Dp?>(null) }
    var measuredChat by remember { mutableStateOf(0.dp) }
        Column(Modifier.fillMaxWidth().padding(ChatMargins.OUTER), verticalArrangement = Arrangement.spacedBy(ChatMargins.PANEL_GAP)) {
        // A failure of the Sources is the keeper's to mend, and this is where: never a failure with no way out.
        if (settings != null && settings.problem && !settingsOpen) {
            HudAction(stringResource(Res.string.hive_notice_sources), onFixSources, glyph = HudGlyph.Gear, tag = "world-notice-fix-sources")
        }
        if (settings != null && settingsInline) {
            // It takes what height is left after the asks and the feed, and scrolls inside that, so nothing below it is squeezed to a sliver.
            // The inline Settings is a dialog of its own (SectionMenu frames it); the room it is given is already budgeted here, so the frame reserves none.
            androidx.compose.runtime.CompositionLocalProvider(LocalSheetReserve provides 0.dp) { SettingsPanel(settings, onClose = { onSettingsOpen(false) }, modifier = Modifier.weight(1f, fill = false)) }
        }
        if (!settingsInline && log.lines.isNotEmpty()) Box(Modifier.fillMaxWidth()) {
        ChatDetentHandle(
            detent = detent,
            onDetent = { detent = it; sized = true },
            onDragStart = { if (folded) detent = 0; sized = true; dragHeight = measuredChat },
            onDrag = { dy -> dragHeight = ((dragHeight ?: measuredChat) - with(density) { dy.toDp() }).coerceIn(0.dp, ChatDetents.ceiling(room)) },
            onDragStop = { velocity ->
                val at = dragHeight ?: measuredChat
                val heights = ChatDetents.fractions.indices.map { ChatDetents.height(it, room, windowsWant, windowsFloor) }
                detent = ChatDetents.settle(at, with(density) { velocity.toDp().value }, heights)
                dragHeight = null
            },
        )
        // The chat's close: the dialogs' own close glyph at the end of the handle's row (dragging the handle down past the lowest detent closes it too).
        HudIconButton(HudGlyph.Close, stringResource(Res.string.chat_close), { detent = ChatDetents.HIDDEN }, modifier = Modifier.align(Alignment.CenterEnd), tag = "chat-close")
        }
        val chat = rememberScrollState()
        // It rests on the newest and follows it while the keeper is at the bottom; scrolled back to read, it stays where they left it.
        var follow by remember { mutableStateOf(true) }
        LaunchedEffect(chat) { snapshotFlow { chat.isScrollInProgress }.collect { moving -> if (!moving) follow = chat.value >= chat.maxValue - 24 } }
        LaunchedEffect(chat.maxValue) { if (follow) chat.scrollTo(chat.maxValue) }
        // The chat's mood ring: the whole hive's Echo.
        val echoRun = liveWorkflow?.run
        val echoes = LocalCumulativeEcho.current
        val echoWash = remember(echoRun, echoes, liveWorkflow?.reachableSources) {
            hiveEchoWash(echoRun, echoes, liveWorkflow?.reachableSources, EcologyValueBook.at(echoRun?.createdAtEpochMillis ?: 0L))
        }
        Column(
            Modifier.fillMaxWidth()
                .then(dragHeight?.let { Modifier.height(it).clipToBounds() } ?: Modifier.heightIn(min = chatMin, max = chatMax))
                .onSizeChanged { size -> val h = with(density) { size.height.toDp() }; if (dragHeight == null) measuredChat = h; windows?.chatHeight = h }
                // The log is a dialog's surface (translucent glass, the hairline, square) and nothing of its own; its text keeps INNER from the edge.
                .dialogSurface(echoWash)
                .scrollWithArrows(chat)
                .padding(horizontal = ChatMargins.INNER),
            verticalArrangement = Arrangement.spacedBy(ChatMargins.PANEL_GAP),
        ) { androidx.compose.runtime.CompositionLocalProvider(LocalInsideSurface provides true) {
        // With Settings open the keeper is not reading the log, and the panel needs the room.
        if (!settingsInline && !folded) { NeedsYouChip(); WorldLogView(log, Modifier.fillMaxWidth(), presentation = liveWorkflow) }
        val cardsSpot = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
        // A new ask never waits out of sight: when one arrives while the chat is scrolled back, it is brought into view (a closed or folded chat opens above).
        var askedBefore by remember { mutableStateOf(asking.size) }
        LaunchedEffect(asking.size) {
            if (asking.size > askedBefore && !dialogsApart) {
                withFrameNanos { }
                cardsSpot.bringIntoView()
            }
            askedBefore = asking.size
        }
        if (!dialogsApart) Column(Modifier.bringIntoViewRequester(cardsSpot), verticalArrangement = Arrangement.spacedBy(ChatMargins.PANEL_GAP)) { PromptAskCards(liveWorkflow, plan, asks, onQueenSuggestion, onQueenTakeover) }
        if (showWorking) {
            // The goal was sent and the queen is at work on it: say what she is doing instead of offering a field that would be ignored.
            HudCard(Modifier.tourTarget(TourTargetId.PROMPTS)) {
                HudCaption(stringResource(Res.string.hive_working_caption))
                Text(launchStatus!!, style = noticeStyle)
            }
        }
        // Air under the last line, so the end of the log reads as the end.
        if (!settingsInline && !folded && log.lines.isNotEmpty()) Spacer(Modifier.height(ChatDetents.BOTTOM_SPACE))
        } }
        if (running) {
            // The footer is a card like the box above it, so both stand on the same edges.
            HudCard { Row(horizontalArrangement = Arrangement.spacedBy(ChatMargins.CONTROL_GAP)) {
                val rested = run.keeperPause != null
                HudAction(
                    stringResource(if (rested) Res.string.hive_resume_run else Res.string.hive_pause_run), { onPauseRun(!rested) },
                    modifier = Modifier.tourTarget(TourTargetId.HIVE_PAUSE), tag = "world-rest",
                )
                // Stop ends the steps in progress, so it asks once: a stray tap is not enough. Rest is gentle and needs no asking.
                var confirmStop by remember(run.id) { mutableStateOf(false) }
                if (confirmStop) {
                    Column(verticalArrangement = Arrangement.spacedBy(ChatMargins.CONTROL_GAP)) {
                        Text(stringResource(Res.string.hive_stop_confirm), style = noticeStyle)
                        Row(horizontalArrangement = Arrangement.spacedBy(ChatMargins.CONTROL_GAP)) {
                            HudAction(stringResource(Res.string.hive_stop_run), { confirmStop = false; onStopRun(run.id) }, modifier = Modifier.tourTarget(TourTargetId.HIVE_STOP), tag = "world-stop-confirm")
                            HudAction(stringResource(Res.string.hive_stop_keep), { confirmStop = false }, tag = "world-stop-keep")
                        }
                    }
                } else {
                    HudAction(stringResource(Res.string.hive_stop_run), { confirmStop = true }, modifier = Modifier.tourTarget(TourTargetId.HIVE_STOP), tag = "world-stop")
                }
                if (run.spendPause != null) HudAction(stringResource(Res.string.hive_lift_spend_stop), onLiftSpendStop, tag = "world-lift-spend-stop")
            } }
        } else if (showField) {
            if (verdict != null && run != null &&
                (run.status == WorkflowRunStatus.Completed || run.status == WorkflowRunStatus.Failed)
            ) {
                RunVerdictCard(verdict, run.id)
            }
            // Nothing is running: feed the hive. A finished swarm's feed continues it.
            var objective by draft::objective
            var repository by draft::repository
            val field = stringResource(Res.string.hive_feed_title)
            // The feed continues the finished swarm it is shown over (onLaunch gets its id), so it says Continue; with none it starts a new swarm.
            val send = stringResource(if (run != null) Res.string.hive_feed_continue else Res.string.hive_feed_launch)
            val useSuggestion = stringResource(Res.string.hive_feed_use_suggestion)
            // An empty feed offers a suggestion in its own place: the arrow beside it sends it, and tapping the line to type replaces it.
            val salt = remember { kotlin.random.Random.nextInt().toString() }
            val context = FeedContext(
                status = run?.status,
                objective = run?.objective,
                failedStep = run?.taskRuns?.entries?.firstOrNull { it.value.status == com.hereliesaz.geministrator.domain.TaskRunStatus.Failed }?.key
                    ?.let { id -> liveWorkflow?.definition?.tasks?.firstOrNull { it.id == id }?.name },
                repository = (repository ?: run?.repositorySnapshot)?.let { listOf(it.owner, it.name).filter(String::isNotBlank).joinToString("/") },
            )
            val suggestions = feedIdeas(context).map { pick ->
                when (pick.idea) {
                    FeedIdea.Generic -> when (pick.variant) {
                        0 -> stringResource(Res.string.hive_suggest_start_1)
                        1 -> stringResource(Res.string.hive_suggest_start_2)
                        2 -> stringResource(Res.string.hive_suggest_start_3)
                        else -> stringResource(Res.string.hive_suggest_start_4)
                    }
                    FeedIdea.ReadRepository -> stringResource(Res.string.hive_suggest_repo_read, pick.subject.orEmpty())
                    FeedIdea.MissingTests -> stringResource(Res.string.hive_suggest_repo_tests, pick.subject.orEmpty())
                    FeedIdea.FailingBuild -> stringResource(Res.string.hive_suggest_repo_build, pick.subject.orEmpty())
                    FeedIdea.WhyFailed -> stringResource(Res.string.hive_suggest_failed_why)
                    FeedIdea.RetryStep -> stringResource(Res.string.hive_suggest_failed_step, pick.subject.orEmpty())
                    FeedIdea.CheckWork -> stringResource(Res.string.hive_suggest_next_1)
                    FeedIdea.CarryOn -> stringResource(Res.string.hive_suggest_next_2)
                    FeedIdea.WriteUp -> stringResource(Res.string.hive_suggest_next_3)
                    FeedIdea.TakeFurther -> stringResource(Res.string.hive_suggest_further, pick.subject.orEmpty())
                }
            }
            val suggestion = pickBySeed((run?.id?.value ?: "") + salt, suggestions) ?: stringResource(Res.string.hive_feed_placeholder)
            val launch = { text: String ->
                val clean = text.trim()
                if (clean.isNotEmpty()) {
                    log.keeperSaid(clean)
                    // Kept until the run it starts appears: a launch that fails leaves what was asked in the field.
                    objective = clean
                    onLaunch(PromptAttachments.compose(clean, draft.attachments), listOfNotNull(run?.id), repository)
                }
            }
            HudCard {
                HudField(
                    objective, { objective = it }, suggestion, field,
                    // The keyboard's send acts on what was typed only; the suggestion is sent by its arrow.
                    onSend = { if (objective.isNotBlank()) launch(objective) }, underline = false,
                    modifier = Modifier.tourTarget(TourTargetId.GOAL_FIELD),
                    // The plus that opens what can be put on the goal, at the start of the input.
                    leading = {
                        HudIconButton(HudGlyph.Plus, stringResource(Res.string.hive_attach), { draft.attachOpen = !draft.attachOpen }, tag = "world-attach")
                    },
                    // Always there, so the field does not shift: it sends what was typed, or the suggestion while nothing is.
                    trailing = {
                        Box(Modifier.size(40.dp).tourTarget(TourTargetId.FEED_IT_BUTTON), contentAlignment = Alignment.Center) {
                            val typed = objective.isNotBlank()
                            HudIconButton(HudGlyph.Send, if (typed) send else useSuggestion, { launch(if (typed) objective else suggestion) }, tag = "world-feed-launch")
                        }
                    },
                )
                // A finished swarm's feed continues it, in its own project and repository; a first feeding may carry one.
                AttachBar(draft, attach, repositories.takeIf { run == null }, repository) { repository = it }
            }
        }
    }
    }
}

/** What the keeper has put into the feed and not yet seen launched. */
internal class FeedDraft {
    var objective by mutableStateOf("")
    var repository by mutableStateOf<com.hereliesaz.geministrator.domain.RepositoryRef?>(null)
    var attachments by mutableStateOf(emptyList<PromptAttachment>())
    var attachOpen by mutableStateOf(false)
    /** Every step that makes something is to be followed by a check of it, as if the goal had said so. */
    var requireReview by mutableStateOf(false)
    private var spentBy: WorkflowRunId? = null

    /** A launch that went through shows a new run: the draft it came from is spent. */
    fun forRun(current: WorkflowRunId?) {
        if (current == null || current == spentBy) return
        spentBy = current
        objective = ""
        repository = null
        attachments = emptyList()
        requireReview = false
    }
}

/** Under the feed: what the plus at the start of the input offers to put on the goal, and what has been put on it. */
@Composable
private fun AttachBar(
    draft: FeedDraft,
    attach: (suspend (AttachmentKind) -> List<PromptAttachment>)?,
    repositories: RepositoryPicker?,
    repository: com.hereliesaz.geministrator.domain.RepositoryRef?,
    onRepository: (com.hereliesaz.geministrator.domain.RepositoryRef?) -> Unit,
) {
    val open = draft.attachOpen
    val scope = rememberLoggedScope()
    val pick = { kind: AttachmentKind ->
        scope.launch {
            val picked = attach?.invoke(kind).orEmpty()
            draft.attachments = (draft.attachments + picked).distinct()
            if (picked.isNotEmpty()) draft.attachOpen = false
        }
        Unit
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (open && attach != null) {
            HudAction(stringResource(Res.string.hive_attach_files), { pick(AttachmentKind.Files) }, tag = "world-attach-files")
            HudAction(stringResource(Res.string.hive_attach_photos), { pick(AttachmentKind.Photos) }, tag = "world-attach-photos")
            HudAction(stringResource(Res.string.hive_attach_folder), { pick(AttachmentKind.Folder) }, tag = "world-attach-folder")
        }
    }
    if (repositories != null && (open || repository != null)) RepositoryChooser(repositories, repository, onRepository)
    // Once on it stays in sight, so a goal is never sent with it forgotten.
    if (open || draft.requireReview) DeviceSwitch(
        stringResource(Res.string.hive_require_review), draft.requireReview, "world-require-review", stringResource(Res.string.hive_require_review_detail),
    ) { draft.requireReview = it }
    val files = draft.attachments
    if (files.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
        val names = files.take(3).joinToString { it.name } + if (files.size > 3) " +${files.size - 3}" else ""
        Text(names, style = hudCaps(9), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        HudIconButton(HudGlyph.Close, stringResource(Res.string.hive_attach_clear), { draft.attachments = emptyList() }, tag = "world-attach-clear")
    }
}

/**
 * An ended swarm as a verdict sees it: [approved] is the verdict that stands, null when none has been given;
 * [confidence] is how much there was to go on behind its result (ResultConfidence.kt), null where unknown.
 */
internal data class RunStanding(val approved: Boolean?, val confidence: Int? = null, val guest: GuestStanding? = null)

/** One creature's line in a guest scorer's scoring. */
internal data class GuestLine(val creature: String, val points: Int, val why: String)

/** What a guest scorer made of a swarm, best first, and the verdict that stands on that scoring. */
internal data class GuestStanding(val poor: Boolean, val approved: Boolean?, val lines: List<GuestLine>)

/** The keeper's verdict on an ended swarm, as the chat and Past hives ask for it: how it stands, and giving or changing it. */
internal class RunVerdictActions(
    val standing: suspend (WorkflowRunId) -> RunStanding?,
    val give: suspend (WorkflowRunId, Boolean) -> Boolean,
    /** The swarms a later one has given reason to doubt; read once for a whole list. */
    val doubted: suspend () -> Map<String, String> = { emptyMap() },
    /** Moves when a confidence is written after a standing was read. */
    val scored: Flow<Int> = emptyFlow(),
    /** How the less and the more confident results have held; null when there is nothing to compare. */
    val checked: suspend () -> com.hereliesaz.geministrator.workflow.improvement.ConfidenceChecked? = { null },
    /** The verdict on a guest scorer's scoring of a swarm: its only score. */
    val giveGuest: suspend (WorkflowRunId, Boolean) -> Boolean = { _, _ -> false },
)

/**
 * Two words over the feed once a run has ended: the keeper may say how it did, or just carry on. It asks for nothing, so it
 * raises no badge and opens no closed chat; it is gone once answered.
 */
@Composable
private fun RunVerdictCard(verdict: RunVerdictActions, runId: WorkflowRunId) {
    var asking by remember(runId) { mutableStateOf(false) }
    suspend fun unjudged() = verdict.standing(runId)?.let { it.approved == null } == true
    LaunchedEffect(runId) { asking = unjudged() }
    if (!asking) return
    val scope = rememberLoggedScope()
    val give = { approved: Boolean ->
        // Asked again rather than assumed: it may have been answered in Past hives meanwhile.
        scope.launch { verdict.give(runId, approved); asking = unjudged() }
        Unit
    }
    HudCard {
        HudCaption(stringResource(Res.string.run_verdict_title))
        RunVerdictWords("run-verdict", give)
    }
}

/** The two words of a verdict. */
@Composable
internal fun RunVerdictWords(tag: String, give: (approved: Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(ChatMargins.CONTROL_GAP)) {
        HudAction(stringResource(Res.string.run_verdict_good), { give(true) }, tag = "$tag-good")
        HudAction(stringResource(Res.string.run_verdict_poor), { give(false) }, tag = "$tag-poor")
    }
}

/** What waits on the keeper besides the feed: the platform's asks, an agent's questions, the reviewed plan, and the queen's cards that ask something. */
@Composable
private fun PromptAskCards(
    liveWorkflow: LiveWorkflowPresentation?,
    plan: WorldPlanPrompt?,
    asks: WorldAsks?,
    onQueenSuggestion: (String, Boolean) -> Unit,
    onQueenTakeover: (com.hereliesaz.geministrator.queen.QueenTakeoverRef, Boolean) -> Unit,
) {
    WorldAskCards(asks)
    AgentQuestionCards(liveWorkflow, asks)
    if (plan != null) {
        HudCard {
            PlanDecisionContent(plan.decision, onStart = { plan.answer(true) }, onDecline = { plan.answer(false) }, onResize = { plan.answer(false) })
        }
    }
    // What the queen says that waits on the keeper: nothing changes until one of these is tapped.
    liveWorkflow?.queen?.filter { it.takeover != null || it.suggestion != null }?.forEach { note ->
        HudCard {
            HudCaption(queenTitle(note))
            Text(queenSentence(note), style = noticeStyle)
            Row(horizontalArrangement = Arrangement.spacedBy(ChatMargins.CONTROL_GAP)) {
                note.takeover?.let { takeover ->
                    HudAction(stringResource(Res.string.queen_takeover_approve), { onQueenTakeover(takeover, true) }, tag = "queen-takeover-approve-${note.id}")
                    HudAction(stringResource(Res.string.queen_takeover_decline), { onQueenTakeover(takeover, false) }, tag = "queen-takeover-decline-${note.id}")
                }
                note.suggestion?.let { suggestion ->
                    HudAction(stringResource(Res.string.queen_suggest_accept), { onQueenSuggestion(suggestion.proposalId, true) }, tag = "queen-suggest-accept-${note.id}")
                    HudAction(stringResource(Res.string.queen_suggest_dismiss), { onQueenSuggestion(suggestion.proposalId, false) }, tag = "queen-suggest-dismiss-${note.id}")
                }
            }
        }
    }
}

/**
 * What waits on the keeper, for a desktop window: in a column of its own beside the world (Settings stands there too, as a window of its
 * own), so the chat holds only what was said and the feed. A phone has one column and keeps them in the chat ([WorldPrompts] with
 * `dialogsApart` false). The cards scroll as one in the height the column gives them, so no answer is ever cut off.
 */
@Composable
internal fun WorldPromptDialogs(
    liveWorkflow: LiveWorkflowPresentation?,
    plan: WorldPlanPrompt?,
    asks: WorldAsks?,
    onQueenSuggestion: (String, Boolean) -> Unit,
    onQueenTakeover: (com.hereliesaz.geministrator.queen.QueenTakeoverRef, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The wheel is kept from the world outside the scroll, not by each card: a card inside would take it before the column could scroll.
    Column(modifier.keepWheelFromWorld().scrollWithArrows(), verticalArrangement = Arrangement.spacedBy(ChatMargins.PANEL_GAP)) {
        androidx.compose.runtime.CompositionLocalProvider(LocalWheelKept provides true) {
            PromptAskCards(liveWorkflow, plan, asks, onQueenSuggestion, onQueenTakeover)
        }
    }
}

private val noticeStyle: TextStyle
    @Composable get() = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 15.sp, lineHeight = 22.sp, color = HudInk)

/** The queen's progress line, which is redone at every step: only the newest is worth the log's room. */
private fun com.hereliesaz.geministrator.queen.QueenVoice.isStatus(): Boolean = this in setOf(
    com.hereliesaz.geministrator.queen.QueenVoice.StatusWorking, com.hereliesaz.geministrator.queen.QueenVoice.StatusWorkingClear,
    com.hereliesaz.geministrator.queen.QueenVoice.StatusIdle, com.hereliesaz.geministrator.queen.QueenVoice.StatusIdleClear,
)

/** One thing the queen said, for the log: its stable id, her sentence, and whether it is her one living status. */
private data class QueenSaid(val id: String, val sentence: String, val status: Boolean)

/** The words on a platform note's one link. */
private fun PlatformNoteAction.label() = when (this) {
    PlatformNoteAction.OpenGithubRelease -> Res.string.update_action_open_github
    PlatformNoteAction.OpenPlayStore -> Res.string.update_action_open_play
    PlatformNoteAction.DownloadUpdate -> Res.string.update_action_download
    PlatformNoteAction.OpenInstaller -> Res.string.update_action_open_installer
}
