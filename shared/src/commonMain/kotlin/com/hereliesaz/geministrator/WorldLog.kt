package com.hereliesaz.geministrator

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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

/**
 * The log: what has been said in the world, in the order it was said, as plain lines over the water. No card, no fill, no edge.
 * Three voices speak in it: the keeper (their own prompts), the agents (what they say as they work), and the app (what it reports:
 * a Source that failed, a run that ended, the queen's own words). The voice shows in the type, not in a box.
 */
internal enum class LogVoice { Keeper, Agent, App }

/** One line of the log. [speaker] names an agent; the keeper and the app need none. [whole] is the full message when [text] was cut: tap the line to read it. */
internal data class LogLine(val voice: LogVoice, val speaker: String?, val text: String, val whole: String? = null, /** A line that is one living status: a newer line of the same kind takes its place, so the log is not a column of the same sentence. */ val living: String? = null)

/**
 * A failure a Source sent back with its answer as raw JSON ("HTTP 429: {"error":{"message":...}}") said plainly: the words before it and the
 * Source's own message, and, for a quota or rate limit, that the swarm can be tried again later. The whole raw text stays for the line's tap to open.
 */
internal fun plainFailure(raw: String): String {
    // A model's answer that was not the plan's shape comes back as the parser's own words: said as what it means.
    if (Regex("""is required for type with serial name|JsonDecodingException|Unexpected JSON token""").containsMatchIn(raw)) {
        return "The answer was not in a shape the app could use. Try again, or turn another Source on."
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
    return (if (head.isBlank()) "" else "$head: ") + short + if (limited) " Try again later, or turn another Source on." else ""
}

/** The most lines kept; the oldest go first. */
private const val LOG_KEEPS = 60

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

    /** What each agent last said, so a message is logged once however often the run is published. */
    private val heard = mutableMapOf<String, String>()

    /** The queen's notes already logged, by their stable id. */
    val queenHeard = mutableSetOf<String>()

    /** Adds a line, unless it is empty or says exactly what the last line said. */
    fun add(voice: LogVoice, text: String, speaker: String? = null, living: String? = null) {
        val plain = plainFailure(text)
        val clean = logText(plain)
        if (clean.isEmpty()) return
        // Where the failure was said plainly, tapping the line opens the Source's own words.
        val line = LogLine(voice, speaker, clean, logWhole(text).takeIf { it != clean }, living)
        if (lines.lastOrNull() == line) return
        if (living != null) lines.removeAll { it.living == living }
        lines += line
        while (lines.size > LOG_KEEPS) lines.removeAt(0)
    }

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
                    add(LogVoice.Agent, clean, speaker)
                }
            }
        }
    }

    /** The words of a question an agent asked the keeper: its first line, which is the question; the rest is markup for the card. */
    private fun questionText(stored: String): String = stored.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
}

/** The last [shown] lines, the older ones fading toward the top. Text only: where a line needs reading against the water, it carries its own shadow. */
@Composable
internal fun WorldLogView(log: WorldLog, modifier: Modifier = Modifier, shown: Int = 7) {
    val visible = log.lines.takeLast(shown)
    if (visible.isEmpty()) return
    // A line that was cut opens to the whole message when tapped, and shuts when tapped again.
    var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<LogLine?>(null) }
    // Bounded, so the controls below it always have room (a phone can hold only so many wrapped lines); it rests on the newest line
    // and scrolls back to the older ones.
    Column(
        // A scrim under the words, darkest at the bottom where the newest line is: a shadow alone lost them over a bright creature or the
        // memory network (seen on a phone).
        modifier.heightIn(max = LOG_MAX_HEIGHT)
            .drawBehind { drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3041416)))) }
            .verticalScroll(rememberScrollState(), reverseScrolling = true).padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        visible.forEachIndexed { index, line ->
            // Newest at the bottom, full strength; each step back is dimmer.
            val fade = .6f + .4f * ((index + 1).toFloat() / visible.size)
            Column(Modifier.alpha(fade)) {
                (line.speaker ?: if (line.voice == LogVoice.Keeper) "You" else null)?.let { Text(it.uppercase(), style = hudCaps(10).copy(shadow = readable)) }
                val whole = line.whole
                if (whole == null) Text(line.text, style = lineStyle(line.voice))
                else Text(
                    if (open == line) whole else line.text, style = lineStyle(line.voice),
                    modifier = Modifier.clickable(onClickLabel = if (open == line) "Shorten this message" else "Read all of this message") { open = if (open == line) null else line },
                )
            }
        }
    }
}

/** The tallest the log stands; what the keeper must decide is never pushed off the screen by what was said. */
private val LOG_MAX_HEIGHT = 200.dp

private val readable = Shadow(Color(0xF2000000), Offset(0f, 1f), 12f)

@Composable
private fun lineStyle(voice: LogVoice): TextStyle = when (voice) {
    // The keeper's own words: italic serif, as the prompt field sets them.
    LogVoice.Keeper -> TextStyle(fontFamily = hudSerif(italic = true), fontSize = 17.sp, lineHeight = 24.sp, color = HudInk, shadow = readable)
    LogVoice.Agent -> TextStyle(fontFamily = AzphaltFonts.text, fontSize = 15.sp, lineHeight = 22.sp, color = HudInk, shadow = readable)
    // The app speaks quietly: dim, set in the same serif as the HUD's labels.
    LogVoice.App -> TextStyle(fontFamily = hudSerif(FontWeight.Normal), fontSize = 15.sp, lineHeight = 22.sp, color = HudDim, shadow = readable)
}
