package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MemoryTagWordsTest {
    private fun tag(text: String) = MemoryNode(memoryTagId(text), MemoryNodeKind.NounTag, text, createdAtEpochMillis = 0)

    private fun snapshot(vararg tags: String) = MemorySnapshot(
        nodes = tags.flatMap { text ->
            listOf(tag(text), MemoryNode(MemoryNodeId("m-$text"), MemoryNodeKind.Context, "Something about $text", createdAtEpochMillis = 0))
        },
        tagged = tags.map { MemoryTagged(memoryTagId(it), mapOf("m-$it" to 1f)) },
    )

    @Test
    fun aTagIsFoundByItsWordsAndItsWholeTextAsSoonAsItIsCommitted() = runBlocking {
        val store = rustMemoryStore(snapshot("release build"))
        suspend fun named(vararg words: String) = store.tagsByWords(words.toList()).map { it.id }
        val id = memoryTagId("release build")
        assertEquals(listOf(id), named("release"), "a word of the tag finds it")
        assertEquals(listOf(id), named("release build", "build"), "and its whole text, once")
        assertEquals(emptyList(), named("deployment", "something"), "nothing else does")

        assertTrue(store.commit(store.revision(), MemoryStoreMutation(nodesToAdd = listOf(tag("ice cream")))))
        assertEquals(listOf(memoryTagId("ice cream")), named("ice cream"))

        // What the bank answers is what the words of a tag are.
        assertEquals(listOf("release", "build", "release build"), MemoryTagWords.of("Release  build"))
        assertEquals(emptyList(), MemoryTagWords.of("!"))
    }

    @Test
    fun aLineageNamesItsAncestorsTagsEachOnce() = runBlocking {
        val ancestor = rustMemoryStore(snapshot("glaze", "kiln"))
        val view = LineageMemoryStore("now", rustMemoryStore(snapshot("kiln"), allowExternalReferences = true)) { listOf(ancestor) }
        assertEquals(listOf(memoryTagId("kiln"), memoryTagId("glaze")), view.tagsByWords(listOf("glaze", "kiln")).map { it.id })
        assertEquals(listOf(memoryTagId("kiln")), ShortTermView(view).tagsByWords(listOf("glaze", "kiln")).map { it.id })
    }

    @Test
    fun aMessageAsksForItsWordsAndItsShortPhrases() {
        val keys = MemoryTagWords.asked("I bought an ice cream cone") { it == "an" }
        assertTrue("ice cream" in keys && "ice cream cone" in keys && "an ice cream" in keys && "an" !in keys, "$keys")
    }

    private suspend fun cue(message: String, level: Float, vararg tags: String): String {
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("wf-kw" to rustMemoryStore(snapshot(*tags)))),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        controller.setDefaultAttentionLevel(level)
        val handle = ManagedSessionHandle(TaskRunId("agent-kw"), AgentProviderId("p"), ProviderRunId("r"))
        controller.observer.onSessionStarted(
            handle,
            AgentTaskRequest(TaskRunId("agent-kw"), "Work", "", emptyList(), orchestrationContext = AgentOrchestrationContext(workflowRunId = WorkflowRunId("wf-kw"))),
        )
        return controller.observer.annotateUserMessage(handle, message)
    }

    @Test
    fun aShortWordOfATagFiresItWithoutTheTagSearch() = runBlocking {
        // "car" is too short to be a searched cue word, so only the word lookup can fire the tag.
        val annotated = cue("Where is the car?", 0.5f, "car park")
        assertTrue(annotated.contains("$MEMORY_MESSAGE_MARKER #car-park"), annotated)
    }

    @Test
    fun aWordThatIsNotInATagDoesNotFireIt() = runBlocking {
        assertFalse("#automobile" in cue("Where is the car?", 1f, "automobile"))
    }
}
