package com.hereliesaz.geministrator

/** The body colours an agent may be born with: mostly teal and blue, as the references' family is, with violet, indigo, green and rose among them. */
internal val AGENT_SKINS = listOf(
    SpatialPoint(.12f, .55f, .54f), SpatialPoint(.14f, .34f, .66f), SpatialPoint(.12f, .55f, .54f), SpatialPoint(.14f, .34f, .66f),
    SpatialPoint(.40f, .24f, .70f), SpatialPoint(.20f, .24f, .66f), SpatialPoint(.12f, .60f, .38f),
    SpatialPoint(.66f, .22f, .50f), SpatialPoint(.10f, .50f, .78f),
)

/** The pops that burn on a creature: hot orange, red, magenta, gold, pink and lime (the warm ones) and cyan, electric blue and violet (the cool). */
internal val AGENT_WARM_POPS = listOf(
    SpatialPoint(1f, .46f, .12f), SpatialPoint(.96f, .20f, .12f), SpatialPoint(.96f, .20f, .66f),
    SpatialPoint(1f, .78f, .20f), SpatialPoint(1f, .46f, .76f), SpatialPoint(.50f, .95f, .30f),
)
internal val AGENT_COOL_POPS = listOf(SpatialPoint(.18f, .90f, 1f), SpatialPoint(.16f, .42f, 1f), SpatialPoint(.62f, .32f, 1f))

/** One agent's colours: its skin and its belly, and the three pops (two warm, one cool) its hair, beads and rims take. */
internal data class AgentColors(val skin: SpatialPoint, val belly: SpatialPoint, val pop: SpatialPoint, val second: SpatialPoint, val cool: SpatialPoint)

/**
 * What an agent is coloured by is generated, so it differs from one to the next as the references' creatures do: a skin from [AGENT_SKINS]
 * (blended toward another, at its own brightness), a belly that burns toward one warm pop, and two warm pops and a cool one, each past
 * the pale of a body (a pop is brilliant, which is the point of one). Deterministic from the seed.
 */
internal fun agentColors(seed: Int): AgentColors {
    fun n(k: Int) = substrateNoise(seed * 13 + k * 7 + 3)
    fun pick(k: Int, size: Int) = (n(k) * size).toInt().coerceIn(0, size - 1)
    val a = AGENT_SKINS[pick(1, AGENT_SKINS.size)]; val b = AGENT_SKINS[pick(2, AGENT_SKINS.size)]
    val skin = glowing(a + (b - a) * (.2f + .6f * n(3)), .85f + .45f * n(4))
    val first = pick(5, AGENT_WARM_POPS.size)
    val second = (first + 1 + pick(6, AGENT_WARM_POPS.size - 1)) % AGENT_WARM_POPS.size
    val pop = glowing(AGENT_WARM_POPS[first], 1.05f + .35f * n(7))
    val belly = skin + (pop - skin) * (.45f + .4f * n(8))
    return AgentColors(
        skin, belly, pop, glowing(AGENT_WARM_POPS[second], 1.0f + .4f * n(9)),
        glowing(AGENT_COOL_POPS[pick(10, AGENT_COOL_POPS.size)], 1.0f + .3f * n(11)),
    )
}
