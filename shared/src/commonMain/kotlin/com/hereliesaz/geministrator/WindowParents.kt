package com.hereliesaz.geministrator

/** The windows that can stand over the world, named for where they come from. */
internal enum class WindowKind { Place, Queen, Note, Mailbox, CreatureCard, Settings, SettingsSection, SourcePage, StorePrepared, MemoryInspect, HiveEditor, RepositoryPicker }

/** Where a window's back button goes: nowhere (a top-level window has none), to the world (it only puts itself away), or to another window. */
internal sealed interface WindowParent {
    data object Top : WindowParent
    data object World : WindowParent
    data class Window(val kind: WindowKind) : WindowParent
}

/** Which window a window was opened from. A pure table: the back button and the dock's swipe to the right ask it. */
internal object WindowParents {
    fun of(kind: WindowKind): WindowParent = when (kind) {
        WindowKind.Place, WindowKind.Settings -> WindowParent.Top
        WindowKind.Queen, WindowKind.Note, WindowKind.Mailbox, WindowKind.CreatureCard -> WindowParent.World
        WindowKind.SettingsSection -> WindowParent.Window(WindowKind.Settings)
        WindowKind.SourcePage, WindowKind.StorePrepared, WindowKind.MemoryInspect -> WindowParent.Window(WindowKind.SettingsSection)
        WindowKind.HiveEditor -> WindowParent.Window(WindowKind.Place)
        WindowKind.RepositoryPicker -> WindowParent.Window(WindowKind.Place)
    }

    /** Whether the window has a back button: every window but a top-level one. */
    fun hasBack(kind: WindowKind): Boolean = of(kind) != WindowParent.Top

    /** Whether going back leaves a window standing (a parent window), as against only putting this one away. */
    fun hasParentWindow(kind: WindowKind): Boolean = of(kind) is WindowParent.Window

    /** The windows a back button passes through from [kind] up to where it ends (the window or the world), nearest first. */
    fun chain(kind: WindowKind): List<WindowKind> = buildList {
        var at = of(kind)
        while (at is WindowParent.Window) { add(at.kind); at = of(at.kind) }
    }
}
