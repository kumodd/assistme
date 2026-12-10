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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personalai.primary.data.db.CommitmentOwnerRole
import com.personalai.primary.data.db.CommitmentStatus
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionEntity
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.FinancialMetricType
import com.personalai.primary.data.db.FinancialRecordEntity
import com.personalai.primary.data.db.OpenQuestionEntity
import com.personalai.primary.data.db.OpportunityEntity
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.OpportunityType
import com.personalai.primary.data.db.RiskEntity
import com.personalai.primary.data.db.RiskSeverity
import com.personalai.primary.data.db.StatementKind
import com.personalai.primary.data.db.VerificationStatus
import com.personalai.primary.executive.BusinessIntelligenceSnapshot
import com.personalai.primary.executive.CommitmentTrackerSnapshot
import com.personalai.primary.executive.DecisionRegistrySnapshot
import com.personalai.primary.executive.EnrichedCommitmentItem
import com.personalai.primary.executive.EnrichedDecisionItem
import com.personalai.primary.executive.EnrichedFinancialItem
import com.personalai.primary.executive.EnrichedQuestionItem
import com.personalai.primary.executive.EnrichedRiskItem
import com.personalai.primary.executive.InvestmentDealCluster
import com.personalai.primary.executive.InvestmentIntelligenceSnapshot
import com.personalai.primary.executive.RelationshipFollowUpPulse
import com.personalai.primary.ui.theme.SecondMindColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ExecutiveIntelligenceHubScreen(
    initialTab: Int = 0,
    onBack: () -> Unit,
    onOpenMeetingDetail: (String) -> Unit,
    onOpenExecutiveDirectory: () -> Unit,
    onAskAboutContext: (String) -> Unit,
    viewModel: ExecutiveIntelligenceViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 3)) }

    var showAddCommitment by remember { mutableStateOf(false) }
    var showAddDecision by remember { mutableStateOf(false) }
    var showAddOpportunity by remember { mutableStateOf(false) }
    var editingDecision by remember { mutableStateOf<DecisionEntity?>(null) }
    var editingOpportunity by remember { mutableStateOf<OpportunityEntity?>(null) }
    var answeringQuestion by remember { mutableStateOf<OpenQuestionEntity?>(null) }
    var editingFinancial by remember { mutableStateOf<FinancialRecordEntity?>(null) }
    var editingRisk by remember { mutableStateOf<RiskEntity?>(null) }

    BackHandler { onBack() }

    LaunchedEffect(uiState.notice) {
        val msg = uiState.notice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearNotice()
    }

    val tabNames = listOf("Commitments", "Decisions", "Investments", "Business")

    Scaffold(
        containerColor = SecondMindColors.Canvas,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            GalleryTopBar(
                title = "Executive Intelligence",
                centered = false,
                leading = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = SecondMindColors.PrimaryInk)
                    }
                },
                trailing = {
                    if (selectedTab in 0..2) {
                        SoftPillButton(
                            text = "Add",
                            icon = Icons.Default.Add,
                            compact = true,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            onClick = {
                                when (selectedTab) {
                                    0 -> showAddCommitment = true
                                    1 -> showAddDecision = true
                                    2 -> showAddOpportunity = true
                                }
                            }
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = viewModel::setSearchQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                shape = RoundedCornerShape(50),
                colors = galleryTextFieldColors(),
                placeholder = { Text("Filter commitments, decisions, deals, risks…") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.setSearchQuery("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true
            )

            val chipColors = galleryFilterChipColors(onWhiteCard = false, useCoralSelection = true)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                tabNames.forEachIndexed { idx, label ->
                    val badgeCount = when (idx) {
                        0 -> uiState.snapshot.commitmentTracker.pendingCount + uiState.snapshot.commitmentTracker.overdueCount
                        1 -> uiState.snapshot.decisionRegistry.items.size
                        2 -> uiState.snapshot.investmentIntelligence.activeInvestmentDealsCount
                        else -> uiState.snapshot.businessIntelligence.activeRisks.size
                    }
                    FilterChip(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text("$label ($badgeCount)") }
                    )
                }
            }

            when (selectedTab) {
                0 -> CommitmentsTrackerContent(
                    snapshot = uiState.snapshot.commitmentTracker,
                    onToggleDone = { viewModel.toggleCommitmentComplete(it) },
                    onVerify = { item -> viewModel.verifyCommitment(item.commitmentId, item.status) },
                    onCancel = { item -> viewModel.cancelCommitment(item.commitmentId) },
                    onOpenSession = onOpenMeetingDetail,
                    onAskAi = onAskAboutContext
                )
                1 -> DecisionsRegistryContent(
                    snapshot = uiState.snapshot.decisionRegistry,
                    onEditDecision = { editingDecision = it },
                    onOpenSession = onOpenMeetingDetail,
                    onAskAi = onAskAboutContext
                )
                2 -> InvestmentsPipelineContent(
                    snapshot = uiState.snapshot.investmentIntelligence,
                    onEditOpportunity = { editingOpportunity = it },
                    onEditFinancial = { editingFinancial = it },
                    onOpenSession = onOpenMeetingDetail,
                    onAskAi = onAskAboutContext
                )
                else -> BusinessIntelligenceContent(
                    snapshot = uiState.snapshot.businessIntelligence,
                    relationshipPulse = uiState.snapshot.relationshipPulse,
                    onEditRisk = { editingRisk = it },
                    onAnswerQuestion = { answeringQuestion = it },
                    onReopenQuestion = { q -> viewModel.markQuestionAnswered(q.questionId, false, null) },
                    onOpenSession = onOpenMeetingDetail,
                    onOpenDirectory = onOpenExecutiveDirectory,
                    onAskAi = onAskAboutContext
                )
            }
        }
    }

    if (showAddCommitment) {
        AddCommitmentDialog(
            onDismiss = { showAddCommitment = false },
            onSave = { owner, role, recipient, action, due ->
                viewModel.addManualCommitment(owner, role, recipient, action, due)
                showAddCommitment = false
            }
        )
    }

    if (showAddDecision) {
        AddDecisionDialog(
            onDismiss = { showAddDecision = false },
            onSave = { title, desc, owner, status, attr ->
                viewModel.addManualDecision(title, desc, owner, status, attr)
                showAddDecision = false
            }
        )
    }

    if (showAddOpportunity) {
        AddOpportunityDialog(
            onDismiss = { showAddOpportunity = false },
            onSave = { title, desc, type, entity, value, nextStep, stage ->
                viewModel.addManualOpportunity(title, desc, type, entity, value, nextStep, stage)
                showAddOpportunity = false
            }
        )
    }

    editingDecision?.let { dec ->
        EditDecisionDialog(
            decision = dec,
            onDismiss = { editingDecision = null },
            onSave = { status, attr, verify ->
                viewModel.updateDecision(dec.decisionId, status, attr, verify)
                editingDecision = null
            }
        )
    }

    editingOpportunity?.let { opp ->
        EditOpportunityDialog(
            opportunity = opp,
            onDismiss = { editingOpportunity = null },
            onSave = { stage, nextStep, verify ->
                viewModel.updateOpportunityStage(opp.opportunityId, stage, nextStep, verify)
                editingOpportunity = null
            }
        )
    }

    editingFinancial?.let { fin ->
        EditFinancialDialog(
            financial = fin,
            onDismiss = { editingFinancial = null },
            onSave = { kind, verify ->
                viewModel.updateFinancialClaim(fin.financialId, kind, verify)
                editingFinancial = null
            }
        )
    }

    editingRisk?.let { r ->
        EditRiskDialog(
            risk = r,
            onDismiss = { editingRisk = null },
            onSave = { sev, verify ->
                viewModel.updateRisk(r.riskId, sev, verify)
                editingRisk = null
            }
        )
    }

    answeringQuestion?.let { q ->
        AnswerQuestionDialog(
            question = q,
            onDismiss = { answeringQuestion = null },
            onSave = { summary ->
                viewModel.markQuestionAnswered(q.questionId, true, summary)
                answeringQuestion = null
            }
        )
    }
}

@Composable
private fun CommitmentsTrackerContent(
    snapshot: CommitmentTrackerSnapshot,
    onToggleDone: (com.personalai.primary.data.db.CommitmentEntity) -> Unit,
    onVerify: (com.personalai.primary.data.db.CommitmentEntity) -> Unit,
    onCancel: (com.personalai.primary.data.db.CommitmentEntity) -> Unit,
    onOpenSession: (String) -> Unit,
    onAskAi: (String) -> Unit
) {
    var filterMode by rememberSaveable { mutableIntStateOf(0) } // 0=Pending+Overdue, 1=Overdue, 2=My Promises, 3=Others, 4=Completed
    val dateFmt = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }

    val filtered = remember(snapshot, filterMode) {
        when (filterMode) {
            1 -> snapshot.items.filter { it.isOverdue && it.entity.status != CommitmentStatus.COMPLETED && it.entity.status != CommitmentStatus.CANCELLED }
            2 -> snapshot.items.filter { (it.entity.status == CommitmentStatus.PENDING || it.isOverdue) && it.entity.ownerRole == CommitmentOwnerRole.PRINCIPAL }
            3 -> snapshot.items.filter { (it.entity.status == CommitmentStatus.PENDING || it.isOverdue) && it.entity.ownerRole == CommitmentOwnerRole.OTHER }
            4 -> snapshot.items.filter { it.entity.status == CommitmentStatus.COMPLETED || it.entity.status == CommitmentStatus.CANCELLED }
            else -> snapshot.items.filter { it.entity.status == CommitmentStatus.PENDING || it.isOverdue }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("${snapshot.pendingCount}", "Pending", SecondMindColors.CyanAccent, Modifier.weight(1f)) { filterMode = 0 }
                MetricTile("${snapshot.overdueCount}", "Overdue", SecondMindColors.CoralAlert, Modifier.weight(1f)) { filterMode = 1 }
                MetricTile("${snapshot.principalPendingCount}", "Mine", SecondMindColors.HeroCoral, Modifier.weight(1f)) { filterMode = 2 }
                MetricTile("${snapshot.completedCount}", "Done", SecondMindColors.EmeraldPrivacy, Modifier.weight(1f)) { filterMode = 4 }
            }
        }

        item {
            val chipColors = galleryFilterChipColors(onWhiteCard = false, useCoralSelection = false)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("Open", "Overdue", "My Promises", "Waiting on Others", "Completed").forEachIndexed { idx, title ->
                    FilterChip(
                        selected = filterMode == idx,
                        onClick = { filterMode = idx },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(title) }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                EmptyVaultCard(
                    title = "No commitments in this view",
                    body = "Promises and action items extracted from your recordings or added manually will appear here with source evidence."
                )
            }
        } else {
            items(filtered, key = { it.entity.commitmentId }) { item ->
                CommitmentCard(
                    item = item,
                    dateFmt = dateFmt,
                    onToggleDone = { onToggleDone(item.entity) },
                    onVerify = { onVerify(item.entity) },
                    onCancel = { onCancel(item.entity) },
                    onOpenSession = onOpenSession,
                    onAskAi = onAskAi
                )
            }
        }
    }
}

@Composable
private fun CommitmentCard(
    item: EnrichedCommitmentItem,
    dateFmt: SimpleDateFormat,
    onToggleDone: () -> Unit,
    onVerify: () -> Unit,
    onCancel: () -> Unit,
    onOpenSession: (String) -> Unit,
    onAskAi: (String) -> Unit
) {
    val c = item.entity
    val isDone = c.status == CommitmentStatus.COMPLETED
    MindSurfaceCard(
        borderColor = if (item.isOverdue && !isDone) SecondMindColors.CoralAlert.copy(alpha = 0.45f) else SecondMindColors.HairlineBorder
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val statusLabel = when {
                c.status == CommitmentStatus.COMPLETED -> "Completed"
                c.status == CommitmentStatus.CANCELLED -> "Cancelled"
                item.isOverdue -> "Overdue"
                else -> "Pending"
            }
            StatusPill(
                label = "$statusLabel • ${if (c.ownerRole == CommitmentOwnerRole.PRINCIPAL) "My Promise" else c.ownerName}",
                dotColor = when {
                    isDone -> SecondMindColors.EmeraldPrivacy
                    item.isOverdue -> SecondMindColors.CoralAlert
                    else -> SecondMindColors.AmberHighlight
                },
                containerColor = when {
                    isDone -> SecondMindColors.EmeraldContainer
                    item.isOverdue -> SecondMindColors.HeroCoralSoft
                    else -> SecondMindColors.BlueSoftContainer
                }
            )
            VerificationPill(c.verificationStatus)
        }

        Text(
            text = c.actionText,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = SecondMindColors.PrimaryInk
        )

        val metaParts = buildList {
            c.recipientName?.takeIf { it.isNotBlank() }?.let { add("To: $it") }
            c.dueLabel?.takeIf { it.isNotBlank() }?.let { add("Due: $it") }
                ?: c.dueAtMs?.let { add("Due: ${dateFmt.format(Date(it))}") }
            add(item.sourceTitle)
        }
        Text(
            text = metaParts.joinToString(" • "),
            style = MaterialTheme.typography.labelSmall,
            color = SecondMindColors.MutedText
        )

        item.evidenceQuote?.let { quote ->
            Text(
                text = "\"$quote\"",
                style = MaterialTheme.typography.bodySmall,
                color = SecondMindColors.SecondaryInk,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SoftPillButton(
                text = if (isDone) "Reopen" else "Complete",
                icon = if (isDone) Icons.Default.Refresh else Icons.Default.Check,
                compact = true,
                containerColor = if (isDone) SecondMindColors.CardElevated else SecondMindColors.EmeraldContainer,
                contentColor = if (isDone) SecondMindColors.PrimaryInk else SecondMindColors.EmeraldPrivacy,
                onClick = onToggleDone
            )
            if (c.verificationStatus != VerificationStatus.USER_VERIFIED) {
                SoftPillButton(
                    text = "Verify",
                    icon = Icons.Default.Verified,
                    compact = true,
                    onClick = onVerify
                )
            }
            if (!isDone && c.status != CommitmentStatus.CANCELLED) {
                SoftPillButton(
                    text = "Cancel",
                    compact = true,
                    containerColor = SecondMindColors.CardElevated,
                    onClick = onCancel
                )
            }
            if (c.sessionId.isNotBlank() && c.sessionId != "manual_notes") {
                SoftPillButton(
                    text = "Source",
                    compact = true,
                    onClick = { onOpenSession(c.sessionId) }
                )
            }
            SoftPillButton(
                text = "Ask AI",
                icon = Icons.Default.AutoAwesome,
                compact = true,
                containerColor = SecondMindColors.BlueSoftContainer,
                contentColor = SecondMindColors.CyanAccent,
                onClick = { onAskAi("What is the full context and status of: ${c.actionText.take(80)}?") }
            )
        }
    }
}

@Composable
private fun DecisionsRegistryContent(
    snapshot: DecisionRegistrySnapshot,
    onEditDecision: (DecisionEntity) -> Unit,
    onOpenSession: (String) -> Unit,
    onAskAi: (String) -> Unit
) {
    var filterMode by rememberSaveable { mutableIntStateOf(0) } // 0=All, 1=Confirmed Decided, 2=Deferred/Proposed, 3=Ideas & Suggestions
    val dateFmt = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }

    val filtered = remember(snapshot, filterMode) {
        when (filterMode) {
            1 -> snapshot.items.filter { it.isConfirmedDecision }
            2 -> snapshot.items.filter { it.isUnresolved }
            3 -> snapshot.items.filter { it.entity.attributionType != DecisionAttributionType.DECISION }
            else -> snapshot.items
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("${snapshot.decidedCount}", "Decided", SecondMindColors.EmeraldPrivacy, Modifier.weight(1f)) { filterMode = 1 }
                MetricTile("${snapshot.deferredOrProposedCount}", "Postponed", SecondMindColors.AmberHighlight, Modifier.weight(1f)) { filterMode = 2 }
                MetricTile("${snapshot.ideasAndSuggestionsCount}", "Ideas/Sugg", SecondMindColors.CyanAccent, Modifier.weight(1f)) { filterMode = 3 }
            }
        }

        item {
            val chipColors = galleryFilterChipColors(onWhiteCard = false, useCoralSelection = false)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("All", "Confirmed Decided", "Postponed / Proposed", "Ideas & Suggestions").forEachIndexed { idx, title ->
                    FilterChip(
                        selected = filterMode == idx,
                        onClick = { filterMode = idx },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(title) }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                EmptyVaultCard(
                    title = "No decisions or proposals in this view",
                    body = "Confirmed decisions are kept strictly separate from tentative ideas and suggestions extracted from conversations."
                )
            }
        } else {
            items(filtered, key = { it.entity.decisionId }) { item ->
                DecisionCard(
                    item = item,
                    dateFmt = dateFmt,
                    onEdit = { onEditDecision(item.entity) },
                    onOpenSession = onOpenSession,
                    onAskAi = onAskAi
                )
            }
        }
    }
}

@Composable
private fun DecisionCard(
    item: EnrichedDecisionItem,
    dateFmt: SimpleDateFormat,
    onEdit: () -> Unit,
    onOpenSession: (String) -> Unit,
    onAskAi: (String) -> Unit
) {
    val d = item.entity
    val attrLabel = when (d.attributionType) {
        DecisionAttributionType.DECISION -> "Decision"
        DecisionAttributionType.SUGGESTION -> "Suggestion (Not Decided)"
        DecisionAttributionType.IDEA -> "Idea (Exploratory)"
    }
    MindSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusPill(
                label = "${formatHumanEnum(d.status.name)} • $attrLabel",
                dotColor = when {
                    item.isConfirmedDecision -> SecondMindColors.EmeraldPrivacy
                    item.isUnresolved -> SecondMindColors.AmberHighlight
                    else -> SecondMindColors.CyanAccent
                },
                containerColor = when {
                    item.isConfirmedDecision -> SecondMindColors.EmeraldContainer
                    item.isUnresolved -> SecondMindColors.HeroCoralSoft
                    else -> SecondMindColors.BlueSoftContainer
                }
            )
            VerificationPill(d.verificationStatus)
        }

        Text(
            text = d.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = SecondMindColors.PrimaryInk
        )
        if (d.description.isNotBlank() && !d.description.equals(d.title, ignoreCase = true)) {
            Text(
                text = d.description,
                style = MaterialTheme.typography.bodySmall,
                color = SecondMindColors.SecondaryInk
            )
        }

        val meta = buildList {
            d.ownerName?.takeIf { it.isNotBlank() }?.let { add("Owner: $it") }
            add(item.sourceTitle)
            add(dateFmt.format(Date(d.decidedAtMs)))
        }.joinToString(" • ")
        Text(text = meta, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)

        item.evidenceQuote?.let { quote ->
            Text(
                text = "\"$quote\"",
                style = MaterialTheme.typography.labelSmall,
                color = SecondMindColors.SecondaryInk,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SoftPillButton(text = "Update Status", compact = true, onClick = onEdit)
            if (d.sessionId.isNotBlank() && d.sessionId != "manual_notes") {
                SoftPillButton(text = "Source", compact = true, onClick = { onOpenSession(d.sessionId) })
            }
            SoftPillButton(
                text = "Ask AI",
                icon = Icons.Default.AutoAwesome,
                compact = true,
                containerColor = SecondMindColors.BlueSoftContainer,
                contentColor = SecondMindColors.CyanAccent,
                onClick = { onAskAi("What context and participants were involved in decision: ${d.title}?") }
            )
        }
    }
}

@Composable
private fun InvestmentsPipelineContent(
    snapshot: InvestmentIntelligenceSnapshot,
    onEditOpportunity: (OpportunityEntity) -> Unit,
    onEditFinancial: (FinancialRecordEntity) -> Unit,
    onOpenSession: (String) -> Unit,
    onAskAi: (String) -> Unit
) {
    var filterMode by rememberSaveable { mutableIntStateOf(0) } // 0=Investment Deals, 1=Due Diligence, 2=Business & Partners, 3=Financial Claims
    val filteredDeals = remember(snapshot, filterMode) {
        when (filterMode) {
            1 -> snapshot.deals.filter { it.opportunity.stage == OpportunityStage.DUE_DILIGENCE }
            2 -> snapshot.deals.filter { it.opportunity.opportunityType != OpportunityType.INVESTMENT }
            0 -> snapshot.deals.filter { it.opportunity.opportunityType == OpportunityType.INVESTMENT }.ifEmpty { snapshot.deals }
            else -> emptyList()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("${snapshot.activeInvestmentDealsCount}", "Deals", SecondMindColors.CyanAccent, Modifier.weight(1f)) { filterMode = 0 }
                MetricTile("${snapshot.dueDiligenceCount}", "Diligence", SecondMindColors.AmberHighlight, Modifier.weight(1f)) { filterMode = 1 }
                MetricTile("${snapshot.exploratoryCount}", "Exploratory", SecondMindColors.HeroCoral, Modifier.weight(1f)) { filterMode = 0 }
                MetricTile("${snapshot.standaloneFinancialClaimsCount}", "Figures", SecondMindColors.EmeraldPrivacy, Modifier.weight(1f)) { filterMode = 3 }
            }
        }

        item {
            val chipColors = galleryFilterChipColors(onWhiteCard = false, useCoralSelection = false)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("Investment Deals", "Due Diligence", "Partnerships & Biz", "Financial Claims").forEachIndexed { idx, label ->
                    FilterChip(
                        selected = filterMode == idx,
                        onClick = { filterMode = idx },
                        colors = chipColors,
                        border = null,
                        shape = RoundedCornerShape(50),
                        label = { Text(label) }
                    )
                }
            }
        }

        if (filterMode == 3) {
            if (snapshot.standaloneFinancials.isEmpty() && snapshot.deals.all { it.linkedFinancials.isEmpty() }) {
                item {
                    EmptyVaultCard(
                        title = "No financial figures recorded yet",
                        body = "Extracted valuations, revenue mentions, funding asks, and tentative investment amounts appear here with Claimed vs Tentative attribution."
                    )
                }
            } else {
                val allFins = (snapshot.deals.flatMap { it.linkedFinancials } + snapshot.standaloneFinancials)
                    .distinctBy { it.entity.financialId }
                items(allFins, key = { it.entity.financialId }) { fin ->
                    FinancialClaimCard(
                        item = fin,
                        onEdit = { onEditFinancial(fin.entity) },
                        onOpenSession = onOpenSession
                    )
                }
            }
        } else if (filteredDeals.isEmpty()) {
            item {
                EmptyVaultCard(
                    title = "No deals in this view",
                    body = "Investment discussions keep Exploratory / Claimed attribution until you explicitly verify a committed stage."
                )
            }
        } else {
            items(filteredDeals, key = { it.opportunity.opportunityId }) { cluster ->
                InvestmentDealCard(
                    cluster = cluster,
                    onEdit = { onEditOpportunity(cluster.opportunity) },
                    onOpenSession = onOpenSession,
                    onAskAi = onAskAi
                )
            }
        }
    }
}

@Composable
private fun InvestmentDealCard(
    cluster: InvestmentDealCluster,
    onEdit: () -> Unit,
    onOpenSession: (String) -> Unit,
    onAskAi: (String) -> Unit
) {
    val opp = cluster.opportunity
    MindSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusPill(
                label = "${formatHumanEnum(opp.stage.name)} • ${formatHumanEnum(opp.opportunityType.name)}",
                dotColor = when (opp.stage) {
                    OpportunityStage.COMMITTED -> SecondMindColors.EmeraldPrivacy
                    OpportunityStage.DUE_DILIGENCE -> SecondMindColors.AmberHighlight
                    OpportunityStage.PASSED -> SecondMindColors.MutedText
                    else -> SecondMindColors.CyanAccent
                },
                containerColor = if (opp.stage == OpportunityStage.DUE_DILIGENCE) {
                    SecondMindColors.HeroCoralSoft
                } else {
                    SecondMindColors.BlueSoftContainer
                }
            )
            VerificationPill(opp.verificationStatus)
        }

        if (cluster.isExploratoryNotConfirmed) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = SecondMindColors.HeroCoralSoft
            ) {
                Text(
                    text = "Exploratory discussion — not a confirmed investment decision",
                    style = MaterialTheme.typography.labelSmall,
                    color = SecondMindColors.HeroCoral,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        Text(
            text = opp.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = SecondMindColors.PrimaryInk
        )
        Text(
            text = opp.description,
            style = MaterialTheme.typography.bodySmall,
            color = SecondMindColors.SecondaryInk
        )

        val entityDetails = buildList {
            cluster.matchedCompany?.canonicalName?.let { add("Company: $it") }
                ?: opp.relatedEntityName?.takeIf { it.isNotBlank() }?.let { add("Entity: $it") }
            if (cluster.founderNames.isNotEmpty()) add("Founders: ${cluster.founderNames.joinToString(", ")}")
            opp.potentialValueText?.takeIf { it.isNotBlank() }?.let { add("Value: $it") }
            add(cluster.sourceTitle)
        }.joinToString(" • ")
        Text(text = entityDetails, style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)

        opp.nextStep?.takeIf { it.isNotBlank() }?.let { next ->
            Text(
                text = "Next step: $next",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = SecondMindColors.PrimaryInk
            )
        }

        if (cluster.linkedFinancials.isNotEmpty()) {
            HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)
            cluster.linkedFinancials.take(3).forEach { fin ->
                val f = fin.entity
                Text(
                    text = "• ${formatHumanEnum(f.metricType.name)}: ${f.rawAmountText} (${formatHumanEnum(f.statementKind.name)}) — \"${f.originalStatement.take(90)}\"",
                    style = MaterialTheme.typography.labelSmall,
                    color = SecondMindColors.SecondaryInk
                )
            }
        }

        if (cluster.linkedRisks.isNotEmpty()) {
            cluster.linkedRisks.take(2).forEach { r ->
                Text(
                    text = "Risk [${r.entity.severity.name}]: ${r.entity.description}",
                    style = MaterialTheme.typography.labelSmall,
                    color = SecondMindColors.CoralAlert
                )
            }
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SoftPillButton(text = "Stage / Next Step", compact = true, onClick = onEdit)
            if (opp.sessionId.isNotBlank() && opp.sessionId != "manual_notes") {
                SoftPillButton(text = "Source", compact = true, onClick = { onOpenSession(opp.sessionId) })
            }
            SoftPillButton(
                text = "Ask AI",
                icon = Icons.Default.AutoAwesome,
                compact = true,
                containerColor = SecondMindColors.BlueSoftContainer,
                contentColor = SecondMindColors.CyanAccent,
                onClick = { onAskAi("Summarize financials, risks, and due diligence needed for ${opp.relatedEntityName ?: opp.title}") }
            )
        }
    }
}

@Composable
private fun FinancialClaimCard(
    item: EnrichedFinancialItem,
    onEdit: () -> Unit,
    onOpenSession: (String) -> Unit
) {
    val f = item.entity
    MindSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusPill(
                label = "${formatHumanEnum(f.metricType.name)} • ${formatHumanEnum(f.statementKind.name)}",
                dotColor = if (f.statementKind == StatementKind.TENTATIVE) SecondMindColors.HeroCoral else SecondMindColors.CyanAccent,
                containerColor = if (f.statementKind == StatementKind.TENTATIVE) SecondMindColors.HeroCoralSoft else SecondMindColors.BlueSoftContainer
            )
            VerificationPill(f.verificationStatus)
        }
        Text(
            text = "${f.relatedEntityName?.takeIf { it.isNotBlank() }?.let { "$it: " }.orEmpty()}${f.rawAmountText}",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = SecondMindColors.PrimaryInk
        )
        Text(
            text = "\"${f.originalStatement}\"",
            style = MaterialTheme.typography.bodySmall,
            color = SecondMindColors.SecondaryInk
        )
        Text(
            text = listOfNotNull(f.periodLabel?.takeIf { it.isNotBlank() }, item.sourceTitle).joinToString(" • "),
            style = MaterialTheme.typography.labelSmall,
            color = SecondMindColors.MutedText
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SoftPillButton(text = "Verify / Attribution", compact = true, onClick = onEdit)
            if (f.sessionId.isNotBlank() && f.sessionId != "manual_notes") {
                SoftPillButton(text = "Source", compact = true, onClick = { onOpenSession(f.sessionId) })
            }
        }
    }
}

@Composable
private fun BusinessIntelligenceContent(
    snapshot: BusinessIntelligenceSnapshot,
    relationshipPulse: RelationshipFollowUpPulse,
    onEditRisk: (RiskEntity) -> Unit,
    onAnswerQuestion: (OpenQuestionEntity) -> Unit,
    onReopenQuestion: (OpenQuestionEntity) -> Unit,
    onOpenSession: (String) -> Unit,
    onOpenDirectory: () -> Unit,
    onAskAi: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("${snapshot.recurringBlockers.size}", "Recurring", SecondMindColors.CoralAlert, Modifier.weight(1f)) {}
                MetricTile("${snapshot.activeRisks.size}", "Risks", SecondMindColors.HeroCoral, Modifier.weight(1f)) {}
                MetricTile("${snapshot.unansweredQuestions.size}", "Open Qs", SecondMindColors.AmberHighlight, Modifier.weight(1f)) {}
                MetricTile("${relationshipPulse.contactsNeedingFollowUp.size}", "Follow-Ups", SecondMindColors.CyanAccent, Modifier.weight(1f), onOpenDirectory)
            }
        }

        if (snapshot.recurringBlockers.isNotEmpty()) {
            item {
                GallerySectionLabel("Recurring Operational Blockers (${snapshot.recurringBlockers.size})")
            }
            items(snapshot.recurringBlockers, key = { it.clusterKey }) { cluster ->
                MindSurfaceCard(borderColor = SecondMindColors.CoralAlert.copy(alpha = 0.4f)) {
                    StatusPill(
                        label = "${cluster.sessionCount} conversations • ${formatHumanEnum(cluster.highestSeverity.name)} severity",
                        dotColor = SecondMindColors.CoralAlert,
                        containerColor = SecondMindColors.HeroCoralSoft
                    )
                    Text(
                        text = cluster.topicLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = SecondMindColors.PrimaryInk
                    )
                    cluster.sampleRisks.take(2).forEach { r ->
                        Text(
                            text = "• [${r.sourceTitle}] ${r.entity.description}",
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                    }
                    SoftPillButton(
                        text = "Analyze Root Cause with AI",
                        icon = Icons.Default.AutoAwesome,
                        compact = true,
                        containerColor = SecondMindColors.BlueSoftContainer,
                        contentColor = SecondMindColors.CyanAccent,
                        onClick = { onAskAi("What recurring problems relate to ${cluster.topicLabel}?") }
                    )
                }
            }
        }

        item {
            GallerySectionLabel("Active Risks & Blockers (${snapshot.activeRisks.size})")
        }
        if (snapshot.activeRisks.isEmpty()) {
            item {
                EmptyVaultCard(
                    title = "No risks or blockers extracted",
                    body = "Operational risks, bottlenecks, and deal concerns extracted from meetings appear here."
                )
            }
        } else {
            items(snapshot.activeRisks, key = { it.entity.riskId }) { risk ->
                RiskCard(
                    item = risk,
                    onEdit = { onEditRisk(risk.entity) },
                    onOpenSession = onOpenSession
                )
            }
        }

        item {
            GallerySectionLabel("Unresolved Questions (${snapshot.unansweredQuestions.size})")
        }
        if (snapshot.unansweredQuestions.isNotEmpty()) {
            items(snapshot.unansweredQuestions, key = { it.entity.questionId }) { q ->
                QuestionCard(
                    item = q,
                    onMarkAnswered = { onAnswerQuestion(q.entity) },
                    onReopen = { onReopenQuestion(q.entity) },
                    onOpenSession = onOpenSession
                )
            }
        } else {
            item {
                MindSurfaceCard {
                    Text(
                        text = "All captured questions answered (${snapshot.answeredQuestionsCount} resolved).",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondMindColors.SecondaryInk
                    )
                }
            }
        }

        if (relationshipPulse.contactsNeedingFollowUp.isNotEmpty()) {
            item {
                GallerySectionLabel("People Requiring Follow-Up (${relationshipPulse.contactsNeedingFollowUp.size})")
            }
            items(relationshipPulse.contactsNeedingFollowUp.take(6), key = { it.person.personId }) { contact ->
                MindSurfaceCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenDirectory),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = contact.person.canonicalName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = SecondMindColors.PrimaryInk
                            )
                            Text(
                                text = "${contact.pendingCommitmentsCount} commitment(s) (${contact.overdueCommitmentsCount} overdue) • ${contact.openQuestionsCount} question(s)",
                                style = MaterialTheme.typography.labelSmall,
                                color = SecondMindColors.MutedText
                            )
                            contact.topPendingAction?.let { act ->
                                Text(
                                    text = act,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SecondMindColors.SecondaryInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Text("Directory", style = MaterialTheme.typography.labelMedium, color = SecondMindColors.CyanAccent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun RiskCard(
    item: EnrichedRiskItem,
    onEdit: () -> Unit,
    onOpenSession: (String) -> Unit
) {
    val r = item.entity
    MindSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusPill(
                label = "${formatHumanEnum(r.severity.name)} Severity",
                dotColor = if (r.severity in setOf(RiskSeverity.CRITICAL, RiskSeverity.HIGH)) SecondMindColors.CoralAlert else SecondMindColors.AmberHighlight,
                containerColor = if (r.severity in setOf(RiskSeverity.CRITICAL, RiskSeverity.HIGH)) SecondMindColors.HeroCoralSoft else SecondMindColors.BlueSoftContainer
            )
            VerificationPill(r.verificationStatus)
        }
        Text(text = r.description, style = MaterialTheme.typography.bodyMedium, color = SecondMindColors.PrimaryInk)
        Text(
            text = listOfNotNull(r.relatedEntityName?.takeIf { it.isNotBlank() }, item.sourceTitle).joinToString(" • "),
            style = MaterialTheme.typography.labelSmall,
            color = SecondMindColors.MutedText
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SoftPillButton(text = "Adjust Severity", compact = true, onClick = onEdit)
            if (r.sessionId.isNotBlank() && r.sessionId != "manual_notes") {
                SoftPillButton(text = "Source", compact = true, onClick = { onOpenSession(r.sessionId) })
            }
        }
    }
}

@Composable
private fun QuestionCard(
    item: EnrichedQuestionItem,
    onMarkAnswered: () -> Unit,
    onReopen: () -> Unit,
    onOpenSession: (String) -> Unit
) {
    val q = item.entity
    MindSurfaceCard {
        Text(text = q.questionText, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = SecondMindColors.PrimaryInk)
        Text(
            text = listOfNotNull(q.responsibleName?.takeIf { it.isNotBlank() }?.let { "Owner: $it" }, item.sourceTitle).joinToString(" • "),
            style = MaterialTheme.typography.labelSmall,
            color = SecondMindColors.MutedText
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SoftPillButton(
                text = if (q.isAnswered) "Reopen" else "Mark Answered",
                compact = true,
                onClick = if (q.isAnswered) onReopen else onMarkAnswered
            )
            if (q.sessionId.isNotBlank() && q.sessionId != "manual_notes") {
                SoftPillButton(text = "Source", compact = true, onClick = { onOpenSession(q.sessionId) })
            }
        }
    }
}

@Composable
private fun EmptyVaultCard(title: String, body: String) {
    MindSurfaceCard {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = SecondMindColors.PrimaryInk
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = SecondMindColors.SecondaryInk
        )
    }
}

@Composable
private fun VerificationPill(status: VerificationStatus) {
    val isVerified = status == VerificationStatus.USER_VERIFIED
    Surface(
        shape = RoundedCornerShape(50),
        color = if (isVerified) SecondMindColors.EmeraldContainer else SecondMindColors.CardElevated
    ) {
        Text(
            text = if (isVerified) "Verified" else formatHumanEnum(status.name),
            style = MaterialTheme.typography.labelSmall,
            color = if (isVerified) SecondMindColors.EmeraldPrivacy else SecondMindColors.MutedText,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun AddCommitmentDialog(
    onDismiss: () -> Unit,
    onSave: (String, CommitmentOwnerRole, String, String, String) -> Unit
) {
    var ownerRole by remember { mutableStateOf(CommitmentOwnerRole.PRINCIPAL) }
    var ownerName by remember { mutableStateOf("Principal") }
    var recipient by remember { mutableStateOf("") }
    var action by remember { mutableStateOf("") }
    var dueLabel by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text("Add Commitment") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = ownerRole == CommitmentOwnerRole.PRINCIPAL,
                        onClick = { ownerRole = CommitmentOwnerRole.PRINCIPAL; ownerName = "Principal" },
                        label = { Text("My Promise") }
                    )
                    FilterChip(
                        selected = ownerRole == CommitmentOwnerRole.OTHER,
                        onClick = { ownerRole = CommitmentOwnerRole.OTHER; if (ownerName == "Principal") ownerName = "" },
                        label = { Text("Someone Else") }
                    )
                }
                if (ownerRole == CommitmentOwnerRole.OTHER) {
                    OutlinedTextField(value = ownerName, onValueChange = { ownerName = it }, label = { Text("Committed By") }, singleLine = true)
                }
                OutlinedTextField(value = recipient, onValueChange = { recipient = it }, label = { Text("Recipient / Counterparty") }, singleLine = true)
                OutlinedTextField(value = action, onValueChange = { action = it }, label = { Text("Commitment Action") }, minLines = 2)
                OutlinedTextField(value = dueLabel, onValueChange = { dueLabel = it }, label = { Text("Deadline (optional, e.g. Tomorrow 5pm)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(ownerName, ownerRole, recipient, action, dueLabel) }, enabled = action.isNotBlank()) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AddDecisionDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, String, DecisionStatus, DecisionAttributionType) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var ownerName by remember { mutableStateOf("Principal") }
    var status by remember { mutableStateOf(DecisionStatus.DECIDED) }
    var attr by remember { mutableStateOf(DecisionAttributionType.DECISION) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text("Add Decision Record") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Decision Title") }, singleLine = true)
                OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Context / Rationale") }, minLines = 2)
                OutlinedTextField(value = ownerName, onValueChange = { ownerName = it }, label = { Text("Owner") }, singleLine = true)
                Text("Classification", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DecisionAttributionType.entries.forEach { entry ->
                        FilterChip(selected = attr == entry, onClick = { attr = entry }, label = { Text(formatHumanEnum(entry.name)) })
                    }
                }
                Text("Status", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(DecisionStatus.DECIDED, DecisionStatus.PROPOSED, DecisionStatus.DEFERRED).forEach { st ->
                        FilterChip(selected = status == st, onClick = { status = st }, label = { Text(formatHumanEnum(st.name)) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(title, description, ownerName, status, attr) }, enabled = title.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun EditDecisionDialog(
    decision: DecisionEntity,
    onDismiss: () -> Unit,
    onSave: (DecisionStatus, DecisionAttributionType, Boolean) -> Unit
) {
    var status by remember(decision) { mutableStateOf(decision.status) }
    var attr by remember(decision) { mutableStateOf(decision.attributionType) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text("Update Decision") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(decision.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("Attribution Type", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DecisionAttributionType.entries.forEach { entry ->
                        FilterChip(selected = attr == entry, onClick = { attr = entry }, label = { Text(formatHumanEnum(entry.name)) })
                    }
                }
                Text("Decision Status", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.MutedText)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DecisionStatus.entries.forEach { st ->
                        FilterChip(selected = status == st, onClick = { status = st }, label = { Text(formatHumanEnum(st.name)) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(status, attr, true) }) { Text("Verify & Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AddOpportunityDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, OpportunityType, String, String, String, OpportunityStage) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(OpportunityType.INVESTMENT) }
    var entityName by remember { mutableStateOf("") }
    var valueText by remember { mutableStateOf("") }
    var nextStep by remember { mutableStateOf("") }
    var stage by remember { mutableStateOf(OpportunityStage.EXPLORING) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text("Add Deal / Opportunity") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OpportunityType.entries.forEach { t ->
                        FilterChip(selected = type == t, onClick = { type = t }, label = { Text(formatHumanEnum(t.name)) })
                    }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Deal / Opportunity Title") }, singleLine = true)
                OutlinedTextField(value = entityName, onValueChange = { entityName = it }, label = { Text("Company or Person") }, singleLine = true)
                OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Thesis / Details") }, minLines = 2)
                OutlinedTextField(value = valueText, onValueChange = { valueText = it }, label = { Text("Potential Value / Valuation") }, singleLine = true)
                OutlinedTextField(value = nextStep, onValueChange = { nextStep = it }, label = { Text("Next Step") }, singleLine = true)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OpportunityStage.entries.forEach { st ->
                        FilterChip(selected = stage == st, onClick = { stage = st }, label = { Text(formatHumanEnum(st.name)) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(title, description, type, entityName, valueText, nextStep, stage) }, enabled = title.isNotBlank()) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun EditOpportunityDialog(
    opportunity: OpportunityEntity,
    onDismiss: () -> Unit,
    onSave: (OpportunityStage, String, Boolean) -> Unit
) {
    var stage by remember(opportunity) { mutableStateOf(opportunity.stage) }
    var nextStep by remember(opportunity) { mutableStateOf(opportunity.nextStep.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text("Update Deal Stage") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(opportunity.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OpportunityStage.entries.forEach { st ->
                        FilterChip(selected = stage == st, onClick = { stage = st }, label = { Text(formatHumanEnum(st.name)) })
                    }
                }
                OutlinedTextField(value = nextStep, onValueChange = { nextStep = it }, label = { Text("Next Step") }, minLines = 2)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(stage, nextStep, true) }) { Text("Verify & Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun EditFinancialDialog(
    financial: FinancialRecordEntity,
    onDismiss: () -> Unit,
    onSave: (StatementKind, Boolean) -> Unit
) {
    var kind by remember(financial) { mutableStateOf(financial.statementKind) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text("Verify Financial Attribution") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${financial.rawAmountText} — \"${financial.originalStatement}\"", style = MaterialTheme.typography.bodySmall)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatementKind.entries.forEach { st ->
                        FilterChip(selected = kind == st, onClick = { kind = st }, label = { Text(formatHumanEnum(st.name)) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(kind, true) }) { Text("Verify & Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun EditRiskDialog(
    risk: RiskEntity,
    onDismiss: () -> Unit,
    onSave: (RiskSeverity, Boolean) -> Unit
) {
    var sev by remember(risk) { mutableStateOf(risk.severity) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text("Update Risk Severity") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(risk.description, style = MaterialTheme.typography.bodySmall)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RiskSeverity.entries.forEach { s ->
                        FilterChip(selected = sev == s, onClick = { sev = s }, label = { Text(formatHumanEnum(s.name)) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(sev, true) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AnswerQuestionDialog(
    question: OpenQuestionEntity,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var answerSummary by remember { mutableStateOf(question.answerSummary.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text("Resolve Open Question") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(question.questionText, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = answerSummary, onValueChange = { answerSummary = it }, label = { Text("Resolution Note (optional)") }, minLines = 2)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(answerSummary) }) { Text("Mark Answered") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
