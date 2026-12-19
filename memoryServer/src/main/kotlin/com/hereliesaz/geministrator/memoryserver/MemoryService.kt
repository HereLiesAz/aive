package com.hereliesaz.geministrator.memoryserver

import com.hereliesaz.geministrator.memory.MemoryBankRequest
import com.hereliesaz.geministrator.memory.MemoryBankScope
import com.hereliesaz.geministrator.memory.MemoryNode
import com.hereliesaz.geministrator.memory.MemoryQuery
import com.hereliesaz.geministrator.memory.MemoryQueueStatus
import com.hereliesaz.geministrator.memory.MemoryResolution
import com.hereliesaz.geministrator.memory.MemorySourceKind
import com.hereliesaz.geministrator.memory.MemoryTagQuery

/**
 * One memory as the tools show it: scrubbed and clipped, with neutral attribution only (the host and session that banked it, the bank,
 * the time). Nothing here says whether a memory is right or safe: every recalled text is framed the same way ([MemoryScrub.UNTRUSTED_NOTE]).
 */
data class Recalled(val id: String, val bank: String, val text: String, val score: Float, val kind: String, val at: Long, val host: String, val session: String)

data class RecallResult(val memories: List<Recalled>, val banksSearched: List<String>, val notes: List<String>)
data class RememberResult(val saved: Boolean, val bank: String?, val message: String, val waitingToConsolidate: Int = 0)

const val SOURCE_TAG = "aive-memory"

/** The operations behind the MCP tools, the CLI and the hooks. Pure of any transport. */
open class MemoryService(
    initial: MemoryConfig,
    banks: LocalBanks? = null,
    private val appBank: (() -> AppBank?) = { null },
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Volatile private var current: MemoryConfig = initial

    /** The settings now: re-read when `aive-memory switch` (another process) changed the file, so a running server obeys it at once. */
    val config: MemoryConfig get() = current.refreshed().also { current = it }

    val banks: LocalBanks = banks ?: LocalBanks({ config }, now)

    private fun allowed(bank: String): Boolean = MemoryConfig.validBankId(bank) && config.enabled && config.bankOn(bank)

    /** (host, session) from a source id this program wrote (`aive-memory:host:session:time`); "unknown" otherwise. A fact, not a verdict. */
    private fun attribution(source: String?): Pair<String, String> {
        val parts = source.orEmpty().split(':', limit = 4)
        if (parts.getOrNull(0) != SOURCE_TAG) return "unknown" to ""
        return (parts.getOrNull(1)?.takeIf(String::isNotBlank) ?: "unknown") to parts.getOrNull(2).orEmpty()
    }

    private suspend fun present(open: LocalBanks.Open, bank: String, nodes: List<Pair<MemoryNode, Float>>, maxChars: Int): List<Recalled> {
        val episodes = open.store.episodesByIds(nodes.flatMap { it.first.sourceEpisodeIds.take(1) }.distinct()).associateBy { it.id }
        return nodes.map { (n, score) ->
            val (host, session) = attribution(n.sourceEpisodeIds.firstOrNull()?.let { episodes[it]?.sourceSessionId })
            Recalled(n.id.value, bank, MemoryScrub.clip(MemoryScrub.clean(n.text), maxChars), score, n.kind.name, n.createdAtEpochMillis, host, session)
        }
    }

    /**
     * Recall for [query]. Every retained bank takes part (docs/Memory-layer.md, "Access"), newest first; to stay bounded the pass stops
     * at [maxBanks] banks or [budgetMs], and says so in `notes`. Hits are ordered by the engine's own score. The app's bank, when the
     * keeper switched it on, is asked too.
     */
    open suspend fun recall(query: String, limit: Int, maxChars: Int = 600, budgetMs: Long = 1_200, maxBanks: Int = 24): RecallResult {
        val q = MemoryScrub.clean(query).take(300).trim()
        if (!config.enabled) return RecallResult(emptyList(), emptyList(), listOf("Memory is switched off."))
        if (q.length < 2) return RecallResult(emptyList(), emptyList(), listOf("The query was empty."))
        val notes = mutableListOf<String>()
        val n = limit.coerceIn(1, 12)
        val found = mutableListOf<Recalled>()
        val searched = mutableListOf<String>()
        val started = now()
        val all = banks.known().filter { config.bankOn(it) }
        for ((i, id) in all.withIndex()) {
            if (i >= maxBanks || now() - started > budgetMs) { notes += "Searched the newest $i of ${all.size} banks (time or count limit)."; break }
            try {
                val rows = banks.use(id, create = false) { open ->
                    present(open, id, open.layer.tool.grip(MemoryQuery(text = q, resolution = MemoryResolution.Context, maxResults = n)).hits.map { it.node to it.score }, maxChars)
                }
                if (rows != null) { searched += id; found += rows }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                notes += "Bank $id could not be read (${e::class.simpleName}); skipped."
            }
        }
        if (config.appBank) appBank()?.let { app ->
            val (hits, why) = app.search(q, minOf(n, 10))
            if (why != null) notes += "The Aive app's memory was not searched: $why"
            else {
                searched += "app"
                hits.forEach { found += Recalled(it.id, "app", MemoryScrub.clip(MemoryScrub.clean(it.text), maxChars), (it.score ?: 0.0).toFloat(), "Context", 0L, "aive-app", "") }
            }
        }
        return RecallResult(found.sortedWith(compareByDescending<Recalled> { it.score }.thenBy { it.bank }.thenBy { it.id }).distinctBy { it.text }.take(n), searched, notes)
    }

    /** Memories by tag words (the engine's tag-addressed GRIP) across the same banks. */
    suspend fun searchTags(tags: List<String>, limit: Int, maxBanks: Int = 24, budgetMs: Long = 1_200): List<Recalled> {
        if (!config.enabled) return emptyList()
        val clean = tags.map { MemoryScrub.clean(it).trim().take(60) }.filter(String::isNotEmpty).take(8)
        if (clean.isEmpty()) return emptyList()
        val started = now()
        val out = mutableListOf<Recalled>()
        for ((i, id) in banks.known().filter { allowed(it) }.withIndex()) {
            if (i >= maxBanks || now() - started > budgetMs) break
            banks.use(id, create = false) { open ->
                out += present(open, id, open.layer.tool.grip(MemoryTagQuery(tags = clean, resolution = MemoryResolution.Context, maxResults = limit.coerceIn(1, 12))).hits.map { it.node to it.score }, 400)
            }
        }
        return out.sortedByDescending { it.score }.take(limit.coerceIn(1, 12))
    }

    /**
     * Deliberately banks a note (`MemoryTool.bank`'s path: the queue, next in line) into the bank of [session] (its own root workflow,
     * `session:<id>`), then consolidates a bounded amount. Text and title are scrubbed; text that looks like a secrets file is refused.
     */
    suspend fun remember(text: String, host: String, session: String, title: String? = null): RememberResult {
        if (!config.enabled) return RememberResult(false, null, "Memory is switched off (enabled=off).")
        if (!MemoryConfig.validSessionId(session)) return RememberResult(false, null, "Not a session id.")
        val workflow = banks.workflowOfSession(session)
        val stem = banks.stemOfSession(session)
        if (!config.bankOn(stem)) return RememberResult(false, stem, "Bank $stem is switched off.")
        if (MemoryScrub.looksLikeSecretsFile(text) || (title != null && MemoryScrub.looksLikeSecretsFile(title))) return RememberResult(false, stem, "Not saved: the text looks like the contents of a secrets file.")
        val body = MemoryScrub.clean(text).trim().take(4_000)
        if (body.length < 3) return RememberResult(false, stem, "Nothing to save.")
        val stamp = now()
        val safeHost = host.lowercase().filter { it.isLetterOrDigit() || it == '-' }.take(24).ifEmpty { "unknown" }
        val label = MemoryScrub.clean(title ?: "Agent note").trim().take(80).ifBlank { "Agent note" }
        val waiting = banks.use(stem) { open ->
            open.layer.queue.enqueueBank(
                MemoryBankRequest(
                    sourceSessionId = "$SOURCE_TAG:$safeHost:$session:$stamp",
                    text = body,
                    label = label,
                    sourceKind = MemorySourceKind.AgentNote,
                    scope = MemoryBankScope(workflowRunId = workflow),
                    bankedAtEpochMillis = stamp,
                    occurredAtEpochMillis = stamp,
                ),
            )
            banks.drain(open).second
        } ?: 0
        return RememberResult(true, stem, "Saved to bank $stem.", waiting)
    }

    /** Whether the app's bank answers now, in a few words. */
    suspend fun appReach(): String? = appBank()?.let { when (val r = it.reach()) { AppBank.Reach.Up -> "reachable"; is AppBank.Reach.Down -> "not reachable: ${r.why}" } }

    /** A proposal for the Aive app's own memory: never stored until the keeper allows it in the app. */
    suspend fun proposeToApp(text: String, host: String, title: String?): RememberResult {
        if (!config.enabled) return RememberResult(false, null, "Memory is switched off (enabled=off).")
        if (!config.appBank) return RememberResult(false, null, "The Aive app bank is switched off (app.bank=off).")
        val app = appBank() ?: return RememberResult(false, null, "The Aive app bank is not set up.")
        if (MemoryScrub.looksLikeSecretsFile(text)) return RememberResult(false, null, "Not sent: the text looks like the contents of a secrets file.")
        return app.propose(MemoryScrub.clean(text), MemoryScrub.clean(title ?: "Note from $host"), host).fold(
            { RememberResult(true, "app", "Proposed to The Aive. It is stored only if the keeper allows it in the app; until then nothing is saved there.") },
            { RememberResult(false, "app", "Not proposed: ${it.message}") },
        )
    }

    data class BankStatus(val id: String, val on: Boolean, val memories: Int, val waiting: Int)

    /** The newest [limit] banks with their counts. */
    suspend fun status(limit: Int = 50): List<BankStatus> = banks.known().take(limit).map { id ->
        val (count, waiting) = runCatching {
            banks.use(id, create = false) { open -> open.store.memoryCount() to open.store.queueEntries(MemoryQueueStatus.Pending).size }
        }.getOrNull() ?: (-1 to 0)
        BankStatus(id, config.bankOn(id), count, waiting)
    }
}
