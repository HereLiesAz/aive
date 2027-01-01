package com.hereliesaz.geministrator.control

import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.ApplicationRuntimeState
import com.hereliesaz.geministrator.PromptAttachment
import com.hereliesaz.geministrator.PromptAttachments
import com.hereliesaz.geministrator.agentui.AgentUi
import com.hereliesaz.geministrator.agentui.AgentUiParse
import com.hereliesaz.geministrator.agentui.awaitsKeeperAnswer
import com.hereliesaz.geministrator.answerKeeperQuestion
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.parseRepositoryRef
import com.hereliesaz.geministrator.hasQueen
import com.hereliesaz.geministrator.launchSavedWorkflow
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.workflow.WorkflowCompositionService
import com.hereliesaz.geministrator.workflow.definitionFor
import com.hereliesaz.geministrator.workflow.isTerminal
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** [KeeperBridge] over the running app, doing each thing the way its own screen does. */
class RuntimeKeeperBridge(private val runtime: () -> ApplicationRuntime?) : KeeperBridge {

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

    // ---- Helpers -------------------------------------------------------------------------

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
        /** `/…`, `C:\…` or `\\server\…`. */
        val WHOLE_PATH = Regex("""^(/|[A-Za-z]:[\\/]|\\\\)""")
    }
}
