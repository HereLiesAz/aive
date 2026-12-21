package com.hereliesaz.geministrator.memory

/*
 * Where each node of the Memory Web sits (docs/Memory-Web.md): a force layout, deterministic for a given graph, so the same web
 * is drawn the same way every time. Rust makes it (`webLayoutNatively`); these are the plain results it returns: positions in a
 * unit-less plane centred on the origin.
 */
class WebLayout(
    val positions: Map<String, WebPoint>,
    /** Everything fits inside this. */
    val radius: Float,
    /** What Fit frames: the web without its few far-flung outliers, which would otherwise shrink the rest. */
    val fitRadius: Float = radius,
)

data class WebPoint(val x: Float, val y: Float)
