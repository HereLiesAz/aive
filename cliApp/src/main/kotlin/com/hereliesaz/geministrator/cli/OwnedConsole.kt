package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.LiveWorkflowPresentation
import com.hereliesaz.geministrator.decideFailureEscalation
import com.hereliesaz.geministrator.decideQueenSuggestion
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.launchOrchestratedWorkflow
import com.hereliesaz.geministrator.messageTask
import com.hereliesaz.geministrator.openQueenSuggestions
import com.hereliesaz.geministrator.orchestration.PlanDecision
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.queen.BlockerState
import com.hereliesaz.geministrator.rejectPlan
import com.hereliesaz.geministrator.repairFailureEscalation
import com.hereliesaz.geministrator.workflow.BundleTrust
import com.hereliesaz.geministrator.workflow.TaskRerunRequest
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * The menus `aive-cli` draws for what the keeper can do to swarms: the engine says what can be done as things stand, the terminal only
 * shows it and sends back the choice. A reply is a menu (`items`, each with what to send, and a prompt for `input` or a question to
 * `ask`), something to read (`lines`, with at most one `yes`), or a few words (`said`). Reached only down the keeper's line, after the
 * passphrase's key was checked ([OwnedKeeper]). What approves or discards work is offered only under all there is to read about it, and
 * its yes carries a stamp of that text.
 */
internal class OwnedConsole(
    private val engine: HeadlessEngine,
    /** Everything a waiting step is about, as an approval shows it. */
    private val describe: suspend (LiveWorkflowPresentation, TaskRun) -> List<String>,
    private val stamp: (List<String>) -> String,
) {
    private val runtime get() = engine.runtime

    private class Plan(val decision: PlanDecision, val answer: CompletableDeferred<Boolean> = CompletableDeferred())

    @Volatile
    private var plan: Plan? = null

    @Volatile
    private var planning = false

    @Volatile
    private var latest: String? = null

    /** What happened in the background since this was last asked, once. */
    fun news(): String? = latest.also { latest = null }

    suspend fun handle(named: JsonObject, text: String, stamped: String): Map<String, JsonElement> {
        val run = named.text("run")
        val creature = named.text("creature")
        val id = named.text("id")
        return when (val op = named.text("op")) {
            "open" -> if (run.isEmpty()) top() else swarm(run)
            "swarms" -> swarms()
            "swarm" -> swarm(run)
            "goal" -> goal(text, null)
            "continue" -> goal(text, find(run))
            "plan" -> readPlan()
            "plan-answer" -> answerPlan(named.flag("start"), stamped)
            "read-run" -> read(find(run).objective, whole(find(run)))
            "creatures" -> creatures(find(run))
            "creature" -> creature(find(run), creature)
            "read" -> read(creature, story(find(run), creature))
            "say" -> say(run, creature, text)
            "escalated", "reject" -> decision(op, named, run, creature, null)
            "escalated-yes", "reject-yes" -> decision(op.removeSuffix("-yes"), named, run, creature, stamped)
            "rewind" -> {
                runtime.rewindToTask(TaskDefinitionId(creature), live(run).run.id)
                said("Rewound. It and what follows it run again.")
            }
            "rerun" -> {
                val edited = text.trim().ifEmpty { null }
                runtime.rerunFromTask(find(run).id, TaskRerunRequest(TaskDefinitionId(creature), editedObjective = edited))
                said("A new swarm runs from there.")
            }
            "output" -> {
                require(text.isNotBlank()) { "The output can't be empty." }
                runtime.rerunFromTask(find(run).id, TaskRerunRequest(TaskDefinitionId(creature), replacementOutput = text))
                said("A new swarm runs what follows, from your output.")
            }
            "hold" -> {
                runtime.switchToRun(live(run).run.id)
                val on = named.flag("on")
                require(runtime.setOutputHold(TaskDefinitionId(creature), on)) { "Nothing changed." }
                said(if (on) "Its output is held." else "Its output is released.")
            }
            "missing" -> missing(find(run))
            "missing-add" -> {
                require(runtime.addKeeperBlocker(find(run).id, text)) { "It was not added: the swarm is not live, or it is there already." }
                said("Added.")
            }
            "blocker" -> blocker(run, id)
            "assign" -> said(runtime.assignBlockerStep(find(run).id, id) ?: "A creature has the work.")
            "settle" -> {
                val state = if (named.flag("done")) BlockerState.Done else BlockerState.Dropped
                require(runtime.settleBlocker(find(run).id, id, state)) { "Nothing changed." }
                said("Marked.")
            }
            "archive" -> {
                val on = named.flag("on")
                require(runtime.setHiveArchived(find(run).projectId, on)) { "A project with a swarm still going is not archived." }
                said(if (on) "Archived." else "Brought back.")
            }
            "export" -> export(find(run), text)
            "import" -> readImport(text)
            "import-yes" -> bringIn(named.text("path"), stamped)
            "suggestions" -> suggestions()
            "suggestion" -> suggestion(id)
            "suggestion-read" -> readSuggestion(id)
            "suggestion-yes" -> {
                require(stamp(suggestionLines(id)) == stamped) { "It changed while you read it." }
                require(runtime.decideQueenSuggestion(id, accept = true)) { "Nothing changed: it no longer stands." }
                said("Applied.")
            }
            "dismiss" -> {
                require(runtime.decideQueenSuggestion(id, accept = false)) { "Nothing changed." }
                said("Dismissed.")
            }
            else -> throw IllegalArgumentException("Nothing was asked for.")
        }
    }

    private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true

    private class Item(val label: String, val op: Map<String, Any>, val input: String? = null, val ask: String? = null)

    private fun op(op: String, vararg more: Pair<String, Any>): Map<String, Any> = mapOf<String, Any>("op" to op) + more

    private fun json(op: Map<String, Any>): JsonObject = JsonObject(
        op.mapValues { (_, value) -> if (value is Boolean) JsonPrimitive(value) else JsonPrimitive(value.toString()) },
    )

    private fun menu(title: String, items: List<Item>): Map<String, JsonElement> = mapOf(
        "ok" to JsonPrimitive(true),
        "title" to JsonPrimitive(title),
        "items" to JsonArray(
            items.map { item ->
                buildJsonObject {
                    put("label", item.label)
                    put("do", json(item.op))
                    item.input?.let { put("input", it) }
                    item.ask?.let { put("ask", it) }
                }
            },
        ),
    )

    private fun read(title: String, lines: List<String>, yes: Pair<String, Map<String, Any>>? = null): Map<String, JsonElement> = buildMap {
        put("ok", JsonPrimitive(true))
        put("title", JsonPrimitive(title))
        put("lines", JsonArray(lines.map { JsonPrimitive(it) }))
        yes?.let { (label, op) ->
            put(
                "yes",
                buildJsonObject {
                    put("label", label)
                    put("do", json(op))
                    put("stamp", stamp(lines))
                },
            )
        }
    }

    private fun said(words: String): Map<String, JsonElement> = mapOf("ok" to JsonPrimitive(true), "said" to JsonPrimitive(words))

    private suspend fun find(run: String): WorkflowRun =
        runtime.liveSwarms.value.firstOrNull { it.run.id.value == run }?.run
            ?: requireNotNull(runtime.persistence.runs.get(WorkflowRunId(run))) { "There is no such swarm." }

    private fun live(run: String): LiveWorkflowPresentation =
        requireNotNull(runtime.liveSwarms.value.firstOrNull { it.run.id.value == run }) { "This swarm is not live here." }

    private val WorkflowRun.over: Boolean
        get() = status == WorkflowRunStatus.Completed || status == WorkflowRunStatus.Failed || status == WorkflowRunStatus.Cancelled

    private suspend fun names(run: WorkflowRun): Map<TaskDefinitionId, String> = tasks(run).associate { it.id to it.name }

    private suspend fun tasks(run: WorkflowRun) =
        (runtime.liveSwarms.value.firstOrNull { it.run.id == run.id }?.definition ?: run.definitionSnapshot ?: runtime.persistence.definitions.get(run.workflowDefinitionId))?.tasks.orEmpty()

    private fun top(): Map<String, JsonElement> = menu(
        "Do",
        listOfNotNull(
            plan?.let { Item("Read the plan that waits for you", op("plan")) },
            Item("Start from a goal", op("goal"), input = "What should be done?"),
            Item("Swarms", op("swarms")),
            Item("The queen's suggestions", op("suggestions")),
            Item("Bring in a project file", op("import"), input = "Full path of the .ive file"),
        ),
    )

    private suspend fun swarms(): Map<String, JsonElement> {
        val all = runtime.persistence.projects.all()
            .flatMap { project -> runtime.persistence.runs.byProject(project.id).map { project to it } }
            .sortedByDescending { it.second.createdAtEpochMillis }
            .take(SWARMS)
        return menu(
            "Swarms",
            all.map { (project, run) ->
                val archived = if (project.archivedAtEpochMillis != null) "  (archived)" else ""
                Item("${run.status.name}  ${run.objective.take(LABEL)}$archived", op("swarm", "run" to run.id.value))
            },
        )
    }

    private suspend fun swarm(id: String): Map<String, JsonElement> {
        val run = find(id)
        val archived = runtime.persistence.projects.get(run.projectId)?.archivedAtEpochMillis != null
        val of = "run" to run.id.value
        return menu(
            run.objective.take(LABEL),
            listOfNotNull(
                plan?.let { Item("Read the plan that waits for you", op("plan")) },
                Item("Read it", op("read-run", of)),
                Item("Creatures", op("creatures", of)),
                Item("Still missing", op("missing", of)),
                Item("Continue it with a new goal", op("continue", of), input = "What next?"),
                Item("Export its project to a file", op("export", of), input = "Full path of the new .ive file"),
                if (archived) {
                    Item("Bring its project back from the archive", op("archive", of, "on" to false))
                } else {
                    Item("Archive its project", op("archive", of, "on" to true), ask = "Put its project away? Nothing is deleted.")
                },
                Item("Start something else", op("open")),
            ),
        )
    }

    /** Plans and starts [text] in the background: a model is asked, and the plan a reviewer read waits for the keeper's yes. */
    private suspend fun goal(text: String, after: WorkflowRun?): Map<String, JsonElement> {
        val objective = text.trim()
        require(objective.isNotEmpty() && objective.length <= GOAL_MAX) { "A goal is needed (at most $GOAL_MAX characters)." }
        require(!planning) { "One goal is being planned already." }
        val project = after?.let { runtime.persistence.projects.get(it.projectId) }
        val name = project?.name ?: objective.lineSequence().first().take(LABEL)
        val parents = listOfNotNull(after?.id)
        planning = true
        engine.scope.launch {
            try {
                val planner = engine.planner
                // The key that reaches this could be had by another program: gates stay as for any outside start.
                if (planner == null) {
                    runtime.launchStarterWorkflow(
                        projectName = name,
                        objective = objective,
                        repository = project?.repository,
                        existingProject = project,
                        continuesWorkflowRunIds = parents,
                        objectiveProvenance = ContextProvenance.ExternalContent,
                    )
                } else {
                    runtime.launchOrchestratedWorkflow(
                        projectName = name,
                        objective = objective,
                        orchestrationRuntime = planner,
                        repository = project?.repository,
                        existingProject = project,
                        continuesWorkflowRunIds = parents,
                        planReviewer = engine.reviewer,
                        confirmPlan = { decision -> confirm(decision) },
                        objectiveProvenance = ContextProvenance.ExternalContent,
                    )
                }
                latest = "Done planning: see Swarms."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                latest = "It did not start: ${failure.message ?: failure.javaClass.simpleName}"
            } finally {
                planning = false
            }
        }
        return said("Planning. You will be told when there is something to read.")
    }

    private suspend fun confirm(decision: PlanDecision): Boolean {
        val waiting = Plan(decision)
        plan = waiting
        latest = "A plan waits for you. Press : to read it."
        return try {
            waiting.answer.await()
        } finally {
            plan = null
        }
    }

    private fun planLines(decision: PlanDecision): List<String> = buildList {
        add("Goal: ${decision.objective}")
        decision.outcome.plan.steps.forEach { step ->
            add("")
            add("${step.name} (${decision.roleNames[step.roleId] ?: step.roleId})")
            add(step.objective)
            if (step.dependsOn.isNotEmpty()) add("After: ${step.dependsOn.joinToString()}")
            if (step.requiresHumanApproval) add("Waits for your approval.")
        }
        decision.outcome.problem?.let {
            add("")
            add("${decision.reviewerName}: $it")
        }
        decision.outcome.objections.forEach { add("${decision.reviewerName} objected: $it") }
    }

    private fun readPlan(): Map<String, JsonElement> {
        val waiting = requireNotNull(plan) { "No plan waits." }
        val lines = planLines(waiting.decision) + listOf("", "y starts it. Esc leaves it waiting; \"Drop it\" is on the next line of the menu.")
        return read("Start this plan?", lines, "y start it" to op("plan-answer", "start" to true)) +
            ("no" to buildJsonObject {
                put("label", "n drop it")
                put("do", json(op("plan-answer", "start" to false)))
                put("stamp", stamp(lines))
            })
    }

    private fun answerPlan(start: Boolean, stamped: String): Map<String, JsonElement> {
        val waiting = requireNotNull(plan) { "No plan waits." }
        val lines = planLines(waiting.decision) + listOf("", "y starts it. Esc leaves it waiting; \"Drop it\" is on the next line of the menu.")
        require(stamp(lines) == stamped) { "The plan changed while you read it. Read it again." }
        plan = null
        require(waiting.answer.complete(start)) { "It was answered already." }
        return said(if (start) "Starting. Its steps still wait wherever they ask." else "Dropped. Nothing was started.")
    }

    private suspend fun whole(run: WorkflowRun): List<String> {
        val names = names(run)
        return buildList {
            add(run.objective)
            add("")
            add("Status: ${run.status.name}")
            run.taskRuns.forEach { (task, taskRun) -> add("${taskRun.status.name}  ${names[task] ?: task.value}") }
        }
    }

    private suspend fun creatures(run: WorkflowRun): Map<String, JsonElement> {
        val names = names(run)
        return menu(
            "Creatures",
            run.taskRuns.map { (task, taskRun) ->
                Item("${taskRun.status.name}  ${names[task] ?: task.value}", op("creature", "run" to run.id.value, "creature" to task.value))
            },
        )
    }

    private suspend fun creature(run: WorkflowRun, id: String): Map<String, JsonElement> {
        val task = requireNotNull(run.taskRuns[TaskDefinitionId(id)]) { "There is no such creature in it." }
        val definition = tasks(run).firstOrNull { it.id.value == id }
        val live = runtime.liveSwarms.value.any { it.run.id == run.id } && !run.over
        val of = arrayOf<Pair<String, Any>>("run" to run.id.value, "creature" to id)
        return menu(
            definition?.name ?: id,
            listOfNotNull(
                Item("Read everything", op("read", *of)),
                if (live && task.providerRunId != null && task.status in TALKS) {
                    Item("Say something to it", op("say", *of), input = "Your words")
                } else {
                    null
                },
                if (live && task.status == TaskRunStatus.Escalated) {
                    Item("It gave up: try it again...", op("escalated", *of, "retry" to true))
                } else {
                    null
                },
                if (live && task.status == TaskRunStatus.Escalated) {
                    Item("It gave up: stop it...", op("escalated", *of, "retry" to false))
                } else {
                    null
                },
                if (live && task.status == TaskRunStatus.AwaitingApproval && task.providerPlan != null) {
                    Item("Reject its plan...", op("reject", *of))
                } else {
                    null
                },
                if (live) {
                    Item("Rewind to here", op("rewind", *of), ask = "Run it and what follows it again, in this swarm?")
                } else {
                    null
                },
                Item("Run again from here, as a new swarm", op("rerun", *of), ask = "A swarm still going is stopped first. Go on?"),
                Item("Run again from here with a new objective", op("rerun", *of), input = "Its new objective (a swarm still going is stopped)"),
                Item("Give its output yourself", op("output", *of), input = "Its output (what follows runs again; a live swarm is stopped)"),
                if (live && definition != null) {
                    val label = if (definition.holdOutput) "Release its output" else "Hold its output"
                    Item(label, op("hold", *of, "on" to !definition.holdOutput))
                } else {
                    null
                },
            ),
        )
    }

    /** What a creature was asked and everything it left, uncut. */
    private suspend fun story(run: WorkflowRun, id: String): List<String> {
        val task = requireNotNull(run.taskRuns[TaskDefinitionId(id)]) { "There is no such creature in it." }
        val definition = tasks(run).firstOrNull { it.id.value == id }
        return buildList {
            add("${definition?.name ?: id}: ${task.status.name}, attempt ${task.attempt}")
            task.assignedRoleId?.let { add("Role: ${it.value}") }
            task.assignedProviderId?.let { add("Source: ${it.value}") }
            definition?.let {
                add("")
                add("Asked:")
                add(it.objective)
                it.acceptanceCriteria.forEach { done -> add("Done when: ${done.description}") }
            }
            task.providerPlan?.let {
                add("")
                add("Its plan:")
                add(it)
            }
            task.progressMessage?.let { add(it) }
            task.blockingReason?.let { add("Waits: ${it.message}") }
            task.keeperQuestion?.let {
                add("")
                add("It asked you:")
                add(it)
            }
            task.artifacts.forEach { artifact ->
                add("")
                add(artifact.label + artifact.uri?.let { " ($it)" }.orEmpty())
                artifact.textContent?.let { text -> add(text) }
            }
        }
    }

    private suspend fun say(run: String, creature: String, text: String): Map<String, JsonElement> {
        require(text.isNotBlank()) { "Say something." }
        runtime.switchToRun(live(run).run.id)
        return when (val result = runtime.messageTask(TaskDefinitionId(creature), text)) {
            ProviderActionResult.Accepted -> said("Sent.")
            is ProviderActionResult.Rejected -> throw IllegalArgumentException(result.reason)
        }
    }

    /**
     * Retrying or stopping a creature that gave up, or rejecting a plan: first all there is to read about it, then, with the [stamped] of
     * exactly that, the act.
     */
    private suspend fun decision(kind: String, named: JsonObject, run: String, creature: String, stamped: String?): Map<String, JsonElement> {
        val swarm = live(run)
        val id = TaskDefinitionId(creature)
        val task = requireNotNull(swarm.run.taskRuns[id]) { "There is no such creature in it." }
        val retry = named.flag("retry")
        val reject = kind == "reject"
        require(task.status == if (reject) TaskRunStatus.AwaitingApproval else TaskRunStatus.Escalated) { "It no longer waits for you." }
        val heading = when {
            reject -> "Reject this plan?"
            retry -> "Try this creature again?"
            else -> "Stop this creature?"
        }
        // The approval's own heading gives way to this one.
        val lines = listOf(heading, "") + describe(swarm, task).drop(2) + task.artifacts.mapNotNull { it.textContent }
        if (stamped == null) {
            val again = if (reject) op("reject-yes", "run" to run, "creature" to creature)
            else op("escalated-yes", "run" to run, "creature" to creature, "retry" to retry)
            return read(heading, lines, "y yes" to again)
        }
        require(stamp(lines) == stamped) { "It changed while you read it. Open it again." }
        runtime.switchToRun(swarm.run.id)
        val planner = engine.planner
        when {
            reject -> runtime.rejectPlan(id)
            retry && planner != null -> {
                // A model repairs the plan first, which takes longer than the line waits.
                engine.scope.launch {
                    try {
                        runtime.repairFailureEscalation(taskDefinitionId = id, orchestrationRuntime = planner)
                        latest = "The creature is being tried again."
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        latest = "It could not be retried: ${failure.message ?: failure.javaClass.simpleName}"
                    }
                }
                return said("Working out the retry.")
            }
            else -> runtime.decideFailureEscalation(
                taskDefinitionId = id,
                approved = retry,
                note = if (retry) "Retry approved at the terminal" else "Stopped at the terminal",
            )
        }
        return said(if (reject) "Rejected." else if (retry) "It is tried again." else "Stopped.")
    }

    private suspend fun missing(run: WorkflowRun): Map<String, JsonElement> {
        val blockers = runtime.blockersOf(run.id)
        val of = "run" to run.id.value
        return menu(
            "Still missing",
            blockers.map { Item("${it.state.name}  ${it.sentence}", op("blocker", of, "id" to it.id)) } +
                Item("Add something this swarm still needs", op("missing-add", of), input = "What is missing?"),
        )
    }

    private suspend fun blocker(run: String, id: String): Map<String, JsonElement> {
        val blocker = requireNotNull(runtime.blockersOf(find(run).id).firstOrNull { it.id == id }) { "It is no longer listed." }
        val of = arrayOf<Pair<String, Any>>("run" to run, "id" to id)
        return menu(
            blocker.sentence,
            listOf(
                Item("Give a creature the work", op("assign", *of)),
                Item("Mark it done", op("settle", *of, "done" to true)),
                Item("Drop it: it is not needed", op("settle", *of, "done" to false)),
            ),
        )
    }

    private suspend fun export(run: WorkflowRun, path: String): Map<String, JsonElement> {
        val file = File(path.trim())
        require(file.isAbsolute) { "It needs a full path." }
        require(!file.exists()) { "Something is there already." }
        runtime.switchToRun(run.id)
        val export = requireNotNull(runtime.exportCurrentProjectFile()) { "This engine could not export it." }
        require(export.projectId == run.projectId.value) { "Another swarm came on show; try again." }
        file.writeText(export.content)
        return said("Written to ${file.path}")
    }

    private fun importLines(file: File): List<String> {
        require(file.isAbsolute && file.isFile) { "It needs the full path of a project file." }
        require(file.length() <= IMPORT_MAX) { "That file is too large." }
        val held = runtime.describeProjectFile(file.name, file.readText())
        return listOf(
            "Project: ${held.projectName}",
            if (held.trust == BundleTrust.ThisDevice) {
                "Signed by this computer and unchanged."
            } else {
                "Not signed by this computer. What is in it will be read by agents: bring in only a file you trust."
            },
            "File: ${file.path}",
            // Ties a yes to these bytes, not only to the name.
            "Contents: ${stamp(listOf(held.content))}",
        )
    }

    private fun readImport(path: String): Map<String, JsonElement> {
        val file = File(path.trim())
        return read("Bring this project in?", importLines(file), "y bring it in" to op("import-yes", "path" to file.path))
    }

    private suspend fun bringIn(path: String, stamped: String): Map<String, JsonElement> {
        val file = File(path)
        require(stamp(importLines(file)) == stamped) { "The file changed while you read it." }
        val project = runtime.importProjectFile(file.readText())
        return said("Brought in: ${project.name}")
    }

    private suspend fun suggestions(): Map<String, JsonElement> {
        val open = runtime.openQueenSuggestions()
        return menu(
            if (open.isEmpty()) "She suggests nothing now" else "The queen's suggestions",
            open.map { Item(it.summary, op("suggestion", "id" to it.id)) },
        )
    }

    private suspend fun suggestionLines(id: String): List<String> {
        val it = requireNotNull(runtime.openQueenSuggestions().firstOrNull { row -> row.id == id }) { "It no longer waits." }
        return listOf(it.summary, "", "Changes: ${it.target}", it.newText, "", "Expected: ${it.expectedEffect}", "To undo: ${it.undo}")
    }

    private suspend fun suggestion(id: String): Map<String, JsonElement> = menu(
        suggestionLines(id).first(),
        listOf(
            Item("Read it, then accept it...", op("suggestion-read", "id" to id)),
            Item("Dismiss it", op("dismiss", "id" to id), ask = "Dismiss this suggestion?"),
        ),
    )

    private suspend fun readSuggestion(id: String): Map<String, JsonElement> =
        read("Accept this?", suggestionLines(id), "y accept" to op("suggestion-yes", "id" to id))

    private companion object {
        /** Swarms offered, newest first. */
        const val SWARMS = 60
        const val LABEL = 60
        const val GOAL_MAX = 20_000
        const val IMPORT_MAX = 64L * 1024 * 1024

        /** Where a creature has a session that takes words. */
        val TALKS = setOf(TaskRunStatus.Planning, TaskRunStatus.AwaitingApproval, TaskRunStatus.Running, TaskRunStatus.Verifying)
    }
}
