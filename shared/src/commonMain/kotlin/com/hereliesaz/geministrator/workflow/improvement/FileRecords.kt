package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.workflow.CommitFileProposalOperation
import com.hereliesaz.geministrator.workflow.RepositoryFileProposal
import kotlinx.serialization.Serializable

/*
 * What swarms' own records show of the files they read and committed, so that a change taken back afterwards can be seen
 * (docs/Procedural-Ecosystem.md, section 4). Only swarms that went through the app's approved file proposals say anything.
 * What counts as taken back is in Rust (`review.doubted`). No file's text leaves this file: each is a number here.
 */

/** A file a commit replaced; equal numbers are equal texts. */
@Serializable
internal data class ChangedFile(val path: String, val before: Int, val after: Int)

/** What a swarm committed from an approved proposal. */
@Serializable
internal data class FileCommit(val runId: String, val repository: String, val files: List<ChangedFile>, val atEpochMillis: Long)

/** A file as a swarm read it from the repository ([read]), or as its commit wrote it. */
@Serializable
internal data class FileSeen(val repository: String, val path: String, val content: Int, val atEpochMillis: Long, val read: Boolean)

internal data class FileRecords(val commits: List<FileCommit> = emptyList(), val seen: List<FileSeen> = emptyList())

private val SNAPSHOT_OPERATIONS =
    setOf(RepositoryFileProposal.READ_CONTEXT_OPERATION, RepositoryFileProposal.DISCOVER_READ_OPERATION)

private fun RepositoryRef.fileKey(): String =
    listOf(source.name, owner, name, remoteUrl.orEmpty(), localPath.orEmpty(), defaultBranch.orEmpty()).joinToString("|")

private fun proposalOrNull(text: String?): RepositoryFileProposal? =
    text?.let { runCatching { RepositoryFileProposal.parse(it) }.getOrNull() }

/** The files read and committed by [runs], each with the definition it followed. */
internal fun fileRecords(runs: List<Pair<WorkflowRun, WorkflowDefinition>>): FileRecords {
    val contents = HashMap<String, Int>()
    fun number(text: String): Int = contents.getOrPut(text) { contents.size }
    val commits = mutableListOf<FileCommit>()
    val seen = mutableListOf<FileSeen>()
    for ((run, definition) in runs) {
        val repository = run.repositorySnapshot?.fileKey() ?: continue
        val artifacts = run.taskRuns.values.filter { it.status == TaskRunStatus.Completed }.flatMap { it.artifacts }
        for (snapshot in artifacts.filter { it.metadata["operation"] in SNAPSHOT_OPERATIONS }) {
            val files = proposalOrNull(snapshot.textContent)?.files.orEmpty()
            files.filter { it.expectedBlob != null }.forEach {
                seen += FileSeen(repository, it.path, number(it.content), snapshot.createdAtEpochMillis, read = true)
            }
        }
        for (task in definition.tasks) {
            val operation = (task.executor as? TaskExecutor.RepositoryOperation)?.operation ?: continue
            if (!operation.startsWith(CommitFileProposalOperation.PREFIX)) continue
            val committed = run.taskRuns[task.id]?.takeIf { it.status == TaskRunStatus.Completed }?.artifacts?.firstOrNull() ?: continue
            val producer = runCatching { CommitFileProposalOperation.parse(operation).producer }.getOrNull() ?: continue
            val proposal = proposalOrNull(
                run.taskRuns[producer]?.artifacts?.singleOrNull { it.kind == ArtifactKind.CodeChange }?.textContent,
            ) ?: continue
            val source = definition.tasks.firstOrNull { it.id == producer } ?: continue
            val before = source.dependsOn.flatMap { run.taskRuns[it]?.artifacts.orEmpty() }
                .filter { it.metadata["operation"] in SNAPSHOT_OPERATIONS }
                .flatMap { proposalOrNull(it.textContent)?.files.orEmpty() }
                .associateBy { it.path }
            val changed = proposal.files.mapNotNull { file ->
                val held = before[file.path]?.takeIf { it.expectedBlob != null } ?: return@mapNotNull null
                ChangedFile(file.path, number(held.content), number(file.content))
            }
            commits += FileCommit(run.id.value, repository, changed, committed.createdAtEpochMillis)
            proposal.files.forEach {
                seen += FileSeen(repository, it.path, number(it.content), committed.createdAtEpochMillis, read = false)
            }
        }
    }
    return FileRecords(commits, seen)
}
