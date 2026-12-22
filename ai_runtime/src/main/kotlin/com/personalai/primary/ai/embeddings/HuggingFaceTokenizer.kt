package com.personalai.primary.ai.embeddings

import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.Reader

/**
 * Pure-Kotlin streaming parser for HuggingFace `tokenizer.json` (SentencePiece Unigram & WordPiece/BPE fallback)
 * used by `multilingual-e5-small` ONNX without native tokenizer dependencies or full-DOM heap spikes.
 */
class HuggingFaceTokenizer private constructor(
    private val pieceToId: Map<String, Int>,
    private val pieceScores: FloatArray,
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
                val id = pieceToId[sub]
                if (id != null && id >= 0 && id < pieceScores.size) {
                    val sc = pieceScores[id]
                    if (sc != Float.NEGATIVE_INFINITY) {
                        val candidate = bestScore[i] + sc
                        if (candidate > bestScore[end]) {
                            bestScore[end] = candidate
                            bestLen[end] = end - i
                        }
                        matched = true
                    }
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

    private class FloatArrayBuilder(initialCapacity: Int = 16_384) {
        private var data = FloatArray(initialCapacity) { Float.NEGATIVE_INFINITY }
        private var size = 0

        fun set(index: Int, value: Float) {
            if (index < 0) return
            ensureCapacity(index + 1)
            data[index] = value
            if (index + 1 > size) size = index + 1
        }

        fun ensureCapacity(minCap: Int) {
            if (minCap <= data.size) return
            var newCap = data.size.coerceAtLeast(16)
            while (newCap < minCap) {
                newCap = if (newCap > Int.MAX_VALUE / 2) minCap else newCap * 2
            }
            val oldSize = data.size
            data = data.copyOf(newCap)
            data.fill(Float.NEGATIVE_INFINITY, oldSize, newCap)
        }

        fun build(): FloatArray = data.copyOf(size)
    }

    /**
     * Minimal streaming JSON reader extracting only `model.vocab` and `added_tokens`
     * without loading the whole file or constructing a DOM tree.
     */
    private class StreamingJsonReader(private val reader: Reader) {
        private var hasPeeked = false
        private var peekedChar = -1
        private val scratch = StringBuilder(64)

        private fun readChar(): Int {
            if (hasPeeked) {
                hasPeeked = false
                return peekedChar
            }
            return reader.read()
        }

        private fun peekChar(): Int {
            if (!hasPeeked) {
                peekedChar = reader.read()
                hasPeeked = true
            }
            return peekedChar
        }

        fun skipWhitespace(): Int {
            var ch = peekChar()
            while (ch == ' '.code || ch == '\n'.code || ch == '\r'.code || ch == '\t'.code) {
                readChar()
                ch = peekChar()
            }
            return ch
        }

        fun expect(expected: Char) {
            val ch = skipWhitespace()
            if (ch != expected.code) {
                val found = if (ch == -1) "EOF" else "'${ch.toChar()}'"
                error("Invalid tokenizer.json: expected '$expected', got $found")
            }
            readChar()
        }

        fun readString(): String {
            expect('"')
            scratch.setLength(0)
            while (true) {
                val ch = readChar()
                if (ch == -1) error("Invalid tokenizer.json: unterminated string")
                if (ch == '"'.code) return scratch.toString()
                if (ch == '\\'.code) {
                    when (val esc = readChar()) {
                        '"'.code -> scratch.append('"')
                        '\\'.code -> scratch.append('\\')
                        '/'.code -> scratch.append('/')
                        'b'.code -> scratch.append('\b')
                        'f'.code -> scratch.append('\u000C')
                        'n'.code -> scratch.append('\n')
                        'r'.code -> scratch.append('\r')
                        't'.code -> scratch.append('\t')
                        'u'.code -> {
                            val codeUnit = readHex4()
                            if (Character.isHighSurrogate(codeUnit)) {
                                if (peekChar() == '\\'.code) {
                                    readChar()
                                    val nextEsc = readChar()
                                    if (nextEsc == 'u'.code) {
                                        val lowUnit = readHex4()
                                        if (Character.isLowSurrogate(lowUnit)) {
                                            scratch.append(codeUnit)
                                            scratch.append(lowUnit)
                                        } else {
                                            scratch.append(codeUnit)
                                            scratch.append(lowUnit)
                                        }
                                    } else {
                                        scratch.append(codeUnit)
                                        scratch.append(nextEsc.toChar())
                                    }
                                } else {
                                    scratch.append(codeUnit)
                                }
                            } else {
                                scratch.append(codeUnit)
                            }
                        }
                        -1 -> error("Invalid tokenizer.json: unterminated escape")
                        else -> scratch.append(esc.toChar())
                    }
                } else {
                    scratch.append(ch.toChar())
                }
            }
        }

        private fun readHex4(): Char {
            var value = 0
            repeat(4) {
                val c = readChar()
                val digit = when (c) {
                    in '0'.code..'9'.code -> c - '0'.code
                    in 'a'.code..'f'.code -> 10 + (c - 'a'.code)
                    in 'A'.code..'F'.code -> 10 + (c - 'A'.code)
                    else -> error("Invalid tokenizer.json: invalid unicode escape digit")
                }
                value = (value shl 4) or digit
            }
            return value.toChar()
        }

        fun readNumberString(): String {
            skipWhitespace()
            scratch.setLength(0)
            while (true) {
                val ch = peekChar()
                if (ch == -1) break
                val c = ch.toChar()
                if (c in '0'..'9' || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                    scratch.append(c)
                    readChar()
                } else {
                    break
                }
            }
            if (scratch.isEmpty()) error("Invalid tokenizer.json: expected number")
            return scratch.toString()
        }

        fun skipValue() {
            when (val ch = skipWhitespace()) {
                '{'.code -> skipObject()
                '['.code -> skipArray()
                '"'.code -> skipString()
                't'.code -> consumeLiteral("true")
                'f'.code -> consumeLiteral("false")
                'n'.code -> consumeLiteral("null")
                else -> {
                    if (ch == '-'.code || ch in '0'.code..'9'.code) {
                        readNumberString()
                    } else {
                        val found = if (ch == -1) "EOF" else "'${ch.toChar()}'"
                        error("Invalid tokenizer.json: unexpected value token $found")
                    }
                }
            }
        }

        private fun skipString() {
            expect('"')
            while (true) {
                val ch = readChar()
                if (ch == -1) error("Invalid tokenizer.json: unterminated string")
                if (ch == '"'.code) return
                if (ch == '\\'.code) {
                    val esc = readChar()
                    if (esc == -1) error("Invalid tokenizer.json: unterminated escape")
                    if (esc == 'u'.code) {
                        repeat(4) {
                            if (readChar() == -1) error("Invalid tokenizer.json: truncated unicode escape")
                        }
                    }
                }
            }
        }

        private fun skipObject() {
            expect('{')
            if (skipWhitespace() == '}'.code) {
                readChar()
                return
            }
            while (true) {
                skipString()
                expect(':')
                skipValue()
                val sep = skipWhitespace()
                if (sep == ','.code) {
                    readChar()
                } else if (sep == '}'.code) {
                    readChar()
                    return
                } else {
                    error("Invalid tokenizer.json: expected ',' or '}' in object")
                }
            }
        }

        private fun skipArray() {
            expect('[')
            if (skipWhitespace() == ']'.code) {
                readChar()
                return
            }
            while (true) {
                skipValue()
                val sep = skipWhitespace()
                if (sep == ','.code) {
                    readChar()
                } else if (sep == ']'.code) {
                    readChar()
                    return
                } else {
                    error("Invalid tokenizer.json: expected ',' or ']' in array")
                }
            }
        }

        private fun consumeLiteral(literal: String) {
            for (expected in literal) {
                val ch = readChar()
                if (ch != expected.code) {
                    error("Invalid tokenizer.json: expected literal '$literal'")
                }
            }
        }
    }

    companion object {
        fun fromTokenizerJson(file: File): HuggingFaceTokenizer {
            val pieceToId = HashMap<String, Int>(65_536)
            val scoresBuilder = FloatArrayBuilder(65_536)
            var foundModel = false
            var foundVocab = false
            var maxLen = 1

            BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8), 64 * 1024).use { reader ->
                val json = StreamingJsonReader(reader)
                json.expect('{')
                if (json.skipWhitespace() != '}'.code) {
                    while (true) {
                        val topKey = json.readString()
                        json.expect(':')
                        when (topKey) {
                            "model" -> {
                                foundModel = true
                                json.expect('{')
                                if (json.skipWhitespace() != '}'.code) {
                                    while (true) {
                                        val modelKey = json.readString()
                                        json.expect(':')
                                        if (modelKey == "vocab") {
                                            foundVocab = true
                                            maxLen = maxOf(
                                                maxLen,
                                                parseVocab(json, pieceToId, scoresBuilder)
                                            )
                                        } else {
                                            json.skipValue()
                                        }
                                        val sep = json.skipWhitespace()
                                        if (sep == ','.code) {
                                            json.expect(',')
                                        } else if (sep == '}'.code) {
                                            json.expect('}')
                                            break
                                        } else {
                                            error("Invalid tokenizer.json: malformed 'model' object")
                                        }
                                    }
                                } else {
                                    json.expect('}')
                                }
                            }
                            "added_tokens" -> {
                                parseAddedTokens(json, pieceToId, scoresBuilder)
                            }
                            else -> json.skipValue()
                        }
                        val sep = json.skipWhitespace()
                        if (sep == ','.code) {
                            json.expect(',')
                        } else if (sep == '}'.code) {
                            json.expect('}')
                            break
                        } else {
                            error("Invalid tokenizer.json: malformed root object")
                        }
                    }
                } else {
                    json.expect('}')
                }
            }

            if (!foundModel) error("Invalid tokenizer.json: missing 'model'")
            if (!foundVocab) error("Invalid tokenizer.json: missing 'model.vocab'")

            val bosId = (pieceToId["<s>"] ?: pieceToId["[CLS]"] ?: 0).toLong()
            val eosId = (pieceToId["</s>"] ?: pieceToId["[SEP]"] ?: 2).toLong()
            val unkId = (pieceToId["<unk>"] ?: pieceToId["[UNK]"] ?: 3).toLong()

            return HuggingFaceTokenizer(
                pieceToId = pieceToId,
                pieceScores = scoresBuilder.build(),
                bosId = bosId,
                eosId = eosId,
                unkId = unkId,
                maxPieceLen = maxLen.coerceIn(1, 32)
            )
        }

        private fun parseVocab(
            json: StreamingJsonReader,
            pieceToId: HashMap<String, Int>,
            scoresBuilder: FloatArrayBuilder
        ): Int {
            var maxLen = 1
            when (json.skipWhitespace()) {
                '['.code -> {
                    // SentencePiece Unigram format: [[piece, score], ...]
                    json.expect('[')
                    var idx = 0
                    if (json.skipWhitespace() != ']'.code) {
                        while (true) {
                            json.expect('[')
                            val piece = json.readString()
                            var score = -5.0f
                            if (json.skipWhitespace() == ','.code) {
                                json.expect(',')
                                score = json.readNumberString().toFloatOrNull() ?: -5.0f
                                while (json.skipWhitespace() == ','.code) {
                                    json.expect(',')
                                    json.skipValue()
                                }
                            }
                            json.expect(']')
                            pieceToId[piece] = idx
                            scoresBuilder.set(idx, score)
                            if (piece.length > maxLen) maxLen = piece.length
                            idx++

                            val sep = json.skipWhitespace()
                            if (sep == ','.code) {
                                json.expect(',')
                            } else if (sep == ']'.code) {
                                json.expect(']')
                                break
                            } else {
                                error("Invalid tokenizer.json: malformed vocab array")
                            }
                        }
                    } else {
                        json.expect(']')
                    }
                }
                '{'.code -> {
                    // BPE / WordPiece dict format: {piece: id}
                    json.expect('{')
                    if (json.skipWhitespace() != '}'.code) {
                        while (true) {
                            val piece = json.readString()
                            json.expect(':')
                            val id = json.readNumberString().toIntOrNull()
                                ?: error("Invalid tokenizer.json: non-integer vocab id for '$piece'")
                            pieceToId[piece] = id
                            scoresBuilder.set(id, -1.0f / piece.length.coerceAtLeast(1))
                            if (piece.length > maxLen) maxLen = piece.length

                            val sep = json.skipWhitespace()
                            if (sep == ','.code) {
                                json.expect(',')
                            } else if (sep == '}'.code) {
                                json.expect('}')
                                break
                            } else {
                                error("Invalid tokenizer.json: malformed vocab object")
                            }
                        }
                    } else {
                        json.expect('}')
                    }
                }
                else -> error("Unsupported vocab structure in tokenizer.json")
            }
            return maxLen
        }

        private fun parseAddedTokens(
            json: StreamingJsonReader,
            pieceToId: HashMap<String, Int>,
            scoresBuilder: FloatArrayBuilder
        ) {
            if (json.skipWhitespace() == 'n'.code) {
                json.skipValue()
                return
            }
            json.expect('[')
            if (json.skipWhitespace() != ']'.code) {
                while (true) {
                    if (json.skipWhitespace() == '{'.code) {
                        var content: String? = null
                        var id: Int? = null
                        json.expect('{')
                        if (json.skipWhitespace() != '}'.code) {
                            while (true) {
                                val key = json.readString()
                                json.expect(':')
                                when (key) {
                                    "content" -> content = if (json.skipWhitespace() == '"'.code) {
                                        json.readString()
                                    } else {
                                        json.skipValue()
                                        null
                                    }
                                    "id" -> id = if (json.skipWhitespace() in '0'.code..'9'.code || json.skipWhitespace() == '-'.code) {
                                        json.readNumberString().toIntOrNull()
                                    } else {
                                        json.skipValue()
                                        null
                                    }
                                    else -> json.skipValue()
                                }
                                val sep = json.skipWhitespace()
                                if (sep == ','.code) {
                                    json.expect(',')
                                } else if (sep == '}'.code) {
                                    json.expect('}')
                                    break
                                } else {
                                    error("Invalid tokenizer.json: malformed added_tokens entry")
                                }
                            }
                        } else {
                            json.expect('}')
                        }
                        if (content != null && id != null) {
                            pieceToId[content] = id
                        }
                    } else {
                        json.skipValue()
                    }
                    val sep = json.skipWhitespace()
                    if (sep == ','.code) {
                        json.expect(',')
                    } else if (sep == ']'.code) {
                        json.expect(']')
                        break
                    } else {
                        error("Invalid tokenizer.json: malformed added_tokens array")
                    }
                }
            } else {
                json.expect(']')
            }
        }
    }
}
