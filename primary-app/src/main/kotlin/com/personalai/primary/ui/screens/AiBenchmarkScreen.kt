package com.personalai.primary.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personalai.primary.ai.benchmark.AiBenchmarkReport
import com.personalai.primary.ai.contracts.AsrBackendId
import com.personalai.primary.ai.contracts.EmbeddingBackendId
import com.personalai.primary.ai.models.LocalModelScanner
import com.personalai.primary.ai.models.ModelCategory
import com.personalai.primary.ui.theme.SecondMindColors
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiBenchmarkScreen(
    onBack: () -> Unit,
    viewModel: AiBenchmarkViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val chipColors = galleryFilterChipColors(onWhiteCard = true)

    BackHandler(onBack = onBack)

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            viewModel.importTestAudio(uri)
        }
    }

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
                title = "AI Benchmark Lab",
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
                    IconButton(onClick = viewModel::refreshAll) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = SecondMindColors.PrimaryInk)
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
            // Audio Sample Selection
            item {
                GallerySectionLabel("1. Test Audio Sample (Hinglish WAV)")
                MindSurfaceCard {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = uiState.selectedAudioPath == null,
                            onClick = { viewModel.selectAudioFile(null) },
                            colors = chipColors,
                            border = null,
                            shape = RoundedCornerShape(50),
                            label = { Text("Synthetic 4s Sample") }
                        )
                        uiState.testAudioFiles.forEach { file ->
                            FilterChip(
                                selected = uiState.selectedAudioPath == file.absolutePath,
                                onClick = { viewModel.selectAudioFile(file.absolutePath) },
                                colors = chipColors,
                                border = null,
                                shape = RoundedCornerShape(50),
                                label = { Text("${file.name} (${file.length() / 1024}KB)") }
                            )
                        }
                    }
                    SoftPillButton(
                        text = "Import Local .WAV Test File",
                        icon = Icons.Default.UploadFile,
                        compact = true,
                        containerColor = SecondMindColors.CardElevated,
                        onClick = { audioPickerLauncher.launch(arrayOf("audio/*")) }
                    )
                }
            }

            // Matrix Selection
            item {
                GallerySectionLabel("2. Matrix: [ASR] x [LLM] x [Embeddings]")
                MindSurfaceCard {
                    Text("ASR Backend (CPU / QNN)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        AsrBackendId.entries.forEach { backend ->
                            FilterChip(
                                selected = uiState.selectedAsrBackend == backend,
                                onClick = { viewModel.selectAsrBackend(backend) },
                                colors = chipColors,
                                border = null,
                                shape = RoundedCornerShape(50),
                                label = { Text(backend.displayName) }
                            )
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)

                    Text("LLM Model (.litertlm)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LocalModelScanner.CATALOG.filter { it.category == ModelCategory.LLM }.forEach { spec ->
                            val isPresent = uiState.models.firstOrNull { it.spec.id == spec.id }?.isPresent == true
                            FilterChip(
                                selected = uiState.selectedLlmModelId == spec.id,
                                onClick = { viewModel.selectLlmModel(spec.id) },
                                colors = chipColors,
                                border = null,
                                shape = RoundedCornerShape(50),
                                label = { Text(if (isPresent) spec.displayName else "${spec.displayName} (Missing)") }
                            )
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)

                    Text("Embedding Model (Full-Day RAG)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        EmbeddingBackendId.entries.forEach { emb ->
                            FilterChip(
                                selected = uiState.selectedEmbeddingBackend == emb,
                                onClick = { viewModel.selectEmbeddingBackend(emb) },
                                colors = chipColors,
                                border = null,
                                shape = RoundedCornerShape(50),
                                label = { Text(emb.displayName) }
                            )
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)

                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Multi-Token Prediction (MTP)", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = uiState.enableMtp, onCheckedChange = viewModel::setEnableMtp)
                    }

                    Text("Thinking Token Budget", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.SecondaryInk)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0, 512, 1024).forEach { budget ->
                            FilterChip(
                                selected = uiState.thinkingBudget == budget,
                                onClick = { viewModel.setThinkingBudget(budget) },
                                colors = chipColors,
                                border = null,
                                shape = RoundedCornerShape(50),
                                label = { Text(if (budget == 0) "0 (Fast JSON)" else "$budget tok") }
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SoftPillButton(
                            text = if (uiState.isRunningBenchmark) "Running Benchmark..." else "Run Matrix Benchmark",
                            icon = Icons.Default.PlayArrow,
                            enabled = !uiState.isRunningBenchmark,
                            containerColor = SecondMindColors.HeroCoral,
                            contentColor = Color.White,
                            onClick = viewModel::runBenchmark,
                            modifier = Modifier.weight(1f)
                        )
                        if (uiState.isRunningBenchmark) {
                            SoftPillButton(
                                text = "Stop",
                                icon = Icons.Default.Stop,
                                containerColor = SecondMindColors.HeroCoralSoft,
                                contentColor = SecondMindColors.CoralAlert,
                                onClick = viewModel::stopBenchmark
                            )
                        }
                    }

                    if (uiState.isRunningBenchmark || uiState.benchmarkStageText.isNotBlank()) {
                        if (uiState.isRunningBenchmark) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        Text(
                            uiState.benchmarkStageText,
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.CyanAccent
                        )
                    }
                }
            }

            uiState.latestReport?.let { report ->
                item {
                    BenchmarkReportCards(report = report)
                }
            }

            if (uiState.savedReports.isNotEmpty()) {
                item {
                    GallerySectionLabel("Saved JSON / CSV Reports")
                }
                items(uiState.savedReports, key = { it.file.absolutePath }) { saved ->
                    MindSurfaceCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(saved.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${saved.sizeBytes} bytes • ${saved.file.absolutePath}", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText, maxLines = 2)
                            }
                            IconButton(onClick = { viewModel.deleteReport(saved.file) }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = SecondMindColors.CoralAlert)
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun BenchmarkReportCards(report: AiBenchmarkReport) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GallerySectionLabel("Latest Report (${report.runId} • ${report.totalDurationMs} ms)")

        // System Card
        MindSurfaceCard(
            containerColor = if (report.system.peakTotalPssMb <= 3_800) SecondMindColors.EmeraldContainer else SecondMindColors.AmberContainer
        ) {
            Text("System Resources", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Profile: ${report.system.activeProfileLabel}\n" +
                    "Baseline PSS: ${report.system.baselinePssMb} MB → Peak Total PSS: ${report.system.peakTotalPssMb} MB (3800 MB cap)\n" +
                    "Battery: ${report.system.batteryStartPct}% → ${report.system.batteryEndPct}% (delta ${report.system.batteryDeltaPct}%)\n" +
                    "Thermal: ${report.system.thermalBeforeLabel} (${report.system.thermalBefore}) → ${report.system.thermalAfterLabel} (${report.system.thermalAfter})",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
        }

        // ASR Card
        MindSurfaceCard {
            Text("ASR: ${report.asr.backendId}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "RTF: ${"%.3f".format(report.asr.rtf)} • Inference: ${report.asr.inferenceMs} ms for ${report.asr.audioDurationMs} ms audio\n" +
                    "Chunk Latencies: ${report.asr.chunkLatenciesMs.joinToString(", ") { "${it}ms" }}\n" +
                    "Language: ${report.asr.detectedLanguage} • Script: ${report.asr.scriptMetadata}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            report.asr.error?.let {
                Text("ASR Error: $it", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CoralAlert)
            }
            if (report.asr.rawTranscript.isNotBlank()) {
                Text("Transcript: ${report.asr.rawTranscript}", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.PrimaryInk)
            }
        }

        // LLM Card
        MindSurfaceCard {
            Text("LLM: ${report.llm.modelId}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Cold-Start: ${report.llm.coldStartLoadMs} ms • TTFT: ${report.llm.ttftMs} ms\n" +
                    "Prefill: ${"%.1f".format(report.llm.prefillTokensPerSec)} tok/s • Decode: ${"%.1f".format(report.llm.decodeTokensPerSec)} tok/s (${report.llm.outputTokens} tok)\n" +
                    "JSON Valid: ${report.llm.validJson} • Schema Complete: ${report.llm.schemaComplete} (${(report.llm.schemaValidityRate * 100).toInt()}%)",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            report.llm.error?.let {
                Text("LLM Error: $it", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CoralAlert)
            }
            Text(
                "Topics: ${report.llm.extractedTopics.joinToString()} | People: ${report.llm.extractedPeople.joinToString()}\n" +
                    "Decisions: ${report.llm.extractedDecisions.joinToString()} | Actions: ${report.llm.extractedActionItems.joinToString()}",
                style = MaterialTheme.typography.bodySmall,
                color = SecondMindColors.SecondaryInk
            )
            report.llm.toolCallSample?.let { tc ->
                Text("Action Tool Call: $tc", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CyanAccent)
            }
        }

        // RAG Card
        MindSurfaceCard {
            Text("RAG: ${report.rag.embeddingBackendId}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Embed Load: ${report.rag.embeddingLoadMs} ms • Chunks: ${report.rag.chunkCount} • Avg Chunk Latency: ${"%.1f".format(report.rag.avgEmbedLatencyMs)} ms",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            report.rag.error?.let {
                Text("RAG Error: $it", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CoralAlert)
            }
            report.rag.queries.forEach { q ->
                Text("Q: ${q.query}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                q.top3ChunkSnippets.forEachIndexed { idx, snippet ->
                    val score = q.top3Scores.getOrNull(idx) ?: 0f
                    Text(
                        "  #${idx + 1} (${"%.3f".format(score)}): ${snippet.take(100)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SecondMindColors.SecondaryInk
                    )
                }
            }
        }

        MindSurfaceCard {
            Text("Exported Report Paths", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("JSON: ${report.jsonReportPath.orEmpty()}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
            Text("CSV: ${report.csvReportPath.orEmpty()}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
        }
    }
}
