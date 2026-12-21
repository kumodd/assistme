package com.personalai.primary.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddTask
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.personalai.primary.ai.models.LocalModelStatus
import com.personalai.primary.ai.models.ModelCategory as AiModelCategory
import com.personalai.primary.ai.runtime.RuntimeResidencySnapshot
import com.personalai.primary.data.db.CertaintyLevel
import com.personalai.primary.data.db.EntityNodeType
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryItemEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.TaskReminderEntity
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.data.prefs.PrimaryAppSettings
import com.personalai.primary.memory.AskAiAnswer
import com.personalai.primary.memory.DueTimeParser
import com.personalai.primary.memory.LlmProviderType
import com.personalai.primary.ui.MemoryVaultFilter
import com.personalai.primary.ui.PrimaryUiState
import com.personalai.primary.ui.theme.SecondMindColors
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val summaryArrayJson = Json { ignoreUnknownKeys = true }

private fun decodeJsonStringList(raw: String): List<String> {
    if (raw.isBlank() || raw == "[]") return emptyList()
    return runCatching { summaryArrayJson.decodeFromString<List<String>>(raw) }
        .getOrDefault(emptyList())
        .map { it.trim() }
        .filter { it.isNotEmpty() }
}

private fun copyTextToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(label, text)
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = android.os.PersistableBundle().apply {
            putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    cm.setPrimaryClip(clip)
}

private fun sharePlainText(context: Context, subject: String, body: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, body)
    }
    runCatching { context.startActivity(Intent.createChooser(send, subject)) }
}

private fun temporalBucketLabel(timestampMs: Long, nowMs: Long): String {
    val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
    val startToday = (calNow.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val startYesterday = startToday - 86_400_000L
    val startWeek = startToday - 6L * 86_400_000L
    return when {
        timestampMs >= startToday -> "Today"
        timestampMs >= startYesterday -> "Yesterday"
        timestampMs >= startWeek -> "Earlier This Week"
        else -> SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(Date(timestampMs))
    }
}

@Composable
fun LocalAiRuntimeStatusCard(
    snapshot: RuntimeResidencySnapshot,
    localModels: List<LocalModelStatus> = emptyList(),
    appSettings: PrimaryAppSettings = PrimaryAppSettings(),
    notice: String? = null,
    isRemoteProxy: Boolean = false,
    compact: Boolean = false,
    onRefresh: () -> Unit,
    onOpenModelManager: (() -> Unit)? = null,
    onOpenBenchmark: (() -> Unit)? = null,
    onReleaseTransient: (() -> Unit)? = null
) {
    val hasAnyLlmInstalled = isRemoteProxy || localModels.any { it.spec.category == AiModelCategory.LLM && it.isPresent }
    val hasAnyAsrInstalled = isRemoteProxy || localModels.any { it.spec.category == AiModelCategory.ASR && it.isPresent }
    val isReady = snapshot.llmResident || snapshot.asrResident || (hasAnyLlmInstalled && hasAnyAsrInstalled)
    val thermalColor = when {
        snapshot.thermalStatus <= 1 -> SecondMindColors.EmeraldPrivacy
        snapshot.thermalStatus == 2 -> SecondMindColors.AmberHighlight
        else -> SecondMindColors.CoralAlert
    }
    val displayModelLabel = snapshot.activeLlmModelId ?: appSettings.preferredLlmModelId
    val displayAsrLabel = snapshot.activeAsrBackend?.displayName ?: appSettings.asrBackendId.displayName
    val displayEmbLabel = snapshot.activeEmbeddingModelId ?: appSettings.embeddingBackendId.displayName

    MindSurfaceCard(
        containerColor = if (isReady) SecondMindColors.EmeraldContainer else SecondMindColors.CardSurface,
        borderColor = if (isReady) SecondMindColors.EmeraldPrivacy.copy(alpha = 0.3f) else SecondMindColors.HairlineBorder
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StarEyebrowBadge(
                label = if (isRemoteProxy) "Paired Sovereign Vault AI" else "100% Standalone In-Process AI"
            )
            StatusPill(
                label = snapshot.activeProfile.label.substringBefore(" •"),
                dotColor = thermalColor,
                containerColor = SecondMindColors.CardSurface
            )
        }
        Text(
            "Local AI Runtime ($displayModelLabel)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = SecondMindColors.PrimaryInk
        )
        Text(
            buildString {
                append("ASR: $displayAsrLabel")
                append(if (snapshot.asrResident) " (Resident)" else if (hasAnyAsrInstalled) " (Ready)" else " (Missing)")
                append(" · LLM: ")
                append(if (snapshot.llmResident) "Resident" else if (hasAnyLlmInstalled) "On-Demand" else "Missing")
                append(" · Emb: $displayEmbLabel")
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (isReady) SecondMindColors.EmeraldPrivacy else SecondMindColors.SecondaryInk,
            fontWeight = FontWeight.Medium
        )
        if (!isRemoteProxy) {
            val ramStr = "%.1f GB".format(snapshot.detectedRamGb)
            val battStr = if (snapshot.batteryPct >= 0) "${snapshot.batteryPct}%${if (snapshot.isCharging) " ⚡" else ""}" else "--"
            Text(
                "PSS RAM: ${snapshot.totalPssMb} / ${snapshot.activeProfile.hardPssLimitMb} MB • RAM: $ramStr • Thermal: ${snapshot.thermalLabel} • Battery: $battStr",
                style = MaterialTheme.typography.labelSmall,
                color = SecondMindColors.SecondaryInk
            )
        }
        Text(snapshot.statusLabel, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
        snapshot.lastTrimReason?.takeIf { it.isNotBlank() }?.let { reason ->
            Text("Last trim: $reason", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
        }
        if (!isRemoteProxy && (!hasAnyLlmInstalled || !hasAnyAsrInstalled)) {
            Text(
                "Sideload .litertlm, Whisper/Sherpa ASR, and embedding models into files/models/{asr,llm,embeddings}/ via adb push or Model Manager.",
                style = MaterialTheme.typography.bodySmall,
                color = SecondMindColors.SecondaryInk
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SoftPillButton(
                text = "Refresh",
                icon = Icons.Default.Refresh,
                compact = true,
                containerColor = SecondMindColors.CardSurface,
                onClick = onRefresh
            )
            if (onOpenModelManager != null) {
                SoftPillButton(
                    text = "Model Manager",
                    compact = true,
                    containerColor = SecondMindColors.PrimaryInk,
                    contentColor = Color.White,
                    onClick = onOpenModelManager
                )
            }
            if (!compact && onOpenBenchmark != null) {
                SoftPillButton(
                    text = "Benchmark",
                    compact = true,
                    containerColor = SecondMindColors.BlueSoftContainer,
                    contentColor = SecondMindColors.PrimaryInk,
                    onClick = onOpenBenchmark
                )
            }
        }
        if (!compact && onReleaseTransient != null && (snapshot.llmResident || snapshot.embeddingResident)) {
            TextButton(onClick = onReleaseTransient) {
                Text("Release LLM & Embedding RAM", color = SecondMindColors.CoralAlert)
            }
        }
        notice?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = SecondMindColors.CoralAlert)
        }
    }
}

@Composable
fun AskAiTab(
    uiState: PrimaryUiState,
    listState: LazyListState = rememberLazyListState(),
    onAskQuestion: (String) -> Unit,
    onStopAskAi: () -> Unit,
    onRefreshRuntime: () -> Unit = {},
    onOpenModelManager: (() -> Unit)? = null,
    onInspectSourceTranscript: (String) -> Unit,
    onInspectMemoryInVault: (String) -> Unit = {},
    onStartNewAskSession: () -> Unit = {},
    onSaveAnswerToVault: (title: String, content: String) -> Unit = { _, _ -> },
    onCreateTaskFromAnswer: (title: String, notes: String) -> Unit = { _, _ -> },
    onDeleteAskHistoryItem: (String) -> Unit = {},
    onClearAskHistory: () -> Unit = {},
    prefillQuestion: String? = null,
    onConsumePrefillQuestion: () -> Unit = {},
    onOpenMeetingDetail: ((String) -> Unit)? = null
) {
    var questionText by rememberSaveable { mutableStateOf("") }
    var historySearchQuery by rememberSaveable { mutableStateOf("") }
    var selectedPromptCategory by rememberSaveable { mutableStateOf("Execution") }
    var expandedHistoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmClearHistory by remember { mutableStateOf(false) }
    var feedbackToast by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val formatter = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }
    val focusManager = LocalFocusManager.current

    LaunchedEffect(prefillQuestion) {
        val pre = prefillQuestion?.trim().orEmpty()
        if (pre.isNotEmpty()) {
            onConsumePrefillQuestion()
            if (!uiState.memoryStatus.isAnswering) {
                onAskQuestion(pre)
            } else {
                questionText = pre
            }
        }
    }

    val voiceAskLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                if (!uiState.memoryStatus.isAnswering) {
                    onAskQuestion(spoken)
                } else {
                    questionText = spoken
                }
            }
        }
    }

    val categorizedPrompts = remember {
        linkedMapOf(
            "Execution" to listOf(
                "What am I supposed to do today?",
                "Which commitments are pending?",
                "Which commitments or tasks are overdue?",
                "Who is waiting for my response?"
            ),
            "Memory" to listOf(
                "What happened in my previous meeting?",
                "Who did I talk to this week?",
                "What valuation was mentioned?",
                "Summarize my decisions from this week"
            ),
            "Investment" to listOf(
                "Which investment opportunities are pending?",
                "Which companies have discussed fundraising?",
                "Which deals require due diligence?",
                "What risks were discussed?"
            ),
            "Strategic" to listOf(
                "What decisions have I postponed?",
                "What problems keep recurring?",
                "What important issues need attention?",
                "Which projects have unresolved blockers?"
            )
        )
    }

    val submitQuestion = {
        val trimmed = questionText.trim()
        if (trimmed.isNotEmpty() && !uiState.memoryStatus.isAnswering) {
            onAskQuestion(trimmed)
            questionText = ""
            focusManager.clearFocus()
        }
    }

    val hasActiveThread = uiState.latestAskAiAnswer != null || uiState.askSessionTurns.isNotEmpty()
    val isFreshState = !hasActiveThread &&
        uiState.askAiHistory.isEmpty() &&
        uiState.streamingAskText.isBlank()

    val memoryById = remember(uiState.memories, uiState.archivedMemories) {
        (uiState.memories + uiState.archivedMemories).associateBy { it.memoryId }
    }

    val filteredHistory = remember(uiState.askAiHistory, historySearchQuery) {
        val q = historySearchQuery.trim().lowercase()
        if (q.isEmpty()) uiState.askAiHistory
        else uiState.askAiHistory.filter {
            it.question.lowercase().contains(q) || it.answer.lowercase().contains(q)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!hasActiveThread && uiState.streamingAskText.isBlank()) {
                item {
                    val hasLlmReady = uiState.isRemoteProxyMode ||
                        uiState.residencySnapshot.llmResident ||
                        uiState.localModels.any { it.spec.category == AiModelCategory.LLM && it.isPresent }
                    val activeLlmLabel = uiState.residencySnapshot.activeLlmModelId ?: uiState.appSettings.preferredLlmModelId
                    val activeModelCaption = when {
                        uiState.appSettings.llmProviderType == LlmProviderType.LOCAL_HEURISTIC_OFFLINE ->
                            "Offline Rule Engine • ${uiState.memories.size} memories • ${uiState.insights.openTasksCount} open tasks"
                        hasLlmReady ->
                            "LiteRT-LM ($activeLlmLabel) • ${uiState.memories.size} memories • ${uiState.insights.openTasksCount} open tasks"
                        else -> "100% offline • ${uiState.memories.size} memories indexed"
                    }
                    GalleryHeroHeader(
                        icon = Icons.Default.AutoAwesome,
                        title = "Ask Sunbo",
                        subtitle = "Instant executive recall across your talks, decisions, and tasks",
                        accentColor = SecondMindColors.HeroCoral,
                        metaCaption = activeModelCaption
                    )
                }
            } else {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(
                            label = if (uiState.askSessionTurns.size > 1) {
                                "Active Thread • ${uiState.askSessionTurns.size} turns"
                            } else {
                                "Active Thread • Follow-ups enabled"
                            },
                            dotColor = SecondMindColors.EmeraldPrivacy,
                            containerColor = SecondMindColors.EmeraldContainer
                        )
                        SoftPillButton(
                            text = "New Chat",
                            icon = Icons.Default.Refresh,
                            compact = true,
                            containerColor = SecondMindColors.CardSurface,
                            onClick = onStartNewAskSession
                        )
                    }
                }
            }

            feedbackToast?.let { msg ->
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = SecondMindColors.EmeraldContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(msg, style = MaterialTheme.typography.labelMedium, color = SecondMindColors.PrimaryInk)
                            TextButton(onClick = { feedbackToast = null }) { Text("OK") }
                        }
                    }
                }
            }

            val hasLlmInstalledOrLoaded = uiState.residencySnapshot.llmResident ||
                uiState.localModels.any { it.spec.category == AiModelCategory.LLM && it.isPresent }
            if (uiState.appSettings.llmProviderType == LlmProviderType.LOCAL_LITERT_LM &&
                !uiState.isRemoteProxyMode &&
                !hasLlmInstalledOrLoaded
            ) {
                item {
                    LocalAiRuntimeStatusCard(
                        snapshot = uiState.residencySnapshot,
                        localModels = uiState.localModels,
                        appSettings = uiState.appSettings,
                        notice = uiState.localAiNotice,
                        isRemoteProxy = false,
                        compact = true,
                        onRefresh = onRefreshRuntime,
                        onOpenModelManager = onOpenModelManager
                    )
                }
            }

            // Prior turns in the active multi-turn conversation thread
            val priorThreadTurns = if (uiState.askSessionTurns.size > 1) {
                uiState.askSessionTurns.dropLast(1)
            } else {
                emptyList()
            }
            items(priorThreadTurns, key = { "turn-${it.queryId}" }) { turn ->
                MindSurfaceCard(
                    containerColor = SecondMindColors.CardElevated,
                    borderColor = SecondMindColors.HairlineBorder
                ) {
                    Text(
                        text = turn.question,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = SecondMindColors.PrimaryInk
                    )
                    SelectionContainer {
                        MarkdownText(
                            text = turn.answer,
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                    }
                }
            }

            if (uiState.memoryStatus.isAnswering) {
                item {
                    MindSurfaceCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = SecondMindColors.HeroCoral,
                                trackColor = SecondMindColors.HeroCoralSoft
                            )
                            SoftPillButton(
                                text = "Stop",
                                compact = true,
                                containerColor = SecondMindColors.HeroCoralSoft,
                                contentColor = SecondMindColors.HeroCoral,
                                onClick = onStopAskAi
                            )
                        }
                    }
                }
            }

            if (uiState.streamingAskText.isNotBlank()) {
                item {
                    MindSurfaceCard(
                        containerColor = SecondMindColors.CardSurface,
                        borderColor = SecondMindColors.VioletAi.copy(alpha = 0.35f)
                    ) {
                        StatusPill(
                            label = "Synthesizing grounded answer…",
                            dotColor = SecondMindColors.VioletAi,
                            containerColor = SecondMindColors.VioletContainer
                        )
                        MarkdownText(
                            text = uiState.streamingAskText,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            uiState.latestAskAiAnswer?.let { latest ->
                item {
                    AskAnswerExecutiveCard(
                        latest = latest,
                        spokenTranscriptIds = uiState.spokenTranscriptIds,
                        onInspectSourceTranscript = onInspectSourceTranscript,
                        onInspectMemoryInVault = onInspectMemoryInVault,
                        onOpenMeetingDetail = onOpenMeetingDetail,
                        onFollowUpClick = { followUp ->
                            if (!uiState.memoryStatus.isAnswering) onAskQuestion(followUp)
                        },
                        onCopy = {
                            copyTextToClipboard(context, "Sunbo Answer", "${latest.question}\n\n${latest.answer}")
                            feedbackToast = "Copied answer to clipboard."
                        },
                        onShare = {
                            sharePlainText(context, latest.question, "${latest.question}\n\n${latest.answer}")
                        },
                        onSaveToVault = {
                            onSaveAnswerToVault(latest.question.take(60), latest.answer)
                            feedbackToast = "Pinned insight to 2nd Mind Vault."
                        },
                        onCreateTask = {
                            onCreateTaskFromAnswer(latest.question.take(64), latest.answer.take(280))
                            feedbackToast = "Created open task from answer."
                        }
                    )
                }
            }

            if (!hasActiveThread && uiState.streamingAskText.isBlank()) {
                item {
                    val promptChipColors = galleryFilterChipColors(onWhiteCard = true, useCoralSelection = true)
                    val activePrompts = categorizedPrompts[selectedPromptCategory] ?: categorizedPrompts.values.first()
                    MindSurfaceCard {
                        Text(
                            "Executive Assistant Prompts",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = SecondMindColors.PrimaryInk
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            categorizedPrompts.keys.forEach { category ->
                                FilterChip(
                                    selected = selectedPromptCategory == category,
                                    onClick = { selectedPromptCategory = category },
                                    colors = promptChipColors,
                                    border = null,
                                    shape = RoundedCornerShape(50),
                                    label = { Text(category) }
                                )
                            }
                        }
                        activePrompts.forEach { prompt ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable(enabled = !uiState.memoryStatus.isAnswering) {
                                        onAskQuestion(prompt)
                                        focusManager.clearFocus()
                                    },
                                shape = RoundedCornerShape(14.dp),
                                color = SecondMindColors.CardElevated
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        prompt,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = SecondMindColors.PrimaryInk,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        Icons.AutoMirrored.Filled.Send,
                                        contentDescription = null,
                                        tint = SecondMindColors.HeroCoral,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (isFreshState) {
                item {
                    MindSurfaceCard {
                        StarEyebrowBadge(label = "Strictly grounded • Zero cloud")
                        Text(
                            "Every answer cites your real conversations & tasks",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = SecondMindColors.PrimaryInk
                        )
                        Text(
                            "Ask follow-up questions naturally, verify any inline [S#] citation in one tap, or turn insights directly into Vault notes and scheduled tasks.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                    }
                }
            }

            if (uiState.askAiHistory.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GallerySectionLabel("Ask History (${uiState.askAiHistory.size})")
                        TextButton(onClick = { confirmClearHistory = true }) {
                            Text("Clear All", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                        }
                    }
                    if (uiState.askAiHistory.size >= 3) {
                        OutlinedTextField(
                            value = historySearchQuery,
                            onValueChange = { historySearchQuery = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            shape = RoundedCornerShape(50),
                            colors = galleryTextFieldColors(),
                            placeholder = { Text("Search past questions & answers…", maxLines = 1) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = {
                                if (historySearchQuery.isNotEmpty()) {
                                    IconButton(onClick = { historySearchQuery = "" }) {
                                        Icon(Icons.Default.Close, contentDescription = "Clear")
                                    }
                                }
                            },
                            singleLine = true
                        )
                    }
                }
                items(filteredHistory, key = { it.queryId }) { item ->
                    val isExpanded = expandedHistoryId == item.queryId
                    val citedMemIds = remember(item.citedMemoryIdsJson) { decodeJsonStringList(item.citedMemoryIdsJson) }
                    val citedTrIds = remember(item.citedTranscriptIdsJson) { decodeJsonStringList(item.citedTranscriptIdsJson) }
                    MindSurfaceCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expandedHistoryId = if (isExpanded) null else item.queryId },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    formatter.format(Date(item.createdAtMs)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SecondMindColors.MutedText
                                )
                                Text(
                                    item.question,
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = SecondMindColors.PrimaryInk
                                )
                            }
                            Icon(
                                imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = SecondMindColors.MutedText
                            )
                        }
                        if (isExpanded) {
                            SelectionContainer {
                                MarkdownText(
                                    text = item.answer,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SecondMindColors.SecondaryInk
                                )
                            }
                            if (citedMemIds.isNotEmpty() || citedTrIds.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    citedMemIds.take(4).forEach { mid ->
                                        val label = memoryById[mid]?.title?.take(26) ?: "Vault Memory"
                                        SoftPillButton(
                                            text = label,
                                            compact = true,
                                            containerColor = SecondMindColors.BlueSoftContainer,
                                            contentColor = SecondMindColors.CyanAccent,
                                            onClick = { onInspectMemoryInVault(mid) }
                                        )
                                    }
                                    citedTrIds.filter { it in uiState.spokenTranscriptIds }.take(4).forEachIndexed { idx, tid ->
                                        SoftPillButton(
                                            text = "Audio Clip ${idx + 1}",
                                            compact = true,
                                            containerColor = SecondMindColors.CardElevated,
                                            contentColor = SecondMindColors.PrimaryInk,
                                            onClick = { onInspectSourceTranscript(tid) }
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                SoftPillButton(
                                    text = "Ask Follow-Up",
                                    compact = true,
                                    onClick = {
                                        questionText = "Regarding \"${item.question.take(42)}\": "
                                    }
                                )
                                SoftPillButton(
                                    text = "Copy",
                                    icon = Icons.Default.ContentCopy,
                                    compact = true,
                                    onClick = {
                                        copyTextToClipboard(context, "Sunbo Q&A", "${item.question}\n\n${item.answer}")
                                        feedbackToast = "Copied Q&A."
                                    }
                                )
                                SoftPillButton(
                                    text = "Delete",
                                    icon = Icons.Default.DeleteOutline,
                                    compact = true,
                                    containerColor = SecondMindColors.HeroCoralSoft,
                                    contentColor = SecondMindColors.CoralAlert,
                                    onClick = { onDeleteAskHistoryItem(item.queryId) }
                                )
                            }
                        } else {
                            Text(
                                text = item.answer.replace("\n", " "),
                                style = MaterialTheme.typography.bodySmall,
                                color = SecondMindColors.SecondaryInk,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Thumb-friendly bottom composer with voice dictation + send/stop
        Surface(color = SecondMindColors.TopBarSurface) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(thickness = 0.75.dp, color = SecondMindColors.HairlineBorder)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask Sunbo anything…")
                            }
                            runCatching { voiceAskLauncher.launch(intent) }
                        },
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(SecondMindColors.CardElevated)
                    ) {
                        Icon(
                            Icons.Default.Mic,
                            contentDescription = "Voice Ask",
                            tint = SecondMindColors.HeroCoral,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    OutlinedTextField(
                        value = questionText,
                        onValueChange = { questionText = it },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp),
                        colors = galleryTextFieldColors(containerColor = SecondMindColors.CardElevated),
                        placeholder = {
                            Text(
                                if (hasActiveThread) "Ask a follow-up question…" else "Ask your 2nd Mind anything…",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        maxLines = 3,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submitQuestion() })
                    )
                    val canSend = questionText.isNotBlank() && !uiState.memoryStatus.isAnswering
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(if (canSend) SecondMindColors.HeroCoral else SecondMindColors.CardElevated),
                        contentAlignment = Alignment.Center
                    ) {
                        IconButton(
                            onClick = submitQuestion,
                            enabled = canSend
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send question",
                                tint = if (canSend) Color.White else SecondMindColors.MutedText
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Clear all Ask history?") },
            text = { Text("This permanently deletes past Q&A entries from your Vault while keeping all transcripts, memories, and tasks intact.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearHistory = false
                    onClearAskHistory()
                }) { Text("Clear History", color = SecondMindColors.CoralAlert) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearHistory = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun AskAnswerExecutiveCard(
    latest: AskAiAnswer,
    spokenTranscriptIds: Set<String>,
    onInspectSourceTranscript: (String) -> Unit,
    onInspectMemoryInVault: (String) -> Unit,
    onOpenMeetingDetail: ((String) -> Unit)? = null,
    onFollowUpClick: (String) -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onSaveToVault: () -> Unit,
    onCreateTask: () -> Unit
) {
    MindSurfaceCard(
        containerColor = SecondMindColors.CardSurface,
        borderColor = SecondMindColors.CyanAccent.copy(alpha = 0.3f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusPill(
                label = latest.detectedIntentLabel?.let { "Grounded • $it" } ?: "Grounded Answer",
                dotColor = SecondMindColors.EmeraldPrivacy,
                containerColor = SecondMindColors.EmeraldContainer
            )
            if (latest.citedSources.isNotEmpty()) {
                Text(
                    "${latest.citedSources.size} cited source(s)",
                    style = MaterialTheme.typography.labelSmall,
                    color = SecondMindColors.MutedText
                )
            }
        }
        if (latest.retrievalChannelsUsed.isNotEmpty()) {
            Text(
                text = "Hybrid route: ${latest.retrievalChannelsUsed.joinToString(" + ")}",
                style = MaterialTheme.typography.labelSmall,
                color = SecondMindColors.MutedText
            )
        }
        Text(
            text = latest.question,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = SecondMindColors.PrimaryInk
        )
        SelectionContainer {
            MarkdownText(
                text = latest.answer,
                style = MaterialTheme.typography.bodyMedium,
                color = SecondMindColors.SecondaryInk
            )
        }

        // 1-Tap Executive Action Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SoftPillButton(
                text = "Copy",
                icon = Icons.Default.ContentCopy,
                compact = true,
                onClick = onCopy
            )
            SoftPillButton(
                text = "Share",
                icon = Icons.Default.Share,
                compact = true,
                onClick = onShare
            )
            SoftPillButton(
                text = "Save to Vault",
                icon = Icons.Default.BookmarkAdd,
                compact = true,
                onClick = onSaveToVault
            )
            SoftPillButton(
                text = "+ Task",
                icon = Icons.Default.AddTask,
                compact = true,
                onClick = onCreateTask
            )
        }

        if (latest.citedSources.isNotEmpty()) {
            HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)
            Text(
                "Verified Evidence",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = SecondMindColors.MutedText
            )
            latest.citedSources.forEach { src ->
                val isSpokenClip = src.transcriptId in spokenTranscriptIds
                val canOpenVaultMem = !isSpokenClip && !src.memoryId.isNullOrBlank()
                val validSessionId = src.sessionId?.takeIf { it.isNotBlank() && it != "manual_notes" }
                val canOpenMeeting = validSessionId != null && onOpenMeetingDetail != null
                val canOpen = isSpokenClip || canOpenVaultMem || canOpenMeeting
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(enabled = canOpen) {
                            when {
                                isSpokenClip -> onInspectSourceTranscript(src.transcriptId)
                                canOpenVaultMem -> src.memoryId.let(onInspectMemoryInVault)
                                canOpenMeeting -> validSessionId.let { sid -> onOpenMeetingDetail.invoke(sid) }
                            }
                        },
                    shape = RoundedCornerShape(14.dp),
                    color = SecondMindColors.CardElevated
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = SecondMindColors.CyanAccent
                        ) {
                            Text(
                                text = src.citationTag,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val typeLabel = src.recordType?.takeIf { it.isNotBlank() } ?: when {
                                isSpokenClip -> "Audio Transcript"
                                canOpenVaultMem -> src.category?.name?.let(::formatHumanEnum) ?: "Vault Note"
                                else -> src.category?.name?.let(::formatHumanEnum) ?: "Executive Record"
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = typeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (canOpen) SecondMindColors.CyanAccent else SecondMindColors.PrimaryInk
                                )
                                src.verificationLabel?.takeIf { it.isNotBlank() }?.let { badge ->
                                    val isCaution = badge.contains("Tentative", ignoreCase = true) ||
                                        badge.contains("Overdue", ignoreCase = true) ||
                                        badge.contains("Unverified", ignoreCase = true) ||
                                        badge.contains("High", ignoreCase = true) ||
                                        badge.contains("Critical", ignoreCase = true)
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = if (isCaution) SecondMindColors.HeroCoralSoft else SecondMindColors.EmeraldContainer
                                    ) {
                                        Text(
                                            text = badge,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isCaution) SecondMindColors.HeroCoral else SecondMindColors.EmeraldPrivacy,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                            val provenanceLine = buildList {
                                src.sourceLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
                                add(src.formattedTime)
                                src.speakerLabel?.takeIf { it.isNotBlank() }?.let { add("Speaker: $it") }
                                src.relativeTimestampLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
                            }.joinToString(" • ")
                            Text(
                                text = provenanceLine,
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.MutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = src.text,
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.SecondaryInk,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (canOpenMeeting && (isSpokenClip || canOpenVaultMem)) {
                                Text(
                                    text = "Open session details →",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = SecondMindColors.CyanAccent,
                                    modifier = Modifier.clickable { onOpenMeetingDetail.invoke(validSessionId) }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (latest.followUpSuggestions.isNotEmpty()) {
            Text(
                "Suggested Follow-Ups",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = SecondMindColors.MutedText
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                latest.followUpSuggestions.forEach { suggestion ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onFollowUpClick(suggestion) },
                        shape = RoundedCornerShape(12.dp),
                        color = SecondMindColors.BlueSoftContainer.copy(alpha = 0.65f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = suggestion,
                                style = MaterialTheme.typography.labelMedium,
                                color = SecondMindColors.PrimaryInk,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = null,
                                tint = SecondMindColors.CyanAccent,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MemoryHubTab(
    uiState: PrimaryUiState,
    selectedSubTab: Int,
    onSelectSubTab: (Int) -> Unit,
    vaultListState: LazyListState = rememberLazyListState(),
    onMemorySearchChange: (String) -> Unit,
    onMemoryCategoryChange: (MemoryCategory?) -> Unit,
    onMemoryVaultFilterChange: (MemoryVaultFilter) -> Unit,
    onEntityFilterChange: (String?) -> Unit,
    onExtractPending: () -> Unit,
    onRetryFailedExtraction: () -> Unit,
    onTogglePinMemory: (String, Boolean) -> Unit,
    onEditMemory: (String, String, String, MemoryCategory) -> Unit,
    onArchiveMemory: (String) -> Unit,
    onRestoreMemory: (String) -> Unit,
    onDeleteMemoryPermanently: (String) -> Unit,
    onPromoteMemoryToTask: (MemoryItemEntity) -> Unit,
    onCaptureManualMemory: (String, String, MemoryCategory, Boolean, Boolean) -> Unit,
    onGenerateSummary: (SummaryType) -> Unit,
    onGenerateProductivityBrief: () -> Unit,
    onUpdateTaskStatus: (String, TaskReminderStatus) -> Unit,
    onUpdateTaskPriority: (String, Int) -> Unit,
    onCreateManualTask: (String, String, String?, Int) -> Unit,
    onEditTask: (TaskReminderEntity, String, String, String?, Int) -> Unit,
    onShowUndoSnackbar: (String, () -> Unit) -> Unit,
    onInspectSourceTranscript: (String) -> Unit,
    onOpenAudioStorage: () -> Unit,
    onDeleteSummary: (String) -> Unit = {},
    onAskAboutContext: (String) -> Unit = {},
    highlightedMemoryId: String? = null,
    onClearHighlightedMemory: () -> Unit = {}
) {
    var showCaptureDialog by remember { mutableStateOf(false) }
    var editingMemory by remember { mutableStateOf<MemoryItemEntity?>(null) }
    val subTabChipColors = galleryFilterChipColors(onWhiteCard = false, useCoralSelection = true)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedSubTab == 0,
                onClick = { onSelectSubTab(0) },
                colors = subTabChipColors,
                border = null,
                shape = RoundedCornerShape(50),
                label = { Text("Vault (${uiState.memories.size})") }
            )
            FilterChip(
                selected = selectedSubTab == 1,
                onClick = { onSelectSubTab(1) },
                colors = subTabChipColors,
                border = null,
                shape = RoundedCornerShape(50),
                label = { Text("Insights") }
            )
            FilterChip(
                selected = selectedSubTab == 2,
                onClick = { onSelectSubTab(2) },
                colors = subTabChipColors,
                border = null,
                shape = RoundedCornerShape(50),
                label = { Text("Digests (${uiState.summaries.size})") }
            )
            FilterChip(
                selected = selectedSubTab == 3,
                onClick = { onSelectSubTab(3) },
                colors = subTabChipColors,
                border = null,
                shape = RoundedCornerShape(50),
                label = { Text("Tasks (${uiState.insights.openTasksCount})") }
            )
        }

        uiState.memoryStatus.lastError?.let { err ->
            Text(err, color = SecondMindColors.CoralAlert, style = MaterialTheme.typography.bodySmall)
        }

        when (selectedSubTab) {
            0 -> MemoryVaultSubTab(
                uiState = uiState,
                listState = vaultListState,
                onSearchChange = onMemorySearchChange,
                onCategoryChange = onMemoryCategoryChange,
                onVaultFilterChange = onMemoryVaultFilterChange,
                onEntityFilterChange = onEntityFilterChange,
                onExtractPending = onExtractPending,
                onRetryFailedExtraction = onRetryFailedExtraction,
                onTogglePin = onTogglePinMemory,
                onEditClick = { editingMemory = it },
                onArchiveMemory = { memId ->
                    onArchiveMemory(memId)
                    onShowUndoSnackbar("Memory archived") { onRestoreMemory(memId) }
                },
                onRestoreMemory = onRestoreMemory,
                onDeletePermanently = onDeleteMemoryPermanently,
                onPromoteToTask = onPromoteMemoryToTask,
                onInspectSourceTranscript = onInspectSourceTranscript,
                onOpenCaptureDialog = { showCaptureDialog = true },
                onAskAboutContext = onAskAboutContext,
                highlightedMemoryId = highlightedMemoryId,
                onClearHighlightedMemory = onClearHighlightedMemory
            )
            1 -> InsightsSubTab(
                uiState = uiState,
                onGenerateBrief = onGenerateProductivityBrief,
                onSelectCategoryJump = { cat ->
                    onMemoryVaultFilterChange(MemoryVaultFilter.ACTIVE)
                    onMemoryCategoryChange(cat)
                    onSelectSubTab(0)
                },
                onSelectEntityJump = { entityName ->
                    onMemoryVaultFilterChange(MemoryVaultFilter.ACTIVE)
                    onEntityFilterChange(entityName)
                    onSelectSubTab(0)
                },
                onOpenTasksJump = { onSelectSubTab(3) },
                onOpenAudioStorage = onOpenAudioStorage
            )
            2 -> SummariesSubTab(
                uiState = uiState,
                onGenerateSummary = onGenerateSummary,
                onDeleteSummary = onDeleteSummary,
                onCreateTaskFromDigest = { taskText ->
                    onCreateManualTask(taskText.take(96), "From Sunbo Digest", null, 1)
                    onShowUndoSnackbar("Added to Open Tasks") {}
                },
                onPinDecisionToVault = { decisionText ->
                    onCaptureManualMemory(
                        decisionText.take(60),
                        decisionText,
                        MemoryCategory.DECISION,
                        true,
                        false
                    )
                    onShowUndoSnackbar("Pinned decision to Vault") {}
                }
            )
            3 -> TasksAndRemindersSubTab(
                uiState = uiState,
                onUpdateTaskStatus = onUpdateTaskStatus,
                onUpdateTaskPriority = onUpdateTaskPriority,
                onCreateManualTask = onCreateManualTask,
                onEditTask = onEditTask,
                onShowUndoSnackbar = onShowUndoSnackbar,
                onInspectSourceTranscript = onInspectSourceTranscript
            )
        }
    }

    if (showCaptureDialog) {
        QuickCaptureThoughtDialog(
            onDismiss = { showCaptureDialog = false },
            onSave = { title, content, cat, pin, createTask ->
                showCaptureDialog = false
                onCaptureManualMemory(title, content, cat, pin, createTask)
            }
        )
    }

    editingMemory?.let { mem ->
        EditMemoryDialog(
            memory = mem,
            onDismiss = { editingMemory = null },
            onSave = { title, content, cat ->
                editingMemory = null
                onEditMemory(mem.memoryId, title, content, cat)
            }
        )
    }
}

@Composable
private fun MemoryVaultSubTab(
    uiState: PrimaryUiState,
    listState: LazyListState,
    onSearchChange: (String) -> Unit,
    onCategoryChange: (MemoryCategory?) -> Unit,
    onVaultFilterChange: (MemoryVaultFilter) -> Unit,
    onEntityFilterChange: (String?) -> Unit,
    onExtractPending: () -> Unit,
    onRetryFailedExtraction: () -> Unit,
    onTogglePin: (String, Boolean) -> Unit,
    onEditClick: (MemoryItemEntity) -> Unit,
    onArchiveMemory: (String) -> Unit,
    onRestoreMemory: (String) -> Unit,
    onDeletePermanently: (String) -> Unit,
    onPromoteToTask: (MemoryItemEntity) -> Unit,
    onInspectSourceTranscript: (String) -> Unit,
    onOpenCaptureDialog: () -> Unit,
    onAskAboutContext: (String) -> Unit,
    highlightedMemoryId: String?,
    onClearHighlightedMemory: () -> Unit
) {
    val formatter = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }
    val focusManager = LocalFocusManager.current
    var pendingDeleteMemory by remember { mutableStateOf<MemoryItemEntity?>(null) }
    val chipColors = galleryFilterChipColors(onWhiteCard = false)
    val nowMs = remember(uiState.filteredMemories.size) { System.currentTimeMillis() }

    val groupedMemories = remember(uiState.filteredMemories, highlightedMemoryId, nowMs) {
        val sorted = if (highlightedMemoryId != null) {
            uiState.filteredMemories.sortedByDescending { it.memoryId == highlightedMemoryId }
        } else {
            uiState.filteredMemories
        }
        val sections = linkedMapOf<String, MutableList<MemoryItemEntity>>()
        for (m in sorted) {
            val bucket = when {
                m.memoryId == highlightedMemoryId -> "Cited Memory"
                m.isPinned && uiState.memoryVaultFilter == MemoryVaultFilter.ACTIVE -> "Pinned"
                else -> temporalBucketLabel(m.sourceTimestampMs, nowMs)
            }
            sections.getOrPut(bucket) { mutableListOf() }.add(m)
        }
        sections
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            OutlinedTextField(
                value = uiState.memorySearchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(50),
                colors = galleryTextFieldColors(),
                placeholder = { Text("Search memories, people, decisions…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.memorySearchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() })
            )

            // Vault Scope: Active / Pinned / Archived
            Row(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MemoryVaultFilter.entries.forEach { vf ->
                    val count = when (vf) {
                        MemoryVaultFilter.ACTIVE -> uiState.memories.size
                        MemoryVaultFilter.PINNED -> uiState.insights.pinnedCount
                        MemoryVaultFilter.ARCHIVED -> uiState.archivedMemories.size
                    }
                    FilterChip(
                        selected = uiState.memoryVaultFilter == vf,
                        onClick = { onVaultFilterChange(vf) },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text("${vf.label} ($count)", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                    )
                }
            }

            // Category chips
            Row(
                modifier = Modifier
                    .padding(top = 4.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = uiState.selectedMemoryCategory == null,
                    onClick = { onCategoryChange(null) },
                    colors = chipColors,
                    border = null,
                    shape = RoundedCornerShape(50),
                    label = { Text("All", style = MaterialTheme.typography.labelSmall) }
                )
                MemoryCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = uiState.selectedMemoryCategory == cat,
                        onClick = { onCategoryChange(cat) },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(formatHumanEnum(cat.name), style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                    )
                }
            }

            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SoftPillButton(
                    text = "Extract Pending",
                    compact = true,
                    enabled = !uiState.memoryStatus.isExtracting,
                    containerColor = SecondMindColors.CardSurface,
                    onClick = onExtractPending
                )
                SoftPillButton(
                    text = "Retry Failed",
                    compact = true,
                    containerColor = SecondMindColors.CardElevated,
                    onClick = onRetryFailedExtraction
                )
                if (highlightedMemoryId != null) {
                    SoftPillButton(
                        text = "Clear Highlight",
                        compact = true,
                        onClick = onClearHighlightedMemory
                    )
                }
            }
            if (uiState.memoryStatus.isExtracting) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = SecondMindColors.HeroCoral,
                    trackColor = SecondMindColors.HeroCoralSoft
                )
            }
        }

        if (uiState.topEntities.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    uiState.topEntities.take(12).forEach { entity ->
                        val prefix = when (entity.entityType) {
                            EntityNodeType.PERSON -> "@"
                            EntityNodeType.PROJECT -> "★ "
                            EntityNodeType.ORGANIZATION -> "◆ "
                            else -> "#"
                        }
                        FilterChip(
                            selected = uiState.selectedEntityFilter.equals(entity.name, ignoreCase = true),
                            onClick = { onEntityFilterChange(entity.name) },
                            colors = chipColors,
                            border = null,
                            shape = RoundedCornerShape(50),
                            label = { Text("$prefix${entity.name} (${entity.mentionCount})", style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
        }

        // Executive Person / Project / Organization Dossier Card when an entity is selected
        uiState.selectedEntityFilter?.let { ent ->
            item(key = "dossier-$ent") {
                val entNode = uiState.topEntities.firstOrNull { it.name.equals(ent, ignoreCase = true) }
                val relatedTasksCount = uiState.tasks.count {
                    it.status == TaskReminderStatus.OPEN &&
                        (it.title.contains(ent, ignoreCase = true) || it.notes.contains(ent, ignoreCase = true))
                }
                val decisionsCount = uiState.filteredMemories.count { it.category == MemoryCategory.DECISION }
                MindSurfaceCard(
                    containerColor = SecondMindColors.CardSurface,
                    borderColor = SecondMindColors.VioletAi.copy(alpha = 0.45f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(
                            label = "${entNode?.entityType?.name?.let(::formatHumanEnum) ?: "Entity"} Dossier",
                            dotColor = SecondMindColors.VioletAi,
                            containerColor = SecondMindColors.VioletContainer
                        )
                        TextButton(onClick = { onEntityFilterChange(null) }) {
                            Text("Close", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Text(
                        text = ent,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.PrimaryInk
                    )
                    Text(
                        text = "${uiState.filteredMemories.size} memory mention(s) • $relatedTasksCount open commitment(s) • $decisionsCount decision(s)",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoftPillButton(
                            text = "Brief me on $ent",
                            icon = Icons.Default.AutoAwesome,
                            compact = true,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            onClick = {
                                onAskAboutContext("Give me a concise executive pre-meeting brief on $ent: recent discussions, key decisions, and open commitments.")
                            }
                        )
                    }
                }
            }
        }

        if (uiState.filteredMemories.isEmpty()) {
            item {
                val hasActiveFilter = uiState.memorySearchQuery.isNotBlank() ||
                    uiState.selectedMemoryCategory != null ||
                    uiState.selectedEntityFilter != null
                MindSurfaceCard {
                    Text(
                        text = when {
                            hasActiveFilter -> "No memories match the active search or filter."
                            uiState.memoryVaultFilter == MemoryVaultFilter.PINNED -> "No pinned memories yet. Tap the pin icon on any key decision, idea, or fact to keep it at the top of your 2nd Mind."
                            uiState.memoryVaultFilter == MemoryVaultFilter.ARCHIVED -> "No archived memories."
                            else -> "No memories yet. Speak near your recorder or capture a quick thought."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                    if (hasActiveFilter) {
                        SoftPillButton(
                            text = "Clear Filters",
                            compact = true,
                            onClick = {
                                onSearchChange("")
                                onCategoryChange(null)
                                onEntityFilterChange(null)
                            }
                        )
                    } else if (uiState.memoryVaultFilter == MemoryVaultFilter.ACTIVE) {
                        SoftPillButton(
                            text = "Capture Thought",
                            icon = Icons.Default.Add,
                            compact = true,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            onClick = onOpenCaptureDialog
                        )
                    }
                }
            }
        } else {
            groupedMemories.forEach { (sectionTitle, sectionItems) ->
                item(key = "sec-$sectionTitle") {
                    GallerySectionLabel("$sectionTitle (${sectionItems.size})")
                }
                items(sectionItems, key = { it.memoryId }) { mem ->
                    val accent = categoryAccentColor(mem.category)
                    val isHighlighted = mem.memoryId == highlightedMemoryId
                    val entityTags = remember(mem.entitiesCsv) {
                        mem.entitiesCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    }
                    MindSurfaceCard(
                        borderColor = when {
                            isHighlighted -> SecondMindColors.CyanAccent
                            mem.isPinned -> SecondMindColors.StarGold
                            else -> SecondMindColors.HairlineBorder
                        }
                    ) {
                        if (isHighlighted) {
                            StarEyebrowBadge(label = "Cited Source in Ask Sunbo")
                        } else if (mem.isPinned) {
                            StarEyebrowBadge(label = "Pinned in 2nd Mind")
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                StatusPill(
                                    label = formatHumanEnum(mem.category.name),
                                    dotColor = accent,
                                    containerColor = SecondMindColors.CardElevated
                                )
                                Text(
                                    formatter.format(Date(mem.sourceTimestampMs)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SecondMindColors.MutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = when (mem.certaintyLevel) {
                                        CertaintyLevel.EXPLICIT -> "Verified"
                                        CertaintyLevel.INFERRED_MEDIUM -> "Inferred"
                                        CertaintyLevel.UNCERTAIN -> "Uncertain"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (mem.certaintyLevel == CertaintyLevel.UNCERTAIN) SecondMindColors.CoralAlert else SecondMindColors.MutedText,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                if (!mem.isArchived) {
                                    IconButton(
                                        onClick = { onTogglePin(mem.memoryId, mem.isPinned) },
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (mem.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                            contentDescription = if (mem.isPinned) "Unpin memory" else "Pin memory",
                                            tint = if (mem.isPinned) SecondMindColors.AmberHighlight else SecondMindColors.MutedText,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            mem.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = SecondMindColors.PrimaryInk
                        )
                        if (!mem.content.equals(mem.title, ignoreCase = true)) {
                            Text(
                                mem.content,
                                style = MaterialTheme.typography.bodySmall,
                                color = SecondMindColors.SecondaryInk
                            )
                        }

                        if (entityTags.isNotEmpty()) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                entityTags.take(6).forEach { tag ->
                                    Surface(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .clickable { onEntityFilterChange(tag) },
                                        shape = RoundedCornerShape(50),
                                        color = SecondMindColors.BlueSoftContainer
                                    ) {
                                        Text(
                                            text = "#$tag",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = SecondMindColors.CyanAccent,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!mem.isArchived) {
                                SoftPillButton(
                                    text = "Ask",
                                    icon = Icons.Default.AutoAwesome,
                                    compact = true,
                                    onClick = {
                                        onAskAboutContext("Regarding \"${mem.title}\": summarize related context, decisions, and next steps.")
                                    }
                                )
                                SoftPillButton(
                                    text = "+Task",
                                    icon = Icons.Default.AddTask,
                                    compact = true,
                                    onClick = { onPromoteToTask(mem) }
                                )
                                SoftPillButton(
                                    text = "Edit",
                                    icon = Icons.Default.Edit,
                                    compact = true,
                                    onClick = { onEditClick(mem) }
                                )
                                if (mem.sessionId != "manual_notes" && mem.sourceTranscriptId in uiState.spokenTranscriptIds) {
                                    SoftPillButton(
                                        text = "Clip",
                                        compact = true,
                                        containerColor = SecondMindColors.BlueSoftContainer,
                                        contentColor = SecondMindColors.CyanAccent,
                                        onClick = { onInspectSourceTranscript(mem.sourceTranscriptId) }
                                    )
                                }
                                TextButton(onClick = { onArchiveMemory(mem.memoryId) }) {
                                    Icon(Icons.Outlined.Archive, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Archive", style = MaterialTheme.typography.labelSmall)
                                }
                            } else {
                                SoftPillButton(
                                    text = "Restore",
                                    icon = Icons.Default.Restore,
                                    compact = true,
                                    onClick = { onRestoreMemory(mem.memoryId) }
                                )
                                SoftPillButton(
                                    text = "Delete",
                                    icon = Icons.Default.Delete,
                                    compact = true,
                                    containerColor = SecondMindColors.HeroCoralSoft,
                                    contentColor = SecondMindColors.CoralAlert,
                                    onClick = { pendingDeleteMemory = mem }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDeleteMemory?.let { mem ->
        AlertDialog(
            onDismissRequest = { pendingDeleteMemory = null },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Delete memory permanently?") },
            text = { Text("\"${mem.title.take(64)}\" will be removed permanently from your Sunbo 2nd Mind Vault.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteMemory = null
                    onDeletePermanently(mem.memoryId)
                }) { Text("Delete", color = SecondMindColors.CoralAlert) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteMemory = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun InsightsSubTab(
    uiState: PrimaryUiState,
    onGenerateBrief: () -> Unit,
    onSelectCategoryJump: (MemoryCategory) -> Unit,
    onSelectEntityJump: (String) -> Unit,
    onOpenTasksJump: () -> Unit,
    onOpenAudioStorage: () -> Unit
) {
    val ins = uiState.insights
    val context = LocalContext.current
    val cardChipColors = galleryFilterChipColors(onWhiteCard = true)
    val nowMs = remember(uiState.tasks.size) { System.currentTimeMillis() }
    val overdueCount = remember(uiState.tasks, nowMs) {
        uiState.tasks.count { it.status == TaskReminderStatus.OPEN && it.dueAtMs != null && it.dueAtMs < nowMs }
    }
    val highPriorityOpenCount = remember(uiState.tasks) {
        uiState.tasks.count { it.status == TaskReminderStatus.OPEN && it.priority >= 2 }
    }
    val recentDecisionsCount = remember(uiState.memories) {
        uiState.memories.count { it.category == MemoryCategory.DECISION }
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Executive Attention Signal Card
        item {
            MindSurfaceCard(
                borderColor = if (overdueCount > 0) SecondMindColors.CoralAlert.copy(alpha = 0.4f) else SecondMindColors.HairlineBorder
            ) {
                StarEyebrowBadge(label = "Executive Signal")
                Text(
                    "What Needs Your Attention",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = SecondMindColors.PrimaryInk
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        value = "$overdueCount",
                        label = "Overdue",
                        accent = if (overdueCount > 0) SecondMindColors.CoralAlert else SecondMindColors.EmeraldPrivacy,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        value = "$highPriorityOpenCount",
                        label = "High Priority",
                        accent = SecondMindColors.HeroCoral,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        value = "$recentDecisionsCount",
                        label = "Decisions",
                        accent = SecondMindColors.CyanAccent,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoftPillButton(
                        text = "Triage Open Tasks (${ins.openTasksCount})",
                        compact = true,
                        onClick = onOpenTasksJump
                    )
                    if (recentDecisionsCount > 0) {
                        SoftPillButton(
                            text = "View Decisions",
                            compact = true,
                            onClick = { onSelectCategoryJump(MemoryCategory.DECISION) }
                        )
                    }
                }
            }
        }

        // 2. Persisted Executive AI Productivity Brief Card
        item {
            MindSurfaceCard {
                StarEyebrowBadge(label = "On-device AI synthesis • Persisted")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Executive Productivity Brief",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.PrimaryInk,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    SoftPillButton(
                        text = if (uiState.aiProductivityBrief == null) "Generate" else "Refresh",
                        icon = Icons.Default.AutoAwesome,
                        compact = true,
                        enabled = !uiState.isGeneratingBrief,
                        containerColor = SecondMindColors.PrimaryInk,
                        contentColor = Color.White,
                        onClick = onGenerateBrief
                    )
                }
                if (uiState.isGeneratingBrief) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp)),
                        color = SecondMindColors.HeroCoral,
                        trackColor = SecondMindColors.HeroCoralSoft
                    )
                }
                val briefText = uiState.aiProductivityBrief
                if (briefText != null) {
                    SelectionContainer {
                        MarkdownText(
                            text = briefText,
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoftPillButton(
                            text = "Copy",
                            icon = Icons.Default.ContentCopy,
                            compact = true,
                            onClick = { copyTextToClipboard(context, "Executive Brief", briefText) }
                        )
                        SoftPillButton(
                            text = "Share",
                            icon = Icons.Default.Share,
                            compact = true,
                            onClick = { sharePlainText(context, "Sunbo Executive Brief", briefText) }
                        )
                    }
                } else {
                    Text(
                        "Synthesize your focus themes, priority next actions, and open commitments locally on-device with zero cloud calls.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                }
            }
        }

        if (ins.cleanTopEntities.isNotEmpty()) {
            item {
                MindSurfaceCard {
                    Text(
                        "Key People, Projects & Organizations",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = SecondMindColors.PrimaryInk
                    )
                    Text(
                        "Tap any counterparty or project to open its Dossier",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.MutedText
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ins.cleanTopEntities.take(14).forEach { ent ->
                            FilterChip(
                                selected = false,
                                onClick = { onSelectEntityJump(ent.name) },
                                colors = cardChipColors,
                                border = null,
                                shape = RoundedCornerShape(50),
                                label = { Text("${ent.name} • ${ent.mentionCount}", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile(
                    value = "${ins.captureStreakDays}d",
                    label = "Active Streak",
                    accent = SecondMindColors.HeroCoral,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    value = formatDurationFriendly(ins.totalSpokenSeconds),
                    label = "Total Speech",
                    accent = SecondMindColors.CyanAccent,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    value = "${(ins.taskCompletionRate * 100).toInt()}%",
                    label = "Tasks Done",
                    accent = SecondMindColors.EmeraldPrivacy,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            MindSurfaceCard {
                WeeklyActivityBarChart(buckets = ins.weeklyBuckets)
            }
        }

        if (ins.topCategories.isNotEmpty()) {
            item {
                MindSurfaceCard {
                    Text(
                        "Knowledge Distribution",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = SecondMindColors.PrimaryInk
                    )
                    CategoryBreakdownBars(
                        shares = ins.topCategories,
                        onSelectCategory = onSelectCategoryJump
                    )
                }
            }
        }

        item {
            MindSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Encrypted Audio Footprint",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = SecondMindColors.PrimaryInk
                        )
                        Text(
                            "${uiState.activeAudioChunkCount} chunk(s) • ${formatStorageBytes(uiState.activeAudioBytes)} • Policy: ${uiState.appSettings.audioRetentionPolicy.shortLabel}",
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                    }
                    SoftPillButton(text = "Manage", compact = true, onClick = onOpenAudioStorage)
                }
            }
        }
    }
}

@Composable
private fun SummariesSubTab(
    uiState: PrimaryUiState,
    onGenerateSummary: (SummaryType) -> Unit,
    onDeleteSummary: (String) -> Unit,
    onCreateTaskFromDigest: (String) -> Unit,
    onPinDecisionToVault: (String) -> Unit
) {
    val formatter = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }
    val context = LocalContext.current

    LazyColumn(
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            MindSurfaceCard {
                Text(
                    "Synthesize Executive Digest",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = SecondMindColors.PrimaryInk
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SoftPillButton(
                        text = "Daily Brief",
                        compact = true,
                        enabled = !uiState.memoryStatus.isSummarizing,
                        containerColor = SecondMindColors.PrimaryInk,
                        contentColor = Color.White,
                        onClick = { onGenerateSummary(SummaryType.DAILY) }
                    )
                    SoftPillButton(
                        text = "Weekly Digest",
                        compact = true,
                        enabled = !uiState.memoryStatus.isSummarizing,
                        onClick = { onGenerateSummary(SummaryType.WEEKLY) }
                    )
                    SoftPillButton(
                        text = "Meeting",
                        compact = true,
                        enabled = !uiState.memoryStatus.isSummarizing,
                        onClick = { onGenerateSummary(SummaryType.MEETING) }
                    )
                    SoftPillButton(
                        text = "Conversation",
                        compact = true,
                        enabled = !uiState.memoryStatus.isSummarizing,
                        onClick = { onGenerateSummary(SummaryType.CONVERSATION) }
                    )
                }
                if (uiState.memoryStatus.isSummarizing) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp)),
                        color = SecondMindColors.HeroCoral,
                        trackColor = SecondMindColors.HeroCoralSoft
                    )
                }
            }
        }

        if (uiState.summaries.isEmpty()) {
            item {
                MindSurfaceCard {
                    Text(
                        "Tap Daily Brief, Weekly Digest, Meeting, or Conversation above to synthesize decisions, action items, and takeaways.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                }
            }
        } else {
            items(uiState.summaries, key = { it.summaryId }) { summary ->
                val decisions = remember(summary.keyDecisionsJson) { decodeJsonStringList(summary.keyDecisionsJson) }
                val actionItems = remember(summary.pendingTasksJson, summary.followUpsJson) {
                    (decodeJsonStringList(summary.pendingTasksJson) + decodeJsonStringList(summary.followUpsJson)).distinct()
                }
                MindSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(
                            label = "${formatHumanEnum(summary.summaryType.name)} • ${formatter.format(Date(summary.createdAtMs))}",
                            dotColor = SecondMindColors.CyanAccent,
                            containerColor = SecondMindColors.BlueSoftContainer
                        )
                        IconButton(
                            onClick = { onDeleteSummary(summary.summaryId) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.Default.DeleteOutline,
                                contentDescription = "Delete digest",
                                tint = SecondMindColors.MutedText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Text(
                        summary.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.PrimaryInk
                    )

                    if (decisions.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = SecondMindColors.EmeraldContainer.copy(alpha = 0.7f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    "Key Decisions (${decisions.size})",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = SecondMindColors.EmeraldPrivacy
                                )
                                decisions.take(5).forEach { dec ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "• $dec",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = SecondMindColors.PrimaryInk,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(onClick = { onPinDecisionToVault(dec) }) {
                                            Text("Pin", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (actionItems.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = SecondMindColors.AmberContainer.copy(alpha = 0.75f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    "Action Items & Follow-Ups (${actionItems.size})",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = SecondMindColors.PrimaryInk
                                )
                                actionItems.take(6).forEach { act ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "• $act",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = SecondMindColors.PrimaryInk,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(onClick = { onCreateTaskFromDigest(act) }) {
                                            Text("+Task", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.HeroCoral)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SelectionContainer {
                        MarkdownText(
                            text = summary.markdownBody,
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoftPillButton(
                            text = "Copy",
                            icon = Icons.Default.ContentCopy,
                            compact = true,
                            onClick = { copyTextToClipboard(context, summary.title, "${summary.title}\n\n${summary.markdownBody}") }
                        )
                        SoftPillButton(
                            text = "Share",
                            icon = Icons.Default.Share,
                            compact = true,
                            onClick = { sharePlainText(context, summary.title, "${summary.title}\n\n${summary.markdownBody}") }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TasksAndRemindersSubTab(
    uiState: PrimaryUiState,
    onUpdateTaskStatus: (String, TaskReminderStatus) -> Unit,
    onUpdateTaskPriority: (String, Int) -> Unit,
    onCreateManualTask: (String, String, String?, Int) -> Unit,
    onEditTask: (TaskReminderEntity, String, String, String?, Int) -> Unit,
    onShowUndoSnackbar: (String, () -> Unit) -> Unit,
    onInspectSourceTranscript: (String) -> Unit
) {
    var statusFilter by rememberSaveable { mutableStateOf("OPEN") }
    var taskSearchQuery by rememberSaveable { mutableStateOf("") }
    var showNewTaskDialog by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<TaskReminderEntity?>(null) }
    val chipColors = galleryFilterChipColors(onWhiteCard = false)
    val nowMs = remember(uiState.tasks.size, statusFilter) { System.currentTimeMillis() }

    val endOfTodayMs = remember(nowMs) {
        Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59)
        }.timeInMillis
    }

    val filteredTasks = remember(uiState.tasks, statusFilter, taskSearchQuery) {
        val q = taskSearchQuery.trim().lowercase()
        uiState.tasks.filter { t ->
            val statusOk = when (statusFilter) {
                "OPEN" -> t.status == TaskReminderStatus.OPEN
                "DONE" -> t.status == TaskReminderStatus.DONE
                "DISMISSED" -> t.status == TaskReminderStatus.DISMISSED
                else -> true
            }
            val queryOk = q.isEmpty() ||
                t.title.lowercase().contains(q) ||
                t.notes.lowercase().contains(q) ||
                (t.dueLabel?.lowercase()?.contains(q) == true)
            statusOk && queryOk
        }
    }

    val groupedTasks = remember(filteredTasks, statusFilter, nowMs, endOfTodayMs) {
        val map = linkedMapOf<String, MutableList<TaskReminderEntity>>()
        for (t in filteredTasks) {
            val section = if (t.status != TaskReminderStatus.OPEN) {
                formatHumanEnum(t.status.name)
            } else {
                val due = t.dueAtMs
                when {
                    due != null && due < nowMs -> "Overdue"
                    due != null && due <= endOfTodayMs -> "Due Today"
                    due != null -> "Upcoming"
                    t.priority >= 2 -> "High Priority • Unscheduled"
                    else -> "Open Action Items"
                }
            }
            map.getOrPut(section) { mutableListOf() }.add(t)
        }
        map
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OutlinedTextField(
                value = taskSearchQuery,
                onValueChange = { taskSearchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(50),
                colors = galleryTextFieldColors(),
                placeholder = { Text("Search commitments, people, due dates…", maxLines = 1) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (taskSearchQuery.isNotEmpty()) {
                        IconButton(onClick = { taskSearchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "OPEN" to "Open (${uiState.insights.openTasksCount})",
                        "DONE" to "Done (${uiState.insights.completedTasksCount})",
                        "DISMISSED" to "Dismissed",
                        "ALL" to "All"
                    ).forEach { (code, label) ->
                        FilterChip(
                            selected = statusFilter == code,
                            onClick = { statusFilter = code },
                            colors = chipColors,
                            border = null,
                            shape = RoundedCornerShape(50),
                            label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                        )
                    }
                }
                SoftPillButton(
                    text = "Task",
                    icon = Icons.Default.Add,
                    compact = true,
                    containerColor = SecondMindColors.PrimaryInk,
                    contentColor = Color.White,
                    onClick = { showNewTaskDialog = true }
                )
            }
        }

        if (filteredTasks.isEmpty()) {
            item {
                MindSurfaceCard {
                    Text(
                        if (statusFilter == "OPEN" && taskSearchQuery.isEmpty()) {
                            "All caught up — zero open commitments pending. Tap + Task above or promote any Vault memory."
                        } else {
                            "No tasks match this filter."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                }
            }
        } else {
            groupedTasks.forEach { (sectionTitle, tasksInSection) ->
                item(key = "tsec-$sectionTitle") {
                    GallerySectionLabel("$sectionTitle (${tasksInSection.size})")
                }
                items(tasksInSection, key = { it.taskId }) { task ->
                    val isDone = task.status == TaskReminderStatus.DONE
                    val isDismissed = task.status == TaskReminderStatus.DISMISSED
                    val isOverdue = !isDone && !isDismissed && task.dueAtMs != null && task.dueAtMs < nowMs
                    val priorityColor = when (task.priority) {
                        2 -> SecondMindColors.CoralAlert
                        0 -> SecondMindColors.MutedText
                        else -> SecondMindColors.AmberHighlight
                    }
                    val priorityBg = when (task.priority) {
                        2 -> SecondMindColors.HeroCoralSoft
                        0 -> SecondMindColors.CardElevated
                        else -> SecondMindColors.AmberContainer
                    }
                    val priorityLabel = when (task.priority) {
                        2 -> "High"
                        0 -> "Low"
                        else -> "Normal"
                    }

                    MindSurfaceCard(
                        borderColor = when {
                            isOverdue -> SecondMindColors.CoralAlert.copy(alpha = 0.55f)
                            !isDone && !isDismissed && task.priority == 2 -> SecondMindColors.CoralAlert.copy(alpha = 0.35f)
                            else -> SecondMindColors.HairlineBorder
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Checkbox(
                                checked = isDone,
                                onCheckedChange = { checked ->
                                    val prev = task.status
                                    val next = if (checked) TaskReminderStatus.DONE else TaskReminderStatus.OPEN
                                    onUpdateTaskStatus(task.taskId, next)
                                    if (checked) {
                                        onShowUndoSnackbar("Task marked complete") { onUpdateTaskStatus(task.taskId, prev) }
                                    }
                                }
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = task.title,
                                        fontWeight = FontWeight.SemiBold,
                                        textDecoration = if (isDone || isDismissed) TextDecoration.LineThrough else null,
                                        color = if (isDismissed) SecondMindColors.MutedText else SecondMindColors.PrimaryInk,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = if (isDismissed) SecondMindColors.CardElevated else priorityBg
                                    ) {
                                        Text(
                                            text = if (isDismissed) "Dismissed" else priorityLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = if (isDismissed) SecondMindColors.MutedText else priorityColor,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                if (task.notes.isNotBlank() && !task.notes.equals(task.title, ignoreCase = true)) {
                                    Text(task.notes, style = MaterialTheme.typography.bodySmall, color = SecondMindColors.SecondaryInk)
                                }
                                val displayDue = task.dueAtMs?.let { DueTimeParser.formatFriendlyDue(it, nowMs) } ?: task.dueLabel
                                if (!displayDue.isNullOrBlank()) {
                                    val duePrefix = if (isOverdue) "Overdue • " else "Due: "
                                    val schedSuffix = if (!isDone && !isDismissed && task.dueAtMs != null && task.dueAtMs > nowMs) " • Reminder Active" else ""
                                    Text(
                                        "$duePrefix$displayDue$schedSuffix",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (isOverdue) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isOverdue) SecondMindColors.CoralAlert else SecondMindColors.CyanAccent
                                    )
                                }
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    SoftPillButton(
                                        text = "Edit",
                                        icon = Icons.Default.Edit,
                                        compact = true,
                                        onClick = { editingTask = task }
                                    )
                                    SoftPillButton(
                                        text = "Priority",
                                        icon = Icons.Default.Flag,
                                        compact = true,
                                        onClick = { onUpdateTaskPriority(task.taskId, (task.priority + 1) % 3) }
                                    )
                                    if (task.sourceTranscriptId in uiState.spokenTranscriptIds) {
                                        SoftPillButton(
                                            text = "Source",
                                            compact = true,
                                            containerColor = SecondMindColors.BlueSoftContainer,
                                            contentColor = SecondMindColors.CyanAccent,
                                            onClick = { onInspectSourceTranscript(task.sourceTranscriptId) }
                                        )
                                    }
                                    if (!isDismissed) {
                                        TextButton(onClick = {
                                            val prev = task.status
                                            onUpdateTaskStatus(task.taskId, TaskReminderStatus.DISMISSED)
                                            onShowUndoSnackbar("Task dismissed") { onUpdateTaskStatus(task.taskId, prev) }
                                        }) {
                                            Text("Dismiss", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                                        }
                                    } else {
                                        SoftPillButton(
                                            text = "Reopen",
                                            icon = Icons.Default.Restore,
                                            compact = true,
                                            onClick = { onUpdateTaskStatus(task.taskId, TaskReminderStatus.OPEN) }
                                        )
                                    }
                                }
                            }
                            if (isDone) {
                                Icon(Icons.Default.CheckCircle, contentDescription = "Completed", tint = SecondMindColors.EmeraldPrivacy)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewTaskDialog) {
        TaskEditorDialog(
            existingTask = null,
            onDismiss = { showNewTaskDialog = false },
            onSave = { title, notes, due, prio ->
                showNewTaskDialog = false
                onCreateManualTask(title, notes, due, prio)
            }
        )
    }

    editingTask?.let { task ->
        TaskEditorDialog(
            existingTask = task,
            onDismiss = { editingTask = null },
            onSave = { title, notes, due, prio ->
                editingTask = null
                onEditTask(task, title, notes, due, prio)
            }
        )
    }
}
