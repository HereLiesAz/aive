package com.hereliesaz.geministrator.azphalt

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** The `skill` block of a `kind: "skill"` package (azphalt spec/skill.md): the skills it bundles, each at `skills/<id>/SKILL.md`. */
@Serializable
data class AzphaltSkillBlock(val skills: List<AzphaltSkillEntry> = emptyList())

@Serializable
data class AzphaltSkillEntry(val id: String, val name: String? = null, val description: String? = null)

/**
 * Reads a `skill` package as text. Only each declared skill's own `SKILL.md` is kept: the scripts, references and assets a skill may bundle are
 * never stored or run, because the app turns a skill into a role kit of its own writing (`StoreRoleKit`) and has no use for them.
 */
object AzphaltSkillPackages {
    private const val MAX_SKILLS = 16
    private val directoryName = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val json = Json { ignoreUnknownKeys = true }

    /** Path to text for each skill [contents] declares. Throws [IllegalArgumentException] saying what is wrong when the package breaks the rules for its kind. */
    fun files(contents: VerifiedAzphaltPackage): Map<String, String> {
        val manifest = contents.manifest
        require(
            listOf(
                manifest.entry, manifest.runtime, manifest.capabilities, manifest.contributes, manifest.app, manifest.mcp, manifest.pack,
                manifest.script, manifest.composable, manifest.workflow, manifest.role, manifest.llm,
            ).all { it == null } && manifest.assets.isNullOrEmpty(),
        ) { "Skill package ${manifest.id} carries blocks a skill package must not" }
        val block = try {
            json.decodeFromJsonElement(AzphaltSkillBlock.serializer(), requireNotNull(manifest.skill) { "Package ${manifest.id} has no skill block" })
        } catch (malformed: SerializationException) {
            throw IllegalArgumentException("Package ${manifest.id} has a skill block that cannot be read", malformed)
        }
        require(block.skills.size in 1..MAX_SKILLS) { "Package ${manifest.id} must declare 1 to $MAX_SKILLS skills" }
        require(block.skills.all { directoryName.matches(it.id) } && block.skills.distinctBy { it.id }.size == block.skills.size) {
            "Package ${manifest.id} must give each skill its own plain id"
        }
        return block.skills.associate { skill ->
            val path = "skills/${skill.id}/SKILL.md"
            val data = requireNotNull(contents.payload[path]) { "Package ${manifest.id} declares ${skill.id} but has no $path" }
            require(data.size <= AzphaltTextAssetInstaller.MAX_FILE_BYTES) { "$path is larger than ${AzphaltTextAssetInstaller.MAX_FILE_BYTES} bytes" }
            path to data.decodeToString()
        }
    }
}
