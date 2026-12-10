package com.personalai.primary.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personalai.primary.data.db.CommitmentEntity
import com.personalai.primary.data.db.CommitmentOwnerRole
import com.personalai.primary.data.db.CommitmentStatus
import com.personalai.primary.data.db.CompanyEntity
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionEntity
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.EmbeddingOwnerType
import com.personalai.primary.data.db.EvidenceReferenceEntity
import com.personalai.primary.data.db.ExecutiveGraphDao
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.FinancialRecordEntity
import com.personalai.primary.data.db.OpenQuestionEntity
import com.personalai.primary.data.db.OpportunityEntity
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.OpportunityType
import com.personalai.primary.data.db.PersonEntity
import com.personalai.primary.data.db.RelationshipEntity
import com.personalai.primary.data.db.RiskEntity
import com.personalai.primary.data.db.RiskSeverity
import com.personalai.primary.data.db.StatementKind
import com.personalai.primary.data.db.VerificationStatus
import com.personalai.primary.executive.ExecutiveIntelligenceEngine
import com.personalai.primary.executive.ExecutiveIntelligenceSnapshot
import com.personalai.primary.memory.DueTimeParser
import com.personalai.primary.memory.MemorySearchEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class ExecutiveIntelligenceUiState(
    val snapshot: ExecutiveIntelligenceSnapshot = ExecutiveIntelligenceSnapshot(),
    val searchQuery: String = "",
    val notice: String? = null
)

@HiltViewModel
class ExecutiveIntelligenceViewModel @Inject constructor(
    private val executiveDao: ExecutiveIntelligenceDao,
    private val executiveGraphDao: ExecutiveGraphDao,
    private val searchEngine: MemorySearchEngine
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    private val _notice = MutableStateFlow<String?>(null)

    @Suppress("UNCHECKED_CAST")
    val uiState: StateFlow<ExecutiveIntelligenceUiState> = combine(
        listOf(
            executiveDao.observeCommitments(300),
            executiveDao.observeDecisions(300),
            executiveDao.observeOpportunities(300),
            executiveDao.observeRisks(300),
            executiveDao.observeFinancialRecords(300),
            executiveDao.observeAllOpenQuestions(200),
            executiveGraphDao.observeAllPeople(),
            executiveGraphDao.observeAllCompanies(),
            executiveGraphDao.observeAllRelationships(300),
            executiveDao.observeRecentConversations(120),
            executiveDao.observeRecentEvidence(400),
            _searchQuery,
            _notice
        )
    ) { vals ->
        val query = vals[11] as String
        val notice = vals[12] as String?
        val snapshot = ExecutiveIntelligenceEngine.buildSnapshot(
            nowMs = System.currentTimeMillis(),
            commitments = vals[0] as List<CommitmentEntity>,
            decisions = vals[1] as List<DecisionEntity>,
            opportunities = vals[2] as List<OpportunityEntity>,
            risks = vals[3] as List<RiskEntity>,
            financials = vals[4] as List<FinancialRecordEntity>,
            openQuestions = vals[5] as List<OpenQuestionEntity>,
            people = vals[6] as List<PersonEntity>,
            companies = vals[7] as List<CompanyEntity>,
            relationships = vals[8] as List<RelationshipEntity>,
            sessions = vals[9] as List<ConversationSessionEntity>,
            evidenceReferences = vals[10] as List<EvidenceReferenceEntity>,
            searchQuery = query
        )
        ExecutiveIntelligenceUiState(
            snapshot = snapshot,
            searchQuery = query,
            notice = notice
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), ExecutiveIntelligenceUiState())

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun clearNotice() {
        _notice.value = null
    }

    fun toggleCommitmentComplete(item: CommitmentEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val nextStatus = if (item.status == CommitmentStatus.COMPLETED) {
                if (item.dueAtMs != null && item.dueAtMs < now) CommitmentStatus.OVERDUE else CommitmentStatus.PENDING
            } else {
                CommitmentStatus.COMPLETED
            }
            executiveDao.updateCommitmentStatus(
                commitmentId = item.commitmentId,
                status = nextStatus,
                verificationStatus = VerificationStatus.USER_VERIFIED,
                updatedAtMs = now
            )
            _notice.value = if (nextStatus == CommitmentStatus.COMPLETED) {
                "Commitment marked completed."
            } else {
                "Commitment reopened."
            }
        }
    }

    fun verifyCommitment(commitmentId: String, currentStatus: CommitmentStatus) {
        viewModelScope.launch(Dispatchers.IO) {
            executiveDao.updateCommitmentStatus(
                commitmentId = commitmentId,
                status = currentStatus,
                verificationStatus = VerificationStatus.USER_VERIFIED,
                updatedAtMs = System.currentTimeMillis()
            )
            _notice.value = "Commitment verified."
        }
    }

    fun cancelCommitment(commitmentId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            executiveDao.updateCommitmentStatus(
                commitmentId = commitmentId,
                status = CommitmentStatus.CANCELLED,
                verificationStatus = VerificationStatus.USER_VERIFIED,
                updatedAtMs = System.currentTimeMillis()
            )
            _notice.value = "Commitment cancelled."
        }
    }

    fun addManualCommitment(
        ownerName: String,
        ownerRole: CommitmentOwnerRole,
        recipientName: String,
        actionText: String,
        dueLabel: String
    ) {
        val cleanAction = actionText.trim()
        if (cleanAction.isEmpty()) {
            _notice.value = "Commitment action cannot be empty."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val cleanOwner = ownerName.trim().ifBlank {
                if (ownerRole == CommitmentOwnerRole.PRINCIPAL) "Principal" else "External Contact"
            }
            val cleanRecip = recipientName.trim().takeIf { it.isNotEmpty() }
            val cleanDueInput = dueLabel.trim().takeIf { it.isNotEmpty() }
            val parsedDue = DueTimeParser.parseDueTime(
                dueLabel = cleanDueInput,
                fallbackText = cleanAction,
                referenceMs = now
            )
            val entity = CommitmentEntity(
                commitmentId = UUID.randomUUID().toString(),
                ownerRole = ownerRole,
                ownerName = cleanOwner,
                recipientName = cleanRecip,
                actionText = cleanAction,
                dueAtMs = parsedDue?.dueAtMs,
                dueLabel = cleanDueInput ?: parsedDue?.formattedLabel,
                status = CommitmentStatus.PENDING,
                sessionId = "manual_notes",
                sourceTranscriptId = "manual_commitment_$now",
                confidence = 1.0f,
                verificationStatus = VerificationStatus.USER_VERIFIED,
                createdAtMs = now,
                updatedAtMs = now
            )
            executiveDao.insertCommitments(listOf(entity))
            runCatching {
                searchEngine.indexExecutiveRecord(
                    EmbeddingOwnerType.COMMITMENT,
                    entity.commitmentId,
                    "${entity.ownerName} ${entity.recipientName.orEmpty()} ${entity.actionText}"
                )
            }
            _notice.value = "Added verified commitment."
        }
    }

    fun updateDecision(
        decisionId: String,
        status: DecisionStatus,
        attributionType: DecisionAttributionType,
        verify: Boolean = true
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            executiveDao.updateDecisionStatusAndAttribution(
                decisionId = decisionId,
                status = status,
                attributionType = attributionType,
                verificationStatus = if (verify) VerificationStatus.USER_VERIFIED else VerificationStatus.EXTRACTED,
                updatedAtMs = System.currentTimeMillis()
            )
            _notice.value = "Updated ${attributionType.name.lowercase()} -> ${status.name.lowercase()}."
        }
    }

    fun addManualDecision(
        title: String,
        description: String,
        ownerName: String,
        status: DecisionStatus,
        attributionType: DecisionAttributionType
    ) {
        val cleanTitle = title.trim()
        val cleanDesc = description.trim().ifBlank { cleanTitle }
        if (cleanTitle.isEmpty()) {
            _notice.value = "Decision title cannot be empty."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val entity = DecisionEntity(
                decisionId = UUID.randomUUID().toString(),
                title = cleanTitle,
                description = cleanDesc,
                ownerName = ownerName.trim().takeIf { it.isNotEmpty() } ?: "Principal",
                attributionType = attributionType,
                status = status,
                sessionId = "manual_notes",
                sourceTranscriptId = "manual_decision_$now",
                decidedAtMs = now,
                confidence = 1.0f,
                verificationStatus = VerificationStatus.USER_VERIFIED,
                createdAtMs = now,
                updatedAtMs = now
            )
            executiveDao.insertDecisions(listOf(entity))
            runCatching {
                searchEngine.indexExecutiveRecord(
                    EmbeddingOwnerType.DECISION,
                    entity.decisionId,
                    "${entity.title} ${entity.description}"
                )
            }
            _notice.value = "Saved decision record."
        }
    }

    fun updateOpportunityStage(
        opportunityId: String,
        stage: OpportunityStage,
        nextStep: String?,
        verify: Boolean = true
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            executiveDao.updateOpportunityStage(
                opportunityId = opportunityId,
                stage = stage,
                nextStep = nextStep?.trim()?.takeIf { it.isNotEmpty() },
                verificationStatus = if (verify) VerificationStatus.USER_VERIFIED else VerificationStatus.UNVERIFIED,
                updatedAtMs = System.currentTimeMillis()
            )
            _notice.value = "Opportunity moved to ${stage.name.lowercase().replace('_', ' ')}."
        }
    }

    fun addManualOpportunity(
        title: String,
        description: String,
        type: OpportunityType,
        relatedEntity: String,
        valueText: String,
        nextStep: String,
        stage: OpportunityStage
    ) {
        val cleanTitle = title.trim()
        val cleanDesc = description.trim().ifBlank { cleanTitle }
        if (cleanTitle.isEmpty()) {
            _notice.value = "Opportunity title cannot be empty."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val entity = OpportunityEntity(
                opportunityId = UUID.randomUUID().toString(),
                title = cleanTitle,
                description = cleanDesc,
                opportunityType = type,
                relatedEntityName = relatedEntity.trim().takeIf { it.isNotEmpty() },
                potentialValueText = valueText.trim().takeIf { it.isNotEmpty() },
                nextStep = nextStep.trim().takeIf { it.isNotEmpty() },
                stage = stage,
                sessionId = "manual_notes",
                sourceTranscriptId = "manual_opp_$now",
                confidence = 1.0f,
                verificationStatus = VerificationStatus.USER_VERIFIED,
                createdAtMs = now,
                updatedAtMs = now
            )
            executiveDao.insertOpportunities(listOf(entity))
            runCatching {
                searchEngine.indexExecutiveRecord(
                    EmbeddingOwnerType.OPPORTUNITY,
                    entity.opportunityId,
                    "${entity.title} ${entity.description} ${entity.relatedEntityName.orEmpty()}"
                )
            }
            _notice.value = "Added pipeline entry."
        }
    }

    fun updateFinancialClaim(
        financialId: String,
        statementKind: StatementKind,
        verify: Boolean
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            executiveDao.updateFinancialVerification(
                financialId = financialId,
                statementKind = statementKind,
                verificationStatus = if (verify) VerificationStatus.USER_VERIFIED else VerificationStatus.UNVERIFIED,
                updatedAtMs = System.currentTimeMillis()
            )
            _notice.value = "Updated financial attribution to ${statementKind.name.lowercase()}."
        }
    }

    fun updateRisk(
        riskId: String,
        severity: RiskSeverity,
        verify: Boolean = true
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            executiveDao.updateRiskVerification(
                riskId = riskId,
                severity = severity,
                verificationStatus = if (verify) VerificationStatus.USER_VERIFIED else VerificationStatus.UNVERIFIED,
                updatedAtMs = System.currentTimeMillis()
            )
            _notice.value = "Risk severity updated to ${severity.name.lowercase()}."
        }
    }

    fun markQuestionAnswered(
        questionId: String,
        answered: Boolean,
        answerSummary: String?
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            executiveDao.markQuestionAnswered(
                questionId = questionId,
                isAnswered = answered,
                answerSummary = answerSummary?.trim()?.takeIf { it.isNotEmpty() },
                updatedAtMs = System.currentTimeMillis()
            )
            _notice.value = if (answered) "Question marked resolved." else "Question reopened."
        }
    }
}
