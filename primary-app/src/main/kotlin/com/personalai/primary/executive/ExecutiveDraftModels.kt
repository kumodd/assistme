package com.personalai.primary.executive

import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CommitmentOwnerRole
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.EntityKind
import com.personalai.primary.data.db.FinancialMetricType
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.OpportunityType
import com.personalai.primary.data.db.RelationshipType
import com.personalai.primary.data.db.RiskSeverity
import com.personalai.primary.data.db.StatementKind
import com.personalai.primary.data.db.VerificationStatus

data class DecisionDraft(
    val title: String,
    val description: String,
    val ownerName: String? = null,
    val participants: List<String> = emptyList(),
    val supportingContext: String = "",
    val attributionType: DecisionAttributionType = DecisionAttributionType.DECISION,
    val status: DecisionStatus = DecisionStatus.DECIDED,
    val quoteText: String,
    val confidence: Float = 0.75f,
    val verificationStatus: VerificationStatus = VerificationStatus.EXTRACTED
)

data class CommitmentDraft(
    val ownerRole: CommitmentOwnerRole = CommitmentOwnerRole.UNKNOWN,
    val ownerName: String = "Unknown",
    val recipientName: String? = null,
    val actionText: String,
    val dueAtMs: Long? = null,
    val dueLabel: String? = null,
    val quoteText: String,
    val confidence: Float = 0.75f,
    val verificationStatus: VerificationStatus = VerificationStatus.EXTRACTED
)

data class OpportunityDraft(
    val title: String,
    val description: String,
    val opportunityType: OpportunityType = OpportunityType.INVESTMENT,
    val relatedEntityName: String? = null,
    val potentialValueText: String? = null,
    val nextStep: String? = null,
    val stage: OpportunityStage = OpportunityStage.MENTIONED,
    val quoteText: String,
    val confidence: Float = 0.72f,
    val verificationStatus: VerificationStatus = VerificationStatus.UNVERIFIED
)

data class RiskDraft(
    val description: String,
    val relatedEntityName: String? = null,
    val severity: RiskSeverity = RiskSeverity.MEDIUM,
    val quoteText: String,
    val confidence: Float = 0.72f,
    val verificationStatus: VerificationStatus = VerificationStatus.UNVERIFIED
)

data class FinancialRecordDraft(
    val metricType: FinancialMetricType = FinancialMetricType.OTHER,
    val amountValue: Double? = null,
    val currency: String = "",
    val rawAmountText: String,
    val periodLabel: String? = null,
    val relatedEntityName: String? = null,
    val statementKind: StatementKind = StatementKind.TENTATIVE,
    val originalStatement: String,
    val confidence: Float = 0.75f,
    val verificationStatus: VerificationStatus = VerificationStatus.UNVERIFIED
)

data class OpenQuestionDraft(
    val questionText: String,
    val responsibleName: String? = null,
    val quoteText: String,
    val confidence: Float = 0.75f,
    val verificationStatus: VerificationStatus = VerificationStatus.EXTRACTED
)

data class PersonDraft(
    val name: String,
    val organization: String = "",
    val designation: String = "",
    val roleLabel: String = "",
    val relationshipToPrincipal: String = "",
    val contactAssociation: String = "",
    val quoteText: String = "",
    val confidence: Float = 0.75f
)

data class CompanyDraft(
    val name: String,
    val industry: String = "",
    val businessModel: String = "",
    val productsSummary: String = "",
    val revenueSummary: String = "",
    val valuationSummary: String = "",
    val quoteText: String = "",
    val confidence: Float = 0.75f
)

data class RelationshipDraft(
    val fromName: String,
    val fromType: EntityKind = EntityKind.PERSON,
    val toName: String,
    val toType: EntityKind = EntityKind.COMPANY,
    val relationshipType: RelationshipType = RelationshipType.OTHER,
    val description: String = "",
    val quoteText: String = "",
    val confidence: Float = 0.74f
)

data class ExecutiveExtractionBundle(
    val decisions: List<DecisionDraft> = emptyList(),
    val commitments: List<CommitmentDraft> = emptyList(),
    val opportunities: List<OpportunityDraft> = emptyList(),
    val risks: List<RiskDraft> = emptyList(),
    val financials: List<FinancialRecordDraft> = emptyList(),
    val questions: List<OpenQuestionDraft> = emptyList(),
    val people: List<PersonDraft> = emptyList(),
    val companies: List<CompanyDraft> = emptyList(),
    val relationships: List<RelationshipDraft> = emptyList()
)

data class ExecutiveExtractionContext(
    val sessionId: String,
    val segmentId: String,
    val transcriptId: String,
    val captureMode: CaptureMode = CaptureMode.AMBIENT,
    val speakerLabel: String? = null,
    val startTimestampMs: Long,
    val endTimestampMs: Long,
    val language: String = "hi-en"
)
