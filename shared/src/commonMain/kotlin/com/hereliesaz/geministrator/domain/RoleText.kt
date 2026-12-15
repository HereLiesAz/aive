package com.hereliesaz.geministrator.domain

/**
 * The names and descriptions of the starting-template roles ([RoleStartingTemplates]) in the person's language. The app installs them
 * as it draws (`ProvideRoleText`), because a role's name is read in many places outside composition (the log, the projections).
 * The stored role is never changed: its English name and description stay what saved data, prompts and the catalog read, and the
 * localized text is used only while the stored text is still the template's own (a role the person renamed or rewrote keeps their words).
 */
object RoleText {
    @kotlin.concurrent.Volatile
    private var names: Map<String, String> = emptyMap()

    @kotlin.concurrent.Volatile
    private var descriptions: Map<String, String> = emptyMap()

    private val known: List<RoleDefinition> by lazy { RoleStartingTemplates.roles + BuiltInRoles.all + HallMonitorRole.definition }
    private val templateNames: Map<String, String> by lazy { known.associate { it.id.value to it.name } }
    private val templateDescriptions: Map<String, String> by lazy { known.associate { it.id.value to it.description } }

    fun install(names: Map<String, String>, descriptions: Map<String, String>) {
        this.names = names
        this.descriptions = descriptions
    }

    /** The localized name for role [id] when its [stored] name is still the template's own; null otherwise. */
    fun name(id: String?, stored: String): String? =
        id?.takeIf { templateNames[it] == stored }?.let { names[it] }?.takeIf { it.isNotBlank() }

    /** The localized description for role [id] when its [stored] description is still the template's own; null otherwise. */
    fun description(id: String?, stored: String): String? =
        id?.takeIf { templateDescriptions[it] == stored }?.let { descriptions[it] }?.takeIf { it.isNotBlank() }
}
