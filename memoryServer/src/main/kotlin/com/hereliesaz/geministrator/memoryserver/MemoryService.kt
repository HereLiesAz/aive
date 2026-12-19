package com.hereliesaz.geministrator.memoryserver

import com.hereliesaz.geministrator.memory.MemoryBankRequest
import com.hereliesaz.geministrator.memory.MemoryBankScope
import com.hereliesaz.geministrator.memory.MemoryRecallHit
import com.hereliesaz.geministrator.memory.MemoryQuery
import com.hereliesaz.geministrator.memory.MemorySessionEnvelope
import com.hereliesaz.geministrator.memory.MemoryQueueStatus
import com.hereliesaz.geministrator.memory.MemoryResolution
import com.hereliesaz.geministrator.memory.MemorySourceKind
import com.hereliesaz.geministrator.memory.MemoryTagQuery

/**
 * One memory as the tools show it: scrubbed and clipped, with neutral attribution only (the host and session that banked it, the bank,
 * the time). Nothing here says whether a memory is right or safe: every recalled text is framed the same way ([MemoryScrub.UNTRUSTED_NOTE]).
 */
data class Recalled(
    val id: String, val bank: String, val text: String, val score: Float, val kind: String, val at: Long, val host: String, val session: String,
    /** The hit's divergent partners and the deliberations about them, which the engine always returns with it: one unit, shown together. */
    val conflicts: List<String> = emptyList(), val deliberations: List<String> = emptyList(),
)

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

    /** This run's place in the heredity: its own bank, its project's and its repository's (docs/Memory-Plugin.md). */
    suspend fun chainFor(session: String, cwd: String?, knownProject: String? = null, lookupProject: Boolean = true): Chain {
        val repo = cwd?.let(RepoIdentity::of)
        val project = knownProject ?: if (lookupProject && repo != null && config.appBank) appBank()?.projectOf(repo.ownerName) else null
        return Chain(banks.workflowOfSession(session), project, repo?.workflowId)
    }

    /** (host, session) from a source id this program wrote (`aive-memory:host:session[:time]`); "unknown" otherwise. A fact, not a verdict. */
    private fun attribution(source: String?): Pair<String, String> {
        val parts = source.orEmpty().split(':', limit = 4)
        if (parts.getOrNull(0) != SOURCE_TAG) return "unknown" to ""
        return (parts.getOrNull(1)?.takeIf(String::isNotBlank) ?: "unknown") to parts.getOrNull(2).orEmpty()
    }

    private suspend fun present(open: LocalBanks.Open, hits: List<MemoryRecallHit>, fallbackBank: String, maxChars: Int): List<Recalled> {
        val episodes = open.view.episodesByIds(hits.flatMap { it.node.sourceEpisodeIds.take(1) }.distinct()).associateBy { it.id }
        fun show(t: String) = MemoryScrub.clip(MemoryScrub.clean(t), maxChars)
        return hits.map { h ->
            val n = h.node
            val (host, session) = attribution(n.sourceEpisodeIds.firstOrNull()?.let { episodes[it]?.sourceSessionId })
            Recalled(n.id.value, h.provenance?.producedByWorkflow ?: fallbackBank, show(n.text), h.score, n.kind.name, n.createdAtEpochMillis, host, session,
                h.conflicts.map { show(it.text) }, h.deliberations.map { show(it.text) })
        }
    }

    /**
     * Recall for [query] by the recaller [chain]: the run's own bank and its ancestors' (project, repository), read through together by the
     * engine's lineage store. No other bank is read and none is added: a run with no project or repository is an unparented root and reads only
     * its own. The app's bank, when the keeper switched it on, is asked too.
     */
    open suspend fun recall(query: String, limit: Int, chain: Chain, maxChars: Int = 600, resolution: MemoryResolution = MemoryResolution.Context): RecallResult {
        val q = MemoryScrub.clean(query).take(300).trim()
        if (!config.enabled) return RecallResult(emptyList(), emptyList(), listOf("Memory is switched off."))
        if (q.length < 2) return RecallResult(emptyList(), emptyList(), listOf("The query was empty."))
        val notes = mutableListOf<String>()
        val n = limit.coerceIn(1, 12)
        val found = mutableListOf<Recalled>()
        val searched = mutableListOf<String>()
        try {
            banks.useLine(chain.workflows) { open ->
                found += present(open, open.layer.tool.grip(MemoryQuery(text = q, resolution = resolution, maxResults = n)).hits, chain.run, maxChars)
                searched += chain.workflows.filter { banks.file(banks.stemOf(it)).exists() && config.bankOn(banks.stemOf(it)) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            notes += "The banks could not be read (${e::class.simpleName})."
        }
        if (config.appBank) appBank()?.let { app ->
            val (hits, why) = app.search(q, minOf(n, 10))
            if (why != null) notes += "The Aive app's memory was not searched: $why"
            else {
                searched += "app"
                hits.forEach { found += Recalled(it.id, "app", MemoryScrub.clip(MemoryScrub.clean(it.text), maxChars), (it.score ?: 0.0).toFloat(), "Context", 0L, "aive-app", "") }
            }
        }
        return RecallResult(found.sortedWith(compareByDescending<Recalled> { it.score }.thenBy { it.bank }.thenBy { it.id }).take(n), searched, notes)
    }

    /** Memories by tag words (the engine's tag-addressed recall) along the same line. */
    suspend fun searchTags(tags: List<String>, limit: Int, chain: Chain): List<Recalled> {
        if (!config.enabled) return emptyList()
        val clean = tags.map { MemoryScrub.clean(it).trim().take(60) }.filter(String::isNotEmpty).take(8)
        if (clean.isEmpty()) return emptyList()
        return banks.useLine(chain.workflows) { open ->
            present(open, open.layer.tool.grip(MemoryTagQuery(tags = clean, resolution = MemoryResolution.Context, maxResults = limit.coerceIn(1, 12))).hits, chain.run, 400)
        }.orEmpty()
    }

    /**
     * The integration step, by the engine's own capture: [envelope] is banked as an episode of the run's bank and again as one of its
     * project's and its repository's (each bank's own record, consolidated by its own layer into memories), so the session's memories become
     * available to every ancestor and every run that reads them. Switched-off banks are skipped. Nothing here checks whether the
     * same text was banked before: repetition is weighted by the engine, as for every other deposit.
     */
    suspend fun integrate(chain: Chain, envelope: MemorySessionEnvelope): Int {
        var done = 0
        for (workflow in chain.workflows) {
            val stem = banks.stemOf(workflow)
            if (!config.bankOn(stem)) continue
            banks.use(stem) { open -> open.layer.queue.enqueueSession(envelope.copy(workflowRunId = workflow, projectId = chain.project)) }
            done++
        }
        return done
    }

    /**
     * Deliberately banks a note (`MemoryTool.bank`'s path: the queue, next in line) into the run's bank and its ancestors' (as [integrate]),
     * then consolidates the run's a bounded amount. Text and title are scrubbed; secrets-file-shaped text is refused.
     */
    suspend fun remember(text: String, host: String, session: String, chain: Chain, title: String? = null): RememberResult {
        if (!config.enabled) return RememberResult(false, null, "Memory is switched off (enabled=off).")
        if (!MemoryConfig.validSessionId(session)) return RememberResult(false, null, "Not a session id.")
        val ownStem = banks.stemOf(chain.run)
        banks.register(chain)
        if (!config.bankOn(ownStem)) return RememberResult(false, ownStem, "Bank $ownStem is switched off.")
        if (MemoryScrub.looksLikeSecretsFile(text) || (title != null && MemoryScrub.looksLikeSecretsFile(title))) return RememberResult(false, ownStem, "Not saved: the text looks like the contents of a secrets file.")
        val body = MemoryScrub.clean(text).trim().take(4_000)
        if (body.length < 3) return RememberResult(false, ownStem, "Nothing to save.")
        val stamp = now()
        val safeHost = host.lowercase().filter { it.isLetterOrDigit() || it == '-' }.take(24).ifEmpty { "unknown" }
        val label = MemoryScrub.clean(title ?: "Agent note").trim().take(80).ifBlank { "Agent note" }
        var waiting = 0
        for (workflow in chain.workflows) {
            val stem = banks.stemOf(workflow)
            if (!config.bankOn(stem)) continue
            val w = banks.use(stem) { open ->
                open.layer.queue.enqueueBank(
                    MemoryBankRequest(
                        sourceSessionId = "$SOURCE_TAG:$safeHost:$session:$stamp", text = body, label = label, sourceKind = MemorySourceKind.AgentNote,
                        scope = MemoryBankScope(projectId = chain.project, workflowRunId = workflow), bankedAtEpochMillis = stamp, occurredAtEpochMillis = stamp,
                    ),
                )
                banks.drain(open, maxPackets = 12, budgetMs = 800).second
            } ?: 0
            if (workflow == chain.run) waiting = w
        }
        return RememberResult(true, ownStem, "Saved to ${chain.workflows.size} bank${if (chain.workflows.size == 1) "" else "s"} (the run's and its ancestors').", waiting)
    }

    /** Whether the app's bank answers now, in a few words. */
    suspend fun appReach(): String? = appBank()?.let { when (val r = it.reach()) { AppBank.Reach.Up -> "reachable"; is AppBank.Reach.Down -> "not reachable: ${r.why}" } }

    /** The app's bank, for project lookups. */
    internal fun app(): AppBank? = appBank()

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
