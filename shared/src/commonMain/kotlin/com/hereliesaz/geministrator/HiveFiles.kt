package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.WorkflowRun

/** One file of a hive: [added] by the keeper to its goal, or made by one of its creatures. */
internal data class HiveFile(
    val key: String,
    val name: String,
    val hive: String,
    val added: Boolean,
    val text: String?,
    val uri: String? = null,
    val image: Boolean = false,
)

/** Every file of [runs], in their order; the same added file on two runs is listed once. */
internal fun hiveFiles(runs: List<Pair<Project, WorkflowRun>>): List<HiveFile> {
    val added = runs.flatMap { (project, run) ->
        PromptAttachments.parse(run.objective).mapIndexed { index, file ->
            HiveFile("${run.id.value}-added-$index", file.name, project.name, true, file.text, image = file.image)
        }
    }.distinctBy { it.name to it.text }
    val made = runs.flatMap { (project, run) ->
        run.taskRuns.values.flatMap { it.artifacts }.sortedByDescending { it.createdAtEpochMillis }.map { artifact ->
            HiveFile(artifact.id.value, artifact.label, project.name, false, artifact.textContent, artifact.uri)
        }
    }
    return added + made
}
