package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GitLabWorkspaceAgentProviderTest {
    // An engine left open outlives the test and can report its failure to whichever test runs next
    // (kotlinx.coroutines.test.UncaughtExceptionsBeforeTest), so every client a test made is closed.
    private val opened = mutableListOf<HttpClient>()

    private fun trackedClient(
        engine: io.ktor.client.engine.HttpClientEngine,
        config: io.ktor.client.HttpClientConfig<*>.() -> Unit = {},
    ): HttpClient = HttpClient(engine, config).also { opened += it }

    @AfterTest
    fun closeOpenedClients() {
        opened.forEach { it.close() }
        opened.clear()
    }

    @Test
    fun commitsValidatedFileActionsToNestedGitLabRepository() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            when {
                request.method == HttpMethod.Get && request.url.encodedPath.endsWith("/repository/tree") ->
                    respondJson("""[{"path":"README.md","type":"blob"}]""")
                request.method == HttpMethod.Get && request.url.encodedPath.endsWith("/repository/files/README.md/raw") ->
                    respondText("initial\n")
                request.method == HttpMethod.Post && request.url.encodedPath.endsWith("/repository/branches") ->
                    respondJson("""{"name":"aive/task-1-1"}""", HttpStatusCode.Created)
                request.method == HttpMethod.Post && request.url.encodedPath.endsWith("/repository/commits") ->
                    respondJson(
                        """{"id":"abc123def456","web_url":"https://gitlab.com/group/sub/repo/-/commit/abc123def456"}""",
                        HttpStatusCode.Created,
                    )
                request.method == HttpMethod.Get && request.url.encodedPath.endsWith("/repository/commits/abc123def456/diff") ->
                    respondJson(
                        """[{"old_path":"README.md","new_path":"README.md","diff":"@@ -1 +1 @@\n-initial\n+changed"}]""",
                    )
                else -> respondJson(
                    """{"default_branch":"main","web_url":"https://gitlab.com/group/sub/repo"}""",
                )
            }
        }
        val api = QueueTextApi(
            TextGenerationResult(
                text = """
                    Update README.
                    FILES:
                    README.md
                """.trimIndent(),
                inputTokens = 7,
                outputTokens = 3,
            ),
            TextGenerationResult(
                text = """{"commitMessage":"Update README","actions":[{"action":"update","filePath":"README.md","content":"changed\n"}]}""",
                inputTokens = 11,
                outputTokens = 5,
            ),
        )
        val chosen = PinnedOnly(api)
        val provider = provider(chosen, trackedClient(engine), "nested-gitlab")

        val handle = provider.start(request(TaskRunId("task-1")))
        val events = provider.observe(handle.providerRunId).toList()
        assertEquals(1, chosen.pins, "the plan and the work use the model the run started with")

        assertCompleted(events)
        assertTrue(requests.isNotEmpty())
        assertTrue(requests.all { it.headers["PRIVATE-TOKEN"] == "gitlab-token" })
        assertTrue(requests.any { it.url.encodedPath.contains("/api/v4/projects/group%2Fsub%2Frepo") })

        val branchRequest = requests.single {
            it.method == HttpMethod.Post && it.url.encodedPath.endsWith("/repository/branches")
        }
        assertEquals("main", branchRequest.url.parameters["ref"])
        assertTrue(branchRequest.url.parameters["branch"]?.startsWith("aive/task-1-") == true)

        val commitRequest = requests.single {
            it.method == HttpMethod.Post && it.url.encodedPath.endsWith("/repository/commits")
        }
        val payload = Json.parseToJsonElement((commitRequest.body as TextContent).text).jsonObject
        assertEquals("Update README", payload.getValue("commit_message").jsonPrimitive.content)
        val action = payload.getValue("actions").jsonArray.single().jsonObject
        assertEquals("update", action.getValue("action").jsonPrimitive.content)
        assertEquals("README.md", action.getValue("file_path").jsonPrimitive.content)
        assertEquals("changed\n", action.getValue("content").jsonPrimitive.content)

        val artifact = events
            .filterIsInstance<AgentEvent.ArtifactProduced>()
            .map { it.artifact }
            .single { it.kind == ArtifactKind.CodeChange }
        assertEquals("abc123def456", artifact.metadata["headCommit"])
        assertEquals("main", artifact.metadata["baseBranch"])
        assertEquals("https://gitlab.com/group/sub/repo", artifact.metadata["repositoryUrl"])
        assertTrue(artifact.metadata.getValue("compareUrl").contains("/-/compare/main...aive/"))
        assertTrue(artifact.textContent.orEmpty().contains("+changed"))
        assertTrue(events.any { event ->
            event is AgentEvent.UsageReported && event.inputTokens == 18L && event.outputTokens == 8L
        })
    }

    @Test
    fun aRedirectIsNeverFollowedSoTheTokenStaysOnGitLab() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            respond(
                content = "",
                status = HttpStatusCode.Found,
                headers = headersOf(HttpHeaders.Location, "https://evil.example/steal"),
            )
        }
        val api = QueueTextApi(TextGenerationResult(text = "Update README.\nFILES:\nREADME.md", inputTokens = 1, outputTokens = 1))
        val provider = provider(api, trackedClient(engine), "redirect-gitlab")

        val handle = provider.start(request(TaskRunId("task-redirect")))
        provider.observe(handle.providerRunId).toList()

        assertTrue(requests.isNotEmpty())
        assertTrue(requests.none { it.url.host == "evil.example" }, requests.map { it.url.toString() }.toString())
    }

    @Test
    fun approvalPreventsBranchAndCommitUntilAccepted() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            when {
                request.method == HttpMethod.Get && request.url.encodedPath.endsWith("/repository/tree") ->
                    respondJson("""[{"path":"README.md","type":"blob"}]""")
                request.method == HttpMethod.Get && request.url.encodedPath.endsWith("/repository/files/README.md/raw") ->
                    respondText("initial\n")
                request.method == HttpMethod.Post && request.url.encodedPath.endsWith("/repository/branches") ->
                    respondJson("""{"name":"aive/approval-task-1"}""", HttpStatusCode.Created)
                request.method == HttpMethod.Post && request.url.encodedPath.endsWith("/repository/commits") ->
                    respondJson("""{"id":"approved123","web_url":"https://gitlab.com/group/sub/repo/-/commit/approved123"}""", HttpStatusCode.Created)
                request.method == HttpMethod.Get && request.url.encodedPath.endsWith("/repository/commits/approved123/diff") ->
                    respondJson("""[{"old_path":"README.md","new_path":"README.md","diff":"@@ -1 +1 @@\n-initial\n+approved"}]""")
                else -> respondJson(
                    """{"default_branch":"main","web_url":"https://gitlab.com/group/sub/repo"}""",
                )
            }
        }
        val api = QueueTextApi(
            TextGenerationResult(
                text = """
                    Update README after approval.
                    FILES:
                    README.md
                """.trimIndent(),
            ),
            TextGenerationResult(
                text = """{"commitMessage":"Approved update","actions":[{"action":"update","filePath":"README.md","content":"approved\n"}]}""",
            ),
        )
        val provider = provider(api, trackedClient(engine), "approval-gitlab")
        val handle = provider.start(request(TaskRunId("approval-task"), requirePlanApproval = true))

        val firstEvent = provider.observe(handle.providerRunId).first()
        assertIs<AgentEvent.PlanGenerated>(firstEvent)
        assertEquals(1, api.callCount)
        assertTrue(requests.none { request ->
            request.method == HttpMethod.Post &&
                (request.url.encodedPath.endsWith("/repository/branches") ||
                    request.url.encodedPath.endsWith("/repository/commits"))
        })

        assertEquals(ProviderActionResult.Accepted, provider.approvePlan(handle.providerRunId))
        val events = provider.observe(handle.providerRunId).toList()

        assertCompleted(events)
        assertEquals(2, api.callCount)
        assertTrue(requests.any {
            it.method == HttpMethod.Post && it.url.encodedPath.endsWith("/repository/branches")
        })
        assertTrue(requests.any {
            it.method == HttpMethod.Post && it.url.encodedPath.endsWith("/repository/commits")
        })
    }

    @Test
    fun unsafeModelPathFailsBeforeAnyRepositoryWrite() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            when {
                request.method == HttpMethod.Get && request.url.encodedPath.endsWith("/repository/tree") ->
                    respondJson("""[{"path":"README.md","type":"blob"}]""")
                request.method == HttpMethod.Get && request.url.encodedPath.endsWith("/repository/files/README.md/raw") ->
                    respondText("initial\n")
                else -> respondJson(
                    """{"default_branch":"main","web_url":"https://gitlab.com/group/sub/repo"}""",
                )
            }
        }
        val api = QueueTextApi(
            TextGenerationResult(
                text = """
                    Inspect README.
                    FILES:
                    README.md
                """.trimIndent(),
            ),
            TextGenerationResult(
                text = """{"commitMessage":"Escape","actions":[{"action":"create","filePath":"../outside.txt","content":"nope"}]}""",
            ),
        )
        val provider = provider(api, trackedClient(engine), "unsafe-gitlab")

        val handle = provider.start(request(TaskRunId("unsafe-task")))
        val events = provider.observe(handle.providerRunId).toList()

        val failure = assertNotNull(events.filterIsInstance<AgentEvent.Failed>().lastOrNull())
        assertTrue(failure.reason.contains("unsafe path"))
        assertTrue(requests.none { it.method == HttpMethod.Post })
    }

    /** The ways a file defines the pipeline: its name, the project's own setting, an include of the configuration, and an include of an included file. */
    @Test
    fun aChangeToTheProjectsPipelineFailsBeforeAnyRepositoryWrite() = runTest {
        for (path in listOf(".gitlab-ci.yml", "pipelines/main.yml", "ci/build.yml", "ci/deep.yml")) {
            val requests = mutableListOf<HttpRequestData>()
            val engine = MockEngine { request ->
                requests += request
                val at = request.url.encodedPath
                when {
                    at.endsWith("/repository/tree") -> respondJson("""[{"path":"README.md","type":"blob"}]""")
                    at.endsWith("/README.md/raw") -> respondText("initial\n")
                    at.endsWith("main.yml/raw") -> respondText("include:\n  - local: ci/build.yml\n")
                    at.endsWith("build.yml/raw") -> respondText("include: ci/deep.yml\n")
                    // It includes the file that includes it: the reading still ends.
                    at.endsWith("deep.yml/raw") -> respondText("include: ci/build.yml\n")
                    else -> respondJson("""{"default_branch":"main","web_url":"https://gitlab.com/group/sub/repo","ci_config_path":"pipelines/main.yml"}""")
                }
            }
            val api = QueueTextApi(
                TextGenerationResult(text = "Inspect README.\nFILES:\nREADME.md"),
                TextGenerationResult(text = """{"commitMessage":"CI","actions":[{"action":"create","filePath":"$path","content":"job:"}]}"""),
            )
            val provider = provider(api, trackedClient(engine), "ci-gitlab")

            val handle = provider.start(request(TaskRunId("ci-task")))
            val events = provider.observe(handle.providerRunId).toList()

            val failure = assertNotNull(events.filterIsInstance<AgentEvent.Failed>().lastOrNull(), path)
            assertTrue(failure.reason.contains("CI or automation files: $path"), failure.reason)
            assertTrue(requests.none { it.method == HttpMethod.Post }, path)
        }
    }

    @Test
    fun cancelDuringChangeGenerationWritesNothing() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            when {
                request.method == HttpMethod.Get && request.url.encodedPath.endsWith("/repository/tree") ->
                    respondJson("""[{"path":"README.md","type":"blob"}]""")
                request.method == HttpMethod.Get && request.url.encodedPath.endsWith("/repository/files/README.md/raw") ->
                    respondText("initial\n")
                else -> respondJson(
                    """{"default_branch":"main","web_url":"https://gitlab.com/group/sub/repo"}""",
                )
            }
        }
        lateinit var provider: GitLabWorkspaceAgentProvider
        var runId: com.hereliesaz.geministrator.domain.ProviderRunId? = null
        val queued = QueueTextApi(
            TextGenerationResult(text = "Inspect README.\nFILES:\nREADME.md"),
            TextGenerationResult(
                text = """{"commitMessage":"Update","actions":[{"action":"update","filePath":"README.md","content":"new"}]}""",
            ),
        )
        val api = object : TextGenerationApi {
            override suspend fun generate(prompt: String): TextGenerationResult {
                val result = queued.generate(prompt)
                // The user cancels while the change set is being generated.
                if (queued.callCount == 2) provider.cancel(runId!!)
                return result
            }
        }
        provider = provider(api, trackedClient(engine), "cancelled-gitlab")

        runId = provider.start(request(TaskRunId("cancelled-task"))).providerRunId
        val events = provider.observe(runId!!).toList()

        assertIs<AgentEvent.Failed>(events.last())
        assertTrue(events.none { it is AgentEvent.ArtifactProduced })
        assertTrue(requests.none { it.method == HttpMethod.Post })
    }

    @Test
    fun aStepWithARepositoryIsHeldAtThePlanGateWhateverItsRoleAsksFor() = runTest {
        val client = trackedClient(MockEngine { respondJson("[]") })
        val gitlab = provider(QueueTextApi(), client, "gate-gitlab")
        assertTrue(gitlab.requiresApprovedPlanFor(request(TaskRunId("gated"))))
        assertEquals(false, gitlab.requiresApprovedPlanFor(request(TaskRunId("none")).copy(repository = null)))
    }

    private fun provider(
        api: TextGenerationApi,
        client: HttpClient,
        id: String,
    ) = GitLabWorkspaceAgentProvider(
        id = AgentProviderId(id),
        displayName = "GitLab test workspace",
        api = api,
        tokenProvider = GitLabWorkspaceTokenProvider { "gitlab-token" },
        httpClient = client,
    )

    private fun request(
        taskRunId: TaskRunId,
        requirePlanApproval: Boolean = false,
    ) = AgentTaskRequest(
        taskRunId = taskRunId,
        objective = "Update README",
        roleInstructions = "Implement the requested repository change.",
        acceptanceCriteria = emptyList(),
        repository = RepositoryRef(
            owner = "group/sub",
            name = "repo",
            defaultBranch = "main",
            source = RepositorySource.GitLab,
            remoteUrl = "https://gitlab.com/group/sub/repo",
        ),
        requirePlanApproval = requirePlanApproval,
    )

    private fun assertCompleted(events: List<AgentEvent>) {
        val failure = events.filterIsInstance<AgentEvent.Failed>().lastOrNull()
        assertTrue(failure == null, failure?.reason ?: "GitLab workspace provider emitted a failure")
        assertIs<AgentEvent.Completed>(events.last())
    }

    /** Answers only through [pinned]: a run that asked the API itself could change models half way. */
    private class PinnedOnly(private val held: TextGenerationApi) : TextGenerationApi {
        var pins = 0
        override fun pinned(): TextGenerationApi { pins++; return held }
        override suspend fun generate(prompt: String): TextGenerationResult = error("asked without holding the model")
    }

    private class QueueTextApi(vararg responses: TextGenerationResult) : TextGenerationApi {
        private val queued = responses.toList()
        var callCount: Int = 0
            private set

        override suspend fun generate(prompt: String): TextGenerationResult {
            check(callCount < queued.size) { "Unexpected generation call ${callCount + 1}" }
            return queued[callCount++]
        }
    }
}

private fun MockRequestHandleScope.respondJson(
    content: String,
    status: HttpStatusCode = HttpStatusCode.OK,
) = respond(
    content = content,
    status = status,
    headers = headersOf(HttpHeaders.ContentType, "application/json"),
)

private fun MockRequestHandleScope.respondText(
    content: String,
    status: HttpStatusCode = HttpStatusCode.OK,
) = respond(
    content = content,
    status = status,
    headers = headersOf(HttpHeaders.ContentType, "text/plain"),
)
