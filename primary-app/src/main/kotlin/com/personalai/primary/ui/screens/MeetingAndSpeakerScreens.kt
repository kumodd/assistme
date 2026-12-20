package com.personalai.primary.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personalai.primary.data.db.DiarizationStatus
import com.personalai.primary.data.db.SpeakerMatchState
import com.personalai.primary.data.db.SpeakerTurnEntity
import com.personalai.primary.data.db.VoiceProfileEntity
import com.personalai.primary.ui.theme.SecondMindColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MeetingDetailScreen(
    sessionId: String,
    onBack: () -> Unit,
    onOpenModelManager: () -> Unit,
    onOpenVoiceProfiles: () -> Unit,
    viewModel: MeetingIntelligenceViewModel = hiltViewModel()
) {
    LaunchedEffect(sessionId) {
        viewModel.selectSession(sessionId)
    }

    val uiState by viewModel.meetingUiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var sectionTab by rememberSaveable { mutableIntStateOf(0) }
    var showAddParticipant by remember { mutableStateOf(false) }
    var showEditMeta by remember { mutableStateOf(false) }
    var editingTurn by remember { mutableStateOf<SpeakerTurnEntity?>(null) }
    var editingTranscriptId by remember { mutableStateOf<String?>(null) }
    var transcriptDraftText by remember { mutableStateOf("") }
    var showAuditLog by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    LaunchedEffect(uiState.notice) {
        val msg = uiState.notice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearNotice()
    }

    val session = uiState.session
    val dateFmt = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }

    Scaffold(
        containerColor = SecondMindColors.Canvas,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            GalleryTopBar(
                title = session?.title?.ifBlank { "Meeting Details" } ?: "Meeting Details",
                centered = false,
                leading = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = SecondMindColors.PrimaryInk
                        )
                    }
                },
                trailing = {
                    IconButton(onClick = onOpenVoiceProfiles) {
                        Icon(
                            imageVector = Icons.Default.RecordVoiceOver,
                            contentDescription = "Voice Profiles",
                            tint = SecondMindColors.PrimaryInk
                        )
                    }
                    if (session != null) {
                        IconButton(onClick = { showEditMeta = true }) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Edit meeting",
                                tint = SecondMindColors.PrimaryInk
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 10.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                MindSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = session?.title?.ifBlank { "Untitled Meeting" } ?: "Loading meeting…",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = SecondMindColors.PrimaryInk
                            )
                            val metaLine = buildString {
                                if (!session?.category.isNullOrBlank()) append("${session.category} • ")
                                if (session != null) append(dateFmt.format(Date(session.createdAtMs)))
                                if (session?.preserveAudio == true) append(" • Audio Preserved")
                            }
                            if (metaLine.isNotEmpty()) {
                                Text(metaLine, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                            }
                        }
                        val diarStatus = session?.diarizationStatus ?: DiarizationStatus.PENDING
                        StatusPill(
                            label = formatHumanEnum(diarStatus.name),
                            dotColor = when (diarStatus) {
                                DiarizationStatus.COMPLETED -> SecondMindColors.EmeraldPrivacy
                                DiarizationStatus.RUNNING -> SecondMindColors.CyanAccent
                                DiarizationStatus.FAILED, DiarizationStatus.UNAVAILABLE_NO_MODELS -> SecondMindColors.AmberHighlight
                                DiarizationStatus.PENDING -> SecondMindColors.MutedText
                            },
                            containerColor = SecondMindColors.CardElevated
                        )
                    }

                    if (!session?.diarizationNote.isNullOrBlank()) {
                        Text(
                            text = session.diarizationNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (uiState.areSpeakerModelsInstalled) {
                            SoftPillButton(
                                text = if (uiState.isDiarizing) "Diarizing…" else "Identify Speakers",
                                icon = Icons.Default.RecordVoiceOver,
                                compact = true,
                                enabled = !uiState.isDiarizing,
                                containerColor = SecondMindColors.PrimaryInk,
                                contentColor = Color.White,
                                onClick = { viewModel.runDiarization(sessionId) }
                            )
                        } else {
                            val activeDl = uiState.speakerDownloads.values.any { it.state.isActive }
                            SoftPillButton(
                                text = if (activeDl) "Downloading Models…" else "Download Speaker Models (~35 MB)",
                                icon = Icons.Default.Download,
                                compact = true,
                                enabled = !activeDl,
                                containerColor = SecondMindColors.HeroCoral,
                                contentColor = Color.White,
                                onClick = { viewModel.downloadSpeakerModels() }
                            )
                            SoftPillButton(
                                text = "Models",
                                compact = true,
                                onClick = onOpenModelManager
                            )
                        }
                        SoftPillButton(
                            text = if (uiState.isGeneratingSummary) "Summarizing…" else "Meeting Summary",
                            icon = Icons.Default.AutoAwesome,
                            compact = true,
                            enabled = !uiState.isGeneratingSummary,
                            containerColor = SecondMindColors.BlueSoftContainer,
                            contentColor = SecondMindColors.PrimaryInk,
                            onClick = { viewModel.generateMeetingSummary(sessionId) }
                        )
                        SoftPillButton(
                            text = "Add Participant",
                            icon = Icons.Default.PersonAdd,
                            compact = true,
                            onClick = { showAddParticipant = true }
                        )
                    }

                    if (uiState.isDiarizing || uiState.isGeneratingSummary) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp)),
                            color = SecondMindColors.CyanAccent
                        )
                    }
                }
            }

            // Participants Row
            item {
                MindSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Groups, contentDescription = null, tint = SecondMindColors.CyanAccent, modifier = Modifier.size(18.dp))
                            Text(
                                "Participants (${uiState.participants.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = SecondMindColors.PrimaryInk
                            )
                        }
                        TextButton(onClick = onOpenVoiceProfiles) {
                            Text("Voice Profiles (${uiState.voiceProfiles.size})", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CyanAccent)
                        }
                    }
                    if (uiState.participants.isEmpty()) {
                        Text(
                            "No named participants added yet. Tap Add Participant or enroll voices to match speakers automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.MutedText
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            uiState.participants.forEach { p ->
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (p.voiceProfileId != null || p.isPrincipal) SecondMindColors.EmeraldContainer else SecondMindColors.CardElevated
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = buildString {
                                                append(p.displayName)
                                                if (p.isPrincipal) append(" (You)")
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = SecondMindColors.PrimaryInk
                                        )
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remove participant",
                                            tint = SecondMindColors.MutedText,
                                            modifier = Modifier
                                                .size(15.dp)
                                                .clickable { viewModel.removeParticipant(sessionId, p.participantId) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Summary Card (when generated)
            uiState.summary?.let { sum ->
                item {
                    MindSurfaceCard(
                        containerColor = SecondMindColors.CardSurface,
                        borderColor = SecondMindColors.CyanAccent.copy(alpha = 0.35f)
                    ) {
                        Text(sum.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                        Text(sum.markdownBody, style = MaterialTheme.typography.bodySmall, color = SecondMindColors.PrimaryInk)
                    }
                }
            }

            // Detail section tabs
            item {
                val tabs = listOf(
                    "Speakers (${uiState.turns.size.coerceAtLeast(uiState.transcripts.size)})",
                    "Decisions (${uiState.decisions.size})",
                    "Commitments (${uiState.commitments.size})",
                    "Financials (${uiState.financials.size})",
                    "Questions (${uiState.questions.size})"
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    tabs.forEachIndexed { idx, label ->
                        FilterChip(
                            selected = sectionTab == idx,
                            onClick = { sectionTab = idx },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                            shape = RoundedCornerShape(50)
                        )
                    }
                }
            }

            when (sectionTab) {
                0 -> {
                    if (uiState.turns.isEmpty() && uiState.transcripts.isEmpty()) {
                        item {
                            MindSurfaceCard {
                                Text(
                                    "No spoken segments recorded in this meeting yet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SecondMindColors.MutedText
                                )
                            }
                        }
                    } else if (uiState.turns.isNotEmpty()) {
                        items(uiState.turns.indices.toList(), key = { uiState.turns[it].turnId }) { idx ->
                            val turn = uiState.turns[idx]
                            val prev = if (idx > 0) uiState.turns[idx - 1] else null
                            val prevLabel = prev?.let { it.matchedDisplayName?.takeIf { n -> n.isNotBlank() } ?: it.clusterSpeakerId }
                            val curLabel = turn.matchedDisplayName?.takeIf { it.isNotBlank() } ?: turn.clusterSpeakerId
                            val groupedWithPrevious = prevLabel != null && prevLabel.equals(curLabel, ignoreCase = true)
                            SpeakerTurnCard(
                                turn = turn,
                                groupedWithPrevious = groupedWithPrevious,
                                onEditSpeaker = { editingTurn = turn },
                                onEditTranscriptText = turn.transcriptId?.let { trId ->
                                    {
                                        editingTranscriptId = trId
                                        transcriptDraftText = turn.text
                                    }
                                }
                            )
                        }
                    } else {
                        items(uiState.transcripts, key = { it.transcriptId }) { tr ->
                            MindSurfaceCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${formatRelativeMmSs(tr.startTimeMs - (session?.createdAtMs ?: tr.startTimeMs))} • ${tr.speakerLabel ?: "Unattributed"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = SecondMindColors.CyanAccent
                                    )
                                    IconButton(
                                        onClick = {
                                            editingTranscriptId = tr.transcriptId
                                            transcriptDraftText = tr.text
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit transcript", tint = SecondMindColors.MutedText, modifier = Modifier.size(15.dp))
                                    }
                                }
                                Text(tr.text, style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                            }
                        }
                    }

                    if (uiState.corrections.isNotEmpty()) {
                        item {
                            MindSurfaceCard {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showAuditLog = !showAuditLog },
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "Speaker Correction Log (${uiState.corrections.size})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = SecondMindColors.PrimaryInk
                                    )
                                    Text(if (showAuditLog) "Hide" else "Show", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CyanAccent)
                                }
                                if (showAuditLog) {
                                    uiState.corrections.forEach { audit ->
                                        HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)
                                        Text(
                                            text = "${audit.previousDisplayName ?: audit.clusterSpeakerId} → ${audit.newDisplayName}" +
                                                (if (audit.appliedToWholeCluster) " (cluster)" else " (turn)") +
                                                " • ${dateFmt.format(Date(audit.correctedAtMs))}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = SecondMindColors.SecondaryInk
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                1 -> {
                    if (uiState.decisions.isEmpty()) {
                        item {
                            MindSurfaceCard {
                                Text("No decisions extracted from this meeting yet.", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.MutedText)
                            }
                        }
                    } else {
                        items(uiState.decisions, key = { it.decisionId }) { d ->
                            MindSurfaceCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(d.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    StatusPill(label = "${formatHumanEnum(d.attributionType.name)} • ${formatHumanEnum(d.status.name)}", dotColor = SecondMindColors.CyanAccent, containerColor = SecondMindColors.CardElevated)
                                }
                                Text(d.description, style = MaterialTheme.typography.bodySmall, color = SecondMindColors.PrimaryInk)
                                if (d.supportingContext.isNotBlank()) {
                                    Text("Evidence: \"${d.supportingContext}\"", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                                }
                            }
                        }
                    }
                }
                2 -> {
                    if (uiState.commitments.isEmpty()) {
                        item {
                            MindSurfaceCard {
                                Text("No commitments or action items extracted from this meeting yet.", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.MutedText)
                            }
                        }
                    } else {
                        items(uiState.commitments, key = { it.commitmentId }) { c ->
                            MindSurfaceCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${c.ownerName}${if (!c.recipientName.isNullOrBlank()) " → ${c.recipientName}" else ""}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = SecondMindColors.CyanAccent)
                                    StatusPill(label = formatHumanEnum(c.status.name), dotColor = SecondMindColors.AmberHighlight, containerColor = SecondMindColors.CardElevated)
                                }
                                Text(c.actionText, style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                                c.dueLabel?.let { due ->
                                    Text("Due: $due", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.AmberHighlight)
                                }
                            }
                        }
                    }
                }
                3 -> {
                    if (uiState.financials.isEmpty()) {
                        item {
                            MindSurfaceCard {
                                Text("No financial figures extracted from this meeting yet.", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.MutedText)
                            }
                        }
                    } else {
                        items(uiState.financials, key = { it.financialId }) { f ->
                            MindSurfaceCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${f.rawAmountText} (${formatHumanEnum(f.metricType.name)})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                                    StatusPill(label = formatHumanEnum(f.statementKind.name), dotColor = SecondMindColors.AmberHighlight, containerColor = SecondMindColors.CardElevated)
                                }
                                Text("\"${f.originalStatement}\"", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.SecondaryInk)
                            }
                        }
                    }
                }
                else -> {
                    if (uiState.questions.isEmpty()) {
                        item {
                            MindSurfaceCard {
                                Text("No open questions recorded in this meeting yet.", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.MutedText)
                            }
                        }
                    } else {
                        items(uiState.questions, key = { it.questionId }) { q ->
                            MindSurfaceCard {
                                Text(q.questionText, style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                                if (!q.responsibleName.isNullOrBlank()) {
                                    Text("Owner: ${q.responsibleName}", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddParticipant) {
        AddParticipantDialog(
            voiceProfiles = uiState.voiceProfiles,
            onDismiss = { showAddParticipant = false },
            onAdd = { name, org, desig, profileId, isPrincipal ->
                viewModel.addParticipant(sessionId, name, org, desig, profileId, isPrincipal)
                showAddParticipant = false
            }
        )
    }

    if (showEditMeta && session != null) {
        var titleDraft by remember(session.title) { mutableStateOf(session.title) }
        var categoryDraft by remember(session.category) { mutableStateOf(session.category) }
        AlertDialog(
            onDismissRequest = { showEditMeta = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Edit Meeting Details") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = titleDraft,
                        onValueChange = { titleDraft = it },
                        label = { Text("Meeting title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = categoryDraft,
                        onValueChange = { categoryDraft = it },
                        label = { Text("Category (e.g. Investor, Board, Client)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.updateMeetingMetadata(sessionId, titleDraft, categoryDraft)
                    showEditMeta = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showEditMeta = false }) { Text("Cancel") }
            }
        )
    }

    editingTurn?.let { turn ->
        CorrectSpeakerDialog(
            turn = turn,
            participants = uiState.participants.map { it.displayName to it.voiceProfileId },
            voiceProfiles = uiState.voiceProfiles,
            onDismiss = { editingTurn = null },
            onConfirm = { newName, newProfileId, applyToCluster ->
                viewModel.correctSpeakerAttribution(
                    turnId = turn.turnId,
                    newDisplayName = newName,
                    newProfileId = newProfileId,
                    applyToWholeCluster = applyToCluster
                )
                editingTurn = null
            }
        )
    }

    editingTranscriptId?.let { trId ->
        AlertDialog(
            onDismissRequest = { editingTranscriptId = null },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Fix Transcript Text") },
            text = {
                OutlinedTextField(
                    value = transcriptDraftText,
                    onValueChange = { transcriptDraftText = it },
                    label = { Text("Corrected transcript") },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = transcriptDraftText.trim().isNotEmpty(),
                    onClick = {
                        viewModel.editTranscriptText(trId, transcriptDraftText)
                        editingTranscriptId = null
                    }
                ) { Text("Save Text") }
            },
            dismissButton = {
                TextButton(onClick = { editingTranscriptId = null }) { Text("Cancel") }
            }
        )
    }
}

private val SpeakerDistinctPalette = listOf(
    Color(0xFF2563EB),
    Color(0xFF059669),
    Color(0xFFD97706),
    Color(0xFF7C3AED),
    Color(0xFFDB2777),
    Color(0xFF0891B2)
)

private fun speakerDistinctColor(label: String): Color {
    val idx = kotlin.math.abs(label.lowercase().hashCode()) % SpeakerDistinctPalette.size
    return SpeakerDistinctPalette[idx]
}

@Composable
private fun SpeakerTurnCard(
    turn: SpeakerTurnEntity,
    groupedWithPrevious: Boolean = false,
    onEditSpeaker: () -> Unit,
    onEditTranscriptText: (() -> Unit)? = null
) {
    val label = turn.matchedDisplayName?.takeIf { it.isNotBlank() } ?: turn.clusterSpeakerId
    val speakerAccent = speakerDistinctColor(label)
    val (stateBadge, stateColor) = when {
        turn.isManuallyCorrected -> "Verified" to SecondMindColors.EmeraldPrivacy
        turn.matchState == SpeakerMatchState.IDENTIFIED -> "Matched · ${(turn.matchConfidence * 100).toInt()}%" to SecondMindColors.EmeraldPrivacy
        turn.matchState == SpeakerMatchState.SUGGESTED -> "Suggested · ${(turn.matchConfidence * 100).toInt()}%" to SecondMindColors.AmberHighlight
        turn.matchState == SpeakerMatchState.NEEDS_CONFIRMATION -> "Confirm? · ${(turn.matchConfidence * 100).toInt()}%" to SecondMindColors.HeroCoral
        else -> "Unknown" to SecondMindColors.MutedText
    }

    MindSurfaceCard {
        if (!groupedWithPrevious) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onEditSpeaker)
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = speakerAccent.copy(alpha = 0.14f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = speakerAccent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Rename speaker",
                                tint = speakerAccent,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                    if (turn.isOverlappingSpeech) {
                        StatusPill(label = "Overlap", dotColor = SecondMindColors.AmberHighlight, containerColor = SecondMindColors.AmberContainer)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "${formatRelativeMmSs(turn.relativeStartMs)} • $stateBadge",
                        style = MaterialTheme.typography.labelSmall,
                        color = stateColor
                    )
                    if (onEditTranscriptText != null) {
                        IconButton(onClick = onEditTranscriptText, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Default.Edit, contentDescription = "Fix text", tint = SecondMindColors.MutedText, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "↳ ${formatRelativeMmSs(turn.relativeStartMs)} • $label",
                    style = MaterialTheme.typography.labelSmall,
                    color = speakerAccent
                )
                if (onEditTranscriptText != null) {
                    IconButton(onClick = onEditTranscriptText, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = "Fix text", tint = SecondMindColors.MutedText, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
        Text(
            text = turn.text.ifBlank { "[Speech segment]" },
            style = MaterialTheme.typography.bodyMedium,
            color = SecondMindColors.PrimaryInk
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CorrectSpeakerDialog(
    turn: SpeakerTurnEntity,
    participants: List<Pair<String, String?>>,
    voiceProfiles: List<VoiceProfileEntity>,
    onDismiss: () -> Unit,
    onConfirm: (newName: String, newProfileId: String?, applyToCluster: Boolean) -> Unit
) {
    var nameInput by remember(turn.turnId) {
        mutableStateOf(turn.matchedDisplayName?.takeIf { it.isNotBlank() } ?: "")
    }
    var selectedProfileId by remember(turn.turnId) { mutableStateOf(turn.matchedProfileId) }
    var applyToCluster by remember(turn.turnId) { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text("Correct Speaker (${turn.clusterSpeakerId})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Voiceprints are never overwritten automatically from meeting corrections.",
                    style = MaterialTheme.typography.labelSmall,
                    color = SecondMindColors.MutedText
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = nameInput.equals("Principal", ignoreCase = true),
                        onClick = {
                            nameInput = "Principal"
                            selectedProfileId = voiceProfiles.firstOrNull { it.isPrincipal }?.profileId
                        },
                        label = { Text("Principal (Me)", style = MaterialTheme.typography.labelSmall) }
                    )
                    participants.forEach { (pName, pVoiceId) ->
                        FilterChip(
                            selected = nameInput.equals(pName, ignoreCase = true),
                            onClick = {
                                nameInput = pName
                                selectedProfileId = pVoiceId
                            },
                            label = { Text(pName, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                    voiceProfiles.forEach { vp ->
                        if (participants.none { it.first.equals(vp.displayName, ignoreCase = true) }) {
                            FilterChip(
                                selected = selectedProfileId == vp.profileId,
                                onClick = {
                                    nameInput = vp.displayName
                                    selectedProfileId = vp.profileId
                                },
                                label = { Text(vp.displayName, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = {
                        nameInput = it
                        selectedProfileId = voiceProfiles.firstOrNull { vp -> vp.displayName.equals(it.trim(), ignoreCase = true) }?.profileId
                    },
                    label = { Text("Speaker name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.clickable { applyToCluster = !applyToCluster }
                ) {
                    Checkbox(checked = applyToCluster, onCheckedChange = { applyToCluster = it })
                    Text(
                        "Apply to all turns by ${turn.clusterSpeakerId}",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.PrimaryInk
                    )
                }
                if (applyToCluster) {
                    Text(
                        "Renaming updates all turns, summary mentions, and action item owners in this meeting.",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.CyanAccent
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = nameInput.trim().isNotEmpty(),
                onClick = { onConfirm(nameInput.trim(), selectedProfileId, applyToCluster) }
            ) { Text("Save Correction") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddParticipantDialog(
    voiceProfiles: List<VoiceProfileEntity>,
    onDismiss: () -> Unit,
    onAdd: (name: String, org: String, desig: String, profileId: String?, isPrincipal: Boolean) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var org by remember { mutableStateOf("") }
    var desig by remember { mutableStateOf("") }
    var profileId by remember { mutableStateOf<String?>(null) }
    var isPrincipal by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text("Add Meeting Participant") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (voiceProfiles.isNotEmpty()) {
                    Text("Pick enrolled contact or enter custom:", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        voiceProfiles.forEach { vp ->
                            FilterChip(
                                selected = profileId == vp.profileId,
                                onClick = {
                                    profileId = vp.profileId
                                    name = vp.displayName
                                    org = vp.organization
                                    desig = vp.designation
                                    isPrincipal = vp.isPrincipal
                                },
                                label = { Text(vp.displayName, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }
                OutlinedTextField(value = name, onValueChange = { name = it; profileId = null }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = org, onValueChange = { org = it }, label = { Text("Organization (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = desig, onValueChange = { desig = it }, label = { Text("Designation / Role (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = name.trim().isNotEmpty(), onClick = { onAdd(name, org, desig, profileId, isPrincipal) }) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun VoiceProfilesScreen(
    onBack: () -> Unit,
    onOpenModelManager: () -> Unit,
    viewModel: MeetingIntelligenceViewModel = hiltViewModel()
) {
    val uiState by viewModel.voiceProfilesUiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showEnrollDialog by remember { mutableStateOf(false) }
    var confirmRevokeProfile by remember { mutableStateOf<VoiceProfileEntity?>(null) }

    BackHandler(onBack = onBack)

    LaunchedEffect(uiState.notice) {
        val msg = uiState.notice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearNotice()
    }

    Scaffold(
        containerColor = SecondMindColors.Canvas,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            GalleryTopBar(
                title = "Voice Profiles & Diarization",
                centered = false,
                leading = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = SecondMindColors.PrimaryInk)
                    }
                },
                trailing = {
                    SoftPillButton(
                        text = "Enroll",
                        icon = Icons.Default.Add,
                        compact = true,
                        containerColor = SecondMindColors.PrimaryInk,
                        contentColor = Color.White,
                        onClick = { showEnrollDialog = true }
                    )
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 10.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                MindSurfaceCard(
                    containerColor = SecondMindColors.EmeraldContainer,
                    borderColor = SecondMindColors.EmeraldPrivacy.copy(alpha = 0.28f)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = SecondMindColors.EmeraldPrivacy, modifier = Modifier.size(18.dp))
                        Text("Encrypted Biometric Voiceprints", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.EmeraldPrivacy)
                    }
                    Text(
                        "Voice embeddings are stored exclusively on this Android device, encrypted with Android Keystore AES-256-GCM. Uncertain matches never auto-force names.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.PrimaryInk
                    )
                }
            }

            item {
                MindSurfaceCard {
                    val activeDownload = uiState.speakerDownloads.values.firstOrNull { it.state.isActive }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Offline Speaker Models", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                            Text(
                                if (uiState.areSpeakerModelsInstalled) "Pyannote Segmentation 3.0 + 3D-Speaker CAM++ ready."
                                else "Needs Pyannote Segmentation (~7 MB) & 3D-Speaker CAM++ (~28 MB).",
                                style = MaterialTheme.typography.bodySmall,
                                color = SecondMindColors.SecondaryInk
                            )
                        }
                        StatusPill(
                            label = if (uiState.areSpeakerModelsInstalled) "Ready" else "Missing",
                            dotColor = if (uiState.areSpeakerModelsInstalled) SecondMindColors.EmeraldPrivacy else SecondMindColors.AmberHighlight,
                            containerColor = SecondMindColors.CardElevated
                        )
                    }
                    if (activeDownload != null) {
                        LinearProgressIndicator(
                            progress = { activeDownload.progressFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp)),
                            color = SecondMindColors.CyanAccent
                        )
                        Text(
                            "Downloading ${activeDownload.currentFileName} (${(activeDownload.progressFraction * 100).toInt()}%)…",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.CyanAccent
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!uiState.areSpeakerModelsInstalled) {
                            SoftPillButton(
                                text = "Download Speaker Models",
                                icon = Icons.Default.Download,
                                compact = true,
                                enabled = activeDownload == null,
                                containerColor = SecondMindColors.PrimaryInk,
                                contentColor = Color.White,
                                onClick = { viewModel.downloadSpeakerModels() }
                            )
                        }
                        SoftPillButton(text = "Model Manager", compact = true, onClick = onOpenModelManager)
                    }
                }
            }

            item {
                MindSurfaceCard {
                    var draftIdent by remember(uiState.settings.speakerIdentifiedThreshold) {
                        mutableFloatStateOf(uiState.settings.speakerIdentifiedThreshold)
                    }
                    var draftSugg by remember(uiState.settings.speakerSuggestedThreshold) {
                        mutableFloatStateOf(uiState.settings.speakerSuggestedThreshold)
                    }
                    Text("Matching Confidence Thresholds", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                    Text("Auto-Identify Threshold: ${"%.2f".format(draftIdent)}", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.PrimaryInk)
                    Slider(
                        value = draftIdent,
                        onValueChange = { draftIdent = it },
                        onValueChangeFinished = { viewModel.setSpeakerThresholds(draftIdent, draftSugg) },
                        valueRange = 0.58f..0.90f
                    )
                    Text("Suggest Threshold: ${"%.2f".format(draftSugg)}", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.PrimaryInk)
                    Slider(
                        value = draftSugg,
                        onValueChange = { draftSugg = it },
                        onValueChangeFinished = { viewModel.setSpeakerThresholds(draftIdent, draftSugg) },
                        valueRange = 0.42f..0.78f
                    )
                }
            }

            item {
                GallerySectionLabel("Enrolled Voice Profiles (${uiState.profiles.size})")
            }

            if (uiState.profiles.isEmpty()) {
                item {
                    MindSurfaceCard {
                        Text("No voice profiles enrolled yet.", fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                        Text(
                            "Enroll yourself (Principal) and key colleagues or founders so multi-speaker meetings attribute statements accurately.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                        SoftPillButton(
                            text = "Enroll First Voice Profile",
                            icon = Icons.Default.RecordVoiceOver,
                            compact = true,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            onClick = { showEnrollDialog = true }
                        )
                    }
                }
            } else {
                items(uiState.profiles, key = { it.profileId }) { profile ->
                    MindSurfaceCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(profile.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                                    if (profile.isPrincipal) {
                                        StatusPill(label = "Principal", dotColor = SecondMindColors.HeroCoral, containerColor = SecondMindColors.HeroCoralSoft)
                                    }
                                }
                                val subtitle = listOf(profile.designation, profile.organization).filter { it.isNotBlank() }.joinToString(" • ")
                                if (subtitle.isNotBlank()) {
                                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = SecondMindColors.SecondaryInk)
                                }
                                Text(
                                    "${profile.sampleCount} sample(s) (${profile.totalEnrollmentAudioMs / 1000L}s) • ${formatHumanEnum(profile.consentStatus.name)} • ${formatHumanEnum(profile.verificationStatus.name)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SecondMindColors.MutedText
                                )
                            }
                            IconButton(onClick = { confirmRevokeProfile = profile }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Revoke & delete", tint = SecondMindColors.CoralAlert)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEnrollDialog) {
        EnrollVoiceProfileDialog(
            uiState = uiState,
            onRecordSample = viewModel::recordEnrollmentSample,
            onClearSamples = viewModel::clearRecordedEnrollmentSamples,
            onEnrollRecorded = { name, org, desig, isPrincipal, consent ->
                viewModel.enrollProfileFromRecordedSamples(name, org, desig, isPrincipal, consent) {
                    showEnrollDialog = false
                }
            },
            onEnrollFromClip = { name, org, desig, isPrincipal, consent, segId ->
                viewModel.enrollProfileFromExistingClip(name, org, desig, isPrincipal, consent, segId) {
                    showEnrollDialog = false
                }
            },
            onDownloadModels = viewModel::downloadSpeakerModels,
            onDismiss = {
                viewModel.clearRecordedEnrollmentSamples()
                showEnrollDialog = false
            }
        )
    }

    confirmRevokeProfile?.let { profile ->
        AlertDialog(
            onDismissRequest = { confirmRevokeProfile = null },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Revoke ${profile.displayName}'s voice profile?") },
            text = { Text("This permanently deletes the encrypted voiceprint embedding from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.revokeAndDeleteVoiceProfile(profile.profileId)
                    confirmRevokeProfile = null
                }) { Text("Revoke & Delete", color = SecondMindColors.CoralAlert) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRevokeProfile = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun EnrollVoiceProfileDialog(
    uiState: VoiceProfilesUiState,
    onRecordSample: () -> Unit,
    onClearSamples: () -> Unit,
    onEnrollRecorded: (name: String, org: String, desig: String, isPrincipal: Boolean, consent: Boolean) -> Unit,
    onEnrollFromClip: (name: String, org: String, desig: String, isPrincipal: Boolean, consent: Boolean, segId: String) -> Unit,
    onDownloadModels: () -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var org by remember { mutableStateOf("") }
    var desig by remember { mutableStateOf("") }
    var isPrincipal by remember { mutableStateOf(false) }
    var consentConfirmed by remember { mutableStateOf(false) }
    var selectedClipId by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text("Enroll Voice Profile") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!uiState.canEmbedVoices) {
                    Text(
                        "Download the 3D-Speaker embedding model (~28 MB) first to compute biometric voiceprints.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.CoralAlert
                    )
                    SoftPillButton(
                        text = "Download Speaker Models",
                        icon = Icons.Default.Download,
                        compact = true,
                        onClick = onDownloadModels
                    )
                }

                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Full Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = org, onValueChange = { org = it }, label = { Text("Organization") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = desig, onValueChange = { desig = it }, label = { Text("Designation / Role") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { isPrincipal = !isPrincipal }
                ) {
                    Checkbox(checked = isPrincipal, onCheckedChange = { isPrincipal = it })
                    Text("This is my voice (Principal)", style = MaterialTheme.typography.bodySmall)
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { consentConfirmed = !consentConfirmed }
                ) {
                    Checkbox(checked = consentConfirmed, onCheckedChange = { consentConfirmed = it })
                    Text(
                        "Biometric consent recorded — speaker consented to on-device voiceprint storage.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)

                Text(
                    "Option A: Record live 5-second voice sample(s) (${uiState.recordedSampleCount} recorded)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (uiState.isRecordingSample) {
                    val rec = uiState.recordingState
                    val frac = (rec.elapsedMs.toFloat() / rec.targetDurationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth(), color = SecondMindColors.HeroCoral)
                    Text(
                        "Listening… ${rec.elapsedMs / 1000L}s / ${rec.targetDurationMs / 1000L}s",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.HeroCoral
                    )
                }
                val micContext = androidx.compose.ui.platform.LocalContext.current
                val micPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                    contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) onRecordSample()
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoftPillButton(
                        text = if (uiState.isRecordingSample) "Recording…" else "Record 5s Sample",
                        icon = Icons.Default.Mic,
                        compact = true,
                        enabled = uiState.canEmbedVoices && !uiState.isRecordingSample && !uiState.isEnrolling,
                        containerColor = SecondMindColors.HeroCoral,
                        contentColor = Color.White,
                        onClick = {
                            val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(
                                micContext,
                                android.Manifest.permission.RECORD_AUDIO
                            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                            if (hasMic) {
                                onRecordSample()
                            } else {
                                micPermLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    )
                    if (uiState.recordedSampleCount > 0) {
                        TextButton(onClick = onClearSamples) { Text("Clear") }
                    }
                }

                if (uiState.recordedSampleCount == 0 && uiState.availableAudioClips.isNotEmpty()) {
                    HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)
                    Text(
                        "Option B: Enroll from an existing saved clip",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    uiState.availableAudioClips.take(5).forEach { item ->
                        val seg = item.segment
                        val selected = selectedClipId == seg.segmentId
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) SecondMindColors.BlueSoftContainer else SecondMindColors.CardElevated,
                            border = BorderStroke(1.dp, if (selected) SecondMindColors.CyanAccent else Color.Transparent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedClipId = seg.segmentId }
                        ) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (selected) Icons.Default.Check else Icons.Default.GraphicEq,
                                    contentDescription = null,
                                    tint = if (selected) SecondMindColors.CyanAccent else SecondMindColors.MutedText,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "#${seg.sequenceNumber} (${seg.durationMs / 1000L}s) — ${item.transcript?.text?.take(42) ?: "Audio clip"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                if (uiState.isEnrolling) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            val canSave = name.trim().isNotEmpty() &&
                consentConfirmed &&
                uiState.canEmbedVoices &&
                !uiState.isEnrolling &&
                !uiState.isRecordingSample &&
                (uiState.recordedSampleCount > 0 || selectedClipId != null)
            TextButton(
                enabled = canSave,
                onClick = {
                    if (uiState.recordedSampleCount > 0) {
                        onEnrollRecorded(name, org, desig, isPrincipal, consentConfirmed)
                    } else if (selectedClipId != null) {
                        onEnrollFromClip(name, org, desig, isPrincipal, consentConfirmed, selectedClipId!!)
                    }
                }
            ) { Text("Save Profile") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

private fun formatRelativeMmSs(ms: Long): String {
    val safeSec = (ms.coerceAtLeast(0L)) / 1000L
    val mins = safeSec / 60L
    val secs = safeSec % 60L
    return "%02d:%02d".format(mins, secs)
}
