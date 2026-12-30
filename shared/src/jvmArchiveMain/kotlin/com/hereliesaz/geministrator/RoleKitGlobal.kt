package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.RoleAuthority
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.providers.cli.KitFile
import com.hereliesaz.geministrator.providers.cli.KitFileKind
import com.hereliesaz.geministrator.providers.cli.RoleKit
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One thing a global install wrote, as the manifest records it. */
@Serializable
data class RoleKitManifestEntry(
    val role: String,
    val provider: String,
    /** Absolute path of the file. */
    val path: String,
    /** `whole` (a file of the app's own) or `block` (a delimited block inside a file that may be the keeper's). */
    val kind: String,
    /** SHA-256 of the file (whole) or of the block text (block) as written, to tell later whether it was changed. */
    val sha256: String,
    /** True when the app made the file (a block in a file that did not exist), so Remove may delete it once it is empty. */
    val createdFile: Boolean = false,
)

@Serializable
data class RoleKitManifest(val entries: List<RoleKitManifestEntry> = emptyList())

/** One file or block a global install would write. */
data class RoleKitGlobalTarget(val provider: String, val file: File, val kit: KitFile)

/**
 * The opt-in, per-role install of a role's kit into each vendor CLI's own user config (docs/Local-CLI-Agents.md, "Role kits").
 * Only app-namespaced places: a file of the app's own (`aive-<role>`), or one delimited block inside a single-file format.
 * A manifest records everything written; [remove] deletes exactly that and nothing else; [check] reports drift.
 * Nothing is written without [install] being asked, which the screen does only after showing [describe] and a yes.
 *
 * [home] is the user's home folder; on a phone, the home folder of the hidden Linux runtime. [vendorFolders] are the folders the person's own
 * environment moved elsewhere, by their usual place under it. [shown] is how a path is said.
 */
class RoleKitGlobal(
    private val home: File = File(System.getProperty("user.home").orEmpty()),
    private val vendorFolders: Map<String, File> = movedFolders(System.getenv()),
    private val manifestFile: File = File(File(System.getProperty("user.home").orEmpty(), ".aive"), "role-kits-manifest.json"),
    private val shown: (String) -> String = { it },
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    /** What a global install of [role] would write for the CLIs in [providerIds] that have a verified global location. */
    fun targets(role: RoleDefinition, providerIds: Collection<String>): List<RoleKitGlobalTarget> {
        val mayEdit = AgentCapability.RepositoryWrite in role.capabilitiesRequired || RoleAuthority.Implement in role.authorities
        return providerIds.sorted().flatMap { provider -> targetsFor(provider, RoleKit.globalFilesFor(provider, role, mayEdit)) }
    }

    /** [kits] (paths relative to the home folder) as targets for [provider]; one that would leave its root is dropped. */
    fun targetsFor(provider: String, kits: List<KitFile>): List<RoleKitGlobalTarget> {
        val base = home.canonicalFile
        return kits.mapNotNull { kit ->
            val moved = vendorFolders.entries.firstOrNull { kit.relativePath.startsWith(it.key) }
            val allowedRoot = moved?.value?.canonicalFile ?: base
            val file = File(allowedRoot, kit.relativePath.removePrefix(moved?.key.orEmpty()))
            if (kit.relativePath.contains("..") || !file.canonicalFile.toPath().startsWith(allowedRoot.toPath())) null
            else RoleKitGlobalTarget(provider, file, kit)
        }
    }

    /** Plain words for each thing [install] would do, shown before the first install. */
    fun describe(targets: List<RoleKitGlobalTarget>): List<String> = targets.map {
        val exists = it.file.exists()
        when (it.kit.kind) {
            KitFileKind.Whole -> if (exists) "${shown(it.file.path)}: a file is already there; it is left alone unless The Aive wrote it" else "Create ${shown(it.file.path)}"
            KitFileKind.Block -> if (exists) "Add a marked block to ${shown(it.file.path)} (the rest of the file is not touched)" else "Create ${shown(it.file.path)} holding one marked block"
        }
    }

    /** Writes [targets] and records them. Returns the lines saying what was done and what was left alone. */
    @Synchronized
    fun install(slug: String, targets: List<RoleKitGlobalTarget>): List<String> {
        val manifest = read()
        val said = mutableListOf<String>()
        var entries = manifest.entries
        for (t in targets) {
            val old = entries.firstOrNull { it.path == t.file.path && it.role == slug }
            val exists = t.file.exists()
            if (java.nio.file.Files.isSymbolicLink(t.file.toPath())) { said += "${shown(t.file.path)}: left alone (a symbolic link)"; continue }
            when (t.kit.kind) {
                KitFileKind.Whole -> {
                    if (exists && old == null) { said += "${shown(t.file.path)}: left alone (a file of that name is already there)"; continue }
                    t.file.parentFile.mkdirs()
                    t.file.writeText(t.kit.content)
                    entries = entries.filterNot { it === old } + RoleKitManifestEntry(slug, t.provider, t.file.path, "whole", sha(t.kit.content))
                }
                KitFileKind.Block -> {
                    val original = if (exists) t.file.readText() else ""
                    t.file.parentFile.mkdirs()
                    t.file.writeText(RoleKit.mergeBlock(original, slug, t.kit.content))
                    val block = RoleKit.extractBlock(t.file.readText(), slug).orEmpty()
                    entries = entries.filterNot { it === old } + RoleKitManifestEntry(slug, t.provider, t.file.path, "block", sha(block), createdFile = old?.createdFile ?: !exists)
                }
            }
            said += "${shown(t.file.path)}: written"
        }
        write(RoleKitManifest(entries))
        return said
    }

    /** Roles with something in the manifest. */
    fun installedRoles(): Set<String> = read().entries.map { it.role }.toSet()

    /** Deletes exactly what the manifest says [slug] wrote (its files; its blocks, and a file the app made once empty). Returns what was done. */
    fun remove(slug: String): List<String> = removeExcept(slug, emptySet())

    /** [remove], but for the files in [keep] (absolute paths), which stay as they are and stay recorded. */
    @Synchronized
    fun removeExcept(slug: String, keep: Set<String>): List<String> {
        val manifest = read()
        val mine = manifest.entries.filter { it.role == slug && it.path !in keep }
        val said = mutableListOf<String>()
        for (e in mine) {
            val file = File(e.path)
            if (!file.isFile) { said += "${shown(e.path)}: already gone"; continue }
            if (e.kind == "whole") {
                file.delete()
                // The folders of the app's own above it go too, once empty: up to the one named `aive-`, and never past it.
                val above = generateSequence(file.parentFile) { it.parentFile }.take(MAX_OWN_DEPTH).toList()
                above.take(above.indexOfFirst { it.name.startsWith("aive-") } + 1).forEach { if (it.list()?.isEmpty() == true) it.delete() }
                said += "${shown(e.path)}: deleted"
            } else {
                val rest = RoleKit.stripBlock(file.readText(), slug)
                if (e.createdFile && rest.isBlank()) { file.delete(); said += "${shown(e.path)}: deleted (The Aive made it)" }
                else { file.writeText(rest); said += "${shown(e.path)}: block removed" }
            }
        }
        if (mine.isNotEmpty()) write(RoleKitManifest(manifest.entries - mine.toSet()))
        return said
    }

    /** Whether each recorded item is still as written: `ok`, `changed` (edited since) or `missing`. */
    fun check(slug: String): List<String> = read().entries.filter { it.role == slug }.map { e ->
        val file = File(e.path)
        val state = when {
            !file.isFile -> "missing"
            else -> {
                val now = if (e.kind == "whole") file.readText() else RoleKit.extractBlock(file.readText(), slug)
                when { now == null -> "missing"; sha(now) == e.sha256 -> "ok"; else -> "changed" }
            }
        }
        "${shown(e.path)}: $state"
    }

    private fun read(): RoleKitManifest =
        runCatching { json.decodeFromString(RoleKitManifest.serializer(), manifestFile.readText()) }.getOrDefault(RoleKitManifest())

    private fun write(manifest: RoleKitManifest) {
        manifestFile.parentFile?.mkdirs()
        val tmp = File(manifestFile.path + ".tmp")
        tmp.writeText(json.encodeToString(RoleKitManifest.serializer(), manifest))
        java.nio.file.Files.move(tmp.toPath(), manifestFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    private fun sha(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        private const val MAX_OWN_DEPTH = 3

        /** The vendor folders [environment] moves, by the place they usually have: `CODEX_HOME`, `COPILOT_HOME`, and Crush's `CRUSH_GLOBAL_CONFIG` or `XDG_CONFIG_HOME`. */
        fun movedFolders(environment: Map<String, String>): Map<String, File> = buildMap {
            fun folder(name: String) = environment[name]?.takeIf { it.isNotBlank() }?.let(::File)
            folder("CODEX_HOME")?.let { put(".codex/", it) }
            folder("COPILOT_HOME")?.let { put(".copilot/", it) }
            (folder("CRUSH_GLOBAL_CONFIG") ?: folder("XDG_CONFIG_HOME")?.let { File(it, "crush") })?.let { put(".config/crush/", it) }
        }
    }
}
