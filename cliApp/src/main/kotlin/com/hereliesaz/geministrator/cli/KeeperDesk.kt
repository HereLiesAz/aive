package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.mcpbridge.ControlTransport
import com.hereliesaz.geministrator.mcpbridge.ControlUnreachable
import java.util.concurrent.BlockingQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/*
 * `aive desk`: the keeper desk for the headless engine (docs/MCP.md, "A desk for the headless engine").
 *
 * `aive serve` has no screen, so the tie-in tools could only answer "unavailable". This is the screen: a plain terminal view of what waits
 * for you (what hosts asked for, sessions asking to join as a role, role kits to put in a checkout, creatures waiting for approval), and one
 * key to answer each. It talks to the running engine over the same authenticated loopback control API as `aive status`, with the desk
 * credential the engine keeps beside its token. The view, the keys and the drawing below are pure, so they are tested without a terminal.
 */

enum class DeskKind(val label: String) { Request("Asked of you"), Approval("Waiting for your approval"), Session("Working with you now") }

/** One thing on the desk, said in plain words. [lines] are host-written text, shown as quoted material and never as commands. */
data class DeskItem(
    val kind: DeskKind,
    val id: String,
    val title: String,
    val lines: List<String>,
    /** For an approval: the run and creature to approve. */
    val runId: String? = null,
    val creatureId: String? = null,
)

data class DeskView(
    val attached: Boolean,
    val items: List<DeskItem>,
    val recent: List<String>,
    val declineAfterSeconds: Long?,
)

/** Reads the engine's desk answer. Unknown or malformed parts are left out rather than guessed. */
object DeskParser {
    fun parse(result: JsonObject): DeskView {
        val requests = (result["requests"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = o.text("id") ?: return@mapNotNull null
            DeskItem(
                DeskKind.Request, id, o.text("title").orEmpty().ifBlank { o.text("kind").orEmpty() },
                listOfNotNull(o.text("kind")?.let { "It is asking for: $it." }) + (o["lines"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            )
        }
        val gates = ((result["approvals"] as? JsonObject)?.get("gates") as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val run = o.text("runId") ?: return@mapNotNull null
            val creature = o.text("creatureId") ?: return@mapNotNull null
            DeskItem(DeskKind.Approval, "$run/$creature", "A creature is waiting for your approval", listOfNotNull(o.text("reason")?.takeIf { it.isNotBlank() }, "Run $run, creature $creature."), run, creature)
        }
        val sessions = (result["sessions"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = o.text("id") ?: return@mapNotNull null
            // A session still waiting for the person is already listed as a request; only active ones are listed here.
            if (o.text("state") == "waiting_for_you") return@mapNotNull null
            DeskItem(
                DeskKind.Session, id, "${o.text("label").orEmpty()}, working as ${o.text("role").orEmpty()}",
                listOfNotNull("It took ${o["tasksTaken"].num()} steps and sent ${o["resultsSent"].num()} results.", o.text("kit")?.let { "Role kit: $it" }),
            )
        }
        val declineAfter = (result["declineAfterSeconds"] as? JsonPrimitive)?.longOrNull
        return DeskView(
            attached = (result["attached"] as? JsonPrimitive)?.booleanOrNull == true,
            items = requests + gates + sessions,
            recent = (result["recent"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            declineAfterSeconds = declineAfter,
        )
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonElement?.num(): String = (this as? JsonPrimitive)?.contentOrNull ?: "0"
}

enum class DeskKey { Up, Down, Allow, Decline, Remove, Confirm, Quit, Refresh, Other, End }

/** What a key asks the desk to do once it has been confirmed. */
sealed interface DeskAction {
    data class Answer(val id: String, val yes: Boolean) : DeskAction
    data class RemoveSession(val id: String) : DeskAction
    data class Approve(val runId: String, val creatureId: String) : DeskAction
    data object Quit : DeskAction
}

data class DeskState(
    val view: DeskView = DeskView(false, emptyList(), emptyList(), null),
    val selected: Int = 0,
    /** An action waiting for a confirming key; any other key cancels it. */
    val confirming: DeskAction? = null,
    val message: String = "",
)

object DeskKeys {
    /** Maps one typed character (or an escape sequence's last letter) to a key. */
    fun fromChar(c: Char): DeskKey = when (c.lowercaseChar()) {
        'a' -> DeskKey.Allow
        'd' -> DeskKey.Decline
        'r' -> DeskKey.Remove
        'y' -> DeskKey.Confirm
        'q' -> DeskKey.Quit
        'l' -> DeskKey.Refresh
        'j' -> DeskKey.Down
        'k' -> DeskKey.Up
        else -> DeskKey.Other
    }

    /**
     * Pure key handling. Allowing, approving and removing ask first ("y" confirms, any other key cancels); declining is one key, because
     * it only ever says no. Returns the next state and the action to carry out, if any.
     */
    fun handle(state: DeskState, key: DeskKey): Pair<DeskState, DeskAction?> {
        val pending = state.confirming
        if (pending != null) {
            return if (key == DeskKey.Confirm) state.copy(confirming = null, message = "") to pending
            else state.copy(confirming = null, message = "Cancelled. Nothing was changed.") to null
        }
        val items = state.view.items
        val current = items.getOrNull(state.selected)
        return when (key) {
            DeskKey.Quit, DeskKey.End -> state to DeskAction.Quit
            DeskKey.Up -> state.copy(selected = if (items.isEmpty()) 0 else (state.selected - 1).coerceAtLeast(0), message = "") to null
            DeskKey.Down -> state.copy(selected = if (items.isEmpty()) 0 else (state.selected + 1).coerceAtMost(items.lastIndex), message = "") to null
            DeskKey.Refresh -> state.copy(message = "") to null
            DeskKey.Allow -> when {
                current == null -> state.copy(message = "Nothing is selected.") to null
                current.kind == DeskKind.Request -> state.copy(confirming = DeskAction.Answer(current.id, true), message = "") to null
                current.kind == DeskKind.Approval -> state.copy(confirming = DeskAction.Approve(current.runId.orEmpty(), current.creatureId.orEmpty()), message = "") to null
                else -> state.copy(message = "A session that is working with you cannot be allowed again. Press r to remove it.") to null
            }
            DeskKey.Decline -> when {
                current == null || current.kind != DeskKind.Request -> state.copy(message = "Only a request can be declined.") to null
                else -> state.copy(message = "") to DeskAction.Answer(current.id, false)
            }
            DeskKey.Remove -> when {
                current == null || current.kind != DeskKind.Session -> state.copy(message = "Only a session that is working with you can be removed.") to null
                else -> state.copy(confirming = DeskAction.RemoveSession(current.id), message = "") to null
            }
            DeskKey.Confirm, DeskKey.Other -> state.copy(message = "") to null
        }
    }

    /** What the confirmation asks, in plain words. */
    fun question(action: DeskAction, view: DeskView): String = when (action) {
        is DeskAction.Answer -> "Allow \u201C${view.items.firstOrNull { it.id == action.id }?.title.orEmpty()}\u201D? Press y to allow; any other key cancels."
        is DeskAction.RemoveSession -> "Remove ${view.items.firstOrNull { it.id == action.id }?.title.orEmpty()}? It can no longer take work. Press y to remove; any other key cancels."
        is DeskAction.Approve -> "Approve creature ${action.creatureId}? Press y to approve; any other key cancels."
        DeskAction.Quit -> ""
    }
}

object DeskRender {
    /** The whole screen as plain text, wrapped to [width]. Host-written text is shown inside quotation marks and never interpreted. */
    fun render(state: DeskState, width: Int = 80): String = buildString {
        val w = width.coerceIn(40, 200)
        appendLine("The Aive keeper desk" + if (state.view.attached) "" else "  (not attached)")
        appendLine("-".repeat(w.coerceAtMost(60)))
        if (state.view.items.isEmpty()) appendLine("Nothing is waiting for you.")
        var shown: DeskKind? = null
        state.view.items.forEachIndexed { i, item ->
            if (item.kind != shown) { shown = item.kind; appendLine(); appendLine(item.kind.label) }
            val mark = if (i == state.selected) ">" else " "
            appendLine("$mark ${wrap(item.title, w - 2).first()}")
            if (i == state.selected) item.lines.forEach { line -> wrap(line, w - 6).forEach { appendLine("      $it") } }
        }
        state.view.declineAfterSeconds?.let {
            appendLine()
            wrap("With no desk open, requests are declined after $it seconds. While this desk is open they wait for you.", w).forEach { l -> appendLine(l) }
        }
        if (state.view.recent.isNotEmpty()) {
            appendLine()
            appendLine("What happened lately")
            state.view.recent.take(5).forEach { appendLine("  " + wrap(it, w - 4).first()) }
        }
        appendLine()
        val action = state.confirming
        when {
            action != null -> wrap(DeskKeys.question(action, state.view), w).forEach { l -> appendLine(l) }
            state.message.isNotBlank() -> wrap(state.message, w).forEach { l -> appendLine(l) }
        }
        append("Keys: j/k move, a allow, d decline, r remove, l refresh, q quit")
    }

    /** Wraps [text] at word boundaries to at most [width] characters a line (one long word is cut). Never returns an empty list. */
    fun wrap(text: String, width: Int): List<String> {
        val w = width.coerceAtLeast(10)
        val out = ArrayList<String>()
        for (paragraph in text.replace('\r', ' ').split('\n')) {
            var line = StringBuilder()
            for (word in paragraph.split(' ').filter { it.isNotEmpty() }) {
                var rest = word
                while (rest.length > w) {
                    if (line.isNotEmpty()) { out += line.toString(); line = StringBuilder() }
                    out += rest.take(w); rest = rest.drop(w)
                }
                if (line.isEmpty()) line.append(rest)
                else if (line.length + 1 + rest.length <= w) line.append(' ').append(rest)
                else { out += line.toString(); line = StringBuilder(rest) }
            }
            out += line.toString()
        }
        return out.ifEmpty { listOf("") }
    }
}

/** The desk's calls to the engine. Each one is the authenticated control API; none is ever made by a host. */
class DeskClient(private val transport: ControlTransport) {
    private val json = Json

    private fun call(method: String, path: String, body: JsonObject? = null): JsonObject {
        val reply = transport.send(method, path, body?.toString())
        val envelope = runCatching { json.parseToJsonElement(reply.body) as? JsonObject }.getOrNull()
        if (reply.status !in 200..299 || (envelope?.get("ok") as? JsonPrimitive)?.booleanOrNull != true) {
            val failure = envelope?.get("error") as? JsonObject
            val message = (failure?.get("message") as? JsonPrimitive)?.contentOrNull ?: "The engine refused the request (HTTP ${reply.status})"
            throw DeskRefused(message)
        }
        return envelope["result"] as? JsonObject ?: JsonObject(emptyMap())
    }

    fun attach(): DeskView = DeskParser.parse(call("POST", "/desk/attach"))
    fun peek(): DeskView = DeskParser.parse(call("GET", "/desk"))
    fun detach() { runCatching { call("POST", "/desk/detach") } }

    fun perform(action: DeskAction): String = when (action) {
        is DeskAction.Answer -> said(call("POST", "/desk/requests/${enc(action.id)}/answer", buildJsonObject { put("yes", action.yes) }))
        is DeskAction.RemoveSession -> said(call("POST", "/desk/sessions/${enc(action.id)}/remove"))
        is DeskAction.Approve -> said(call("POST", "/desk/approvals/${enc(action.runId)}/${enc(action.creatureId)}/approve"))
        DeskAction.Quit -> ""
    }

    private fun said(o: JsonObject): String = (o["said"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun enc(s: String): String = java.net.URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")
}

class DeskRefused(message: String) : RuntimeException(message)

/** The terminal loop. [keys] yields typed keys ([DeskKey.End] at the end of input); [out] receives each screen. */
class DeskLoop(
    private val client: DeskClient,
    private val keys: BlockingQueue<DeskKey>,
    private val out: Appendable,
    private val clear: String = "\u001B[2J\u001B[H",
    private val pollMillis: Long = 1_500L,
    private val width: () -> Int = { 80 },
) {
    /** Returns 0 on a normal exit, 3 when the engine cannot be reached. */
    fun run(): Int {
        var state = DeskState()
        try {
            while (true) {
                try {
                    state = state.copy(view = client.attach())
                    state = state.copy(selected = state.selected.coerceIn(0, (state.view.items.size - 1).coerceAtLeast(0)))
                } catch (e: ControlUnreachable) {
                    out.append(e.message.orEmpty()).append('\n')
                    return 3
                } catch (e: DeskRefused) {
                    out.append("aive desk: ").append(e.message).append('\n')
                    return 1
                }
                out.append(clear).append(DeskRender.render(state, width())).append('\n')
                val key = keys.poll(pollMillis, TimeUnit.MILLISECONDS) ?: continue // no key: look at the desk again
                val (next, action) = DeskKeys.handle(state, key)
                state = next
                when (action) {
                    null -> Unit
                    DeskAction.Quit -> return 0
                    else -> state = state.copy(message = try { client.perform(action).ifBlank { "Done." } } catch (e: DeskRefused) { e.message.orEmpty() })
                }
            }
        } finally {
            client.detach()
        }
    }

    companion object {
        /** A queue filled by [feed], for the real terminal and for tests. */
        fun queue(): LinkedBlockingQueue<DeskKey> = LinkedBlockingQueue()
    }
}
