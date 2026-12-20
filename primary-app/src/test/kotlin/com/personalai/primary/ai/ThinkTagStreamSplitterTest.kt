package com.personalai.primary.ai

import com.personalai.primary.ai.llm.ThinkTagStreamSplitter
import org.junit.Assert.assertEquals
import org.junit.Test

class ThinkTagStreamSplitterTest {

    @Test
    fun `strips inline think tags cleanly across arbitrary chunk boundaries`() {
        val splitter = ThinkTagStreamSplitter()
        val answer = StringBuilder()
        val thought = StringBuilder()

        val chunks = listOf("Hel", "<th", "ink>step 1 ", "internal", "</thi", "nk>lo ", "world!")
        for (c in chunks) {
            val res = splitter.push(c)
            answer.append(res.answerDelta)
            thought.append(res.thoughtDelta)
        }
        val tail = splitter.flush()
        answer.append(tail.answerDelta)
        thought.append(tail.thoughtDelta)

        assertEquals("Hello world!", answer.toString())
        assertEquals("step 1 internal", thought.toString())
    }

    @Test
    fun `handles case-insensitive tags and unclosed think block without leaking CoT`() {
        val splitter = ThinkTagStreamSplitter()
        val r1 = splitter.push("Answer: <THINK>private reasoning")
        val r2 = splitter.flush()

        assertEquals("Answer: ", r1.answerDelta + r2.answerDelta)
        assertEquals("private reasoning", r1.thoughtDelta + r2.thoughtDelta)
    }

    @Test
    fun `passes normal angle brackets straight through to answer`() {
        val splitter = ThinkTagStreamSplitter()
        val r1 = splitter.push("If a < b and c > d")
        val r2 = splitter.flush()

        assertEquals("If a < b and c > d", r1.answerDelta + r2.answerDelta)
        assertEquals("", r1.thoughtDelta + r2.thoughtDelta)
    }
}
