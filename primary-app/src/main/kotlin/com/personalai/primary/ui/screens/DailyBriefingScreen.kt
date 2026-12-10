package com.personalai.primary.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personalai.primary.ui.theme.SecondMindColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DailyBriefingScreen(
    onBack: () -> Unit,
    onOpenExecutiveHub: (Int) -> Unit,
    onOpenExecutiveDirectory: () -> Unit,
    onOpenMeetingDetail: (String) -> Unit,
    onAskAboutContext: (String) -> Unit,
    viewModel: DailyBriefingViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val report = uiState.report
    val context = LocalContext.current
    val snackbarHostState = androidx.compose.runtime.remember { SnackbarHostState() }
    val dateFmt = androidx.compose.runtime.remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }

    BackHandler { onBack() }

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
                title = "Daily Executive Briefing",
                centered = false,
                leading = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = SecondMindColors.PrimaryInk)
                    }
                },
                trailing = {
                    IconButton(onClick = { copyBriefing(context, report.markdownBody) }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy Markdown", tint = SecondMindColors.PrimaryInk)
                    }
                    IconButton(onClick = { shareBriefing(context, "Daily Briefing — ${report.dateLabel}", report.markdownBody) }) {
                        Icon(Icons.Default.Share, contentDescription = "Share Briefing", tint = SecondMindColors.PrimaryInk)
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
            contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                MindSurfaceCard {
                    StarEyebrowBadge(label = "Evidence-backed • Zero fabricated urgency")
                    Text(
                        text = report.dateLabel,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.PrimaryInk
                    )
                    Text(
                        text = "${report.overdueItems.size} overdue • ${report.pendingCommitments.size} pending • ${report.unresolvedDecisions.size} open decisions • ${report.emergingRisks.size} risks",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                    if (uiState.isBackfilling || uiState.isPolishingWithAi) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SoftPillButton(
                            text = "Synthesize Narrative",
                            icon = Icons.Default.AutoAwesome,
                            compact = true,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            enabled = !uiState.isPolishingWithAi && report.hasAnyEvidence,
                            onClick = viewModel::synthesizeExecutiveNarrative
                        )
                        if (uiState.transcriptCount > 0) {
                            SoftPillButton(
                                text = "Backfill Transcripts (${uiState.transcriptCount})",
                                icon = Icons.Default.Sync,
                                compact = true,
                                enabled = !uiState.isBackfilling,
                                onClick = viewModel::backfillPastTranscripts
                            )
                        }
                    }
                }
            }

            uiState.aiSynthesis?.let { narrative ->
                item {
                    MindSurfaceCard(borderColor = SecondMindColors.CyanAccent.copy(alpha = 0.35f)) {
                        StatusPill(
                            label = "On-Device AI Synthesis",
                            dotColor = SecondMindColors.CyanAccent,
                            containerColor = SecondMindColors.BlueSoftContainer
                        )
                        MarkdownText(
                            text = narrative,
                            style = MaterialTheme.typography.bodyMedium,
                            color = SecondMindColors.SecondaryInk
                        )
                    }
                }
            }

            if (!report.hasAnyEvidence) {
                item {
                    MindSurfaceCard {
                        Text(
                            text = "No executive records extracted yet",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = SecondMindColors.PrimaryInk
                        )
                        Text(
                            text = if (uiState.transcriptCount > 0) {
                                "Tap 'Backfill Transcripts' above to scan your ${uiState.transcriptCount} existing recordings locally for commitments, decisions, financials, people, and risks."
                            } else {
                                "Record a meeting, voice journal, or capture note to populate your offline daily briefing."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                    }
                }
            }

            if (report.topPriorities.isNotEmpty()) {
                item { GallerySectionLabel("Top Priorities") }
                items(report.topPriorities) { p ->
                    MindSurfaceCard(
                        borderColor = if (p.isUrgent) SecondMindColors.CoralAlert.copy(alpha = 0.4f) else SecondMindColors.HairlineBorder
                    ) {
                        StatusPill(
                            label = p.categoryLabel,
                            dotColor = if (p.isUrgent) SecondMindColors.CoralAlert else SecondMindColors.CyanAccent,
                            containerColor = if (p.isUrgent) SecondMindColors.HeroCoralSoft else SecondMindColors.BlueSoftContainer
                        )
                        Text(text = p.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                        Text(text = p.detail, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                    }
                }
            }

            if (report.overdueItems.isNotEmpty()) {
                item {
                    BriefingSectionHeader("Overdue Commitments (${report.overdueItems.size})") { onOpenExecutiveHub(0) }
                }
                items(report.overdueItems.take(6), key = { "over_${it.entity.commitmentId}" }) { c ->
                    MindSurfaceCard(borderColor = SecondMindColors.CoralAlert.copy(alpha = 0.4f)) {
                        Text(c.entity.actionText, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                        Text(
                            "${c.entity.ownerName}${c.entity.recipientName?.let { " -> $it" }.orEmpty()} • ${c.sourceTitle}",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText
                        )
                    }
                }
            }

            if (report.upcomingDeadlines.isNotEmpty()) {
                item {
                    BriefingSectionHeader("Upcoming Deadlines (${report.upcomingDeadlines.size})") { onOpenExecutiveHub(0) }
                }
                items(report.upcomingDeadlines.take(6), key = { "up_${it.entity.commitmentId}" }) { c ->
                    val dueText = c.entity.dueLabel ?: c.entity.dueAtMs?.let { dateFmt.format(Date(it)) }.orEmpty()
                    MindSurfaceCard {
                        Text("$dueText — ${c.entity.actionText}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = SecondMindColors.PrimaryInk)
                        Text(c.sourceTitle, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                    }
                }
            }

            if (report.pendingCommitments.isNotEmpty()) {
                item {
                    BriefingSectionHeader("Pending Commitments (${report.pendingCommitments.size})") { onOpenExecutiveHub(0) }
                }
                items(report.pendingCommitments.take(5), key = { "pend_${it.entity.commitmentId}" }) { c ->
                    MindSurfaceCard {
                        Text(c.entity.actionText, style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                        Text(
                            "${c.entity.ownerName}${c.entity.recipientName?.let { " -> $it" }.orEmpty()} • ${c.sourceTitle}",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText
                        )
                    }
                }
            }

            if (report.unresolvedDecisions.isNotEmpty()) {
                item {
                    BriefingSectionHeader("Unresolved Decisions (${report.unresolvedDecisions.size})") { onOpenExecutiveHub(1) }
                }
                items(report.unresolvedDecisions.take(5), key = { "dec_${it.entity.decisionId}" }) { d ->
                    MindSurfaceCard {
                        Text("[${formatHumanEnum(d.entity.status.name)}] ${d.entity.title}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = SecondMindColors.PrimaryInk)
                        Text(d.sourceTitle, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                    }
                }
            }

            if (report.peopleRequiringFollowUp.isNotEmpty()) {
                item {
                    BriefingSectionHeader("People Requiring Follow-Up (${report.peopleRequiringFollowUp.size})", onOpenExecutiveDirectory)
                }
                items(report.peopleRequiringFollowUp.take(5), key = { "fol_${it.person.personId}" }) { f ->
                    MindSurfaceCard {
                        Text(f.person.canonicalName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                        Text(
                            "${f.pendingCommitmentsCount} commitment(s) (${f.overdueCommitmentsCount} overdue) • ${f.openQuestionsCount} question(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = SecondMindColors.MutedText
                        )
                    }
                }
            }

            if (report.newOpportunities.isNotEmpty()) {
                item {
                    BriefingSectionHeader("Opportunities (${report.newOpportunities.size})") { onOpenExecutiveHub(2) }
                }
                items(report.newOpportunities.take(5), key = { "opp_${it.opportunity.opportunityId}" }) { deal ->
                    MindSurfaceCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(deal.opportunity.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk, modifier = Modifier.weight(1f))
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (deal.isExploratoryNotConfirmed) SecondMindColors.HeroCoralSoft else SecondMindColors.EmeraldContainer
                            ) {
                                Text(
                                    text = if (deal.isExploratoryNotConfirmed) "Exploratory" else "Committed",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (deal.isExploratoryNotConfirmed) SecondMindColors.HeroCoral else SecondMindColors.EmeraldPrivacy,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                        deal.opportunity.potentialValueText?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                        }
                    }
                }
            }

            if (report.emergingRisks.isNotEmpty()) {
                item {
                    BriefingSectionHeader("Emerging Risks (${report.emergingRisks.size})") { onOpenExecutiveHub(3) }
                }
                items(report.emergingRisks.take(5), key = { "risk_${it.entity.riskId}" }) { r ->
                    MindSurfaceCard {
                        Text("[${r.entity.severity.name}] ${r.entity.description}", style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
                        Text(r.sourceTitle, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                    }
                }
            }

            if (report.recentMeetings.isNotEmpty()) {
                item { GallerySectionLabel("Recent Meetings (48h)") }
                items(report.recentMeetings.take(4), key = { "mtg_${it.sessionId}" }) { mtg ->
                    MindSurfaceCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(mtg.title.ifBlank { "Untitled Meeting" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = SecondMindColors.PrimaryInk)
                                Text(dateFmt.format(Date(mtg.updatedAtMs)), style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                            }
                            SoftPillButton(text = "Open", compact = true, onClick = { onOpenMeetingDetail(mtg.sessionId) })
                        }
                    }
                }
            }

            if (report.hasAnyEvidence) {
                item {
                    SoftPillButton(
                        text = "Ask Sunbo to plan my day from this briefing",
                        icon = Icons.Default.AutoAwesome,
                        containerColor = SecondMindColors.BlueSoftContainer,
                        contentColor = SecondMindColors.CyanAccent,
                        onClick = { onAskAboutContext("Based on my pending commitments, deadlines, and unresolved decisions, what should I prioritize today?") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun BriefingSectionHeader(title: String, onOpen: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        GallerySectionLabel(title)
        Text(
            text = "Manage",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = SecondMindColors.CyanAccent,
            modifier = Modifier
                .clickable(onClick = onOpen)
                .padding(horizontal = 4.dp, vertical = 2.dp)
        )
    }
}

private fun copyBriefing(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Sunbo Daily Briefing", text))
}

private fun shareBriefing(context: Context, subject: String, body: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, body)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Share Briefing")) }
}
