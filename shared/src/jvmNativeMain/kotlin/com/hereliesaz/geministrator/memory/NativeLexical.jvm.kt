package com.hereliesaz.geministrator.memory

import uniffi.aive_ffi.embedBuiltIn
import uniffi.aive_ffi.lexicalPairEvidence
import uniffi.aive_ffi.lexicalTermsOf
import uniffi.aive_ffi.loadPosTagger
import uniffi.aive_ffi.textNames
import uniffi.aive_ffi.verbSynonyms

internal actual fun lexicalTermsNatively(text: String): List<String> = refusing { lexicalTermsOf(text) }

internal actual fun lexicalPairEvidenceNatively(left: String, right: String): MemoryLexicalPairEvidence? =
    refusing { lexicalPairEvidence(left, right) }?.let { MemoryLexicalPairEvidence(it.kind, it.value, it.weight) }

internal actual fun textNamesNatively(text: String): MemoryTextNames =
    refusing { textNames(text) }.let { MemoryTextNames(it.entities, it.actions, it.codeSymbols, it.codeActions) }

internal actual fun verbSynonymsNatively(verb: String): List<String> = refusing { verbSynonyms(verb) }

internal actual fun loadNativePosTagger(gz: ByteArray) = refusing { loadPosTagger(gz) }

internal actual fun embedBuiltInNatively(texts: List<String>, dimension: Int, wordNetConcepts: Boolean): List<FloatArray> =
    refusing { embedBuiltIn(texts, dimension.toUInt(), wordNetConcepts) }.map(List<Float>::toFloatArray)
