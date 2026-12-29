package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.resources.Res
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.ExperimentalResourceApi

/**
 * The language data memory reads text with: WordNet 3.1 and the part-of-speech tagger's weights, two gzip'd resources made by
 * tools/memory_lexicon. The native core holds them, once for the process; nothing of them stays here.
 */
internal object MemoryLanguage {
    private const val WORDNET_FILE = "files/aive-wordnet-v1.txt.gz"
    private const val TAGGER_FILE = "files/aive-pos-tagger-v1.txt.gz"

    private val mutex = Mutex()

    /** Whether the native core has both. */
    @kotlin.concurrent.Volatile
    var loaded: Boolean = false
        private set

    /** Hands both to the native core, the first time it is called. */
    @OptIn(ExperimentalResourceApi::class)
    suspend fun load() {
        if (loaded) return
        mutex.withLock {
            if (loaded) return
            withContext(Dispatchers.Default) {
                loadNativeWordNet(Res.readBytes(WORDNET_FILE))
                loadNativePosTagger(Res.readBytes(TAGGER_FILE))
            }
            loaded = true
        }
    }
}
