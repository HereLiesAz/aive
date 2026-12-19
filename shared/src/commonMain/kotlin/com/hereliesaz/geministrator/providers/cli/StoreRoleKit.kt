package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId

/**
 * Role kits from a signed Store package (docs/Local-CLI-Agents.md, "Role kits"). The package is an ordinary Azphalt `asset` package of asset
 * type `skill-kit`, installed and verified by the existing text-asset path (`AzphaltTextAssetInstaller`: digests, signature, trust chain, size
 * bounds, `.md` only). It carries one markdown file per role, `kit/<slug>.md`, and nothing else is read. The package never names a path on
 * the keeper's computer: [RoleKit] decides every file name and place from the slug, and writes only text. A kit from the Store
 * has no authority and no capability, so the text it produces says read-only and grants nothing.
 *
 * File format: the first `# ` heading is the role's name, the first paragraph after it is its description, and the rest are its instructions.
 */
object StoreRoleKit {
    const val PREFIX = "kit/"
    private const val MAX_ROLES = 16

    /** The roles in [files] (path -> text) of one installed package; files outside `kit/<slug>.md`, or with an unsafe slug, are ignored. */
    fun roles(files: Map<String, String>): List<RoleDefinition> =
        files.entries.asSequence()
            .filter { (path, _) -> path.startsWith(PREFIX) && path.endsWith(".md") && path.count { it == '/' } == 1 }
            .sortedBy { it.key }
            .take(MAX_ROLES)
            .mapNotNull { (path, text) ->
                val slug = path.removePrefix(PREFIX).removeSuffix(".md")
                if (slug.isEmpty() || slug.length > 40 || !slug.all { it in 'a'..'z' || it in '0'..'9' || it == '-' } || slug.startsWith("-") || slug.endsWith("-")) null
                else parse("store-$slug", slug, text)
            }
            .toList()

    private fun parse(id: String, slug: String, text: String): RoleDefinition {
        val lines = text.lines()
        val headingAt = lines.indexOfFirst { it.startsWith("# ") }
        val name = if (headingAt >= 0) lines[headingAt].removePrefix("# ").trim().ifEmpty { slug } else slug
        val after = if (headingAt >= 0) lines.drop(headingAt + 1) else lines
        val trimmed = after.dropWhile { it.isBlank() }
        val description = trimmed.takeWhile { it.isNotBlank() }.joinToString(" ").trim()
        val instructions = trimmed.dropWhile { it.isNotBlank() }.joinToString("\n").trim()
        return RoleDefinition(id = RoleDefinitionId(id), name = name.take(80), description = description.take(800), instructions = instructions)
    }
}
