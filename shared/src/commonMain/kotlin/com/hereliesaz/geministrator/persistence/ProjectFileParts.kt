package com.hereliesaz.geministrator.persistence

import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.aiveBuiltInRoles
import com.hereliesaz.geministrator.workflow.isTerminal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.hereliesaz.geministrator.domain.isRoleCollectionMarkerId
import com.hereliesaz.geministrator.workflow.BundleTrust

/**
 * What a `.ive` file holds, read and checked but not brought in, so the keeper can choose ([ProjectFileChoice]). [encoded] is the file itself, its
 * signature included, and [trust] what that signature is worth here.
 * [newRoles] counts the roles this device does not have; the others stay as they are here.
 */
class ProjectFilePreview(val encoded: String, val projectName: String, val hives: List<ProjectFileHive>, val newRoles: Int, val trust: BundleTrust)

/** One hive in the file: how many of its past runs are new here, and whether this device already has the hive. */
class ProjectFileHive(val id: String, val name: String, val pastRuns: Int, val here: Boolean)

/**
 * The parts of a project file to bring in: [hives] by id (each brings the hives it runs inside itself and the roles it names), their
 * [pastRuns], and [everyRole] in the file or only those the hives name.
 */
data class ProjectFileChoice(val hives: Set<String>, val pastRuns: Boolean, val everyRole: Boolean)

/** The file's contents set beside what is [here]. */
internal fun PersistenceSnapshot.previewBeside(here: PersistenceIds, encoded: String, trust: BundleTrust): ProjectFilePreview = ProjectFilePreview(
    encoded = encoded,
    projectName = projects.single().name,
    hives = definitions.map { hive ->
        ProjectFileHive(
            hive.id.value, hive.name,
            pastRuns = runs.count { it.workflowDefinitionId == hive.id && it.id.value !in here.runs },
            here = hive.id.value in here.definitions,
        )
    },
    newRoles = roles.count { role -> role.id.value !in here.roles && !isRoleCollectionMarkerId(role.id.value) && aiveBuiltInRoles.none { it.id == role.id } },
    trust = trust,
)

/** The ids of the hives, runs and roles this device has. */
internal class PersistenceIds(val definitions: Set<String>, val runs: Set<String>, val roles: Set<String>)

/**
 * What an import writes beside [here]. With no [choice] (the file taken at the first start) it is the whole file. With one it is the chosen
 * parts, and whatever this device already has stays as it is: its project, hives and runs are never replaced by the file's. A past run of a
 * hive that differs here carries the file's own checked hive, so it is drawn as it ran.
 */
internal fun PersistenceSnapshot.partsToImport(choice: ProjectFileChoice?, here: PersistenceSnapshot, json: Json): PersistenceSnapshot {
    if (choice == null) return copy(roles = quarantineImportedRoles(here.roles, roles))
    val inFile = definitions.associateBy { it.id }
    val chosen = linkedSetOf<WorkflowDefinitionId>()
    val waiting = ArrayDeque(definitions.map { it.id }.filter { it.value in choice.hives })
    while (waiting.isNotEmpty()) {
        val id = waiting.removeFirst()
        val hive = inFile[id] ?: continue
        if (chosen.add(id)) waiting.addAll(hive.tasks.mapNotNull { it.executor?.nestedWorkflowDefinitionId() })
    }
    val hives = chosen.map(inFile::getValue)
    val hivesHere = here.definitions.associateBy { it.id }
    val runsHere = here.runs.mapTo(hashSetOf()) { it.id }
    val past = if (!choice.pastRuns) emptyList() else runs
        // The import has already stopped every run that was going; one that says otherwise is not history.
        .filter { it.workflowDefinitionId in chosen && it.id !in runsHere && it.status.isTerminal() }
        .map { run ->
            val saved = inFile.getValue(run.workflowDefinitionId)
            val own = hivesHere[run.workflowDefinitionId]
            if (own == null || own == saved) run else run.copy(definitionSnapshot = saved)
        }
    val runIds = past.mapTo(hashSetOf()) { it.id }
    val taskRunIds = past.flatMap { it.taskRuns.values }.mapTo(hashSetOf()) { it.id }
    val named = hives.flatMapTo(hashSetOf<String>()) { stringsIn(json.encodeToJsonElement(WorkflowDefinition.serializer(), it)) }
    return copy(
        projects = projects.filter { project -> here.projects.none { it.id == project.id } },
        definitions = hives.filter { it.id !in hivesHere },
        runs = past,
        events = events.filter { it.workflowRunId in runIds },
        roles = quarantineImportedRoles(here.roles, roles.filter { (choice.everyRole || it.id.value in named) && !isRoleCollectionMarkerId(it.id.value) }),
        artifacts = artifacts.filter { it.taskRunId in taskRunIds },
        approvalGates = approvalGates.filter { it.workflowRunId in runIds },
    )
}

/** Every text in [element]: a hive names its roles in many of its policies, and a role's id is one of these wherever it stands. */
private fun stringsIn(element: JsonElement): Set<String> = when (element) {
    is JsonObject -> element.values.flatMapTo(hashSetOf<String>()) { stringsIn(it) }
    is JsonArray -> element.flatMapTo(hashSetOf<String>()) { stringsIn(it) }
    is JsonPrimitive -> if (element.isString) setOf(element.content) else emptySet()
}
