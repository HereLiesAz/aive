package com.hereliesaz.geministrator.domain

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class RoleTextTest {
    private val template = RoleStartingTemplates.roles.first { it.id.value == "fact-checker" }

    @AfterTest
    fun reset() = RoleText.install(emptyMap(), emptyMap())

    @Test
    fun aTemplateRoleReadsInTheInstalledLanguageAndTheStoredRoleStaysEnglish() {
        RoleText.install(mapOf("fact-checker" to "Faktenpruefer"), mapOf("fact-checker" to "Prueft Behauptungen."))
        assertEquals("Faktenpruefer", template.keeperName())
        assertEquals("Prueft Behauptungen.", template.keeperDescription())
        assertEquals("Fact-checker", template.name)
    }

    @Test
    fun aRoleThePersonRenamedOrRewroteKeepsTheirWords() {
        RoleText.install(mapOf("fact-checker" to "Faktenpruefer"), mapOf("fact-checker" to "Prueft Behauptungen."))
        val mine = template.copy(name = "My checker", description = "Mine.")
        assertEquals("My checker", mine.keeperName())
        assertEquals("Mine.", mine.keeperDescription())
    }

    @Test
    fun withNothingInstalledEveryRoleSaysItsStoredWords() {
        assertEquals("Fact-checker", template.keeperName())
        assertEquals(template.description, template.keeperDescription())
        assertEquals("Queen", BuiltInRoles.Orchestrator.keeperName())
    }
}
