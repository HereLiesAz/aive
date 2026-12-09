package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef

/**
 * What a reviewing task concluded about the work put to it.
 *
 * A task that requires a [ArtifactKind.Verification] artifact is a gate: when its artifact states a
 * verdict that is not [Approve], the engine marks the task failed, so everything that depends on it
 * stays blocked instead of running on work the gate turned back, provided the objection carries evidence ([ArtifactVerdicts.hasEvidence]);
 * one that only argues is advisory. An artifact that states no verdict changes nothing, so existing reviewing tasks behave as before
 * until their agents state one.
 */
enum class ArtifactVerdict {
    Approve,
    Revise,
    Reject,
    ;

    /** True when the work must not move on. */
    val blocks: Boolean get() = this != Approve
}

/** The [com.hereliesaz.geministrator.domain.BlockingReason] code of a task a gate turned back. */
const val GATE_VERDICT_BLOCKED: String = "gate-verdict-blocked"

/** Artifact metadata key a provider may use to state a verdict. */
const val ARTIFACT_VERDICT_METADATA: String = "verdict"

/** Artifact metadata key a provider may use to carry the evidence for an objection (a failing test or command, or a file:line). */
const val ARTIFACT_EVIDENCE_METADATA: String = "evidence"

object ArtifactVerdicts {
    private val verdictLine = Regex("""^\W*verdict\W*[:=]\W*([A-Za-z]+)""", RegexOption.IGNORE_CASE)

    fun parse(word: String): ArtifactVerdict? = when (word.trim().lowercase()) {
        "approve", "approved", "pass", "passed" -> ArtifactVerdict.Approve
        "revise", "revision" -> ArtifactVerdict.Revise
        "reject", "rejected", "fail", "failed" -> ArtifactVerdict.Reject
        else -> null
    }

    /**
     * The verdict a [ArtifactKind.Verification] or [ArtifactKind.Review] artifact states: the
     * [ARTIFACT_VERDICT_METADATA] value, else a first non-blank line of the form `VERDICT: reject`.
     * Null when the artifact is another kind or states none.
     */
    fun of(artifact: ArtifactRef): ArtifactVerdict? {
        if (artifact.kind != ArtifactKind.Verification && artifact.kind != ArtifactKind.Review) return null
        artifact.metadata[ARTIFACT_VERDICT_METADATA]?.let(::parse)?.let { return it }
        val firstLine = artifact.textContent?.lineSequence()?.firstOrNull { it.isNotBlank() } ?: return null
        return verdictLine.find(firstLine)?.groupValues?.get(1)?.let(::parse)
    }

    /** The first verdict among [artifacts] that blocks, or null when none does. */
    fun blocking(artifacts: List<ArtifactRef>): ArtifactVerdict? =
        artifacts.asSequence().mapNotNull(::of).firstOrNull { it.blocks }

    private val evidenceLine = Regex("""^\W*evidence\W*[:=]\s*\S""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val fileAndLine = Regex("""\b[\w./-]+\.[A-Za-z]{1,5}:\d+""")

    /**
     * True when a verdict's artifact backs its objection with something concrete and checkable: an `evidence` metadata value, an
     * `EVIDENCE:` line, a fenced block (a failing command or test and its output), or a `file:line` reference. An objection that is
     * only an argument is not evidence.
     */
    fun hasEvidence(artifact: ArtifactRef): Boolean {
        if (artifact.metadata[ARTIFACT_EVIDENCE_METADATA]?.isNotBlank() == true) return true
        val text = artifact.textContent ?: return false
        return evidenceLine.containsMatchIn(text) || "```" in text || fileAndLine.containsMatchIn(text)
    }

    /**
     * The first blocking verdict among [artifacts] that is backed by evidence ([hasEvidence]), or null. A reject or revise that
     * only argues is advisory: it cannot turn back work that may be right (a reviewer that invented a counterexample once
     * made a team rewrite a correct program). Approve is never in question.
     */
    fun provenBlocking(artifacts: List<ArtifactRef>): ArtifactVerdict? =
        artifacts.firstOrNull { of(it)?.blocks == true && hasEvidence(it) }?.let(::of)

    /** The instruction a gate's objective carries so its agent states a verdict the engine reads. */
    const val INSTRUCTION: String =
        "Begin the Verification artifact with exactly one line, `VERDICT: approve` or `VERDICT: reject`, then give your reasons. " +
            "A reject must carry evidence: a line `EVIDENCE:` naming a test or command that fails (with its output), or a `file:line` reference; " +
            "a reject that only argues is advisory and does not stop the work."
}
