package com.hereliesaz.geministrator.mcp

import com.hereliesaz.geministrator.AppDocs
import kotlinx.serialization.json.JsonObject

/** Error outcome text for a call to a tool a step's contract does not allow. */
const val TOOL_NOT_ALLOWED: String = "TOOL_NOT_ALLOWED"

/**
 * A toolbox with an offer that reaches its other tools itself (the script sandbox): wrapping it from outside would not
 * hold that offer to the step's list, so it narrows its own inside.
 */
interface SelfNarrowingToolbox : McpToolbox {
    fun narrowedTo(allowed: Set<String>): McpToolbox
}

/**
 * A run's toolbox cut down to the tools one step's contract allows (docs/Step-Templates.md). The offers are exactly
 * those named in [allowed]; a call to any other name is refused as an error outcome and never reaches a server.
 */
class FilteredMcpToolbox(
    private val inner: McpToolbox,
    private val allowed: Set<String>,
) : McpToolbox {
    override val offers: List<McpToolOffer> = inner.offers.filter { it.name in allowed }
    override val secretGuidance: String get() = inner.secretGuidance

    override suspend fun call(offerName: String, arguments: JsonObject): McpToolOutcome {
        val offer = offers.firstOrNull { it.name == offerName }
            ?: return McpToolOutcome(
                offerName = offerName,
                serverId = "",
                serverName = "",
                toolName = offerName,
                text = "$TOOL_NOT_ALLOWED: this step may not use '$offerName'.",
                isError = true,
            )
        return inner.call(offer.name, arguments)
    }
}

/**
 * [this] restricted to [names]: null leaves it whole (a task with no contract); an empty list leaves no tool. Returns
 * null when no tool is left, which is the same as offering none.
 */
fun McpToolbox.restrictedTo(names: List<String>?): McpToolbox? {
    if (names == null) return this
    // The app's own documentation needs no permission and stays beside a step's tools. Alone it does not count as one here: a
    // provider whose model loses nothing by it offers it by itself ([appDocsToolbox]).
    val allowed = names.toSet() + AppDocs.READ_TOOL
    val filtered = if (this is SelfNarrowingToolbox) narrowedTo(allowed) else FilteredMcpToolbox(this, allowed)
    return filtered.takeIf { box -> box.offers.any { it.name != AppDocs.READ_TOOL } }
}
