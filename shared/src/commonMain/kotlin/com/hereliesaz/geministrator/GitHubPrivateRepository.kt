package com.hereliesaz.geministrator

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.memory.MemoryBackupDestination
import com.hereliesaz.geministrator.memory.MemoryBackupDestinationKind
import com.hereliesaz.geministrator.memory.MemorySyncFile
import com.hereliesaz.geministrator.memory.SyncedMemory
import com.hereliesaz.geministrator.memory.asMemoryBackupFileName
import com.hereliesaz.geministrator.net.boundedBodyText
import com.russhwolf.settings.Settings
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * The keeper's private repository on GitHub, made with their sign-in (docs/Private-Repository.md): what swarms produce, archived hives,
 * sealed memory backups and the sealed memory their devices share. It is off until the keeper switches it on. Nothing is sent to a repository that is not private.
 */

/** GitHub said no, or the repository cannot be used. The message carries no token. */
class PrivateRepositoryException(message: String) : Exception(message)

/** The repository [NAME] of whoever [token] belongs to, read and written through GitHub's REST API. */
class GitHubPrivateRepository(
    client: HttpClient,
    private val token: String,
    private val apiUrl: String = "https://api.github.com",
) {
    // The token is never carried to wherever a redirect points.
    private val client = client.config { followRedirects = false }
    private val writing = Mutex()

    /** "owner/name" of the repository, made if it is not there. Throws when the one there is not private. */
    suspend fun ensure(): String = open().fullName

    private class Found(val fullName: String, val branch: String)

    /** Looked up again before every write: a repository made public since the last one is refused. */
    private suspend fun open(): Found {
        val login = json(client.get("$apiUrl/user") { github() }, "read the account").text("login")
        val there = client.get("$apiUrl/repos/${login.encodeURLPathPart()}/$NAME") { github() }
        val repository = if (there.status.value == 404) {
            val made = client.post("$apiUrl/user/repos") {
                github()
                sends(
                    buildJsonObject {
                        put("name", NAME)
                        put("description", DESCRIPTION)
                        put("private", true)
                        // A first commit, so that there is a branch to write to.
                        put("auto_init", true)
                    },
                )
            }
            json(made, "make the private repository")
        } else {
            json(there, "read the private repository")
        }
        val fullName = repository.text("full_name")
        if (repository["private"]?.jsonPrimitive?.booleanOrNull != true) {
            throw PrivateRepositoryException("$fullName is not private, so nothing was sent to it")
        }
        return Found(fullName, repository.text("default_branch"))
    }

    /** Writes [files] (path to text) as one commit, leaving every other file as it is. */
    suspend fun put(files: Map<String, String>, message: String): String = checkNotNull(write(files, message) { _, _ -> true })

    /** [put], building only on a head that [onto] accepts; null, with nothing written, when it does not. */
    private suspend fun write(
        files: Map<String, String>,
        message: String,
        onto: suspend (Found, String) -> Boolean,
    ): String? = writing.withLock {
        require(files.isNotEmpty()) { "Nothing to write" }
        require(files.keys.all(::isSafePath)) { "A path leaves the repository" }
        val repository = open()
        val api = "$apiUrl/repos/${repository.fullName}/git"
        val branch = repository.branch.encodeURLPathPart()
        repeat(ATTEMPTS) { attempt ->
            val head = head(repository)
            if (!onto(repository, head)) return@withLock null
            val base = json(client.get("$api/commits/$head") { github() }, "read the last commit").obj("tree").text("sha")
            val tree = json(
                client.post("$api/trees") {
                    github()
                    sends(
                        buildJsonObject {
                            put("base_tree", base)
                            putJsonArray("tree") {
                                files.forEach { (path, content) ->
                                    addJsonObject {
                                        put("path", path)
                                        put("mode", "100644")
                                        put("type", "blob")
                                        put("content", content)
                                    }
                                }
                            }
                        },
                    )
                },
                "write the files",
            ).text("sha")
            val commit = json(
                client.post("$api/commits") {
                    github()
                    sends(
                        buildJsonObject {
                            put("message", message)
                            put("tree", tree)
                            putJsonArray("parents") { add(JsonPrimitive(head)) }
                        },
                    )
                },
                "commit the files",
            ).text("sha")
            val moved = client.patch("$api/refs/heads/$branch") {
                github()
                sends(buildJsonObject { put("sha", commit); put("force", false) })
            }
            // Something else was written in between (another device): read the branch again and put the files on top of it.
            if (moved.status.value != 422 || attempt == ATTEMPTS - 1) {
                json(moved, "move the branch")
                return@withLock repository.fullName
            }
        }
        repository.fullName
    }

    /** The text of [path], or null when there is no such file. */
    suspend fun read(path: String): String? {
        require(isSafePath(path)) { "A path leaves the repository" }
        return raw(open(), path)
    }

    /** The text of [path] with GitHub's mark of that version of it, both as of one commit; null when there is no such file. */
    suspend fun readMarked(path: String): Pair<String, String>? {
        require(isSafePath(path)) { "A path leaves the repository" }
        val repository = open()
        val head = head(repository)
        val mark = markOf(repository, path, head) ?: return null
        val text = raw(repository, path, head) ?: return null
        return text to mark
    }

    /**
     * Writes [content] to [path] only while the file there still has [mark] (null: there is still no file). False, with nothing written,
     * when it does not: another device wrote it since it was read.
     */
    suspend fun replace(path: String, content: String, mark: String?, message: String): Boolean {
        // What is written must be something [read] can take back.
        if (content.encodeToByteArray().size > MAX_READ_BYTES) {
            throw PrivateRepositoryException("$path is larger than can be read back, so it was not sent")
        }
        return write(mapOf(path to content), message) { repository, head -> markOf(repository, path, head) == mark } != null
    }

    private suspend fun head(repository: Found): String = json(
        client.get("$apiUrl/repos/${repository.fullName}/git/ref/heads/${repository.branch.encodeURLPathPart()}") { github() },
        "read the branch",
    ).obj("object").text("sha")

    /** The mark (blob sha) of the file at [path] as of [commit], from its folder's listing, which carries no file content. */
    private suspend fun markOf(repository: Found, path: String, commit: String): String? {
        val folder = encoded(path.substringBeforeLast('/', ""))
        val response = client.get("$apiUrl/repos/${repository.fullName}/contents/$folder") {
            github()
            parameter("ref", commit)
        }
        if (response.status.value == 404) return null
        val listing = Json.parseToJsonElement(checked(response, "list $folder", MAX_REPLY_BYTES)) as? JsonArray
            ?: throw PrivateRepositoryException("GitHub's reply is not a list of files")
        val name = path.substringAfterLast('/')
        return listing.map { it.jsonObject }.firstOrNull { it.text("name") == name }?.text("sha")
    }

    private suspend fun raw(repository: Found, path: String, commit: String? = null): String? {
        val response = client.get("$apiUrl/repos/${repository.fullName}/contents/${encoded(path)}") {
            github(accept = "application/vnd.github.raw+json")
            commit?.let { parameter("ref", it) }
        }
        if (response.status.value == 404) return null
        return checked(response, "read $path", MAX_READ_BYTES)
    }

    private fun encoded(path: String): String = path.split('/').joinToString("/") { it.encodeURLPathPart() }

    private fun HttpRequestBuilder.github(accept: String = "application/vnd.github+json") {
        header(HttpHeaders.Authorization, "Bearer $token")
        header(HttpHeaders.Accept, accept)
    }

    private fun HttpRequestBuilder.sends(value: JsonObject) {
        contentType(ContentType.Application.Json)
        setBody(value.toString())
    }

    private suspend fun checked(response: HttpResponse, doing: String, maxBytes: Int): String {
        val text = response.boundedBodyText(maxBytes)
        if (response.status.value !in 200..299) {
            val said = runCatching { Json.parseToJsonElement(text).jsonObject["message"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            throw PrivateRepositoryException("Could not $doing: HTTP ${response.status.value}" + said?.let { ", $it" }.orEmpty())
        }
        return text
    }

    private suspend fun json(response: HttpResponse, doing: String): JsonObject =
        Json.parseToJsonElement(checked(response, doing, MAX_REPLY_BYTES)).jsonObject

    private fun JsonObject.text(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull ?: throw PrivateRepositoryException("GitHub's reply has no $key")

    private fun JsonObject.obj(key: String): JsonObject =
        this[key]?.jsonObject ?: throw PrivateRepositoryException("GitHub's reply has no $key")

    companion object {
        /** One repository for every device the keeper signs in on. */
        const val NAME = "aive-keep"
        private const val DESCRIPTION = "What the Aive made and kept for you. Keep it private."
        private const val ATTEMPTS = 3
        private const val MAX_REPLY_BYTES = 4 * 1024 * 1024
        private const val MAX_READ_BYTES = 64 * 1024 * 1024

        fun isSafePath(path: String): Boolean =
            path.split('/').all { it.isNotEmpty() && it != "." && it != ".." && !it.equals(".git", ignoreCase = true) } &&
                !path.startsWith(".github/", ignoreCase = true) && '\\' !in path
    }
}

/** The sealed memory backup, kept in the private repository. One file; git keeps the earlier ones. */
class GitHubMemoryBackupDestination(private val repository: GitHubPrivateRepository) : MemoryBackupDestination {
    override val kind: MemoryBackupDestinationKind = MemoryBackupDestinationKind.GitHub
    private var name = DEFAULT_NAME

    override suspend fun save(suggestedName: String, sealed: String): String {
        name = suggestedName
        val path = pathOf(suggestedName)
        return repository.put(mapOf(path to sealed), "Memory backup") + "/" + path
    }

    override suspend fun load(): String? = repository.read(pathOf(name))

    private fun pathOf(name: String) = "backups/" + name.asMemoryBackupFileName()

    private companion object {
        const val DEFAULT_NAME = "The Aive memory"
    }
}

/** The sealed memory the keeper's devices share: one file in the private repository (memory/MemorySync.kt). */
class GitHubMemorySyncFile(private val repository: GitHubPrivateRepository) : MemorySyncFile {
    override suspend fun read(): SyncedMemory? = repository.readMarked(PATH)?.let { (sealed, mark) -> SyncedMemory(sealed, mark) }

    override suspend fun replace(sealed: String, mark: String?): Boolean = repository.replace(PATH, sealed, mark, "Memory sync")

    companion object {
        const val PATH = "sync/memory.aive-memory"
    }
}

/**
 * The private repository in use, set by the app while the keeper is signed in and has it switched on, and what has been sent to it.
 */
object PrivateRepositoryKeeper {
    /** Replaced by tests. Null where the platform has no settings store: the feature is then off. */
    internal var settings: Settings? = runCatching { Settings() }.getOrNull()

    private var switched by mutableStateOf(settings?.getBoolean(ON, false) == true)

    var on: Boolean
        get() = switched
        set(value) {
            settings?.putBoolean(ON, value)
            switched = value
            if (!value) {
                repository = null
                problem = null
            }
        }

    private var syncing by mutableStateOf(settings?.getBoolean(SYNC, false) == true)

    /** Whether the keeper has switched memory sync on. It runs when they ask, and only while the repository is in use. */
    var sync: Boolean
        get() = syncing
        set(value) {
            settings?.putBoolean(SYNC, value)
            syncing = value
        }

    var repository: GitHubPrivateRepository? by mutableStateOf(null)

    /** Why the last thing sent did not arrive, in GitHub's words; null once something has. */
    var problem: String? by mutableStateOf(null)
        private set

    private val sending = Mutex()

    /** Runs [work] against the repository and remembers whether it arrived. Null when there is no repository or it did not. */
    suspend fun <T> attempt(work: suspend (GitHubPrivateRepository) -> T): T? {
        val into = repository ?: return null
        return try {
            work(into).also { problem = null }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            problem = failed.message.orEmpty()
            null
        }
    }

    private fun sent(runId: String): Set<String> =
        settings?.getStringOrNull("aive.keep.sent.$runId").orEmpty().split('\n').filter(String::isNotBlank).toSet()

    /** Whether [run] has something not yet sent. Asked on every change to a live swarm, so it reads only the list. */
    internal fun unsent(definition: WorkflowDefinition, run: WorkflowRun): Boolean {
        if (repository == null) return false
        val already = sent(run.id.value)
        return artifactEntries(definition, run).any { it.artifact.id.value !in already && ArtifactFilePlanner.contentOf(it.artifact) != null }
    }

    /** Sends what [run] has produced and not yet sent, as one commit. Anything shaped like a key is masked first. */
    internal suspend fun sendFiles(project: Project, definition: WorkflowDefinition, run: WorkflowRun, runNumber: Int?) {
        sending.withLock {
            val already = sent(run.id.value)
            // The plan names all of the run's files, so a numbered name stays the same from one sending to the next.
            val files = ArtifactFilePlanner.plan(definition, run, runNumber, artifactEntries(definition, run))
                .filter { it.artifactId !in already }
            if (files.isEmpty()) return
            val folder = "files/" + hiveFolder(project)
            attempt { into ->
                into.put(
                    files.associate { "$folder/${it.subfolder}/${it.fileName}" to ControlRedaction.scrubDocument(it.content) },
                    "${files.size} files from ${definition.name}",
                )
            } ?: return
            settings?.putString("aive.keep.sent.${run.id.value}", (already + files.map { it.artifactId }).joinToString("\n"))
        }
    }

    /** Whether [project]'s archive, as of when it was archived, has been sent. */
    internal fun archiveSent(project: Project): Boolean =
        settings?.getLongOrNull("aive.keep.archive.${project.id.value}") == project.archivedAtEpochMillis

    /** Sends the archived hive [project] as its `.ive` file, [content]. */
    internal suspend fun sendArchive(project: Project, content: String) {
        val archivedAt = project.archivedAtEpochMillis ?: return
        sending.withLock {
            attempt { it.put(mapOf("archives/" + hiveFolder(project) + ".ive" to content), "Archive ${project.name}") } ?: return
            settings?.putLong("aive.keep.archive.${project.id.value}", archivedAt)
        }
    }

    private fun hiveFolder(project: Project): String =
        ArtifactFilePlanner.safeName("${project.name} ${project.id.value.takeLast(8)}", "hive")

    private const val ON = "aive.keep.on"
    private const val SYNC = "aive.keep.sync"
}
