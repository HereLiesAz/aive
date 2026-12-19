package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.activeRoles
import com.hereliesaz.geministrator.domain.resolveRoleCollection
import com.hereliesaz.geministrator.hostbridge.HostBridgeEngine
import com.hereliesaz.geministrator.hostbridge.HostBridgeLinks
import com.hereliesaz.geministrator.hostbridge.HostKitFile
import com.hereliesaz.geministrator.hostbridge.HostServices
import com.hereliesaz.geministrator.hostbridge.RuntimeHostServices
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.providers.cli.KitFile
import com.hereliesaz.geministrator.providers.cli.KitFileKind
import com.hereliesaz.geministrator.providers.cli.RoleKit
import com.hereliesaz.geministrator.workflow.schedule.WorkflowScheduleStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.security.SecureRandom
import java.util.Base64

/**
 * Builds the two-way tie-in for the desktop app and `aive serve` (docs/MCP.md, "Two-way tie-in"): the engine, wired to this computer's
 * memory layer, schedule store, linked repositories (read-only `git`), and the role kit of a role. The control API reaches it only
 * through [HostBridgeEngine]; the person answers its requests on the Host desk in Settings.
 */
object DesktopHostServices {
    fun create(
        runtime: () -> ApplicationRuntime?,
        memory: MemoryLayerController?,
        /** The schedule store; null where nothing ticks schedules (the headless engine has no ticker), so hosts are told Schedules is not available. */
        schedules: WorkflowScheduleStore?,
        dataDir: File = File(System.getProperty("user.home"), ".aive/host-bridge"),
        audit: (String) -> Unit = { com.hereliesaz.geministrator.log.AppLog.record("host", it) },
        /** Whether a screen is there to answer requests: the app's own Host desk always is; `aive serve` has one only while `aive desk` is attached. */
        deskPresent: () -> Boolean = { true },
        /** With no desk, a request unanswered this long is declined (null: it waits). */
        declineUnattendedAfterMillis: Long? = null,
        changes: com.hereliesaz.geministrator.hostbridge.SessionWorkspaces? = SessionRepoWorkspaces(),
    ): HostBridgeEngine {
        val random = SecureRandom()
        fun token(bytes: Int) = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(bytes).also(random::nextBytes))
        val attachments = HostKitAttachments(File(dataDir, "kits.json"))
        // What an earlier run of the app left in a checkout (it quit or crashed with a kit attached) is taken out first.
        runCatching { attachments.sweepLeftovers() }

        suspend fun kit(roleId: String, hostKind: String): List<KitFile> {
            val r = runtime() ?: return emptyList()
            val role = activeRoles(resolveRoleCollection(r.persistence.roles.all())).firstOrNull { it.id.value == roleId } ?: return emptyList()
            val provider = when (hostKind) { "claude" -> "cli-claude"; "codex" -> "cli-codex"; "gemini" -> "cli-gemini"; else -> null }
            // Read-only: a joined session never edits through The Aive, so the kit is the read-only form of the role.
            return if (provider != null) RoleKit.filesFor(provider, role, mayEdit = false)
            else listOf(KitFile("aive-${RoleKit.slugOf(role)}.md", RoleKit.body(role, mayEdit = false), KitFileKind.Whole))
        }

        // Each is a declared suspend function type, so the lambda is a suspend lambda; they are offered only where a memory layer exists.
        val searchMemory: suspend (String, Int) -> List<JsonObject> = { q, limit ->
            checkNotNull(memory).recallForHost(q, limit).map { hit ->
                buildJsonObject {
                    put("id", hit.node.id.value)
                    put("kind", hit.node.kind.name)
                    put("text", hit.node.text)
                    put("score", hit.score.toDouble())
                }
            }
        }
        val readMemory: suspend (String) -> JsonObject? = { id ->
            checkNotNull(memory).nodeForHost(id)?.let { node ->
                buildJsonObject { put("id", node.id.value); put("kind", node.kind.name); put("text", node.text); put("recordedAt", node.createdAtEpochMillis) }
            }
        }
        val bankMemory: suspend (String, String, String) -> Boolean = { text, title, source ->
            checkNotNull(memory).bankKeeperMemory(text, title, suggestMechanisms = false, source = source) != null
        }

        val services = HostServices(
            roles = RuntimeHostServices.roles(runtime),
            memorySearch = searchMemory.takeIf { memory != null },
            memoryRead = readMemory.takeIf { memory != null },
            bankMemory = bankMemory.takeIf { memory != null },
            schedules = schedules?.let { RuntimeHostServices.schedules(it) },
            hiveExists = RuntimeHostServices.hiveExists(runtime),
            applySchedule = schedules?.let { RuntimeHostServices.applySchedule(it, { System.currentTimeMillis() }, { token(9) }) },
            packages = { q -> HostBridgeLinks.searchPackages(q) },
            packageDetail = { id -> HostBridgeLinks.packageDetail(id) },
            repositories = RuntimeHostServices.repositories(runtime),
            repositoryStatus = RuntimeHostServices.repositoryStatus(runtime) { path -> localRepositoryStatus(File(path)) },
            kitFiles = { roleId, hostKind -> kit(roleId, hostKind).map { HostKitFile(it.relativePath, it.content, it.kind == KitFileKind.Whole) } },
            previewAttach = { roleId, hostKind, checkout ->
                val files = if (hostKind in setOf("claude", "codex", "gemini")) kit(roleId, hostKind) else emptyList()
                if (files.isEmpty()) listOf("This kind of host has no file format The Aive has checked, so nothing can be written for it.")
                else attachments.preview(checkout, files)
            },
            attachKit = { sessionId, roleId, hostKind, checkout ->
                val files = kit(roleId, hostKind)
                attachments.attach(sessionId, checkout, RoleKit.slug(roleId), files)
            },
            detachKit = { sessionId -> attachments.detach(sessionId) },
            changes = changes,
        )
        return HostBridgeEngine(
            services = services,
            now = { System.currentTimeMillis() },
            newId = { token(12) },
            newKey = { token(24) },
            auditSink = audit,
            deskPresent = deskPresent,
            declineUnattendedAfterMillis = declineUnattendedAfterMillis,
        )
    }

    /** What `git` says about a working copy on this computer, read-only and bounded: the branch, how many files differ, and the branch names. */
    internal fun localRepositoryStatus(dir: File): JsonObject? {
        if (!dir.isDirectory) return null
        val status = runGit(dir, listOf("status", "--porcelain=v1", "-b", "--untracked-files=no")) ?: return null
        if (status.first != 0) return null
        val lines = status.second.lines().filter { it.isNotBlank() }
        val header = lines.firstOrNull { it.startsWith("## ") }?.removePrefix("## ").orEmpty()
        val branches = runGit(dir, listOf("for-each-ref", "--format=%(refname:short)", "--count=30", "refs/heads"))
            ?.takeIf { it.first == 0 }?.second?.lines()?.filter { it.isNotBlank() }.orEmpty()
        return buildJsonObject {
            put("branch", header.take(200))
            put("changedFiles", lines.count { !it.startsWith("## ") })
            put("branches", JsonArray(branches.take(30).map { JsonPrimitive(it.take(100)) }))
        }
    }
}
