package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import kotlinx.serialization.Serializable

/** The longest output the queen is shown. A longer one stays held: releasing it would pass on text nobody checked. */
const val QUARANTINE_REVIEW_MAX_CHARS: Int = 24_000

/** What the queen decided about one quarantined output, and why. */
data class QuarantineRuling(val release: Boolean, val note: String)

@Serializable
private data class QuarantineOutput(val kind: String, val text: String?)

@Serializable
private data class QuarantineAsk(
    val nonce: String,
    val objective: String,
    val criteria: List<String>,
    val excluded: List<String>,
    val artifacts: List<QuarantineOutput>,
    val maxChars: Int,
)

/**
 * The prompt for the queen's check of [taskRun]'s output, or null when she could not see all of it (an artifact with no
 * text, one the definition keeps out of model payloads, or too much text). [nonce] is new for each call: it marks where the
 * untrusted output starts and ends and the verdict line, so nothing written in the output can close it or answer for her.
 */
fun quarantineReviewPrompt(definition: WorkflowDefinition, task: TaskDefinition, taskRun: TaskRun, nonce: String): String? =
    askQueenRules<QuarantineAsk, String?>(
        "nanny.quarantinePrompt",
        QuarantineAsk(
            nonce = nonce,
            objective = task.objective,
            criteria = task.acceptanceCriteria.map { it.description },
            excluded = definition.payloadRedactionPolicy.excludedArtifactKinds.map { it.name },
            artifacts = taskRun.artifacts.map { artifact ->
                QuarantineOutput(artifact.kind.name, artifact.textContent?.let { ControlRedaction.scrub(it) })
            },
            maxChars = QUARANTINE_REVIEW_MAX_CHARS,
        ),
    )

@Serializable
private data class QuarantineReply(val reply: String, val nonce: String)

@Serializable
private data class QuarantineRead(val release: Boolean, val said: String)

/** Only an exact release on the first non-blank line releases; anything else keeps the output held. */
fun parseQuarantineRuling(reply: String, nonce: String): QuarantineRuling {
    val read = askQueenRules<QuarantineReply, QuarantineRead>("nanny.quarantineRuling", QuarantineReply(reply, nonce))
    val why = ControlRedaction.scrub(read.said).take(600)
    return QuarantineRuling(read.release, why.ifBlank { if (read.release) "The queen released it." else "The queen did not release it." })
}
