package com.hereliesaz.geministrator.control

import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.ApplicationRuntimeState
import com.hereliesaz.geministrator.ModelChoices
import com.hereliesaz.geministrator.PromptAttachment
import com.hereliesaz.geministrator.PromptAttachments
import com.hereliesaz.geministrator.SchedulesActions
import com.hereliesaz.geministrator.SpendCapStore
import com.hereliesaz.geministrator.agentui.AgentUi
import com.hereliesaz.geministrator.agentui.AgentUiParse
import com.hereliesaz.geministrator.agentui.awaitsKeeperAnswer
import com.hereliesaz.geministrator.answerKeeperQuestion
import com.hereliesaz.geministrator.azphalt.SettingsAuthoredWorkflowStore
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.parseRepositoryRef
import com.hereliesaz.geministrator.hasQueen
import com.hereliesaz.geministrator.launchSavedWorkflow
import com.hereliesaz.geministrator.launchTrainingSwarm
import com.hereliesaz.geministrator.mcp.McpHost
import com.hereliesaz.geministrator.mcp.McpServerConfig
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryNodeKind
import com.hereliesaz.geministrator.modelChoiceKind
import com.hereliesaz.geministrator.preferAuthored
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.setScheduleOn
import com.hereliesaz.geministrator.workflow.CodingWorkflowSuite
import com.hereliesaz.geministrator.workflow.CreativeWorkflowSuite
import com.hereliesaz.geministrator.workflow.WorkflowCompositionService
import com.hereliesaz.geministrator.workflow.definitionFor
import com.hereliesaz.geministrator.workflow.isTerminal
import com.hereliesaz.geministrator.workflow.schedule.HiveVetting
import com.hereliesaz.geministrator.workflow.schedule.ScheduleVetting
import com.hereliesaz.geministrator.workflow.schedule.WorkflowScheduleStore
import com.russhwolf.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/** [KeeperBridge] over the running app, doing each thing the way its own screen does. What the engine lacks is left null. */
class RuntimeKeeperBridge(
    private val runtime: () -> ApplicationRuntime?,
    private val memory: MemoryLayerController? = null,
    private val schedules: WorkflowScheduleStore? = null,
    private val mcp: McpHost? = null,
    /** True where the runtime reads the spend caps and its Sources read the model choices: the app, not `aive serve`. */
    private val appSettings: Boolean = false,
    private val compute: KeeperCompute? = null,
    /** The hives this engine's ticker would start by schedule; the app's own where null. */
    private val hives: (suspend (ApplicationRuntime) -> List<WorkflowDefinition>)? = null,
) : KeeperBridge {

    override suspend fun run(runId: String): JsonObject {
        val r = rt()
        val run = find(r, runId)
        val ended = run.status.isTerminal()
        val standing = if (ended) r.runStanding(run.id) else null
        val names = r.persistence.definitionFor(run)?.tasks.orEmpty().associate { it.id to it.name }
        return buildJsonObject {
            put("id", run.id.value)
            put("ended", ended)
            put("paused", run.keeperPause != null)
            put("judgeable", standing != null)
            standing?.approved?.let { put("verdict", it) }
            standing?.confidence?.let { put("confidence", it) }
            put(
                "questions",
                buildJsonArray {
                    if (!ended) {
                        run.taskRuns.forEach { (task, taskRun) ->
                            val question = taskRun.keeperQuestion?.takeIf { taskRun.awaitsKeeperAnswer() } ?: return@forEach
                            add(
                                buildJsonObject {
                                    put("creatureId", task.value)
                                    put("name", names[task] ?: task.value)
                                    put("question", question)
                                    put("key", AgentUi.questionKey(question))
                                    // A question drawn as a form is answered where the form can be drawn.
                                    put("form", AgentUi.parse(question) !is AgentUiParse.None)
                                },
                            )
                        }
                    }
                },
            )
        }
    }

    override suspend fun start(spec: JsonObject): JsonObject {
        val r = rt()
        val unknown = spec.keys - setOf("hiveId", "objective", "projectName", "files", "repository")
        if (unknown.isNotEmpty()) invalid("Unknown field(s) ${unknown.sorted().joinToString()}")
        val hiveId = spec.text("hiveId") ?: invalid("hiveId is required")
        val definition = r.persistence.definitions.get(WorkflowDefinitionId(hiveId))
            ?: controlError(ControlErrorCode.NotFound, "No hive $hiveId")
        val objective = spec.text("objective")?.trim().orEmpty()
        if (objective.isEmpty() || objective.length > OBJECTIVE_MAX) invalid("objective is required (at most $OBJECTIVE_MAX characters)")
        if (!hasQueen(definition)) invalid("This swarm has no queen, so it cannot start. Add her in the app first.")
        val files = files(spec["files"])
        val repository = spec["repository"]?.let { element ->
            val o = element as? JsonObject ?: invalid("repository is {source, at, branch}")
            val source = when (o.text("source")) {
                "github" -> RepositorySource.GitHub
                "gitlab" -> RepositorySource.GitLab
                "local" -> RepositorySource.Local
                else -> invalid("repository.source must be github, gitlab or local")
            }
            val at = o.text("at").orEmpty().trim()
            // A relative folder would be read from wherever the app happens to run.
            if (source == RepositorySource.Local && !WHOLE_PATH.containsMatchIn(at)) invalid("A local folder needs its full path")
            guarded { parseRepositoryRef(source, at, o.text("branch")) }
        }
        val before = allRuns(r).mapTo(mutableSetOf()) { it.id }
        guarded {
            WorkflowCompositionService(r.persistence).validated(definition)
            r.launchSavedWorkflow(
                definition = definition,
                projectName = spec.text("projectName")?.trim()?.take(NAME_MAX)?.ifEmpty { null } ?: definition.name.take(NAME_MAX),
                objective = PromptAttachments.compose(objective, files),
                repository = repository,
                // The key that reaches this can be read by other programs, and files are data: gates stay as for any outside start.
                objectiveProvenance = ContextProvenance.ExternalContent,
                show = false,
            )
        }
        val run = allRuns(r).filter { it.id !in before && it.workflowDefinitionId == definition.id }
            .maxByOrNull { it.createdAtEpochMillis } ?: controlError(ControlErrorCode.Internal, "The run did not start")
        return buildJsonObject {
            put("id", run.id.value)
            put("hiveId", hiveId)
            put("said", "Started.")
        }
    }

    override suspend fun pause(runId: String, paused: Boolean): JsonObject {
        val r = rt()
        val run = find(r, runId)
        if (run.status.isTerminal()) conflict("That swarm has already ended")
        if (liveRun(r, run.id) == null) conflict("That swarm is not live")
        guarded { r.setKeeperPause(paused, run.id) }
        return said(if (paused) "Paused: what is running finishes, nothing new starts." else "Resumed.")
    }

    override suspend fun judge(runId: String, good: Boolean): JsonObject {
        val r = rt()
        val run = find(r, runId)
        if (!run.status.isTerminal()) conflict("Judge it once it has ended")
        if (!r.giveRunVerdict(run.id, good)) {
            controlError(ControlErrorCode.Unavailable, "The verdict could not be written; this engine may keep no scores")
        }
        return said(if (good) "Judged good." else "Judged poor.")
    }

    override suspend fun reply(runId: String, creatureId: String, questionKey: String, text: String): JsonObject {
        val r = rt()
        val run = find(r, runId)
        if (text.isBlank() || text.length > OBJECTIVE_MAX) invalid("text is required (at most $OBJECTIVE_MAX characters)")
        val result = guarded { r.answerKeeperQuestion(run.id, TaskDefinitionId(creatureId), questionKey, text) }
        return when (result) {
            ProviderActionResult.Accepted -> said("Answered.")
            is ProviderActionResult.Rejected -> conflict(result.reason)
        }
    }

    override suspend fun memories(runId: String, query: String, offset: Int): JsonObject {
        val m = memory ?: keeperUnavailable()
        val run = find(rt(), runId)
        val wanted = query.trim().take(NAME_MAX)
        if (wanted.isNotEmpty()) {
            val found = guarded { m.webSearchForRun(run.id.value, wanted) }.take(NOTES_MAX)
            return buildJsonObject {
                put("notes", buildJsonArray { found.forEach { add(buildJsonObject { put("id", it.id); put("title", it.title) }) } })
            }
        }
        val from = offset.coerceAtLeast(0)
        val read = guarded { m.memories(run.id.value, PAGE, from) }
        return buildJsonObject {
            put(
                "notes",
                buildJsonArray {
                    // Tags are how memories are found, not something to read.
                    read.filterNot { it.kind == MemoryNodeKind.NounTag || it.kind == MemoryNodeKind.VerbTag }.forEach {
                        // The Memory Web's id for the node, which is what [note] looks up.
                        add(buildJsonObject { put("id", "node:${it.id.value}"); put("text", it.text.take(NOTE_MAX)) })
                    }
                },
            )
            if (read.size >= PAGE) put("next", from + read.size)
        }
    }

    override suspend fun note(runId: String, noteId: String): JsonObject {
        val m = memory ?: keeperUnavailable()
        val run = find(rt(), runId)
        val note = guarded { m.webNoteForRun(run.id.value, noteId) } ?: controlError(ControlErrorCode.NotFound, "No such note")
        return buildJsonObject {
            put("id", note.node.id)
            put("title", note.node.title)
            put("text", note.node.text.take(NOTE_MAX))
            put("links", buildJsonArray { note.outgoing.take(NOTES_MAX).forEach { add(JsonPrimitive("${it.relation}: ${it.title}")) } })
        }
    }

    override suspend fun remember(runId: String, text: String): JsonObject {
        val m = memory ?: keeperUnavailable()
        val run = find(rt(), runId)
        if (text.isBlank() || text.length > OBJECTIVE_MAX) invalid("text is required (at most $OBJECTIVE_MAX characters)")
        guarded { m.bankKeeperMemory(text, source = "keeper:terminal", into = run.id.value) } ?: conflict("Nothing was kept")
        return said("Kept.")
    }

    override suspend fun train(runId: String, roleId: String, domain: String): JsonObject {
        val r = rt()
        val run = find(r, runId)
        val words = domain.trim()
        if (words.isEmpty() || words.length > NAME_MAX) invalid("domain is a few words (at most $NAME_MAX characters)")
        val id = guarded { r.launchTrainingSwarm(run.id.value, words, roleId, keeperSpendCapUsd = r.keeperHourlyCapUsd()) }
            ?: conflict("No training swarm could start for that creature")
        return buildJsonObject {
            put("id", id)
            put("said", "Training started.")
        }
    }

    override suspend fun setSchedule(id: String, on: Boolean): JsonObject {
        val store = schedules ?: keeperUnavailable()
        val schedule = guarded { store.all() }.firstOrNull { it.id == id } ?: controlError(ControlErrorCode.NotFound, "No schedule $id")
        if (on && vet(rt(), schedule.workflowId) == null) conflict("Its hive is gone")
        val actions = SchedulesActions(store, hives = { emptyList() }, vet = { hiveId -> vet(rt(), hiveId) })
        guarded { setScheduleOn(actions, schedule, on) }?.let { conflict(it.take(MESSAGE_MAX)) }
        return said(if (on) "On." else "Off.")
    }

    override suspend fun runSchedule(id: String): JsonObject {
        val store = schedules ?: keeperUnavailable()
        guarded { store.update(id) { it.copy(runNowRequested = true) } } ?: controlError(ControlErrorCode.NotFound, "No schedule $id")
        return said("It will start shortly.")
    }

    override suspend fun device(): JsonObject {
        if (!appSettings && mcp == null && compute == null) keeperUnavailable()
        val registry = if (appSettings) rt().providerRegistry else null
        return buildJsonObject {
            if (registry != null) {
                val caps = SpendCapStore(Settings()).caps
                put(
                    "caps",
                    buildJsonObject {
                        put("runUsd", caps.runCostCapUsd)
                        put("hourlyUsd", caps.hourlySpendCapUsd)
                    },
                )
                put(
                    "models",
                    buildJsonArray {
                        registry.providerIds.sortedBy { it.value }.filter { modelChoiceKind(it.value) != null }.forEach { id ->
                            val choice = ModelChoices.of(id.value)
                            add(
                                buildJsonObject {
                                    put("id", id.value)
                                    put("name", registry.displayName(id))
                                    put("model", choice.model)
                                    put("thinking", choice.thinking)
                                },
                            )
                        }
                    },
                )
            }
            mcp?.let { host ->
                put(
                    "mcp",
                    buildJsonArray {
                        host.servers.value.forEach {
                            add(
                                buildJsonObject {
                                    put("id", it.id)
                                    put("name", it.name)
                                    put("at", placeOf(it))
                                    put("runsUnasked", it.alwaysAllowed)
                                },
                            )
                        }
                    },
                )
            }
            compute?.let { put("compute", it.view()) }
        }
    }

    override suspend fun setCaps(spec: JsonObject): JsonObject {
        if (!appSettings) keeperUnavailable()
        if (spec.isEmpty() || (spec.keys - setOf("runUsd", "hourlyUsd")).isNotEmpty()) invalid("Give runUsd, hourlyUsd or both")
        // Every value is checked before any is written.
        val wanted = spec.mapValues { (name, value) ->
            if (value is JsonNull) {
                null
            } else {
                (value as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() && it > 0.0 }
                    ?: invalid("$name is a number of dollars above zero, or null for none")
            }
        }
        val store = SpendCapStore(Settings())
        if ("runUsd" in wanted) store.setRunCostCap(wanted["runUsd"])
        if ("hourlyUsd" in wanted) store.setHourlySpendCap(wanted["hourlyUsd"])
        return said("Caps set.")
    }

    override suspend fun setModel(sourceId: String, spec: JsonObject): JsonObject {
        if (!appSettings) keeperUnavailable()
        if (modelChoiceKind(sourceId) == null) invalid("There is no model to choose for that Source")
        if (spec.isEmpty() || (spec.keys - setOf("model", "thinking")).isNotEmpty()) invalid("Give model, thinking or both")
        val wanted = spec.mapValues { (name, value) -> if (value is JsonNull) null else spec.text(name) ?: invalid("$name is words, or null") }
        if ("model" in wanted) {
            val model = wanted["model"]
            if (model != null && ModelChoices.cleanModel(sourceId, model) == null) invalid("That Source takes no model of that name")
        }
        if ("thinking" in wanted) {
            val thinking = wanted["thinking"]
            if (thinking != null && ModelChoices.cleanThinking(sourceId, thinking) == null) invalid("That Source takes no such amount of thinking")
        }
        if ("model" in wanted) ModelChoices.setModel(sourceId, wanted["model"])
        if ("thinking" in wanted) ModelChoices.setThinking(sourceId, wanted["thinking"])
        return said("Chosen.")
    }

    override suspend fun checkMcpServer(id: String): JsonObject {
        val host = mcp ?: keeperUnavailable()
        if (host.servers.value.none { it.id == id }) controlError(ControlErrorCode.NotFound, "No MCP server $id")
        // Why it failed can name the whole address, keys and all: the app's own Check says.
        val tools = host.check(id).getOrElse { conflict("It did not answer; the app's Check says why") }
        return buildJsonObject {
            put("tools", buildJsonArray { tools.take(NOTES_MAX).forEach { add(JsonPrimitive(it.name)) } })
            put("said", "It answered with ${tools.size} tools.")
        }
    }

    override suspend fun forgetMcpServer(id: String): JsonObject {
        val host = mcp ?: keeperUnavailable()
        if (host.servers.value.none { it.id == id }) controlError(ControlErrorCode.NotFound, "No MCP server $id")
        guarded { host.remove(id) }
        return said("Removed.")
    }

    override suspend fun shareCompute(on: Boolean): JsonObject {
        val pool = compute ?: keeperUnavailable()
        pool.share(on)
        val joined = (pool.view()["joined"] as? JsonPrimitive)?.booleanOrNull == true
        return said(
            when {
                !on -> "Taking no work."
                joined -> "Taking work."
                else -> "Switched on; this computer is in no pool yet."
            },
        )
    }

    // ---- Helpers -------------------------------------------------------------------------

    /** Where a server is, without anything that may carry a key: a web one's host, a local one's program. */
    private fun placeOf(server: McpServerConfig): String {
        val url = server.url ?: return server.command.firstOrNull().orEmpty()
        val host = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        return if ("://" in url) "${url.substringBefore("://")}://$host" else host
    }

    /** Vets a hive as the ticker will, or it would stop the schedule as changed. */
    private suspend fun vet(r: ApplicationRuntime, hiveId: String): HiveVetting? {
        val all = hives?.invoke(r) ?: appHives(r)
        val hive = all.firstOrNull { it.id.value == hiveId } ?: return null
        return ScheduleVetting.vet(hive, all.associateBy { it.id })
    }

    private suspend fun appHives(r: ApplicationRuntime): List<WorkflowDefinition> {
        val stored = r.persistence.definitions.all()
        val builtIn = preferAuthored(
            CodingWorkflowSuite.definitions() + CreativeWorkflowSuite.definitions(),
            stored,
            SettingsAuthoredWorkflowStore().all(),
        )
        return builtIn + stored.filter { s -> builtIn.none { it.id == s.id } }
    }

    private fun rt(): ApplicationRuntime =
        runtime() ?: controlError(ControlErrorCode.Unavailable, "The app has not finished starting; try again shortly")

    /** The swarm as it runs now, if it does. */
    private fun liveRun(r: ApplicationRuntime, id: WorkflowRunId): WorkflowRun? =
        (r.liveSwarms.value + listOfNotNull((r.state.value as? ApplicationRuntimeState.Live)?.presentation))
            .firstOrNull { it.run.id == id }?.run

    private suspend fun find(r: ApplicationRuntime, runId: String): WorkflowRun {
        val id = WorkflowRunId(runId)
        return liveRun(r, id) ?: r.persistence.runs.get(id) ?: controlError(ControlErrorCode.NotFound, "No run $runId")
    }

    private suspend fun allRuns(r: ApplicationRuntime): List<WorkflowRun> =
        r.persistence.projects.all().flatMap { r.persistence.runs.byProject(it.id) }

    private fun files(element: JsonElement?): List<PromptAttachment> {
        if (element == null) return emptyList()
        val array = element as? JsonArray ?: invalid("files must be a list")
        if (array.size > PromptAttachments.MAX_FOLDER_FILES) invalid("At most ${PromptAttachments.MAX_FOLDER_FILES} files")
        return array.map { entry ->
            val o = entry as? JsonObject ?: invalid("files are {name, text}")
            // A name is one line: it heads the file's section in the goal.
            val name = o.text("name")?.replace('\n', ' ')?.replace('\r', ' ')?.take(FILE_NAME_MAX)?.ifBlank { null }
                ?: invalid("Every file needs a name")
            PromptAttachment(name, o.text("text") ?: invalid("Every file needs its text"))
        }
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun said(text: String): JsonObject = buildJsonObject { put("said", text) }

    private fun invalid(message: String): Nothing = controlError(ControlErrorCode.InvalidArgument, message)

    private fun conflict(message: String): Nothing = controlError(ControlErrorCode.Conflict, message)

    /** The app's own refusals, told as the control API tells them. */
    private inline fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: IllegalArgumentException) {
        controlError(ControlErrorCode.InvalidArgument, failure.message?.take(MESSAGE_MAX) ?: "Refused")
    } catch (failure: IllegalStateException) {
        controlError(ControlErrorCode.Conflict, failure.message?.take(MESSAGE_MAX) ?: "Refused")
    }

    private companion object {
        const val OBJECTIVE_MAX = 20_000
        const val NAME_MAX = 60
        const val FILE_NAME_MAX = 200
        const val MESSAGE_MAX = 500
        const val PAGE = 200
        const val NOTES_MAX = 100
        const val NOTE_MAX = 4_000
        /** `/…`, `C:\…` or `\\server\…`. */
        val WHOLE_PATH = Regex("""^(/|[A-Za-z]:[\\/]|\\\\)""")
    }
}
