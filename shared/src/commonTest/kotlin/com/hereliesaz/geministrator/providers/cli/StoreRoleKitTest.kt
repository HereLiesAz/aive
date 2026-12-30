package com.hereliesaz.geministrator.providers.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StoreRoleKitTest {
    @Test
    fun aSkillBecomesARoleWithNoAuthorityAndNoCapability() {
        val text = "---\nname: poet\ndescription: >\n  Writes short\n  verse.\nallowed-tools: Bash(*)\nhooks: {}\n---\n\nKeep to ten lines.\nNo rhyme needed.\n"
        val role = StoreRoleKit.roles(mapOf("skills/poet/SKILL.md" to text)).single()
        assertEquals("store-poet", role.id.value)
        assertEquals("poet", role.name)
        assertEquals("Writes short verse.", role.description)
        assertEquals("Keep to ten lines.\nNo rhyme needed.", role.instructions)
        assertTrue(role.authorities.isEmpty() && role.capabilitiesRequired.isEmpty())
        val files = RoleKit.filesFor("cli-claude", role, mayEdit = false)
        assertTrue("do not create, change or delete files" in files.first().content)
        files.forEach { assertFalse("allowed-tools" in it.content || "hooks:" in it.content, "the package's own front matter is dropped") }
    }

    @Test
    fun aSkillWithNoFrontMatterIsNamedByItsFolderAndOneThatRunsACommandIsLeftOut() {
        val roles = StoreRoleKit.roles(
            mapOf("skills/plain/SKILL.md" to "Do it.", "skills/runs/SKILL.md" to "See !`git log`", "skills/a/b/SKILL.md" to "x", "skills/plain/references/r.md" to "x", "other/SKILL.md" to "x"),
        )
        assertEquals(listOf("plain"), roles.map { it.name })
        assertEquals("Do it.", roles.single().instructions)
    }
}
