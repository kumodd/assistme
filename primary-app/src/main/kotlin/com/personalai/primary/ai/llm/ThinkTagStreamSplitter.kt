package com.personalai.primary.ai.llm

/**
 * Stateful streaming splitter that isolates inline `<think>...</think>` reasoning blocks
 * (case-insensitive, safe across arbitrary chunk boundaries) so internal chain-of-thought
 * is routed strictly to [SplitResult.thoughtDelta] and NEVER leaked into [SplitResult.answerDelta].
 */
class ThinkTagStreamSplitter {
    data class SplitResult(
        val answerDelta: String = "",
        val thoughtDelta: String = ""
    )

    private val buffer = StringBuilder()
    private var inThink = false

    fun push(chunk: String): SplitResult {
        if (chunk.isEmpty()) return SplitResult()
        buffer.append(chunk)
        val answerOut = StringBuilder()
        val thoughtOut = StringBuilder()

        while (buffer.isNotEmpty()) {
            val tag = if (inThink) CLOSE_TAG else OPEN_TAG
            val text = buffer.toString()
            val idx = text.indexOf(tag, ignoreCase = true)
            if (idx >= 0) {
                val segment = text.substring(0, idx)
                if (inThink) thoughtOut.append(segment) else answerOut.append(segment)
                buffer.delete(0, idx + tag.length)
                inThink = !inThink
                continue
            }

            // Hold back a potential partial tag prefix at the end of the buffer.
            val holdBack = longestPartialPrefixLength(text, tag)
            val safeEnd = text.length - holdBack
            if (safeEnd > 0) {
                val safe = text.substring(0, safeEnd)
                if (inThink) thoughtOut.append(safe) else answerOut.append(safe)
                buffer.delete(0, safeEnd)
            }
            break
        }

        return SplitResult(
            answerDelta = answerOut.toString(),
            thoughtDelta = thoughtOut.toString()
        )
    }

    fun flush(): SplitResult {
        if (buffer.isEmpty()) return SplitResult()
        val remaining = buffer.toString()
        buffer.clear()
        return if (inThink) {
            SplitResult(thoughtDelta = remaining)
        } else {
            SplitResult(answerDelta = remaining)
        }
    }

    private fun longestPartialPrefixLength(text: String, tag: String): Int {
        val maxCheck = minOf(text.length, tag.length - 1)
        for (len in maxCheck downTo 1) {
            if (text.regionMatches(text.length - len, tag, 0, len, ignoreCase = true)) {
                return len
            }
        }
        return 0
    }

    companion object {
        private const val OPEN_TAG = "<think>"
        private const val CLOSE_TAG = "</think>"
    }
}
