package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.commands.CommandBridge
import com.hereliesaz.geministrator.commands.CommandGate
import com.hereliesaz.geministrator.commands.CommandMcpServer
import com.hereliesaz.geministrator.commands.CommandToolSource
import com.hereliesaz.geministrator.commands.DesktopCommandShell
import com.hereliesaz.geministrator.unpackAppDocs
import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.DesktopDistributedComputeCredentialStore
import com.hereliesaz.geministrator.DesktopProviderCredentialStore
import com.hereliesaz.geministrator.DesktopRepositoryCredentialStore
import com.hereliesaz.geministrator.KeylessDefaults
import com.hereliesaz.geministrator.KeylessDefaultsState
import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.defaultsToApply
import com.hereliesaz.geministrator.ProviderEnablement
import com.hereliesaz.geministrator.QueenLevelStore
import com.hereliesaz.geministrator.RepositoryServiceCatalog
import com.hereliesaz.geministrator.SpendCapStore
import com.hereliesaz.geministrator.attachRoleLessonBank
import com.hereliesaz.geministrator.azphalt.SettingsAuthoredWorkflowStore
import com.hereliesaz.geministrator.control.ControlDraftOutcome
import com.hereliesaz.geministrator.control.RuntimeControlHost
import com.hereliesaz.geministrator.control.draftForControl
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.DesktopMcpCredentialStore
import com.hereliesaz.geministrator.mcp.AgentSecrets
import com.hereliesaz.geministrator.mcp.DefaultMcpTransportFactory
import com.hereliesaz.geministrator.mcp.DesktopMcpStdioLauncher
import com.hereliesaz.geministrator.mcp.McpHost
import com.hereliesaz.geministrator.mcp.McpServerStore
import com.hereliesaz.geministrator.mcp.McpToolSource
import com.hereliesaz.geministrator.mcp.McpConsentGate
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.hereliesaz.geministrator.memory.MemoryLineage
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.hereliesaz.geministrator.memory.desktopSqlMemoryBanks
import com.hereliesaz.geministrator.memory.procedural.desktopSqlProcedureCatalog
import com.hereliesaz.geministrator.persistence.desktopSqlWorkflowPersistence
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.llm.AnthropicProvider
import com.hereliesaz.geministrator.providers.llm.GeminiProvider
import com.hereliesaz.geministrator.providers.llm.HostedLlmProviders
import com.hereliesaz.geministrator.providers.llm.LlmApiKeyProvider
import com.hereliesaz.geministrator.providers.llm.OpenAiProvider
import com.hereliesaz.geministrator.providers.llm.TextGenerationApi
import com.hereliesaz.geministrator.providers.llm.XaiProvider
import com.hereliesaz.geministrator.providers.llm.configuredPlanningRuntime
import com.hereliesaz.geministrator.providers.llm.configuredPlanReviewer
import com.hereliesaz.geministrator.providers.llm.configuredQueenModel
import com.hereliesaz.geministrator.providers.llm.memoryTextApi
import com.hereliesaz.geministrator.launchSavedWorkflow
import com.hereliesaz.geministrator.workflow.schedule.objectiveProvenance
import com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime
import com.hereliesaz.geministrator.orchestration.PlanReviewer
import com.hereliesaz.geministrator.workflow.GitHubActionsExecutorIntegration
import com.hereliesaz.geministrator.workflow.GitHubRestActionsClient
import com.hereliesaz.geministrator.workflow.GitHubRestOpenCodeRunnerClient
import com.hereliesaz.geministrator.workflow.GitHubRestRepositoryOperationClient
import com.hereliesaz.geministrator.workflow.GitHubTokenProvider
import com.hereliesaz.geministrator.workflow.GitLabRestRepositoryOperationClient
import com.hereliesaz.geministrator.workflow.McpActionAttemptJournal
import com.hereliesaz.geministrator.workflow.McpActionExecutorIntegration
import com.hereliesaz.geministrator.workflow.OpenCodeActionsAgentProvider
import com.hereliesaz.geministrator.workflow.RepositoryOperationClient
import com.hereliesaz.geministrator.workflow.RepositoryOperationExecutorIntegration
import com.hereliesaz.geministrator.workflow.RepositoryServiceTokenProvider
import com.hereliesaz.geministrator.workflow.RoutingRepositoryOperationClient
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegration
import com.hereliesaz.geministrator.workflow.DeadlineHistory
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import com.hereliesaz.geministrator.workflow.improvement.SettingsImprovementStore
import com.hereliesaz.geministrator.workflow.improvement.SettingsQueenScoreStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import com.russhwolf.settings.Settings
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * An independent JVM process owns The Aive's actual runtime, provider sessions and durable SQLite
 * state. This is not a proxy for the Compose desktop application. Each process takes an OS file
 * lock before opening the database so two orchestrators never dispatch the same work.
 */
class HeadlessEngine private constructor(
    val runtime: ApplicationRuntime,
    val controlHost: RuntimeControlHost,
    val planner: OrchestrationAgentRuntime?,
    val reviewer: PlanReviewer?,
    /** The two-way tie-in for provider hosts, answered by `aive desk` (docs/MCP.md, "A desk for the headless engine"). */
    val hostBridge: com.hereliesaz.geministrator.hostbridge.HostBridgeEngine,
    val deskGate: com.hereliesaz.geministrator.hostbridge.KeeperDeskGate,
    /** Where a plan for a run asked for from outside waits for `aive desk` ([HeadlessLaunches]). */
    internal val planDesk: PlanDesk,
    /** The engine's own saved schedules (kept apart from the desktop app's); hosts propose into it and [startSchedules] ticks it. */
    val scheduleStore: com.hereliesaz.geministrator.workflow.schedule.WorkflowScheduleStore,
    /** The engine's own work, ended with it. */
    internal val scope: CoroutineScope,
    private val httpClient: HttpClient,
    private val channel: FileChannel,
    private val lock: FileLock,
    /** Where the chat bots, once `aive serve` starts them, receive a "Post to my chat" step's text (docs/Chat-Bots.md). */
    val chatPoster: java.util.concurrent.atomic.AtomicReference<com.hereliesaz.geministrator.chat.ChatBotManager?> =
        java.util.concurrent.atomic.AtomicReference(null),
    /** The compute pool this engine joined; null unless `aive serve` found it switched on (docs/CLI.md, "Compute pool"). */
    val pool: HeadlessPoolMember? = null,
    /** The linked source a remote prompt runs on, by provider id and model; null when it is not linked here. */
    internal val textApi: (providerId: String?, model: String?) -> TextGenerationApi? = { _, _ -> null },
    /** What the swarms remember, kept under this engine's own directory; null for an engine that only looks. */
    private val memory: MemoryLayerController? = null,
    /** The MCP servers, the app's own list; null for an engine that only looks. */
    internal val mcp: McpHost? = null,
    /** The paired app and the compute pool, as `aive-cli` keeps them. */
    internal val devices: HeadlessDevices? = null,
    /** Why the pool kept in [devices] was not joined, or null. */
    internal val poolTrouble: String? = null,
    /** The command tool the command-line agents reach; null where nobody can be asked about a command. */
    private val commandServer: CommandMcpServer? = null,
) : AutoCloseable {
    /** Says on the terminal what the pool connection is doing: joined, lost, refused by the relay, or removed from the pool. */
    fun reportPool(say: (String) -> Unit) {
        val member = pool ?: return
        val configuration = member.configuration
        say(
            "Compute pool ${configuration.poolId}: joining as ${configuration.displayName} (node ${configuration.nodeId}), " +
                if (configuration.sharingEnabled) "taking work." else "not taking work.",
        )
        say("Compute pool: pair another device with this one by its code, ${member.session.ownPairingCode} (node ${configuration.nodeId}).")
        if (configuration.pairedNodes.isEmpty()) {
            say("Compute pool: no paired device, so no task is sent or taken. Set AIVE_COMPUTE_PAIRED_NODES to nodeId=code pairs.")
        }
        member.notice?.let(say)
        val client = member.session.client
        scope.launch { client.connected.dropWhile { !it }.collect { say(if (it) "Compute pool: connected." else "Compute pool: disconnected.") } }
        scope.launch { client.errors.collect { say("Compute pool: ${it.message}") } }
        scope.launch { client.revoked.first { it }; say("Compute pool: this device was removed from the pool.") }
        scope.launch {
            client.needsInvite.first { it }
            say("Compute pool: joining needs AIVE_COMPUTE_INVITE, a code made on a device already in the pool, or AIVE_RELAY_OWNER_TOKEN. Start again with one.")
        }
    }

    /**
     * Starts the schedule ticker (docs/Scheduled-Workflows.md) for as long as this engine lives: `aive serve` calls it, `aive run` never does.
     * It starts a due hive as drawn, with the schedule's objective as outside content: a hive that holds an Orchestrator is not planned and
     * nothing is approved here, so every step that asks still waits for the keeper (a terminal, or `aive desk`). A schedule whose time passed
     * while the engine was down starts once at the next look, as in the app.
     */
    fun startSchedules() {
        scope.launch {
            com.hereliesaz.geministrator.workflow.schedule.ScheduleTicker(
                store = scheduleStore,
                now = System::currentTimeMillis,
                runActive = { due -> runtime.isHiveRunning(due.workflowId) },
                start = { due ->
                    val hive = startableHives().firstOrNull { it.id.value == due.workflowId } ?: error("The hive is gone")
                    runtime.launchSavedWorkflow(
                        definition = hive,
                        projectName = "Scheduled",
                        objective = due.objective,
                        objectiveProvenance = due.objectiveProvenance(),
                        show = false,
                    )
                },
                log = { com.hereliesaz.geministrator.log.AppLog.record("AiveSchedule", it) },
                vet = { due ->
                    val hives = startableHives()
                    hives.firstOrNull { it.id.value == due.workflowId }
                        ?.let { com.hereliesaz.geministrator.workflow.schedule.ScheduleVetting.vet(it, hives.associateBy { h -> h.id }) }
                },
                deviceUtcOffsetMinutes = { java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000 },
            ).run()
        }
    }

    /** The hives a schedule may start here: those that come with the app, then the saved ones (the creative suite needs the desktop's frames and ffmpeg steps). */
    private suspend fun startableHives(): List<com.hereliesaz.geministrator.domain.WorkflowDefinition> = headlessHives(runtime)

    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Safe to call twice: `aive serve` closes from its shutdown hook as well as on its way out. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        // Sessions are ended and any role kit or worktree a host left is taken out before the runtime goes.
        runCatching { kotlinx.coroutines.runBlocking { hostBridge.shutDown() } }
        runtime.close()
        commandServer?.close()
        memory?.detach()
        // A local server is a process of its own: it is ended with the engine.
        mcp?.let { host -> runCatching { kotlinx.coroutines.runBlocking { host.close() } } }
        pool?.close()
        scope.cancel()
        httpClient.close()
        lock.release()
        channel.close()
    }

    companion object {
        /** The root is deliberately different from the desktop app's ~/.aive/workflows.db. */
        fun defaultDirectory(env: Map<String, String> = System.getenv()): File =
            File(env["AIVE_HEADLESS_HOME"]?.takeIf(String::isNotBlank)
                ?: File(System.getProperty("user.home"), ".aive/headless").path).absoluteFile

        suspend fun open(
            directory: File = defaultDirectory(),
            env: Map<String, String> = System.getenv(),
            /** The compute pool to join for as long as the engine lives; only `aive serve` passes one. */
            poolSettings: HeadlessPoolSettings? = null,
            /** Asks the person at the terminal whether an agent may have a secret; with no one to ask, only what was given before is. */
            consent: McpConsentGate = McpConsentGate.DenyUnasked,
            /** Asks whether an agent's command may run; null where nobody can be asked, and then no agent is offered the tool. */
            commands: CommandGate? = null,
            /** Do what the app does at start (link the free keyless Sources, unpack the documentation); the `aive` commands pass true. */
            appStart: Boolean = false,
            /** Open the store only to read it: no run is resumed and no model is asked anything. */
            lookOnly: Boolean = false,
            /** With no pool in the environment, join the one `aive-cli` was told to; only `aive serve` passes it. */
            storedPool: Boolean = false,
        ): HeadlessEngine {
            require(directory.isDirectory || directory.mkdirs()) { "Cannot create headless state directory" }
            val channel = FileChannel.open(
                File(directory, "engine.lock").toPath(),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE,
            )
            val lock = try {
                channel.tryLock() ?: error("Another The Aive headless engine is using this state directory")
            } catch (failure: java.nio.channels.OverlappingFileLockException) {
                channel.close()
                error("Another The Aive headless engine is using this state directory")
            } catch (failure: Throwable) {
                channel.close()
                throw failure
            }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val httpClient = HttpClient(CIO)
            var pool: HeadlessPoolMember? = null
            var memory: MemoryLayerController? = null
            var mcp: McpHost? = null
            var commandServer: CommandMcpServer? = null
            try {
                // The two-way tie-in: hosts read and file requests; only a keeper desk (`aive desk`) answers them. The runtime and the desk
                // gate are not built yet, so both are reached through references the engine fills in below.
                val runtimeRef = java.util.concurrent.atomic.AtomicReference<ApplicationRuntime?>(null)
                val gateRef = java.util.concurrent.atomic.AtomicReference<com.hereliesaz.geministrator.hostbridge.KeeperDeskGate?>(null)
                val scheduleStore = com.hereliesaz.geministrator.workflow.schedule.SettingsWorkflowScheduleStore(
                    storageKey = "aive.headless.schedules.${directory.canonicalPath.hashCode().toUInt().toString(16)}",
                )
                val bridge = com.hereliesaz.geministrator.DesktopHostServices.create(
                    runtime = runtimeRef::get,
                    schedules = scheduleStore,
                    dataDir = File(directory, "host-bridge"),
                    deskPresent = { gateRef.get()?.attached() == true },
                    declineUnattendedAfterMillis = HeadlessDesk.declineAfterMillis(env),
                )
                if (appStart) unpackAppDocs(File(directory, "app-docs"))
                val kept = HeadlessSecrets.kept()
                val agentSecrets = AgentSecrets(kept, consent)
                // The `aive` commands also take what the app or `aive-cli` saved on this computer; the environment wins over it.
                val saved = appStart && !lookOnly
                val providerCredentials = (if (appStart) HeadlessCredentials.keyless() else emptyMap()) +
                    (if (saved) DesktopProviderCredentialStore().readAll() else emptyMap()) +
                    HeadlessSecrets.resolve(HeadlessCredentials.providers(env), agentSecrets) + HeadlessSecrets.remoteAgents(kept)
                val repositoryCredentials = (if (saved) DesktopRepositoryCredentialStore().readAll() else emptyMap()) +
                    HeadlessSecrets.resolve(HeadlessCredentials.repositories(env), agentSecrets)
                // The app's own servers, tokens and secrets. A call to a server not always allowed asks [consent].
                mcp = if (lookOnly) null else McpHost(
                    store = McpServerStore(),
                    vault = DesktopMcpCredentialStore(),
                    transports = DefaultMcpTransportFactory(httpClient, DesktopMcpStdioLauncher),
                    consent = consent,
                    stdioSupported = true,
                )
                val commandBridge = commands?.takeUnless { lookOnly }?.let { CommandBridge(DesktopCommandShell(), it) }
                commandServer = commandBridge?.let(::CommandMcpServer)
                val servers = mcp
                val tools: McpToolSource? = if (commandBridge != null && servers != null) CommandToolSource(servers, commandBridge) else servers
                val providers = headlessProviders(providerCredentials, repositoryCredentials, httpClient, agentSecrets, tools, commandServer = commandServer) +
                    // A role may prefer this one by id: its steps go to a session of another program that was allowed to work in that role.
                    com.hereliesaz.geministrator.hostbridge.ExternalSessionAgentProvider(bridge.board, bridge.workspaces)
                val chatPoster = java.util.concurrent.atomic.AtomicReference<com.hereliesaz.geministrator.chat.ChatBotManager?>(null)
                val integrations = headlessExecutors(repositoryCredentials, httpClient, chatPoster, mcp)
                val persistence = desktopSqlWorkflowPersistence(File(directory, "workflows.db"))
                // Role kits for CLI runs are built from this engine's own stored roles, not the desktop app's.
                com.hereliesaz.geministrator.RoleKitSource.installed = { persistence.roles.all() }
                val devices = HeadlessDevices(directory, env)
                var poolTrouble: String? = null
                val trusted = persistence.projects.all().mapNotNull { it.repository }
                pool = if (poolSettings != null) {
                    HeadlessPoolMember.create(
                        settings = poolSettings,
                        directory = directory,
                        env = env,
                        integrations = integrations,
                        repositoryCredentials = repositoryCredentials,
                        trustedRepositories = trusted,
                    )
                } else if (storedPool) {
                    // A pool kept here that cannot be joined must not keep the engine from starting: the terminal says why.
                    try {
                        devices.storedPool()?.let { settings ->
                            HeadlessPoolMember.create(
                                settings = settings,
                                directory = directory,
                                env = env,
                                integrations = integrations,
                                repositoryCredentials = repositoryCredentials,
                                trustedRepositories = trusted,
                                storedPoolToken = { devices.poolToken() ?: DesktopDistributedComputeCredentialStore().readToken() },
                            )
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        poolTrouble = failure.message ?: failure.javaClass.simpleName
                        null
                    }
                } else {
                    null
                }
                // Attached before the runtime, so a resumed swarm is remembered from its first step.
                memory = if (lookOnly) null else headlessMemory(directory, scope).also { it.attach() }
                // The caps and the queen's level are the keeper's own, shared with the app; the scores and her suggestions are about
                // this engine's swarms, so they are kept under this engine's own keys.
                val settings = Settings()
                val caps = SpendCapStore(settings)
                val level = QueenLevelStore(settings)
                val own = directory.canonicalPath.hashCode().toUInt().toString(16)
                val runtime = ApplicationRuntime.create(
                    providers = providers,
                    scope = scope,
                    persistence = persistence,
                    executorIntegrations = pool?.session?.executorIntegrations ?: integrations,
                    // Its memory banks are Rust's already; the habit observers read each run through Rust too (no replay ledger here).
                    nativeHabitObservers = true,
                    resumeRuns = !lookOnly,
                    spendCaps = { caps.caps },
                    queenLevel = { level.level },
                    queenLedger = SettingsImprovementStore(key = "aive.headless.improvements.$own"),
                    queenScoreStore = SettingsQueenScoreStore(key = "aive.headless.scores.$own"),
                    deadlineHistory = DeadlineHistory(settings),
                )
                memory?.let { layer ->
                    // A trained specialist the keeper approves keeps its lessons here (docs/architecture/MEMORY.md).
                    runtime.attachRoleLessonBank(layer)
                    scope.launch {
                        while (true) {
                            val (running, waiting) = runtime.swarmActivity()
                            layer.setSwarm(running, waiting)
                            delay(SWARM_LOOK_MILLIS)
                        }
                    }
                }
                // The queen's model for disputes: the Source pinned on her role, else automatic; none linked means she is away.
                // Setting it takes up the reviews and training rounds that were waiting, so an engine that only looks does not.
                if (!lookOnly) runtime.disputeModelSource = com.hereliesaz.geministrator.queen.DisputeModelSource { roles ->
                    configuredQueenModel(providerCredentials, com.hereliesaz.geministrator.queen.orchestratorPin(roles))?.let { model ->
                        com.hereliesaz.geministrator.DisputeModels(model, com.hereliesaz.geministrator.queen.disputeVoices(model, roles))
                    }
                }
                runtimeRef.set(runtime)
                val hostRef = java.util.concurrent.atomic.AtomicReference<RuntimeControlHost?>(null)
                val planDesk = PlanDesk(
                    inner = bridge,
                    deskPresent = { gateRef.get()?.attached() == true },
                    declineAfterMillis = HeadlessDesk.declineAfterMillis(env),
                )
                val gate = com.hereliesaz.geministrator.hostbridge.KeeperDeskGate(
                    desk = planDesk,
                    now = { System.currentTimeMillis() },
                    approvals = { hostRef.get()?.listApprovals() ?: kotlinx.serialization.json.JsonNull },
                    approveCreature = { runId, creatureId -> approveForDesk(runtime, runId, creatureId) },
                    declineAfterMillis = HeadlessDesk.declineAfterMillis(env),
                    audit = { line -> com.hereliesaz.geministrator.log.AppLog.record("desk", line) },
                ).also { gateRef.set(it) }
                val planner = configuredPlanningRuntime(providerCredentials)
                val reviewer = configuredPlanReviewer(providerCredentials)
                val authored = SettingsAuthoredWorkflowStore(
                    storageKey = "aive.headless.authored.${directory.canonicalPath.hashCode().toUInt().toString(16)}",
                )
                val draft: (suspend (String) -> ControlDraftOutcome)? =
                    if (planner == null) null else {
                        { prompt: String -> runtime.draftForControl(prompt, planner, reviewer) }
                    }
                val host = RuntimeControlHost(
                    runtime = { runtime },
                    authoredStore = authored,
                    drafter = { draft },
                    appVersion = "headless",
                    sourcesView = { com.hereliesaz.geministrator.ControlViews.sources() },
                    agentsView = { com.hereliesaz.geministrator.ControlViews.agents() },
                    settingsView = {
                        buildJsonObject {
                            put("runtime", "headless")
                            put("control", "loopback")
                        }
                    },
                    allowRemoteApproval = { env["AIVE_ALLOW_REMOTE_APPROVAL"] == "1" },
                    bridge = bridge,
                    desk = gate,
                    keeper = com.hereliesaz.geministrator.control.RuntimeKeeperBridge(
                        runtime = { runtime },
                        memory = memory,
                        schedules = scheduleStore,
                        mcp = mcp,
                        appSettings = true,
                        hives = ::headlessHives,
                    ),
                )
                hostRef.set(host)
                pool?.session?.start()
                return HeadlessEngine(
                    runtime, host, planner, reviewer, bridge, gate, planDesk, scheduleStore, scope, httpClient, channel, lock, chatPoster, pool,
                    textApi = { providerId, model -> memoryTextApi(providerCredentials, providerId, model) },
                    memory = memory,
                    mcp = mcp,
                    devices = devices,
                    poolTrouble = poolTrouble,
                    commandServer = commandServer,
                )
            } catch (failure: Throwable) {
                commandServer?.close()
                memory?.detach()
                pool?.close()
                httpClient.close()
                scope.cancel()
                lock.release()
                channel.close()
                throw failure
            }
        }
    }
}

private const val SWARM_LOOK_MILLIS = 5_000L

/**
 * The app's memory layer over this engine's own directory: one Rust bank to a swarm, the lineage and bank list in one file. No
 * model stage is hosted here, so consolidation is the programmatic clerks' (docs/architecture/HEADLESS_MEMORY_ENGINE.md).
 */
private fun headlessMemory(directory: File, scope: CoroutineScope): MemoryLayerController {
    val home = File(directory, "memory")
    File(home, "banks").let { require(it.isDirectory || it.mkdirs()) { "Cannot create the memory directory" } }
    val index = FileSettings(File(home, "memory-index.json"), readOnly = false)
    val lineage = MemoryLineage(index)
    return MemoryLayerController(
        banks = desktopSqlMemoryBanks(home, index),
        settingsStore = MemoryLayerSettingsStore(index),
        engineProvider = object : MemoryEngineProvider {},
        scope = scope,
        lineage = lineage,
        procedureCatalog = desktopSqlProcedureCatalog(lineage, File(home, "procedures")),
    )
}

/** What the keeper desk's policy is, read from the environment. */
internal object HeadlessDesk {
    /** `AIVE_DESK_DECLINE_AFTER_SECONDS`: with no desk attached, a host request still unanswered after this long is declined. Default 600; `0` or `off` lets it wait. */
    fun declineAfterMillis(env: Map<String, String>): Long? {
        val raw = env["AIVE_DESK_DECLINE_AFTER_SECONDS"]?.trim()?.lowercase()
        if (raw == null || raw.isEmpty()) return 600_000L
        if (raw == "off" || raw == "0") return null
        return raw.toLongOrNull()?.takeIf { it in 10..86_400 }?.times(1000) ?: 600_000L
    }
}

/** Approves one creature waiting in a live run, for the keeper desk: the same check the control API makes, on the desk's own credential. */
private suspend fun approveForDesk(runtime: ApplicationRuntime, runId: String, creatureId: String): String {
    val run = com.hereliesaz.geministrator.domain.WorkflowRunId(runId)
    require(run in runtime.liveRunIds()) { "That run is not live." }
    runtime.approveTask(com.hereliesaz.geministrator.domain.TaskDefinitionId(creatureId), run)
    return "Approved. The run's record shows an approval decision like any other."
}

/** The credentials are injected from the environment, never written to run state or diagnostics. */
internal object HeadlessCredentials {
    private val providerVars = mapOf(
        ProviderCatalog.OPENAI_ID to "OPENAI_API_KEY",
        ProviderCatalog.ANTHROPIC_ID to "ANTHROPIC_API_KEY",
        ProviderCatalog.GEMINI_ID to "GEMINI_API_KEY",
        ProviderCatalog.XAI_ID to "XAI_API_KEY",
        ProviderCatalog.DEEPSEEK_ID to "DEEPSEEK_API_KEY",
        ProviderCatalog.GROQ_ID to "GROQ_API_KEY",
        ProviderCatalog.CEREBRAS_ID to "CEREBRAS_API_KEY",
        ProviderCatalog.MISTRAL_ID to "MISTRAL_API_KEY",
        ProviderCatalog.HUGGING_FACE_ID to "HF_TOKEN",
        ProviderCatalog.OPENROUTER_ID to "OPENROUTER_API_KEY",
        ProviderCatalog.TOGETHER_ID to "TOGETHER_API_KEY",
        ProviderCatalog.FIREWORKS_ID to "FIREWORKS_API_KEY",
        ProviderCatalog.PERPLEXITY_ID to "PERPLEXITY_API_KEY",
        ProviderCatalog.COHERE_ID to "COHERE_API_KEY",
        ProviderCatalog.NVIDIA_ID to "NVIDIA_API_KEY",
        ProviderCatalog.SAMBANOVA_ID to "SAMBANOVA_API_KEY",
        ProviderCatalog.LIQUID_ID to "LIQUID_API_KEY",
        ProviderCatalog.OLLAMA_CLOUD_ID to "OLLAMA_API_KEY",
        ProviderCatalog.ZAI_ID to "ZAI_API_KEY",
        ProviderCatalog.META_ID to "META_API_KEY",
    )
    /** Every id an environment credential is for: what a secret can be given to, besides an agent. */
    val ids: Set<String> get() = providerVars.keys + RepositoryServiceCatalog.GITHUB_ID + RepositoryServiceCatalog.GITLAB_ID

    fun providers(env: Map<String, String>): Map<String, String> =
        providerVars.mapNotNull { (id, variable) ->
            env[variable]?.trim()?.takeIf(String::isNotEmpty)?.let { id to it }
        }.toMap()

    /** The free keyless Sources, unless they were all switched off; `aive sources disable` turns one off. */
    fun keyless(): Map<String, String> =
        defaultsToApply(KeylessDefaultsState(emptySet(), emptySet(), KeylessDefaults.allOff()))
            .connect.associateWith { ProviderCatalog.ANONYMOUS_CREDENTIAL }

    fun repositories(env: Map<String, String>): Map<String, String> =
        mapOf(
            RepositoryServiceCatalog.GITHUB_ID to "GITHUB_TOKEN",
            RepositoryServiceCatalog.GITLAB_ID to "GITLAB_TOKEN",
        ).mapNotNull { (id, variable) ->
            env[variable]?.trim()?.takeIf(String::isNotEmpty)?.let { id to it }
        }.toMap()
}

/**
 * The providers the headless engine runs with, less the Sources the keeper switched off (`aive sources disable`, or the desktop app's
 * Settings > Sources: one durable set, [ProviderEnablement]). Read when the engine starts, so a switch flipped later applies at the next start.
 */
internal fun headlessProviders(
    credentials: Map<String, String>,
    repositories: Map<String, String>,
    client: HttpClient,
    secrets: AgentSecrets? = null,
    tools: McpToolSource? = null,
    commandServer: CommandMcpServer? = null,
    enabled: (String) -> Boolean = ProviderEnablement::isEnabled,
): List<AgentProvider> = buildList {
    addAll(HostedLlmProviders.configured(credentials, tools, secrets))
    credentials[ProviderCatalog.OPENAI_ID]?.let { key -> add(OpenAiProvider(LlmApiKeyProvider { key }, tools = tools)) }
    credentials[ProviderCatalog.ANTHROPIC_ID]?.let { key -> add(AnthropicProvider(LlmApiKeyProvider { key }, tools = tools)) }
    credentials[ProviderCatalog.GEMINI_ID]?.let { key -> add(GeminiProvider(LlmApiKeyProvider { key }, tools = tools)) }
    credentials[ProviderCatalog.XAI_ID]?.let { key -> add(XaiProvider(LlmApiKeyProvider { key }, tools = tools)) }
    // The vendor CLIs the owner turned on with `aive agents enable`; they run only after a person-approved plan (docs/Local-CLI-Agents.md).
    addAll(com.hereliesaz.geministrator.configuredCliProviders(secrets = secrets, commands = commandServer))
    repositories[RepositoryServiceCatalog.GITHUB_ID]?.let { token ->
        add(OpenCodeActionsAgentProvider(GitHubRestOpenCodeRunnerClient(GitHubTokenProvider { token }, client)))
    }
}.filter { enabled(it.id.value) }

private fun headlessExecutors(
    repositories: Map<String, String>,
    client: HttpClient,
    chatPoster: java.util.concurrent.atomic.AtomicReference<com.hereliesaz.geministrator.chat.ChatBotManager?>,
    mcp: McpHost?,
): TaskExecutorIntegrationRegistry {
    val integrations = mutableListOf<TaskExecutorIntegration>()
    // Replays a habit made of an agent's own MCP call, with no model call, through the same consent.
    if (mcp != null) {
        integrations += McpActionExecutorIntegration(
            source = { mcp },
            body = { workflowId, address -> MemoryRuntimeBridge.actionBodyReader?.invoke(workflowId, address) },
            attempts = McpActionAttemptJournal.durable(),
        )
    }
    // Fails the step with a plain reason until `aive serve` has started a paired chat bot.
    integrations += com.hereliesaz.geministrator.chat.ChatPostExecutorIntegration { text -> chatPoster.get()?.postToKeeper(text) ?: 0 }
    val repositoryClients = mutableListOf<RepositoryOperationClient>()
    repositories[RepositoryServiceCatalog.GITHUB_ID]?.let { token ->
        repositoryClients += GitHubRestRepositoryOperationClient(
            tokenProvider = RepositoryServiceTokenProvider { token },
            httpClient = client,
        )
        integrations += GitHubActionsExecutorIntegration(
            GitHubRestActionsClient(httpClient = client, tokenProvider = GitHubTokenProvider { token }),
        )
    }
    repositories[RepositoryServiceCatalog.GITLAB_ID]?.let { token ->
        repositoryClients += GitLabRestRepositoryOperationClient(
            tokenProvider = RepositoryServiceTokenProvider { token },
            httpClient = client,
        )
    }
    if (repositoryClients.isNotEmpty()) {
        integrations += RepositoryOperationExecutorIntegration(RoutingRepositoryOperationClient(repositoryClients))
    }
    return TaskExecutorIntegrationRegistry(integrations)
}

/** The hives this engine's schedules may start: the coding suite, then the saved ones. */
private suspend fun headlessHives(runtime: ApplicationRuntime): List<com.hereliesaz.geministrator.domain.WorkflowDefinition> {
    val builtIn = com.hereliesaz.geministrator.workflow.CodingWorkflowSuite.definitions()
    val saved = runtime.persistence.definitions.all().filter { s -> builtIn.none { it.id == s.id } }
    return builtIn + saved.sortedBy { it.name.lowercase() }
}
