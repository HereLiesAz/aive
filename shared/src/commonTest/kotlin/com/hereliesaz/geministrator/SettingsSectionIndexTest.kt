package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.MemoryEngineKind
import com.hereliesaz.geministrator.memory.MemoryModelRow
import com.hereliesaz.geministrator.memory.MemoryModelState
import kotlin.test.Test
import kotlin.test.assertEquals

/** The one-line status of an index row is decided here as plain values (SettingsSectionIndex.kt). */
class SettingsSectionIndexTest {
    private fun row(id: String, state: MemoryModelState) = MemoryModelRow(id, id, id, state)

    @Test
    fun noManagerSaysThisDeviceHasNoModels() {
        assertEquals(SectionLine.ModelsUnavailable, modelsLine(false, emptyList()))
    }

    @Test
    fun unreleasedModelsAreNotCountedAsMissing() {
        val rows = listOf(
            row("AssociationLinker", MemoryModelState.Installed),
            row("a", MemoryModelState.NotInstalled),
            row("b", MemoryModelState.Installing),
            row("c", MemoryModelState.NotReleased),
        )
        assertEquals(SectionLine.ModelsInstalled(1, 3), modelsLine(true, rows))
    }

    @Test
    fun enginesCountOnlyStagesDoneByAModel() {
        assertEquals(SectionLine.EnginesOnModels(0, 0), enginesLine(emptyList()))
        assertEquals(
            SectionLine.EnginesOnModels(2, 3),
            enginesLine(listOf(MemoryEngineKind.Programmatic, MemoryEngineKind.LocalModel, MemoryEngineKind.HostedModel)),
        )
    }

    @Test
    fun heldNeverGoesNegative() {
        assertEquals(SectionLine.Held(0), heldLine(-4))
        assertEquals(SectionLine.Held(12), heldLine(12))
    }

    @Test
    fun withNoMemoryNoMemoryPageIsOfferedAndWithOnlySettingsOnlyThePolicyPage() {
        assertEquals(emptyList(), SettingsActions().sectionsIn(SettingsGroup.Memory))
        val memory = MemoryActions(kotlinx.coroutines.flow.MutableStateFlow(com.hereliesaz.geministrator.memory.MemoryLayerSettings()), update = {})
        assertEquals(listOf(SettingsSection.MemoryPolicy), SettingsActions(memory = memory).sectionsIn(SettingsGroup.Memory))
    }
}
