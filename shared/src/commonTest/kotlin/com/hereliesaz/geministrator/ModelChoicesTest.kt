package com.hereliesaz.geministrator

import com.russhwolf.settings.MapSettings
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The model and thinking chosen for a Source are kept, checked before they reach an address or a command line, and forgotten with it. */
class ModelChoicesTest {
    @AfterTest
    fun restore() {
        ModelChoices.useStore(null)
    }

    private fun fresh() = DurableUiStateStore(MapSettings()).also { ModelChoices.useStore(it) }

    @Test
    fun nothingIsChosenUntilTheKeeperChooses() {
        fresh()
        assertEquals(ModelChoice.AsItComes, ModelChoices.of(ProviderCatalog.OPENAI_ID))
        assertTrue(ModelChoices.of(ProviderCatalog.OPENAI_ID).isDefault)
    }

    @Test
    fun aChoiceSurvivesARestartAndIsForgottenWithItsSource() {
        val store = fresh()
        assertTrue(ModelChoices.setModel(ProviderCatalog.OPENAI_ID, " some-model "))
        assertTrue(ModelChoices.setThinking(ProviderCatalog.OPENAI_ID, "high"))
        ModelChoices.useStore(store)
        assertEquals(ModelChoice("some-model", "high"), ModelChoices.of(ProviderCatalog.OPENAI_ID))
        assertEquals(ThinkingAmount.High, ModelChoices.of(ProviderCatalog.OPENAI_ID).amount)
        assertEquals(ModelChoice.AsItComes, ModelChoices.of(ProviderCatalog.ANTHROPIC_ID), "one Source's choice is not another's")
        ModelChoices.clear(ProviderCatalog.OPENAI_ID)
        ModelChoices.useStore(store)
        assertTrue(ModelChoices.of(ProviderCatalog.OPENAI_ID).isDefault)
    }

    @Test
    fun aNameThatCouldChangeAnAddressOrACommandIsRefused() {
        fresh()
        assertFalse(ModelChoices.setModel(ProviderCatalog.GEMINI_ID, "../files"))
        assertFalse(ModelChoices.setModel(ProviderCatalog.GEMINI_ID, "x?key=1"))
        assertFalse(ModelChoices.setModel("cli-claude", "--dangerously-skip-permissions"))
        assertFalse(ModelChoices.setModel("cli-claude", "a b"))
        assertFalse(ModelChoices.setModel(ProviderCatalog.OPENAI_ID, "  "))
        assertFalse(ModelChoices.setThinking(ProviderCatalog.OPENAI_ID, "lots"))
        assertFalse(ModelChoices.setThinking("cli-claude", "--yolo"))
        assertTrue(ModelChoices.of(ProviderCatalog.GEMINI_ID).isDefault && ModelChoices.of("cli-claude").isDefault)
        // Google's own list writes the id with a prefix.
        assertTrue(ModelChoices.setModel(ProviderCatalog.GEMINI_ID, "models/gemini-x"))
        assertEquals("gemini-x", ModelChoices.of(ProviderCatalog.GEMINI_ID).model)
    }

    @Test
    fun whatIsReadBackPassesTheSameChecks() {
        val store = fresh()
        store.putString("sources.models", """{"cli-claude":{"model":"--yolo","thinking":"high"},"no-such-source":{"model":"m"}}""")
        ModelChoices.useStore(store)
        assertEquals(ModelChoice(null, "high"), ModelChoices.of("cli-claude"))
        assertTrue(ModelChoices.of("no-such-source").isDefault)
    }

    @Test
    fun everyKindOfSourceIsAskedItsOwnWay() {
        assertEquals(ModelChoiceKind.Api, modelChoiceKind(ProviderCatalog.ANTHROPIC_ID))
        assertEquals(ModelChoiceKind.Api, modelChoiceKind(ProviderCatalog.OPENROUTER_ID))
        assertEquals(ModelChoiceKind.Cli, modelChoiceKind("cli-codex"))
        assertEquals(ModelChoiceKind.Cli, modelChoiceKind(OPENCODE_ACTIONS_ID))
        WebVendor.entries.forEach { assertEquals(ModelChoiceKind.Web, modelChoiceKind(it.providerId), it.name) }
        assertNull(modelChoiceKind("no-such-source"))
    }

    @Test
    fun aProblemIsSaidUntilItWorksOrTheChoiceChanges() {
        fresh()
        val id = WebVendor.Claude.providerId
        ModelChoices.setModel(id, "Opus 5.6")
        ModelChoices.note(id, ModelChoiceProblem.ModelNotOnPage)
        assertEquals(ModelChoiceProblem.ModelNotOnPage, ModelChoices.problem(id))
        ModelChoices.setModel(id, "Sonnet 5.6")
        assertNull(ModelChoices.problem(id))
        ModelChoices.note(id, ModelChoiceProblem.ModelNotOnPage)
        ModelChoices.note(id, null)
        assertNull(ModelChoices.problem(id))
    }

    @Test
    fun whatAServicesListSaysOfAModelWinsOverWhatIsUsual() {
        assertEquals(listOf("low", "high"), thinkingOffer(ProviderCatalog.OPENAI_ID, ListedModel("m", thinking = listOf("low", "high"))).words)
        assertEquals(emptyList(), thinkingOffer(ProviderCatalog.OPENAI_ID, ListedModel("m", thinking = emptyList())).words)
        assertTrue(thinkingOffer(ProviderCatalog.OPENAI_ID, ListedModel("m")).words.isNotEmpty())
        assertFalse(thinkingOffer(ProviderCatalog.PERPLEXITY_ID).documented)
    }

    @Test
    fun theListIsNarrowedByIdOrNameWithTheChosenOneFirst() {
        val listed = listOf(ListedModel("a-1", "Alpha"), ListedModel("b-1", "Beta"), ListedModel("b-2", "Beta Two"))
        assertEquals(listOf("b-2", "a-1", "b-1"), modelsMatching(listed, " ", "b-2").map { it.id })
        assertEquals(listOf("b-1", "b-2"), modelsMatching(listed, "beta", null).map { it.id })
        assertEquals(listOf("a-1"), modelsMatching(listed, "A-1", null).map { it.id })
    }
}
