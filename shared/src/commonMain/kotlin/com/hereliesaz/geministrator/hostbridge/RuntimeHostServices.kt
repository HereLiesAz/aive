package com.hereliesaz.geministrator.hostbridge

import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.control.ControlErrorCode
import com.hereliesaz.geministrator.control.ControlException
import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.activeRoles
import com.hereliesaz.geministrator.domain.resolveRoleCollection
import com.hereliesaz.geministrator.workflow.MUTATING_CAPABILITIES
import com.hereliesaz.geministrator.workflow.schedule.ScheduleCadence
import com.hereliesaz.geministrator.workflow.schedule.WorkflowSchedule
import com.hereliesaz.geministrator.workflow.schedule.WorkflowScheduleStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The parts of [HostServices] that come from the app's own runtime and schedule store, so every host (the desktop app and the headless
 * engine) gets the same behaviour. Each function builds one lambda; none reads a key, decides a gate or starts a swarm.
 */
object RuntimeHostServices {
    /** Switched-on roles with whether they may change things (a repository, a pull request, a command), as [com.hereliesaz.geministrator.control.RuntimeControlHost] judges it. */
    fun roles(runtime: () -> ApplicationRuntime?): suspend () -> List<HostRoleView> = {
        val r = runtime()
        if (r == null) emptyList() else activeRoles(resolveRoleCollection(r.persistence.roles.all())).map {
            HostRoleView(
                id = it.id.value,
                name = it.name,
                description = it.description,
                enabled = it.enabled,
                runsAsAgent = it.executionSource == RoleExecutionSource.Agent,
                mayChangeThings = it.capabilitiesRequired.any { c -> c in MUTATING_CAPABILITIES },
            )
        }
    }

    fun hiveExists(runtime: () -> ApplicationRuntime?): suspend (String) -> Boolean = { id ->
        runtime()?.persistence?.definitions?.get(WorkflowDefinitionId(id)) != null
    }

    /** The collective, for joined sessions. Before the app has finished starting it says so rather than losing the question. */
    fun conversations(runtime: () -> ApplicationRuntime?): SessionConversations = object : SessionConversations {
        private fun dialogues() = runtime()?.sessionDialogues
            ?: throw ControlException(ControlErrorCode.Unavailable, "The app has not finished starting; try again shortly")

        override suspend fun ask(sessionId: String, askedBy: String, question: String) = dialogues().ask(sessionId, askedBy, question)
        override suspend fun latest(sessionId: String) = dialogues().latest(sessionId)
    }

    /** Linked repositories: one entry per project that has one. The id is the project's id. Read-only. */
    fun repositories(runtime: () -> ApplicationRuntime?): suspend () -> List<JsonObject> = {
        runtime()?.persistence?.projects?.all().orEmpty().filter { it.repository != null }.map { repositoryJson(it.id.value, it.name, it.repository!!) }
    }

    /** One linked repository, with what [local] says about its working copy when it has one on this computer. */
    fun repositoryStatus(runtime: () -> ApplicationRuntime?, local: (suspend (path: String) -> JsonObject?)?): suspend (String) -> JsonObject? = { id ->
        val project = runtime()?.persistence?.projects?.all().orEmpty().firstOrNull { it.id.value == id && it.repository != null }
        project?.let { p ->
            val repo = p.repository!!
            val base = repositoryJson(p.id.value, p.name, repo)
            val path = repo.localPath
            val extra = if (path != null && local != null) local(path) else null
            if (extra == null) base else JsonObject(base + extra)
        }
    }

    private fun repositoryJson(id: String, projectName: String, repo: com.hereliesaz.geministrator.domain.RepositoryRef): JsonObject = buildJsonObject {
        put("id", id)
        put("name", "${repo.owner}/${repo.name}")
        put("neighborhood", projectName)
        put("source", repo.source.name)
        repo.defaultBranch?.let { put("defaultBranch", it) }
        put("hasCopyOnThisComputer", repo.localPath != null)
    }

    fun schedules(store: WorkflowScheduleStore): suspend () -> List<JsonObject> = {
        store.all().map { s ->
            buildJsonObject {
                put("id", s.id)
                put("name", s.name)
                put("swarm", s.workflowId)
                put("on", s.enabled)
                put("when", describe(s.cadence))
                put("objective", s.objective.take(300))
                s.lastNote?.let { put("lastNote", it.take(200)) }
            }
        }
    }

    /**
     * Applies a schedule change the person allowed. A new schedule is made **switched off** and with the swarm's evidence flag set, which
     * is what makes its objective count as outside text for the context-taint rule (a step that could change something waits for a person).
     * A change never touches whether the schedule is on, and clears a pending "run now".
     */
    fun applySchedule(store: WorkflowScheduleStore, now: () -> Long, newId: () -> String): suspend (HostScheduleSpec) -> String = { spec ->
        val id = spec.scheduleId
        if (id == null) {
            val schedule = WorkflowSchedule(
                id = "host-" + newId(),
                workflowId = requireNotNull(spec.hiveId) { "A new schedule needs a swarm" },
                name = requireNotNull(spec.name) { "A new schedule needs a name" },
                objective = requireNotNull(spec.objective) { "A new schedule needs an objective" },
                cadence = requireNotNull(spec.cadence) { "A new schedule needs a time" },
                enabled = false,
                withEvidence = true,
                createdAtEpochMillis = now(),
                lastNote = "Made from a host's request that you allowed. It is switched off until you turn it on.",
            )
            store.put(schedule)
            "The schedule \u201C${schedule.name}\u201D was made and is switched off. Turn it on in Schedules when you want it."
        } else {
            val changed = store.update(id) { s ->
                s.copy(
                    name = spec.name ?: s.name,
                    objective = spec.objective ?: s.objective,
                    cadence = spec.cadence ?: s.cadence,
                    withEvidence = if (spec.objective != null) true else s.withEvidence,
                    runNowRequested = false,
                    lastNote = "Changed from a host's request that you allowed.",
                )
            }
            if (changed == null) throw IllegalStateException("The schedule is gone") else "The schedule \u201C${changed.name}\u201D was changed. It stays switched ${if (changed.enabled) "on" else "off"}."
        }
    }

    private fun describe(c: ScheduleCadence): String = when (c.kind) {
        ScheduleCadence.Kind.EveryHours -> "every ${c.everyHours} hours"
        ScheduleCadence.Kind.Daily -> "daily at hour ${c.hourUtc}"
        ScheduleCadence.Kind.Weekly -> "weekly, day ${c.dayOfWeek}, hour ${c.hourUtc}"
    }
}
