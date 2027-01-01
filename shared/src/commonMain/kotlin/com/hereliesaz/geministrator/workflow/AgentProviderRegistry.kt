package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.WebVendor
import com.hereliesaz.geministrator.mostResonant
import com.hereliesaz.geministrator.SourceOrder
import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProviderConstraints
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RoleAuthority
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.displayName
import com.hereliesaz.geministrator.inference.CompoundInferenceFabric
import com.hereliesaz.geministrator.inference.GovernedCompoundInferenceFabric
import com.hereliesaz.geministrator.inference.InferenceGenealogyGovernanceRuntime
import com.hereliesaz.geministrator.inference.LocalModelLibrary
import com.hereliesaz.geministrator.inference.SettingsCompoundInferenceFabric
import com.hereliesaz.geministrator.inference.SettingsInferenceGenealogyGraph
import com.hereliesaz.geministrator.inference.SettingsInferenceStateStore
import com.hereliesaz.geministrator.inference.withLocalModelLibrary
import com.hereliesaz.geministrator.memory.MemoryEmbeddingModel
import com.hereliesaz.geministrator.orchestration.AgentRouteCandidate
import com.hereliesaz.geministrator.orchestration.AgentRouteDecision
import com.hereliesaz.geministrator.orchestration.AgentRoutingInput
import com.hereliesaz.geministrator.orchestration.DeterministicLocalOrchestrationUtilities
import com.hereliesaz.geministrator.orchestration.LocalOrchestrationUtilityFamily
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.ProviderBilling
import com.hereliesaz.geministrator.providers.HabitReplayAgentProvider
import com.hereliesaz.geministrator.providers.OnDeviceTextAgentProvider
import com.hereliesaz.geministrator.workflow.improvement.ChoiceOutcomeLedger
import com.hereliesaz.geministrator.workflow.improvement.ChoicePart
import com.hereliesaz.geministrator.workflow.improvement.workerChoiceKey
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.withLock

data class ProviderSelectionRequest(
    val preferredProviderId: AgentProviderId? = null,
    val requiredCapabilities: Set<AgentCapability> = emptySet(),
    val constraints: ProviderConstraints = ProviderConstraints.None,
    val repository: RepositoryRef? = null,
    /**
     * Rough size of the task's input ([OnDeviceTextAgentProvider.estimateTokens]); null when unknown.
     * Only a known size under the on-device provider's limit lets a task go to the device.
     */
    val estimatedInputTokens: Int? = null,
    /**
     * Providers already tried (and failed) for this piece of work; [AgentProviderRegistry.select]
     * skips them unless a provider is required by id.
     */
    val excludedProviderIds: Set<AgentProviderId> = emptySet(),
    /** The task declares tools: only a provider that enforces the allowed set may be chosen. */
    val requiresToolFilter: Boolean = false,
    /** The filter allows no tool at all (a step that only writes text): a provider that can run read-only in an empty folder keeps its word. */
    val allowsNoTools: Boolean = false,
    /**
     * True when the keeper left the provider to the app (no creature pinned to one): a failover-worthy
     * failure then moves the work to another connected provider (ProviderFailover.kt). False for a
     * pinned creature, which reports the failure instead of switching silently.
     */
    val failoverAllowed: Boolean = false,
    /**
     * An approved habit may answer this task with no model call ([com.hereliesaz.geministrator.memory.procedural.HabitReplayPlanner]
     * said so just now). The replay provider then goes first; unless it is excluded, a task without this flag never sees it.
     */
    val habitReplay: Boolean = false,
    /**
     * Providers that made the work this step checks. A reviewer or gate is given another provider when one is eligible, so a model
     * does not mark its own work (docs/When-a-Second-Agent-Helps.md); with no other, the step runs as it would. A pinned creature keeps its pin.
     */
    val avoidProviderIds: Set<AgentProviderId> = emptySet(),
    /** Provider already resolved for this dispatch; does not replace the keeper's task constraints. */
    val resolvedProviderId: AgentProviderId? = null,
    /** The role the step is given to, so work left to the app can go to the Source that has done best in it; null picks by turn. */
    val roleId: RoleDefinitionId? = null,
)

class AgentProviderRegistry(
    providers: Collection<AgentProvider>,
    inferenceFabric: CompoundInferenceFabric? = null,
    genealogyGovernance: InferenceGenealogyGovernanceRuntime? = null,
    private val orchestrationUtilities: LocalOrchestrationUtilityFamily =
        DeterministicLocalOrchestrationUtilities,
    localModelLibrary: LocalModelLibrary = MemoryEmbeddingModel.library,
    /**
     * Backing store for the default fabric and genealogy graph when those are not given; see
     * [com.hereliesaz.geministrator.persistence.WorkflowPersistence.inferenceSettings]. Null means
     * the platform's durable store, opened only if a default is actually needed.
     */
    inferenceSettings: Settings? = null,
    /** Which providers are passed over for now after a failover-worthy failure. */
    private val bench: ProviderBench = ProviderBench(),
    /** Which Sources the keeper wants first ("use my subscriptions first"); read at every selection, so a change applies at once. */
    private val preference: () -> com.hereliesaz.geministrator.providers.SourcePreference = { com.hereliesaz.geministrator.providers.SourcePreferenceStore.current },
    /** Keeps keyless Sources inside the request limits their catalog text states. */
    private val keylessPacer: KeylessPacer = KeylessPacer(),
    /** What became of the app's own choices, as believed now and read by the part asked for (docs/architecture/REWARD_LEARNING.md); null when there is no record. */
    private val choiceRecord: suspend (ChoicePart) -> ChoiceOutcomeLedger? = { null },
    /** A number from 0 up to 1 for each choice: a low one tries an alternative to the best so far. */
    private val exploreRoll: () -> Double = { kotlin.random.Random.nextDouble() },
) {
    private val defaultSettings: Settings by lazy { inferenceSettings ?: durableInferenceSettings() }

    /** Each role's Resonance from being taken up (Resonance.kt); the runtime that keeps the record says. Empty with none. */
    internal var resonances: suspend () -> Map<RoleDefinitionId, Int> = { emptyMap() }

    /** Shared durable advisory mailbox; tests use the same isolated settings as inference. */
    @OptIn(kotlin.time.ExperimentalTime::class)
    internal val peerMailbox: PeerMailbox by lazy {
        PeerMailbox(defaultSettings, peerRetention.millis()) { kotlin.time.Clock.System.now().toEpochMilliseconds() }
    }

    /** The Keeper's chosen note retention (1 hour to 30 days, default 1 day); applied to [peerMailbox] when changed. */
    internal val peerRetention: PeerRetentionSetting by lazy { PeerRetentionSetting(defaultSettings) }

    /** Durable record of observed peer events, for the log and the inspector. */
    internal val cognitiveEvents: CognitiveEventLedger by lazy { CognitiveEventLedger(defaultSettings) }

    /** One shared profile ledger for managed and advisory specialists. */
    @OptIn(kotlin.time.ExperimentalTime::class)
    internal val specialistProfiles by lazy {
        com.hereliesaz.geministrator.queen.SpecialistProfileStore(defaultSettings) {
            kotlin.time.Clock.System.now().toEpochMilliseconds()
        }
    }

    /** Durable protected dissent per dispute; cleared with the other collective records. */
    internal val dissentStore by lazy { com.hereliesaz.geministrator.queen.DissentStore(defaultSettings) }
    /** How often each party has facilitated, so the rotation chooser rotates. */
    internal val facilitationStore by lazy { com.hereliesaz.geministrator.queen.FacilitationStore(defaultSettings) }
    /** What participants reported persuaded them in disputes. */
    internal val persuasionStore by lazy { com.hereliesaz.geministrator.queen.PersuasionStore(defaultSettings) }
    /** One conversation identity across transports (API `user`, chat threads). */
    internal val conversationAliases by lazy { com.hereliesaz.geministrator.queen.ConversationAliasStore(defaultSettings) }
    /** Steps a specialist asked the keeper to add; text until the keeper approves (never run on a peer's say-so). */
    internal val delegationProposals = DelegationProposalBox()
    /** The numbers in how the swarm decides, changed only by a proposal the keeper adopted. */
    internal val decisionRules by lazy { com.hereliesaz.geministrator.queen.DecisionRuleStore(defaultSettings) }
    internal val replicationStore by lazy { com.hereliesaz.geministrator.queen.ReplicationStore(defaultSettings) }

    val genealogyGovernance: InferenceGenealogyGovernanceRuntime = genealogyGovernance
        ?: InferenceGenealogyGovernanceRuntime(graph = SettingsInferenceGenealogyGraph(defaultSettings))
    private val defaultedFabric: CompoundInferenceFabric = inferenceFabric
        ?: SettingsCompoundInferenceFabric(SettingsInferenceStateStore(defaultSettings))

    val inferenceFabric: CompoundInferenceFabric = GovernedCompoundInferenceFabric(
        delegate = defaultedFabric.withLocalModelLibrary(localModelLibrary),
        governance = this.genealogyGovernance,
    )
    private val providersById = providers.associateBy { it.id }

    /** Per-provider outcomes this process has seen: failures in a row and the last runs' results. */
    private data class ProviderHealth(val consecutiveFailures: Int = 0, val recent: List<Boolean> = emptyList())

    private val healthMutex = kotlinx.coroutines.sync.Mutex()

    /** The pacer under the registry's own lock, for callers outside the registry (the queen's model calls) to keep the same Source limits. */
    val sourcePacing: KeylessPacing = KeylessPacing(keylessPacer, healthMutex)

    /** How many Auto selections were spread so far; guarded by [healthMutex]. */
    private var autoRotation = 0
    private val health = HashMap<AgentProviderId, ProviderHealth>()

    /** Records how a provider run ended; feeds the router's circuit breaker and reliability. */
    suspend fun recordOutcome(id: AgentProviderId, success: Boolean) = healthMutex.withLock {
        if (success) bench.clear(id.value)
        val current = health[id] ?: ProviderHealth()
        health[id] = ProviderHealth(
            consecutiveFailures = if (success) 0 else current.consecutiveFailures + 1,
            recent = (current.recent + success).takeLast(HEALTH_WINDOW),
        )
    }

    /** Failures in a row this process has recorded against [id]; what the router's circuit breaker reads. */
    internal suspend fun consecutiveFailuresOf(id: AgentProviderId): Int = healthOf(id).consecutiveFailures

    private val _failoverNotes = kotlinx.coroutines.flow.MutableStateFlow<List<FailoverNote>>(emptyList())

    /** The most recent notes saying work moved to another provider, oldest first, bounded. */
    val failoverNotes: kotlinx.coroutines.flow.StateFlow<List<FailoverNote>> = _failoverNotes

    @OptIn(kotlin.time.ExperimentalTime::class)
    fun recordFailoverNote(text: String) {
        _failoverNotes.value = (_failoverNotes.value + FailoverNote(text, kotlin.time.Clock.System.now().toEpochMilliseconds()))
            .takeLast(MAX_FAILOVER_NOTES)
    }

    /** The keeper-facing name of a provider; the catalog's name when it has one. */
    fun displayName(id: AgentProviderId): String =
        com.hereliesaz.geministrator.ProviderCatalog.entry(id.value)?.displayName ?: id.value

    /**
     * Records a failed provider run with its [raw] reason. A failover-worthy reason (credit, key,
     * rate limit, offline, timeout, 5xx) benches the provider for a cooldown; returns that failure,
     * or null when the reason is not the provider's own and nothing is benched.
     */
    suspend fun recordFailure(id: AgentProviderId, raw: String?): ProviderFailure? {
        recordOutcome(id, success = false)
        val failure = ProviderFailover.failureOf(id.value, displayName(id), raw)
        if (!ProviderFailover.shouldFailOver(failure.kind)) return null
        healthMutex.withLock { bench.bench(failure) }
        return failure
    }

    /**
     * How [raw] would be classified for [id], without recording anything: the failure when it is the
     * provider's own (a reason to fail over), null otherwise. For a failure already recorded.
     */
    fun classifyFailure(id: AgentProviderId, raw: String?): ProviderFailure? =
        ProviderFailover.failureOf(id.value, displayName(id), raw).takeIf { ProviderFailover.shouldFailOver(it.kind) }

    /** The last failover-worthy failure of each of [ids] that has one, for an all-failed message. */
    suspend fun failuresOf(ids: Collection<AgentProviderId>): List<ProviderFailure> =
        healthMutex.withLock { ids.mapNotNull { bench.lastFailure(it.value) } }

    /** True when more than one provider could be chosen automatically, so failover can mean anything. */
    fun hasAlternatives(): Boolean =
        providersById.values.count { !it.explicitOnly && it !is OnDeviceTextAgentProvider } > 1

    private suspend fun healthOf(id: AgentProviderId): ProviderHealth = healthMutex.withLock { health[id] ?: ProviderHealth() }

    init {
        require(providersById.size == providers.size) { "Provider IDs must be unique" }
    }

    val providerIds: Set<AgentProviderId> get() = providersById.keys

    fun provider(id: AgentProviderId): AgentProvider? = providersById[id]

    /** The linked keyless Sources that have no room under their stated request limit now (the queen's calls yield to a creature waiting for one). */
    suspend fun keylessWithoutRoom(): Set<String> = healthMutex.withLock {
        providersById.values.filter { it.keyless && !keylessPacer.hasRoom(it.id.value) }.mapTo(mutableSetOf()) { it.id.value }
    }

    /** The Sources the queen's planner and reviewer could be answered by: those [select] may choose on its own. */
    fun linkedSourceIds(): List<String> =
        providersById.values.filterNot { it.explicitOnly || it is OnDeviceTextAgentProvider }.map { it.id.value }

    /** How many different Sources can answer now: switched on and choosable, or [inUse] by a step, and not benched. */
    suspend fun reachableSourceCount(inUse: Collection<AgentProviderId>): Int = healthMutex.withLock {
        (linkedSourceIds() + inUse.map { it.value }).toSet().count { !bench.isBenched(it) }
    }

    /**
     * Whether a provider [select] may choose on its own supports every capability in [required]. The
     * on-device provider does not count: it takes only small tasks, so it staffs no role by itself.
     */
    suspend fun canStaff(required: Set<AgentCapability>, repository: RepositoryRef? = null): Boolean =
        providersById.values
            .filterNot { it.explicitOnly || it is OnDeviceTextAgentProvider }
            .any { provider ->
                readableCapabilities(provider)?.supported?.containsAll(required) == true &&
                    provider.supportsRepository(repository)
            }

    /**
     * What [provider] says it can do, or null when it cannot say (it threw): one provider's fault
     * must not fail the choice among the others. Cancellation still propagates.
     */
    private suspend fun readableCapabilities(provider: AgentProvider): AgentCapabilities? = try {
        provider.capabilities()
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /**
     * The one of [candidates] (keys of the record, the usual one first) the app's own record picks: mostly the one that has done best,
     * sometimes another. Null when nothing is recorded for any of them, and the caller's own order then stands. Every choice the app
     * makes by its record is made here.
     */
    internal suspend fun chooseByRecord(part: ChoicePart, candidates: List<String>): String? =
        if (candidates.size < 2) null else choiceRecord(part)?.choose(candidates, exploreRoll())

    /**
     * For each of [authorities], the role of [roles] that has done best among those that hold it; where the record says nothing of
     * how they did, the one with more Resonance from being taken up than the rest (docs/Procedural-Ecosystem.md, section 4: one whose work
     * others build on is asked again). An authority is absent when neither says anything; the usual role is then given the step.
     * Only for a step that exact code gives a role to: a role the queen or the keeper named stands.
     */
    internal suspend fun chosenRoles(roles: Collection<RoleDefinition>, authorities: Set<RoleAuthority>): Map<RoleAuthority, RoleDefinitionId> =
        buildMap {
            var heard: Map<RoleDefinitionId, Int>? = null
            for (authority in authorities) {
                val byKey = roles.filter { it.enabled && authority in it.authorities }.associateBy { workerChoiceKey(it.id.value, null) }
                val recorded = byKey[chooseByRecord(ChoicePart.Role, byKey.keys.toList())]?.id
                val chosen = recorded ?: if (byKey.size < 2) null else mostResonant(byKey.values, heard ?: resonances().also { heard = it })
                chosen?.let { put(authority, it) }
            }
        }

    /** The model of [provider] that has done best in [roleId]; null leaves the usual one. Only where the keeper left the model open ([AgentProvider.choosableModels]). */
    internal suspend fun chooseModel(provider: AgentProvider, roleId: RoleDefinitionId?): String? {
        if (roleId == null) return null
        val byKey = provider.choosableModels.associateBy { workerChoiceKey(roleId.value, provider.id.value, it) }
        return byKey[chooseByRecord(ChoicePart.Whole, byKey.keys.toList())]
    }

    /**
     * [spread] with the Source the record picks for [roleId] moved to the front of the remote ones: mostly the one that has done
     * best in the role, sometimes another. With nothing recorded for any of them, the turn decides as before.
     */
    private suspend fun <T> learnedFirst(spread: List<Pair<AgentProvider, T>>, roleId: RoleDefinitionId): List<Pair<AgentProvider, T>> {
        val (front, rest) = spread.partition { (provider, _) -> provider is OnDeviceTextAgentProvider }
        val byKey = rest.associateBy { (provider, _) -> workerChoiceKey(roleId.value, provider.id.value) }
        val picked = byKey[chooseByRecord(ChoicePart.Source, byKey.keys.toList())] ?: return spread
        return front + picked + (rest - picked)
    }

    /** What is expected (0 to 1) of each of [roleIds] on [providerId], from its closed results; a role with too few is absent, because it is unknown. */
    internal suspend fun reliabilityOf(roleIds: Collection<String>, providerId: AgentProviderId): Map<String, Double> {
        val ranking = choiceRecord(ChoicePart.Source)?.reliabilityRanking().orEmpty().associateBy { it.choiceKey }
        return roleIds.mapNotNull { role -> ranking[workerChoiceKey(role, providerId.value)]?.let { role to it.expected } }.toMap()
    }

    /** Counts a request given to a keyless provider against its limit. */
    private suspend fun notePicked(provider: AgentProvider) {
        if (provider.keyless) healthMutex.withLock { keylessPacer.record(provider.id.value) }
    }

    /**
     * The provider for [request]. Auto prefers a source with every requested capability. Without a linked repository,
     * role-derived repository requirements may be dropped; an explicit task capability constraint never is.
     * The same rule applies when a provider has already been resolved for dispatch or explicitly selected.
     */
    suspend fun select(request: ProviderSelectionRequest): AgentProvider = try {
        selectWith(request)
    } catch (strict: IllegalStateException) {
        val relaxed = request.requiredCapabilities.withoutRepositoryAccessUnless(request.repository)
        if (relaxed == request.requiredCapabilities || !strict.message.orEmpty().startsWith("No agent provider satisfies")) {
            throw strict
        }
        // If this fails too, its own message names what is still missing.
        selectWith(request.copy(requiredCapabilities = relaxed))
    }

    private suspend fun selectWith(request: ProviderSelectionRequest): AgentProvider {
        val required = buildSet {
            addAll(request.requiredCapabilities)
            val constraints = request.constraints
            if (constraints is ProviderConstraints.RequireCapabilities) {
                addAll(constraints.capabilities)
            }
        }
        val repositoryAccessRequired =
            AgentCapability.RepositoryRead in required || AgentCapability.RepositoryWrite in required

        val explicitProvider = (request.constraints as? ProviderConstraints.RequireProvider)?.providerId
        require(explicitProvider == null || request.resolvedProviderId == null || explicitProvider == request.resolvedProviderId) {
            "Resolved provider does not match the task's required provider"
        }
        val pinnedId = explicitProvider ?: request.resolvedProviderId
        if (pinnedId != null) {
            val provider = providersById[pinnedId]
                ?: error("Required provider ${pinnedId.value} is not registered")
            val explicitCapabilities = (request.constraints as? ProviderConstraints.RequireCapabilities)?.capabilities.orEmpty()
            val effectiveRequired = request.requiredCapabilities.withoutRepositoryAccessUnless(request.repository) + explicitCapabilities
            if (!provider.capabilities().supported.containsAll(effectiveRequired)) {
                error("Provider ${pinnedId.value} does not satisfy required capabilities $effectiveRequired")
            }
            if (request.requiresToolFilter && !provider.enforcesToolFilterFor(request.allowsNoTools)) {
                error("Provider ${pinnedId.value} cannot limit a step to its allowed tools")
            }
            if (!provider.supportsRepository(request.repository)) {
                error(
                    if (request.repository == null) {
                        "Provider ${pinnedId.value} works only inside a linked repository"
                    } else {
                        "Provider ${pinnedId.value} cannot operate in the context of the linked " +
                            "${request.repository.source.displayName()} repository"
                    },
                )
            }
            return provider
        }

        // A formed text habit that can answer this task goes first, ahead of a pinned provider (no model call; the planner has checked it).
        if (request.habitReplay) {
            providersById[HabitReplayAgentProvider.ID]
                ?.takeIf { it.id !in request.excludedProviderIds }
                ?.let { replay ->
                    // The planner already decided this task may be answered by replay; the task's capabilities do not gate a read-only text replay.
                    if (replay.supportsRepository(request.repository)) return replay.also { notePicked(it) }
                }
        }

        // The on-device provider is a candidate only for a small task that needs no repository access
        // (docs/Orchestration_layer.md, Agent Router); then it goes ahead of every provider but the
        // role's own preferred one. Otherwise it is left out, even as the role's preferred provider.
        fun onDeviceFits(provider: AgentProvider): Boolean {
            if (provider !is OnDeviceTextAgentProvider) return true
            val estimate = request.estimatedInputTokens ?: return false
            return !repositoryAccessRequired && estimate <= provider.maxInputTokens && provider.isAvailable()
        }

        // A signed-in web account takes the place of its company's API key (docs/Web-Sessions.md): wherever the key's Source is a
        // candidate or the role's choice, the account is a candidate too, ahead of it. A step it cannot do stays with the key.
        fun webAccountOf(api: AgentProviderId): AgentProvider? =
            WebVendor.standingInFor(api.value)?.let { providersById[AgentProviderId(it.providerId)] }

        // Explicit-only providers join the candidates only as the role's preferred provider.
        val ordered = buildList {
            request.preferredProviderId?.let { providersById[it] }?.takeIf(::onDeviceFits)?.let(::add)
            providersById.values.forEach { provider ->
                if (provider is OnDeviceTextAgentProvider && provider !in this && onDeviceFits(provider)) add(provider)
            }
            providersById.values.forEach { provider ->
                if (provider !in this && !provider.explicitOnly && provider !is OnDeviceTextAgentProvider) add(provider)
            }
            (mapNotNull { webAccountOf(it.id) } + listOfNotNull(request.preferredProviderId?.let(::webAccountOf)))
                .forEach { if (it !in this) add(it) }
        }

        val eligibleProviders = mutableListOf<Pair<AgentProvider, Set<AgentCapability>>>()
        val unreadable = mutableListOf<AgentProvider>()
        for (provider in ordered) {
            if (provider.id in request.excludedProviderIds) continue
            if (request.requiresToolFilter && !provider.enforcesToolFilterFor(request.allowsNoTools)) continue
            val capabilities = readableCapabilities(provider)?.supported
            if (capabilities == null) {
                unreadable += provider
                continue
            }
            // Asked even without a repository: an agent that only works inside one (OpenCode on
            // GitHub, a local or GitLab workspace) says no to repository-less work.
            if (capabilities.containsAll(required) && provider.supportsRepository(request.repository)) {
                eligibleProviders += provider to capabilities
            }
        }

        // A creature pinned to a provider is never moved to another one: not while that provider is benched
        // for a failure, and not by the router's circuit breaker. The task is started on it, and fails with
        // its own reason and through the creature's own retry and escalation policy if it is still unwell
        // (ProviderFailover: "a pinned creature reports the failure instead of switching silently").
        val mayStandIn = request.resolvedProviderId == null
        suspend fun standInFor(api: AgentProviderId): AgentProvider? {
            val web = webAccountOf(api)?.takeIf { web -> mayStandIn && eligibleProviders.any { it.first === web } } ?: return null
            return web.takeUnless { healthMutex.withLock { bench.isBenched(it.id.value) } }
        }
        request.preferredProviderId?.let { standInFor(it) }?.let { web -> return web.also { notePicked(it) } }

        request.preferredProviderId
            ?.let { pin -> eligibleProviders.firstOrNull { (provider, _) -> provider.id == pin } }
            ?.let { pinned -> return pinned.also { notePicked(it.first) }.first }

        // A creature pinned to a provider that runs only where it is asked for (a vendor CLI) is not quietly given to another one when
        // it could take the step but is off or has no repository to work in: the keeper chose it, so the task fails saying why. A step
        // it cannot do at all (it limits tools, or needs a capability the provider lacks) still goes to another provider.
        request.preferredProviderId?.let { providersById[it] }
            ?.takeIf { pinned -> pinned.explicitOnly && eligibleProviders.none { (provider, _) -> provider.id == pinned.id } }
            ?.takeIf { pinned -> !(request.requiresToolFilter && !pinned.enforcesToolFilterFor(request.allowsNoTools)) }
            ?.let { pinned ->
                val supported = readableCapabilities(pinned)?.supported
                val why = when {
                    supported == null || supported.isEmpty() -> "it is off or not installed (Evolve › Local agents)"
                    supported.containsAll(required) && !pinned.supportsRepository(request.repository) ->
                        "it needs a linked repository it can reach (a Local Git folder on a computer): choose a folder under Repository when you start the goal"
                    else -> null
                }
                if (why != null) throw ManagedSessionFailure.ProviderUnavailable("${pinned.id.value} is this creature's chosen agent, but $why.")
            }

        // A pin that cannot be met (its provider is not connected) is never met by a keyless Source: what a
        // keyless gateway is sent leaves the device, and the keeper chose another provider for this creature.
        if (request.preferredProviderId != null) eligibleProviders.removeAll { (provider, _) -> provider.keyless }

        // A checker is moved off the provider that made what it checks, but only when another can do the step.
        if (request.preferredProviderId == null && request.avoidProviderIds.isNotEmpty() &&
            eligibleProviders.any { (provider, _) -> provider.id !in request.avoidProviderIds }
        ) {
            eligibleProviders.removeAll { (provider, _) -> provider.id in request.avoidProviderIds }
        }

        // Providers on the bench (failed lately for a reason that is theirs) go last: the router sees
        // only healthy ones while any exists, and the benched ones only when nothing else can do it. Keyless
        // Sources come after every keyed one, and only while under the limit their catalog text states.
        // The keeper's own order (Sources › Enabled, dragged) is the order of attempt: it replaces the keyed-first rule and the spread
        // below, and benched or over-limit Sources still fall to the back. With no order stored, both rules run as before.
        val keeperOrder = if (request.preferredProviderId == null) SourceOrder.placed else emptyList()
        if (eligibleProviders.size > 1 && keeperOrder.isNotEmpty()) {
            val ordered = healthMutex.withLock {
                keeperOrdered(eligibleProviders.toList(), keeperOrder, isBenched = bench::isBenched, hasRoom = keylessPacer::hasRoom)
            }
            eligibleProviders.clear()
            eligibleProviders.addAll(ordered)
        } else if (eligibleProviders.size > 1) {
            val preferred = healthMutex.withLock {
                preferKeyedThenKeyless(
                    eligibleProviders.toList(),
                    isBenched = bench::isBenched,
                    hasRoom = keylessPacer::hasRoom,
                )
            }
            eligibleProviders.clear()
            eligibleProviders.addAll(preferred)
        }

        // Auto work spreads over every healthy provider that can do it, one after another, instead of
        // all of it going to whichever registered first: a swarm then uses all the providers its
        // keeper connected (docs/Orchestration_layer.md, Provider spread). A role's own preferred
        // provider, and the on-device one where it fits, keep the front. Not when the keeper ordered their Sources: then the first
        // one answers, and the next only when it fails.
        if (request.preferredProviderId == null && keeperOrder.isEmpty() && eligibleProviders.size > 1) {
            val spread = healthMutex.withLock { spreadAuto(eligibleProviders.toList(), autoRotation++) }
            eligibleProviders.clear()
            eligibleProviders.addAll(request.roleId?.let { learnedFirst(spread, it) } ?: spread)
        }

        // "Use my subscriptions first": work the keeper left to the app goes to what costs nothing more before any key that bills every call,
        // and, if the keeper said so, never to one that does. A creature pinned to a provider keeps it.
        val sourcePreference = preference()
        if (sourcePreference.subscriptionFirst && request.preferredProviderId == null && request.resolvedProviderId == null) {
            if (!sourcePreference.allowPerCall) eligibleProviders.removeAll { (provider, _) -> provider.billing == ProviderBilling.PerCall }
            val ranked = eligibleProviders.sortedBy { (provider, _) -> provider.billing.ordinal }
            eligibleProviders.clear()
            eligibleProviders.addAll(ranked)
        }

        // Last, after every other ordering: each healthy signed-in account moves to just before the key it stands in for.
        eligibleProviders.map { it.first }.forEach { api ->
            val web = standInFor(api.id) ?: return@forEach
            val entry = eligibleProviders.first { it.first === web }
            val at = eligibleProviders.indexOfFirst { it.first === api }
            if (eligibleProviders.indexOf(entry) > at) {
                eligibleProviders.remove(entry)
                eligibleProviders.add(at, entry)
            }
        }

        if (eligibleProviders.isNotEmpty()) {
            val route = orchestrationUtilities.routeAgent(
                AgentRoutingInput(
                    requiredCapabilities = required.mapTo(linkedSetOf()) { it.name },
                    requiredContextTokens = request.estimatedInputTokens?.coerceAtLeast(0) ?: 0,
                    candidates = eligibleProviders.mapIndexed { index, (provider, capabilities) ->
                        val health = healthOf(provider.id)
                        AgentRouteCandidate(
                            id = provider.id.value,
                            capabilities = capabilities.mapTo(linkedSetOf()) { it.name },
                            contextLimitTokens = (provider as? OnDeviceTextAgentProvider)?.maxInputTokens ?: Int.MAX_VALUE,
                            // Preserve current preferred/registration ordering unless a specialist router overrides it.
                            preferenceRank = index,
                            consecutiveFailures = health.consecutiveFailures,
                            successRate = health.recent.takeIf { it.isNotEmpty() }?.let { runs -> runs.count { it }.toDouble() / runs.size },
                        )
                    },
                    requiredContextType = if (request.repository == null) "task" else "repository-task",
                ),
            )
            if (route.decision == AgentRouteDecision.Local) {
                val selected = route.selectedAgent
                    ?: error("Local agent routing returned no selected provider")
                return (
                    eligibleProviders.firstOrNull { (provider, _) -> provider.id.value == selected }?.first
                        ?: error("Local agent routing selected unavailable provider $selected")
                    ).also { notePicked(it) }
            }
        }

        val repositorySuffix = if (request.repository != null) {
            if (repositoryAccessRequired) {
                " for linked ${request.repository.source.displayName()} repository"
            } else {
                " in the context of linked ${request.repository.source.displayName()} repository"
            }
        } else {
            ""
        }
        val explicitOnlyHint = providersById.values
            .filter { it.explicitOnly && it !in ordered }
            .takeIf { it.isNotEmpty() }
            ?.joinToString(prefix = ". Not chosen automatically: ", postfix = " (assign to a role to use)") { it.id.value }
            .orEmpty()
        val unreadableHint = unreadable
            .takeIf { it.isNotEmpty() }
            ?.joinToString(prefix = ". Could not read the capabilities of: ") { it.id.value }
            .orEmpty()
        val perCallHint = preference().let { pref ->
            if (pref.subscriptionFirst && !pref.allowPerCall && request.preferredProviderId == null &&
                providersById.values.any { it.billing == ProviderBilling.PerCall }
            ) ". Sources that bill every call are switched off (Evolve › Sources › Subscriptions)" else ""
        }
        val deviceHint = providersById.values
            .firstNotNullOfOrNull { (it as? OnDeviceTextAgentProvider)?.holdReason() }
            ?.let { ". $it" }
            .orEmpty()
        error("No agent provider satisfies required capabilities $required$repositorySuffix$explicitOnlyHint$unreadableHint$perCallHint$deviceHint")
    }
}

/**
 * [this] without inherited repository capabilities when no repository is linked. Apply to role requirements only,
 * before adding explicit task capability constraints. A repository-free text task cannot read or change a repository.
 */
internal fun Set<AgentCapability>.withoutRepositoryAccessUnless(repository: RepositoryRef?): Set<AgentCapability> =
    if (repository != null) this else this - setOf(AgentCapability.RepositoryRead, AgentCapability.RepositoryWrite)

private const val HEALTH_WINDOW = 20
private const val MAX_FAILOVER_NOTES = 20

/** The app's durable inference store (platform default [Settings]). */
/**
 * [eligible] with its remote providers turned [turn] places, so successive Auto tasks start from
 * successive providers. The on-device provider, which fits only small work and is meant to go first,
 * stays in front. Pure.
 */
internal fun <T> spreadAuto(eligible: List<Pair<AgentProvider, T>>, turn: Int): List<Pair<AgentProvider, T>> {
    val (front, rest) = eligible.partition { (provider, _) -> provider is OnDeviceTextAgentProvider }
    if (rest.size < 2) return eligible
    val shift = turn.mod(rest.size)
    return front + rest.drop(shift) + rest.take(shift)
}

internal fun durableInferenceSettings(): Settings = chunkedInferenceSettings(Settings())

internal fun chunkedInferenceSettings(delegate: Settings): Settings = ChunkedStringSettings(
    delegate = delegate,
    chunkedKeys = setOf(
        SettingsInferenceStateStore.DEFAULT_STORAGE_KEY,
        SettingsInferenceGenealogyGraph.DEFAULT_STORAGE_KEY,
    ),
)
