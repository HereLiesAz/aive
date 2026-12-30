package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId

/**
 * Role kits from a signed Store package (docs/Local-CLI-Agents.md, "Role kits"): an Azphalt `skill` package (azphalt spec/skill.md), installed and
 * verified by the text-asset path (`AzphaltTextAssetInstaller`: digests, signature, trust chain, size bounds). Each `skills/<id>/SKILL.md` becomes
 * a role; nothing else is read. The package never names a path on the keeper's computer: [RoleKit] decides every file name and place from the id,
 * and writes only text. The front matter gives the name and description and is otherwise dropped, so a skill cannot pre-approve a tool or set a
 * hook. A skill that would run a command when it loads is left out. The role has no authority and no capability, so its kit grants nothing.
 */
object StoreRoleKit {
    private const val MAX_ROLES = 16
    private val path = Regex("""skills/([^/]+)/SKILL\.md""")

    /** The roles in [files] (path -> text) of one installed package. */
    fun roles(files: Map<String, String>): List<RoleDefinition> =
        files.entries.sortedBy { it.key }.mapNotNull { (file, text) ->
            val id = path.matchEntire(file)?.groupValues?.get(1) ?: return@mapNotNull null
            if (PluginKit.runsCommand(text)) null else role(id, text)
        }.distinctBy { it.id }.take(MAX_ROLES)

    private fun role(id: String, text: String): RoleDefinition {
        val lines = text.lines()
        val end = if (lines.first().trim() == "---") lines.drop(1).indexOfFirst { it.trim() == "---" } else -1
        val front = if (end >= 0) lines.subList(1, end + 1) else emptyList()
        val body = if (end >= 0) lines.drop(end + 2) else lines
        return RoleDefinition(
            id = RoleDefinitionId("store-" + RoleKit.slug(id)),
            name = (field(front, "name") ?: id).take(80),
            description = field(front, "description").orEmpty().take(800),
            instructions = body.joinToString("\n").trim(),
        )
    }

    /** The value of a top-level [key] in YAML front matter: a plain or quoted one-line value, or the indented lines of a `>` or `|` block. */
    private fun field(front: List<String>, key: String): String? {
        val at = front.indexOfFirst { it.startsWith("$key:") }
        if (at < 0) return null
        val value = front[at].removePrefix("$key:").trim()
        val text = if (value.isEmpty() || value.first() == '>' || value.first() == '|') {
            front.drop(at + 1).takeWhile { it.isBlank() || it.startsWith(" ") }.joinToString(" ") { it.trim() }
        } else {
            value.trim('"', '\'')
        }
        return text.trim().ifEmpty { null }
    }
}
