package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.lexicalKeyphraseImportance
import uniffi.aive_ffi.lexicalKeyphrases
import uniffi.aive_ffi.lexicalNounTags
import uniffi.aive_ffi.lexicalPairEvidence
import uniffi.aive_ffi.lexicalTermsOf
import uniffi.aive_ffi.lexicalVerbTags

private fun <T> refusing(block: () -> T): T {
    NativeCore.require()
    return try {
        block()
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the native core refused the call: ${refused.message}", refused)
    }
}

private fun Int.count(): UInt = coerceAtLeast(0).toUInt()

internal actual fun lexicalTermsNatively(text: String): List<String> = refusing { lexicalTermsOf(text) }

internal actual fun lexicalPairEvidenceNatively(left: String, right: String): MemoryLexicalPairEvidence? =
    refusing { lexicalPairEvidence(left, right) }?.let { MemoryLexicalPairEvidence(it.kind, it.value, it.weight) }

internal actual fun nounTagsNatively(text: String, maxKeyphrases: Int): List<String> = refusing { lexicalNounTags(text, maxKeyphrases.count()) }

internal actual fun verbTagsNatively(text: String): List<String> = refusing { lexicalVerbTags(text) }

internal actual fun keyphrasesNatively(text: String, max: Int): List<String> = refusing { lexicalKeyphrases(text, max.count()) }

internal actual fun keyphraseImportanceNatively(text: String, sections: List<Int>, sectionCount: Int): Double =
    refusing { lexicalKeyphraseImportance(text, sections, sectionCount.count()) }
