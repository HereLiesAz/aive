package com.hereliesaz.geministrator

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** Every on-device generation opens its tokenizer with [openPromptTokenizer]. */
class PromptTokenizerTest {
    /** DJL, given no options, returns 512 tokens for this prompt and the last of them is "word". */
    @Test
    fun aPromptOver512TokensKeepsItsLastWords() {
        val root = Files.createTempDirectory("prompt-tokenizer").toFile()
        try {
            root.resolve("tokenizer.json").writeText(
                """{"version":"1.0","truncation":null,"padding":null,"added_tokens":[],"normalizer":null,""" +
                    """"pre_tokenizer":{"type":"Whitespace"},"post_processor":null,"decoder":null,""" +
                    """"model":{"type":"WordLevel","vocab":{"[UNK]":0,"word":1,"the":2,"end":3},"unk_token":"[UNK]"}}""",
            )
            val ids = openPromptTokenizer(root).use { it.encode("word ".repeat(700) + "the end").ids }

            assertEquals(702, ids.size)
            assertEquals(listOf(2L, 3L), ids.takeLast(2))
        } finally {
            root.deleteRecursively()
        }
    }
}
