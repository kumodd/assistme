package com.personalai.primary.memory

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class DueTimeParserTest {

    @Test
    fun `parses relative future offsets and tomorrow with explicit clock time`() {
        val base = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 10, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val rel = DueTimeParser.parseDueTime("in 2 hours", referenceMs = base)
        assertNotNull(rel)
        assertTrue("Expected ~2h ahead", kotlin.math.abs(rel!!.dueAtMs - (base + 2 * 3_600_000L)) < 5_000L)

        val tmrw = DueTimeParser.parseDueTime("Tomorrow 5 PM", referenceMs = base)
        assertNotNull(tmrw)
        val cal = Calendar.getInstance().apply { timeInMillis = tmrw!!.dueAtMs }
        assertTrue(cal.get(Calendar.DAY_OF_MONTH) == 11)
        assertTrue(cal.get(Calendar.HOUR_OF_DAY) == 17)
    }

    @Test
    fun `parses free-text commitment due time and Hinglish markers`() {
        val base = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 10, 11, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val fromSentence = DueTimeParser.parseDueTime(
            dueLabel = null,
            fallbackText = "Send Series A deck to Rahul tomorrow 6:30 pm",
            referenceMs = base
        )
        assertNotNull(fromSentence)
        val cal = Calendar.getInstance().apply { timeInMillis = fromSentence!!.dueAtMs }
        assertTrue(cal.get(Calendar.HOUR_OF_DAY) == 18)
        assertTrue(cal.get(Calendar.MINUTE) == 30)

        val hinglish = DueTimeParser.parseDueTime(
            dueLabel = null,
            fallbackText = "Bhai kal shaam 7 baje presentation bhejna hai",
            referenceMs = base
        )
        assertNotNull(hinglish)
        val hCal = Calendar.getInstance().apply { timeInMillis = hinglish!!.dueAtMs }
        assertTrue(hCal.get(Calendar.DAY_OF_MONTH) == 11)
        assertTrue(hCal.get(Calendar.HOUR_OF_DAY) == 19)
    }

    @Test
    fun `parses rich temporal query windows for Ask Sunbo`() {
        val base = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 10, 14, 0, 0) // Thursday
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val threeDaysAgo = DueTimeParser.parseTemporalQueryWindow("What did we discuss 3 days ago?", base)
        assertNotNull(threeDaysAgo)
        assertTrue(threeDaysAgo!!.second < base)

        val lastMonth = DueTimeParser.parseTemporalQueryWindow("What valuation did Sequoia mention in November?", base)
        assertNotNull(lastMonth)
        val startCal = Calendar.getInstance().apply { timeInMillis = lastMonth!!.first }
        assertTrue(startCal.get(Calendar.MONTH) == Calendar.NOVEMBER)

        val monday = DueTimeParser.parseTemporalQueryWindow("Summarize Monday's product meeting", base)
        assertNotNull(monday)
        val monCal = Calendar.getInstance().apply { timeInMillis = monday!!.first }
        assertTrue(monCal.get(Calendar.DAY_OF_WEEK) == Calendar.MONDAY)

        // Explicit ISO & month-day query parsing
        val isoWin = DueTimeParser.parseTemporalQueryWindow("What happened on 2026-12-08?", base)
        assertNotNull(isoWin)
        val isoCal = Calendar.getInstance().apply { timeInMillis = isoWin!!.first }
        assertTrue(isoCal.get(Calendar.YEAR) == 2026 && isoCal.get(Calendar.DAY_OF_MONTH) == 8)

        // Calendar Mon-Sun "this week", "last week", "next week"
        val thisWk = DueTimeParser.parseTemporalQueryWindow("List meetings this week", base)
        assertNotNull(thisWk)
        val wkStart = Calendar.getInstance().apply { timeInMillis = thisWk!!.first }
        val wkEnd = Calendar.getInstance().apply { timeInMillis = thisWk!!.second }
        assertTrue(wkStart.get(Calendar.DAY_OF_WEEK) == Calendar.MONDAY)
        assertTrue(wkStart.get(Calendar.DAY_OF_MONTH) == 7)
        assertTrue(wkEnd.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY)
        assertTrue(wkEnd.get(Calendar.DAY_OF_MONTH) == 13)

        val nextWk = DueTimeParser.parseTemporalQueryWindow("What is due next week?", base)
        assertNotNull(nextWk)
        val nStart = Calendar.getInstance().apply { timeInMillis = nextWk!!.first }
        assertTrue(nStart.get(Calendar.DAY_OF_MONTH) == 14)

        // Future weekday vs past weekday disambiguation + 3-letter abbreviation
        val dueFri = DueTimeParser.parseTemporalQueryWindow("What tasks are due Fri?", base)
        assertNotNull(dueFri)
        assertTrue("Expected due Fri to point forward from Thu Dec 10 to Fri Dec 11", dueFri!!.first > base)
        val friCal = Calendar.getInstance().apply { timeInMillis = dueFri.first }
        assertTrue(friCal.get(Calendar.DAY_OF_MONTH) == 11)
    }
}
