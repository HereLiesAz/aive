package com.hereliesaz.aive

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.hereliesaz.aive.remote.AiveRemoteBridge
import com.hereliesaz.aive.remote.AndroidA2aServer
import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.ApplicationRuntimeState
import com.hereliesaz.geministrator.OnDeviceSmallTaskPreference
import com.hereliesaz.geministrator.appPlanStore
import com.hereliesaz.geministrator.createUnattendedRuntime
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.loggingExceptionHandler
import com.hereliesaz.geministrator.mcp.AgentSecrets
import com.hereliesaz.geministrator.mcp.CodeExecutionSettings
import com.hereliesaz.geministrator.mcp.CodeExecutionToolSource
import com.hereliesaz.geministrator.mcp.DefaultMcpTransportFactory
import com.hereliesaz.geministrator.mcp.McpConsentGate
import com.hereliesaz.geministrator.mcp.McpHost
import com.hereliesaz.geministrator.mcp.McpServerStore
import com.hereliesaz.geministrator.mcp.androidScriptSandbox
import com.hereliesaz.geministrator.providers.llm.configuredPlanReviewer
import com.hereliesaz.geministrator.providers.llm.configuredPlanningRuntime
import com.hereliesaz.geministrator.providers.llm.configuredQueenModel
import com.hereliesaz.geministrator.providers.llm.memoryTextApi
import com.hereliesaz.geministrator.providers.onDeviceTextProviderOrNull
import com.hereliesaz.geministrator.remote.OutsideLaunches
import com.hereliesaz.geministrator.workflow.RoleSurfaceRuntimeRegistry
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Swarms started while the app is closed: a launch from the paired app or from another agent on this phone, taken by
 * [com.hereliesaz.aive.remote.AiveRelayHostService] when no screen of The Aive exists. It makes the runtime the screen would have made, on
 * the same stores, plans and starts the launch, and keeps the swarm going until it ends, waits for the user, or a screen opens. The screen
 * then takes the run over where it stands: there is never more than one runtime, and one memory layer, on the phone's databases, so
 * [MainActivity] waits for [awaitEnd] before it makes its own.
 *
 * Nobody is looking, so nothing is answered for the user: a reviewed plan is kept for them and shown when they next open the app, a run
 * waits at its gates, and an MCP tool that would ask is refused.
 */
internal object ClosedAppSwarms {
    private val mutableWorking = MutableStateFlow(false)

    /** True from before the first store is opened until the last one is closed. */
    val working: Boolean get() = mutableWorking.value

    suspend fun awaitEnd() {
        mutableWorking.first { !it }
    }

    /** The app is open, so what was waiting is on its screen: the notification has done its work. */
    fun opened(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)

    /** Waits for launches while the app is closed; never returns. On the main thread, where screens open and close, so the two never cross. */
    suspend fun serve(context: Context) = coroutineScope {
        val agents = AndroidA2aServer.of(context)
        while (true) {
            combine(AppScreens.count, AiveRemoteBridge.pendingLaunches, agents.core.pendingLaunches) { screens, relay, others ->
                screens == 0 && (relay.isNotEmpty() || others.isNotEmpty())
            }.first { it }
            if (AppScreens.open) continue
            mutableWorking.value = true
            val session = launch { recorded(agents) { runSession(context, agents) } }
            session.invokeOnCompletion { mutableWorking.value = false }
            val screen = launch {
                AppScreens.count.first { it > 0 }
                session.cancel()
            }
            session.join()
            screen.cancel()
        }
    }

    /** A session that breaks ends the launches that waited for it, with the reason, and is written to the log. */
    private suspend fun recorded(agents: AndroidA2aServer, session: suspend () -> Unit) {
        try {
            session()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val reason = failure.message ?: failure::class.simpleName.orEmpty()
            AppLog.record("ClosedApp", "A launch with the app closed failed: $reason")
            AiveRemoteBridge.pendingLaunches.value.forEach { AiveRemoteBridge.complete(it.requestId, reason) }
            agents.core.failPending(reason)
        }
    }

    private suspend fun runSession(context: Context, agents: AndroidA2aServer) {
        installAndroidHosts(context)
        // This session's own memory layer does deep REM's work from here on.
        DeepRemScheduler.cancel(context)
        val client = androidHttpClient()
        val mcp = McpHost(
            store = McpServerStore(),
            vault = AndroidMcpCredentialStore(context),
            transports = DefaultMcpTransportFactory(client),
            consent = McpConsentGate.DenyUnasked,
        )
        val job = SupervisorJob()
        var memory: AndroidMemoryLayerRuntime? = null
        try {
            val layer = withContext(NonCancellable + Dispatchers.IO) {
                AndroidMemoryLayerRuntime(context, client, context.cacheDir, AndroidOrchestrationSpecialistInstaller(context, client))
            }
            memory = layer
            layer.attach()
            val credentials = withContext(Dispatchers.IO) { AndroidProviderCredentialStore(context).readAll() }
            layer.hostedTextGenerator = { providerId, model, prompt ->
                val api = memoryTextApi(credentials, providerId, model) ?: error("Memory provider ${providerId ?: "(default)"} is not configured")
                api.generate(prompt).text
            }
            val runtime = runtimeOf(context, CoroutineScope(job + Dispatchers.Default + loggingExceptionHandler("ClosedApp")), client, mcp, layer, credentials)
            agents.attachRuntime(runtime)
            try {
                work(context, runtime, layer, agents, credentials)
            } finally {
                agents.attachRuntime(null)
                runtime.close()
            }
            layer.scheduleDeepRem()
        } finally {
            withContext(NonCancellable) {
                // The next runtime opens the same databases, so what this one still had in hand ends first.
                job.cancelAndJoin()
                memory?.close()
                mcp.close()
                client.close()
            }
        }
    }

    private suspend fun runtimeOf(
        context: Context,
        scope: CoroutineScope,
        client: HttpClient,
        mcp: McpHost,
        layer: AndroidMemoryLayerRuntime,
        credentials: Map<String, String>,
    ): ApplicationRuntime {
        val repositoryCredentials = withContext(Dispatchers.IO) { AndroidRepositoryCredentialStore(context).readAll() }
        val secrets = AgentSecrets(mcp.secrets, McpConsentGate.DenyUnasked)
        val surfaces = RoleSurfaceRuntimeRegistry(listOf(AndroidRoleSurfaceIntegration(context, client)))
        val providers = configuredAndroidProviders(
            credentials = credentials,
            repositoryCredentials = repositoryCredentials,
            repositoryHttpClient = client,
            // Not the installed Gemini app: it is worked through its own screen, which nobody has open.
            installedGeminiApi = null,
            mcpTools = CodeExecutionToolSource(inner = mcp, runtime = androidScriptSandbox(), settings = CodeExecutionSettings()),
            secrets = secrets,
        ) + listOfNotNull(
            onDeviceTextProviderOrNull(OnDeviceSmallTaskPreference().enabled, layer.onDeviceTextGenerator),
        ) + androidCliProviders(AndroidProcessLinux.of(context), repositoryCredentials, secrets)
        return createUnattendedRuntime(
            providers = providers,
            scope = scope,
            executorIntegrations = androidRunIntegrations(
                context, credentials, repositoryCredentials, client, surfaces, AndroidLocalRepositoryStore(context), mcp,
            ),
            roleSurfaceRuntime = surfaces,
            contextChunkSources = androidChunkSources(repositoryCredentials, client),
            memoryLayer = layer.controller,
            queenModelFor = { pin -> configuredQueenModel(credentials, pin) },
        )
    }

    /** Takes the launches of both queues, and returns when nothing is left that this phone can do without the user. */
    private suspend fun work(
        context: Context,
        runtime: ApplicationRuntime,
        layer: AndroidMemoryLayerRuntime,
        agents: AndroidA2aServer,
        credentials: Map<String, String>,
    ) = coroutineScope {
        val launches = OutsideLaunches(
            runtime = runtime,
            planner = configuredPlanningRuntime(credentials),
            reviewer = configuredPlanReviewer(credentials),
            planStore = appPlanStore(),
            starterWithoutPlanner = true,
        ) { _, decision, _ ->
            tell(context, R.string.closed_app_plan_title, context.getString(R.string.closed_app_plan_text, decision.objective))
            error("The plan is ready and waits on the device for the user to open The Aive; nothing has started")
        }
        launch { runtime.state.collect { state -> show(state, agents) } }
        launch {
            // The run's journal is read only while somebody watches it.
            combine(runtime.state, AiveRemoteBridge.eventWatchers) { state, watchers -> state to watchers }.collect { (state, watchers) ->
                if (state is ApplicationRuntimeState.Live && watchers > 0) publishTimeline(runtime)
            }
        }
        launch { launches.serve("your paired app", AiveRemoteBridge.pendingLaunches) { id, outcome -> AiveRemoteBridge.complete(id, outcome.failure) } }
        launch {
            launches.serve("another agent", agents.core.pendingLaunches) { id, outcome ->
                agents.core.launchHandled(id, outcome.failure, outcome.runId)
            }
        }
        while (true) {
            // Read before the run: a launch leaves its queue only after its run is there to be seen.
            val queued = AiveRemoteBridge.pendingLaunches.value.isNotEmpty() || agents.core.pendingLaunches.value.isNotEmpty()
            val (running, waiting) = runtime.swarmActivity()
            layer.controller.setSwarm(running, waiting)
            val run = (runtime.state.value as? ApplicationRuntimeState.Live)?.presentation?.run
            val onlyWaiting = waiting && run?.taskRuns?.values.orEmpty().none { it.status in AT_WORK }
            if (!queued && (!running || onlyWaiting)) {
                if (onlyWaiting) tell(context, R.string.closed_app_run_title, context.getString(R.string.closed_app_run_text, run?.objective.orEmpty()))
                break
            }
            delay(LOOK_MILLIS)
        }
        coroutineContext.cancelChildren()
    }

    private suspend fun show(state: ApplicationRuntimeState, agents: AndroidA2aServer) {
        AiveRemoteBridge.publish(state)
        agents.core.runtimeShowsRun((state as? ApplicationRuntimeState.Live)?.presentation?.run?.id?.value)
    }

    private suspend fun publishTimeline(runtime: ApplicationRuntime) {
        try {
            AiveRemoteBridge.publishTimeline(runtime.loadRunTimeline())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            AppLog.record("ClosedApp", "The run timeline could not be loaded: ${failure.message ?: failure::class.simpleName}")
        }
    }

    /** A notification that opens the app; the newest one replaces the last. */
    private fun tell(context: Context, title: Int, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.closed_app_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.aive_monochrome)
                .setContentTitle(context.getString(title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    private val AT_WORK = setOf(TaskRunStatus.Ready, TaskRunStatus.Planning, TaskRunStatus.Running, TaskRunStatus.Verifying, TaskRunStatus.Retrying)
    private const val LOOK_MILLIS = 5_000L
    private const val CHANNEL_ID = "aive.waiting-for-you"
    private const val NOTIFICATION_ID = 7302
}
