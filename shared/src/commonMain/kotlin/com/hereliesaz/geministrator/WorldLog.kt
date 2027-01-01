package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.workflow.ArgumentTurn
import com.hereliesaz.geministrator.domain.HallMonitorRole
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.resources.confirm_clear_log
import com.hereliesaz.geministrator.resources.log_repeat_count
import com.hereliesaz.geministrator.resources.log_shorten
import com.hereliesaz.geministrator.resources.log_read_all
import com.hereliesaz.geministrator.resources.log_you
import com.hereliesaz.geministrator.resources.log_open_creature
import com.hereliesaz.geministrator.resources.log_its_card
import com.hereliesaz.geministrator.resources.log_open_sources
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Alignment
import com.hereliesaz.geministrator.resources.affordance_more
import com.hereliesaz.geministrator.resources.affordance_less
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.domain.keeperName
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.log_clear
import com.hereliesaz.geministrator.resources.log_cleared
import com.hereliesaz.geministrator.resources.log_keep_detail
import com.hereliesaz.geministrator.resources.log_reload_detail
import com.hereliesaz.geministrator.resources.log_report
import com.hereliesaz.geministrator.resources.log_report_label
import com.hereliesaz.geministrator.resources.log_reload_label
import com.hereliesaz.geministrator.resources.log_keep_label
import com.hereliesaz.geministrator.resources.log_keep_saved_gone
import com.hereliesaz.geministrator.resources.log_keep_saved_now
import com.hereliesaz.geministrator.resources.log_keep_switch_name
import com.hereliesaz.geministrator.resources.log_section_lead
import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.workflow.SessionActivityKey
import com.hereliesaz.geministrator.workflow.SessionActivityKind
import com.hereliesaz.geministrator.workflow.SessionActivityLine

/**
 * The log: what has been said in the world, in the order it was said, as plain lines over the water. No card, no fill, no edge.
 * Five voices speak in it: you (your own prompts), the agents (what they say as they work), the agents' thought (their reasoning, their steps
 * and what they say to one another), the queen (her own words, set larger), and the app (what it reports: a Source that failed, an install, what
 * happened to a run, the app's own log entries). The voice shows in the type, not in a box.
 */
internal enum class LogVoice { Keeper, Agent, App, Thought, Queen }

/** One line of the log. [speaker] names an agent; the keeper and the app need none. [whole] is the full message when [text] was cut: tap the line to read it. */
internal data class LogLine(
    val voice: LogVoice, val speaker: String?, val text: String, val whole: String? = null,
    /** A line that is one living status: a newer line of the same kind takes its place, so the log is not a column of the same sentence. */
    val living: String? = null,
    /** What the line is about, so the keeper can go there from it. Not kept between sessions (a saved line has none). */
    val target: LogTarget? = null,
    /** Whether the memory layer already holds this line (see [WorldLogKeeping.pending]); said once, never twice. */
    val committed: Boolean = false,
    /** How many times this exact line was said one after another (or, for a line said once per cause, again): shown as a "×3" suffix, never as three lines. */
    val count: Int = 1,
    /** When the line was last said (epoch millis), 0 when it is not known (a saved line from before this was kept). A repeat moves it to the latest. */
    val atEpochMillis: Long = 0L,
    /** The argument this line is a turn of, or null. The chat folds an argument's turns under one row; each is shown whole. */
    val argument: LogArgument? = null,
    /** What kind of notice the line is ([PLATFORM_UPDATE_KIND] for the update notice) and which one, so a notice no longer current can be taken out of the log (see [WorldLog.retire]). Kept between sessions. */
    val kind: String? = null,
    val kindId: String? = null,
)

/** The argument a line is a turn of. [kind] is an [ArgumentKind] name; [names] are who or what it is over, as the keeper reads them. */
internal data class LogArgument(val id: String, val kind: String, val names: List<String>)

/** The kind of the log lines that are the platform's update notice. */
internal const val PLATFORM_UPDATE_KIND = "platform-update"

/** True when [other] says the same thing as this line, whatever its count, stamp or whole text. */
internal fun LogLine.saysSameAs(other: LogLine): Boolean =
    voice == other.voice && speaker == other.speaker && text == other.text && living == other.living && target == other.target &&
        argument == other.argument

/** How far back a line said "once" (see [foldLine]) looks for the same line. */
internal const val LOG_ONCE_WINDOW = 60

/**
 * Puts [line] on [lines] (pure). The same line said again right after itself is not a new line: it becomes the last line with its count
 * raised and the latest stamp. With [once], the same line said anywhere in the last [LOG_ONCE_WINDOW] lines counts the same way, so a
 * failure told once per cause is not told again whatever was said between. A living line takes the place of the one before it.
 * Returns the line that now stands for it.
 */
internal fun foldLine(lines: MutableList<LogLine>, line: LogLine, once: Boolean = false): LogLine {
    val from = if (once) (lines.size - LOG_ONCE_WINDOW).coerceAtLeast(0) else (lines.size - 1).coerceAtLeast(0)
    for (i in lines.size - 1 downTo from) {
        val held = lines[i]
        if (held.saysSameAs(line)) {
            val merged = held.copy(count = held.count + line.count, atEpochMillis = maxOf(held.atEpochMillis, line.atEpochMillis), committed = false)
            lines[i] = merged
            return merged
        }
    }
    if (line.living != null) lines.removeAll { it.living == line.living }
    lines += line
    while (lines.size > LOG_KEEPS) lines.removeAt(0)
    return line
}

/** Where a log line can take the keeper: the creature that said it (its card holds its role's instructions and the Source it works with), or the Sources. */
internal sealed interface LogTarget {
    data class Creature(val id: String) : LogTarget
    data object Sources : LogTarget

    /** A way in the platform gave the line (open a release page, the store): equal when [key] and [label] are, whatever the lambda. */
    class Action(val key: String, val label: String, val onClick: () -> Unit) : LogTarget {
        override fun equals(other: Any?): Boolean = other is Action && other.key == key && other.label == label
        override fun hashCode(): Int = key.hashCode() * 31 + label.hashCode()
    }

    /** The words of the way in, said once for the link under a line. */
    fun label(speaker: String?): String = when (this) {
        is Creature -> "Open ${speaker ?: "its card"}: its Source and instructions"
        Sources -> "Open the Sources"
        is Action -> label
    }
}

/** The two sentences [plainFailure] says itself; the world fills them in the person's language (the log is plain code, outside composition). */
internal class LogWords(val notInShape: String, val tryLater: String) {
    companion object {
        val English = LogWords(
            "The answer was not in a shape the app could use. Try again, or turn another Source on.",
            "Try again later, or turn another Source on.",
        )
    }
}

/**
 * A failure a Source sent back with its answer as raw JSON ("HTTP 429: {"error":{"message":...}}") said plainly: the words before it and the
 * Source's own message, and, for a quota or rate limit, that the swarm can be tried again later. The whole raw text stays for the line's tap to open.
 */
internal fun plainFailure(raw: String, words: LogWords = LogWords.English): String {
    // A model's answer that was not the plan's shape comes back as the parser's own words: said as what it means.
    if (Regex("""is required for type with serial name|JsonDecodingException|Unexpected JSON token""").containsMatchIn(raw)) {
        return words.notInShape
    }
    val brace = raw.indexOf('{')
    if (brace < 0 || !Regex("""HTTP \d{3}:?\s*\{""").containsMatchIn(raw)) return raw
    val message = runCatching {
        val root = kotlinx.serialization.json.Json.parseToJsonElement(raw.substring(brace).trim())
        val error = (root as? kotlinx.serialization.json.JsonObject)?.get("error")
        (((error as? kotlinx.serialization.json.JsonObject)?.get("message")) ?: error)
            ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: return raw
    val head = raw.substring(0, brace).trim().trimEnd(':').replace(Regex("""\s*HTTP \d{3}\s*$"""), "").trimEnd(':', ' ')
    val limited = Regex("""HTTP (429|402)""").containsMatchIn(raw) || message.contains("quota", true) || message.contains("allowance", true)
    val short = if (message.length > 140) message.take(140).substringBeforeLast(' ') + "…" else message
    return (if (head.isBlank()) "" else "$head: ") + short + if (limited) " " + words.tryLater else ""
}

/** The most lines kept; the oldest go first. */
private const val LOG_KEEPS = 1000

/** The longest a line is shown; a longer one is cut at a word and marked, never silently. */
private const val LOG_LINE_CHARS = 360

/** The longest a message is kept whole, for the keeper to open; past it the end is cut and marked. */
private const val LOG_WHOLE_CHARS = 8_000

private fun cleaned(raw: String): String = buildString(raw.length) {
    for (c in raw) append(if (c == '\n' || c == '\t') ' ' else if (c.isISOControl()) "" else c.toString())
}.replace(Regex(" {2,}"), " ").trim()

/** The whole of a message, cleaned as a line is, held to [LOG_WHOLE_CHARS]. */
internal fun logWhole(raw: String): String = cleaned(raw).let { if (it.length <= LOG_WHOLE_CHARS) it else it.take(LOG_WHOLE_CHARS).trimEnd() + "…" }

/** What a line is made of: control characters gone, runs of space folded, the length bounded. */
internal fun logText(raw: String): String {
    val clean = cleaned(raw)
    if (clean.length <= LOG_LINE_CHARS) return clean
    val cut = clean.take(LOG_LINE_CHARS)
    return cut.substring(0, cut.lastIndexOf(' ').takeIf { it > LOG_LINE_CHARS / 2 } ?: cut.length).trimEnd() + "…"
}

internal class WorldLog {
    val lines = mutableStateListOf<LogLine>()

    /** The sentences the log says itself, in the person's language; the world sets them as it draws. */
    var words: LogWords = LogWords.English

    /** The step the keeper has selected in the world (a creature's id), or null: the chat tree opens its node and marks it. */
    var selectedId by mutableStateOf<String?>(null)

    /** Raised each time the keeper taps the Hive crumb ("go to the latest"): the chat tree lets go of what was opened by hand and shows the live node. */
    var latestTick by mutableStateOf(0)

    /** The Hive crumb: back to the live state. */
    fun goLatest() { latestTick++ }

    /** Selects a step in the world (what tapping its row in the chat does); the world sets it, and the selection comes back through [selectedId]. */
    var select: (String) -> Unit = {}

    /** What each agent last said, so a message is logged once however often the run is published. */
    private val heard = mutableMapOf<String, String>()

    /** The session activity lines already logged, by provider run and line id. */
    private val activityHeard = mutableSetOf<String>()

    /** The app journal's entries already seen, and whether the journal's opening contents were. */
    private val journalHeard = mutableSetOf<String>()
    private var journalSeeded = false

    /** The queen's notes already logged, by their stable id. */
    val queenHeard = mutableSetOf<String>()

    /**
     * Takes out of the log every line of [kind] whose id is not [keepId] (all of them when it is null): a notice that is no longer current
     * (a newer version offered, the app updated, an error cleared) disappears from the log, and from the queen's bookkeeping, so it can be said
     * again if it becomes current again. The current line, if the log holds it, is kept. Returns whether anything was removed.
     */
    fun retire(kind: String, keepId: String?): Boolean {
        val gone = lines.filter { it.kind == kind && it.kindId != keepId }
        if (gone.isEmpty()) return false
        lines.removeAll { it.kind == kind && it.kindId != keepId }
        gone.forEach { it.kindId?.let(queenHeard::remove) }
        return true
    }

    /** Whether the log already holds the line of [kind] with [kindId] (one put back from a saved log counts). */
    fun holds(kind: String, kindId: String): Boolean = lines.any { it.kind == kind && it.kindId == kindId }

    /** Gives the line of [kind] with [kindId] its way in again when it has none (a line put back from a saved log). */
    fun relink(kind: String, kindId: String, target: LogTarget) {
        for (i in lines.indices) if (lines[i].kind == kind && lines[i].kindId == kindId && lines[i].target == null) lines[i] = lines[i].copy(target = target)
    }

    /** Marks the lines equal to [done] as held by the memory layer; the saved copy then says so. */
    fun markCommitted(done: Collection<LogLine>) {
        val set = done.toHashSet()
        for (i in lines.indices) if (!lines[i].committed && lines[i] in set) lines[i] = lines[i].copy(committed = true)
    }

    /** Puts back lines saved by [WorldLogKeeping] (the oldest first), ahead of anything already said. */
    fun restore(saved: List<LogLine>) {
        if (saved.isEmpty()) return
        lines.addAll(0, saved)
        while (lines.size > LOG_KEEPS) lines.removeAt(0)
    }

    /** Adds a line, unless it is empty; one that says what the last line said (or, with [once], what any of the recent lines said) raises that line's count instead. */
    fun add(voice: LogVoice, text: String, speaker: String? = null, living: String? = null, target: LogTarget? = null, once: Boolean = false, kind: String? = null, kindId: String? = null) {
        val plain = plainFailure(text, words)
        val clean = logText(plain)
        if (clean.isEmpty()) return
        // Where the failure was said plainly, tapping the line opens the Source's own words.
        val line = LogLine(voice, speaker, clean, logWhole(text).takeIf { it != clean }, living, target, atEpochMillis = clock(), kind = kind, kindId = kindId)
        foldLine(lines, line, once)
    }

    /** What time it is, for the stamp of a line; a test sets its own. */
    internal var clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() }

    /** The keeper's prompt, once: a run that is opened later brings its own objective, which the launch already logged. */
    fun keeperSaid(prompt: String) {
        val clean = logText(prompt)
        if (clean.isNotEmpty() && lines.none { it.voice == LogVoice.Keeper && it.text == clean }) add(LogVoice.Keeper, clean)
    }

    /** What the agents of [presentation] are saying now that they were not saying before: their progress and the questions they ask. */
    fun agentsSaid(presentation: LiveWorkflowPresentation?) {
        presentation ?: return
        val roles = presentation.roles.associateBy { it.id }
        for (task in presentation.definition.tasks) {
            val taskRun = presentation.run.taskRuns[task.id] ?: continue
            val speaker = (taskRun.assignedRoleId ?: task.roleId)?.let(roles::get)?.keeperName() ?: task.name
            listOfNotNull(taskRun.progressMessage, taskRun.keeperQuestion?.let(::questionText)).forEachIndexed { slot, message ->
                val key = "${presentation.run.id.value}/${task.id.value}/$slot"
                val clean = logText(message)
                if (clean.isNotEmpty() && heard[key] != clean) {
                    heard[key] = clean
                    add(LogVoice.Agent, clean, speaker, target = LogTarget.Creature(task.id.value))
                }
            }
        }
    }

    /** Every session's thinking, steps and peer-message events not yet logged, oldest first. A step an agent already reported as its progress is not said twice. */
    fun activitySaid(feeds: Map<SessionActivityKey, List<SessionActivityLine>>, presentation: LiveWorkflowPresentation?) {
        presentation ?: return
        val roles = presentation.roles.associateBy { it.id }
        val tasks = presentation.definition.tasks.associateBy { it.id }
        val runs = presentation.run.taskRuns.values.associateBy { it.id }
        feeds.flatMap { (key, lines) ->
            val taskRun = runs[key.taskRunId] ?: return@flatMap emptyList()
            val speaker = (taskRun.assignedRoleId ?: tasks[taskRun.taskDefinitionId]?.roleId)?.let(roles::get)?.keeperName() ?: tasks[taskRun.taskDefinitionId]?.name
            lines.map { Triple(key, it, speaker to taskRun.taskDefinitionId.value) }
        }.sortedWith(compareBy({ it.second.atEpochMillis }, { it.first.providerRunId.value }, { it.second.id })).forEach { (key, line, who) ->
            val (speaker, taskId) = who
            if (!activityHeard.add("${key.providerRunId.value}/${line.id}")) return@forEach
            if (line.kind == SessionActivityKind.Progress && heard.containsValue(logText(line.text))) return@forEach
            add(if (line.kind == SessionActivityKind.Progress) LogVoice.Agent else LogVoice.Thought, line.text, speaker, target = LogTarget.Creature(taskId))
        }
    }

    /** The argument turns already logged, by their id in the feed. */
    private val arguedTurns = mutableSetOf<Long>()

    /**
     * The turns of [presentation]'s arguments not yet logged, each whole. An argument stands under one creature (where its first
     * turn put it) or under the queen. The calls that make these words bank them to memory where they are made, so the lines are
     * marked held and the log's own banking never adds them again.
     */
    fun argumentsSaid(turns: List<ArgumentTurn>, presentation: LiveWorkflowPresentation?) {
        presentation ?: return
        val runId = presentation.run.id.value
        val roles = (BuiltInRoles.all + HallMonitorRole.definition + presentation.roles).associateBy { it.id.value }
        fun name(role: String) = roles[role]?.keeperName() ?: role
        for (turn in turns) {
            if (turn.runId != runId || !arguedTurns.add(turn.id)) continue
            val argument = LogArgument("$runId/${turn.argument}", turn.kind.name, turn.about.map(::name))
            val first = lines.firstOrNull { it.argument?.id == argument.id }
            val target = if (first != null) first.target else turn.under?.let { role ->
                presentation.definition.tasks.lastOrNull { task ->
                    (presentation.run.taskRuns[task.id]?.assignedRoleId ?: task.roleId)?.value == role
                }?.let { LogTarget.Creature(it.id.value) }
            }
            lines.add(
                LogLine(
                    if (turn.speaker == BuiltInRoles.Orchestrator.id.value) LogVoice.Queen else LogVoice.Agent,
                    name(turn.speaker), turn.text, target = target, committed = true, atEpochMillis = turn.atEpochMillis,
                    argument = argument,
                ),
            )
            while (lines.size > LOG_KEEPS) lines.removeAt(0)
        }
    }

    /** The run events already said, by run and event, and the runs seen before. */
    private val eventsHeard = mutableSetOf<String>()

    /** The reason each step's last event gave, so the next event with the same one does not say it again (an approval asked and an escalation, for one failure). */
    private val reasonsSaid = mutableMapOf<String, String>()
    private val eventRunsSeen = mutableSetOf<String>()

    /** The causes (run and reason) already told in full. */
    private val causesSaid = mutableSetOf<String>()

    /**
     * What happened to the run that a person needs, as the events record it (the same words as the run's event journal): a failure with its
     * reason, a retry, an escalation, an approval asked or given, a policy refusal, the run's end. Routine bookkeeping (a step becoming ready,
     * an executor assigned, a start, usage, a step done) stays in the journal. A run already over when first seen is not replayed.
     */
    fun eventsSaid(events: List<com.hereliesaz.geministrator.events.WorkflowEvent>, presentation: LiveWorkflowPresentation?) {
        presentation ?: return
        val runId = presentation.run.id.value
        val over = presentation.run.status in setOf(
            com.hereliesaz.geministrator.domain.WorkflowRunStatus.Completed,
            com.hereliesaz.geministrator.domain.WorkflowRunStatus.Failed,
            com.hereliesaz.geministrator.domain.WorkflowRunStatus.Cancelled,
        )
        val first = eventRunsSeen.add(runId)
        val roles = presentation.roles.associateBy { it.id }
        val tasks = presentation.definition.tasks.associateBy { it.id }
        for (event in events.sortedBy { it.occurredAtEpochMillis }) {
            val words = com.hereliesaz.geministrator.log.RunEventWords.wordsOf(event) ?: continue
            val text = com.hereliesaz.geministrator.control.ControlRedaction.scrub(words)
            if (!eventsHeard.add("$runId/${event.occurredAtEpochMillis}/$text")) continue
            if (first && over) continue
            val task = com.hereliesaz.geministrator.log.RunEventWords.taskOf(event)?.let(tasks::get)
            val speaker = task?.let { (presentation.run.taskRuns[it.id]?.assignedRoleId ?: it.roleId)?.let(roles::get)?.keeperName() ?: it.name }
            val retry = event is com.hereliesaz.geministrator.events.RetryScheduled
            // A retry's attempt number and wait change each time: the newest retry of a step takes the place of the last, instead of a column of them.
            add(
                LogVoice.App, withoutRepeatedReason(runId, task?.id?.value ?: runId, text), speaker,
                living = if (retry) "retry/$runId/${task?.id?.value.orEmpty()}" else null,
                target = task?.let { LogTarget.Creature(it.id.value) },
                once = true,
            )
        }
    }

    /** [text] ("Label: reason") with its reason said as "the same reason" when [step]'s last event gave exactly it. */
    private fun withoutRepeatedReason(runId: String, step: String, text: String): String {
        val at = text.indexOf(": ")
        if (at <= 0) return text
        val label = text.substring(0, at)
        val reason = text.substring(at + 2)
        if (reason.isBlank()) return text
        // A cause is told once per run: the same reason on any step, not only on the step it was first said for, is said as "the same reason".
        val repeated = reasonsSaid[step] == reason || !causesSaid.add("$runId/$reason")
        reasonsSaid[step] = reason
        return if (repeated) "$label (the same reason)" else text
    }

    /**
     * The app's own journal ([com.hereliesaz.geministrator.log.AppLog]): what it recorded since the world opened, each entry once, as "tag: message".
     * The first look only learns what the journal already held, so a long history is not poured into the log when it opens.
     */
    fun appLogged(journal: List<com.hereliesaz.geministrator.log.LogLine>) {
        val seeding = !journalSeeded
        journalSeeded = true
        for (entry in journal) {
            if (!journalHeard.add("${entry.atEpochMillis}/${entry.scope}/${entry.text}") || seeding) continue
            add(LogVoice.App, if (entry.scope.isBlank()) entry.text else "${entry.scope}: ${entry.text}", once = true)
        }
    }

    /** The words of a question an agent asked the keeper: its first line, which is the question; the rest is markup for the card. */
    private fun questionText(stored: String): String = stored.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
}

/**
 * Every line said, oldest first, so the log does not keep a box of its own (the chat scrolls, see WorldPrompts). It is the
 * tree of what was said, grouped under the queen and the steps of [presentation] as the world draws them ([ChatTreeView]); the mailbox link filters it (see [chatFilter]).
 */
@Composable
internal fun WorldLogView(log: WorldLog, modifier: Modifier = Modifier, presentation: LiveWorkflowPresentation? = null) {
    // A line with nothing in it (no text and no whole message) is not drawn: it would be a speaker and a bare Report link over empty space.
    val visible = log.lines.filter { it.text.isNotBlank() || !it.whole.isNullOrBlank() }
    if (visible.isEmpty()) return
    val mailbox = LocalWorldMailbox.current
    val place = LocalWorldPlace.current
    val follow: (LogTarget) -> Unit = { target ->
        when (target) {
            is LogTarget.Creature -> { place?.open = null; mailbox?.pick?.invoke(target.id) }
            LogTarget.Sources -> place?.openEvolve(SettingsSection.Sources)
            is LogTarget.Action -> target.onClick()
        }
    }
    ChatTreeView(log, visible, presentation, follow, modifier)
}

/**
 * One line's words and what hangs from it. [hideSpeaker] is the name of the node the line stands under in the chat tree: a line by that speaker does
 * not say it again. The way to a creature is the node's own row in the tree, so the line does not offer it again.
 */
@Composable
internal fun LogLineContent(line: LogLine, whole: Boolean, onToggleWhole: () -> Unit, follow: (LogTarget) -> Unit, hideSpeaker: String?) {
    val reportOutput = LocalAiOutputReport.current
    (line.speaker ?: if (line.voice == LogVoice.Keeper) stringResource(Res.string.log_you) else null)?.takeUnless { hideSpeaker != null && it.equals(hideSpeaker, ignoreCase = true) }?.let { who -> Text(who.uppercase(), style = hudCaps(10).copy(shadow = readable)) }
    val full = line.whole
    val times = if (line.count > 1) " " + stringResource(Res.string.log_repeat_count, line.count) else ""
    if (full == null) Paragraphs(line.text + times, lineStyle(line.voice))
    else {
        Paragraphs((if (whole) full else line.text) + times, lineStyle(line.voice))
        Text(
            stringResource(if (whole) Res.string.affordance_less else Res.string.affordance_more).uppercase(), style = hudCaps(10, HudInk).copy(shadow = readable),
            modifier = Modifier.tappable(onToggleWhole, label = stringResource(if (whole) Res.string.log_shorten else Res.string.log_read_all)).padding(vertical = 10.dp).testTag("log-more"),
        )
    }
    // What a creature said is AI-generated: where the build offers a way to report offensive output (Google Play asks for one), it is here.
    if (reportOutput != null && (line.voice == LogVoice.Agent || line.voice == LogVoice.Thought || line.argument != null)) {
        val reportLabel = stringResource(Res.string.log_report_label)
        Text(
            stringResource(Res.string.log_report).uppercase(), style = hudCaps(10).copy(shadow = readable),
            modifier = Modifier.tappable({ reportOutput(AiOutputReport(line.speaker, (line.target as? LogTarget.Creature)?.id, line.whole ?: line.text)) }, label = reportLabel)
                .padding(vertical = 10.dp).testTag("log-report"),
        )
    }
    // Whatever the line is about is one tap away: the Sources, or a way the platform gave (a creature's own way is its row in the chat tree).
    line.target?.takeUnless { it is LogTarget.Creature }?.let { target ->
        Text(
            target.localLabel(line.speaker).uppercase(), style = hudCaps(10, HudInk).copy(shadow = readable),
            modifier = Modifier.tappable({ follow(target) }, label = target.localLabel(line.speaker)).padding(vertical = 10.dp).testTag("log-link"),
        )
    }
}

/**
 * Every margin of the chat, once. The log panel, the prompt box and the Rest/Stop footer stand in one column: [OUTER] from the screen's edge on
 * left, right, top (under the HUD's band) and bottom, [PANEL_GAP] between them, [INNER] between each one's own edge and what is in it, and
 * [CONTROL_GAP] between the controls of a row. The bottom is the one-bottom-edge number's own 16dp: only the mechanism there ([promptsBottomInsets]) sets it.
 */
internal object ChatMargins {
    /** From the screen's left, right, top (below `hudBandTop`) and bottom edge to the log panel, the prompt box and the footer. */
    val OUTER = 16.dp

    /** Between a panel's edge and its text, each side: a dialog's own padding. */
    val INNER = DIALOG_PAD

    /** Between the log panel, the box and the footer, and between the cards inside the panel. */
    val PANEL_GAP = 8.dp

    /** Between the controls of a row (Rest, Stop, the send glyph). */
    val CONTROL_GAP = 8.dp

    /** What one level of depth adds to the left of a tree node's lines and children; the guide line stands half of it in. */
    val INDENT = 16.dp

    /** Where the panels' left and right edges stand in a column [width] wide, as (left, right): the same for all of them. */
    fun edges(width: Float): Pair<Float, Float> = OUTER.value to (width - OUTER.value).coerceAtLeast(OUTER.value)

    /** The least y the log panel's top may stand at under a HUD band that ends at [bandBottom]. */
    fun topFloor(bandBottom: Float): Float = bandBottom + OUTER.value

    /** How far the box's bottom edge stands above the bottom edge of what is under it: [OUTER], whatever the chat or the keyboard is doing. */
    fun bottomGap(): Float = OUTER.value
}

/** The spacing of the chat log: room between messages and a visible gap between paragraphs; the side margins are [ChatMargins]'. */
internal object ChatSpacing {
    /** Above and below each message (the divider sits between two of them). */
    val ENTRY_PADDING = 16.dp

    /** Between the paragraphs of one message. */
    val PARAGRAPH_GAP = 12.dp

    /** [text] as its paragraphs: split at every line break, blank pieces dropped and trailing space trimmed, so a message with blank lines in it never draws empty rows. */
    fun paragraphsOf(text: String): List<String> = text.split('\n').map { it.trimEnd() }.filter { it.isNotBlank() }
}

/** [text] set as separate paragraphs with a visible gap between them. */
@Composable
internal fun Paragraphs(text: String, style: TextStyle) {
    val parts = ChatSpacing.paragraphsOf(text)
    if (parts.size <= 1) { Text(parts.firstOrNull() ?: text, style = style); return }
    Column(verticalArrangement = Arrangement.spacedBy(ChatSpacing.PARAGRAPH_GAP)) { parts.forEach { Text(it, style = style) } }
}

/** The tallest the log stands; what the keeper must decide is never pushed off the screen by what was said. */
private val LOG_MAX_HEIGHT = 200.dp

internal val readable = Shadow(TextShadowInk, Offset(0f, 1f), 12f)

@Composable
private fun lineStyle(voice: LogVoice): TextStyle = when (voice) {
    // The keeper's own words: italic serif, as the prompt field sets them.
    LogVoice.Keeper -> TextStyle(fontFamily = hudSerif(italic = true), fontSize = 17.sp, lineHeight = 24.sp, color = HudInk, shadow = readable)
    // The queen speaks larger than the app and the agents, in the serif, and in full ink.
    LogVoice.Queen -> TextStyle(fontFamily = hudSerif(FontWeight.Normal), fontSize = 18.sp, lineHeight = 26.sp, color = HudInk, shadow = readable)
    LogVoice.Agent -> TextStyle(fontFamily = AzphaltFonts.text, fontSize = 15.sp, lineHeight = 22.sp, color = HudInk, shadow = readable)
    // The app speaks quietly: dim, set in the same serif as the HUD's labels.
    LogVoice.App -> TextStyle(fontFamily = hudSerif(FontWeight.Normal), fontSize = 15.sp, lineHeight = 22.sp, color = HudDim, shadow = readable)
    // Thought is overheard: dim italic, smaller than what they say aloud.
    LogVoice.Thought -> TextStyle(fontFamily = hudSerif(italic = true), fontSize = 14.sp, lineHeight = 20.sp, color = HudDim, shadow = readable)
}

/** The log the world is showing, for the setting that keeps or clears it. */
internal val LocalWorldLog = androidx.compose.runtime.staticCompositionLocalOf<WorldLog?> { null }

/**
 * Whether the log outlives the app (Settings › Log), and the saved copy. Off by default: the log holds the keeper's own prompts and what the agents said,
 * and a saved copy puts them on this device, unencrypted, in the app's private settings. When on, the last [KEPT_LINES] lines are saved a moment after
 * they change and put back the next time the world opens; turning it off deletes the saved copy. Only the log's own lines are kept, never a run.
 */
internal object WorldLogKeeping {
    private const val KEEP_KEY = "log.keep"
    private const val SAVED_KEY = "log.saved"

    /** The most lines saved; the log itself holds more while the app is open. */
    const val KEPT_LINES = 200

    /** The longest whole message saved with a line; past it the end is cut and marked. */
    const val KEPT_WHOLE_CHARS = 1_500

    /** The longest turn of an argument saved; past it the end is cut and marked. */
    const val KEPT_TURN_CHARS = 8_000

    internal var store: DurableUiStateStore = DurableUiState.store

    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    @kotlinx.serialization.Serializable
    private class Saved(val voice: String, val speaker: String? = null, val text: String, val whole: String? = null, val living: String? = null, val committed: Boolean = false, val count: Int = 1, val at: Long = 0L, val kind: String? = null, val kindId: String? = null, val argument: String? = null, val argumentKind: String? = null, val argumentNames: List<String> = emptyList())

    val keeping: Boolean get() = store.getBoolean(KEEP_KEY) == true

    fun setKeeping(on: Boolean) {
        store.putBoolean(KEEP_KEY, on)
        if (!on) clearSaved()
    }

    fun clearSaved() = store.remove(SAVED_KEY)

    /** The lines of [log] that would be saved: the last [KEPT_LINES], each whole message held to [KEPT_WHOLE_CHARS]. */
    fun encode(lines: List<LogLine>): String = json.encodeToString(
        kotlinx.serialization.builtins.ListSerializer(Saved.serializer()),
        lines.takeLast(KEPT_LINES).map { line ->
            fun held(text: String, most: Int) = if (text.length <= most) text else text.take(most).trimEnd() + "…"
            val text = if (line.argument == null) line.text else held(line.text, KEPT_TURN_CHARS)
            Saved(
                line.voice.name, line.speaker, text, line.whole?.let { held(it, KEPT_WHOLE_CHARS) }, line.living, line.committed,
                line.count, line.atEpochMillis, line.kind, line.kindId, line.argument?.id, line.argument?.kind, line.argument?.names.orEmpty(),
            )
        },
    )

    /** The lines in [raw]; none for anything that is not what [encode] wrote (a damaged copy is ignored, never half-read). */
    fun decode(raw: String?): List<LogLine> = raw?.let {
        runCatching {
            json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Saved.serializer()), it).mapNotNull { saved ->
                val voice = LogVoice.entries.firstOrNull { v -> v.name == saved.voice } ?: return@mapNotNull null
                val argument = saved.argument?.let { id -> saved.argumentKind?.let { LogArgument(id, it, saved.argumentNames) } }
                LogLine(voice, saved.speaker, saved.text, saved.whole, saved.living, committed = saved.committed, count = saved.count.coerceAtLeast(1), atEpochMillis = saved.at, kind = saved.kind, kindId = saved.kindId, argument = argument)
            }
        }.getOrNull()
    }.orEmpty()

    private const val RELOAD_KEY = "log.reload"

    /** The step the setting takes: none, or this many of the saved lines. */
    val RELOAD_CHOICES = listOf(0, 25, 50, 100, KEPT_LINES)

    /** How many of the saved lines are put back when the app opens (Settings › Log): all of them until it is set. */
    val reloadLines: Int get() = store.getString(RELOAD_KEY)?.toIntOrNull()?.coerceIn(0, KEPT_LINES) ?: KEPT_LINES

    fun setReloadLines(count: Int) = store.putString(RELOAD_KEY, count.coerceIn(0, KEPT_LINES).toString())

    /** The next choice after [current] (the first again after the last), for the button that steps through them. */
    fun nextReloadChoice(current: Int): Int = RELOAD_CHOICES.firstOrNull { it > current } ?: RELOAD_CHOICES.first()

    /** The lines of [saved] the memory layer does not hold yet. */
    fun pending(saved: List<LogLine>): List<LogLine> = saved.filter { !it.committed }

    /** [lines] as one note for the memory layer: who said it, then what. */
    fun noteFor(lines: List<LogLine>): String = lines.joinToString("\n") { line ->
        val who = line.speaker ?: when (line.voice) { LogVoice.Keeper -> "User"; LogVoice.App -> "App"; else -> line.voice.name }
        "$who: ${line.text}"
    }

    /**
     * What to put back of [saved]: the last [reloadLines] lines, and any line the memory layer does not hold yet however far back (so a line
     * left out of the chat is never also left out of memory). Everything is held once [saved] has been committed, so then it is the last [reloadLines].
     */
    fun toReload(saved: List<LogLine>, reloadLines: Int = this.reloadLines): List<LogLine> =
        saved.filterIndexed { i, line -> i >= saved.size - reloadLines || !line.committed }

    /**
     * Writes every saved line the memory layer does not hold yet to it as one note (through [commit], which says whether it was taken), and
     * returns [saved] with those lines marked held. Unchanged when there is nothing to write or [commit] refuses.
     */
    suspend fun commitPending(saved: List<LogLine>, commit: suspend (String) -> Boolean): List<LogLine> {
        val waiting = pending(saved)
        if (waiting.isEmpty() || !commit(noteFor(waiting))) return saved
        return saved.map { it.copy(committed = true) }
    }

    /** What to put back at start-up: the saved lines when the log is kept, else none. */
    fun saved(): List<LogLine> = if (keeping) decode(store.getString(SAVED_KEY)) else emptyList()

    /** Saves [lines] when the log is kept (and does nothing when it is not, so nothing is written behind a switch that is off). */
    fun save(lines: List<LogLine>) {
        if (keeping) store.putString(SAVED_KEY, encode(lines))
    }
}

/** Settings › Log: keep the log between sessions, and clear it. Said plainly, because what it saves is the keeper's own words. */
@Composable
internal fun LogSection() {
    val log = LocalWorldLog.current
    var keep by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(WorldLogKeeping.keeping) }
    var said by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var cleared by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val dim = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim)
    // Resolved here: the switch's handler is not composable.
    val savedNow = stringResource(Res.string.log_keep_saved_now)
    val savedGone = stringResource(Res.string.log_keep_saved_gone)
    val clearedWord = stringResource(Res.string.log_cleared)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(Res.string.log_section_lead), style = dim)
        SectionItem { androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(stringResource(Res.string.log_keep_label), style = TextStyle(fontFamily = hudSerif(), fontSize = 18.sp, color = HudInk), modifier = Modifier.weight(1f))
            HudSwitch(keep, {
                keep = it
                WorldLogKeeping.setKeeping(it)
                // Turned on, what is shown now is saved at once; turned off, the saved copy is gone.
                if (it) log?.let { shown -> WorldLogKeeping.save(shown.lines.toList()) }
                said = if (it) savedNow else savedGone
            }, stringResource(Res.string.log_keep_switch_name), tag = "log-keep")
        } }
        said?.let { Text(it, style = hudCaps(10)) }
        Text(stringResource(Res.string.log_keep_detail, WorldLogKeeping.KEPT_LINES), style = dim)
        var reload by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(WorldLogKeeping.reloadLines) }
        HudAction(stringResource(Res.string.log_reload_label, reload), {
            reload = WorldLogKeeping.nextReloadChoice(reload)
            WorldLogKeeping.setReloadLines(reload)
        }, glyph = HudGlyph.Link, tag = "log-reload")
        Text(stringResource(Res.string.log_reload_detail), style = dim)
        ConfirmAction(stringResource(Res.string.log_clear), stringResource(Res.string.confirm_clear_log), "log-clear", glyph = HudGlyph.Close) {
            log?.lines?.clear()
            WorldLogKeeping.clearSaved()
            cleared = true
        }
        if (cleared) Text(clearedWord, style = hudCaps(10))
    }
}

/** [LogTarget.label] in the person's language: the words of the way in, said once for the link under a line. */
@androidx.compose.runtime.Composable
internal fun LogTarget.localLabel(speaker: String?): String = when (this) {
    is LogTarget.Creature -> stringResource(Res.string.log_open_creature, speaker ?: stringResource(Res.string.log_its_card))
    LogTarget.Sources -> stringResource(Res.string.log_open_sources)
    is LogTarget.Action -> label
}
