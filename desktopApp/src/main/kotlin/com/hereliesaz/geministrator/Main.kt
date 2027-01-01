package com.hereliesaz.geministrator

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.distributed.ComputeNodeDescriptor
import com.hereliesaz.geministrator.distributed.DistributedComputeUiState
import com.hereliesaz.geministrator.distributed.SettingsDistributedComputeConfigurationStore
import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.memory.OrtLoraAdapter
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.onDeviceTextProviderOrNull
import com.hereliesaz.geministrator.providers.llm.AnthropicProvider
import com.hereliesaz.geministrator.providers.llm.FilmFramesExecutorIntegration
import com.hereliesaz.geministrator.providers.llm.OpenAiFilmImageApi
import com.hereliesaz.geministrator.providers.llm.GeminiProvider
import com.hereliesaz.geministrator.providers.llm.GitLabWorkspaceAgentProvider
import com.hereliesaz.geministrator.providers.llm.GitLabWorkspaceTokenProvider
import com.hereliesaz.geministrator.providers.llm.HostedLlmProviders
import com.hereliesaz.geministrator.providers.llm.LlmApiKeyProvider
import com.hereliesaz.geministrator.providers.llm.NodeCharacterImagePipelineExecutorIntegration
import com.hereliesaz.geministrator.providers.llm.StoreNodeCharacterRigPipelineExecutorIntegration
import com.hereliesaz.geministrator.providers.llm.NativeLlmApis
import com.hereliesaz.geministrator.providers.llm.OpenAiProvider
import com.hereliesaz.geministrator.providers.llm.TextGenerationApi
import com.hereliesaz.geministrator.providers.llm.XaiProvider
import com.hereliesaz.geministrator.workflow.GitHubActionsExecutorIntegration
import com.hereliesaz.geministrator.workflow.GitHubRestActionsClient
import com.hereliesaz.geministrator.workflow.GitHubRestOpenCodeRunnerClient
import com.hereliesaz.geministrator.workflow.GitHubRestRepositoryOperationClient
import com.hereliesaz.geministrator.workflow.GitHubTokenProvider
import com.hereliesaz.geministrator.workflow.OpenCodeActionsAgentProvider
import com.hereliesaz.geministrator.workflow.GitLabRestRepositoryOperationClient
import com.hereliesaz.geministrator.workflow.RepositoryOperationExecutorIntegration
import com.hereliesaz.geministrator.workflow.RepositoryServiceTokenProvider
import com.hereliesaz.geministrator.workflow.RoleSurfaceRuntimeRegistry
import com.hereliesaz.geministrator.workflow.RoutingRepositoryOperationClient
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import com.hereliesaz.geministrator.workflow.TestRunnerExecutorIntegration
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.desktop.AppReopenedListener
import java.awt.desktop.QuitResponse
import java.util.UUID
import javax.swing.JFileChooser
import javax.swing.UIManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import com.hereliesaz.geministrator.orchestration.OrchestrationQuestion
import com.hereliesaz.geministrator.orchestration.PreferLocalOrchestrationAgentRuntime
import com.hereliesaz.geministrator.providers.llm.TextGenerationOrchestrationAgentRuntime
import com.hereliesaz.geministrator.providers.llm.configuredPlanReviewer
import com.hereliesaz.geministrator.providers.llm.configuredQueenModel
import com.hereliesaz.geministrator.providers.llm.configuredPlanningRuntime
import com.hereliesaz.geministrator.providers.llm.memoryTextApi
import com.hereliesaz.geministrator.remote.RelayProtocol
import com.hereliesaz.geministrator.remote.handJoinedLaunch
import com.hereliesaz.geministrator.remote.joinLaunchQueues
import com.hereliesaz.geministrator.memory.DesktopOrtMemorySessionManager
import com.hereliesaz.geministrator.memory.HostedMemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.hereliesaz.geministrator.memory.MemoryMicroAgentPlatform
import com.hereliesaz.geministrator.memory.desktopSqlMemoryBanks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext

fun main() {
    chooseRenderApi()
    // Before anything opens a credential store, a database or a port: a copy already open on this data shows its window, and this one ends.
    val instance = DesktopInstance()
    val start = instance.start()
    if (start is DesktopInstance.Start.AlreadyOpen) return
    com.hereliesaz.geministrator.telemetry.TraceHeaderVaults.installed = DesktopTraceHeaderVault(DesktopChatBotCredentialStore())
    // A crash leaves a note on this computer (~/.aive/crash.log); it is sent only if the keeper adds it to a report they share.
    DesktopCrashLog.install()
    if (start is DesktopInstance.Start.NoLock) {
        AppLog.record("DesktopInstance", "Started without the lock that keeps a second copy off this data: ${DesktopCrashLog.redactPaths(start.reason)}")
    }
    // File choosers are Swing; without this they draw in Swing's own Metal theme instead of the
    // operating system's, which clashes with both the app and the desktop.
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    AzphaltMotion.platformReduceMotion = shouldReduceMotion(
        animatorDurationScale = null,
        systemPrefersReduced = desktopPrefersReducedMotion(),
    )
    // The operating system's own preference, asked in the background: it can only turn motion off.
    DesktopOsReduceMotion.askInBackground { AzphaltMotion.platformReduceMotion = true }
    // What the machine says about itself (battery, heat) steers the heavy options (docs/architecture/ADAPTIVE_RESOURCES.md).
    DesktopDeviceConditions().let { conditions -> DeviceResources.source = { conditions.read() } }
    val providerCredentialStore = DesktopProviderCredentialStore()
    // Which models a Source has, asked of the Source itself when the keeper opens its Model row.
    ModelListHost.lister = com.hereliesaz.geministrator.providers.llm.HostedModelLists {
        withContext(Dispatchers.IO) { readDesktopProviderCredentials(providerCredentialStore) }
    }
    // Gemini in Google Search needs a Chromium-based browser on this computer (a Source the keeper adds on purpose).
    ChromiumLocator.find()?.let { chromium ->
        com.hereliesaz.geministrator.providers.llm.GoogleAiModeHost.install(DesktopAiModeBrowser(chromium))
        // Claude, ChatGPT and Gemini through the keeper's own signed-in account (docs/Web-Sessions.md): their own browser to sign in, the OS's protected store for the session.
        com.hereliesaz.geministrator.providers.llm.WebSessionHost.install(DesktopWebSessions(chromium, providerCredentialStore))
    }
    val projectFileService = DesktopProjectFileService()
    // A folder the keeper picks for a project's artifacts (docs/Artifact-Folders.md).
    ArtifactFolderHost.service = DesktopArtifactFolderService()
    val repositoryCredentialStore = DesktopRepositoryCredentialStore()
    // The app's documentation, in a folder agents may read without asking.
    CoroutineScope(Dispatchers.IO).launch { unpackAppDocs(java.io.File(System.getProperty("user.home"), ".aive/app-docs")) }
    // Keyless sources start on, once each: a source the keeper disconnects later stays off (docs/Keepers-Room.md).
    KeylessDefaults.pending(readDesktopProviderCredentials(providerCredentialStore).keys).let { plan ->
        plan.connect.forEach { id -> runCatching { providerCredentialStore.write(id, ProviderCatalog.ANONYMOUS_CREDENTIAL) } }
        KeylessDefaults.commit(plan)
    }
    val initialProviderCredentials = readDesktopProviderCredentials(providerCredentialStore)
    val initialRepositoryCredentials = readDesktopRepositoryCredentials(repositoryCredentialStore)
    val computeConfigurationStore = SettingsDistributedComputeConfigurationStore()
    val computeCredentialStore = DesktopDistributedComputeCredentialStore()
    var initialComputeConfiguration = computeConfigurationStore.read()
    if (initialComputeConfiguration.nodeId.isBlank() || initialComputeConfiguration.displayName.isBlank()) {
        initialComputeConfiguration = initialComputeConfiguration.copy(
            nodeId = initialComputeConfiguration.nodeId.ifBlank { UUID.randomUUID().toString() },
            displayName = initialComputeConfiguration.displayName.ifBlank {
                val osName = System.getProperty("os.name", "Desktop").trim()
                val user = System.getProperty("user.name", "").trim()
                listOf(user, osName).filter(String::isNotBlank).joinToString(" · ").ifBlank { "Desktop" }
            },
        )
        computeConfigurationStore.write(initialComputeConfiguration)
    }
    // Held here, not in the window: the keeper's terminal changes sharing too.
    val computeSetting = kotlinx.coroutines.flow.MutableStateFlow(initialComputeConfiguration)
    val initialComputeToken = computeCredentialStore.readToken()
    val relayOwnerStore = DesktopDistributedComputeCredentialStore.forRelayOwner()
    fun readRelayOwnerToken(): String? = DesktopDistributedComputeCredentialStore.preferredOwnerToken(
        relayOwnerStore.readToken(),
        System.getenv("AIVE_RELAY_OWNER_TOKEN"),
    )
    // The compute node's signing key, read from (or created in) the OS credential store once.
    val nodeIdentityStore = DesktopDistributedComputeCredentialStore.forNodeIdentity()
    var computeNodeSignerCache: DesktopComputeNodeSigner? = null
    var computeNodeSignerProblem: String? = null
    // Only a success is kept: an unreadable store is retried the next time the session is rebuilt.
    val computeNodeSigner = {
        computeNodeSignerCache ?: runCatching { DesktopComputeNodeSigner.loadOrCreate(nodeIdentityStore) }
            .onFailure { computeNodeSignerProblem = it.message }
            .onSuccess { computeNodeSignerProblem = nodeIdentityStore.notice }
            .getOrNull()
            ?.also { computeNodeSignerCache = it }
    }
    val httpClient = HttpClient(CIO)
    // Signing in to a Source's own account in the browser; Hugging Face and Pollinations need the public client ids the build was given.
    val sourceAccountSignIn = BrowserSourceAccountSignIn(
        openRouter = OpenRouterAccountAuthorization(httpClient),
        device = ProviderDeviceAuthorization(
            client = httpClient,
            clientIds = mapOf(
                ProviderCatalog.HUGGING_FACE_ID to System.getProperty("aive.huggingfaceOAuthClientId").orEmpty(),
                ProviderCatalog.POLLINATIONS_ID to System.getProperty("aive.pollinationsOAuthClientId").orEmpty(),
            ),
        ),
    )
    // Google sign-in needs the build's "Desktop app" client (gradle.properties, docs/Google-Drive.md); without one it is not offered.
    val googleSignIn = System.getProperty("aive.googleOAuthDesktopClientId")?.takeIf { it.isNotBlank() }?.let { clientId ->
        DesktopGoogleSignIn(httpClient, clientId, System.getProperty("aive.googleOAuthDesktopClientSecret").orEmpty())
    }
    val initialGoogleCredential = googleSignIn?.let { repositoryCredentialStore.read(RepositoryServiceCatalog.GOOGLE_ID) }
    // Models and updates are gigabytes: their own client, with no limit on how long a whole file may take.
    val downloadClient = desktopDownloadClient()
    // Spreadsheet and SQLite role surfaces (docs/architecture/ROLE_EXECUTION_SOURCES.md): resolved for a role's
    // prompt, local scripts and GitHub Actions, and mutated by a script's result, as on Android.
    val roleSurfaceRuntime = RoleSurfaceRuntimeRegistry(listOf(DesktopRoleSurfaceIntegration(httpClient)))
    // MCP servers the keeper connects (docs/architecture/MCP_HOST.md); local ones run as processes.
    val mcpConsent = com.hereliesaz.geministrator.mcp.PromptingMcpConsentGate()
    val mcpElicitation = com.hereliesaz.geministrator.mcp.PromptingMcpElicitationGate()
    val mcpHost = com.hereliesaz.geministrator.mcp.McpHost(
        store = com.hereliesaz.geministrator.mcp.McpServerStore(),
        vault = DesktopMcpCredentialStore(),
        transports = com.hereliesaz.geministrator.mcp.DefaultMcpTransportFactory(
            httpClient,
            com.hereliesaz.geministrator.mcp.DesktopMcpStdioLauncher,
        ),
        consent = mcpConsent,
        stdioSupported = true,
        elicitation = mcpElicitation,
    )
    // The same secrets and questions, for vendor CLIs and remote agents.
    val agentSecrets = com.hereliesaz.geministrator.mcp.AgentSecrets(mcpHost.secrets, mcpConsent)
    // Code execution with MCP: a script sandbox over the same tools and consent, off until the
    // keeper turns it on (docs/architecture/MCP_HOST.md, "Code execution").
    val codeExecution = com.hereliesaz.geministrator.mcp.CodeExecutionToolSource(
        inner = mcpHost,
        runtime = com.hereliesaz.geministrator.mcp.QuickJsScriptSandbox(),
        settings = com.hereliesaz.geministrator.mcp.CodeExecutionSettings(),
    )
    // Agents' commands (docs/Commands.md): asked about one at a time, and run as you. What you allow lasts until the app quits.
    val commandGate = com.hereliesaz.geministrator.commands.PromptingCommandGate()
    val commandBridge = com.hereliesaz.geministrator.commands.CommandBridge(com.hereliesaz.geministrator.commands.DesktopCommandShell(), commandGate)
    val commandServer = com.hereliesaz.geministrator.commands.CommandMcpServer(commandBridge)
    val agentTools = com.hereliesaz.geministrator.commands.CommandToolSource(codeExecution, commandBridge)
    val plannerInstaller = DesktopPlannerModelInstaller(downloadClient)
    val localPlanner = DesktopOrchestrationAgentRuntime(plannerInstaller)
    val orchestrationSpecialistInstaller = DesktopOrchestrationSpecialistInstaller(downloadClient)
    val orchestrationSpecialistExecutor = DesktopLocalOrchestrationModelExecutor(orchestrationSpecialistInstaller)
    val orchestrationDecisionModel = DesktopOrchestrationDecisionModel(orchestrationSpecialistInstaller::decisionModelRoot)
    // Memory: SQLite under ~/.aive/memory, programmatic stages by default; the vector model once
    // installed, hosted stages on request. Attached before App builds the runtime, whose session
    // gateway captures the observer.
    val memoryEngines = HostedMemoryEngineProvider(desktopMemoryPlatform())
    val memoryScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + loggingExceptionHandler("DesktopMemory"))
    val memoryModelInstaller = desktopMemoryModelInstaller(downloadClient)
    val memorySessions = DesktopOrtMemorySessionManager()
    // Small text tasks on the device, when the keeper turns it on.
    val liteRtLmInstaller = DesktopLiteRtLmModelInstaller(downloadClient, com.hereliesaz.geministrator.inference.LiteRtLmModelCatalog.qwen25Instruct05b)
    val onDeviceResourceProbe = DesktopOnDeviceResourceProbe()
    val liteRtLmCache = java.io.File(System.getProperty("java.io.tmpdir"), "aive-litertlm-cache")
    // The merged app-integration model, pinned from the app-integration-v1 release; it is preferred when installed.
    val liteRtLmAdapterInstaller = com.hereliesaz.geministrator.inference.LiteRtLmModelCatalog.adapterModel
        ?.let { DesktopLiteRtLmModelInstaller(downloadClient, it) }
    val liteRtLmGenerator = com.hereliesaz.geministrator.providers.LiteRtLmTextGenerator(
        modelPath = {
            com.hereliesaz.geministrator.inference.LiteRtLmModelSelection.choose(
                adapterModel = com.hereliesaz.geministrator.inference.LiteRtLmModelCatalog.adapterModel,
                adapterModelPath = { liteRtLmAdapterInstaller?.modelFile()?.absolutePath },
                stockModelPath = { liteRtLmInstaller.modelFile()?.absolutePath },
            )?.path
        },
        loader = DesktopLiteRtLmEngineLoader(liteRtLmCache),
        resources = onDeviceResourceProbe,
        scope = memoryScope,
    )
    // LiteRT-LM first, the ONNX app-integration adapter second.
    val onDeviceTextGenerator = com.hereliesaz.geministrator.providers.SelectingOnDeviceTextGenerator(
        candidates = listOf(
            com.hereliesaz.geministrator.providers.SelectingOnDeviceTextGenerator.Candidate(
                com.hereliesaz.geministrator.providers.OnDeviceTextRuntime.LiteRtLm,
                liteRtLmGenerator,
            ),
            com.hereliesaz.geministrator.providers.SelectingOnDeviceTextGenerator.Candidate(
                com.hereliesaz.geministrator.providers.OnDeviceTextRuntime.OnnxRuntime,
                DesktopOnDeviceTextGenerator(
                    memorySessions,
                    appIntegration = com.hereliesaz.geministrator.providers.AppIntegrationAdapterSelector(
                        release = orchestrationSpecialistInstaller::appIntegrationRelease,
                        runtime = DesktopOrchestrationSpecialists.runtimeCapabilities,
                        installedAdapter = orchestrationSpecialistInstaller::installed,
                        installedBase = orchestrationSpecialistInstaller::installed,
                        load = { file -> OrtLoraAdapter.load(file) },
                        trainedFor = { adapter -> adapter.metadata["base"] },
                    ),
                ),
            ),
        ),
        resources = onDeviceResourceProbe,
    )
    val onDeviceSmallTaskPreference = OnDeviceSmallTaskPreference()
    val memoryLineage = com.hereliesaz.geministrator.memory.MemoryLineage.createDefault()
    val memoryLayer = MemoryLayerController(
        // One SQLite database per workflow run's memory bank; lineage and projects in Settings.
        banks = desktopSqlMemoryBanks(),
        settingsStore = MemoryLayerSettingsStore.createDefault(),
        lineage = memoryLineage,
        procedureCatalog = com.hereliesaz.geministrator.memory.procedural.desktopSqlProcedureCatalog(memoryLineage),
        engineProvider = DesktopMemoryEngineProvider(memoryEngines, memoryModelInstaller, memorySessions),
        scope = memoryScope,
        localModels = desktopLocalModels(memoryModelInstaller, listOfNotNull(liteRtLmInstaller, liteRtLmAdapterInstaller), { liteRtLmGenerator.release() }, memoryScope),
    ).also { it.attach() }
    val updates = DesktopUpdates(
        scope = memoryScope,
        downloader = DesktopResumableFileDownloader(downloadClient),
        openFile = { file -> java.awt.Desktop.getDesktop().open(file) },
        openPage = { url -> runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) } },
    )
    val entireRecorder = EntireRecorder()
    val desktopEntire = DesktopEntire()
    val testRunner = LocalTestRunnerClient()
    // Agent2Agent server (docs/A2A.md): off until the keeper turns it on; loopback unless the
    // keeper opens it to the network, where callers also need to be allowed.
    val a2aServer = DesktopA2aServer()
    // Remote access (docs/Remote-API.md): off until the keeper turns it on; this only reopens a link they left on.
    val relayHost = DesktopRelayHost(textApi = { providerId, model -> memoryTextApi(readDesktopProviderCredentials(providerCredentialStore), providerId, model) })
    relayHost.resumeIfEnabled()
    // The loopback listener for web-call schedules (docs/Scheduled-Workflows.md): up only while one is on.
    val webCallListener = DesktopWebCallListener()
    // Control API for the standalone MCP bridge (docs/MCP.md): off unless the keeper turns it on,
    // loopback only, token in a file only this user can read. Approvals are never reachable from it.
    val controlRuntime = java.util.concurrent.atomic.AtomicReference<ApplicationRuntime?>(null)
    val controlDrafter = java.util.concurrent.atomic.AtomicReference<(suspend (String) -> com.hereliesaz.geministrator.control.ControlDraftOutcome)?>(null)
    val controlApi = DesktopControlApi(deskEnabled = true)
    // Two-way tie-in for provider hosts (docs/MCP.md): schedules, Store, repositories and sessions working as roles. It reads, and files
    // requests that wait on the Host desk (Evolve > Local agents); only that screen answers them, never the control API.
    val hostBridge = com.hereliesaz.geministrator.DesktopHostServices.create(
        runtime = controlRuntime::get,
        schedules = com.hereliesaz.geministrator.workflow.schedule.SettingsWorkflowScheduleStore(),
    )
    // Joining from another computer: a separate TLS listener, off until the Host desk turns it on, and off again at every start.
    val remoteJoin = com.hereliesaz.geministrator.remotejoin.DesktopRemoteJoin(hostBridge)
    val storeService = DesktopStore.service(httpClient, downloadClient)
    // GGUF models from the Store run with this computer's llama.cpp or the one the app fetches, LiteRT-LM ones in the app (docs/Local-GGUF.md, docs/Liquid-LFM3.md).
    val llamaRunner = DesktopLlamaRunner(DesktopStore.defaultModelRoot(), memoryScope, onDeviceResourceProbe, DesktopLlamaInstaller(DesktopResumableFileDownloader(downloadClient)))
    com.hereliesaz.geministrator.providers.gguf.LocalModelRunnerHost.runner = llamaRunner
    com.hereliesaz.geministrator.providers.lfm.LocalLiteRtLmHost.runtime = com.hereliesaz.geministrator.providers.lfm.LocalLiteRtLmRuntime(
        DesktopLiteRtLmEngineLoader(liteRtLmCache), onDeviceResourceProbe, memoryScope,
    )
    val controlHost = com.hereliesaz.geministrator.control.RuntimeControlHost(
            runtime = controlRuntime::get,
            authoredStore = com.hereliesaz.geministrator.azphalt.SettingsAuthoredWorkflowStore(),
            drafter = controlDrafter::get,
            bridge = hostBridge,
            keeper = com.hereliesaz.geministrator.control.RuntimeKeeperBridge(
                controlRuntime::get,
                memory = memoryLayer,
                schedules = com.hereliesaz.geministrator.workflow.schedule.SettingsWorkflowScheduleStore(),
                mcp = mcpHost,
                appSettings = true,
                compute = DesktopKeeperCompute(computeSetting, computeConfigurationStore::write),
            ),
            appVersion = System.getProperty("jpackage.app-version")?.takeIf(String::isNotBlank) ?: "dev",
            sourcesView = { ControlViews.sources() },
            agentsView = { ControlViews.agents() },
            settingsView = {
                kotlinx.serialization.json.buildJsonObject {
                    put("a2aServerEnabled", kotlinx.serialization.json.JsonPrimitive(a2aServer.enabledPreference))
                    put("a2aServerOpenToNetwork", kotlinx.serialization.json.JsonPrimitive(a2aServer.lanPreference))
                    put("controlApiAddress", kotlinx.serialization.json.JsonPrimitive(controlApi.baseUrl))
                }
            },
    )
    controlApi.attachHost(controlHost)
    controlApi.startIfEnabled()
    // Telegram and Discord bots (docs/Chat-Bots.md): off until the keeper turns one on, outbound connections only, and they
    // reach the app only through the same host the control API uses, which cannot approve anything.
    val chatBots = com.hereliesaz.geministrator.chat.ChatBotManager.create(
        controlHost = controlHost,
        runtime = controlRuntime::get,
        secrets = DesktopChatBotCredentialStore(),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    ).also { it.start() }
    // The short-film hive (docs/Short-Film.md). Built once: the frames step counts its image budget per run
    // and tracks the drawings it has started, which a rebuild when a connection changes would lose.
    // The image model's connection is read at each call, so a newly connected OpenAI account is used at once.
    val filmOpenAiConnection = java.util.concurrent.atomic.AtomicReference(initialProviderCredentials.cleanKey(ProviderCatalog.OPENAI_ID).orEmpty())
    val filmFrameStore = FileFilmFrameStore()
    val filmFrames = FilmFramesExecutorIntegration(
        api = OpenAiFilmImageApi(LlmApiKeyProvider { filmOpenAiConnection.get() }),
        store = filmFrameStore,
        imageBudget = filmImageBudget(),
    )
    val filmAssemble = FilmAssembleExecutorIntegration(filmFrameStore)

    DesktopIcons.applyToTaskbar()
    try {
        application {
            // Deep REM (docs/architecture/SLEEP.md): quitting with processing left does not end the process. The window hides, a tray icon
            // stays, and the memory layer finishes the work as if the app were closed; then the process exits. "Quit now" in the tray ends it at once.
            var finishingUp by remember { mutableStateOf(false) }
            // The window is closed and the app goes on in the tray, for Remote access, the agent server or a swarm at work. The window is
            // hidden, not disposed: App holds the runtime, and its loops go on. A hidden window gets no frames, so nothing in it recomposes:
            // what must follow a change while it is hidden belongs in a loop, as for a stopped Android screen, or in the effect below.
            var inTray by remember { mutableStateOf(false) }
            val windowState = rememberWindowState(width = 1180.dp, height = 760.dp)
            val closeScope = rememberCoroutineScope()
            // Quitting takes a moment, or as long as the memory work does; opening the app again in that time calls it off.
            var quitting by remember { mutableStateOf(false) }
            // [mac] is the system's own request to quit (Cmd-Q, the Dock, logging out), which must be answered.
            val quit: (mac: QuitResponse?) -> Unit = { mac ->
                quitting = true
                closeScope.launch {
                    // Asked again while it finishes up: now, as "Quit now" in the tray.
                    val pending = if (finishingUp) null else runCatching { memoryLayer.pendingSleepWork() }.getOrNull()
                    if (!quitting) {
                        mac?.cancelQuit()
                    } else if (pending == null || !pending.any) {
                        if (mac != null) mac.performQuit() else exitApplication()
                    } else {
                        mac?.cancelQuit()
                        finishingUp = true
                        memoryLayer.setAppRunning(false)
                        runCatching { memoryLayer.drain() }
                        if (quitting) exitApplication()
                    }
                }
            }
            val appWindow = remember { java.util.concurrent.atomic.AtomicReference<java.awt.Window?>(null) }
            val openAgain: () -> Unit = {
                quitting = false
                if (finishingUp) {
                    finishingUp = false
                    memoryLayer.setAppRunning(true)
                }
                windowState.isMinimized = false
                inTray = false
                // A window that was open all along, behind others. A hidden one comes to the front as it is shown.
                appWindow.get()?.toFront()
            }
            // Another copy was started on this data and ended: it asked for this window.
            LaunchedEffect(Unit) {
                while (true) {
                    if (withContext(Dispatchers.IO) { instance.askedToShow() }) openAgain()
                    delay(DesktopInstance.SHOW_LOOK_MILLIS)
                }
            }
            // macOS starts no second copy: a press on the Dock icon asks the open one. Cmd-Q is the tray's Quit. No other system has either.
            LaunchedEffect(Unit) {
                if (!java.awt.Desktop.isDesktopSupported()) return@LaunchedEffect
                val desktop = java.awt.Desktop.getDesktop()
                if (desktop.isSupported(java.awt.Desktop.Action.APP_EVENT_REOPENED)) {
                    desktop.addAppEventListener(AppReopenedListener { openAgain() })
                }
                if (desktop.isSupported(java.awt.Desktop.Action.APP_QUIT_HANDLER)) {
                    desktop.setQuitHandler { _, response -> quit(response) }
                }
            }
            // A tray icon must have a picture; without the app's own, a plain one, so the hidden window never leaves a process nobody can see.
            val trayIcon = DesktopIcons.painter ?: androidx.compose.ui.graphics.painter.ColorPainter(androidx.compose.ui.graphics.Color.Black)
            val words = trayWords()
            val trayState = rememberTrayState()
            if (finishingUp) {
                Tray(
                    icon = trayIcon,
                    tooltip = words.finishing,
                    menu = { Item(words.quitNow, onClick = ::exitApplication) },
                )
            } else if (inTray) {
                Tray(
                    icon = trayIcon,
                    state = trayState,
                    tooltip = words.stillOn,
                    // Also a press on a notification, where the system reports one.
                    onAction = openAgain,
                    menu = {
                        Item(words.open, onClick = openAgain)
                        Item(words.quit, onClick = { quit(null) })
                    },
                )
                // Nothing is answered while nobody looks: a plan and a gate wait as they do on the screen, and a notification says so.
                LaunchedEffect(Unit) {
                    val planStore = appPlanStore()
                    suspend fun waits(): List<ClosedWindowWait> {
                        val plan = withContext(Dispatchers.IO) { planStore.pending(System.currentTimeMillis()) }
                        return closedWindowWaits(
                            toolQuestions = listOfNotNull(mcpConsent.pending.value, mcpElicitation.pending.value, commandGate.pending.value),
                            plan = plan,
                            runs = controlRuntime.get()?.unfinishedRuns().orEmpty(),
                        )
                    }
                    val news = ClosedWindowNews(waits())
                    while (true) {
                        delay(TRAY_LOOK_MILLIS)
                        news.next(waits())?.let { trayState.sendNotification(Notification(it.title(), it.text())) }
                    }
                }
            }
            Window(
                visible = !finishingUp && !inTray,
                onCloseRequest = {
                    if (
                        closingKeepsApp(
                            traySupported = isTraySupported,
                            remoteAccessOn = relayHost.state.value.enabled,
                            agentServerOn = a2aServer.enabledPreference,
                            unfinishedRuns = controlRuntime.get()?.unfinishedRuns(),
                        )
                    ) {
                        inTray = true
                    } else {
                        quit(null)
                    }
                },
                title = "The Aive",
                icon = DesktopIcons.painter,
                state = windowState,
            ) {
                // Every size, so the title bar, the taskbar and alt-tab each take the one that suits them.
                LaunchedEffect(Unit) {
                    window.iconImages = DesktopIcons.images
                    appWindow.set(window)
                }
                // A newer build on GitHub is said once in the message box, looked for every six hours; it is downloaded and opened on the keeper's press only.
                val update by updates.state.collectAsState()
                var updateChecked by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    while (true) {
                        updates.check()
                        updateChecked = true
                        kotlinx.coroutines.delay(DesktopUpdates.INTERVAL_MILLIS)
                    }
                }
                var credentials by remember { mutableStateOf(initialProviderCredentials) }
                var repositoryCredentials by remember { mutableStateOf(initialRepositoryCredentials) }
                var suppressedEnvironmentRepositoryServiceIds by remember { mutableStateOf(emptySet<String>()) }
                var googleCredential by remember { mutableStateOf(initialGoogleCredential) }
                var configuringProviderId by remember { mutableStateOf<String?>(null) }
                val computeConfiguration by computeSetting.collectAsState()
                var computeToken by remember { mutableStateOf(initialComputeToken) }
                var relayOwnerToken by remember { mutableStateOf(readRelayOwnerToken()) }
                var onDeviceSmallTasksEnabled by remember { mutableStateOf(onDeviceSmallTaskPreference.enabled) }
                // The vendor CLIs the keeper turned on (Keeper's room › Local agents); a switch rebuilds the list.
                var cliAgentsGeneration by remember { mutableStateOf(0) }
                val cliAgents = remember { DesktopCliAgents(onChanged = { cliAgentsGeneration += 1 }) }
                val providers = remember(credentials, repositoryCredentials, onDeviceSmallTasksEnabled, cliAgentsGeneration) {
                    configuredDesktopProviders(credentials, repositoryCredentials, httpClient, entireRecorder, agentTools, agentSecrets) +
                        listOfNotNull(onDeviceTextProviderOrNull(onDeviceSmallTasksEnabled, onDeviceTextGenerator)) +
                        configuredCliProviders(secrets = agentSecrets, commands = commandServer) +
                        // A role may prefer this one by id: its steps go to a session of another program that you allowed to work in that role.
                        listOf(com.hereliesaz.geministrator.hostbridge.ExternalSessionAgentProvider(hostBridge.board, hostBridge.workspaces))
                }
                val baseExecutorIntegrations = remember(repositoryCredentials, credentials) {
                    val configured = configuredDesktopExecutorIntegrations(repositoryCredentials, httpClient, roleSurfaceRuntime)
                    credentials.cleanKey(ProviderCatalog.OPENAI_ID)?.let { key ->
                        configured
                            .withPriorityIntegration(
                                NodeCharacterImagePipelineExecutorIntegration(
                                    apiKeyProvider = LlmApiKeyProvider { key },
                                    imageStore = FileNodeCharacterImageStore(),
                                ),
                            )
                            .withPriorityIntegration(
                                StoreNodeCharacterRigPipelineExecutorIntegration(
                                    apiKeyProvider = LlmApiKeyProvider { key },
                                ),
                            )
                    } ?: configured
                }
                val computeSession = remember(computeConfiguration, computeToken, relayOwnerToken, baseExecutorIntegrations) {
                    val token = computeToken
                    val signer = if (computeConfiguration.configured && token != null) {
                        computeNodeSigner()
                    } else {
                        null
                    }
                    if (signer != null && token != null) {
                        DesktopDistributedComputeSession(
                            configuration = computeConfiguration,
                            token = token,
                            baseIntegrations = baseExecutorIntegrations,
                            supportedExecutorKinds = desktopDistributedExecutorKinds(repositoryCredentials),
                            signer = signer,
                            httpClient = HttpClient(CIO) { install(WebSockets) },
                            trustedRepositories = {
                                com.hereliesaz.geministrator.persistence.WorkflowPersistenceFactory.durable.projects.all().mapNotNull { it.repository }
                            },
                            ownerToken = relayOwnerToken,
                            sharing = computeSetting.map { it.sharingEnabled },
                        )
                    } else {
                        null
                    }
                }
                var computeConnected by remember(computeSession) { mutableStateOf(false) }
                var computeOnlineNodes by remember(computeSession) { mutableStateOf(emptyList<ComputeNodeDescriptor>()) }
                var computeError by remember(computeSession) {
                    mutableStateOf<String?>(computeNodeSignerProblem ?: computeCredentialStore.notice)
                }
                var computeEnrolledNodes by remember(computeSession) {
                    mutableStateOf(emptyList<com.hereliesaz.geministrator.distributed.EnrolledComputeNode>())
                }
                var computeRevoked by remember(computeSession) { mutableStateOf(false) }
                var computeNeedsInvite by remember(computeSession) { mutableStateOf(false) }
                var computeInvite by remember(computeSession) { mutableStateOf<String?>(null) }
                DisposableEffect(computeSession) {
                    computeSession?.start()
                    onDispose { computeSession?.close() }
                }
                LaunchedEffect(computeSession) {
                    computeConnected = false
                    computeOnlineNodes = emptyList()
                    computeError = null
                    val session = computeSession ?: return@LaunchedEffect
                    launch {
                        session.client.connected.collectLatest { computeConnected = it }
                    }
                    launch {
                        session.client.onlineNodes.collectLatest { nodes ->
                            computeOnlineNodes = nodes.values.toList()
                        }
                    }
                    launch {
                        session.client.errors.collectLatest { error ->
                            computeError = error.message
                        }
                    }
                    launch {
                        session.client.enrolledNodes.collectLatest { computeEnrolledNodes = it }
                    }
                    launch {
                        session.client.revoked.collectLatest { computeRevoked = it }
                    }
                    launch {
                        session.client.needsInvite.collectLatest { computeNeedsInvite = it }
                    }
                    launch {
                        session.client.createdInvite.collectLatest { invite ->
                            computeInvite = invite?.code
                            // A code that no longer works is not left on the screen.
                            if (invite != null) {
                                kotlinx.coroutines.delay(com.hereliesaz.geministrator.distributed.ComputeNodeAuth.INVITE_LIFETIME_MILLIS)
                                computeInvite = null
                            }
                        }
                    }
                }
                // The test runner runs repository code on this computer, so it is added only here,
                // never to the base set that pool leases from other devices run on. The film steps read and
                // write files on this computer and run ffmpeg here, so they are local-only for the same reason.
                val executorIntegrations = remember(computeSession, baseExecutorIntegrations) {
                    (computeSession?.executorIntegrations ?: baseExecutorIntegrations)
                        .withIntegration(TestRunnerExecutorIntegration(testRunner))
                        .withIntegration(filmFrames)
                        .withIntegration(filmAssemble)
                        // Sends to the keeper's own paired chat, so it runs only on this computer, behind its approval step.
                        .withIntegration(com.hereliesaz.geministrator.chat.ChatPostExecutorIntegration { text -> chatBots.postToKeeper(text) })
                        // Replays a habit made of an agent's own MCP call, with no model call, through the MCP host's own consent.
                        .withIntegration(
                            com.hereliesaz.geministrator.workflow.McpActionExecutorIntegration(
                                source = { mcpHost },
                                body = { workflowId, address -> com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.actionBodyReader?.invoke(workflowId, address) },
                                attempts = com.hereliesaz.geministrator.workflow.McpActionAttemptJournal.durable(),
                            ),
                        )
                }
                val uiScope = rememberCoroutineScope()
                var localPlannerStatus by remember {
                    mutableStateOf<LocalPlannerStatus>(
                        if (plannerInstaller.installed() != null) LocalPlannerStatus.Installed else LocalPlannerStatus.NotInstalled,
                    )
                }
                // Linked cloud LLM plans; an installed local planner goes first and falls back to it.
                val planningRuntime = remember(credentials, localPlannerStatus) {
                    val cloud = configuredPlanningRuntime(credentials)
                    if (DesktopPlannerModel.ENABLED && localPlannerStatus == LocalPlannerStatus.Installed) {
                        PreferLocalOrchestrationAgentRuntime(
                            local = localPlanner,
                            localReady = { plannerInstaller.installed() != null },
                            cloud = cloud,
                        )
                    } else {
                        cloud
                    }
                }
                // The plan is read by a reviewer before a run exists; the keeper then has the final say.
                val planReviewer = remember(credentials) { configuredPlanReviewer(credentials) }
                // The queen's own model for disputes (and the Nanny's and Antagonist's voices): the Source pinned on her role, else automatic.
                val queenModelFor = remember(credentials) { { pin: String? -> configuredQueenModel(credentials, pin) } }
                LaunchedEffect(credentials) {
                    filmOpenAiConnection.set(credentials.cleanKey(ProviderCatalog.OPENAI_ID).orEmpty())
                    memoryEngines.hostedTextGenerator = { providerId, model, prompt ->
                        val api = memoryTextApi(credentials, providerId, model)
                            ?: error("Memory provider ${providerId ?: "(default)"} is not configured")
                        api.generate(prompt).text
                    }
                }
                val localPlannerSetting = LocalPlannerSetting(
                    status = localPlannerStatus,
                    downloadSize = DesktopPlannerModel.downloadSizeLabel,
                    onInstall = install@{
                        if (localPlannerStatus is LocalPlannerStatus.Installing) return@install
                        localPlannerStatus = LocalPlannerStatus.Installing("Starting…")
                        uiScope.launch {
                            localPlannerStatus = try {
                                plannerInstaller.install { line -> localPlannerStatus = LocalPlannerStatus.Installing(line) }
                                LocalPlannerStatus.Installed
                            } catch (cancelled: CancellationException) {
                                localPlannerStatus = LocalPlannerStatus.NotInstalled
                                throw cancelled
                            } catch (failure: Throwable) {
                                LocalPlannerStatus.Failed(failure.message ?: failure::class.simpleName.orEmpty())
                            }
                        }
                    },
                    onRemove = {
                        uiScope.launch {
                            localPlanner.releaseModel()
                            plannerInstaller.remove()
                            localPlannerStatus = LocalPlannerStatus.NotInstalled
                        }
                    },
                )
                var localOrchestrationStatus by remember {
                    mutableStateOf<LocalOrchestrationSpecialistStatus>(
                        if (orchestrationSpecialistInstaller.allReleasedInstalled()) {
                            LocalOrchestrationSpecialistStatus.Installed
                        } else {
                            LocalOrchestrationSpecialistStatus.NotInstalled
                        },
                    )
                }
                val orchestrationUtilities = remember(localOrchestrationStatus) {
                    DesktopOrchestrationSpecialists.utilities(
                        orchestrationSpecialistInstaller,
                        orchestrationSpecialistExecutor,
                        orchestrationDecisionModel,
                    )
                }
                val localOrchestrationSetting = LocalOrchestrationSpecialistSetting(
                    status = localOrchestrationStatus,
                    releasedRoles = DesktopOrchestrationSpecialists.releasedRoleCount(),
                    totalRoles = OrchestrationQuestion.entries.size,
                    onInstall = install@{
                        if (localOrchestrationStatus is LocalOrchestrationSpecialistStatus.Installing) return@install
                        localOrchestrationStatus = LocalOrchestrationSpecialistStatus.Installing("Starting…")
                        uiScope.launch {
                            localOrchestrationStatus = try {
                                orchestrationSpecialistInstaller.installReleased { line ->
                                    localOrchestrationStatus = LocalOrchestrationSpecialistStatus.Installing(line)
                                }
                                LocalOrchestrationSpecialistStatus.Installed
                            } catch (cancelled: CancellationException) {
                                localOrchestrationStatus = LocalOrchestrationSpecialistStatus.NotInstalled
                                throw cancelled
                            } catch (failure: Throwable) {
                                LocalOrchestrationSpecialistStatus.Failed(failure.message ?: failure::class.simpleName.orEmpty())
                            }
                        }
                    },
                    appIntegration = orchestrationSpecialistInstaller.appIntegrationRelease()?.let { release ->
                        com.hereliesaz.geministrator.AppIntegrationAdapterLine(
                            installed = orchestrationSpecialistInstaller.appIntegrationState() ==
                                com.hereliesaz.geministrator.orchestration.AppIntegrationInstallState.Installed,
                            gateSummary = release.gateSummary,
                        )
                    },
                    onRemove = {
                        uiScope.launch {
                            localOrchestrationStatus = try {
                                // reset() waits for a running generation; keep it off the UI thread.
                                withContext(Dispatchers.IO) {
                                    orchestrationSpecialistExecutor.reset()
                                    orchestrationDecisionModel.close()
                                }
                                orchestrationSpecialistInstaller.removeReleased()
                                LocalOrchestrationSpecialistStatus.NotInstalled
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                LocalOrchestrationSpecialistStatus.Failed(failure.message ?: failure::class.simpleName.orEmpty())
                            }
                        }
                    },
                )
                // A linked GitHub or GitLab account lets agents retrieve relevant files from the project's repository.
                val contextChunkSources = remember(repositoryCredentials) {
                    // Local Git folders always; GitHub and GitLab repositories once an account is linked.
                    listOf(com.hereliesaz.geministrator.retrieval.LocalRepositoryChunkSource(com.hereliesaz.geministrator.retrieval.GitCliRepositoryReader)) +
                        repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITHUB_ID)?.let { token ->
                            listOf(
                                com.hereliesaz.geministrator.retrieval.GitHubRepositoryChunkSource(
                                    GitHubTokenProvider { token },
                                    httpClient,
                                ),
                            )
                        }.orEmpty() + repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITLAB_ID)?.let { token ->
                            listOf(
                                com.hereliesaz.geministrator.retrieval.GitLabRepositoryChunkSource(
                                    com.hereliesaz.geministrator.workflow.RepositoryServiceTokenProvider { token },
                                    httpClient,
                                ),
                            )
                        }.orEmpty()
                }
                val repositoryDiscovery = remember(repositoryCredentials) {
                    configuredDesktopRepositoryDiscovery(repositoryCredentials, httpClient)
                }

                var a2aEnabled by remember { mutableStateOf(a2aServer.enabledPreference) }
                var a2aStatus by remember { mutableStateOf<A2aServerStatus>(A2aServerStatus.Off) }
                var a2aTokenTemporary by remember { mutableStateOf(false) }
                var a2aLan by remember { mutableStateOf(a2aServer.lanPreference) }
                var a2aDescribeChoice by remember { mutableStateOf(a2aServer.describeProvidersChoice) }
                var a2aAllowedClients by remember { mutableStateOf(a2aServer.allowedClients().sorted()) }
                val a2aWaitingClients by a2aServer.core.waitingClients.collectAsState()
                // Applied off the UI thread: reading or creating the keychain token runs a tool
                // that can take seconds, and it happens on every launch. A port in use only shows
                // on the Keeper's room row; the rest of The Aive keeps working. Switching the
                // network option restarts the server on the other address. Calls apply in the
                // order the switches changed, so a slow start cannot undo a later switch.
                LaunchedEffect(a2aEnabled, a2aLan) {
                    val order = System.nanoTime()
                    a2aStatus = withContext(Dispatchers.IO) { a2aServer.apply(a2aEnabled, a2aLan, order) }
                    a2aTokenTemporary = a2aServer.tokenIsTemporary
                }
                // The paired app's launches and other agents' go to the one runtime through one queue.
                val outsideLaunches = remember { joinLaunchQueues(uiScope, relayHost.bridge.pendingLaunches, a2aServer.core.pendingLaunches) }
                val relayState by relayHost.state.collectAsState()
                // The paired app follows every live swarm. Launched here, not in an effect: a hidden window gets no recomposition to start one.
                val relayFollowing = remember { java.util.concurrent.atomic.AtomicReference<Job?>(null) }
                val a2aServerSetting = A2aServerSetting(
                    enabled = a2aEnabled,
                    agentCardUrl = a2aServer.agentCardUrl.takeIf { a2aStatus is A2aServerStatus.Listening },
                    status = a2aStatus,
                    tokenIsTemporary = a2aTokenTemporary,
                    onEnabledChange = { enabled ->
                        a2aServer.enabledPreference = enabled
                        a2aEnabled = enabled
                    },
                    onCopyToken = {
                        a2aServer.currentToken()?.let { token ->
                            runCatching {
                                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(token), null)
                            }
                        }
                    },
                    onResetToken = {
                        a2aServer.resetToken()
                        a2aTokenTemporary = a2aServer.tokenIsTemporary
                    },
                    lan = A2aLanSetting(
                        enabled = a2aLan,
                        agentCardUrls = if (a2aStatus is A2aServerStatus.Listening) a2aServer.lanAgentCardUrls() else emptyList(),
                        certificateFingerprint = if (a2aStatus is A2aServerStatus.Listening) a2aServer.tlsFingerprint else null,
                        allowedClients = a2aAllowedClients,
                        waitingClients = a2aWaitingClients,
                        onEnabledChange = { open ->
                            a2aServer.lanPreference = open
                            a2aLan = open
                        },
                        onAllowClient = { address ->
                            a2aServer.allowClient(address)
                            a2aAllowedClients = a2aServer.allowedClients().sorted()
                        },
                        onForgetClient = { address ->
                            a2aServer.forgetClient(address)
                            a2aAllowedClients = a2aServer.allowedClients().sorted()
                        },
                    ),
                    providerCard = A2aProviderCardSetting(
                        described = a2aDescribeProviders(a2aDescribeChoice, a2aLan),
                        explicit = a2aDescribeChoice != null,
                        onChange = { described ->
                            a2aServer.describeProvidersChoice = described
                            a2aDescribeChoice = described
                        },
                    ),
                )

                var webCallBaseUrl by remember { mutableStateOf<String?>(null) }
                var webCallProblem by remember { mutableStateOf<String?>(null) }
                var webCallTokenTemporary by remember { mutableStateOf(false) }
                val webCallSetting = com.hereliesaz.geministrator.workflow.schedule.WebCallSetting(
                    baseUrl = webCallBaseUrl,
                    problem = webCallProblem,
                    tokenIsTemporary = webCallTokenTemporary,
                    onWantedChange = { wanted ->
                        // Off the UI thread: the token may come from the keychain, which runs a tool.
                        withContext(Dispatchers.IO) { webCallListener.apply(wanted) }
                        webCallBaseUrl = webCallListener.baseUrl
                        webCallProblem = webCallListener.problem
                        webCallTokenTemporary = webCallListener.tokenIsTemporary
                    },
                    onCopyToken = {
                        runCatching {
                            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(webCallListener.currentToken()), null)
                        }
                    },
                    onResetToken = {
                        webCallListener.resetToken()
                        webCallTokenTemporary = webCallListener.tokenIsTemporary
                    },
                )

                androidx.compose.runtime.CompositionLocalProvider(
                        com.hereliesaz.geministrator.providers.cli.LocalCliAgentHost provides cliAgents,
                        LocalWorkspaceAgentMode provides WorkspaceAgentMode,
                        com.hereliesaz.geministrator.hostbridge.LocalHostDesk provides hostBridge,
                        com.hereliesaz.geministrator.hostbridge.LocalRemoteJoin provides remoteJoin,
                        com.hereliesaz.geministrator.providers.cli.LocalRoleKitGlobalHost provides remember { com.hereliesaz.geministrator.DesktopRoleKits.host() },
                        com.hereliesaz.geministrator.providers.cli.LocalPluginSourceHost provides remember { com.hereliesaz.geministrator.DesktopRoleKits.plugins() },
                        com.hereliesaz.geministrator.chat.LocalChatBotHost provides chatBots,
                    ) {
                    App(
                        sourceAccountSignIn = sourceAccountSignIn,
                        platformNotes = listOfNotNull(update?.let(updates::note)),
                        updateSettled = updateChecked,
                        entire = desktopEntire,
                        mcpHost = mcpHost,
                        azphaltStoreService = storeService,
                        mcpConsent = mcpConsent,
                        commandGate = commandGate,
                        codeExecution = codeExecution,
                        mcpElicitation = mcpElicitation,
                        researchBridgeEnabled = { controlApi.enabled },
                        providers = providers,
                        executorIntegrations = executorIntegrations,
                        orchestrationUtilities = orchestrationUtilities,
                        roleSurfaceRuntime = roleSurfaceRuntime,
                        projectFileService = projectFileService,
                        availableRepositorySources = RepositorySource.entries.toSet(),
                        onPickLocalRepository = { pickLocalGitFolder() },
                        connectedRepositoryServiceIds = repositoryCredentials.keys,
                        contextChunkSources = contextChunkSources,
                        onSearchRepositories = repositoryDiscovery::search,
                        githubLogin = com.hereliesaz.geministrator.GitHubDeviceLogin(httpClient),
                        githubToken = repositoryCredentials[RepositoryServiceCatalog.GITHUB_ID],
                        google = googleSignIn,
                        googleCredential = googleCredential,
                        onKeepGoogleCredential = { kept ->
                            if (kept == null) {
                                repositoryCredentialStore.clear(RepositoryServiceCatalog.GOOGLE_ID)
                            } else {
                                repositoryCredentialStore.write(RepositoryServiceCatalog.GOOGLE_ID, kept)
                            }
                            googleCredential = kept
                        },
                        onSaveRepositoryCredential = { serviceId, credential ->
                            repositoryCredentialStore.write(serviceId, credential)
                            suppressedEnvironmentRepositoryServiceIds -= serviceId
                            repositoryCredentials = readDesktopRepositoryCredentials(
                                repositoryCredentialStore,
                                suppressedEnvironmentRepositoryServiceIds,
                            )
                        },
                        onDisconnectRepositoryService = { serviceId ->
                            repositoryCredentialStore.clear(serviceId)
                            suppressedEnvironmentRepositoryServiceIds += serviceId
                            repositoryCredentials = readDesktopRepositoryCredentials(
                                repositoryCredentialStore,
                                suppressedEnvironmentRepositoryServiceIds,
                            )
                        },
                        onReconfigureProvider = { configuringProviderId = it },
                        linkedProviderIds = credentials.keys,
                        onSaveProviderKey = { savedProviderId, key ->
                            // Needs the system keychain: a computer with none refuses, and the panel says so.
                            runCatching { providerCredentialStore.write(savedProviderId, key) }.isSuccess.also {
                                credentials = readDesktopProviderCredentials(providerCredentialStore)
                            }
                        },
                        onConnectFreeProvider = { freeProviderId ->
                            providerCredentialStore.write(freeProviderId, ProviderCatalog.ANONYMOUS_CREDENTIAL)
                            credentials = readDesktopProviderCredentials(providerCredentialStore)
                        },
                        onDisconnectProvider = { disconnectedProviderId ->
                            providerCredentialStore.clear(disconnectedProviderId)
                            credentials = readDesktopProviderCredentials(providerCredentialStore)
                        },
                        distributedComputeState = DistributedComputeUiState(
                            configuration = computeConfiguration,
                            tokenConfigured = computeToken != null,
                            connected = computeConnected,
                            onlineNodes = computeOnlineNodes,
                            lastError = computeError,
                            enrolledNodes = computeEnrolledNodes,
                            ownPairingCode = computeSession?.ownPairingCode,
                            revoked = computeRevoked,
                            needsInvite = computeNeedsInvite,
                            createdInvite = computeInvite,
                            onCreateInvite = {
                                computeSession?.let { session ->
                                    uiScope.launch {
                                        runCatching { session.client.createInvite() }
                                            .onFailure { computeError = it.message }
                                    }
                                }
                            },
                            ownerTokenSettable = true,
                            ownerTokenConfigured = relayOwnerToken != null,
                            onSaveOwnerToken = { owner ->
                                relayOwnerStore.writeToken(owner)
                                relayOwnerToken = readRelayOwnerToken()
                            },
                        ),
                        onRevokeComputeNode = { nodeId ->
                            computeSession?.let { session ->
                                uiScope.launch {
                                    runCatching { session.client.revokeNode(nodeId, relayOwnerToken) }
                                        .onFailure { computeError = it.message }
                                }
                            }
                        },
                        onSaveDistributedCompute = { configuration, token ->
                            computeConfigurationStore.write(configuration)
                            computeSetting.value = configuration
                            if (token != null) {
                                computeCredentialStore.writeToken(token)
                                computeToken = computeCredentialStore.readToken()
                                computeError = computeCredentialStore.notice
                            }
                        },
                        onDisconnectDistributedCompute = {
                            computeCredentialStore.clear()
                            computeToken = null
                        },
                        orchestrationRuntime = planningRuntime,
                        planReviewer = planReviewer,
                        queenModelFor = queenModelFor,
                        localPlannerSetting = localPlannerSetting.takeIf { DesktopPlannerModel.ENABLED },
                        a2aServerSetting = a2aServerSetting,
                        remoteAccessSetting = RemoteAccessSetting(
                            enabled = relayState.enabled,
                            relayUrl = relayState.relayUrl,
                            defaultRelayUrl = RelayProtocol.DEFAULT_RELAY_URL,
                            pairingCode = relayState.pairingCode,
                            status = relayState.status,
                            statusDetails = relayState.problem,
                            onEnabledChange = { enabled -> if (enabled) relayHost.turnOn() else relayHost.turnOff() },
                            onRelayUrlChange = relayHost::setRelayUrl,
                            onResetPairing = { relayHost.pairAgain() },
                            onCopyPairingCode = { code ->
                                runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(code), null) }
                            },
                        ),
                        webCall = webCallSetting,
                        controlApiSetting = remember { mutableStateOf(controlApi.running) }.let { state ->
                            val passphraseSet = remember { mutableStateOf(controlApi.terminalPassphraseSet) }
                            ControlApiSetting(
                                enabled = state.value,
                                address = controlApi.baseUrl.takeIf { state.value },
                                onEnabledChange = { next -> state.value = controlApi.setEnabled(next) },
                                onRotateToken = { controlApi.rotateToken() },
                                passphraseSet = passphraseSet.value,
                                onSetPassphrase = { typed ->
                                    withContext(Dispatchers.Default) { controlApi.setTerminalPassphrase(typed) }
                                        .also { kept -> if (kept) passphraseSet.value = true }
                                },
                            )
                        },
                        localCrashLogSetting = LocalCrashLogSetting(read = { DesktopCrashLog.read() }, clear = { DesktopCrashLog.clear() }),
                        externalWorkflowLaunchRequests = outsideLaunches,
                        onExternalWorkflowLaunchHandled = { requestId, failure ->
                            handJoinedLaunch(
                                requestId,
                                remote = { id -> relayHost.bridge.complete(id, failure) },
                                agents = { id ->
                                    // Read now: right after a launch the runtime shows its new run.
                                    val runIdAfter = a2aServer.shownRunId()
                                    uiScope.launch { a2aServer.core.launchHandled(id, failure, runIdAfter) }
                                },
                            )
                        },
                        onRuntimeStateChanged = { state ->
                            val shown = (state as? ApplicationRuntimeState.Live)?.presentation?.run?.id?.value
                            uiScope.launch { a2aServer.core.runtimeShowsRun(shown) }
                        },
                        onRuntimeAvailable = { active ->
                            a2aServer.attachRuntime(active)
                            controlRuntime.set(active)
                            relayFollowing.getAndSet(active?.let { uiScope.launch { relayHost.bridge.follow(it) } })?.cancel()
                        },
                        onSwarmDrafterAvailable = { drafter -> controlDrafter.set(drafter) },
                        localOrchestrationSpecialistSetting = localOrchestrationSetting,
                        onDeviceSmallTaskSetting = OnDeviceSmallTaskSetting(
                            enabled = onDeviceSmallTasksEnabled,
                            modelInstalled = onDeviceTextGenerator.isReady(),
                            runtimeLabel = onDeviceTextGenerator.activeRuntime()?.label,
                            promptReuse = onDeviceTextGenerator.activePrefixStats(),
                            adapterNote = onDeviceTextGenerator.activeAdapterNote(),
                            onEnabledChange = { enabled ->
                                onDeviceSmallTaskPreference.enabled = enabled
                                onDeviceSmallTasksEnabled = enabled
                            },
                        ),
                        memoryLayer = memoryLayer,
                        setupSecretStore = object : SetupSecretStore {
                            // Only stored credentials: keys from environment variables stay there.
                            override fun read(): SetupSecrets = SetupSecrets(
                                providerCredentials = providerCredentialStore.readAll(),
                                repositoryCredentials = repositoryCredentialStore.readAll(),
                                distributedComputeToken = computeCredentialStore.readToken(),
                                remoteRelayUrl = relayHost.state.value.relayUrl,
                                remoteRelayPairing = runCatching { relayHost.storedPairing() }.getOrNull()?.toStorage(),
                            )

                            override fun heldRelayChange(secrets: SetupSecrets): String? = secrets.remoteRelayPairing?.let(relayHost::relayChangeOf)

                            override fun confirmRelayChange(secrets: SetupSecrets) {
                                secrets.remoteRelayPairing?.let { relayHost.importPairing(it, replaceExisting = true) }
                            }

                            override fun write(secrets: SetupSecrets) {
                                secrets.providerCredentials
                                    .filterKeys { ProviderCatalog.entry(it) != null }
                                    .forEach { (id, key) -> providerCredentialStore.write(id, key) }
                                secrets.repositoryCredentials
                                    .filterKeys { RepositoryServiceCatalog.entry(it) != null }
                                    .forEach { (id, token) -> repositoryCredentialStore.write(id, token) }
                                secrets.distributedComputeToken?.let(computeCredentialStore::writeToken)
                                secrets.remoteRelayPairing?.let { relayHost.importPairing(it) }
                                credentials = readDesktopProviderCredentials(providerCredentialStore)
                                repositoryCredentials = readDesktopRepositoryCredentials(
                                    repositoryCredentialStore,
                                    suppressedEnvironmentRepositoryServiceIds,
                                )
                                computeSetting.value = computeConfigurationStore.read()
                                computeToken = computeCredentialStore.readToken()
                            }
                        },
                    )
                    }
                
            }
        }
    } finally {
        testRunner.close()
        runCatching { a2aServer.stop() }
        runCatching { relayHost.stop() }
        runCatching { webCallListener.stop() }
        runCatching { controlApi.stop() }
        // The listener for another computer closes, sessions end, any role kit attached into a checkout is taken out and any worktree a joined session had is removed.
        runCatching { kotlinx.coroutines.runBlocking { remoteJoin.stop() } }
        runCatching { kotlinx.coroutines.runBlocking { hostBridge.shutDown() } }
        memoryLayer.detach()
        llamaRunner.close()
        memoryScope.cancel()
        memorySessions.close()
        orchestrationSpecialistExecutor.reset()
        orchestrationDecisionModel.close()
        localPlanner.close()
        commandServer.close()
        // Stops local MCP server processes.
        kotlinx.coroutines.runBlocking { mcpHost.close() }
        // After everything that uses it.
        runCatching { NativeAsyncRuntime.shutdown() }
        httpClient.close()
        downloadClient.close()
    }
}

/** How often the tray looks for something new that waits for the person. */
private const val TRAY_LOOK_MILLIS = 5_000L

internal fun configuredDesktopProviders(
    credentials: Map<String, String>,
    repositoryCredentials: Map<String, String> = emptyMap(),
    repositoryHttpClient: HttpClient? = null,
    entireRecorder: EntireRecorder? = null,
    /** MCP tools for the text providers; workspace agents get none. */
    mcpTools: com.hereliesaz.geministrator.mcp.McpToolSource? = null,
    /** The keeper's secrets, for remote agents. */
    secrets: com.hereliesaz.geministrator.mcp.AgentSecrets? = null,
): List<AgentProvider> = buildList {
    val gitlabToken = repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITLAB_ID)
    val githubToken = repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITHUB_ID)
    addAll(HostedLlmProviders.configured(credentials, mcpTools, secrets))
    // OpenCode on GitHub Actions: the automatic coding agent for GitHub repositories. Free Zen
    // model, no key; needs only the linked GitHub token.
    if (githubToken != null && repositoryHttpClient != null) {
        add(
            OpenCodeActionsAgentProvider(
                GitHubRestOpenCodeRunnerClient(GitHubTokenProvider { githubToken }, repositoryHttpClient),
            ),
        )
    }
    credentials.cleanKey(ProviderCatalog.OPENAI_ID)?.let { key ->
        val keyProvider = LlmApiKeyProvider { key }
        add(OpenAiProvider(keyProvider, tools = mcpTools))
        add(
            LocalWorkspaceAgentProvider(
                id = AgentProviderId("openai-local-workspace"),
                displayName = "OpenAI / Local Workspace",
                api = NativeLlmApis.openAi(keyProvider),
                entire = entireRecorder,
            ),
        )
        addGitLabWorkspaceProvider(
            providerId = "openai-gitlab-workspace",
            displayName = "OpenAI / GitLab Workspace",
            api = NativeLlmApis.openAi(keyProvider),
            gitlabToken = gitlabToken,
            httpClient = repositoryHttpClient,
        )
    }
    credentials.cleanKey(ProviderCatalog.ANTHROPIC_ID)?.let { key ->
        val keyProvider = LlmApiKeyProvider { key }
        add(AnthropicProvider(keyProvider, tools = mcpTools))
        add(
            LocalWorkspaceAgentProvider(
                id = AgentProviderId("anthropic-local-workspace"),
                displayName = "Claude / Local Workspace",
                api = NativeLlmApis.anthropic(keyProvider),
                entire = entireRecorder,
            ),
        )
        addGitLabWorkspaceProvider(
            providerId = "anthropic-gitlab-workspace",
            displayName = "Claude / GitLab Workspace",
            api = NativeLlmApis.anthropic(keyProvider),
            gitlabToken = gitlabToken,
            httpClient = repositoryHttpClient,
        )
    }
    credentials.cleanKey(ProviderCatalog.GEMINI_ID)?.let { key ->
        val keyProvider = LlmApiKeyProvider { key }
        add(GeminiProvider(keyProvider, tools = mcpTools))
        add(
            LocalWorkspaceAgentProvider(
                id = AgentProviderId("gemini-local-workspace"),
                displayName = "Gemini / Local Workspace",
                api = NativeLlmApis.gemini(keyProvider),
                entire = entireRecorder,
            ),
        )
        addGitLabWorkspaceProvider(
            providerId = "gemini-gitlab-workspace",
            displayName = "Gemini / GitLab Workspace",
            api = NativeLlmApis.gemini(keyProvider),
            gitlabToken = gitlabToken,
            httpClient = repositoryHttpClient,
        )
    }
    credentials.cleanKey(ProviderCatalog.XAI_ID)?.let { key ->
        val keyProvider = LlmApiKeyProvider { key }
        add(XaiProvider(keyProvider, tools = mcpTools))
        add(
            LocalWorkspaceAgentProvider(
                id = AgentProviderId("xai-local-workspace"),
                displayName = "Grok / Local Workspace",
                api = NativeLlmApis.xai(keyProvider),
                entire = entireRecorder,
            ),
        )
        addGitLabWorkspaceProvider(
            providerId = "xai-gitlab-workspace",
            displayName = "Grok / GitLab Workspace",
            api = NativeLlmApis.xai(keyProvider),
            gitlabToken = gitlabToken,
            httpClient = repositoryHttpClient,
        )
    }
}

private fun MutableList<AgentProvider>.addGitLabWorkspaceProvider(
    providerId: String,
    displayName: String,
    api: TextGenerationApi,
    gitlabToken: String?,
    httpClient: HttpClient?,
) {
    if (gitlabToken == null || httpClient == null) return
    add(
        GitLabWorkspaceAgentProvider(
            id = AgentProviderId(providerId),
            displayName = displayName,
            api = api,
            tokenProvider = GitLabWorkspaceTokenProvider { gitlabToken },
            httpClient = httpClient,
        ),
    )
}

internal fun configuredDesktopExecutorIntegrations(
    repositoryCredentials: Map<String, String>,
    httpClient: HttpClient,
    roleSurfaceRuntime: RoleSurfaceRuntimeRegistry = RoleSurfaceRuntimeRegistry(
        listOf(DesktopRoleSurfaceIntegration(httpClient)),
    ),
): TaskExecutorIntegrationRegistry {
    val githubToken = repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITHUB_ID)
    val gitlabToken = repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITLAB_ID)
    val repositoryClients = buildList {
        add(LocalGitRepositoryOperationClient())
        githubToken?.let { token ->
            add(
                GitHubRestRepositoryOperationClient(
                    tokenProvider = RepositoryServiceTokenProvider { token },
                    httpClient = httpClient,
                ),
            )
        }
        gitlabToken?.let { token ->
            add(
                GitLabRestRepositoryOperationClient(
                    tokenProvider = RepositoryServiceTokenProvider { token },
                    httpClient = httpClient,
                ),
            )
        }
    }
    return TaskExecutorIntegrationRegistry(
        buildList {
            add(DesktopJavaScriptExecutorIntegration(roleSurfaceRuntime))
            add(
                RepositoryOperationExecutorIntegration(
                    RoutingRepositoryOperationClient(repositoryClients),
                ),
            )
            githubToken?.let { token ->
                add(
                    GitHubActionsExecutorIntegration(
                        client = GitHubRestActionsClient(
                            httpClient = httpClient,
                            tokenProvider = GitHubTokenProvider { token },
                        ),
                        surfaceRuntime = roleSurfaceRuntime,
                    ),
                )
            }
        },
    )
}

internal fun configuredDesktopRepositoryDiscovery(
    repositoryCredentials: Map<String, String>,
    httpClient: HttpClient,
): RemoteRepositoryDiscoveryClient {
    val githubToken = repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITHUB_ID)
    val gitlabToken = repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITLAB_ID)
    return RemoteRepositoryDiscoveryClient(
        httpClient = httpClient,
        githubTokenProvider = githubToken?.let { token -> RepositoryServiceTokenProvider { token } },
        gitlabTokenProvider = gitlabToken?.let { token -> RepositoryServiceTokenProvider { token } },
    )
}

private fun readDesktopProviderCredentials(store: DesktopProviderCredentialStore): Map<String, String> = buildMap {
    environmentProviderCredentials().forEach { (providerId, key) -> put(providerId, key) }
    store.readAll().forEach { (providerId, key) -> put(providerId, key) }
}

private fun readDesktopRepositoryCredentials(
    store: DesktopRepositoryCredentialStore,
    suppressedEnvironmentServiceIds: Set<String> = emptySet(),
): Map<String, String> = buildMap {
    environmentRepositoryCredentials().forEach { (serviceId, credential) ->
        if (serviceId !in suppressedEnvironmentServiceIds) put(serviceId, credential)
    }
    store.readAll().forEach { (serviceId, credential) -> put(serviceId, credential) }
}

private fun environmentProviderCredentials(): Map<String, String> = buildMap {
    listOf(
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
    ).forEach { (providerId, environmentName) ->
        System.getenv(environmentName)
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let { put(providerId, it) }
    }
}

/**
 * The JVM exposes no portable OS reduced-motion preference, so desktop honours an explicit
 * switch instead: the `AIVE_REDUCE_MOTION` environment variable or the `aive.reduceMotion`
 * system property, set to `1` or `true`.
 */
private fun desktopPrefersReducedMotion(): Boolean {
    val value = (System.getenv("AIVE_REDUCE_MOTION") ?: System.getProperty("aive.reduceMotion"))
        ?.trim()
        ?.lowercase()
    return value == "1" || value == "true"
}

private fun environmentRepositoryCredentials(): Map<String, String> = buildMap {
    listOf(
        RepositoryServiceCatalog.GITHUB_ID to "GITHUB_TOKEN",
        RepositoryServiceCatalog.GITLAB_ID to "GITLAB_TOKEN",
    ).forEach { (serviceId, environmentName) ->
        System.getenv(environmentName)
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let { put(serviceId, it) }
    }
}

private fun pickLocalGitFolder(): String? {
    val chooser = JFileChooser().apply {
        dialogTitle = "Link local Git repository"
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        isAcceptAllFileFilterUsed = false
    }
    if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
    val selected = chooser.selectedFile?.absolutePath ?: return null

    return runCatching {
        val process = ProcessBuilder(
            "git",
            "-C",
            selected,
            "rev-parse",
            "--show-toplevel",
        )
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        if (process.waitFor() == 0) output.lineSequence().lastOrNull()?.trim()?.takeIf(String::isNotEmpty) else null
    }.getOrNull()
}

/** The kinds of step this computer takes from paired devices: each has an integration in the registry above. */
internal fun desktopDistributedExecutorKinds(
    repositoryCredentials: Map<String, String>,
): Set<String> = buildSet {
    add("script")
    add("repository-operation")
    if (repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITHUB_ID) != null) {
        add("github-action")
    }
}

private fun Map<String, String>.cleanKey(id: String): String? =
    this[id]?.trim()?.takeIf(String::isNotEmpty)

private fun desktopMemoryPlatform(): MemoryMicroAgentPlatform {
    val os = System.getProperty("os.name", "").lowercase()
    return when {
        "win" in os -> MemoryMicroAgentPlatform.Windows
        "mac" in os -> MemoryMicroAgentPlatform.MacOS
        else -> MemoryMicroAgentPlatform.Linux
    }
}
