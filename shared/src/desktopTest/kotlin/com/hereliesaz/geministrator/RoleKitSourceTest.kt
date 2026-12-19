package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.RoleStartingTemplates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class RoleKitSourceTest {
    @Test
    fun theKeepersStoredRoleWinsOverTheTemplateAndAnUnknownRoleGetsNone() = runBlocking {
        val saved = RoleKitSource.installed
        try {
            val template = RoleStartingTemplates.roles.first()
            val edited = template.copy(instructions = "The keeper's own words.")
            val hatched = RoleDefinition(RoleDefinitionId("hatched-1"), "Hatched", "A hatched role.", "Work.")
            RoleKitSource.installed = { listOf(edited, hatched) }
            assertEquals("The keeper's own words.", RoleKitSource.lookup(template.id)?.instructions)
            assertEquals("Hatched", RoleKitSource.lookup(RoleDefinitionId("hatched-1"))?.name)
            RoleKitSource.installed = { error("store unavailable") }
            assertEquals(template.id, RoleKitSource.lookup(template.id)?.id, "a failing store falls back to the templates")
            assertNull(RoleKitSource.lookup(RoleDefinitionId("nope")))
        } finally {
            RoleKitSource.installed = saved
        }
    }
}
