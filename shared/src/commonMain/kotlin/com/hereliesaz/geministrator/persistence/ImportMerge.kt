package com.hereliesaz.geministrator.persistence

import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.aiveBuiltInRoles
import com.hereliesaz.geministrator.domain.contentMark
import com.hereliesaz.geministrator.domain.isRoleCollectionMarkerId
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.workflow.ApprovalGate
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * An import never replaces anything. A record that matches what is here is discarded; a new one is added; an altered one is added
 * beside the one that is here, under an id of its own. That id carries a mark of the record's content, so bringing the same file in
 * again finds the copy and adds nothing.
 */

/** What an import writes: only records whose ids are not held. */
internal class ImportAdditions(val records: PersistenceSnapshot, private val projects: Map<String, String>) {
    /** The id [project] of the file is known by here once it is in. */
    fun landed(project: ProjectId): ProjectId = projects[project.value]?.let(::ProjectId) ?: project
}

/** [id] as the copy of it that holds [content]. */
private fun copyId(id: String, content: String): String = "$id~${contentMark(content)}"

/**
 * What [written] (a document's records, as it says them) adds beside [held]. [arriving] is the same records as they may be stored
 * (a file from someone else is quarantined first): what is added is taken from it, and a record matches what is held in either form.
 */
internal fun additionsBeside(
    written: PersistenceSnapshot,
    held: PersistenceSnapshot,
    arriving: PersistenceSnapshot = written,
    json: Json = SettingsWorkflowPersistence.defaultJson,
): ImportAdditions {
    // A hive is what its swarms are put into: one already here stays as it is. Another that only shares its id (made before ids
    // could not collide) is told apart by when it was made, and comes in under its own.
    val heldProjects = held.projects.associateBy { it.id.value }
    val arrivingProjects = arriving.projects.associateBy { it.id.value }
    val projectIds = HashMap<String, String>()
    val projects = mutableListOf<Project>()
    written.projects.forEach { theirs ->
        val landing = arrivingProjects[theirs.id.value] ?: return@forEach
        val mine = heldProjects[theirs.id.value]
        if (mine == null) {
            projects += landing
        } else if (mine.createdAtEpochMillis != theirs.createdAtEpochMillis) {
            val id = copyId(theirs.id.value, theirs.createdAtEpochMillis.toString())
            projectIds[theirs.id.value] = id
            if (id !in heldProjects) projects += landing.copy(id = ProjectId(id))
        }
    }

    // Saved swarms. A copy's id is followed by whatever nests it, so which ones differ is settled before any is rewritten.
    val heldDefinitions = held.definitions.associateBy { it.id.value }
    val arrivingDefinitions = arriving.definitions.associateBy { it.id.value }
    val definitionIds = HashMap<String, String>()
    written.definitions.forEach { theirs ->
        val mine = heldDefinitions[theirs.id.value] ?: return@forEach
        if (mine != theirs && mine != arrivingDefinitions[theirs.id.value]) {
            definitionIds[theirs.id.value] = copyId(theirs.id.value, json.encodeToString(WorkflowDefinition.serializer(), theirs))
        }
    }
    fun relinked(definition: WorkflowDefinition): WorkflowDefinition = definition.renamed(
        WorkflowDefinition.serializer(), json, byKey = mapOf("workflowDefinitionId" to definitionIds),
    )
    // One that only differs because a swarm it nests was copied on an earlier import is not altered.
    do {
        val same = definitionIds.keys.filter { id ->
            heldDefinitions.getValue(id) == arrivingDefinitions[id]?.let(::relinked)
        }
        same.forEach(definitionIds::remove)
    } while (same.isNotEmpty())
    val definitions = written.definitions.mapNotNull { theirs ->
        val landing = arrivingDefinitions[theirs.id.value] ?: return@mapNotNull null
        val id = definitionIds[theirs.id.value]
        when {
            theirs.id.value !in heldDefinitions -> relinked(landing)
            id != null && id !in heldDefinitions -> relinked(landing).copy(id = WorkflowDefinitionId(id))
            else -> null
        }
    }

    // Past and present swarms, each with its events, artifacts and gates.
    val heldRuns = held.runs.associateBy { it.id.value }
    val arrivingRuns = arriving.runs.associateBy { it.id.value }
    val links = mapOf("workflowDefinitionId" to definitionIds, "projectId" to projectIds)
    val heldParts = RunIndex(held)
    val writtenParts = RunIndex(written)
    val arrivingParts = RunIndex(arriving)
    val runs = mutableListOf<WorkflowRun>()
    val events = mutableListOf<WorkflowEvent>()
    val artifacts = mutableListOf<ArtifactRef>()
    val gates = mutableListOf<ApprovalGate>()
    fun add(bundle: RunBundle) {
        runs += bundle.run
        events += bundle.events
        artifacts += bundle.artifacts
        gates += bundle.gates
    }
    written.runs.forEach { theirs ->
        val landing = arrivingRuns[theirs.id.value] ?: return@forEach
        val relinked = arrivingParts.of(landing).renamed(json, byKey = links)
        val mine = heldRuns[theirs.id.value]
        if (mine == null) {
            add(relinked)
            return@forEach
        }
        val kept = heldParts.of(mine)
        val matches = kept.holds(writtenParts.of(theirs)) || kept.holds(arrivingParts.of(landing)) || kept.holds(relinked)
        if (matches) return@forEach
        // Altered: a copy of the swarm, every id of its own, and stopped so that nothing runs twice.
        val whole = writtenParts.of(theirs)
        val mark = contentMark(
            json.encodeToString(
                PersistenceSnapshot.serializer(),
                PersistenceSnapshot(runs = listOf(whole.run), events = whole.events, artifacts = whole.artifacts, approvalGates = whole.gates),
            ),
        )
        fun own(id: String): String = "$id~$mark"
        if (own(theirs.id.value) in heldRuns) return@forEach
        val source = arrivingParts.of(landing)
        val ids = buildList {
            add(source.run.id.value)
            (source.run.taskRuns.values + source.run.earlierAttempts).forEach { task -> add(task.id.value); task.artifacts.forEach { add(it.id.value) } }
            source.artifacts.forEach { add(it.id.value) }
            source.gates.forEach { add(it.id.value) }
        }.associateWith(::own)
        add(source.stopped().renamed(json, exact = ids, byKey = links))
    }

    // Records that belong to no swarm in the document come along when nothing here is them.
    val writtenRunIds = written.runs.mapTo(hashSetOf()) { it.id }
    val writtenTaskRunIds = written.runs.flatMap { it.taskRuns.values + it.earlierAttempts }.mapTo(hashSetOf()) { it.id }
    val heldEvents = held.events.toHashSet()
    val heldArtifactIds = held.artifacts.mapTo(hashSetOf()) { it.id }
    val heldGateIds = held.approvalGates.mapTo(hashSetOf()) { it.id }
    events += arriving.events.filter { it.workflowRunId !in writtenRunIds && it !in heldEvents }
    artifacts += arriving.artifacts.filter { it.taskRunId !in writtenTaskRunIds && it.id !in heldArtifactIds }
    gates += arriving.approvalGates.filter { it.workflowRunId !in writtenRunIds && it.id !in heldGateIds }

    // Roles. A role that is here (or built in) is never written over; an altered one comes in switched off, under its own id.
    val heldRoles = held.roles.associateBy { it.id.value }
    val builtIns = aiveBuiltInRoles.associateBy { it.id.value }
    val arrivingRoles = arriving.roles.associateBy { it.id.value }
    val roles = written.roles.mapNotNull { theirs ->
        val id = theirs.id.value
        // A built-in one is here whether or not it has been stored.
        val here: RoleDefinition = heldRoles[id] ?: builtIns[id] ?: return@mapNotNull arrivingRoles[id]
        if (isRoleCollectionMarkerId(id) || here.copy(enabled = theirs.enabled, dormant = theirs.dormant) == theirs) return@mapNotNull null
        val copy = copyId(id, json.encodeToString(RoleDefinition.serializer(), theirs))
        if (copy in heldRoles) null else theirs.copy(id = RoleDefinitionId(copy), enabled = false, dormant = false)
    }

    return ImportAdditions(
        PersistenceSnapshot(
            version = written.version,
            projects = projects,
            definitions = definitions,
            runs = runs,
            events = events,
            roles = roles,
            artifacts = artifacts,
            approvalGates = gates,
        ),
        projectIds,
    )
}

/** A swarm and what was recorded of it. */
private class RunBundle(
    val run: WorkflowRun,
    val events: List<WorkflowEvent>,
    val artifacts: List<ArtifactRef>,
    val gates: List<ApprovalGate>,
) {
    /** True when everything [other] says of the swarm is already so here. */
    fun holds(other: RunBundle): Boolean =
        run.copy(definitionSnapshot = null) == other.run.copy(definitionSnapshot = null) &&
            events.toHashSet().containsAll(other.events) &&
            artifacts.toHashSet().containsAll(other.artifacts) &&
            gates.mapTo(hashSetOf()) { it.undated() }.containsAll(other.gates.map { it.undated() })

    fun stopped(): RunBundle = RunBundle(
        run.stoppedByImport(),
        events,
        artifacts,
        gates.map { it.stoppedByImport(run.updatedAtEpochMillis) },
    )

    /** The bundle with the ids in [exact] replaced wherever they stand, and those in [byKey] where a field of that name holds them. */
    fun renamed(json: Json, exact: Map<String, String> = emptyMap(), byKey: Map<String, Map<String, String>>): RunBundle = RunBundle(
        run.renamed(WorkflowRun.serializer(), json, exact, byKey),
        events.map { it.renamed(WorkflowEvent.serializer(), json, exact, byKey) },
        artifacts.map { it.renamed(ArtifactRef.serializer(), json, exact, byKey) },
        gates.map { it.renamed(ApprovalGate.serializer(), json, exact, byKey) },
    )
}

/** A gate the import itself turned down is dated by the file's save, so a later save of the same swarm dates it differently. */
private fun ApprovalGate.undated(): ApprovalGate =
    if (decisionNote == IMPORTED_REJECTION_NOTE) copy(decidedAtEpochMillis = null) else this

private class RunIndex(snapshot: PersistenceSnapshot) {
    private val events = snapshot.events.groupBy { it.workflowRunId }
    private val artifacts = snapshot.artifacts.groupBy { it.taskRunId }
    private val gates = snapshot.approvalGates.groupBy { it.workflowRunId }

    fun of(run: WorkflowRun): RunBundle = RunBundle(
        run,
        events[run.id].orEmpty(),
        (run.taskRuns.values + run.earlierAttempts).map { it.id }.distinct().flatMap { artifacts[it].orEmpty() },
        gates[run.id].orEmpty(),
    )
}

private fun <T> T.renamed(
    serializer: KSerializer<T>,
    json: Json,
    exact: Map<String, String> = emptyMap(),
    byKey: Map<String, Map<String, String>> = emptyMap(),
): T {
    if (exact.isEmpty() && byKey.values.all { it.isEmpty() }) return this
    return json.decodeFromJsonElement(serializer, json.encodeToJsonElement(serializer, this).renamed(null, exact, byKey))
}

/** [key] is the field this element stands in; an id is written as an object holding one `value`, which stands in its own field. */
private fun JsonElement.renamed(key: String?, exact: Map<String, String>, byKey: Map<String, Map<String, String>>): JsonElement = when (this) {
    is JsonObject -> JsonObject(mapValues { (name, value) -> value.renamed(if (name == "value") key else name, exact, byKey) })
    is JsonArray -> JsonArray(map { it.renamed(key, exact, byKey) })
    is JsonPrimitive -> if (isString) (byKey[key]?.get(content) ?: exact[content])?.let(::JsonPrimitive) ?: this else this
}
