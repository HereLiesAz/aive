package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.RoleStartingTemplates

/**
 * Where a CLI run finds the role it works as, to write that role's kit ([com.hereliesaz.geministrator.providers.cli.RoleKit]) into its
 * worktree. It knows the built-in and starting-template roles; a host that stores the keeper's own roles sets [installed] so edited and
 * hatched roles are found too. A role it cannot find gets no kit and the run goes ahead as before.
 */
object RoleKitSource {
    @kotlin.concurrent.Volatile
    var installed: () -> List<RoleDefinition> = { emptyList() }

    fun lookup(id: RoleDefinitionId): RoleDefinition? =
        runCatching { installed() }.getOrDefault(emptyList()).firstOrNull { it.id == id }
            ?: (RoleStartingTemplates.roles + BuiltInRoles.all).firstOrNull { it.id == id }
}
