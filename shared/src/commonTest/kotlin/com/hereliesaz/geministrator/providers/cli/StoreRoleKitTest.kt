package com.hereliesaz.geministrator.providers.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StoreRoleKitTest {
    @Test
    fun aKitFileBecomesARoleWithNoAuthorityAndNoCapability() {
        val roles = StoreRoleKit.roles(mapOf("kit/poet.md" to "# Poet\n\nWrites short verse.\n\nKeep to ten lines.\nNo rhyme needed.\n"))
        val role = roles.single()
        assertEquals("store-poet", role.id.value)
        assertEquals("Poet", role.name)
        assertEquals("Writes short verse.", role.description)
        assertEquals("Keep to ten lines.\nNo rhyme needed.", role.instructions)
        assertTrue(role.authorities.isEmpty() && role.capabilitiesRequired.isEmpty())
        assertTrue("do not create, change or delete files" in RoleKit.body(role, mayEdit = false))
    }

    @Test
    fun onlyKitSlugMarkdownFilesAreReadAndUnsafeNamesAreIgnored() {
        val files = mapOf(
            "kit/ok-1.md" to "# Ok\n\nd\n", "kit/../escape.md" to "# x", "kit/Bad Name.md" to "# x", "kit/sub/deep.md" to "# x",
            "kit/-lead.md" to "# x", "other/poet.md" to "# x", "kit/notes.txt" to "# x", "kit/${"a".repeat(41)}.md" to "# x",
        )
        assertEquals(listOf("store-ok-1"), StoreRoleKit.roles(files).map { it.id.value })
    }

    @Test
    fun theKitTypeIsOneTheTextAssetInstallerAccepts() {
        assertTrue("skill-kit" in com.hereliesaz.geministrator.azphalt.AZPHALT_TEXT_ASSET_TYPES)
    }
}
