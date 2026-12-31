package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.memory.SyncedMemory
import com.hereliesaz.geministrator.workflow.WorkflowRunFactory
import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.Settings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** A GitHub that holds one account and, once made, one repository. */
private class FakeGitHub(var exists: Boolean = false, var private: Boolean = true) {
    val calls = mutableListOf<String>()
    val bodies = mutableListOf<String>()

    val client = HttpClient(
        MockEngine { request ->
            val path = request.url.encodedPath
            val call = "${request.method.value} $path"
            calls += call
            if (request.method != HttpMethod.Get) bodies += request.body.toByteArray().decodeToString()
            fun reply(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
                respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
            val repository = """{"full_name":"az/aive-keep","private":$private,"default_branch":"main"}"""
            when {
                path == "/user" -> reply("""{"login":"az"}""")
                call == "POST /user/repos" -> reply(repository, HttpStatusCode.Created).also { exists = true }
                path == "/repos/az/aive-keep" -> if (exists) reply(repository) else reply("""{"message":"Not Found"}""", HttpStatusCode.NotFound)
                path.endsWith("/git/ref/heads/main") -> reply("""{"object":{"sha":"c0"}}""")
                path.endsWith("/git/commits/c0") -> reply("""{"tree":{"sha":"t0"}}""")
                path.endsWith("/git/trees") -> reply("""{"sha":"t1"}""", HttpStatusCode.Created)
                path.endsWith("/git/commits") -> reply("""{"sha":"c1"}""", HttpStatusCode.Created)
                path.endsWith("/git/refs/heads/main") -> reply("{}")
                "/contents/backups/The" in path -> reply("sealed text")
                path.endsWith("/contents/sync") -> reply("""[{"name":"memory.aive-memory","sha":"b1"}]""")
                path.endsWith("/contents/sync/memory.aive-memory") -> reply("sealed memory")
                else -> reply("""{"message":"Not Found"}""", HttpStatusCode.NotFound)
            }
        },
    )

    fun repository() = GitHubPrivateRepository(client, "token")

    /** The tree written, as sent. */
    fun tree(): String = bodies.last { "base_tree" in it }
}

class GitHubPrivateRepositoryTest {
    private var kept: Settings? = null

    @BeforeTest
    fun useMemory() {
        kept = PrivateRepositoryKeeper.settings
        PrivateRepositoryKeeper.settings = MapSettings()
    }

    @AfterTest
    fun restore() {
        PrivateRepositoryKeeper.on = false
        PrivateRepositoryKeeper.settings = kept
    }

    @Test
    fun aMissingRepositoryIsMadePrivateAndTheFilesGoInOneCommit() = runTest {
        val github = FakeGitHub()
        assertEquals("az/aive-keep", github.repository().put(mapOf("a/b.md" to "one", "c.md" to "two"), "Files"))
        assertTrue("\"private\":true" in github.bodies.first(), github.bodies.first())
        assertEquals(1, github.calls.count { it == "POST /repos/az/aive-keep/git/commits" })
        assertTrue("PATCH /repos/az/aive-keep/git/refs/heads/main" in github.calls)
        assertTrue("a/b.md" in github.tree() && "c.md" in github.tree())
    }

    @Test
    fun nothingIsSentToARepositoryThatIsNotPrivate() = runTest {
        val github = FakeGitHub(exists = true, private = false)
        assertFailsWith<PrivateRepositoryException> { github.repository().put(mapOf("a.md" to "one"), "Files") }
        assertTrue(github.calls.none { "/git/" in it }, github.calls.toString())
    }

    @Test
    fun aPathNeverLeavesTheRepositoryOrAddsAutomation() {
        assertTrue(GitHubPrivateRepository.isSafePath("files/hive/run-1/plan.md"))
        listOf("", "/a", "a//b", "../a", "a/../b", ".git/config", ".github/workflows/x.yml", "a\\b").forEach {
            assertFalse(GitHubPrivateRepository.isSafePath(it), it)
        }
    }

    @Test
    fun theSealedBackupGoesToItsOwnFileAndComesBack() = runTest {
        val github = FakeGitHub(exists = true)
        val destination = GitHubMemoryBackupDestination(github.repository())
        assertEquals("az/aive-keep/backups/The Aive memory.aive-memory", destination.save("The Aive memory", "sealed text"))
        assertEquals("sealed text", destination.load())
    }

    @Test
    fun theSharedMemoryIsWrittenOnlyOverTheVersionThatWasRead() = runTest {
        val github = FakeGitHub(exists = true)
        val file = GitHubMemorySyncFile(github.repository())
        assertEquals(SyncedMemory("sealed memory", "b1"), file.read())

        assertFalse(file.replace("newer", "an older mark"))
        assertFalse(file.replace("newer", null))
        assertTrue(github.calls.none { it.startsWith("POST") || it.startsWith("PATCH") }, github.calls.toString())

        assertTrue(file.replace("newer", "b1"))
        assertTrue("sync/memory.aive-memory" in github.tree(), github.tree())
    }

    @Test
    fun aMissingFileIsNull() = runTest {
        assertNull(FakeGitHub(exists = true).repository().read("backups/nothing"))
    }

    @Test
    fun producedFilesAreMaskedSentOnceAndSentAgainOnlyIfTheyDidNotArrive() = runTest {
        val definition = WorkflowDefinition(
            id = WorkflowDefinitionId("wf"), name = "Feature delivery",
            tasks = listOf(
                TaskDefinition(id = TaskDefinitionId("t"), name = "Implement", objective = "Do it", roleId = BuiltInRoles.ImplementationEngineer.id),
            ),
        )
        val made = WorkflowRunFactory.create(
            definition = definition, workflowRunId = WorkflowRunId("run-0123456789"), projectId = ProjectId("p1"),
            objective = "Objective", nowEpochMillis = 0L, taskRunIdFactory = { TaskRunId("tr") },
        )
        val key = "ghp_" + "a1B2c3D4e5".repeat(4)
        val artifact = ArtifactRef(
            ArtifactId("one"), ArtifactKind.Research, TaskRunId("tr"), "notes", null, "the key is $key", null, createdAtEpochMillis = 0L,
        )
        val run = made.copy(taskRuns = made.taskRuns.mapValues { it.value.copy(artifacts = listOf(artifact)) })
        val project = Project(id = ProjectId("p1"), name = "Atlas", createdAtEpochMillis = 0L, updatedAtEpochMillis = 0L)

        // A repository that is public takes nothing, and the files stay due.
        PrivateRepositoryKeeper.repository = FakeGitHub(exists = true, private = false).repository()
        PrivateRepositoryKeeper.sendFiles(project, definition, run, 1)
        assertTrue(PrivateRepositoryKeeper.unsent(definition, run))
        assertTrue("not private" in PrivateRepositoryKeeper.problem.orEmpty())

        val github = FakeGitHub(exists = true)
        PrivateRepositoryKeeper.repository = github.repository()
        PrivateRepositoryKeeper.sendFiles(project, definition, run, 1)
        assertNull(PrivateRepositoryKeeper.problem)
        assertFalse(key in github.tree(), github.tree())
        assertTrue("files/Atlas p1/run-1 Feature delivery/Implement - notes.md" in github.tree(), github.tree())
        assertFalse(PrivateRepositoryKeeper.unsent(definition, run))

        val before = github.calls.size
        PrivateRepositoryKeeper.sendFiles(project, definition, run, 1)
        assertEquals(before, github.calls.size)
    }
}
