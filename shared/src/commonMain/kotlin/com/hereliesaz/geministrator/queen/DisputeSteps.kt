package com.hereliesaz.geministrator.queen

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/*
 * What crosses between the app and her dispute rules (`aive-queen`, `dispute`). A step takes the state she gave last,
 * which the app carries back untouched, and what came of the last effect; it gives the next state and what to perform.
 */

/** A quoted line of one of her dispute notes. */
@Serializable
internal data class DisputeQuote(val label: String, val text: String)

/** One of her dispute notes, as she gives it. */
@Serializable
internal data class DisputeNote(
    val id: String,
    val voice: String,
    val args: List<String>,
    val run: String?,
    val story: Boolean,
    val quotes: List<DisputeQuote>,
) {
    fun note(): QueenNote = QueenNote(
        id = id,
        voice = QueenVoice.valueOf(voice),
        args = args,
        link = when {
            run != null -> QueenLink.Run(run)
            story -> QueenLink.Story
            else -> null
        },
        quotes = quotes.map { QueenQuote(QueenQuoteLabel.valueOf(it.label), it.text) },
    )
}

/** A fact an investigation added, under the id she cites it by. */
@Serializable
internal data class DisputeFinding(val id: String, val text: String)

/** What one party's held option came to. */
@Serializable
internal data class DisputeReplication(val result: ReplicationResult, val note: String)

/** Something the app performs for a step. */
@Serializable
internal sealed interface DisputeEffect {
    /** Call a model: the queen's when [by] is null, else that disputant's. The next step is told the reply. */
    @Serializable @SerialName("Ask")
    data class Ask(val by: String?, val prompt: String) : DisputeEffect

    @Serializable @SerialName("Log")
    data class Log(val line: String) : DisputeEffect

    @Serializable @SerialName("Facilitator")
    data class Facilitator(val party: String, val reason: String) : DisputeEffect

    @Serializable @SerialName("FacilitatorFallback")
    data class FacilitatorFallback(val party: String) : DisputeEffect

    @Serializable @SerialName("Assessment")
    data class Assessment(val party: String, val option: String) : DisputeEffect

    @Serializable @SerialName("Persuasion")
    data class Persuasion(val party: String, val argument: String, val round: Int) : DisputeEffect

    @Serializable @SerialName("FileDissent")
    data class FileDissent(val party: String, val objection: String) : DisputeEffect

    @Serializable @SerialName("ResolveDissent")
    data class ResolveDissent(val id: Int) : DisputeEffect

    @Serializable @SerialName("RecordFacilitation")
    data class RecordFacilitation(val party: String) : DisputeEffect

    @Serializable @SerialName("SaveDissent")
    data object SaveDissent : DisputeEffect

    /** Start the investigation; the next step is told the id it got, or none. */
    @Serializable @SerialName("Launch")
    data class Launch(val request: InvestigationRequest) : DisputeEffect

    @Serializable @SerialName("Notes")
    data class Notes(val notes: List<DisputeNote>) : DisputeEffect

    /** The next step is told what the research under [id] found. */
    @Serializable @SerialName("Findings")
    data class Findings(val id: String) : DisputeEffect

    @Serializable @SerialName("Replicate")
    data class Replicate(val claimId: String, val by: String, val entries: List<DisputeReplication>) : DisputeEffect

    /** The next step is told what the test run [id] reported. */
    @Serializable @SerialName("ReadTest")
    data class ReadTest(val id: String) : DisputeEffect

    @Serializable @SerialName("NoteEnding")
    data class NoteEnding(val resolution: DisputeResolution) : DisputeEffect

    @Serializable @SerialName("RecordPersuasion")
    data class RecordPersuasion(val reports: List<PersuasionReport>) : DisputeEffect

    @Serializable @SerialName("Anchor")
    data class Anchor(val facts: List<DisputeFinding>, val resolution: DisputeResolution) : DisputeEffect

    @Serializable @SerialName("Done")
    data class Done(val resolution: DisputeResolution) : DisputeEffect
}

/** The next state, and what to do. */
@Serializable
internal data class DisputeStep(val state: JsonElement, val effects: List<DisputeEffect>)

/** How one settling is run. */
@Serializable
internal data class DisputeSettleConfig(
    val queenAvailable: Boolean,
    val voices: List<String>,
    val allowInvestigation: Boolean,
    val independentProposals: Boolean,
    val priorFacilitations: Map<String, Int>,
    val minimumRounds: Int,
    val maximumRounds: Int,
    val facilitatorLeads: Boolean,
)

/** One step of a settling that stands alone ([settleWithAgreement]). */
@Serializable
internal data class DisputeSettleCall(
    val dispute: Dispute,
    val parties: List<Disputant>,
    val config: DisputeSettleConfig,
    val state: JsonElement,
    val reply: String?,
    val dissent: List<Dissent>,
)

/** One step of a raised dispute, from its first settling to what is recorded of its end. */
@Serializable
internal data class DisputeCaseCall(
    val runId: String,
    val caseKey: String,
    val dispute: Dispute,
    val parties: List<Disputant>,
    val queenAvailable: Boolean,
    val voices: List<String>,
    val investigated: Boolean,
    val rounds: Int,
    val priorFacilitations: Map<String, Int>,
    val canReadTests: Boolean,
    val state: JsonElement,
    /** The reply to an [DisputeEffect.Ask], or the id a [DisputeEffect.Launch] got. */
    val text: String?,
    /** What [DisputeEffect.Findings] or [DisputeEffect.ReadTest] gave. */
    val lines: List<String>,
    val dissent: List<Dissent>,
    /** The rounds agreement waits for, when an agent queen has set another number than the rules use. */
    val minimumRounds: Int? = null,
)

internal fun disputeCaseStep(call: DisputeCaseCall): DisputeStep = askQueenRules("dispute.case", call)
