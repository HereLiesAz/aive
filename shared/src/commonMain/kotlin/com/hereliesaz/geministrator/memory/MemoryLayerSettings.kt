package com.hereliesaz.geministrator.memory

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What performs one memory stage. */
@Serializable
enum class MemoryEngineKind {
    /** Deterministic Kotlin ([ProgrammaticMemoryClerks]); nothing to download. */
    Programmatic,

    /** An installed on-device model. */
    LocalModel,

    /** A provider configured in The Aive, through its text API. Not offered for embedding stages. */
    HostedModel,
}

@Serializable
data class MemoryStageEngine(
    val kind: MemoryEngineKind = MemoryEngineKind.Programmatic,
    /** Hosted only: provider id (ProviderCatalog); null uses the first configured provider. */
    val providerId: String? = null,
    /** Hosted only: model override; null uses the provider's default. */
    val model: String? = null,
)

/**
 * The user's memory-layer setup. Missing stages default to [MemoryEngineKind.Programmatic], so a
 * fresh install works with nothing downloaded.
 */
@Serializable
data class MemoryLayerSettings(
    /** Off: nothing is banked or recalled. Stored memory is kept. */
    val enabled: Boolean = true,
    /** Banking continues; consolidation waits. */
    val consolidationPaused: Boolean = false,
    /** Opt-in metadata-only system executor tracing; disabled by default until user enables it. */
    val proceduralTraceCaptureEnabled: Boolean = false,
    /** Recall starts from entry points (similar vectors, shared words) and reads their neighbourhood by key, instead of indexing the whole bank (docs/architecture/BOUNDED_MEMORY.md). Off by default. */
    val subgraphRecall: Boolean = false,
    /** Idle creatures weight memories from their own role's view only (MemorySortPlanner). Off until the keeper switches it on; it spends tokens under the spend gate. */
    val creaturesSortMemory: Boolean = false,
    val engines: Map<MemoryMicroAgentRole, MemoryStageEngine> = emptyMap(),
    val policy: MemoryConsolidationPolicy = MemoryConsolidationPolicy(),
    /** Raw history retention for every project without its own setting. Default: keep everything. */
    val rawRetention: MemoryRawRetention = MemoryRawRetention.KeepAll,
    /** Per-project raw history retention, overriding [rawRetention]. */
    val rawRetentionByProject: Map<String, MemoryRawRetention> = emptyMap(),
) {
    fun engineFor(role: MemoryMicroAgentRole): MemoryStageEngine = engines[role] ?: MemoryStageEngine()

    fun withEngine(role: MemoryMicroAgentRole, engine: MemoryStageEngine): MemoryLayerSettings {
        require(engine.kind in supportedEngines(role)) { "${engine.kind} cannot run $role" }
        return copy(engines = engines + (role to engine))
    }

    companion object {
        /** Association is embedding similarity; there is no hosted text path for it. */
        fun supportedEngines(role: MemoryMicroAgentRole): Set<MemoryEngineKind> =
            if (role == MemoryMicroAgentRole.AssociationLinker) {
                setOf(MemoryEngineKind.Programmatic, MemoryEngineKind.LocalModel)
            } else {
                MemoryEngineKind.entries.toSet()
            }
    }
}

/** Persists [MemoryLayerSettings] as one JSON value and publishes changes. */
class MemoryLayerSettingsStore(
    private val settings: Settings,
    private val key: String = DEFAULT_KEY,
) {
    /** The stored text that could not be read, until the keeper's first explicit change replaces it. */
    private var unreadableRaw: String? = null
    private val mutable = MutableStateFlow(load())
    val state: StateFlow<MemoryLayerSettings> = mutable.asStateFlow()

    /** Where sessions' not-yet-sent memory is kept against a crash: the same settings, under its own key. */
    val captureJournal: MemoryCaptureJournal by lazy { SettingsMemoryCaptureJournal(settings) }

    /** Idle review responsibilities and when each last ran (bounded; holds no memory content). */
    internal val responsibilities by lazy {
        MemoryResponsibilityLedger({ settings.getStringOrNull(RESPONSIBILITIES_KEY) }, { settings.putString(RESPONSIBILITIES_KEY, it) }, { settings.remove(RESPONSIBILITIES_KEY) })
    }

    /** What idle creatures reported finding relevant, per role (relevance, never truth); see MemorySortPlanner. */
    val roleRelevance by lazy { RoleRelevanceStore(settings) }

    /** Durable advisory attention, stored separately from conversation text and memory graphs. */
    internal val directAttention by lazy { DirectAttentionStore(settings) }
    /** Separate bounded ledger for exact managed provider-session checkpoints. */
    internal val managedAttention by lazy { DirectAttentionStore(settings, "aive.memory.managed-attention.v1") }

    private val mutableUnreadable = MutableStateFlow(unreadableRaw != null)

    /** True when stored settings exist but could not be read: memory is off until the keeper sets it up again. */
    val unreadable: StateFlow<Boolean> = mutableUnreadable.asStateFlow()

    fun update(transform: (MemoryLayerSettings) -> MemoryLayerSettings): MemoryLayerSettings {
        val next = transform(mutable.value)
        // What could not be read is the keeper's own retention choice: it is kept aside, not overwritten.
        unreadableRaw?.let { raw ->
            if (settings.getStringOrNull(UNREADABLE_BACKUP_KEY) == null) settings.putString(UNREADABLE_BACKUP_KEY, raw)
            unreadableRaw = null
            mutableUnreadable.value = false
        }
        settings.putString(key, json.encodeToString(MemoryLayerSettings.serializer(), next))
        mutable.value = next
        return next
    }

    /**
     * Settings that exist but cannot be read (a newer version's value, damage) must not silently become
     * the defaults: that would turn a chosen raw-history retention into keep-everything and keep banking
     * under it. Memory stays off (stored memory is kept, nothing new is banked), the stored text is left
     * as it is, and [unreadable] says so. Absent settings are the defaults.
     */
    private fun load(): MemoryLayerSettings {
        val raw = settings.getStringOrNull(key) ?: return MemoryLayerSettings()
        return runCatching { json.decodeFromString(MemoryLayerSettings.serializer(), raw) }.getOrNull()
            ?: MemoryLayerSettings(enabled = false).also { unreadableRaw = raw }
    }

    companion object {
        const val DEFAULT_KEY: String = "aive.memory.layer-settings.v1"
        const val UNREADABLE_BACKUP_KEY: String = "aive.memory.layer-settings.v1.unreadable"
        const val RESPONSIBILITIES_KEY: String = "aive.memory.responsibilities.v1"

        fun createDefault(): MemoryLayerSettingsStore = MemoryLayerSettingsStore(Settings())
        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }
}

/** Supplies the non-programmatic engines a platform can run. Return null when unavailable. */
interface MemoryEngineProvider {
    fun localAgent(role: MemoryMicroAgentRole): MemoryMicroAgent? = null

    /**
     * The engine a clerk uses when the keeper has chosen none for it, if this platform offers one other than the programmatic clerk. No platform offers
     * one now: the hashing embedder is the default, and MiniLM is a later stage (docs/architecture/SCHEDULING.md). Null keeps the programmatic clerk. Read when the clerks are assembled, so a model installed later is picked up at the next change of settings or start.
     * The engine a clerk uses when the keeper has chosen none for it, if this platform has something better than the programmatic one ready: the
     * semantic embedder (MiniLM) once its model is installed, so recall and association use meaning without the keeper switching it on. Null keeps the
     * programmatic clerk. Read when the clerks are assembled, so a model installed later is picked up at the next change of settings or start.
     */
    fun defaultEngine(role: MemoryMicroAgentRole): MemoryEngineKind? = null

    fun hostedAgent(role: MemoryMicroAgentRole, engine: MemoryStageEngine): MemoryMicroAgent? = null
}

/** The agents built from settings, and what each stage actually runs (after any fallback). */
data class MemoryEngineAssembly(
    val agents: List<MemoryMicroAgent>,
    val resolved: Map<MemoryMicroAgentRole, MemoryEngineKind>,
    /** Stages that fell back to programmatic, with the reason. */
    val fallbacks: Map<MemoryMicroAgentRole, String>,
)

fun MemoryLayerSettings.assembleAgents(
    provider: MemoryEngineProvider,
    nowEpochMillis: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
): MemoryEngineAssembly {
    val resolved = linkedMapOf<MemoryMicroAgentRole, MemoryEngineKind>()
    val fallbacks = linkedMapOf<MemoryMicroAgentRole, String>()
    val agents = MemoryMicroAgentRouter.REQUIRED_ROLES.map { role ->
        // The keeper's own choice for a clerk always stands; with none, the platform may offer its installed model.
        val engine = engines[role] ?: provider.defaultEngine(role)?.let { MemoryStageEngine(kind = it) } ?: MemoryStageEngine()
        val chosen = when (engine.kind) {
            MemoryEngineKind.Programmatic -> null
            MemoryEngineKind.LocalModel -> provider.localAgent(role)
                ?: null.also { fallbacks[role] = "No local model available for $role on this platform" }
            MemoryEngineKind.HostedModel -> if (role == MemoryMicroAgentRole.AssociationLinker) {
                null.also { fallbacks[role] = "Hosted models cannot run $role" }
            } else {
                provider.hostedAgent(role, engine)
                    ?: null.also { fallbacks[role] = "No hosted provider available for $role" }
            }
        }
        resolved[role] = if (chosen == null) MemoryEngineKind.Programmatic else engine.kind
        chosen ?: ProgrammaticMemoryClerks.forRole(role, nowEpochMillis)
    }
    return MemoryEngineAssembly(agents, resolved, fallbacks)
}

/**
 * A text-generation provider as a memory clerk runtime: [StructuredMemoryMicroAgent] renders the
 * packet and validates the answer exactly as for an on-device model.
 */
class HostedMemoryGenerativeRuntime(
    override val platform: MemoryMicroAgentPlatform,
    private val generate: suspend (prompt: String) -> String,
) : MemoryGenerativeInferenceRuntime {
    override val computePreference: MemoryComputePreference = MemoryComputePreference.AUTO
    override val capabilityDetector: HardwareCapabilityDetector = object : HardwareCapabilityDetector {
        override suspend fun discover(): List<MemoryComputeDevice> = emptyList()
    }

    override suspend fun isAvailable(model: MemoryMicroAgentModelSpec, artifact: MemoryMicroAgentArtifact): Boolean = true

    override suspend fun generate(request: MemoryGenerativeInferenceRequest): MemoryGenerativeInferenceResult =
        MemoryGenerativeInferenceResult(generate(request.prompt))

    companion object {
        /** A hosted clerk for [role]; its answers leave the device, so the spec is not local-only. */
        fun agent(
            role: MemoryMicroAgentRole,
            engine: MemoryStageEngine,
            platform: MemoryMicroAgentPlatform,
            generate: suspend (prompt: String) -> String,
        ): MemoryMicroAgent {
            require(role != MemoryMicroAgentRole.AssociationLinker)
            val spec = MemoryMicroAgentModelSpec(
                modelId = "hosted/${engine.providerId ?: "default"}/${engine.model ?: "default"}/${role.name}",
                localOnly = false,
            )
            return StructuredMemoryMicroAgent(role, spec, HostedMemoryGenerativeRuntime(platform, generate))
        }
    }
}

/**
 * Engines for platforms without on-device memory models: hosted stages call [hostedTextGenerator],
 * which the app sets from its current provider credentials; local stages fall back to programmatic.
 */
class HostedMemoryEngineProvider(private val platform: MemoryMicroAgentPlatform) : MemoryEngineProvider {
    /** (providerId or null for the default, model or null, prompt) to text. */
    var hostedTextGenerator: (suspend (providerId: String?, model: String?, prompt: String) -> String)? = null

    override fun hostedAgent(role: MemoryMicroAgentRole, engine: MemoryStageEngine): MemoryMicroAgent =
        HostedMemoryGenerativeRuntime.agent(role, engine, platform) { prompt ->
            val generate = hostedTextGenerator ?: error("No hosted provider is configured for memory")
            generate(engine.providerId, engine.model, prompt)
        }
}
