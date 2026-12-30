package com.hereliesaz.geministrator.providers.llm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GitLabCiFilesTest {
    private val config = """
        # include: commented/out.yml
        stages: [build]
        include:
          - local: /ci/build.yml
          - 'ci/jobs/*.yaml'   # each job
          - { local: "ops/**/deploy.yml" }
        deploy:
          script: kubectl apply -f k8s/app.yml
    """.trimIndent()

    @Test
    fun includesAreReadFromTheIncludeBlockOnly() {
        assertEquals(listOf("ci/build.yml", "ci/jobs/*.yaml", "ops/**/deploy.yml"), GitLabCiFiles.included(config))
        assertEquals(listOf("ci/one.yml"), GitLabCiFiles.included("include: 'ci/one.yml'\njob:\n  script: x"))
        assertEquals(emptyList(), GitLabCiFiles.included(""))
    }

    @Test
    fun aJobsChildPipelineIsAnIncludeToo() {
        val jobs = """
            deploy:
              trigger:
                include:
                - local: ci/child.yml
                strategy: depend
              variables: { FILE: k8s/app.yml }
            test:
              trigger: { include: ci/flow.yml }
        """.trimIndent()
        assertEquals(listOf("ci/child.yml", "ci/flow.yml"), GitLabCiFiles.included(jobs))
    }

    @Test
    fun theFilesToReadNextAreTheProjectsOwn() {
        val tracked = listOf("ci/a.yml", "ci/b.yml", "ci/notes.md", "src/Main.kt")
        assertEquals(
            listOf("ops/one.yml", "ci/a.yml", "ci/b.yml"),
            GitLabCiFiles.files(listOf("ops/one.yml", "ci/*.yml", "ci/a.yml", "https:/example.com/ci.yml", "\$DIR/ci.yml"), tracked),
        )
    }

    @Test
    fun filesOfThePipelineAreFoundHoweverTheyAreWritten() {
        val paths = listOf("ci/build.yml", "./ci/jobs/test.yaml", "ops/eu/west/deploy.yml", ".gitlab-ci.yml", "pipelines/main.yml", "k8s/app.yml", "src/Main.kt", "ci/jobs/deep/x.yaml")
        assertEquals(
            listOf("ci/build.yml", "./ci/jobs/test.yaml", "ops/eu/west/deploy.yml", ".gitlab-ci.yml", "pipelines/main.yml"),
            GitLabCiFiles.touched(paths, "pipelines/main.yml", GitLabCiFiles.included(config)),
        )
    }

    @Test
    fun theProjectsOwnSettingNamesTheConfiguration() {
        assertEquals(".gitlab-ci.yml", GitLabCiFiles.configPath(null))
        assertEquals(".gitlab-ci.yml", GitLabCiFiles.configPath(" "))
        assertEquals("pipelines/main.yml", GitLabCiFiles.configPath("/pipelines/main.yml"))
        assertNull(GitLabCiFiles.configPath("ci.yml@group/other"))
        assertNull(GitLabCiFiles.configPath("https://example.com/ci.yml"))
    }
}
