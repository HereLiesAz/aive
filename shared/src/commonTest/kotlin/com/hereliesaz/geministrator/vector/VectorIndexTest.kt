package com.hereliesaz.geministrator.vector

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VectorIndexTest {
    @Test
    fun flatIndexReturnsTheExactNearestFirst() {
        val index = FlatVectorIndex(3)
        index.upsert("x", floatArrayOf(1f, 0f, 0f))
        index.upsert("y", floatArrayOf(0f, 1f, 0f))
        index.upsert("xy", floatArrayOf(1f, 1f, 0f))

        val hits = index.search(floatArrayOf(2f, 0.1f, 0f), 2)
        assertEquals(listOf("x", "xy"), hits.map { it.id })
        assertTrue(hits[0].score > 0.99f)
    }

    @Test
    fun filterReplaceAndRemove() {
        val index = FlatVectorIndex(3)
        index.upsert("a", floatArrayOf(1f, 0f, 0f))
        index.upsert("b", floatArrayOf(0.9f, 0.1f, 0f))
        index.upsert("c", floatArrayOf(0f, 0f, 1f))
        assertEquals("b", index.search(floatArrayOf(1f, 0f, 0f), 1) { it != "a" }.single().id)

        index.upsert("a", floatArrayOf(0f, 0f, -1f))
        assertEquals(3, index.size)
        assertEquals("b", index.search(floatArrayOf(1f, 0f, 0f), 1).single().id)

        assertTrue(index.remove("b"))
        assertFalse("b" in index)
        assertFalse(index.search(floatArrayOf(1f, 0f, 0f), 3).any { it.id == "b" })
        assertTrue(index.search(floatArrayOf(1f, 0f, 0f), 0).isEmpty())
    }
}

class BuiltInTextEmbedderTest {
    private val embedder = BuiltInTextEmbedder(dimension = 256)

    private fun similarity(a: String, b: String): Float = dot(embedder.embedOne(a), embedder.embedOne(b))

    @Test
    fun relatedTextScoresAboveUnrelatedText() {
        val related = similarity("Chose Postgres for the workflow database", "workflow database uses Postgres")
        val unrelated = similarity("Chose Postgres for the workflow database", "the splash screen animation stutters")
        assertTrue(related > unrelated + 0.3f, "related=$related unrelated=$unrelated")
    }

    @Test
    fun identifiersSplitIntoWordsAndInflectionsOverlap() {
        assertEquals(listOf("sql", "workflow", "persistence", "store", "path"), BuiltInTextEmbedder.tokens("SQLWorkflowPersistence store_path"))
        assertTrue(similarity("retrying failed builds", "retry the failed build") > 0.35f)
        listOf("run" to "running", "make" to "making", "case" to "cases", "stop" to "stopped", "retry" to "retrying", "query" to "queries")
            .forEach { (base, inflected) -> assertEquals(BuiltInTextEmbedder.stem(base), BuiltInTextEmbedder.stem(inflected), "$base/$inflected") }
    }

    @Test
    fun conceptsLinkWordsThatShareNoSpelling() {
        val concepts = mapOf("fix" to intArrayOf(7), "repair" to intArrayOf(7))
        val withConcepts = BuiltInTextEmbedder(dimension = 256) { concepts[it] ?: IntArray(0) }
        val plain = dot(embedder.embedOne("fix crash"), embedder.embedOne("repair crash"))
        val conceptual = dot(withConcepts.embedOne("fix crash"), withConcepts.embedOne("repair crash"))
        assertTrue(conceptual > plain, "conceptual=$conceptual plain=$plain")
        assertEquals("builtin-hash-wordnet", withConcepts.id)
    }

    @Test
    fun embeddingIsDeterministicAndEmptyTextIsZero() {
        assertContentEquals(embedder.embedOne("same text"), embedder.embedOne("same text"))
        assertTrue(embedder.embedOne("the and of").all { it == 0f })
    }
}
