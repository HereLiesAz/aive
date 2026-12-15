package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WindowParentsTest {
    @Test
    fun `top-level windows have no back button`() {
        assertFalse(WindowParents.hasBack(WindowKind.Place))
        assertFalse(WindowParents.hasBack(WindowKind.Settings))
    }

    @Test
    fun `every other window has one`() {
        for (k in WindowKind.entries) if (k != WindowKind.Place && k != WindowKind.Settings) assertTrue(WindowParents.hasBack(k), "$k")
    }

    @Test
    fun `parents resolve per kind`() {
        assertEquals(WindowParent.Window(WindowKind.Settings), WindowParents.of(WindowKind.SettingsSection))
        assertEquals(WindowParent.Window(WindowKind.SettingsSection), WindowParents.of(WindowKind.SourcePage))
        assertEquals(WindowParent.Window(WindowKind.SettingsSection), WindowParents.of(WindowKind.StorePrepared))
        assertEquals(WindowParent.Window(WindowKind.Place), WindowParents.of(WindowKind.HiveEditor))
        assertEquals(WindowParent.World, WindowParents.of(WindowKind.CreatureCard))
        assertEquals(WindowParent.World, WindowParents.of(WindowKind.Mailbox))
    }

    @Test
    fun `only windows with a parent window leave one standing`() {
        assertTrue(WindowParents.hasParentWindow(WindowKind.SourcePage))
        assertFalse(WindowParents.hasParentWindow(WindowKind.CreatureCard))
        assertFalse(WindowParents.hasParentWindow(WindowKind.Place))
    }

    @Test
    fun `the chain from a source page runs up to settings`() {
        assertEquals(listOf(WindowKind.SettingsSection, WindowKind.Settings), WindowParents.chain(WindowKind.SourcePage))
        assertEquals(emptyList(), WindowParents.chain(WindowKind.Mailbox))
    }

    @Test
    fun `the dock goes back on a right sweep when a page is open, and closes otherwise`() {
        val manager = DialogManager()
        val closed = mutableListOf<DialogId>()
        var backs = 0
        manager.present(DialogId.Place, { closed += DialogId.Place }) {}
        manager.swiped(DialogId.Place, SwipeSide.Right)
        assertEquals(listOf(DialogId.Place), closed, "no parent: a right sweep closes")

        manager.present(DialogId.Place, { closed += DialogId.Place }) {}
        val undo = manager.pushBack(DialogId.Place) { backs++ }
        assertTrue(manager.hasParent(DialogId.Place))
        manager.swiped(DialogId.Place, SwipeSide.Right)
        assertEquals(1, backs)
        assertEquals(1, closed.size, "going back did not close it")
        manager.swiped(DialogId.Place, SwipeSide.Left)
        assertEquals(2, closed.size, "a left sweep closes even with a parent")
        undo()
        assertFalse(manager.hasParent(DialogId.Place))
    }
}
