package com.hereliesaz.geministrator.retrieval

import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.vector.BuiltInTextEmbedder
import com.hereliesaz.geministrator.vector.TextEmbedder
import com.hereliesaz.geministrator.workflow.GitHubTokenProvider
import com.hereliesaz.geministrator.workflow.RepositoryServiceTokenProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ContextRetrievalTest {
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

    private fun request(objective: String, repository: RepositoryRef? = null) = AgentTaskRequest(
        taskRunId = TaskRunId("t"),
        objective = objective,
        roleInstructions = "",
        acceptanceCriteria = emptyList(),
        repository = repository,
    )

    @Test
    fun chunksPackParagraphsAndSplitLongOnes() {
        val text = "alpha one\n\nbeta two\n\n" + (1..40).joinToString("\n") { "line $it of a long paragraph" }
        val chunks = chunkText(text, maxChars = 200)
        assertTrue(chunks.all { it.length <= 200 }, chunks.toString())
        assertTrue(chunks.first().startsWith("alpha one\n\nbeta two"), chunks.first())
        assertEquals(text.lines().filter { it.isNotBlank() }, chunks.flatMap { it.lines() }.filter { it.isNotBlank() })
    }

    @Test
    fun retrieverRanksChunksBySimilarityToTheTask() = runBlocking {
        val source = ContextChunkSource {
            listOf(
                TextChunk("db", "Schema", "The workflow database schema stores runs, events and artifacts in SQL tables."),
                TextChunk("ui", "Splash", "The splash screen animation fades the logo in over half a second."),
            )
        }
        val hits = SimilarityContextRetriever(listOf(source), maxChunks = 1).retrieve(request("Add a SQL table to the workflow database schema"))
        assertEquals(listOf("db"), hits.map { it.chunk.id })
    }

    @Test
    fun whenNothingReachesTheThresholdTheBestFewAreKept() = runBlocking {
        val source = ContextChunkSource {
            listOf(
                TextChunk("a", "A", "zebra quartz"),
                TextChunk("b", "B", "yak vortex"),
                TextChunk("c", "C", "xenon whale"),
                TextChunk("d", "D", "walrus ember"),
            )
        }
        val hits = SimilarityContextRetriever(listOf(source), minSimilarity = 0.99f).retrieve(request("teach me this app"))
        assertEquals(3, hits.size)
        assertTrue(SimilarityContextRetriever(listOf(source), minSimilarity = 0.99f, floorChunks = 0).retrieve(request("teach me this app")).isEmpty())
    }

    @Test
    fun orientationFilesAlwaysScoreButNestedDocsDoNot() {
        assertTrue(GitHubRepositoryChunkSource.pathScore("README.md", emptySet()) > 0)
        assertTrue(GitHubRepositoryChunkSource.pathScore("docs/Swarm-OS.md", emptySet()) > 0)
        assertEquals(0, GitHubRepositoryChunkSource.pathScore("docs/deep/Page.md", emptySet()))
        assertEquals(0, GitHubRepositoryChunkSource.pathScore("src/Util.kt", emptySet()))
    }

    @Test
    fun vectorCacheEvictsTheLeastRecentlyUsedText() = runBlocking {
        val builtIn = BuiltInTextEmbedder()
        val embedded = mutableListOf<String>()
        val counting = object : TextEmbedder by builtIn {
            override suspend fun embed(texts: List<String>): List<FloatArray> {
                embedded += texts
                return builtIn.embed(texts)
            }
        }
        var current = listOf<TextChunk>()
        val source = ContextChunkSource { current }
        val retriever = SimilarityContextRetriever(listOf(source), embedder = counting, maxCachedVectors = 2)
        fun chunk(name: String) = TextChunk(name, name, "workflow database $name")
        suspend fun retrieveWith(vararg names: String) {
            current = names.map(::chunk)
            retriever.retrieve(request("workflow database"))
        }

        retrieveWith("a")
        retrieveWith("b")
        retrieveWith("a") // a is now the most recently used
        retrieveWith("c") // evicts b, not a
        embedded.clear()
        retrieveWith("a")
        assertTrue("workflow database a" !in embedded, embedded.toString())
        retrieveWith("b")
        assertTrue("workflow database b" in embedded, embedded.toString())
    }

    @Test
    fun aFailingSourceContributesNothing() = runBlocking {
        val broken = ContextChunkSource { error("offline") }
        val working = ContextChunkSource { listOf(TextChunk("db", "Schema", "workflow database schema")) }
        val hits = SimilarityContextRetriever(listOf(broken, working)).retrieve(request("workflow database schema"))
        assertEquals(listOf("db"), hits.map { it.chunk.id })
    }

    @Test
    fun githubSourceReadsOnlyRelevantTextFilesAndCachesThem() = runBlocking {
        val requested = mutableListOf<String>()
        val engine = MockEngine { call ->
            requested += call.url.encodedPath
            val body = when (call.url.encodedPath) {
                "/repos/az/app/git/trees/main" -> """
                    {"sha":"t1","tree":[
                      {"path":"README.md","type":"blob","sha":"b-readme","size":40},
                      {"path":"src/WorkflowDatabase.kt","type":"blob","sha":"b-db","size":60},
                      {"path":"src/SplashScreen.kt","type":"blob","sha":"b-splash","size":60},
                      {"path":"build/generated/WorkflowDatabaseImpl.kt","type":"blob","sha":"b-gen","size":60},
                      {"path":"assets/database.png","type":"blob","sha":"b-png","size":60},
                      {"path":"src","type":"tree","sha":"t-src"}
                    ]}
                """.trimIndent()
                "/repos/az/app/git/blobs/b-readme" -> "An app."
                "/repos/az/app/git/blobs/b-db" -> "class WorkflowDatabase { fun migrate() {} }"
                else -> error("Unexpected request ${call.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val source = GitHubRepositoryChunkSource(GitHubTokenProvider { "token" }, trackedClient(engine))
        val repository = RepositoryRef(owner = "az", name = "app", defaultBranch = "main")

        val chunks = source.chunks(request("Migrate the workflow database", repository))
        assertEquals(setOf("Repository file README.md", "Repository file src/WorkflowDatabase.kt"), chunks.map { it.label }.toSet())
        assertFalse(requested.any { "b-splash" in it || "b-gen" in it || "b-png" in it }, requested.toString())

        requested.clear()
        source.chunks(request("Migrate the workflow database", repository))
        assertTrue(requested.isEmpty(), "tree and files cached: $requested")
    }

    @Test
    fun githubSourceIgnoresOtherRepositoryKinds() = runBlocking {
        val source = GitHubRepositoryChunkSource(GitHubTokenProvider { "token" }, trackedClient(MockEngine { error("no request expected") }))
        assertTrue(source.chunks(request("anything")).isEmpty())
    }

    @Test
    fun gitlabSourceReadsRelevantFilesByPageAndSkipsOversizedOnes() = runBlocking {
        val requested = mutableListOf<String>()
        val engine = MockEngine { call ->
            val path = call.url.encodedPath
            requested += path
            assertEquals("token", call.headers["PRIVATE-TOKEN"])
            val body = when {
                path.endsWith("/repository/tree") -> """
                    [{"id":"b-readme","path":"README.md","type":"blob"},
                     {"id":"b-db","path":"src/WorkflowDatabase.kt","type":"blob"},
                     {"id":"b-big","path":"src/WorkflowDatabaseDump.sql","type":"blob"},
                     {"id":"b-splash","path":"src/SplashScreen.kt","type":"blob"},
                     {"id":"t-src","path":"src","type":"tree"}]
                """.trimIndent()
                path.endsWith("/repository/blobs/b-readme/raw") -> "An app."
                path.endsWith("/repository/blobs/b-db/raw") -> "class WorkflowDatabase"
                path.endsWith("/repository/blobs/b-big/raw") -> "x".repeat(200)
                else -> error("Unexpected request ${call.url}")
            }
            respond(body)
        }
        val source = GitLabRepositoryChunkSource(RepositoryServiceTokenProvider { "token" }, trackedClient(engine), maxFileBytes = 100)
        val repository = RepositoryRef(owner = "az", name = "app", defaultBranch = "main", source = RepositorySource.GitLab)

        val chunks = source.chunks(request("Migrate the workflow database", repository))
        assertEquals(setOf("Repository file README.md", "Repository file src/WorkflowDatabase.kt"), chunks.map { it.label }.toSet())
        assertFalse(requested.any { "b-splash" in it }, requested.toString())

        requested.clear()
        source.chunks(request("Migrate the workflow database", repository))
        assertTrue(requested.isEmpty(), "tree and files cached: $requested")
    }

    @Test
    fun gitlabSourceIgnoresOtherRepositoryKinds() = runBlocking {
        val source = GitLabRepositoryChunkSource(RepositoryServiceTokenProvider { "token" }, trackedClient(MockEngine { error("no request expected") }))
        assertTrue(source.chunks(request("anything", RepositoryRef(owner = "az", name = "app"))).isEmpty())
    }
}
