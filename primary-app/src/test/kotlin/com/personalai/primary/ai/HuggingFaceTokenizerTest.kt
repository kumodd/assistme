package com.personalai.primary.ai

import com.personalai.primary.ai.embeddings.HuggingFaceTokenizer
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.io.File

class HuggingFaceTokenizerTest {

    @Test
    fun `parses Unigram vocab array with unicode escapes and added_tokens`() {
        val file = File.createTempFile("tok_unigram_", ".json")
        try {
            file.writeText(
                """
                {
                  "version": "1.0",
                  "truncation": null,
                  "padding": null,
                  "added_tokens": [
                    {"id": 0, "content": "<s>", "single_word": false},
                    {"id": 2, "content": "</s>", "single_word": false},
                    {"id": 3, "content": "<unk>", "single_word": false}
                  ],
                  "normalizer": {"type": "Sequence", "normalizers": []},
                  "model": {
                    "type": "Unigram",
                    "unk_id": 3,
                    "vocab": [
                      ["<s>", 0.0],
                      ["<pad>", 0.0],
                      ["</s>", 0.0],
                      ["<unk>", 0.0],
                      ["\u2581hello", -1.2],
                      ["\u2581world", -1.5],
                      ["\u2581", -2.5],
                      ["h", -3.0]
                    ]
                  }
                }
                """.trimIndent(),
                Charsets.UTF_8
            )
            val tok = HuggingFaceTokenizer.fromTokenizerJson(file)
            val encoded = tok.encode("hello world")
            assertArrayEquals(longArrayOf(0L, 4L, 5L, 2L), encoded.inputIds)
            assertArrayEquals(longArrayOf(1L, 1L, 1L, 1L), encoded.attentionMask)
            assertArrayEquals(longArrayOf(0L, 0L, 0L, 0L), encoded.tokenTypeIds)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `parses BPE or WordPiece vocab object format`() {
        val file = File.createTempFile("tok_bpe_", ".json")
        try {
            file.writeText(
                """
                {
                  "model": {
                    "type": "WordPiece",
                    "vocab": {
                      "[CLS]": 10,
                      "[SEP]": 11,
                      "[UNK]": 12,
                      "\u2581hi": 20,
                      "\u2581there": 21
                    }
                  },
                  "added_tokens": []
                }
                """.trimIndent(),
                Charsets.UTF_8
            )
            val tok = HuggingFaceTokenizer.fromTokenizerJson(file)
            val encoded = tok.encode("hi there")
            assertArrayEquals(longArrayOf(10L, 20L, 21L, 11L), encoded.inputIds)
        } finally {
            file.delete()
        }
    }
}
