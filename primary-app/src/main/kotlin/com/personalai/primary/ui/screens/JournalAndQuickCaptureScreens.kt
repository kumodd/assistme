package com.personalai.primary.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.personalai.primary.audio.AudioPlaybackHelper
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CommitmentEntity
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.DecisionEntity
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.SegmentWithTranscript
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.ui.theme.SecondMindColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

data class JournalSessionEntryUi(
    val session: ConversationSessionEntity,
    val segments: List<SegmentWithTranscript>,
    val stitchedTranscript: String,
    val totalDurationMs: Long,
    val commitments: List<CommitmentEntity>,
    val decisions: List<DecisionEntity>,
    val isFromIphone: Boolean
)

data class JournalHubUiState(
    val entries: List<JournalSessionEntryUi> = emptyList(),
    val playingSegmentId: String? = null,
    val filter: String = "ALL",
    val searchQuery: String = ""
)

@HiltViewModel
class JournalHubViewModel @Inject constructor(
    executiveDao: ExecutiveIntelligenceDao,
    syncedContentDao: SyncedContentDao,
    private val audioPlaybackHelper: AudioPlaybackHelper
) : ViewModel() {
    val playbackProgressFlow: StateFlow<Float> = audioPlaybackHelper.playbackProgress

    private val _filter = MutableStateFlow("ALL")
    private val _searchQuery = MutableStateFlow("")

    val uiState: StateFlow<JournalHubUiState> = combine(
        executiveDao.observeSessionsByMode(CaptureMode.VOICE_JOURNAL, 60),
        executiveDao.observeSessionsByMode(CaptureMode.QUICK_CAPTURE, 60),
        syncedContentDao.observeSegmentsWithTranscripts(500),
        executiveDao.observeCommitments(400),
        executiveDao.observeDecisions(400),
        audioPlaybackHelper.playingSegmentId,
        _filter,
        _searchQuery
    ) { vals ->
        @Suppress("UNCHECKED_CAST")
        val vjList = vals[0] as List<ConversationSessionEntity>
        @Suppress("UNCHECKED_CAST")
        val qcList = vals[1] as List<ConversationSessionEntity>
        @Suppress("UNCHECKED_CAST")
        val allSegs = vals[2] as List<SegmentWithTranscript>
        @Suppress("UNCHECKED_CAST")
        val commitments = vals[3] as List<CommitmentEntity>
        @Suppress("UNCHECKED_CAST")
        val decisions = vals[4] as List<DecisionEntity>
        val playingId = vals[5] as String?
        val filter = vals[6] as String
        val query = (vals[7] as String).trim()

        val segsBySession = allSegs.groupBy { it.segment.sessionId }
        val commBySession = commitments.groupBy { it.sessionId }
        val decBySession = decisions.groupBy { it.sessionId }

        val merged = (vjList + qcList)
            .distinctBy { it.sessionId }
            .sortedByDescending { it.updatedAtMs }
            .map { sess ->
                val segs = segsBySession[sess.sessionId].orEmpty().sortedBy { it.segment.sequenceNumber }
                val stitched = segs.mapNotNull { it.transcript?.text?.trim() }
                    .filter { it.isNotEmpty() && it != "[Inaudible / No Speech Text]" }
                    .joinToString(" ")
                val durMs = segs.sumOf { it.segment.durationMs }
                val isIphone = sess.captureDevice.equals("IPHONE", ignoreCase = true) ||
                    sess.sourceDeviceId.startsWith("iphone", ignoreCase = true) ||
                    sess.sessionId.startsWith("ip_")
                JournalSessionEntryUi(
                    session = sess,
                    segments = segs,
                    stitchedTranscript = stitched,
                    totalDurationMs = durMs,
                    commitments = commBySession[sess.sessionId].orEmpty(),
                    decisions = decBySession[sess.sessionId].orEmpty(),
                    isFromIphone = isIphone
                )
            }
            .filter { item ->
                val filterOk = when (filter) {
                    "VOICE_JOURNAL" -> item.session.captureMode == CaptureMode.VOICE_JOURNAL
                    "QUICK_CAPTURE" -> item.session.captureMode == CaptureMode.QUICK_CAPTURE
                    "IPHONE" -> item.isFromIphone
                    "HISTORICAL" -> !item.isFromIphone
                    else -> true
                }
                val queryOk = query.isEmpty() ||
                    item.session.title.contains(query, ignoreCase = true) ||
                    item.session.userContext.contains(query, ignoreCase = true) ||
                    item.stitchedTranscript.contains(query, ignoreCase = true)
                filterOk && queryOk
            }

        JournalHubUiState(
            entries = merged,
            playingSegmentId = playingId,
            filter = filter,
            searchQuery = query
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), JournalHubUiState())

    fun setFilter(filter: String) {
        _filter.value = filter
    }

    fun setSearchQuery(q: String) {
        _searchQuery.value = q
    }

    fun toggleAudioPlayback(segment: SyncedSegmentEntity) {
        audioPlaybackHelper.togglePlayback(segment)
    }
}

@Composable
fun JournalHubScreen(
    onBack: () -> Unit = {},
    onOpenDetail: (String) -> Unit,
    onAskAboutContext: (String) -> Unit = {},
    showTopBar: Boolean = true,
    viewModel: JournalHubViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val dateFmt = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }
    val chipColors = galleryFilterChipColors(onWhiteCard = false)

    if (showTopBar) {
        BackHandler(onBack = onBack)
    }

    val content: @Composable (PaddingValues) -> Unit = { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                MindSurfaceCard(
                    containerColor = SecondMindColors.BlueSoftContainer.copy(alpha = 0.7f),
                    borderColor = SecondMindColors.CyanAccent.copy(alpha = 0.25f)
                ) {
                    Text(
                        "iPhone Voice Journal & Quick Capture Inbox",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.PrimaryInk
                    )
                    Text(
                        "Voice Journals and Quick Captures record on iPhone mic even while Android continues capturing Ambient or Meeting audio independently, then sync over encrypted Bluetooth.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = viewModel::setSearchQuery,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(50),
                    colors = galleryTextFieldColors(),
                    placeholder = { Text("Search journals, contexts, or transcripts...", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (uiState.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.setSearchQuery("") }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true
                )
            }

            item {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "ALL" to "All (${uiState.entries.size})",
                        "VOICE_JOURNAL" to "Voice Journals",
                        "QUICK_CAPTURE" to "Quick Captures",
                        "IPHONE" to "Synced from iPhone",
                        "HISTORICAL" to "Historical"
                    ).forEach { (key, label) ->
                        FilterChip(
                            selected = uiState.filter == key,
                            onClick = { viewModel.setFilter(key) },
                            colors = chipColors,
                            border = null,
                            shape = RoundedCornerShape(50),
                            label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                        )
                    }
                }
            }

            if (uiState.entries.isEmpty()) {
                item {
                    MindSurfaceCard {
                        Text(
                            "No Voice Journals or Quick Captures yet.",
                            fontWeight = FontWeight.SemiBold,
                            color = SecondMindColors.PrimaryInk
                        )
                        Text(
                            "Record Voice Journal or Quick Capture on your iPhone Companion — synced sessions automatically appear here with full transcripts and extracted tasks/commitments.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                    }
                }
            } else {
                items(uiState.entries, key = { it.session.sessionId }) { entry ->
                    val s = entry.session
                    val title = s.title.ifBlank { s.userContext.ifBlank { s.captureMode.displayName } }
                    val originText = if (entry.isFromIphone) "iPhone" else "Historical"

                    MindSurfaceCard(
                        modifier = Modifier.clickable { onOpenDetail(s.sessionId) }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusPill(
                                    label = s.captureMode.displayName,
                                    dotColor = if (s.captureMode == CaptureMode.VOICE_JOURNAL) SecondMindColors.HeroCoral else SecondMindColors.CyanAccent,
                                    containerColor = if (s.captureMode == CaptureMode.VOICE_JOURNAL) SecondMindColors.HeroCoralSoft else SecondMindColors.BlueSoftContainer
                                )
                                StatusPill(
                                    label = originText,
                                    dotColor = if (entry.isFromIphone) SecondMindColors.EmeraldPrivacy else SecondMindColors.MutedText,
                                    containerColor = SecondMindColors.CardElevated
                                )
                            }
                            Text(
                                text = dateFmt.format(Date(s.updatedAtMs)),
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.MutedText
                            )
                        }

                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = SecondMindColors.PrimaryInk,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (s.userContext.isNotBlank() && s.userContext != title) {
                            Text(
                                text = "Context: ${s.userContext}",
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.SecondaryInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (entry.stitchedTranscript.isNotBlank()) {
                            Text(
                                text = entry.stitchedTranscript,
                                style = MaterialTheme.typography.bodySmall,
                                color = SecondMindColors.PrimaryInk,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Text(
                                text = "${entry.segments.size} audio clip(s) • ${formatDurationFriendly(entry.totalDurationMs / 1000)} • ${formatHumanEnum(s.processingState)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = SecondMindColors.MutedText
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = listOfNotNull(
                                    "${entry.segments.size} clip(s)",
                                    "${entry.commitments.size} commitment(s)".takeIf { entry.commitments.isNotEmpty() },
                                    "${entry.decisions.size} decision(s)".takeIf { entry.decisions.isNotEmpty() }
                                ).joinToString(" • "),
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.MutedText
                            )
                            Text(
                                "Open Note",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = SecondMindColors.CyanAccent
                            )
                        }
                    }
                }
            }
        }
    }

    if (showTopBar) {
        Scaffold(
            containerColor = SecondMindColors.Canvas,
            topBar = {
                GalleryTopBar(
                    title = "Journals & Captures",
                    centered = false,
                    leading = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = SecondMindColors.PrimaryInk
                            )
                        }
                    }
                )
            }
        ) { innerPadding ->
            content(innerPadding)
        }
    } else {
        content(PaddingValues(0.dp))
    }
}

@Composable
fun JournalDetailScreen(
    sessionId: String,
    onBack: () -> Unit,
    onAskAboutContext: (String) -> Unit,
    viewModel: JournalHubViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val entry = remember(uiState.entries, sessionId) {
        uiState.entries.firstOrNull { it.session.sessionId == sessionId }
    }
    val dateFmt = remember { SimpleDateFormat("MMM dd, yyyy • HH:mm", Locale.getDefault()) }

    BackHandler(onBack = onBack)

    Scaffold(
        containerColor = SecondMindColors.Canvas,
        topBar = {
            GalleryTopBar(
                title = entry?.session?.title?.ifBlank { entry.session.captureMode.displayName } ?: "Voice Note",
                centered = false,
                leading = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = SecondMindColors.PrimaryInk
                        )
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
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (entry == null) {
                item {
                    MindSurfaceCard {
                        Text("Loading voice note...", color = SecondMindColors.SecondaryInk)
                    }
                }
                return@LazyColumn
            }

            val s = entry.session
            item {
                MindSurfaceCard {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill(
                            label = s.captureMode.displayName,
                            dotColor = SecondMindColors.HeroCoral,
                            containerColor = SecondMindColors.HeroCoralSoft
                        )
                        StatusPill(
                            label = if (entry.isFromIphone) "iPhone Mic" else "Historical",
                            dotColor = SecondMindColors.EmeraldPrivacy,
                            containerColor = SecondMindColors.EmeraldContainer
                        )
                    }
                    Text(
                        text = dateFmt.format(Date(s.createdAtMs)),
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.MutedText
                    )
                    if (s.userContext.isNotBlank()) {
                        Text(
                            text = "Note Context: ${s.userContext}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = SecondMindColors.SecondaryInk
                        )
                    }
                    Text(
                        text = "Speaker: Principal • Transfer: ${formatHumanEnum(s.transferState)} • Processing: ${formatHumanEnum(s.processingState)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.SecondaryInk
                    )

                    if (entry.stitchedTranscript.isNotBlank()) {
                        SoftPillButton(
                            text = "Ask Sunbo About This Note",
                            icon = Icons.Default.AutoAwesome,
                            containerColor = SecondMindColors.BlueSoftContainer,
                            contentColor = SecondMindColors.PrimaryInk,
                            onClick = {
                                onAskAboutContext("Regarding my ${s.captureMode.displayName.lowercase()} \"${s.title.ifBlank { s.userContext.ifBlank { "note" } }}\": list any commitments, tasks, and decisions.")
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (entry.stitchedTranscript.isNotBlank()) {
                item {
                    GallerySectionLabel("Transcript")
                    MindSurfaceCard {
                        SelectionContainer {
                            Text(
                                text = entry.stitchedTranscript,
                                style = MaterialTheme.typography.bodyMedium,
                                color = SecondMindColors.PrimaryInk
                            )
                        }
                    }
                }
            }

            if (entry.commitments.isNotEmpty() || entry.decisions.isNotEmpty()) {
                item {
                    GallerySectionLabel("Extracted Commitments & Decisions")
                    MindSurfaceCard {
                        entry.commitments.forEach { c ->
                            Text(
                                text = "• [${c.ownerRole.name}] ${c.actionText}${c.dueLabel?.let { " (Due: $it)" }.orEmpty()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = SecondMindColors.PrimaryInk
                            )
                        }
                        entry.decisions.forEach { d ->
                            Text(
                                text = "• [Decision] ${d.title}: ${d.description}",
                                style = MaterialTheme.typography.bodySmall,
                                color = SecondMindColors.CyanAccent
                            )
                        }
                    }
                }
            }

            item { GallerySectionLabel("Audio Segments (${entry.segments.size})") }
            items(entry.segments, key = { it.segment.segmentId }) { item ->
                val seg = item.segment
                val tr = item.transcript
                val isPlaying = uiState.playingSegmentId == seg.segmentId

                MindSurfaceCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Clip #${seg.sequenceNumber} • ${"%.1f".format(seg.durationMs / 1000.0)}s",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = SecondMindColors.CyanAccent
                        )
                        StatusPill(
                            label = if (seg.audioDeleted) "Pruned" else formatHumanEnum(seg.asrStatus.name),
                            dotColor = if (seg.asrStatus == AsrProcessingStatus.FAILED) SecondMindColors.CoralAlert else SecondMindColors.EmeraldPrivacy,
                            containerColor = SecondMindColors.CardElevated
                        )
                    }
                    tr?.let {
                        Text(it.text, style = MaterialTheme.typography.bodySmall, color = SecondMindColors.PrimaryInk)
                    }
                    if (isPlaying) {
                        val prog by viewModel.playbackProgressFlow.collectAsStateWithLifecycle()
                        LinearProgressIndicator(
                            progress = { prog.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = SecondMindColors.HeroCoral,
                            trackColor = SecondMindColors.HeroCoralSoft
                        )
                    }
                    if (!seg.audioDeleted) {
                        SoftPillButton(
                            text = if (isPlaying) "Stop Playback" else "Play Audio",
                            icon = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                            compact = true,
                            containerColor = if (isPlaying) SecondMindColors.HeroCoralSoft else SecondMindColors.CardElevated,
                            contentColor = if (isPlaying) SecondMindColors.HeroCoral else SecondMindColors.PrimaryInk,
                            onClick = { viewModel.toggleAudioPlayback(seg) }
                        )
                    }
                }
            }
        }
    }
}
