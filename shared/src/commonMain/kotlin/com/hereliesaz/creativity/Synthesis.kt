package com.hereliesaz.creativity

/** The same graph can drive four different output contracts without choosing a model or transport. */
enum class SynthesisMode { PROBLEM_SOLVING, RHETORICAL_REFRAME, CREATIVE_WRITING, IMAGE_PREMISE }

/** Application-owned synthesis instruction. The gap is evidence, not proof an analogy is valid. */
fun synthesisInstruction(mode: SynthesisMode, rhetoricalDevice: String = "chiasmus"): String = when (mode) {
    SynthesisMode.PROBLEM_SOLVING -> "Extract three causal principles from the remote domain, map them onto the problem, and propose two interventions. Explain the mechanism and limitations; do not invent evidence."
    SynthesisMode.RHETORICAL_REFRAME -> "Identify the shared tension. Write three sentences introducing the distant vehicle, pivoting to the thesis through the shared mechanism, and closing with the rhetorical device: ${rhetoricalDevice}. Do not distort the underlying facts."
    SynthesisMode.CREATIVE_WRITING -> "Convey the anchor indirectly through the remote domain's mechanics and sensory vocabulary. Avoid direct emotional synonyms and stock imagery; use subtext."
    SynthesisMode.IMAGE_PREMISE -> "Use the shared mechanism as a hidden conceptual connection. Invent one specific unresolved, visually underdetermined premise. Do not require either domain's objects, imagery, vocabulary, or a prescribed metaphor. Do not merely combine the two labels."
}

/** Assemble a provider-neutral prompt for callers to send to their own local or remote model.
 * This module never makes a network request, holds credentials or claims to validate a synthesis.
 */
fun synthesisPrompt(gap: StructuralGap, mode: SynthesisMode, rhetoricalDevice: String = "chiasmus"): String =
    synthesisInstruction(mode, rhetoricalDevice) + "\nAnchor: " + gap.nodeA.id +
        "\nRemote domain: " + gap.nodeB.id +
        "\nShared mechanisms: " + gap.sharedBridges.joinToString("; ").ifEmpty { "No typed mechanism established; treat the analogy as a hypothesis." }
