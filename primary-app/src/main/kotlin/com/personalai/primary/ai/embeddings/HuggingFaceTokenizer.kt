package com.personalai.primary.ai.embeddings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Pure-Kotlin parser for HuggingFace `tokenizer.json` (SentencePiece Unigram & WordPiece/BPE fallback)
 * used by `multilingual-e5-small` ONNX without native tokenizer dependencies.
 */
class HuggingFaceTokenizer private constructor(
    private val pieceToId: Map<String, Int>,
    private val pieceScore: Map<String, Float>,
    private val bosId: Long,
    private val eosId: Long,
    private val unkId: Long,
    private val maxPieceLen: Int
) {
    data class EncodedTokens(
        val inputIds: LongArray,
        val attentionMask: LongArray,
        val tokenTypeIds: LongArray
    )

    fun encode(text: String, maxLength: Int = 512): EncodedTokens {
        val normalized = normalizeForSentencePiece(text)
        val rawIds = mutableListOf<Long>()
        rawIds.add(bosId)

        if (normalized.isNotEmpty()) {
            val tokens = segmentUnigram(normalized)
            for (tok in tokens) {
                if (rawIds.size >= maxLength - 1) break
                val id = pieceToId[tok]?.toLong() ?: unkId
                rawIds.add(id)
            }
        }
        rawIds.add(eosId)

        val len = rawIds.size
        val ids = LongArray(len) { rawIds[it] }
        val mask = LongArray(len) { 1L }
        val types = LongArray(len) { 0L }
        return EncodedTokens(ids, mask, types)
    }

    private fun normalizeForSentencePiece(input: String): String {
        val cleaned = input.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return ""
        // SentencePiece Metaspace marker U+2581
        return "\u2581" + cleaned.replace(' ', '\u2581')
    }

    private fun segmentUnigram(text: String): List<String> {
        val n = text.length
        if (n == 0) return emptyList()
        val bestScore = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }
        val bestLen = IntArray(n + 1) { 1 }
        bestScore[0] = 0f

        for (i in 0 until n) {
            if (bestScore[i] == Float.NEGATIVE_INFINITY) continue
            val maxEnd = minOf(n, i + maxPieceLen)
            var matched = false
            for (end in (i + 1)..maxEnd) {
                val sub = text.substring(i, end)
                val sc = pieceScore[sub]
                if (sc != null) {
                    val candidate = bestScore[i] + sc
                    if (candidate > bestScore[end]) {
                        bestScore[end] = candidate
                        bestLen[end] = end - i
                    }
                    matched = true
                }
            }
            if (!matched) {
                val candidate = bestScore[i] - 25f
                if (candidate > bestScore[i + 1]) {
                    bestScore[i + 1] = candidate
                    bestLen[i + 1] = 1
                }
            }
        }

        val out = ArrayList<String>(n / 2 + 1)
        var pos = n
        while (pos > 0) {
            val len = bestLen[pos].coerceAtLeast(1)
            val start = (pos - len).coerceAtLeast(0)
            out.add(text.substring(start, pos))
            pos = start
        }
        out.reverse()
        return out
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromTokenizerJson(file: File): HuggingFaceTokenizer {
            val root = json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
            val model = root["model"]?.jsonObject ?: error("Invalid tokenizer.json: missing 'model'")
            val vocabElem = model["vocab"] ?: error("Invalid tokenizer.json: missing 'model.vocab'")

            val pieceToId = HashMap<String, Int>(260_000)
            val pieceScore = HashMap<String, Float>(260_000)
            var maxLen = 1

            when (vocabElem) {
                is JsonArray -> {
                    // SentencePiece Unigram format: [[piece, score], ...]
                    vocabElem.forEachIndexed { idx, entry ->
                        val pair = entry.jsonArray
                        val piece = pair[0].jsonPrimitive.content
                        val score = pair.getOrNull(1)?.jsonPrimitive?.float ?: -5.0f
                        pieceToId[piece] = idx
                        pieceScore[piece] = score
                        if (piece.length > maxLen) maxLen = piece.length
                    }
                }
                is JsonObject -> {
                    // BPE / WordPiece dict format: {piece: id}
                    for ((piece, idElem) in vocabElem) {
                        val id = idElem.jsonPrimitive.int
                        pieceToId[piece] = id
                        pieceScore[piece] = -1.0f / piece.length.coerceAtLeast(1)
                        if (piece.length > maxLen) maxLen = piece.length
                    }
                }
                else -> error("Unsupported vocab structure in tokenizer.json")
            }

            // Include added_tokens
            root["added_tokens"]?.jsonArray?.forEach { tokElem ->
                val obj = tokElem.jsonObject
                val content = obj["content"]?.jsonPrimitive?.content ?: return@forEach
                val id = obj["id"]?.jsonPrimitive?.int ?: return@forEach
                pieceToId[content] = id
            }

            val bosId = (pieceToId["<s>"] ?: pieceToId["[CLS]"] ?: 0).toLong()
            val eosId = (pieceToId["</s>"] ?: pieceToId["[SEP]"] ?: 2).toLong()
            val unkId = (pieceToId["<unk>"] ?: pieceToId["[UNK]"] ?: 3).toLong()

            return HuggingFaceTokenizer(
                pieceToId = pieceToId,
                pieceScore = pieceScore,
                bosId = bosId,
                eosId = eosId,
                unkId = unkId,
                maxPieceLen = maxLen.coerceIn(1, 32)
            )
        }
    }
}
