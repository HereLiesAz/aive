package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.workflow.RepositoryServiceTokenProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class RepositoryDiscoveryTest {
    @Test
    fun githubSearchPutsReachableRepositoriesBeforeExternalSuggestions() = runBlocking {
        val engine = MockEngine { request ->
            val body = when (request.url.encodedPath) {
                "/user" -> """{"login":"az"}"""
                "/user/repos" -> """
                    [
                      {"id":1,"name":"aive","owner":{"login":"az"},"default_branch":"main","html_url":"https://github.com/az/aive","description":"Company OS"},
                      {"id":2,"name":"unrelated","owner":{"login":"az"},"default_branch":"main","html_url":"https://github.com/az/unrelated","description":null}
                    ]
                """.trimIndent()
                "/search/repositories" -> """
                    {"items":[
                      {"id":1,"name":"aive","owner":{"login":"az"},"default_branch":"main","html_url":"https://github.com/az/aive","description":"duplicate owned result"},
                      {"id":9,"name":"aive-tools","owner":{"login":"someone-else"},"default_branch":"trunk","html_url":"https://github.com/someone-else/aive-tools","description":"External helpers"}
                    ]}
                """.trimIndent()
                else -> error("Unexpected request ${request.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine)
        val discovery = RemoteRepositoryDiscoveryClient(
            httpClient = client,
            githubTokenProvider = RepositoryServiceTokenProvider { "token" },
        )

        val results = discovery.search(RepositorySource.GitHub, "aive")

        assertEquals(listOf("az/aive", "someone-else/aive-tools"), results.map { it.fullName })
        assertEquals("trunk", results.last().defaultBranch)
        client.close()
    }

    @Test
    fun githubBlankSearchShowsOwnedRepositoriesWithoutGlobalSearch() = runBlocking {
        var globalSearchCalled = false
        val engine = MockEngine { request ->
            val body = when (request.url.encodedPath) {
                "/user" -> """{"login":"az"}"""
                "/user/repos" -> """[{"id":1,"name":"mine","owner":{"login":"az"},"default_branch":"main","html_url":"https://github.com/az/mine","description":null}]"""
                "/search/repositories" -> {
                    globalSearchCalled = true
                    """{"items":[]}"""
                }
                else -> error("Unexpected request ${request.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine)
        val discovery = RemoteRepositoryDiscoveryClient(
            httpClient = client,
            githubTokenProvider = RepositoryServiceTokenProvider { "token" },
        )

        val results = discovery.search(RepositorySource.GitHub, "")

        assertEquals(listOf("az/mine"), results.map { it.fullName })
        assertFalse(globalSearchCalled)
        client.close()
    }

    /** Regression: an organisation repository listed on opening was cut off once its name was typed, behind public namesakes. */
    @Test
    fun githubSearchKeepsReachableRepositoriesFromAnyPageAheadOfPublicOnes() = runBlocking {
        fun repo(id: Int, owner: String, name: String) =
            """{"id":$id,"name":"$name","owner":{"login":"$owner"},"html_url":"https://github.com/$owner/$name"}"""
        val engine = MockEngine { request ->
            val body = when (request.url.encodedPath) {
                "/user" -> """{"login":"az"}"""
                "/user/repos" -> if (request.url.parameters["page"] == "1") {
                    (1..100).joinToString(",", "[", "]") { repo(it, "az", "other$it") }
                } else {
                    "[${repo(200, "zoo-org", "aive")}]"
                }
                "/search/repositories" -> """{"items":[${repo(300, "aaa", "aive")}]}"""
                else -> error("Unexpected request ${request.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine)
        val discovery = RemoteRepositoryDiscoveryClient(client, githubTokenProvider = RepositoryServiceTokenProvider { "token" })

        val results = discovery.search(RepositorySource.GitHub, "aive", limit = 1)

        assertEquals(listOf("zoo-org/aive", "aaa/aive"), results.map { it.fullName })
        client.close()
    }

    @Test
    fun aSearchKeepsTheLatestChangedFirstEvenByOneLetter() = runBlocking {
        fun repo(id: Int, owner: String, name: String) =
            """{"id":$id,"name":"$name","owner":{"login":"$owner"},"html_url":"https://github.com/$owner/$name"}"""
        val engine = MockEngine { request ->
            val body = when (request.url.encodedPath) {
                "/user/repos" -> {
                    assertEquals("pushed", request.url.parameters["sort"])
                    "[${repo(1, "zed-org", "zebra")},${repo(2, "az", "apple")},${repo(3, "az", "nothing")}]"
                }
                else -> error("Unexpected request ${request.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine)
        val discovery = RemoteRepositoryDiscoveryClient(client, githubTokenProvider = RepositoryServiceTokenProvider { "token" })

        // One letter filters what is reachable and asks no public search.
        assertEquals(listOf("zed-org/zebra", "az/apple"), discovery.search(RepositorySource.GitHub, "e").map { it.fullName })
        client.close()
    }

    @Test
    fun browsingReadsOnePageAndTypingReusesTheWholeList() = runBlocking {
        val pages = mutableListOf<String?>()
        val engine = MockEngine { request ->
            val body = when (request.url.encodedPath) {
                "/user" -> """{"login":"az"}"""
                "/user/repos" -> {
                    pages += request.url.parameters["page"]
                    if (request.url.parameters["page"] == "1") {
                        (1..100).joinToString(",", "[", "]") { """{"id":$it,"name":"r$it","owner":{"login":"az"},"html_url":"https://github.com/az/r$it"}""" }
                    } else {
                        "[]"
                    }
                }
                "/search/repositories" -> """{"items":[]}"""
                else -> error("Unexpected request ${request.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine)
        val discovery = RemoteRepositoryDiscoveryClient(client, githubTokenProvider = RepositoryServiceTokenProvider { "token" })

        discovery.search(RepositorySource.GitHub, "")
        assertEquals(listOf<String?>("1"), pages)
        discovery.search(RepositorySource.GitHub, "r1")
        discovery.search(RepositorySource.GitHub, "r10")
        assertEquals(listOf<String?>("1", "1", "2"), pages)
        client.close()
    }

    @Test
    fun gitlabSearchPutsMemberProjectsBeforeOtherVisibleProjects() = runBlocking {
        val engine = MockEngine { request ->
            val mine = request.url.parameters["membership"] == "true"
            val body = if (mine) {
                """[{"id":4,"name":"Aive","path_with_namespace":"az/aive","default_branch":"main","web_url":"https://gitlab.com/az/aive","description":"Mine"}]"""
            } else {
                """[
                    {"id":4,"name":"Aive","path_with_namespace":"az/aive","default_branch":"main","web_url":"https://gitlab.com/az/aive","description":"Mine"},
                    {"id":7,"name":"Aive Examples","path_with_namespace":"community/aive-examples","default_branch":"develop","web_url":"https://gitlab.com/community/aive-examples","description":"Examples"}
                ]"""
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine)
        val discovery = RemoteRepositoryDiscoveryClient(
            httpClient = client,
            gitlabTokenProvider = RepositoryServiceTokenProvider { "token" },
        )

        val results = discovery.search(RepositorySource.GitLab, "aive")

        assertEquals(listOf("az/aive", "community/aive-examples"), results.map { it.fullName })
        client.close()
    }
}
