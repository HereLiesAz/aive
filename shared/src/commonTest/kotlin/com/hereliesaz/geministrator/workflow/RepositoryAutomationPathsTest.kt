package com.hereliesaz.geministrator.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RepositoryAutomationPathsTest {
    private val sha = "a".repeat(40)

    private fun proposal(vararg paths: String) =
        RepositoryFileProposal(sha, paths.map { RepositoryProposedFile(it, null, "x") })

    @Test
    fun ciAndAutomationFilesAreRecognised() {
        listOf(
            ".github/workflows/release.yml", ".GitHub/Workflows/ci.yaml", "app/.github/actions/setup/action.yml", ".gitlab-ci.yml",
            "sub/Jenkinsfile", ".circleci/config.yml", "azure-pipelines.yml", ".gitlab/merge_request_templates/x.md",
            "ci/build.gitlab-ci.yml", "Deploy.GitLab-CI.yaml",
        ).forEach { assertTrue(RepositoryFileProposal.isAutomationPath(it), it) }
    }

    @Test
    fun ordinaryFilesAreNot() {
        listOf("src/Main.kt", "docs/github-workflows.md", ".github/CODEOWNERS", "README.md", "workflows/readme.txt")
            .forEach { assertFalse(RepositoryFileProposal.isAutomationPath(it), it) }
    }

    @Test
    fun aProposalThatChangesAWorkflowIsRefusedBeforeAnyWrite() {
        val refused = assertFailsWith<IllegalArgumentException> { proposal("src/A.kt", ".github/workflows/release.yml").validate() }
        assertTrue(".github/workflows/release.yml" in refused.message.orEmpty())
        proposal("src/A.kt", "docs/B.md").validate()
    }

    @Test
    fun readingASnapshotOfAWorkflowIsStillAllowed() {
        RepositoryFileProposal.validateSnapshotPaths(listOf(".github/workflows/release.yml"))
        assertEquals(Unit, Unit)
    }
}
