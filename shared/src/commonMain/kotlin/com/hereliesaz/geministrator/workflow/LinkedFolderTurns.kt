package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.hereliesaz.geministrator.persistence.WorkflowRunRepository
import com.hereliesaz.geministrator.withPlatformLock
import com.russhwolf.settings.Settings

/**
 * Which live run has the turn in each linked repository folder. Agents work in copies of their own, but a Git step such as
 * `create-branch`, `add-all` or `commit` works on the folder itself and the branch checked out there, and what one such step leaves is
 * what the run's next one goes on from. So the first run to reach one keeps the folder until it ends, and such steps of another run
 * wait (parked, as for an integration that is not there). Kept in the settings, so a restart does not hand the folder to another run.
 */
class LinkedFolderTurns(settings: Settings, private val runs: WorkflowRunRepository) {
    private val store = ChunkedStringSettings.unbounded(settings)
    private var holders: Map<String, WorkflowRunId> = store.getStringOrNull(KEY).orEmpty().lines()
        .mapNotNull { line -> line.split('\t', limit = 2).takeIf { it.size == 2 }?.let { (run, folder) -> folder to WorkflowRunId(run) } }
        .toMap()

    /** The steps of [run] that are about to work in the linked folder while another run has it. Takes the folder for [run] when it is free. */
    suspend fun waiting(project: Project, definition: WorkflowDefinition, run: WorkflowRun): Set<TaskDefinitionId> {
        val folder = project.repository?.takeIf { it.source == RepositorySource.Local }?.localPath?.trim()?.trimEnd('/', '\\')
            ?.takeIf(String::isNotEmpty) ?: return emptySet()
        val tasks = definition.tasks.associateBy { it.id }
        val starting = run.taskRuns.filter { (id, taskRun) ->
            taskRun.externalRunId == null &&
                (taskRun.status == TaskRunStatus.Ready || taskRun.status == TaskRunStatus.Retrying ||
                    taskRun.blockingReason?.code == WorkflowRunFactory.EXECUTOR_INTEGRATION_UNAVAILABLE) &&
                worksInLinkedFolder(taskRun.executor ?: tasks[id]?.effectiveExecutor())
        }.keys
        if (starting.isEmpty()) return emptySet()
        val owner = topRunOf(run)
        val mine = withPlatformLock(this) {
            if (folder !in holders) keep(holders + (folder to owner))
            holders[folder] == owner
        }
        return if (mine) emptySet() else starting
    }

    /** [runId] has ended: what waited for its folder may go on. */
    fun release(runId: WorkflowRunId) = releaseIf { it == runId }

    /** Gives back the folders of every run that is not in [live] (the runs that go on after a restart). */
    fun keepOnly(live: Set<WorkflowRunId>) = releaseIf { it !in live }

    private fun releaseIf(ended: (WorkflowRunId) -> Boolean) {
        withPlatformLock(this) {
            val left = holders.filterValues { !ended(it) }
            if (left.size != holders.size) keep(left)
        }
    }

    private fun keep(next: Map<String, WorkflowRunId>) {
        holders = next
        store.putString(KEY, next.entries.joinToString("\n") { (folder, run) -> "${run.value}\t$folder" })
    }

    /** A nested run works in its parent's turn. */
    private suspend fun topRunOf(run: WorkflowRun): WorkflowRunId {
        var at = run
        while (WorkflowRunNestedWorkflowClient.nestingDepth(at.id) > 0) {
            at = at.parentWorkflowRunIds.firstOrNull()?.let { runs.get(it) } ?: return at.id
        }
        return at.id
    }

    private companion object {
        const val KEY = "runtime.linked-folder-turns"
    }
}

/** Whether [executor] is a Git step that reads or changes the branch checked out in the linked folder, or its files. */
internal fun worksInLinkedFolder(executor: TaskExecutor?): Boolean {
    val operation = (executor as? TaskExecutor.RepositoryOperation)?.operation ?: return false
    // One that cannot be read fails when it is started, with its own reason.
    val parsed = try {
        LocalGitOperation.parse(operation)
    } catch (_: Exception) {
        return false
    }
    return when (parsed) {
        LocalGitOperation.Pull, LocalGitOperation.AddAll, LocalGitOperation.Push,
        is LocalGitOperation.Checkout, is LocalGitOperation.CreateBranch, is LocalGitOperation.Commit,
        is LocalGitOperation.EntireTrail,
        -> true
        is LocalGitOperation.Export -> parsed.branch == null
        LocalGitOperation.Status, LocalGitOperation.Fetch, is LocalGitOperation.WorktreeBranch,
        is LocalGitOperation.PushSetUpstream, is LocalGitOperation.EntireMirror,
        -> false
    }
}
