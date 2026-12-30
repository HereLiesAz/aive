package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.workflow.RepositoryFileProposal

/**
 * Which files of a GitLab project define its pipeline, beyond the names [RepositoryFileProposal.isAutomationPath] knows. A project may keep
 * its CI configuration at any path (its `ci_config_path` setting) and include any YAML file of its own from there, so the names are read
 * from the project. A change to one of them runs with the project's rights the next time a pipeline starts, so no agent may write it. Pure.
 */
internal object GitLabCiFiles {
    const val DEFAULT_CONFIG = ".gitlab-ci.yml"

    /** The project's configuration file. The setting may also name a file of another project (`path@group/project`) or an address, which is then no file here. */
    fun configPath(ciConfigPath: String?): String? {
        val set = ciConfigPath?.trim().orEmpty()
        return when {
            set.isEmpty() -> DEFAULT_CONFIG
            '@' in set || "://" in set -> null
            else -> normal(set)
        }
    }

    /** The YAML files the configuration [text] includes, as it writes them (`*` and `**` stay wildcards). Files those include in turn are not followed. */
    fun included(text: String): List<String> {
        val block = mutableListOf<String>()
        var inside = false
        for (line in text.lineSequence()) {
            if (line.isBlank() || line.trimStart().startsWith('#')) continue
            if (line.first() !in " \t-") inside = line.startsWith("include:")
            if (inside) block += line
        }
        return block.flatMap { line -> YAML_NAME.findAll(line.substringBefore(" #")).map { normal(it.value) } }.distinct()
    }

    /** Those of [paths] that define the pipeline, given the project's [config] file and what it [includes]. */
    fun touched(paths: List<String>, config: String?, includes: List<String>): List<String> {
        val patterns = includes.map(::wildcard)
        return paths.filter { path ->
            val plain = normal(path)
            RepositoryFileProposal.isAutomationPath(plain) || plain.equals(config, ignoreCase = true) || patterns.any { it.matches(plain) }
        }
    }

    fun isYaml(path: String): Boolean = path.lowercase().let { it.endsWith(".yml") || it.endsWith(".yaml") }

    private fun normal(path: String): String = path.split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")

    private fun wildcard(pattern: String): Regex = Regex(
        pattern.split("**").joinToString(".*") { part -> part.split('*').joinToString("[^/]*") { Regex.escape(it) } },
        RegexOption.IGNORE_CASE,
    )

    private val YAML_NAME = Regex("""[^\s'"\[\],{}]+\.ya?ml""", RegexOption.IGNORE_CASE)
}
