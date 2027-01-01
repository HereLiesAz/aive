package com.hereliesaz.geministrator.workflow.improvement

import kotlinx.serialization.Serializable

/** What two of a child's parents had in common when it was born: the share of genes, in hundredths, and the genes themselves. */
@Serializable
data class DescentPair(val a: String, val b: String, val share: Int, val genes: List<String> = emptyList())

/**
 * Who a creature descends from (docs/Procedural-Ecosystem.md, section 6F): kept once, at birth, so that it can still be
 * seen after either has changed. [pairs] holds only those parents whose genes were both known; none for a clone, and none
 * for a pollinated child, whose parents' Sources and models are not read at its birth.
 */
@Serializable
data class Descent(
    val child: String,
    val parents: List<String>,
    val pairs: List<DescentPair> = emptyList(),
    val runId: String? = null,
    val bornAtEpochMillis: Long,
)
