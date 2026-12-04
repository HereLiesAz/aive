package com.hereliesaz.creativity

import kotlin.test.*

class GraphTest {
    private fun graph(): BisociativeGraph = BisociativeGraph().apply {
        addNode(ConceptNode("loss", NodeRole.PROBLEM_TENSION, "human"))
        addNode(ConceptNode("hysteresis", NodeRole.DOMAIN_VEHICLE, "physics"))
        addNode(ConceptNode("insurance", NodeRole.DOMAIN_VEHICLE, "economics"))
        addNode(ConceptNode("mourning", NodeRole.DOMAIN_VEHICLE, "human"))
        addNode(ConceptNode("unrelated", NodeRole.DOMAIN_VEHICLE, "biology"))
        addNode(ConceptNode("irreversibility", NodeRole.MECHANISM_BRIDGE))
        for (id in listOf("loss","hysteresis","insurance","mourning")) linkMechanism(id,"irreversibility")
    }

    @Test fun structuralConstraintsAndRarePairOrdering() {
        val g = graph()
        g.addEdge("insurance","loss",3.0)
        val fresh = g.findStructuralGaps("loss",NodeRole.DOMAIN_VEHICLE)
        assertEquals(listOf("hysteresis"), fresh.map { it.nodeB.id })
        assertEquals(listOf("irreversibility"),fresh.single().sharedBridges)
        assertNull(fresh.single().semanticDistance)
        val all = g.findStructuralGaps("loss",NodeRole.DOMAIN_VEHICLE,maxCooccurrence=10.0)
        assertEquals(listOf("hysteresis","insurance"),all.map { it.nodeB.id })
        assertEquals(3.0,all.last().observedCooccurrence)
        assertTrue(all.first().noveltyScore > all.last().noveltyScore)
    }

    @Test fun actualCosineAndInvalidVectors() {
        assertEquals(0.0,cosineDistance(listOf(1.0,0.0),listOf(1.0,0.0)))
        assertEquals(1.0,cosineDistance(listOf(1.0,0.0),listOf(0.0,1.0)))
        assertEquals(2.0,cosineDistance(listOf(1.0,0.0),listOf(-1.0,0.0)))
        assertNull(cosineDistance(listOf(0.0),listOf(1.0)))
        assertNull(cosineDistance(listOf(1.0),listOf(1.0,2.0)))
        assertNull(cosineDistance(null,listOf(1.0)))
        assertNull(cosineDistance(listOf(Double.NaN),listOf(1.0)))
    }

    @Test fun ingestionAndCommunities() {
        val g = BisociativeGraph()
        g.ingestText("alpha beta gamma delta",windowSize=3)
        assertEquals(setOf("alpha","beta","gamma","delta"),g.concepts().map { it.id }.toSet())
        val gaps = g.findStructuralGaps("alpha",requireBridge=false,requireCrossDomain=false)
        assertEquals(listOf("delta"),gaps.map { it.nodeB.id })
        val communities = g.detectCommunities()
        assertEquals(communities,g.detectCommunities())
        assertEquals(4,communities.size)
    }

    @Test fun exportEscapesAndSynthesisKeepsDistinctContracts() {
        val g = graph()
        g.addNode(ConceptNode("x<&\""))
        assertTrue(g.exportToGexf().contains("x&lt;&amp;&quot;"))
        assertTrue(g.exportToGexf().contains("label=\"mechanism\""))
        val gap = g.findStructuralGaps("loss",NodeRole.DOMAIN_VEHICLE).first()
        assertTrue(synthesisPrompt(gap,SynthesisMode.PROBLEM_SOLVING).contains("two interventions"))
        assertTrue(synthesisPrompt(gap,SynthesisMode.RHETORICAL_REFRAME,"litotes").contains("litotes"))
        assertTrue(synthesisPrompt(gap,SynthesisMode.CREATIVE_WRITING).contains("subtext"))
        assertTrue(synthesisPrompt(gap,SynthesisMode.IMAGE_PREMISE).contains("visually underdetermined"))
    }
}
