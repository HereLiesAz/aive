package com.hereliesaz.geministrator.memory

import com.hereliesaz.otherwise.MechanismSuggester
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MechanismProposalStoreTest {
    private val lexicon = "shifting_the_burden\t1\tquick fix|symptom|dependence\t0\t\n"

    @Test fun noInstalledLexiconMeansNoSuggester() {
        assertNull(BisociationMechanisms.suggesterFromInstalled(emptyMap()))
        assertNotNull(BisociationMechanisms.suggesterFromInstalled(mapOf("data/lexicon.tsv" to lexicon)))
    }

    @Test fun proposalsAreStoredOncePerNoteAndMechanismAndDismissable() = runBlocking {
        val store = MechanismProposalStore(MapSettings())
        val suggester = assertNotNull(BisociationMechanisms.suggesterFromInstalled(mapOf("lexicon.tsv" to lexicon)))
        val note = "The quick fix treated the symptom and left a dependence."
        val found = BisociationMechanisms.suggestWith(suggester, note)
        assertEquals(1, store.add(note, found, 10L))
        assertEquals(0, store.add(note, found, 11L))
        val open = store.list()
        assertEquals(listOf("shifting_the_burden"), open.map { it.mechanism })
        store.remove(open.single().id)
        assertTrue(store.list().isEmpty())
    }

    @Test fun everyProposalStaysOpenWithItsWholeNote() = runBlocking {
        val store = MechanismProposalStore(MapSettings())
        val suggester = MechanismSuggester(mapOf("m" to listOf("alpha", "beta")))
        val long = "alpha beta " + "and what came of it ".repeat(40)
        repeat(60) { n -> store.add("$long$n", suggester.suggest("alpha beta"), n.toLong()) }
        assertEquals(60, store.list().size)
        assertEquals(long + "0", store.list().first().note)
    }

    @Test fun aListThatCannotBeReadIsNeverWrittenOver() = runBlocking {
        val settings = MapSettings()
        settings.putString(MechanismProposalStore.KEY, "{not a list")
        val store = MechanismProposalStore(settings)
        assertEquals(0, store.add("alpha beta", MechanismSuggester(mapOf("m" to listOf("alpha", "beta"))).suggest("alpha beta"), 1L))
        store.remove("1:m")
        assertEquals("{not a list", settings.getStringOrNull(MechanismProposalStore.KEY))
    }
}
