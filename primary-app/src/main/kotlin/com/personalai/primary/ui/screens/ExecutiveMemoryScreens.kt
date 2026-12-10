package com.personalai.primary.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import com.personalai.primary.data.db.CommitmentStatus
import com.personalai.primary.data.db.CompanyEntity
import com.personalai.primary.data.db.PersonEntity
import com.personalai.primary.data.db.VerificationStatus
import com.personalai.primary.ui.theme.SecondMindColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ExecutiveDirectoryScreen(
    onBack: () -> Unit,
    onOpenMeetingDetail: (String) -> Unit,
    onOpenVoiceProfiles: () -> Unit,
    viewModel: ExecutiveMemoryViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var directoryTab by rememberSaveable { mutableIntStateOf(0) } // 0 = People, 1 = Companies
    var showAddDialog by remember { mutableStateOf(false) }

    val selectedPerson = uiState.selectedPerson
    val selectedCompany = uiState.selectedCompany

    BackHandler {
        when {
            selectedPerson != null -> viewModel.selectPerson(null)
            selectedCompany != null -> viewModel.selectCompany(null)
            else -> onBack()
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
                title = when {
                    selectedPerson != null -> selectedPerson.canonicalName
                    selectedCompany != null -> selectedCompany.canonicalName
                    else -> "People & Companies"
                },
                centered = false,
                leading = {
                    IconButton(onClick = {
                        when {
                            selectedPerson != null -> viewModel.selectPerson(null)
                            selectedCompany != null -> viewModel.selectCompany(null)
                            else -> onBack()
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = SecondMindColors.PrimaryInk)
                    }
                },
                trailing = {
                    if (selectedPerson == null && selectedCompany == null) {
                        IconButton(onClick = viewModel::backfillFromVault, enabled = !uiState.isBackfilling) {
                            Icon(Icons.Default.Sync, contentDescription = "Sync from Vault", tint = SecondMindColors.PrimaryInk)
                        }
                        SoftPillButton(
                            text = "Add",
                            icon = Icons.Default.Add,
                            compact = true,
                            containerColor = SecondMindColors.PrimaryInk,
                            contentColor = Color.White,
                            onClick = { showAddDialog = true }
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        when {
            selectedPerson != null -> PersonDetailContent(
                modifier = Modifier.padding(innerPadding),
                person = selectedPerson,
                uiState = uiState,
                onVerifySave = { n, o, d, r, c, notes ->
                    viewModel.updateAndVerifyPerson(selectedPerson, n, o, d, r, c, notes)
                },
                onMergeInto = { targetId -> viewModel.mergePersonInto(selectedPerson.personId, targetId) },
                onOpenCompany = { compId -> viewModel.selectCompany(compId) },
                onOpenMeetingDetail = onOpenMeetingDetail,
                onOpenVoiceProfiles = onOpenVoiceProfiles
            )
            selectedCompany != null -> CompanyDetailContent(
                modifier = Modifier.padding(innerPadding),
                company = selectedCompany,
                uiState = uiState,
                onVerifySave = { n, ind, bm, prod, rev, valSum, notes ->
                    viewModel.updateAndVerifyCompany(selectedCompany, n, ind, bm, prod, rev, valSum, notes)
                },
                onMergeInto = { targetId -> viewModel.mergeCompanyInto(selectedCompany.companyId, targetId) },
                onOpenPerson = { personId -> viewModel.selectPerson(personId) },
                onOpenMeetingDetail = onOpenMeetingDetail
            )
            else -> DirectoryListContent(
                modifier = Modifier.padding(innerPadding),
                uiState = uiState,
                directoryTab = directoryTab,
                onSelectTab = { directoryTab = it },
                onSearchChange = viewModel::setSearchQuery,
                onSelectPerson = { viewModel.selectPerson(it.personId) },
                onSelectCompany = { viewModel.selectCompany(it.companyId) },
                onSyncVault = viewModel::backfillFromVault
            )
        }
    }

    if (showAddDialog) {
        if (directoryTab == 0) {
            AddPersonDialog(
                onDismiss = { showAddDialog = false },
                onSave = { name, org, desig, rel, contact ->
                    viewModel.addManualPerson(name, org, desig, rel, contact)
                    showAddDialog = false
                }
            )
        } else {
            AddCompanyDialog(
                onDismiss = { showAddDialog = false },
                onSave = { name, ind, bm, prod ->
                    viewModel.addManualCompany(name, ind, bm, prod)
                    showAddDialog = false
                }
            )
        }
    }
}

@Composable
private fun DirectoryListContent(
    modifier: Modifier,
    uiState: ExecutiveDirectoryUiState,
    directoryTab: Int,
    onSelectTab: (Int) -> Unit,
    onSearchChange: (String) -> Unit,
    onSelectPerson: (PersonEntity) -> Unit,
    onSelectCompany: (CompanyEntity) -> Unit,
    onSyncVault: () -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("MMM dd", Locale.getDefault()) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 10.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(50),
                colors = galleryTextFieldColors(),
                placeholder = { Text("Search people, companies, designations…") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true
            )
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = directoryTab == 0,
                    onClick = { onSelectTab(0) },
                    label = { Text("People (${uiState.people.size})") },
                    leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = directoryTab == 1,
                    onClick = { onSelectTab(1) },
                    label = { Text("Companies (${uiState.companies.size})") },
                    leadingIcon = { Icon(Icons.Default.Business, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.weight(1f)
                )
            }
            if (uiState.isBackfilling) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }

        if (directoryTab == 0) {
            if (uiState.people.isEmpty()) {
                item {
                    MindSurfaceCard {
                        Text("No contacts or people extracted yet.", fontWeight = FontWeight.SemiBold)
                        Text(
                            "People mentioned in conversations or enrolled in Voice Profiles appear here automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                        SoftPillButton(
                            text = "Sync Existing Vault",
                            icon = Icons.Default.Sync,
                            compact = true,
                            onClick = onSyncVault
                        )
                    }
                }
            } else {
                items(uiState.people, key = { it.personId }) { person ->
                    MindSurfaceCard(modifier = Modifier.clickable { onSelectPerson(person) }) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(person.canonicalName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                                    if (person.isPrincipal) {
                                        StatusPill(label = "Principal", dotColor = SecondMindColors.HeroCoral, containerColor = SecondMindColors.HeroCoralSoft)
                                    }
                                    if (person.voiceProfileId != null) {
                                        Icon(Icons.Default.RecordVoiceOver, contentDescription = "Voice Enrolled", tint = SecondMindColors.EmeraldPrivacy, modifier = Modifier.size(15.dp))
                                    }
                                }
                                val sub = listOf(person.designation, person.organization).filter { it.isNotBlank() }.joinToString(" • ")
                                if (sub.isNotBlank()) {
                                    Text(sub, style = MaterialTheme.typography.bodySmall, color = SecondMindColors.SecondaryInk)
                                }
                                Text(
                                    "Mentions: ${person.mentionCount} • Last: ${dateFmt.format(Date(person.lastInteractionAtMs))}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SecondMindColors.MutedText
                                )
                            }
                            StatusPill(
                                label = if (person.verificationStatus == VerificationStatus.USER_VERIFIED) "Verified" else "Auto",
                                dotColor = if (person.verificationStatus == VerificationStatus.USER_VERIFIED) SecondMindColors.EmeraldPrivacy else SecondMindColors.CyanAccent,
                                containerColor = SecondMindColors.CardElevated
                            )
                        }
                    }
                }
            }
        } else {
            if (uiState.companies.isEmpty()) {
                item {
                    MindSurfaceCard {
                        Text("No companies extracted yet.", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Companies discussed in meetings, deals, and voice notes are linked automatically here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SecondMindColors.SecondaryInk
                        )
                        SoftPillButton(
                            text = "Sync Existing Vault",
                            icon = Icons.Default.Sync,
                            compact = true,
                            onClick = onSyncVault
                        )
                    }
                }
            } else {
                items(uiState.companies, key = { it.companyId }) { company ->
                    MindSurfaceCard(modifier = Modifier.clickable { onSelectCompany(company) }) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(company.canonicalName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = SecondMindColors.PrimaryInk)
                                val details = listOf(
                                    company.industry.takeIf { it.isNotBlank() },
                                    company.revenueSummary.takeIf { it.isNotBlank() }?.let { "Rev: $it" },
                                    company.valuationSummary.takeIf { it.isNotBlank() }?.let { "Val: $it" }
                                ).filterNotNull().joinToString(" • ")
                                if (details.isNotBlank()) {
                                    Text(details, style = MaterialTheme.typography.bodySmall, color = SecondMindColors.SecondaryInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Text(
                                    "Mentions: ${company.mentionCount} • Last: ${dateFmt.format(Date(company.lastMentionedAtMs))}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SecondMindColors.MutedText
                                )
                            }
                            StatusPill(
                                label = if (company.verificationStatus == VerificationStatus.USER_VERIFIED) "Verified" else "Auto",
                                dotColor = if (company.verificationStatus == VerificationStatus.USER_VERIFIED) SecondMindColors.EmeraldPrivacy else SecondMindColors.CyanAccent,
                                containerColor = SecondMindColors.CardElevated
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonDetailContent(
    modifier: Modifier,
    person: PersonEntity,
    uiState: ExecutiveDirectoryUiState,
    onVerifySave: (name: String, org: String, desig: String, rel: String, contact: String, notes: String) -> Unit,
    onMergeInto: (String) -> Unit,
    onOpenCompany: (String) -> Unit,
    onOpenMeetingDetail: (String) -> Unit,
    onOpenVoiceProfiles: () -> Unit
) {
    var editing by remember(person.personId) { mutableStateOf(false) }
    var showMergeDialog by remember(person.personId) { mutableStateOf(false) }
    var draftName by remember(person.personId, person.canonicalName) { mutableStateOf(person.canonicalName) }
    var draftOrg by remember(person.personId, person.organization) { mutableStateOf(person.organization) }
    var draftDesig by remember(person.personId, person.designation) { mutableStateOf(person.designation) }
    var draftRel by remember(person.personId, person.relationshipToPrincipal) { mutableStateOf(person.relationshipToPrincipal) }
    var draftContact by remember(person.personId, person.contactAssociation) { mutableStateOf(person.contactAssociation) }
    var draftNotes by remember(person.personId, person.notes) { mutableStateOf(person.notes) }

    val dateFmt = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }
    val pendingCommits = remember(uiState.personCommitments) {
        uiState.personCommitments.filter { it.status == CommitmentStatus.PENDING || it.status == CommitmentStatus.OVERDUE }
    }
    val openQuestions = remember(uiState.personQuestions) {
        uiState.personQuestions.filter { !it.isAnswered }
    }
    // Evidence-backed discussion topics built strictly from pending commitments & unanswered questions
    val suggestedTopics = remember(pendingCommits, openQuestions) {
        buildList {
            pendingCommits.take(3).forEach { c -> add("Follow up on: ${c.actionText.take(90)}") }
            openQuestions.take(2).forEach { q -> add("Resolve question: ${q.questionText.take(90)}") }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(person.canonicalName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        val line = listOf(person.designation, person.organization).filter { it.isNotBlank() }.joinToString(" at ")
                        if (line.isNotBlank()) {
                            Text(line, style = MaterialTheme.typography.bodySmall, color = SecondMindColors.SecondaryInk)
                        }
                        if (person.relationshipToPrincipal.isNotBlank()) {
                            Text("Relationship: ${person.relationshipToPrincipal}", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CyanAccent)
                        }
                    }
                    StatusPill(
                        label = formatHumanEnum(person.verificationStatus.name),
                        dotColor = if (person.verificationStatus == VerificationStatus.USER_VERIFIED) SecondMindColors.EmeraldPrivacy else SecondMindColors.CyanAccent,
                        containerColor = SecondMindColors.CardElevated
                    )
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoftPillButton(
                        text = if (editing) "Cancel Edit" else "Edit / Verify",
                        compact = true,
                        onClick = { editing = !editing }
                    )
                    if (person.primaryCompanyId != null) {
                        SoftPillButton(
                            text = "Open ${person.organization.ifBlank { "Company" }}",
                            icon = Icons.Default.Business,
                            compact = true,
                            onClick = { onOpenCompany(person.primaryCompanyId) }
                        )
                    }
                    if (uiState.people.size > 1) {
                        SoftPillButton(
                            text = "Merge Duplicate",
                            icon = Icons.Default.MergeType,
                            compact = true,
                            onClick = { showMergeDialog = true }
                        )
                    }
                    SoftPillButton(
                        text = if (person.voiceProfileId != null) "Voice Linked" else "Voice Profiles",
                        icon = Icons.Default.RecordVoiceOver,
                        compact = true,
                        onClick = onOpenVoiceProfiles
                    )
                }

                if (editing) {
                    OutlinedTextField(value = draftName, onValueChange = { draftName = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = draftOrg, onValueChange = { draftOrg = it }, label = { Text("Organization") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = draftDesig, onValueChange = { draftDesig = it }, label = { Text("Designation") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = draftRel, onValueChange = { draftRel = it }, label = { Text("Relationship to you") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = draftContact, onValueChange = { draftContact = it }, label = { Text("Contact note / email / handle") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = draftNotes, onValueChange = { draftNotes = it }, label = { Text("Private notes") }, modifier = Modifier.fillMaxWidth())
                    SoftPillButton(
                        text = "Save & Verify",
                        compact = true,
                        containerColor = SecondMindColors.EmeraldPrivacy,
                        contentColor = Color.White,
                        onClick = {
                            onVerifySave(draftName, draftOrg, draftDesig, draftRel, draftContact, draftNotes)
                            editing = false
                        }
                    )
                }
            }
        }

        if (suggestedTopics.isNotEmpty()) {
            item {
                MindSurfaceCard(borderColor = SecondMindColors.AmberHighlight.copy(alpha = 0.4f)) {
                    Text("Suggested Discussion Topics (Evidence-Backed)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    suggestedTopics.forEach { t ->
                        Text("• $t", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.PrimaryInk)
                    }
                }
            }
        }

        item {
            MindSurfaceCard {
                Text("Commitments (${uiState.personCommitments.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (uiState.personCommitments.isEmpty()) {
                    Text("No recorded commitments involving ${person.canonicalName}.", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.MutedText)
                } else {
                    uiState.personCommitments.forEach { c ->
                        Text("• [${formatHumanEnum(c.status.name)}] ${c.ownerName}: ${c.actionText}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        item {
            MindSurfaceCard {
                Text("Relationships (${uiState.personRelationships.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (uiState.personRelationships.isEmpty()) {
                    Text("No explicit relationships linked yet.", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.MutedText)
                } else {
                    uiState.personRelationships.forEach { rel ->
                        Text(
                            "• ${rel.fromEntityName} — ${formatHumanEnum(rel.relationshipType.name)} → ${rel.toEntityName}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        item {
            MindSurfaceCard {
                Text("Conversation History (${uiState.personLinks.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (uiState.personLinks.isEmpty()) {
                    Text("No linked conversations yet.", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.MutedText)
                } else {
                    uiState.personLinks.forEachIndexed { idx, link ->
                        if (idx > 0) HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenMeetingDetail(link.sessionId) }
                                .padding(vertical = 4.dp)
                        ) {
                            Text(dateFmt.format(Date(link.mentionTimestampMs)), style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CyanAccent)
                            if (link.snippet.isNotBlank()) {
                                Text(link.snippet, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMergeDialog) {
        val candidates = uiState.people.filter { it.personId != person.personId }
        AlertDialog(
            onDismissRequest = { showMergeDialog = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Merge ${person.canonicalName} into…") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    candidates.forEach { target ->
                        TextButton(onClick = {
                            onMergeInto(target.personId)
                            showMergeDialog = false
                        }) {
                            Text("${target.canonicalName}${if (target.organization.isNotBlank()) " (${target.organization})" else ""}")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showMergeDialog = false }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompanyDetailContent(
    modifier: Modifier,
    company: CompanyEntity,
    uiState: ExecutiveDirectoryUiState,
    onVerifySave: (name: String, ind: String, bm: String, prod: String, rev: String, valSum: String, notes: String) -> Unit,
    onMergeInto: (String) -> Unit,
    onOpenPerson: (String) -> Unit,
    onOpenMeetingDetail: (String) -> Unit
) {
    var editing by remember(company.companyId) { mutableStateOf(false) }
    var showMergeDialog by remember(company.companyId) { mutableStateOf(false) }
    var draftName by remember(company.companyId, company.canonicalName) { mutableStateOf(company.canonicalName) }
    var draftInd by remember(company.companyId, company.industry) { mutableStateOf(company.industry) }
    var draftBm by remember(company.companyId, company.businessModel) { mutableStateOf(company.businessModel) }
    var draftProd by remember(company.companyId, company.productsSummary) { mutableStateOf(company.productsSummary) }
    var draftRev by remember(company.companyId, company.revenueSummary) { mutableStateOf(company.revenueSummary) }
    var draftVal by remember(company.companyId, company.valuationSummary) { mutableStateOf(company.valuationSummary) }
    var draftNotes by remember(company.companyId, company.notes) { mutableStateOf(company.notes) }

    val dateFmt = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(company.canonicalName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (company.industry.isNotBlank()) {
                            Text("Industry: ${company.industry}", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.SecondaryInk)
                        }
                        if (company.revenueSummary.isNotBlank()) {
                            Text("Revenue mentioned: ${company.revenueSummary}", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CyanAccent)
                        }
                        if (company.valuationSummary.isNotBlank()) {
                            Text("Valuation mentioned: ${company.valuationSummary}", style = MaterialTheme.typography.labelSmall, color = SecondMindColors.AmberHighlight)
                        }
                    }
                    StatusPill(
                        label = formatHumanEnum(company.verificationStatus.name),
                        dotColor = if (company.verificationStatus == VerificationStatus.USER_VERIFIED) SecondMindColors.EmeraldPrivacy else SecondMindColors.CyanAccent,
                        containerColor = SecondMindColors.CardElevated
                    )
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoftPillButton(text = if (editing) "Cancel Edit" else "Edit / Verify", compact = true, onClick = { editing = !editing })
                    if (uiState.companies.size > 1) {
                        SoftPillButton(text = "Merge Duplicate", icon = Icons.Default.MergeType, compact = true, onClick = { showMergeDialog = true })
                    }
                }

                if (editing) {
                    OutlinedTextField(value = draftName, onValueChange = { draftName = it }, label = { Text("Company Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = draftInd, onValueChange = { draftInd = it }, label = { Text("Industry") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = draftBm, onValueChange = { draftBm = it }, label = { Text("Business Model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = draftProd, onValueChange = { draftProd = it }, label = { Text("Products") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = draftRev, onValueChange = { draftRev = it }, label = { Text("Revenue summary") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = draftVal, onValueChange = { draftVal = it }, label = { Text("Valuation summary") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = draftNotes, onValueChange = { draftNotes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
                    SoftPillButton(
                        text = "Save & Verify",
                        compact = true,
                        containerColor = SecondMindColors.EmeraldPrivacy,
                        contentColor = Color.White,
                        onClick = {
                            onVerifySave(draftName, draftInd, draftBm, draftProd, draftRev, draftVal, draftNotes)
                            editing = false
                        }
                    )
                }
            }
        }

        item {
            MindSurfaceCard {
                Text("Related People (${uiState.companyPeople.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (uiState.companyPeople.isEmpty()) {
                    Text("No people linked to ${company.canonicalName} yet.", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.MutedText)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        uiState.companyPeople.forEach { p ->
                            FilterChip(
                                selected = false,
                                onClick = { onOpenPerson(p.personId) },
                                label = { Text("${p.canonicalName}${if (p.designation.isNotBlank()) " (${p.designation})" else ""}", style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }
            }
        }

        item {
            MindSurfaceCard {
                Text("Financial Mentions (${uiState.companyFinancials.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (uiState.companyFinancials.isEmpty()) {
                    Text("No financial claims recorded for ${company.canonicalName}.", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.MutedText)
                } else {
                    uiState.companyFinancials.forEach { f ->
                        Text(
                            "• ${f.rawAmountText} (${formatHumanEnum(f.metricType.name)} • ${formatHumanEnum(f.statementKind.name)}): \"${f.originalStatement}\"",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        item {
            MindSurfaceCard {
                Text("Opportunities & Risks (${uiState.companyOpportunities.size + uiState.companyRisks.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                uiState.companyOpportunities.forEach { o ->
                    Text("• [Opportunity · ${formatHumanEnum(o.stage.name)}] ${o.title}", style = MaterialTheme.typography.bodySmall)
                }
                uiState.companyRisks.forEach { r ->
                    Text("• [Risk · ${r.severity.name}] ${r.description}", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.CoralAlert)
                }
                if (uiState.companyOpportunities.isEmpty() && uiState.companyRisks.isEmpty()) {
                    Text("No opportunities or risks linked yet.", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.MutedText)
                }
            }
        }

        item {
            MindSurfaceCard {
                Text("Conversation History (${uiState.companyLinks.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (uiState.companyLinks.isEmpty()) {
                    Text("No linked conversations yet.", style = MaterialTheme.typography.bodySmall, color = SecondMindColors.MutedText)
                } else {
                    uiState.companyLinks.forEachIndexed { idx, link ->
                        if (idx > 0) HorizontalDivider(thickness = 0.5.dp, color = SecondMindColors.HairlineBorder)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenMeetingDetail(link.sessionId) }
                                .padding(vertical = 4.dp)
                        ) {
                            Text(dateFmt.format(Date(link.mentionTimestampMs)), style = MaterialTheme.typography.labelSmall, color = SecondMindColors.CyanAccent)
                            if (link.snippet.isNotBlank()) {
                                Text(link.snippet, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMergeDialog) {
        val candidates = uiState.companies.filter { it.companyId != company.companyId }
        AlertDialog(
            onDismissRequest = { showMergeDialog = false },
            containerColor = SecondMindColors.CardSurface,
            title = { Text("Merge ${company.canonicalName} into…") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    candidates.forEach { target ->
                        TextButton(onClick = {
                            onMergeInto(target.companyId)
                            showMergeDialog = false
                        }) {
                            Text(target.canonicalName)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showMergeDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AddPersonDialog(
    onDismiss: () -> Unit,
    onSave: (name: String, org: String, desig: String, rel: String, contact: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var org by remember { mutableStateOf("") }
    var desig by remember { mutableStateOf("") }
    var rel by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text("Add Person") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Full Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = org, onValueChange = { org = it }, label = { Text("Company / Organization") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = desig, onValueChange = { desig = it }, label = { Text("Designation") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = rel, onValueChange = { rel = it }, label = { Text("Relationship (Investor, Founder, Lawyer…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = contact, onValueChange = { contact = it }, label = { Text("Contact association") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = name.trim().isNotEmpty(), onClick = { onSave(name, org, desig, rel, contact) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AddCompanyDialog(
    onDismiss: () -> Unit,
    onSave: (name: String, ind: String, bm: String, prod: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var ind by remember { mutableStateOf("") }
    var bm by remember { mutableStateOf("") }
    var prod by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SecondMindColors.CardSurface,
        title = { Text("Add Company") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Company Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = ind, onValueChange = { ind = it }, label = { Text("Industry") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = bm, onValueChange = { bm = it }, label = { Text("Business Model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = prod, onValueChange = { prod = it }, label = { Text("Products / Services") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = name.trim().isNotEmpty(), onClick = { onSave(name, ind, bm, prod) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
