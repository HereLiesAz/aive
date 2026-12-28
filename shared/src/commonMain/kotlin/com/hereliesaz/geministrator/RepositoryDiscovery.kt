package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.net.boundedBodyText
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.workflow.RepositoryServiceTokenProvider
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class RepositorySuggestion(
    val source: RepositorySource,
    val owner: String,
    val name: String,
    val defaultBranch: String? = null,
    val webUrl: String,
    val ownedByCurrentUser: Boolean,
    val description: String? = null,
) {
    val fullName: String get() = "$owner/$name"
}

class RemoteRepositoryDiscoveryClient(
    private val httpClient: HttpClient,
    private val githubTokenProvider: RepositoryServiceTokenProvider? = null,
    private val gitlabTokenProvider: RepositoryServiceTokenProvider? = null,
    private val githubBaseUrl: String = "https://api.github.com",
    private val gitlabBaseUrl: String = "https://gitlab.com/api/v4",
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    // Each kept with the token it was read with, so another account never sees the last one's.
    private var cachedGithubLogin: Pair<String, String>? = null
    private var cachedGitlabLogin: Pair<String, String>? = null
    private var cachedGithubList: Kept<GitHubRepository>? = null
    private var cachedGitlabList: Kept<GitLabProject>? = null

    /** A whole list kept while the keeper types, and no longer: repositories come and go, and the chooser remembers its query. */
    private class Kept<T>(private val token: String, private val list: List<T>) {
        private val read = TimeSource.Monotonic.markNow()
        fun forToken(asked: String): List<T>? = list.takeIf { asked == token && read.elapsedNow() < KEPT_FOR }
    }

    private companion object {
        const val BROWSE_LIMIT = 50
        const val PAGE_SIZE = 100
        const val MAX_PAGES = 10
        val KEPT_FOR = 60.seconds
    }

    /**
     * A listing's pages, up to [pages]. Browsing takes the first only, so the list shows at once; searching takes them all, so a
     * repository past the first page can still be picked, and keeps them while the keeper types.
     */
    private suspend fun <T> readPages(pages: Int, page: suspend (Int) -> List<T>): List<T> {
        val all = mutableListOf<T>()
        for (number in 1..pages) {
            val items = page(number)
            all += items
            if (items.size < PAGE_SIZE) break
        }
        return all
    }

    suspend fun search(
        source: RepositorySource,
        query: String,
        limit: Int = 12,
    ): List<RepositorySuggestion> {
        require(limit > 0) { "limit must be positive" }
        return when (source) {
            RepositorySource.GitHub -> searchGitHub(query, limit)
            RepositorySource.GitLab -> searchGitLab(query, limit)
            RepositorySource.Local -> emptyList()
        }
    }

    private suspend fun searchGitHub(query: String, limit: Int): List<RepositorySuggestion> {
        val tokenProvider = githubTokenProvider ?: return emptyList()
        val token = tokenProvider.getToken().trim().takeIf(String::isNotEmpty) ?: return emptyList()
        val login = cachedGithubLogin?.takeIf { it.first == token }?.second ?: run {
            val response = httpClient.get("$githubBaseUrl/user") { githubHeaders(token) }
            response.requireSuccess("read GitHub account")
            json.decodeFromString<GitHubUser>(response.boundedBodyText()).login.also { cachedGithubLogin = token to it }
        }
        val browsing = query.isBlank()
        // Browsing is the chooser opening: what was kept from last time is dropped there.
        if (browsing) cachedGithubList = null
        val accessible = cachedGithubList?.forToken(token) ?: readPages(if (browsing) 1 else MAX_PAGES) { page ->
            val response = httpClient.get("$githubBaseUrl/user/repos") {
                githubHeaders(token)
                url {
                    parameters.append("affiliation", "owner,collaborator,organization_member")
                    parameters.append("visibility", "all")
                    parameters.append("sort", "updated")
                    parameters.append("direction", "desc")
                    parameters.append("per_page", "$PAGE_SIZE")
                    parameters.append("page", "$page")
                }
            }
            response.requireSuccess("list GitHub repositories")
            json.decodeFromString<List<GitHubRepository>>(response.boundedBodyText())
        }.also { if (!browsing && cachedGithubList?.forToken(token) == null) cachedGithubList = Kept(token, it) }

        val trimmed = query.trim()
        val searched = if (trimmed.isEmpty()) {
            emptyList()
        } else {
            val response = httpClient.get("$githubBaseUrl/search/repositories") {
                githubHeaders(token)
                url {
                    parameters.append("q", "$trimmed in:name")
                    parameters.append("sort", "updated")
                    parameters.append("order", "desc")
                    parameters.append("per_page", "30")
                }
            }
            response.requireSuccess("search GitHub repositories")
            json.decodeFromString<GitHubRepositorySearchResponse>(response.boundedBodyText()).items
        }

        val normalizedQuery = trimmed.lowercase()
        val accessibleUrls = accessible.mapTo(mutableSetOf()) { it.htmlUrl }
        return (searched + accessible)
            .distinctBy(GitHubRepository::id)
            .map { repository ->
                RepositorySuggestion(
                    source = RepositorySource.GitHub,
                    owner = repository.owner.login,
                    name = repository.name,
                    defaultBranch = repository.defaultBranch,
                    webUrl = repository.htmlUrl,
                    ownedByCurrentUser = repository.owner.login.equals(login, ignoreCase = true),
                    description = repository.description,
                )
            }
            .filter { suggestion ->
                normalizedQuery.isEmpty() ||
                    suggestion.fullName.lowercase().contains(normalizedQuery) ||
                    suggestion.description.orEmpty().lowercase().contains(normalizedQuery)
            }
            // With nothing typed this is the list to pick from: as GitHub sent it, most recently updated first.
            .let { if (normalizedQuery.isEmpty()) it.take(maxOf(limit, BROWSE_LIMIT)) else it.sortedForQuery(normalizedQuery, accessibleUrls).take(limit) }
    }

    private suspend fun searchGitLab(query: String, limit: Int): List<RepositorySuggestion> {
        val tokenProvider = gitlabTokenProvider ?: return emptyList()
        val token = tokenProvider.getToken().trim().takeIf(String::isNotEmpty) ?: return emptyList()
        val login = cachedGitlabLogin?.takeIf { it.first == token }?.second ?: run {
            val response = httpClient.get("$gitlabBaseUrl/user") { gitLabHeaders(token) }
            response.requireSuccess("read GitLab account")
            json.decodeFromString<GitLabUser>(response.boundedBodyText()).username.also { cachedGitlabLogin = token to it }
        }
        val browsing = query.isBlank()
        if (browsing) cachedGitlabList = null
        // Membership, not ownership: a project that belongs to a group is still one to pick.
        val accessible = cachedGitlabList?.forToken(token) ?: readPages(if (browsing) 1 else MAX_PAGES) { page ->
            val response = httpClient.get("$gitlabBaseUrl/projects") {
                gitLabHeaders(token)
                url {
                    parameters.append("membership", "true")
                    parameters.append("simple", "true")
                    parameters.append("order_by", "last_activity_at")
                    parameters.append("sort", "desc")
                    parameters.append("per_page", "$PAGE_SIZE")
                    parameters.append("page", "$page")
                }
            }
            response.requireSuccess("list GitLab repositories")
            json.decodeFromString<List<GitLabProject>>(response.boundedBodyText())
        }.also { if (!browsing && cachedGitlabList?.forToken(token) == null) cachedGitlabList = Kept(token, it) }

        val trimmed = query.trim()
        val searched = if (trimmed.isEmpty()) {
            emptyList()
        } else {
            val response = httpClient.get("$gitlabBaseUrl/projects") {
                gitLabHeaders(token)
                url {
                    parameters.append("search", trimmed)
                    parameters.append("simple", "true")
                    parameters.append("order_by", "last_activity_at")
                    parameters.append("sort", "desc")
                    parameters.append("per_page", "30")
                }
            }
            response.requireSuccess("search GitLab repositories")
            json.decodeFromString<List<GitLabProject>>(response.boundedBodyText())
        }

        val memberUrls = accessible.mapTo(mutableSetOf()) { it.webUrl }
        val normalizedQuery = trimmed.lowercase()
        return (searched + accessible)
            .distinctBy(GitLabProject::id)
            .map { project ->
                val path = project.pathWithNamespace.trim('/').split('/').filter(String::isNotBlank)
                RepositorySuggestion(
                    source = RepositorySource.GitLab,
                    owner = path.dropLast(1).joinToString("/"),
                    name = path.lastOrNull() ?: project.name,
                    defaultBranch = project.defaultBranch,
                    webUrl = project.webUrl,
                    ownedByCurrentUser = path.dropLast(1).joinToString("/").equals(login, ignoreCase = true),
                    description = project.description,
                )
            }
            .filter { suggestion ->
                normalizedQuery.isEmpty() ||
                    suggestion.fullName.lowercase().contains(normalizedQuery) ||
                    suggestion.description.orEmpty().lowercase().contains(normalizedQuery)
            }
            .sortedForQuery(normalizedQuery, memberUrls)
            .take(limit)
    }

    private fun io.ktor.client.request.HttpRequestBuilder.githubHeaders(token: String) {
        header(HttpHeaders.Authorization, "Bearer $token")
        header(HttpHeaders.Accept, "application/vnd.github+json")
        header("X-GitHub-Api-Version", "2022-11-28")
    }

    private fun io.ktor.client.request.HttpRequestBuilder.gitLabHeaders(token: String) {
        header("PRIVATE-TOKEN", token)
    }

    private suspend fun HttpResponse.requireSuccess(operation: String) {
        if (status.value in 200..299) return
        val detail = boundedBodyText().take(300)
        error("Unable to $operation: HTTP ${status.value}${detail.takeIf(String::isNotBlank)?.let { ": $it" }.orEmpty()}")
    }
}

/** The user's own first, then the rest they can reach ([accessibleUrls]), and only then what a public search turned up. */
private fun List<RepositorySuggestion>.sortedForQuery(query: String, accessibleUrls: Set<String>): List<RepositorySuggestion> =
    sortedWith(
        compareByDescending<RepositorySuggestion> { it.ownedByCurrentUser }
            .thenByDescending { it.webUrl in accessibleUrls }
            .thenByDescending { query.isNotEmpty() && it.fullName.lowercase().startsWith(query) }
            .thenByDescending { query.isNotEmpty() && it.name.lowercase().startsWith(query) }
            .thenBy { it.fullName.lowercase() },
    )

@Serializable
private data class GitHubUser(val login: String)

@Serializable
private data class GitLabUser(val username: String)

@Serializable
private data class GitHubOwner(val login: String)

@Serializable
private data class GitHubRepository(
    val id: Long,
    val name: String,
    val owner: GitHubOwner,
    @SerialName("default_branch") val defaultBranch: String? = null,
    @SerialName("html_url") val htmlUrl: String,
    val description: String? = null,
)

@Serializable
private data class GitHubRepositorySearchResponse(
    val items: List<GitHubRepository> = emptyList(),
)

@Serializable
private data class GitLabProject(
    val id: Long,
    val name: String,
    @SerialName("path_with_namespace") val pathWithNamespace: String,
    @SerialName("default_branch") val defaultBranch: String? = null,
    @SerialName("web_url") val webUrl: String,
    val description: String? = null,
)
