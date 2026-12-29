package com.hereliesaz.geministrator.memory.procedural

/**
 * The programmatic recognizer of a `caution`: it reads what a model wrote while handling the result
 * of a habit's work and keeps the sentences in which the model warns about it. It is a filing step,
 * like the other memory clerks: it says what kind of statement a sentence is, never whether the
 * warning is true, never rewrites a word, and never infers a caution from silence. A model that
 * writes nothing of the kind leaves nothing.
 *
 * Deliberately conservative: a sentence counts only if it carries a warning cue and also refers
 * back to the thing that was done (a word of the habit's operation, or a plain noun for it).
 */
object CautionRecognizer {
    /**
     * Every caution sentence in [text], verbatim, by the native core's rule. [cues] are the words of the
     * habit's operation (see [HabitOffers.cuesOf]).
     */
    fun recognize(text: String, cues: List<String>): List<String> = recognizeCautionsNatively(text, cues)

    /**
     * Every sentence that is about the work but that [recognize] did not keep, verbatim: what a clerk could be asked about. A sentence
     * with only a calm outcome ("the build passed") is not a candidate. Nothing here is a caution until a clerk says so.
     */
    fun candidates(text: String, cues: List<String>): List<String> = cautionCandidatesNatively(text, cues)
}

/**
 * A clerk that says whether one sentence, written about the work a habit names, is a caution about it.
 * It is a filing step like the other memory clerks: it labels a sentence and never rewrites it, so what
 * is recorded is still the model's own words. It can only add to what the programmatic recognizer
 * keeps. The app supplies one when a model for the job is available; with none, nothing changes.
 */
fun interface CautionClerk {
    suspend fun isCaution(sentence: String, operation: String): Boolean
}
