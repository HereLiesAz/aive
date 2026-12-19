package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.RoleStartingTemplates
import com.hereliesaz.geministrator.persistence.WorkflowPersistenceFactory

/**
 * Where a CLI run finds the role it works as, to write that role's kit ([com.hereliesaz.geministrator.providers.cli.RoleKit]) into its
 * worktree. The keeper's own stored roles come first (an edited or hatched role is found as the keeper left it), then the built-in and
 * starting-template roles. [installed] reads the desktop app's own store; the headless engine points it at its own database. A role it
 * cannot find gets no kit and the run goes ahead as before.
 */
object RoleKitSource {
    @kotlin.concurrent.Volatile
    var installed: suspend () -> List<RoleDefinition> = { WorkflowPersistenceFactory.durable.roles.all() }

    suspend fun lookup(id: RoleDefinitionId): RoleDefinition? =
        runCatching { installed() }.getOrDefault(emptyList()).firstOrNull { it.id == id }
            ?: (RoleStartingTemplates.roles + BuiltInRoles.all).firstOrNull { it.id == id }
}
