package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.isTerminal
import com.hereliesaz.geministrator.domain.keeperName

/**
 * The chat as a tree over the log: the same lines, grouped under the queen and the steps (creatures) of the swarm, the way the world draws them.
 * Nothing here reads or changes the log; it is a view (see [buildChatTree]). Pure, so it is tested (ChatTreeTest).
 */
internal const val CHAT_QUEEN_ID = "queen"

/** Where a node stands, said by one glyph at the start of its row. */
internal enum class ChatStatus(val glyph: String) { Idle("○"), Working("●"), Waiting("?"), Done("✓"), Failed("✕"), Stopped("–") }

/** One step of the swarm, as the tree needs it. [names] are what its lines' speaker may be called; [parentId] is the step it builds on. */
internal data class ChatStep(
    val id: String,
    val name: String,
    val names: Set<String>,
    val parentId: String?,
    val status: ChatStatus,
    /** The active time of its current attempt, or null when it has not started. */
    val millis: Long?,
    /** It waits on the keeper (a question or an approval). */
    val asking: Boolean,
)

/** What a node holds directly: a line, or a run of the same quiet voice folded under one row with a count. */
internal sealed interface ChatEntry {
    data class One(val line: LogLine) : ChatEntry
    data class Group(val voice: LogVoice, val lines: List<LogLine>) : ChatEntry {
        val count: Int get() = lines.size
    }

    /** One argument: all its turns in this node, in order, standing where its first was said. */
    data class Argument(val argument: LogArgument, val lines: List<LogLine>) : ChatEntry {
        val count: Int get() = lines.size
    }
}

internal data class ChatNode(
    val id: String,
    val title: String,
    val status: ChatStatus,
    /** The time of this node alone. */
    val ownMillis: Long?,
    /** The time of this node and everything under it, shown on the row even while it is folded. Null when none of it has started. */
    val millis: Long?,
    val asking: Boolean,
    val entries: List<ChatEntry>,
    val children: List<ChatNode>,
    /** What the node last said, short enough for its row. */
    val summary: String?,
    /** The position in the log of the newest line the node holds directly; -1 when it holds none. */
    val lastIndex: Int,
) {
    val isQueen: Boolean get() = id == CHAT_QUEEN_ID

    fun find(wanted: String): ChatNode? = if (id == wanted) this else children.firstNotNullOfOrNull { it.find(wanted) }

    /** The ids from this node down to the node that holds [line], or null when none does. */
    fun pathTo(line: LogLine): List<String>? {
        if (entries.any { e -> when (e) { is ChatEntry.One -> e.line === line || e.line == line; is ChatEntry.Group -> e.lines.any { it === line || it == line } ; is ChatEntry.Argument -> e.lines.any { it === line || it == line } } }) return listOf(id)
        return children.firstNotNullOfOrNull { c -> c.pathTo(line)?.let { listOf(id) + it } }
    }
}

/** How many of the same quiet voice, one after another, fold into one row. */
internal const val CHAT_GROUP_MIN = 3

/** The longest a row's summary is kept (the row cuts it again to the width it has). */
private const val CHAT_SUMMARY_CHARS = 90

/**
 * The tree over [lines]: the queen at the top, the [steps] under the step each builds on, every line under the step it is about (its link, else
 * the one step its speaker names) and every other line (yours, the queen's, the app's, a saved line with no owner) under the queen. Order inside
 * a node is the order the lines were said. A line is in exactly one node, so nothing is lost and nothing is counted twice.
 */
internal fun buildChatTree(lines: List<LogLine>, steps: List<ChatStep>, queenTitle: String, queenStatus: ChatStatus, queenAsking: Boolean = false): ChatNode {
    val ids = steps.mapTo(hashSetOf()) { it.id }
    val rawParent = steps.associate { it.id to it.parentId?.takeIf { p -> p in ids && p != it.id } }
    // A parent chain that comes back round to its own step is cut: that step stands under the queen.
    val parent = steps.associate { step ->
        val seen = hashSetOf(step.id)
        var cur = rawParent[step.id]
        var cyclic = false
        while (cur != null) {
            if (!seen.add(cur)) { cyclic = true; break }
            cur = rawParent[cur]
        }
        step.id to if (cyclic) null else rawParent[step.id]
    }
    fun ownerOf(line: LogLine): String {
        // An argument stands where the log put it, whoever speaks in it: the queen's turns stay beside the rest.
        if (line.argument != null) return (line.target as? LogTarget.Creature)?.id?.takeIf { it in ids } ?: CHAT_QUEEN_ID
        if (line.voice == LogVoice.Keeper || line.voice == LogVoice.Queen) return CHAT_QUEEN_ID
        (line.target as? LogTarget.Creature)?.id?.takeIf { it in ids }?.let { return it }
        val speaker = line.speaker ?: return CHAT_QUEEN_ID
        val named = steps.filter { s -> s.names.any { it.equals(speaker, ignoreCase = true) } }
        return named.singleOrNull()?.id ?: CHAT_QUEEN_ID
    }
    val buckets = HashMap<String, MutableList<Pair<Int, LogLine>>>()
    lines.forEachIndexed { i, line ->
        if (line.text.isBlank() && line.whole.isNullOrBlank()) return@forEachIndexed
        buckets.getOrPut(ownerOf(line)) { mutableListOf() } += i to line
    }
    fun entriesOf(own: List<Pair<Int, LogLine>>): List<ChatEntry> {
        val turns = own.mapNotNull { (_, line) -> line.argument?.let { it.id to line } }.groupBy({ it.first }, { it.second })
        // An argument is one entry where its first turn stands; its later turns are taken out, so they break no run around them.
        val placed = hashSetOf<String>()
        val rows = own.map { it.second }.filter { line -> line.argument.let { it == null || placed.add(it.id) } }
        val out = mutableListOf<ChatEntry>()
        var i = 0
        while (i < rows.size) {
            val argument = rows[i].argument
            if (argument != null) {
                out += ChatEntry.Argument(argument, turns.getValue(argument.id))
                i++
                continue
            }
            val voice = rows[i].voice
            var j = i
            if (voice == LogVoice.Thought || voice == LogVoice.App) while (j + 1 < rows.size && rows[j + 1].argument == null && rows[j + 1].voice == voice) j++
            if (j - i + 1 >= CHAT_GROUP_MIN) { out += ChatEntry.Group(voice, rows.subList(i, j + 1).toList()); i = j + 1 }
            else { out += ChatEntry.One(rows[i]); i++ }
        }
        return out
    }
    // A row's summary and the step the eye is on are what was said outside arguments: a fold's words stay in it.
    fun summaryOf(own: List<Pair<Int, LogLine>>): String? = own.filter { it.second.argument == null }.let { said ->
        (said.lastOrNull { it.second.voice != LogVoice.Keeper } ?: said.lastOrNull())?.second?.text
    }?.let { if (it.length <= CHAT_SUMMARY_CHARS) it else it.take(CHAT_SUMMARY_CHARS).trimEnd() + "…" }
    fun node(id: String, title: String, status: ChatStatus, own: Long?, asking: Boolean): ChatNode {
        val bucket = buckets[id].orEmpty()
        val children = steps.filter { parent[it.id] == (if (id == CHAT_QUEEN_ID) null else id) && it.id != id }
            .map { node(it.id, it.name, it.status, it.millis, it.asking) }
        val total = (listOf(own) + children.map { it.millis }).filterNotNull().takeIf { it.isNotEmpty() }?.sum()
        return ChatNode(id, title, status, own, total, asking, entriesOf(bucket), children, summaryOf(bucket), bucket.filter { it.second.argument == null }.maxOfOrNull { it.first } ?: -1)
    }
    return node(CHAT_QUEEN_ID, queenTitle, queenStatus, null, queenAsking)
}

/** The node the keeper's eye should be on: the working step that spoke last, or the queen when none works. */
internal fun chatActiveId(root: ChatNode): String {
    var best: ChatNode? = null
    fun walk(n: ChatNode) {
        if (!n.isQueen && n.status == ChatStatus.Working && (best == null || n.lastIndex >= best!!.lastIndex)) best = n
        n.children.forEach(::walk)
    }
    walk(root)
    return best?.id ?: CHAT_QUEEN_ID
}

/**
 * The nodes that stand open until the keeper opens or shuts one: the queen, every node that waits on the keeper, the latest active node, and
 * the nodes above those, so each of them can be seen.
 */
internal fun chatDefaultOpen(root: ChatNode): Set<String> {
    val active = chatActiveId(root)
    val open = hashSetOf(CHAT_QUEEN_ID)
    fun walk(n: ChatNode, above: List<String>) {
        if (n.asking || n.id == active) open += above + n.id
        n.children.forEach { walk(it, above + n.id) }
    }
    walk(root, emptyList())
    return open
}

/** The ids above [id] (the queen first), for opening the way to it; empty when it is not in the tree. */
internal fun chatAncestors(root: ChatNode, id: String): List<String> {
    fun path(n: ChatNode): List<String>? = if (n.id == id) listOf(n.id) else n.children.firstNotNullOfOrNull { c -> path(c)?.let { listOf(n.id) + it } }
    return path(root)?.dropLast(1).orEmpty()
}

/**
 * [root] cut down to the nodes [keep] picks and the nodes above them, so the way to each is still drawn. A kept node keeps its lines; a node that stays
 * only as the way to one has none. The root always stands. The chat's "Alert" filter is this with [ChatNode.asking].
 */
internal fun chatFilter(root: ChatNode, keep: (ChatNode) -> Boolean): ChatNode {
    fun walk(n: ChatNode): ChatNode? {
        val kids = n.children.mapNotNull(::walk)
        val own = keep(n)
        return if (own || kids.isNotEmpty()) n.copy(entries = if (own) n.entries else emptyList(), children = kids) else null
    }
    return walk(root) ?: root.copy(entries = emptyList(), children = emptyList())
}

/** The nodes that wait on the keeper: what the "Alert" filter keeps, and with the chat's asks what the mailbox's badge counts. */
internal fun chatNeedsYou(root: ChatNode): List<ChatNode> = (if (root.asking) listOf(root) else emptyList()) + root.children.flatMap(::chatNeedsYou)

/** A time for a row: "<1s", "42s", "3m 05s", "1h 02m". */
internal fun formatElapsed(millis: Long): String {
    val s = millis / 1000
    return when {
        millis < 1000 -> "<1s"
        s < 60 -> "${s}s"
        s < 3600 -> "${s / 60}m ${(s % 60).toString().padStart(2, '0')}s"
        else -> "${s / 3600}h ${((s % 3600) / 60).toString().padStart(2, '0')}m"
    }
}

/** How a step's run state reads in the tree. A step that waits on the keeper reads as waiting whatever else it is. */
internal fun chatStatusOf(status: TaskRunStatus?, asking: Boolean): ChatStatus = when {
    asking -> ChatStatus.Waiting
    status == null -> ChatStatus.Idle
    else -> when (status) {
        TaskRunStatus.Created, TaskRunStatus.Blocked, TaskRunStatus.Ready -> ChatStatus.Idle
        TaskRunStatus.Planning, TaskRunStatus.Running, TaskRunStatus.Verifying, TaskRunStatus.Retrying -> ChatStatus.Working
        TaskRunStatus.AwaitingApproval -> ChatStatus.Waiting
        TaskRunStatus.Completed -> ChatStatus.Done
        TaskRunStatus.Failed, TaskRunStatus.Escalated -> ChatStatus.Failed
        TaskRunStatus.Cancelled -> ChatStatus.Stopped
    }
}

/** How the whole run reads at the queen's row. */
internal fun chatQueenStatusOf(status: WorkflowRunStatus?): ChatStatus = when (status) {
    null, WorkflowRunStatus.Created -> ChatStatus.Idle
    WorkflowRunStatus.Running -> ChatStatus.Working
    WorkflowRunStatus.AwaitingHuman -> ChatStatus.Waiting
    WorkflowRunStatus.Completed -> ChatStatus.Done
    WorkflowRunStatus.Failed -> ChatStatus.Failed
    WorkflowRunStatus.Cancelled -> ChatStatus.Stopped
}

/**
 * The steps of [presentation] for the tree: each under the first of its dependencies in the swarm's own order (a chain that loops back is cut, see [buildChatTree]), named as its
 * lines name it (the role's name, else the step's). Times come from the attempt's own clock; no new data is kept. Empty with no run.
 */
internal fun chatStepsOf(presentation: LiveWorkflowPresentation?, now: Long): List<ChatStep> {
    presentation ?: return emptyList()
    val roles = presentation.roles.associateBy { it.id }
    val tasks = presentation.definition.tasks
    return tasks.map { task ->
        val run = presentation.run.taskRuns[task.id]
        val role = (run?.assignedRoleId ?: task.roleId)?.let(roles::get)
        val name = role?.keeperName() ?: task.name
        val asking = run?.let(::creatureNeedsYou) == true
        val clock = run?.clock
        val over = run?.status?.isTerminal() == true
        val millis = clock?.let { c ->
            c.activeMillisAtEnd ?: ((if (over) c.lastSeenEpochMillis else now) - c.startedAtEpochMillis - c.waitedMillis).coerceAtLeast(0)
        }
        ChatStep(
            id = task.id.value, name = name, names = setOfNotNull(name, task.name, role?.keeperName()),
            parentId = tasks.firstOrNull { it.id in task.dependsOn && it.id != task.id }?.id?.value,
            status = chatStatusOf(run?.status, asking), millis = millis, asking = asking,
        )
    }
}
