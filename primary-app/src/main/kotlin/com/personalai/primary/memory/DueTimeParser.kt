package com.personalai.primary.memory

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class ParsedDueTime(
    val dueAtMs: Long,
    val formattedLabel: String
)

/**
 * Deterministic, zero-network natural-language due-date & temporal query parser supporting
 * English, Hindi, and Roman Hinglish expressions for executive commitments, reminders, and Ask queries.
 */
object DueTimeParser {

    private val inRelativeRegex = Regex(
        """\bin\s+(\d{1,3})\s*(min|mins|minute|minutes|hr|hrs|hour|hours|day|days|week|weeks)\b""",
        RegexOption.IGNORE_CASE
    )

    private val agoRelativeRegex = Regex(
        """\b(\d{1,3})\s*(day|days|week|weeks|month|months)\s+ago\b""",
        RegexOption.IGNORE_CASE
    )

    private val clock12Regex = Regex(
        """\b(1[0-2]|0?[1-9])(?::([0-5]\d))?\s*(am|pm|a\.m\.|p\.m\.)\b""",
        RegexOption.IGNORE_CASE
    )

    private val clock24Regex = Regex(
        """\b([01]?\d|2[0-3]):([0-5]\d)\b"""
    )

    private val hindiBajeRegex = Regex(
        """\b(1[0-2]|0?[1-9])\s*(?:बजे|baje)\b""",
        RegexOption.IGNORE_CASE
    )

    private val isoDateRegex = Regex("""\b(20\d{2})-(0?[1-9]|1[0-2])-(0?[1-9]|[12]\d|3[01])\b""")

    private val monthNameMap = mapOf(
        "jan" to Calendar.JANUARY, "january" to Calendar.JANUARY,
        "feb" to Calendar.FEBRUARY, "february" to Calendar.FEBRUARY,
        "mar" to Calendar.MARCH, "march" to Calendar.MARCH,
        "apr" to Calendar.APRIL, "april" to Calendar.APRIL,
        "may" to Calendar.MAY,
        "jun" to Calendar.JUNE, "june" to Calendar.JUNE,
        "jul" to Calendar.JULY, "july" to Calendar.JULY,
        "aug" to Calendar.AUGUST, "august" to Calendar.AUGUST,
        "sep" to Calendar.SEPTEMBER, "sept" to Calendar.SEPTEMBER, "september" to Calendar.SEPTEMBER,
        "oct" to Calendar.OCTOBER, "october" to Calendar.OCTOBER,
        "nov" to Calendar.NOVEMBER, "november" to Calendar.NOVEMBER,
        "dec" to Calendar.DECEMBER, "december" to Calendar.DECEMBER
    )

    private val monthDayRegex = Regex(
        """\b(?:(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\s+(\d{1,2})(?:st|nd|rd|th)?|(\d{1,2})(?:st|nd|rd|th)?\s+(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?))\b""",
        RegexOption.IGNORE_CASE
    )

    private val weekdayAliases = listOf(
        Triple(Calendar.MONDAY, listOf("monday", "mon", "somvar", "सोमवार"), "Mon"),
        Triple(Calendar.TUESDAY, listOf("tuesday", "tue", "tues", "mangalvar", "मंगलवार"), "Tue"),
        Triple(Calendar.WEDNESDAY, listOf("wednesday", "wed", "budhvar", "बुधवार"), "Wed"),
        Triple(Calendar.THURSDAY, listOf("thursday", "thu", "thurs", "guruvar", "गुरुवार", "बृहस्पतिवार"), "Thu"),
        Triple(Calendar.FRIDAY, listOf("friday", "fri", "shukravar", "शुक्रवार"), "Fri"),
        Triple(Calendar.SATURDAY, listOf("saturday", "sat", "shanivar", "शनिवार"), "Sat"),
        Triple(Calendar.SUNDAY, listOf("sunday", "sun", "ravivar", "रविवार"), "Sun")
    )

    /**
     * Parses a user-supplied `dueLabel` (e.g. "Tomorrow 5 PM", "Friday", "in 2 hours", "15 Dec 3pm")
     * or falls back to scanning [fallbackText] for commitment timing expressions.
     */
    fun parseDueTime(
        dueLabel: String?,
        fallbackText: String? = null,
        referenceMs: Long = System.currentTimeMillis()
    ): ParsedDueTime? {
        val primary = dueLabel?.trim()?.takeIf { it.isNotEmpty() }
        if (primary != null) {
            parseSingleText(primary, referenceMs, strictFreeText = false)?.let { parsed ->
                return parsed.copy(
                    formattedLabel = primary.takeIf { it.length <= 36 } ?: parsed.formattedLabel
                )
            }
        }
        val secondary = fallbackText?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return parseSingleText(secondary, referenceMs, strictFreeText = true)
    }

    private fun parseSingleText(
        raw: String,
        referenceMs: Long,
        strictFreeText: Boolean
    ): ParsedDueTime? {
        val lower = raw.lowercase(Locale.US)

        // 1. Relative "in N mins/hours/days/weeks"
        inRelativeRegex.find(lower)?.let { m ->
            val amount = m.groupValues[1].toIntOrNull() ?: return@let
            val unit = m.groupValues[2]
            val deltaMs = when {
                unit.startsWith("min") -> amount * 60_000L
                unit.startsWith("h") -> amount * 3_600_000L
                unit.startsWith("d") -> amount * 86_400_000L
                unit.startsWith("w") -> amount * 7L * 86_400_000L
                else -> 0L
            }
            if (deltaMs > 0L) {
                val targetMs = referenceMs + deltaMs
                return ParsedDueTime(targetMs, formatFriendlyDue(targetMs, referenceMs))
            }
        }

        val explicitClock = extractClockHourMinute(lower)
        val cal = Calendar.getInstance().apply {
            timeInMillis = referenceMs
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        var matchedDate = false
        var defaultHour = 10
        var defaultMin = 0

        when {
            lower.contains("day after tomorrow") || lower.contains("parso") || lower.contains("परसों") -> {
                cal.add(Calendar.DAY_OF_YEAR, 2)
                matchedDate = true
            }
            lower.contains("tomorrow") || lower.contains("tmrw") || lower.contains("kal ") ||
                lower.endsWith(" kal") || lower == "kal" || lower.contains("कल") -> {
                cal.add(Calendar.DAY_OF_YEAR, 1)
                defaultHour = when {
                    lower.contains("evening") || lower.contains("night") || lower.contains("शाम") || lower.contains("रात") -> 19
                    lower.contains("afternoon") || lower.contains("दोपहर") -> 14
                    else -> 10
                }
                matchedDate = true
            }
            lower.contains("tonight") || lower.contains("this evening") ||
                lower.contains("aaj shaam") || lower.contains("aaj raat") ||
                lower.contains("आज शाम") || lower.contains("आज रात") -> {
                defaultHour = 20
                matchedDate = true
            }
            lower.contains("this afternoon") || lower.contains("aaj dopahar") || lower.contains("आज दोपहर") -> {
                defaultHour = 15
                matchedDate = true
            }
            lower.contains("later today") || lower.contains("eod") || lower.contains("end of day") ||
                lower.contains("by today") || (!strictFreeText && (lower.contains("today") || lower.contains("आज"))) -> {
                defaultHour = 18
                matchedDate = true
            }
            lower.contains("next week") || lower.contains("अगले हफ्ते") -> {
                cal.add(Calendar.DAY_OF_YEAR, 7)
                defaultHour = 10
                matchedDate = true
            }
            lower.contains("next month") || lower.contains("अगले महीने") -> {
                cal.add(Calendar.MONTH, 1)
                defaultHour = 10
                matchedDate = true
            }
        }

        if (!matchedDate) {
            isoDateRegex.find(lower)?.let { m ->
                val y = m.groupValues[1].toInt()
                val mo = m.groupValues[2].toInt() - 1
                val d = m.groupValues[3].toInt()
                cal.set(y, mo, d)
                matchedDate = true
            }
        }

        if (!matchedDate) {
            monthDayRegex.find(lower)?.let { m ->
                val mName = (m.groupValues[1].ifEmpty { m.groupValues[4] }).lowercase(Locale.US)
                val dayStr = m.groupValues[2].ifEmpty { m.groupValues[3] }
                val monthIdx = monthNameMap[mName]
                val dayNum = dayStr.toIntOrNull()
                if (monthIdx != null && dayNum != null && dayNum in 1..31) {
                    cal.set(Calendar.MONTH, monthIdx)
                    cal.set(Calendar.DAY_OF_MONTH, dayNum)
                    if (cal.timeInMillis < referenceMs - 12L * 3_600_000L) {
                        cal.add(Calendar.YEAR, 1)
                    }
                    matchedDate = true
                }
            }
        }

        if (!matchedDate) {
            for ((dow, tokens, _) in weekdayAliases) {
                val hit = tokens.any { tok ->
                    Regex("""\b${Regex.escape(tok)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(lower)
                }
                if (hit) {
                    if (strictFreeText && !lower.contains("by ") && !lower.contains("on ") &&
                        !lower.contains("next ") && !lower.contains("this ") && !lower.contains("तक")
                    ) {
                        continue
                    }
                    val curDow = cal.get(Calendar.DAY_OF_WEEK)
                    var daysAhead = (dow - curDow + 7) % 7
                    if (daysAhead == 0 || lower.contains("next ")) {
                        if (daysAhead == 0) daysAhead = 7
                    }
                    cal.add(Calendar.DAY_OF_YEAR, daysAhead)
                    defaultHour = when {
                        lower.contains("evening") || lower.contains("night") -> 19
                        lower.contains("afternoon") -> 14
                        else -> 10
                    }
                    matchedDate = true
                    break
                }
            }
        }

        // If user explicitly entered just a clock time in dueLabel (e.g. "5:30 PM"), schedule for today or tomorrow
        if (!matchedDate && !strictFreeText && explicitClock != null) {
            cal.set(Calendar.HOUR_OF_DAY, explicitClock.first)
            cal.set(Calendar.MINUTE, explicitClock.second)
            if (cal.timeInMillis <= referenceMs + 60_000L) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
            return ParsedDueTime(cal.timeInMillis, formatFriendlyDue(cal.timeInMillis, referenceMs))
        }

        if (!matchedDate) return null

        val (hour, minute) = explicitClock ?: (defaultHour to defaultMin)
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)

        // If "today 6pm" is already in the past right now, nudge 1 hour ahead if within same day
        if (cal.timeInMillis <= referenceMs && isSameDay(cal.timeInMillis, referenceMs)) {
            val bumped = referenceMs + 3_600_000L
            return ParsedDueTime(bumped, formatFriendlyDue(bumped, referenceMs))
        }

        return ParsedDueTime(cal.timeInMillis, formatFriendlyDue(cal.timeInMillis, referenceMs))
    }

    /**
     * Rich temporal window extraction for `Ask Sunbo` queries (`today`, `yesterday`, `Monday`,
     * `last Friday`, `3 days ago`, `this morning`, `this month`, `last month`, `in November`, etc.).
     */
    fun parseTemporalQueryWindow(
        question: String,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<Long, Long>? = parseTemporalQueryWindowLabeled(question, nowMs)?.let { it.first to it.second }

    fun parseTemporalQueryWindowLabeled(
        question: String,
        nowMs: Long = System.currentTimeMillis()
    ): Triple<Long, Long, String>? {
        val q = question.lowercase(Locale.US)
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }

        fun startOfDay(c: Calendar): Long {
            val copy = c.clone() as Calendar
            copy.set(Calendar.HOUR_OF_DAY, 0)
            copy.set(Calendar.MINUTE, 0)
            copy.set(Calendar.SECOND, 0)
            copy.set(Calendar.MILLISECOND, 0)
            return copy.timeInMillis
        }

        fun endOfDay(c: Calendar): Long {
            val copy = c.clone() as Calendar
            copy.set(Calendar.HOUR_OF_DAY, 23)
            copy.set(Calendar.MINUTE, 59)
            copy.set(Calendar.SECOND, 59)
            copy.set(Calendar.MILLISECOND, 999)
            return copy.timeInMillis
        }

        fun startOfCalendarWeek(c: Calendar): Calendar {
            val copy = c.clone() as Calendar
            val offsetFromMonday = when (copy.get(Calendar.DAY_OF_WEEK)) {
                Calendar.MONDAY -> 0
                Calendar.TUESDAY -> 1
                Calendar.WEDNESDAY -> 2
                Calendar.THURSDAY -> 3
                Calendar.FRIDAY -> 4
                Calendar.SATURDAY -> 5
                Calendar.SUNDAY -> 6
                else -> 0
            }
            copy.add(Calendar.DAY_OF_YEAR, -offsetFromMonday)
            return copy
        }

        val hasFutureIntent = listOf(
            "due ", "due?", "deadline", "upcoming", "next ", "tomorrow", "schedule",
            "to do ", "supposed to do", "will ", "by ", "later this", "this weekend",
            "अगले ", "कल तक", "आने वाले"
        ).any { q.contains(it) } && !q.contains("did ") && !q.contains("was ") && !q.contains("were ")

        // 1. "N days/weeks/months ago" and "last/past N days"
        agoRelativeRegex.find(q)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: return@let
            val unit = m.groupValues[2]
            val target = cal.clone() as Calendar
            when {
                unit.startsWith("day") -> {
                    target.add(Calendar.DAY_OF_YEAR, -n)
                    return Triple(startOfDay(target), endOfDay(target), "$n Days Ago")
                }
                unit.startsWith("week") -> {
                    val wkMon = startOfCalendarWeek(target).apply { add(Calendar.DAY_OF_YEAR, -7 * n) }
                    val wkSun = (wkMon.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 6) }
                    return Triple(startOfDay(wkMon), endOfDay(wkSun), "$n Weeks Ago")
                }
                unit.startsWith("month") -> {
                    target.add(Calendar.MONTH, -n)
                    target.set(Calendar.DAY_OF_MONTH, 1)
                    val s = startOfDay(target)
                    target.set(Calendar.DAY_OF_MONTH, target.getActualMaximum(Calendar.DAY_OF_MONTH))
                    return Triple(s, endOfDay(target), "$n Months Ago")
                }
            }
        }

        Regex("""\b(?:last|past)\s+(\d{1,3})\s+(day|days|week|weeks)\b""", RegexOption.IGNORE_CASE).find(q)?.let { m ->
            val n = (m.groupValues[1].toIntOrNull() ?: 1).coerceAtLeast(1)
            val unit = m.groupValues[2].lowercase(Locale.US)
            val startCal = cal.clone() as Calendar
            val days = if (unit.startsWith("week")) n * 7 else n
            startCal.add(Calendar.DAY_OF_YEAR, -(days - 1))
            return Triple(startOfDay(startCal), endOfDay(cal), "Past $n ${if (unit.startsWith("week")) "Weeks" else "Days"}")
        }

        Regex("""\bnext\s+(\d{1,3})\s+(day|days|week|weeks)\b""", RegexOption.IGNORE_CASE).find(q)?.let { m ->
            val n = (m.groupValues[1].toIntOrNull() ?: 1).coerceAtLeast(1)
            val unit = m.groupValues[2].lowercase(Locale.US)
            val endCal = cal.clone() as Calendar
            val days = if (unit.startsWith("week")) n * 7 else n
            endCal.add(Calendar.DAY_OF_YEAR, days)
            return Triple(startOfDay(cal), endOfDay(endCal), "Next $n ${if (unit.startsWith("week")) "Weeks" else "Days"}")
        }

        // 2. Intra-day, Tomorrow, Today, Yesterday & Calendar Weeks / Months
        when {
            q.contains("this morning") || q.contains("आज सुबह") || q.contains("aaj subah") -> {
                val s = startOfDay(cal)
                return Triple(s, s + 13L * 3_600_000L, "This Morning")
            }
            q.contains("this afternoon") || q.contains("आज दोपहर") -> {
                val s = startOfDay(cal)
                return Triple(s + 12L * 3_600_000L, s + 18L * 3_600_000L, "This Afternoon")
            }
            q.contains("this evening") || q.contains("tonight") || q.contains("आज शाम") -> {
                val s = startOfDay(cal)
                return Triple(s + 17L * 3_600_000L, endOfDay(cal), "This Evening")
            }
            q.contains("day before yesterday") || q.contains("परसों") -> {
                val t = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -2) }
                return Triple(startOfDay(t), endOfDay(t), "Day Before Yesterday")
            }
            q.contains("yesterday") || q.contains("बीते कल") || (q.contains("कल") && !q.contains("tomorrow") && !hasFutureIntent) -> {
                val t = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
                return Triple(startOfDay(t), endOfDay(t), "Yesterday")
            }
            q.contains("tomorrow") || q.contains("आने वाले कल") -> {
                val t = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
                return Triple(startOfDay(t), endOfDay(t), "Tomorrow")
            }
            q.contains("today") || q.contains("आज") || q.contains("aaj ") -> {
                return Triple(startOfDay(cal), endOfDay(cal), "Today")
            }
            q.contains("this weekend") || q.contains("weekend") -> {
                val mon = startOfCalendarWeek(cal)
                val sat = (mon.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 5) }
                val sun = (mon.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 6) }
                return Triple(startOfDay(sat), endOfDay(sun), "This Weekend")
            }
            q.contains("this week") || q.contains("current week") || q.contains("इस हफ्ते") -> {
                val mon = startOfCalendarWeek(cal)
                val sun = (mon.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 6) }
                return Triple(startOfDay(mon), endOfDay(sun), "This Week")
            }
            q.contains("last week") || q.contains("previous week") || q.contains("पिछले हफ्ते") -> {
                val mon = startOfCalendarWeek(cal).apply { add(Calendar.DAY_OF_YEAR, -7) }
                val sun = (mon.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 6) }
                return Triple(startOfDay(mon), endOfDay(sun), "Last Week")
            }
            q.contains("next week") || q.contains("अगले हफ्ते") -> {
                val mon = startOfCalendarWeek(cal).apply { add(Calendar.DAY_OF_YEAR, 7) }
                val sun = (mon.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 6) }
                return Triple(startOfDay(mon), endOfDay(sun), "Next Week")
            }
            q.contains("this month") || q.contains("इस महीने") -> {
                val t = (cal.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
                val endT = (t.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH)) }
                return Triple(startOfDay(t), endOfDay(endT), "This Month")
            }
            q.contains("last month") || q.contains("पिछले महीने") -> {
                val t = (cal.clone() as Calendar).apply {
                    add(Calendar.MONTH, -1)
                    set(Calendar.DAY_OF_MONTH, 1)
                }
                val s = startOfDay(t)
                t.set(Calendar.DAY_OF_MONTH, t.getActualMaximum(Calendar.DAY_OF_MONTH))
                return Triple(s, endOfDay(t), "Last Month")
            }
        }

        // 3. Explicit ISO dates ("2026-12-14") & Month+Day ("Dec 14", "14th December")
        isoDateRegex.find(q)?.let { m ->
            val y = m.groupValues[1].toInt()
            val mo = m.groupValues[2].toInt() - 1
            val d = m.groupValues[3].toInt()
            val target = (cal.clone() as Calendar).apply { set(y, mo, d) }
            val fmt = SimpleDateFormat("MMM d, yyyy", Locale.US)
            return Triple(startOfDay(target), endOfDay(target), synchronized(fmt) { fmt.format(Date(target.timeInMillis)) })
        }

        monthDayRegex.find(q)?.let { m ->
            val mName = (m.groupValues[1].ifEmpty { m.groupValues[4] }).lowercase(Locale.US)
            val dayNum = (m.groupValues[2].ifEmpty { m.groupValues[3] }).toIntOrNull()
            val monthIdx = monthNameMap[mName]
            if (monthIdx != null && dayNum != null && dayNum in 1..31) {
                val target = (cal.clone() as Calendar).apply {
                    set(Calendar.MONTH, monthIdx)
                    set(Calendar.DAY_OF_MONTH, dayNum)
                }
                if (hasFutureIntent) {
                    if (endOfDay(target) < nowMs - 86_400_000L) target.add(Calendar.YEAR, 1)
                } else {
                    if (startOfDay(target) > nowMs + 2L * 86_400_000L) target.add(Calendar.YEAR, -1)
                }
                val fmt = SimpleDateFormat("MMM d, yyyy", Locale.US)
                return Triple(startOfDay(target), endOfDay(target), synchronized(fmt) { fmt.format(Date(target.timeInMillis)) })
            }
        }

        // 4. Weekday references ("on Friday", "last Mon", "due Fri", "next Tuesday")
        for ((dow, tokens, label) in weekdayAliases) {
            val hit = tokens.any { tok ->
                if (tok == "sun") {
                    Regex("""\b(?:on|last|this|next|due|by)\s+sun\b""", RegexOption.IGNORE_CASE).containsMatchIn(q)
                } else {
                    tok.length >= 3 && Regex("""\b${Regex.escape(tok)}(?:'s)?\b""", RegexOption.IGNORE_CASE).containsMatchIn(q)
                }
            }
            if (hit) {
                val curDow = cal.get(Calendar.DAY_OF_WEEK)
                val target = cal.clone() as Calendar
                val explicitNext = q.contains("next ")
                val explicitLast = q.contains("last ") || q.contains("previous ")
                if (!explicitLast && (hasFutureIntent || explicitNext)) {
                    var daysAhead = (dow - curDow + 7) % 7
                    if (daysAhead == 0 && explicitNext) daysAhead = 7
                    target.add(Calendar.DAY_OF_YEAR, daysAhead)
                } else {
                    var daysBack = (curDow - dow + 7) % 7
                    if (daysBack == 0 && explicitLast) daysBack = 7
                    target.add(Calendar.DAY_OF_YEAR, -daysBack)
                }
                return Triple(startOfDay(target), endOfDay(target), label)
            }
        }

        // 5. Explicit month name ("in November", "October meetings")
        for ((mKey, mConst) in monthNameMap) {
            if (mKey.length >= 4 && Regex("""\b${Regex.escape(mKey)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(q)) {
                val t = (cal.clone() as Calendar).apply {
                    if (mConst > get(Calendar.MONTH)) add(Calendar.YEAR, -1)
                    set(Calendar.MONTH, mConst)
                    set(Calendar.DAY_OF_MONTH, 1)
                }
                val s = startOfDay(t)
                t.set(Calendar.DAY_OF_MONTH, t.getActualMaximum(Calendar.DAY_OF_MONTH))
                return Triple(s, endOfDay(t), mKey.replaceFirstChar { it.uppercase() })
            }
        }

        return null
    }

    private fun extractClockHourMinute(lower: String): Pair<Int, Int>? {
        clock12Regex.find(lower)?.let { m ->
            var hour = m.groupValues[1].toIntOrNull() ?: return@let
            val min = m.groupValues[2].toIntOrNull() ?: 0
            val ampm = m.groupValues[3].lowercase(Locale.US)
            if (ampm.startsWith("p") && hour < 12) hour += 12
            if (ampm.startsWith("a") && hour == 12) hour = 0
            return hour to min
        }
        clock24Regex.find(lower)?.let { m ->
            val hour = m.groupValues[1].toIntOrNull() ?: return@let
            val min = m.groupValues[2].toIntOrNull() ?: 0
            return hour to min
        }
        hindiBajeRegex.find(lower)?.let { m ->
            var hour = m.groupValues[1].toIntOrNull() ?: return@let
            val isPm = lower.contains("शाम") || lower.contains("shaam") ||
                lower.contains("रात") || lower.contains("raat") ||
                lower.contains("दोपहर") || (hour in 1..6)
            if (isPm && hour < 12) hour += 12
            return hour to 0
        }
        return null
    }

    private fun isSameDay(aMs: Long, bMs: Long): Boolean {
        val ca = Calendar.getInstance().apply { timeInMillis = aMs }
        val cb = Calendar.getInstance().apply { timeInMillis = bMs }
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) &&
            ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
    }

    fun formatFriendlyDue(targetMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        val dateFmt = SimpleDateFormat("EEE, d MMM", Locale.US)
        val tomorrow = Calendar.getInstance().apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis

        return when {
            isSameDay(targetMs, nowMs) -> "Today ${timeFmt.format(Date(targetMs))}"
            isSameDay(targetMs, tomorrow) -> "Tomorrow ${timeFmt.format(Date(targetMs))}"
            else -> "${dateFmt.format(Date(targetMs))} ${timeFmt.format(Date(targetMs))}"
        }
    }
}
