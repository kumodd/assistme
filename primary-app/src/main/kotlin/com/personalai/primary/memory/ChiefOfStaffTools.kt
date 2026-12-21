package com.personalai.primary.memory

import com.personalai.primary.ai.contracts.AskPromptContext
import com.personalai.primary.ai.contracts.LlmToolDefinition
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CommitmentStatus
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.SpeakerMeetingDao
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.data.db.TranscriptChunkDao
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.executive.ClassifiedExecutiveQuery
import com.personalai.primary.executive.ExecutiveHybridRetriever
import com.personalai.primary.speaker.MeetingIntelligenceCoordinator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Provides runtime Clock/Calendar/Vault awareness and native LiteRT-LM OpenAPI tools
 * so Ask Sunbo can query calendar timelines, inspect complete meeting/note outlines,
 * create/complete tasks, save notes, and cascade speaker renames directly offline.
 */
@Singleton
class ChiefOfStaffTools @Inject constructor(
    private val memoryDao: MemoryDao,
    private val transcriptDao: TranscriptDao,
    private val transcriptChunkDao: TranscriptChunkDao,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val speakerMeetingDao: SpeakerMeetingDao,
    private val hybridRetriever: dagger.Lazy<ExecutiveHybridRetriever>,
    private val memoryCoordinator: dagger.Lazy<MemoryCoordinator>,
    private val meetingIntelligence: dagger.Lazy<MeetingIntelligenceCoordinator>
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun buildClockBanner(nowMs: Long = System.currentTimeMillis()): String {
        val tz = TimeZone.getDefault()
        val fullFmt = SimpleDateFormat("EEEE, yyyy-MM-dd HH:mm", Locale.US)
        val shortDateFmt = SimpleDateFormat("EEE MMM d", Locale.US)
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }

        val yesterday = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        val tomorrow = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }

        val offsetFromMonday = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> 0
            Calendar.TUESDAY -> 1
            Calendar.WEDNESDAY -> 2
            Calendar.THURSDAY -> 3
            Calendar.FRIDAY -> 4
            Calendar.SATURDAY -> 5
            Calendar.SUNDAY -> 6
            else -> 0
        }
        val thisMon = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -offsetFromMonday) }
        val thisSun = (thisMon.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 6) }
        val lastMon = (thisMon.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -7) }
        val lastSun = (thisMon.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        val nextMon = (thisMon.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 7) }
        val nextSun = (nextMon.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 6) }

        return buildString {
            append("[CLOCK & CALENDAR]\n")
            append("Now: ${fullFmt.format(Date(nowMs))} (${tz.id})\n")
            append("Yesterday: ${shortDateFmt.format(Date(yesterday.timeInMillis))} | Tomorrow: ${shortDateFmt.format(Date(tomorrow.timeInMillis))}\n")
            append("This Week (Mon–Sun): ${shortDateFmt.format(Date(thisMon.timeInMillis))} – ${shortDateFmt.format(Date(thisSun.timeInMillis))}\n")
            append("Last Week (Mon–Sun): ${shortDateFmt.format(Date(lastMon.timeInMillis))} – ${shortDateFmt.format(Date(lastSun.timeInMillis))}\n")
            append("Next Week (Mon–Sun): ${shortDateFmt.format(Date(nextMon.timeInMillis))} – ${shortDateFmt.format(Date(nextSun.timeInMillis))}")
        }
    }

    suspend fun buildPromptContext(
        nowMs: Long,
        sessionId: String?,
        classified: ClassifiedExecutiveQuery,
        customInstructions: String = "",
        includeVaultDirectory: Boolean = true
    ): AskPromptContext {
        val clockBanner = buildClockBanner(nowMs)
        val scopedId = sessionId?.takeIf { it.isNotBlank() }

        val recentSessions = runCatching { executiveDao.getRecentConversations(40) }.getOrDefault(emptyList())
        val openTaskCount = runCatching { memoryDao.getOpenTasks().size }.getOrDefault(0)
        val timeFmt = SimpleDateFormat("EEE MMM d HH:mm", Locale.US)

        val activeScopeBanner = if (scopedId != null) {
            val sess = recentSessions.firstOrNull { it.sessionId == scopedId }
                ?: runCatching { executiveDao.getConversationSession(scopedId) }.getOrNull()
            val turns = runCatching { speakerMeetingDao.getTurnsForSession(scopedId) }.getOrDefault(emptyList())
            val speakers = turns.mapNotNull { it.matchedDisplayName?.takeIf { n -> n.isNotBlank() } ?: it.clusterSpeakerId.takeIf { c -> c.isNotBlank() } }
                .distinct()
            val chunksCount = runCatching { transcriptChunkDao.getBySession(scopedId).size }.getOrDefault(0)
            val clipsCount = runCatching { transcriptDao.getBySession(scopedId).size }.getOrDefault(0)
            buildString {
                append("[ACTIVE SCOPE: SINGLE SESSION]\n")
                append("session_id: $scopedId | Mode: ${sess?.captureMode?.displayName ?: "Session"}")
                sess?.title?.takeIf { it.isNotBlank() }?.let { append(" | Title: \"$it\"") }
                sess?.userContext?.takeIf { it.isNotBlank() }?.let { append(" | Context/Agenda: \"$it\"") }
                append("\n")
                if (speakers.isNotEmpty()) append("Speakers: ${speakers.joinToString(", ")} | ")
                else sess?.participantsCsv?.takeIf { it.isNotBlank() }?.let { append("Participants: $it | ") }
                append("Timeline: $clipsCount clips, $chunksCount sections")
                sess?.createdAtMs?.let { append(" | Started: ${timeFmt.format(Date(it))}") }
            }
        } else {
            val modeFilterLabel = when {
                classified.includeManualNotesOnly -> "Filter: Manual Notes"
                classified.targetCaptureModes.isNotEmpty() -> "Filter: ${classified.targetCaptureModes.joinToString(", ") { it.displayName }}"
                else -> "All Modes (Meetings, Voice Journals, Quick Captures, Ambient, Manual Notes)"
            }
            val temporalNote = classified.temporalWindow?.let { " | Time Window: ${it.label}" }.orEmpty()
            "[ACTIVE SCOPE: GLOBAL VAULT]\n$modeFilterLabel$temporalNote"
        }

        val vaultCatalogBanner = if (scopedId == null && includeVaultDirectory) {
            val byMode = recentSessions.groupingBy { it.captureMode }.eachCount()
            val topSessions = recentSessions.take(6).joinToString("\n") { s ->
                val title = s.title.ifBlank { s.userContext.ifBlank { s.captureMode.displayName } }
                val ts = timeFmt.format(Date(s.startTimestampMs.takeIf { it > 0L } ?: s.createdAtMs))
                val sp = s.participantsCsv.takeIf { it.isNotBlank() }?.let { " | Speakers: $it" }.orEmpty()
                "- id=${s.sessionId} [${s.captureMode.displayName}] $ts \"$title\"$sp"
            }
            buildString {
                append("[VAULT DIRECTORY]\n")
                append("Recent Sessions=${recentSessions.size} (Meetings=${byMode[CaptureMode.MEETING] ?: 0}, Journals=${byMode[CaptureMode.VOICE_JOURNAL] ?: 0}, Quick=${byMode[CaptureMode.QUICK_CAPTURE] ?: 0}, Ambient=${byMode[CaptureMode.AMBIENT] ?: 0}) | Open Tasks=$openTaskCount\n")
                if (topSessions.isNotEmpty()) {
                    append(topSessions)
                }
            }
        } else {
            ""
        }

        return AskPromptContext(
            clockBanner = clockBanner,
            activeScopeBanner = activeScopeBanner,
            vaultCatalogBanner = vaultCatalogBanner,
            customInstructions = customInstructions.trim().take(1_200)
        )
    }

    fun looksLikeToolAction(question: String): Boolean {
        val q = question.lowercase(Locale.US)
        val actionPhrases = listOf(
            "remind me", "create task", "add task", "add a task", "make a task",
            "mark ", "complete task", "check off", "save note", "save a note", "add note",
            "rename speaker", "was speaking", "speaker 1", "speaker 2", "speaker 3",
            "list sessions", "list all sessions", "list all my sessions",
            "list meetings", "list all meetings", "list all my meetings", "list my meetings",
            "what meetings", "how many meetings", "how many sessions", "how many recordings",
            "what day is today", "what day is it", "what day, date", "what is today's date",
            "what's today's date", "what date is it", "what date is today", "what time is it",
            "date and time"
        )
        return actionPhrases.any { q.contains(it) }
    }

    fun isCasualGreetingOrStatus(question: String): Boolean {
        val q = question.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9\\s']"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (q.isEmpty()) return false
        val exactSet = setOf(
            "hi", "hii", "hiii", "hello", "hey", "hey sunbo", "hi sunbo", "hello sunbo",
            "good morning", "good afternoon", "good evening", "gm", "yo", "namaste",
            "thanks", "thank you", "thank u", "thx", "ok", "okay", "cool", "great",
            "nice", "got it", "how are you", "who are you", "what can you do",
            "help", "status", "vault status", "are you there", "are you ready", "test", "ping"
        )
        if (q in exactSet) return true
        return q.length <= 28 && (
            q.startsWith("hi ") || q.startsWith("hey ") || q.startsWith("hello ") ||
                q.startsWith("good morning") || q.startsWith("good afternoon") || q.startsWith("good evening")
            ) && !q.contains("meeting") && !q.contains("task") && !q.contains("summary") &&
            !q.contains("summarize") && !q.contains("decision") && !q.contains("note")
    }

    fun isPureOpenTasksQuery(question: String): Boolean {
        val q = question.lowercase(Locale.US).trim()
        val phrases = listOf(
            "what tasks do i have", "list my tasks", "list all my tasks", "list tasks",
            "my open tasks", "show my tasks", "show tasks", "open tasks",
            "what am i supposed to do", "my to-do list", "my todo list", "what's on my to-do",
            "what is on my to-do", "any pending tasks", "pending tasks"
        )
        return phrases.any { q.contains(it) }
    }

    fun isDeterministicFastPathCandidate(question: String): Boolean {
        return isCasualGreetingOrStatus(question) ||
            isPureOpenTasksQuery(question) ||
            looksLikeToolAction(question)
    }

    suspend fun tryDeterministicMetaReply(
        question: String,
        nowMs: Long,
        sessionId: String?
    ): String? {
        val q = question.lowercase(Locale.US).trim()
        val fullClockFmt = SimpleDateFormat("EEEE, MMMM d, yyyy 'at' h:mm a z", Locale.US)
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val weekOfYear = cal.get(Calendar.WEEK_OF_YEAR)

        if (isCasualGreetingOrStatus(question)) {
            val sessions = runCatching { executiveDao.getRecentConversations(30) }.getOrDefault(emptyList())
            val openTasks = runCatching { memoryDao.getOpenTasks() }.getOrDefault(emptyList())
            return when {
                q.contains("thank") || q.contains("thx") ->
                    "You're welcome! Ask anytime about your meetings, transcripts, decisions, or open tasks."
                q == "ok" || q == "okay" || q == "cool" || q == "great" || q == "nice" || q == "got it" ->
                    "Ready whenever you are — I have ${sessions.size} session(s) and ${openTasks.size} open task(s) indexed locally."
                q.contains("what can you do") || q == "help" -> buildString {
                    appendLine("I'm **Sunbo**, your offline Chief of Staff running on Sovereign Vault.")
                    appendLine()
                    appendLine("Currently indexed: **${sessions.size}** session(s) · **${openTasks.size}** open task(s).")
                    appendLine()
                    appendLine("Quick things you can ask:")
                    appendLine("- \"Summarize my latest meeting\"")
                    appendLine("- \"What tasks do I have?\"")
                    appendLine("- \"List my meetings this week\"")
                    appendLine("- \"What day, date, and time is it?\"")
                    appendLine("- \"Add task: Follow up with Rahul tomorrow\"")
                }.trim()
                q.contains("status") || q == "ping" || q == "test" ->
                    "**Vault Online & Ready** — ${fullClockFmt.format(Date(nowMs))}. Indexed **${sessions.size}** session(s) and **${openTasks.size}** open task(s). Zero cloud calls."
                else ->
                    "Hi! I'm **Sunbo**, ready offline on your Sovereign Vault with **${sessions.size}** session(s) and **${openTasks.size}** open task(s). Ask for a meeting summary, open tasks, decisions, or a quick note."
            }
        }

        if (listOf("what day is today", "what day is it", "what day, date", "what's today's date", "what is today's date", "what's the date", "what is the date", "what date is today", "what date is it", "what time is it", "date and time", "which day of the week").any { q.contains(it) }) {
            return "Today is **${fullClockFmt.format(Date(nowMs))}** (Week $weekOfYear)."
        }

        if (sessionId.isNullOrBlank() && isPureOpenTasksQuery(question)) {
            val openTasks = runCatching { memoryDao.getOpenTasks() }.getOrDefault(emptyList())
            if (openTasks.isEmpty()) {
                return "You have **0 open tasks** in your Vault right now."
            }
            return buildString {
                appendLine("You have **${openTasks.size}** open task(s):")
                appendLine()
                openTasks.take(12).forEach { t ->
                    val pri = if (t.priority >= 2) " **[High]**" else ""
                    val due = t.dueLabel?.takeIf { it.isNotBlank() }?.let { " • Due: $it" }.orEmpty()
                    appendLine("- ${t.title}$pri$due")
                }
                if (openTasks.size > 12) {
                    appendLine()
                    appendLine("_Showing first 12 of ${openTasks.size} open tasks._")
                }
            }.trim()
        }

        if (sessionId.isNullOrBlank() && listOf("how many meetings", "how many sessions", "how many recordings", "list my meetings", "list all my meetings", "list all meetings", "list meetings", "list my sessions", "list all my sessions", "list all sessions", "list sessions", "what meetings did i").any { q.contains(it) }) {
            val win = DueTimeParser.parseTemporalQueryWindowLabeled(question, nowMs)
            val allSessions = runCatching { executiveDao.getRecentConversations(150) }.getOrDefault(emptyList())
            val wantMeetingsOnly = q.contains("meeting") &&
                !q.contains("journal") && !q.contains("note") && !q.contains("quick capture") && !q.contains("session")
            val filtered = allSessions.filter { s ->
                (!wantMeetingsOnly || s.captureMode == CaptureMode.MEETING) &&
                    (win == null || (s.updatedAtMs in win.first..win.second) || (s.createdAtMs in win.first..win.second))
            }
            val scopeLabel = win?.third ?: "Recorded"
            if (filtered.isEmpty()) {
                return "No ${if (wantMeetingsOnly) "meetings" else "sessions"} found for **$scopeLabel** (checked today: ${fullClockFmt.format(Date(nowMs))})."
            }
            val fmt = SimpleDateFormat("EEE, MMM d h:mm a", Locale.US)
            return buildString {
                appendLine("Found **${filtered.size}** ${if (wantMeetingsOnly) "meeting(s)" else "session(s)"} for **$scopeLabel**:")
                appendLine()
                filtered.take(12).forEach { s ->
                    val title = s.title.ifBlank { s.userContext.ifBlank { s.captureMode.displayName } }
                    val ts = fmt.format(Date(s.startTimestampMs.takeIf { it > 0L } ?: s.createdAtMs))
                    val sp = s.participantsCsv.takeIf { it.isNotBlank() }?.let { " • Speakers: $it" }.orEmpty()
                    appendLine("- **[$ts · ${s.captureMode.displayName}]** $title$sp")
                }
            }.trim()
        }

        return null
    }

    /**
     * Returns only the 1–2 OpenAPI tools relevant to [question] instead of all 8 schemas,
     * cutting ~1,200–1,600 prefill tokens during CPU/GPU inference.
     */
    fun buildToolsForQuery(
        question: String,
        nowMs: Long,
        activeSessionId: String?,
        readOnly: Boolean = false,
        onVaultMutated: (String) -> Unit
    ): List<LlmToolDefinition> {
        val q = question.lowercase(Locale.US)
        val wanted = LinkedHashSet<String>()
        if (listOf("remind", "create task", "add task", "add a task", "make a task").any { q.contains(it) }) {
            wanted += "create_task_or_reminder"
        }
        if (listOf("complete task", "mark ", "check off").any { q.contains(it) }) {
            wanted += "list_tasks"
            wanted += "update_task_status"
        }
        if (listOf("save note", "save a note", "add note").any { q.contains(it) }) {
            wanted += "add_note"
        }
        if (listOf("rename speaker", "was speaking", "speaker 1", "speaker 2", "speaker 3").any { q.contains(it) }) {
            wanted += "rename_speaker"
        }
        if (wanted.isEmpty() && listOf("task", "todo", "to-do", "pending").any { q.contains(it) }) {
            wanted += "list_tasks"
        }
        if (wanted.isEmpty() && listOf("meeting", "session", "overview", "outline", "week", "yesterday", "today", "recordings").any { q.contains(it) }) {
            wanted += "list_sessions"
            wanted += "get_session_overview"
        }
        if (wanted.isEmpty()) {
            wanted += "search_vault"
            wanted += "list_sessions"
        }
        val cappedWanted = wanted.take(2).toSet()
        val nameRegex = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"")
        return buildTools(
            nowMs = nowMs,
            activeSessionId = activeSessionId,
            readOnly = readOnly,
            onVaultMutated = onVaultMutated
        ).filter { def ->
            val toolName = nameRegex.find(def.openApiSchemaJson)?.groupValues?.getOrNull(1)
            toolName != null && toolName in cappedWanted
        }
    }

    fun buildTools(
        nowMs: Long,
        activeSessionId: String?,
        readOnly: Boolean = false,
        onVaultMutated: (String) -> Unit
    ): List<LlmToolDefinition> {
        val dateFmt = SimpleDateFormat("EEE yyyy-MM-dd HH:mm", Locale.US)

        val listSessionsTool = LlmToolDefinition(
            openApiSchemaJson = """
                {
                  "name": "list_sessions",
                  "description": "List recorded meetings, voice journals, quick captures, ambient sessions, or notes with dates, titles, contexts, and participants. Use this for calendar questions like what meetings happened this week or on Tuesday.",
                  "parameters": {
                    "type": "object",
                    "properties": {
                      "date_filter": { "type": "string", "description": "Natural date/range such as 'today', 'yesterday', 'this week', 'last week', 'Monday', or '2026-12-14'." },
                      "capture_mode": { "type": "string", "description": "Optional filter: MEETING, VOICE_JOURNAL, QUICK_CAPTURE, AMBIENT, or ALL." },
                      "limit": { "type": "integer", "description": "Max sessions to return (default 10, max 20)." }
                    },
                    "required": []
                  }
                }
            """.trimIndent(),
            execute = { rawArgs ->
                val obj = parseArgs(rawArgs)
                val dateFilter = obj.str("date_filter")
                val modeStr = obj.str("capture_mode")?.uppercase(Locale.US)
                val limit = (obj.int("limit") ?: 10).coerceIn(1, 20)
                val window = dateFilter?.takeIf { it.isNotBlank() }?.let {
                    DueTimeParser.parseTemporalQueryWindowLabeled(it, nowMs)
                }
                val wantedMode = modeStr?.takeIf { it != "ALL" }?.let {
                    runCatching { CaptureMode.valueOf(it) }.getOrNull()
                }
                val sessions = runCatching { executiveDao.getRecentConversations(150) }.getOrDefault(emptyList())
                    .filter { s ->
                        (wantedMode == null || s.captureMode == wantedMode) &&
                            (window == null || s.updatedAtMs in window.first..window.second || s.createdAtMs in window.first..window.second)
                    }
                    .take(limit)

                val arr = buildJsonArray {
                    for (s in sessions) {
                        val trCount = transcriptDao.getBySession(s.sessionId).size
                        add(
                            buildJsonObject {
                                put("session_id", s.sessionId)
                                put("mode", s.captureMode.displayName)
                                put("title", s.title.ifBlank { s.userContext.ifBlank { s.captureMode.displayName } })
                                if (s.userContext.isNotBlank()) put("user_context", s.userContext.take(160))
                                if (s.participantsCsv.isNotBlank()) put("speakers", s.participantsCsv)
                                put("started_at", dateFmt.format(Date(s.startTimestampMs.takeIf { it > 0L } ?: s.createdAtMs)))
                                put("clip_count", trCount)
                            }
                        )
                    }
                }
                buildJsonObject {
                    put("count", sessions.size)
                    window?.third?.let { put("window", it) }
                    put("sessions", arr)
                }.toString().take(1_800)
            }
        )

        val getSessionOverviewTool = LlmToolDefinition(
            openApiSchemaJson = """
                {
                  "name": "get_session_overview",
                  "description": "Retrieve the complete end-to-end outline of a meeting or note session, including user context, all chronological 5-10 minute chunk summaries, key decisions, and open commitments.",
                  "parameters": {
                    "type": "object",
                    "properties": {
                      "session_id": { "type": "string", "description": "Target sessionId. Omit to inspect the currently focused session or latest meeting." }
                    },
                    "required": []
                  }
                }
            """.trimIndent(),
            execute = { rawArgs ->
                val obj = parseArgs(rawArgs)
                val requestedId = obj.str("session_id")?.takeIf { it.isNotBlank() } ?: activeSessionId
                val sess = if (requestedId != null) {
                    executiveDao.getConversationSession(requestedId)
                } else {
                    executiveDao.getRecentConversations(30).firstOrNull { it.captureMode == CaptureMode.MEETING }
                        ?: executiveDao.getRecentConversations(5).firstOrNull()
                }
                if (sess == null) {
                    "{\"error\":\"Session not found\"}"
                } else {
                    val chunks = transcriptChunkDao.getBySession(sess.sessionId)
                    val summary = memoryDao.getSummariesForSession(sess.sessionId).firstOrNull()
                    val decisions = executiveDao.getDecisionsBySession(sess.sessionId)
                    val commitments = executiveDao.getAllCommitments(200).filter { it.sessionId == sess.sessionId }
                    val turns = speakerMeetingDao.getTurnsForSession(sess.sessionId)
                    val speakers = turns.mapNotNull { it.matchedDisplayName ?: it.clusterSpeakerId.takeIf { c -> c.isNotBlank() } }.distinct()

                    buildJsonObject {
                        put("session_id", sess.sessionId)
                        put("mode", sess.captureMode.displayName)
                        put("title", sess.title.ifBlank { sess.userContext.ifBlank { sess.captureMode.displayName } })
                        if (sess.userContext.isNotBlank()) put("user_context", sess.userContext)
                        if (speakers.isNotEmpty()) put("speakers", speakers.joinToString(", "))
                        put("started_at", dateFmt.format(Date(sess.startTimestampMs.takeIf { it > 0L } ?: sess.createdAtMs)))
                        summary?.let { put("tldr", it.tldr.ifBlank { it.markdownBody.take(360) }) }
                        put("sections", buildJsonArray {
                            chunks.take(10).forEachIndexed { idx, ch ->
                                add(buildJsonObject {
                                    put("part", "${idx + 1}/${chunks.size}")
                                    put("time", dateFmt.format(Date(ch.startTimeMs)))
                                    put("content", (ch.rollingSummary ?: ch.mergedText).take(260))
                                })
                            }
                        })
                        put("decisions", buildJsonArray {
                            decisions.take(8).forEach { d -> add(JsonPrimitive("${d.title} (${d.status.name})")) }
                        })
                        put("commitments", buildJsonArray {
                            commitments.take(8).forEach { c ->
                                add(JsonPrimitive("${c.ownerName}: ${c.actionText}${c.dueLabel?.let { " [Due $it]" }.orEmpty()}"))
                            }
                        })
                    }.toString().take(1_850)
                }
            }
        )

        val searchVaultTool = LlmToolDefinition(
            openApiSchemaJson = """
                {
                  "name": "search_vault",
                  "description": "Search transcripts, notes, commitments, decisions, financials, and memories with optional date window or capture mode.",
                  "parameters": {
                    "type": "object",
                    "properties": {
                      "query": { "type": "string", "description": "Search keywords, person/company name, or topic (include time phrase like 'last week' or 'Tuesday' if relevant)." },
                      "session_id": { "type": "string", "description": "Optional sessionId to scope the search." }
                    },
                    "required": ["query"]
                  }
                }
            """.trimIndent(),
            execute = { rawArgs ->
                val obj = parseArgs(rawArgs)
                val q = obj.str("query").orEmpty().trim()
                val sid = obj.str("session_id")?.takeIf { it.isNotBlank() } ?: activeSessionId
                if (q.isBlank()) {
                    "{\"error\":\"Query required\"}"
                } else {
                    val res = hybridRetriever.get().retrieve(question = q, nowMs = nowMs, maxSources = 6, sessionId = sid)
                    buildJsonObject {
                        put("count", res.sources.size)
                        put("hits", buildJsonArray {
                            res.sources.forEach { s ->
                                add(buildJsonObject {
                                    put("mode", s.sourceCaptureMode ?: s.recordType ?: "Note")
                                    s.sourceLabel?.let { put("source", it) }
                                    put("time", s.formattedTime)
                                    s.speakerLabel?.let { put("speaker", it) }
                                    put("text", s.text.take(260))
                                })
                            }
                        })
                    }.toString().take(1_800)
                }
            }
        )

        val listTasksTool = LlmToolDefinition(
            openApiSchemaJson = """
                {
                  "name": "list_tasks",
                  "description": "List open, overdue, or completed tasks and commitments with owner and due dates.",
                  "parameters": {
                    "type": "object",
                    "properties": {
                      "status": { "type": "string", "description": "OPEN, DONE, OVERDUE, or ALL (default OPEN)." },
                      "limit": { "type": "integer", "description": "Max items (default 12)." }
                    },
                    "required": []
                  }
                }
            """.trimIndent(),
            execute = { rawArgs ->
                val obj = parseArgs(rawArgs)
                val statusFilter = obj.str("status")?.uppercase(Locale.US) ?: "OPEN"
                val limit = (obj.int("limit") ?: 12).coerceIn(1, 20)
                val tasks = memoryDao.getAllTasksList().filter { t ->
                    when (statusFilter) {
                        "OPEN" -> t.status == TaskReminderStatus.OPEN
                        "DONE" -> t.status == TaskReminderStatus.DONE
                        "OVERDUE" -> t.status == TaskReminderStatus.OPEN && t.dueAtMs != null && t.dueAtMs < nowMs
                        else -> true
                    }
                }.take(limit)
                val commitments = executiveDao.getAllCommitments(120).filter { c ->
                    when (statusFilter) {
                        "OPEN" -> c.status == CommitmentStatus.PENDING || c.status == CommitmentStatus.OVERDUE
                        "OVERDUE" -> c.status == CommitmentStatus.OVERDUE || (c.status == CommitmentStatus.PENDING && c.dueAtMs != null && c.dueAtMs < nowMs)
                        "DONE" -> c.status == CommitmentStatus.COMPLETED
                        else -> true
                    }
                }.take(limit)

                buildJsonObject {
                    put("tasks", buildJsonArray {
                        tasks.forEach { t ->
                            add(buildJsonObject {
                                put("task_id", t.taskId)
                                put("title", t.title)
                                put("status", t.status.name)
                                t.dueLabel?.let { put("due", it) }
                                    ?: t.dueAtMs?.let { put("due", DueTimeParser.formatFriendlyDue(it, nowMs)) }
                            })
                        }
                    })
                    put("commitments", buildJsonArray {
                        commitments.forEach { c ->
                            add(buildJsonObject {
                                put("owner", c.ownerName)
                                put("action", c.actionText)
                                put("status", c.status.name)
                                c.dueLabel?.let { put("due", it) }
                            })
                        }
                    })
                }.toString().take(1_800)
            }
        )

        val createTaskTool = LlmToolDefinition(
            openApiSchemaJson = """
                {
                  "name": "create_task_or_reminder",
                  "description": "Create a real task and schedule a local notification reminder in Sunbo.",
                  "parameters": {
                    "type": "object",
                    "properties": {
                      "title": { "type": "string", "description": "Short verb-first action title." },
                      "due_label": { "type": "string", "description": "Natural due date/time such as 'Tomorrow 5 PM', 'Friday 10 AM', or '2026-12-18 14:00'." },
                      "notes": { "type": "string", "description": "Optional context or details." },
                      "priority": { "type": "integer", "description": "0=Low, 1=Normal, 2=High." }
                    },
                    "required": ["title"]
                  }
                }
            """.trimIndent(),
            execute = { rawArgs ->
                val obj = parseArgs(rawArgs)
                val title = obj.str("title").orEmpty().trim()
                val due = obj.str("due_label")
                val notes = obj.str("notes").orEmpty()
                val priority = obj.int("priority") ?: 1
                if (title.isBlank()) {
                    "{\"error\":\"Title cannot be blank\"}"
                } else {
                    val created = memoryCoordinator.get().createManualTask(
                        title = title,
                        notes = notes,
                        dueLabel = due,
                        priority = priority
                    ).getOrElse {
                        return@LlmToolDefinition "{\"error\":\"${it.message ?: "Failed creating task"}\"}"
                    }
                    onVaultMutated("tool_create_task")
                    buildJsonObject {
                        put("status", "created")
                        put("task_id", created.taskId)
                        put("title", created.title)
                        created.dueLabel?.let { put("due", it) }
                    }.toString()
                }
            }
        )

        val updateTaskStatusTool = LlmToolDefinition(
            openApiSchemaJson = """
                {
                  "name": "update_task_status",
                  "description": "Mark a task DONE or reopen it as OPEN by task_id or matching title text.",
                  "parameters": {
                    "type": "object",
                    "properties": {
                      "task_id_or_title": { "type": "string", "description": "Exact taskId or keyword substring from the task title." },
                      "status": { "type": "string", "description": "DONE or OPEN (default DONE)." }
                    },
                    "required": ["task_id_or_title"]
                  }
                }
            """.trimIndent(),
            execute = { rawArgs ->
                val obj = parseArgs(rawArgs)
                val query = obj.str("task_id_or_title").orEmpty().trim()
                val newStatus = if (obj.str("status").equals("OPEN", ignoreCase = true)) {
                    TaskReminderStatus.OPEN
                } else {
                    TaskReminderStatus.DONE
                }
                val all = memoryDao.getAllTasksList()
                val match = all.firstOrNull { it.taskId == query }
                    ?: all.firstOrNull { it.title.equals(query, ignoreCase = true) }
                    ?: all.firstOrNull { it.title.contains(query, ignoreCase = true) }
                if (match == null) {
                    "{\"error\":\"No matching task found for '$query'\"}"
                } else {
                    memoryCoordinator.get().updateTaskStatus(match.taskId, newStatus)
                    onVaultMutated("tool_update_task")
                    buildJsonObject {
                        put("status", "updated")
                        put("task_id", match.taskId)
                        put("title", match.title)
                        put("new_status", newStatus.name)
                    }.toString()
                }
            }
        )

        val addNoteTool = LlmToolDefinition(
            openApiSchemaJson = """
                {
                  "name": "add_note",
                  "description": "Save a new manual note or decision into the encrypted local Vault and extract structured intelligence.",
                  "parameters": {
                    "type": "object",
                    "properties": {
                      "title": { "type": "string", "description": "Short headline for the note." },
                      "content": { "type": "string", "description": "Full note content." },
                      "category": { "type": "string", "description": "FACT, IDEA, DECISION, MEETING_NOTE, or TASK." }
                    },
                    "required": ["content"]
                  }
                }
            """.trimIndent(),
            execute = { rawArgs ->
                val obj = parseArgs(rawArgs)
                val content = obj.str("content").orEmpty().trim()
                val title = obj.str("title").orEmpty().trim()
                val category = obj.str("category")?.uppercase(Locale.US)?.let {
                    runCatching { MemoryCategory.valueOf(it) }.getOrNull()
                } ?: MemoryCategory.FACT
                if (content.isBlank()) {
                    "{\"error\":\"Note content cannot be blank\"}"
                } else {
                    val saved = memoryCoordinator.get().captureManualMemory(
                        title = title,
                        content = content,
                        category = category,
                        pin = false,
                        createTask = category == MemoryCategory.TASK
                    ).getOrElse {
                        return@LlmToolDefinition "{\"error\":\"${it.message ?: "Failed saving note"}\"}"
                    }
                    onVaultMutated("tool_add_note")
                    buildJsonObject {
                        put("status", "saved")
                        put("memory_id", saved.memoryId)
                        put("title", saved.title)
                        put("category", saved.category.name)
                    }.toString()
                }
            }
        )

        val renameSpeakerTool = LlmToolDefinition(
            openApiSchemaJson = """
                {
                  "name": "rename_speaker",
                  "description": "Rename a diarized speaker (e.g. 'Speaker 2' -> 'Rahul') across transcript turns, summaries, commitments, and decisions in a session.",
                  "parameters": {
                    "type": "object",
                    "properties": {
                      "session_id": { "type": "string", "description": "Target sessionId (omit to use the currently focused session)." },
                      "old_label": { "type": "string", "description": "Existing label like 'Speaker 1' or 'Speaker 2'." },
                      "new_name": { "type": "string", "description": "Real speaker name." }
                    },
                    "required": ["old_label", "new_name"]
                  }
                }
            """.trimIndent(),
            execute = { rawArgs ->
                val obj = parseArgs(rawArgs)
                val sid = obj.str("session_id")?.takeIf { it.isNotBlank() }
                    ?: activeSessionId
                    ?: executiveDao.getRecentConversations(10).firstOrNull { it.captureMode == CaptureMode.MEETING }?.sessionId
                val oldLabel = obj.str("old_label").orEmpty().trim()
                val newName = obj.str("new_name").orEmpty().trim()
                if (sid == null || oldLabel.isBlank() || newName.isBlank()) {
                    "{\"error\":\"session_id, old_label, and new_name are required\"}"
                } else {
                    val res = meetingIntelligence.get().renameSpeakerInSession(
                        sessionId = sid,
                        oldLabel = oldLabel,
                        newDisplayName = newName,
                        note = "Renamed via Ask Sunbo tool"
                    )
                    if (res.isFailure) {
                        "{\"error\":\"${res.exceptionOrNull()?.message ?: "Rename failed"}\"}"
                    } else {
                        onVaultMutated("tool_rename_speaker")
                        buildJsonObject {
                            put("status", "renamed")
                            put("session_id", sid)
                            put("old_label", oldLabel)
                            put("new_name", newName)
                        }.toString()
                    }
                }
            }
        )

        val readTools = listOf(
            listSessionsTool,
            getSessionOverviewTool,
            searchVaultTool,
            listTasksTool
        )
        return if (readOnly) {
            readTools
        } else {
            readTools + listOf(
                createTaskTool,
                updateTaskStatusTool,
                addNoteTool,
                renameSpeakerTool
            )
        }
    }

    private fun parseArgs(raw: String): JsonObject =
        runCatching { json.parseToJsonElement(raw).jsonObject }.getOrElse { JsonObject(emptyMap()) }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
}
