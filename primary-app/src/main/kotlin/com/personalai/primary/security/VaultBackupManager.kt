package com.personalai.primary.security

import androidx.room.withTransaction
import com.personalai.primary.data.db.AliasMatchType
import com.personalai.primary.data.db.AsrProcessingStatus
import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CertaintyLevel
import com.personalai.primary.data.db.CommitmentEntity
import com.personalai.primary.data.db.CommitmentOwnerRole
import com.personalai.primary.data.db.CommitmentStatus
import com.personalai.primary.data.db.CompanyEntity
import com.personalai.primary.data.db.ConversationEntityLinkEntity
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionEntity
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.DiarizationStatus
import com.personalai.primary.data.db.EntityAliasEntity
import com.personalai.primary.data.db.EntityKind
import com.personalai.primary.data.db.EvidenceOwnerType
import com.personalai.primary.data.db.EvidenceReferenceEntity
import com.personalai.primary.data.db.ExecutiveGraphDao
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.FinancialMetricType
import com.personalai.primary.data.db.FinancialRecordEntity
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.MemoryExtractionStatus
import com.personalai.primary.data.db.MemoryItemEntity
import com.personalai.primary.data.db.OpenQuestionEntity
import com.personalai.primary.data.db.OpportunityEntity
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.OpportunityType
import com.personalai.primary.data.db.PersonEntity
import com.personalai.primary.data.db.PrimaryDatabase
import com.personalai.primary.data.db.RelationshipEntity
import com.personalai.primary.data.db.RelationshipType
import com.personalai.primary.data.db.RiskEntity
import com.personalai.primary.data.db.RiskSeverity
import com.personalai.primary.data.db.SovereignSyncDao
import com.personalai.primary.data.db.StatementKind
import com.personalai.primary.data.db.SummaryEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SyncedSegmentEntity
import com.personalai.primary.data.db.SyncedSessionEntity
import com.personalai.primary.data.db.TaskReminderEntity
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.data.db.TranscriptEntity
import com.personalai.primary.data.db.VerificationStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

data class VaultBackupSummary(
    val exportedAtMs: Long,
    val transcriptCount: Int,
    val memoryCount: Int,
    val taskCount: Int,
    val commitmentCount: Int,
    val decisionCount: Int,
    val opportunityCount: Int,
    val personCount: Int,
    val companyCount: Int,
    val backupBytes: Int
)

@Serializable
private data class BackupSyncedSessionDto(
    val sessionId: String,
    val deviceId: String,
    val firstSegmentAtMs: Long,
    val lastSegmentAtMs: Long,
    val segmentCount: Int
)

@Serializable
private data class BackupSegmentStubDto(
    val segmentId: String,
    val sessionId: String,
    val sequenceNumber: Long,
    val startTimestampMs: Long,
    val endTimestampMs: Long,
    val durationMs: Long,
    val checksum: String,
    val syncedAtMs: Long,
    val asrStatus: String
)

@Serializable
private data class BackupTranscriptDto(
    val transcriptId: String,
    val segmentId: String,
    val sessionId: String,
    val text: String,
    val language: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val confidence: Float,
    val speakerLabel: String? = null,
    val asrProvider: String,
    val createdAtMs: Long,
    val memoryExtractionStatus: String
)

@Serializable
private data class BackupMemoryDto(
    val memoryId: String,
    val category: String,
    val title: String,
    val content: String,
    val sourceTranscriptId: String,
    val sourceSegmentId: String,
    val sessionId: String,
    val sourceTimestampMs: Long,
    val confidence: Float,
    val certaintyLevel: String,
    val entitiesCsv: String,
    val extractedAtMs: Long,
    val isArchived: Boolean,
    val isPinned: Boolean,
    val updatedAtMs: Long
)

@Serializable
private data class BackupTaskDto(
    val taskId: String,
    val memoryId: String? = null,
    val sourceTranscriptId: String,
    val title: String,
    val notes: String,
    val dueAtMs: Long? = null,
    val dueLabel: String? = null,
    val status: String,
    val createdAtMs: Long,
    val priority: Int
)

@Serializable
private data class BackupSummaryDto(
    val summaryId: String,
    val summaryType: String,
    val title: String,
    val periodStartMs: Long,
    val periodEndMs: Long,
    val sessionId: String? = null,
    val markdownBody: String,
    val keyDecisionsJson: String,
    val pendingTasksJson: String,
    val followUpsJson: String,
    val sourceTranscriptIdsJson: String,
    val createdAtMs: Long
)

@Serializable
private data class BackupConversationSessionDto(
    val sessionId: String,
    val captureMode: String,
    val title: String,
    val category: String,
    val participantsCsv: String,
    val consentConfirmed: Boolean,
    val preserveAudio: Boolean,
    val summaryId: String? = null,
    val diarizationStatus: String,
    val diarizationNote: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
private data class BackupEvidenceDto(
    val evidenceId: String,
    val ownerType: String,
    val ownerId: String,
    val sessionId: String,
    val segmentId: String? = null,
    val transcriptId: String? = null,
    val speakerLabel: String? = null,
    val timestampStartMs: Long,
    val timestampEndMs: Long,
    val quoteText: String,
    val confidence: Float,
    val verificationStatus: String,
    val createdAtMs: Long
)

@Serializable
private data class BackupDecisionDto(
    val decisionId: String,
    val title: String,
    val description: String,
    val ownerName: String? = null,
    val participantsCsv: String,
    val supportingContext: String,
    val attributionType: String,
    val status: String,
    val sessionId: String,
    val sourceTranscriptId: String,
    val decidedAtMs: Long,
    val confidence: Float,
    val verificationStatus: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
private data class BackupCommitmentDto(
    val commitmentId: String,
    val ownerRole: String,
    val ownerName: String,
    val recipientName: String? = null,
    val actionText: String,
    val dueAtMs: Long? = null,
    val dueLabel: String? = null,
    val status: String,
    val linkedTaskId: String? = null,
    val sessionId: String,
    val sourceTranscriptId: String,
    val confidence: Float,
    val verificationStatus: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
private data class BackupOpportunityDto(
    val opportunityId: String,
    val title: String,
    val description: String,
    val opportunityType: String,
    val relatedEntityName: String? = null,
    val potentialValueText: String? = null,
    val nextStep: String? = null,
    val stage: String,
    val sessionId: String,
    val sourceTranscriptId: String,
    val confidence: Float,
    val verificationStatus: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
private data class BackupRiskDto(
    val riskId: String,
    val description: String,
    val relatedEntityName: String? = null,
    val severity: String,
    val sessionId: String,
    val sourceTranscriptId: String,
    val confidence: Float,
    val verificationStatus: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
private data class BackupFinancialDto(
    val financialId: String,
    val metricType: String,
    val amountValue: Double? = null,
    val currency: String,
    val rawAmountText: String,
    val periodLabel: String? = null,
    val relatedEntityName: String? = null,
    val statementKind: String,
    val originalStatement: String,
    val sessionId: String,
    val sourceTranscriptId: String,
    val confidence: Float,
    val verificationStatus: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
private data class BackupOpenQuestionDto(
    val questionId: String,
    val questionText: String,
    val isAnswered: Boolean,
    val answerSummary: String? = null,
    val responsibleName: String? = null,
    val sessionId: String,
    val sourceTranscriptId: String,
    val confidence: Float,
    val verificationStatus: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
private data class BackupPersonDto(
    val personId: String,
    val canonicalName: String,
    val normalizedName: String,
    val primaryCompanyId: String? = null,
    val organization: String,
    val designation: String,
    val roleLabel: String,
    val relationshipToPrincipal: String,
    val contactAssociation: String,
    val isPrincipal: Boolean,
    val notes: String,
    val mentionCount: Int,
    val firstSeenAtMs: Long,
    val lastInteractionAtMs: Long,
    val verificationStatus: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
private data class BackupCompanyDto(
    val companyId: String,
    val canonicalName: String,
    val normalizedName: String,
    val industry: String,
    val businessModel: String,
    val productsSummary: String,
    val revenueSummary: String,
    val valuationSummary: String,
    val notes: String,
    val mentionCount: Int,
    val firstSeenAtMs: Long,
    val lastMentionedAtMs: Long,
    val verificationStatus: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
private data class BackupRelationshipDto(
    val relationshipId: String,
    val fromEntityType: String,
    val fromEntityId: String,
    val fromEntityName: String,
    val toEntityType: String,
    val toEntityId: String,
    val toEntityName: String,
    val relationshipType: String,
    val description: String,
    val sessionId: String? = null,
    val sourceTranscriptId: String? = null,
    val confidence: Float,
    val verificationStatus: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Serializable
private data class BackupEntityLinkDto(
    val linkId: String,
    val sessionId: String,
    val transcriptId: String? = null,
    val entityType: String,
    val entityId: String,
    val mentionTimestampMs: Long,
    val snippet: String
)

@Serializable
private data class VaultBackupBodyDto(
    val schemaVersion: Int = 1,
    val exportedAtMs: Long,
    val includesBiometricVoiceprints: Boolean = false,
    val syncedSessions: List<BackupSyncedSessionDto> = emptyList(),
    val segmentStubs: List<BackupSegmentStubDto> = emptyList(),
    val transcripts: List<BackupTranscriptDto> = emptyList(),
    val memories: List<BackupMemoryDto> = emptyList(),
    val tasks: List<BackupTaskDto> = emptyList(),
    val summaries: List<BackupSummaryDto> = emptyList(),
    val conversationSessions: List<BackupConversationSessionDto> = emptyList(),
    val evidenceReferences: List<BackupEvidenceDto> = emptyList(),
    val decisions: List<BackupDecisionDto> = emptyList(),
    val commitments: List<BackupCommitmentDto> = emptyList(),
    val opportunities: List<BackupOpportunityDto> = emptyList(),
    val risks: List<BackupRiskDto> = emptyList(),
    val financials: List<BackupFinancialDto> = emptyList(),
    val openQuestions: List<BackupOpenQuestionDto> = emptyList(),
    val people: List<BackupPersonDto> = emptyList(),
    val companies: List<BackupCompanyDto> = emptyList(),
    val relationships: List<BackupRelationshipDto> = emptyList(),
    val entityLinks: List<BackupEntityLinkDto> = emptyList()
)

@Serializable
private data class VaultBackupEnvelopeDto(
    val payloadSha256: String,
    val bodyJson: String
)

/**
 * Exports and restores encrypted offline `.sunbo.enc` executive vault backups.
 * Explicitly excludes sensitive biometric voiceprint embeddings by default.
 */
@Singleton
class VaultBackupManager @Inject constructor(
    private val db: PrimaryDatabase,
    private val syncDao: SovereignSyncDao,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val executiveGraphDao: ExecutiveGraphDao,
    private val transcriptDao: TranscriptDao,
    private val memoryDao: MemoryDao
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun exportEncryptedBackup(
        outputStream: OutputStream,
        passphrase: String
    ): Result<VaultBackupSummary> = runCatching {
        val now = System.currentTimeMillis()
        val sessions = syncDao.getRecentSessions(1_000)
        val segments = syncDao.getRecentSegments(2_500)
        val transcripts = syncDao.getRecentTranscripts(2_500)
        val memories = syncDao.getAllMemories(3_000)
        val tasks = syncDao.getAllTasks(1_500)
        val summaries = syncDao.getAllSummaries(400)
        val convSessions = executiveDao.getRecentConversations(1_000)
        val evidence = executiveDao.getRecentEvidence(2_000)
        val decisions = executiveDao.getAllDecisions(1_500)
        val commitments = executiveDao.getAllCommitments(1_500)
        val opportunities = executiveDao.getAllOpportunities(1_000)
        val risks = executiveDao.getAllRisks(1_000)
        val financials = executiveDao.getAllFinancialRecords(1_000)
        val questions = executiveDao.getAllOpenQuestions(1_000)
        val people = executiveGraphDao.getAllPeople()
        val companies = executiveGraphDao.getAllCompanies()

        val relationships = buildList {
            people.forEach { addAll(executiveGraphDao.getRelationshipsForEntity(EntityKind.PERSON, it.personId)) }
            companies.forEach { addAll(executiveGraphDao.getRelationshipsForEntity(EntityKind.COMPANY, it.companyId)) }
        }.distinctBy { it.relationshipId }

        val links = buildList {
            people.forEach { addAll(executiveGraphDao.getLinksForEntity(EntityKind.PERSON, it.personId, 60)) }
            companies.forEach { addAll(executiveGraphDao.getLinksForEntity(EntityKind.COMPANY, it.companyId, 60)) }
        }.distinctBy { it.linkId }

        val body = VaultBackupBodyDto(
            schemaVersion = 1,
            exportedAtMs = now,
            includesBiometricVoiceprints = false,
            syncedSessions = sessions.map {
                BackupSyncedSessionDto(it.sessionId, it.deviceId, it.firstSegmentAtMs, it.lastSegmentAtMs, it.segmentCount)
            },
            segmentStubs = segments.map {
                BackupSegmentStubDto(
                    it.segmentId, it.sessionId, it.sequenceNumber, it.startTimestampMs,
                    it.endTimestampMs, it.durationMs, it.checksum, it.syncedAtMs, it.asrStatus.name
                )
            },
            transcripts = transcripts.map {
                BackupTranscriptDto(
                    it.transcriptId, it.segmentId, it.sessionId, it.text, it.language,
                    it.startTimeMs, it.endTimeMs, it.confidence, it.speakerLabel, it.asrProvider,
                    it.createdAtMs, it.memoryExtractionStatus.name
                )
            },
            memories = memories.map {
                BackupMemoryDto(
                    it.memoryId, it.category.name, it.title, it.content, it.sourceTranscriptId,
                    it.sourceSegmentId, it.sessionId, it.sourceTimestampMs, it.confidence,
                    it.certaintyLevel.name, it.entitiesCsv, it.extractedAtMs,
                    it.isArchived, it.isPinned, it.updatedAtMs
                )
            },
            tasks = tasks.map {
                BackupTaskDto(
                    it.taskId, it.memoryId, it.sourceTranscriptId, it.title, it.notes,
                    it.dueAtMs, it.dueLabel, it.status.name, it.createdAtMs, it.priority
                )
            },
            summaries = summaries.map {
                BackupSummaryDto(
                    it.summaryId, it.summaryType.name, it.title, it.periodStartMs, it.periodEndMs,
                    it.sessionId, it.markdownBody, it.keyDecisionsJson, it.pendingTasksJson,
                    it.followUpsJson, it.sourceTranscriptIdsJson, it.createdAtMs
                )
            },
            conversationSessions = convSessions.map {
                BackupConversationSessionDto(
                    it.sessionId, it.captureMode.name, it.title, it.category, it.participantsCsv,
                    it.consentConfirmed, it.preserveAudio, it.summaryId, it.diarizationStatus.name,
                    it.diarizationNote, it.createdAtMs, it.updatedAtMs
                )
            },
            evidenceReferences = evidence.map {
                BackupEvidenceDto(
                    it.evidenceId, it.ownerType.name, it.ownerId, it.sessionId, it.segmentId,
                    it.transcriptId, it.speakerLabel, it.timestampStartMs, it.timestampEndMs,
                    it.quoteText, it.confidence, it.verificationStatus.name, it.createdAtMs
                )
            },
            decisions = decisions.map {
                BackupDecisionDto(
                    it.decisionId, it.title, it.description, it.ownerName, it.participantsCsv,
                    it.supportingContext, it.attributionType.name, it.status.name, it.sessionId,
                    it.sourceTranscriptId, it.decidedAtMs, it.confidence, it.verificationStatus.name,
                    it.createdAtMs, it.updatedAtMs
                )
            },
            commitments = commitments.map {
                BackupCommitmentDto(
                    it.commitmentId, it.ownerRole.name, it.ownerName, it.recipientName, it.actionText,
                    it.dueAtMs, it.dueLabel, it.status.name, it.linkedTaskId, it.sessionId,
                    it.sourceTranscriptId, it.confidence, it.verificationStatus.name,
                    it.createdAtMs, it.updatedAtMs
                )
            },
            opportunities = opportunities.map {
                BackupOpportunityDto(
                    it.opportunityId, it.title, it.description, it.opportunityType.name,
                    it.relatedEntityName, it.potentialValueText, it.nextStep, it.stage.name,
                    it.sessionId, it.sourceTranscriptId, it.confidence, it.verificationStatus.name,
                    it.createdAtMs, it.updatedAtMs
                )
            },
            risks = risks.map {
                BackupRiskDto(
                    it.riskId, it.description, it.relatedEntityName, it.severity.name,
                    it.sessionId, it.sourceTranscriptId, it.confidence, it.verificationStatus.name,
                    it.createdAtMs, it.updatedAtMs
                )
            },
            financials = financials.map {
                BackupFinancialDto(
                    it.financialId, it.metricType.name, it.amountValue, it.currency,
                    it.rawAmountText, it.periodLabel, it.relatedEntityName, it.statementKind.name,
                    it.originalStatement, it.sessionId, it.sourceTranscriptId, it.confidence,
                    it.verificationStatus.name, it.createdAtMs, it.updatedAtMs
                )
            },
            openQuestions = questions.map {
                BackupOpenQuestionDto(
                    it.questionId, it.questionText, it.isAnswered, it.answerSummary,
                    it.responsibleName, it.sessionId, it.sourceTranscriptId, it.confidence,
                    it.verificationStatus.name, it.createdAtMs, it.updatedAtMs
                )
            },
            people = people.map {
                BackupPersonDto(
                    it.personId, it.canonicalName, it.normalizedName, it.primaryCompanyId,
                    it.organization, it.designation, it.roleLabel, it.relationshipToPrincipal,
                    it.contactAssociation, it.isPrincipal, it.notes, it.mentionCount,
                    it.firstSeenAtMs, it.lastInteractionAtMs, it.verificationStatus.name,
                    it.createdAtMs, it.updatedAtMs
                )
            },
            companies = companies.map {
                BackupCompanyDto(
                    it.companyId, it.canonicalName, it.normalizedName, it.industry,
                    it.businessModel, it.productsSummary, it.revenueSummary, it.valuationSummary,
                    it.notes, it.mentionCount, it.firstSeenAtMs, it.lastMentionedAtMs,
                    it.verificationStatus.name, it.createdAtMs, it.updatedAtMs
                )
            },
            relationships = relationships.map {
                BackupRelationshipDto(
                    it.relationshipId, it.fromEntityType.name, it.fromEntityId, it.fromEntityName,
                    it.toEntityType.name, it.toEntityId, it.toEntityName, it.relationshipType.name,
                    it.description, it.sessionId, it.sourceTranscriptId, it.confidence,
                    it.verificationStatus.name, it.createdAtMs, it.updatedAtMs
                )
            },
            entityLinks = links.map {
                BackupEntityLinkDto(
                    it.linkId, it.sessionId, it.transcriptId, it.entityType.name,
                    it.entityId, it.mentionTimestampMs, it.snippet
                )
            }
        )

        val bodyJson = json.encodeToString(body)
        val digest = VaultBackupCrypto.sha256Hex(bodyJson.toByteArray(Charsets.UTF_8))
        val envelopeJson = json.encodeToString(VaultBackupEnvelopeDto(digest, bodyJson))
        val encrypted = VaultBackupCrypto.encrypt(envelopeJson.toByteArray(Charsets.UTF_8), passphrase)

        outputStream.use { os ->
            os.write(encrypted)
            os.flush()
        }

        VaultBackupSummary(
            exportedAtMs = now,
            transcriptCount = transcripts.size,
            memoryCount = memories.size,
            taskCount = tasks.size,
            commitmentCount = commitments.size,
            decisionCount = decisions.size,
            opportunityCount = opportunities.size,
            personCount = people.size,
            companyCount = companies.size,
            backupBytes = encrypted.size
        )
    }

    suspend fun importEncryptedBackup(
        inputStream: InputStream,
        passphrase: String
    ): Result<VaultBackupSummary> = runCatching {
        val rawEncrypted = inputStream.use { it.readBytes() }
        val decrypted = VaultBackupCrypto.decrypt(rawEncrypted, passphrase)
        val envelope = json.decodeFromString<VaultBackupEnvelopeDto>(decrypted.toString(Charsets.UTF_8))
        val actualSha = VaultBackupCrypto.sha256Hex(envelope.bodyJson.toByteArray(Charsets.UTF_8))
        require(actualSha == envelope.payloadSha256) { "Backup integrity digest mismatch." }

        val body = json.decodeFromString<VaultBackupBodyDto>(envelope.bodyJson)
        val now = System.currentTimeMillis()

        db.withTransaction {
            val contentDao = db.syncedContentDao()
            body.syncedSessions.forEach {
                contentDao.upsertSession(SyncedSessionEntity(it.sessionId, it.deviceId, it.firstSegmentAtMs, it.lastSegmentAtMs, it.segmentCount))
            }
            // Ensure parent segments exist (marked audioDeleted=true since metadata backup does not embed raw audio)
            body.segmentStubs.forEach {
                val existing = contentDao.getSegment(it.segmentId)
                if (existing == null) {
                    contentDao.insertSegment(
                        SyncedSegmentEntity(
                            segmentId = it.segmentId,
                            sessionId = it.sessionId,
                            sequenceNumber = it.sequenceNumber,
                            startTimestampMs = it.startTimestampMs,
                            endTimestampMs = it.endTimestampMs,
                            durationMs = it.durationMs,
                            localEncryptedAudioPath = "",
                            wavSizeBytes = 0L,
                            checksum = it.checksum,
                            syncedAtMs = it.syncedAtMs,
                            asrStatus = runCatching { AsrProcessingStatus.valueOf(it.asrStatus) }.getOrDefault(AsrProcessingStatus.COMPLETED),
                            audioDeleted = true,
                            audioDeletedAtMs = now
                        )
                    )
                }
            }
            body.transcripts.forEach {
                transcriptDao.upsert(
                    TranscriptEntity(
                        transcriptId = it.transcriptId,
                        segmentId = it.segmentId,
                        sessionId = it.sessionId,
                        text = it.text,
                        language = it.language,
                        startTimeMs = it.startTimeMs,
                        endTimeMs = it.endTimeMs,
                        confidence = it.confidence,
                        speakerLabel = it.speakerLabel,
                        asrProvider = it.asrProvider,
                        createdAtMs = it.createdAtMs,
                        memoryExtractionStatus = runCatching { MemoryExtractionStatus.valueOf(it.memoryExtractionStatus) }.getOrDefault(MemoryExtractionStatus.COMPLETED)
                    )
                )
            }
            memoryDao.insertMemories(
                body.memories.map {
                    MemoryItemEntity(
                        memoryId = it.memoryId,
                        category = runCatching { MemoryCategory.valueOf(it.category) }.getOrDefault(MemoryCategory.FACT),
                        title = it.title,
                        content = it.content,
                        sourceTranscriptId = it.sourceTranscriptId,
                        sourceSegmentId = it.sourceSegmentId,
                        sessionId = it.sessionId,
                        sourceTimestampMs = it.sourceTimestampMs,
                        confidence = it.confidence,
                        certaintyLevel = runCatching { CertaintyLevel.valueOf(it.certaintyLevel) }.getOrDefault(CertaintyLevel.INFERRED_MEDIUM),
                        entitiesCsv = it.entitiesCsv,
                        extractedAtMs = it.extractedAtMs,
                        isArchived = it.isArchived,
                        isPinned = it.isPinned,
                        updatedAtMs = it.updatedAtMs
                    )
                }
            )
            memoryDao.insertTasks(
                body.tasks.map {
                    TaskReminderEntity(
                        taskId = it.taskId,
                        memoryId = it.memoryId,
                        sourceTranscriptId = it.sourceTranscriptId,
                        title = it.title,
                        notes = it.notes,
                        dueAtMs = it.dueAtMs,
                        dueLabel = it.dueLabel,
                        status = runCatching { TaskReminderStatus.valueOf(it.status) }.getOrDefault(TaskReminderStatus.OPEN),
                        notificationScheduled = false,
                        createdAtMs = it.createdAtMs,
                        priority = it.priority
                    )
                }
            )
            body.summaries.forEach {
                memoryDao.upsertSummary(
                    SummaryEntity(
                        summaryId = it.summaryId,
                        summaryType = runCatching { SummaryType.valueOf(it.summaryType) }.getOrDefault(SummaryType.DAILY),
                        title = it.title,
                        periodStartMs = it.periodStartMs,
                        periodEndMs = it.periodEndMs,
                        sessionId = it.sessionId,
                        markdownBody = it.markdownBody,
                        keyDecisionsJson = it.keyDecisionsJson,
                        pendingTasksJson = it.pendingTasksJson,
                        followUpsJson = it.followUpsJson,
                        sourceTranscriptIdsJson = it.sourceTranscriptIdsJson,
                        createdAtMs = it.createdAtMs
                    )
                )
            }
            body.conversationSessions.forEach {
                executiveDao.upsertConversationSession(
                    ConversationSessionEntity(
                        sessionId = it.sessionId,
                        captureMode = runCatching { CaptureMode.valueOf(it.captureMode) }.getOrDefault(CaptureMode.AMBIENT),
                        title = it.title,
                        category = it.category,
                        participantsCsv = it.participantsCsv,
                        consentConfirmed = it.consentConfirmed,
                        preserveAudio = it.preserveAudio,
                        summaryId = it.summaryId,
                        diarizationStatus = runCatching { DiarizationStatus.valueOf(it.diarizationStatus) }.getOrDefault(DiarizationStatus.PENDING),
                        diarizationNote = it.diarizationNote,
                        createdAtMs = it.createdAtMs,
                        updatedAtMs = it.updatedAtMs
                    )
                )
            }
            if (body.evidenceReferences.isNotEmpty()) {
                executiveDao.insertEvidence(
                    body.evidenceReferences.map {
                        EvidenceReferenceEntity(
                            evidenceId = it.evidenceId,
                            ownerType = runCatching { EvidenceOwnerType.valueOf(it.ownerType) }.getOrDefault(EvidenceOwnerType.MEMORY),
                            ownerId = it.ownerId,
                            sessionId = it.sessionId,
                            segmentId = it.segmentId,
                            transcriptId = it.transcriptId,
                            speakerLabel = it.speakerLabel,
                            timestampStartMs = it.timestampStartMs,
                            timestampEndMs = it.timestampEndMs,
                            quoteText = it.quoteText,
                            confidence = it.confidence,
                            verificationStatus = runCatching { VerificationStatus.valueOf(it.verificationStatus) }.getOrDefault(VerificationStatus.EXTRACTED),
                            createdAtMs = it.createdAtMs
                        )
                    }
                )
            }
            if (body.decisions.isNotEmpty()) {
                executiveDao.insertDecisions(
                    body.decisions.map {
                        DecisionEntity(
                            decisionId = it.decisionId,
                            title = it.title,
                            description = it.description,
                            ownerName = it.ownerName,
                            participantsCsv = it.participantsCsv,
                            supportingContext = it.supportingContext,
                            attributionType = runCatching { DecisionAttributionType.valueOf(it.attributionType) }.getOrDefault(DecisionAttributionType.DECISION),
                            status = runCatching { DecisionStatus.valueOf(it.status) }.getOrDefault(DecisionStatus.DECIDED),
                            sessionId = it.sessionId,
                            sourceTranscriptId = it.sourceTranscriptId,
                            decidedAtMs = it.decidedAtMs,
                            confidence = it.confidence,
                            verificationStatus = runCatching { VerificationStatus.valueOf(it.verificationStatus) }.getOrDefault(VerificationStatus.EXTRACTED),
                            createdAtMs = it.createdAtMs,
                            updatedAtMs = it.updatedAtMs
                        )
                    }
                )
            }
            if (body.commitments.isNotEmpty()) {
                executiveDao.insertCommitments(
                    body.commitments.map {
                        CommitmentEntity(
                            commitmentId = it.commitmentId,
                            ownerRole = runCatching { CommitmentOwnerRole.valueOf(it.ownerRole) }.getOrDefault(CommitmentOwnerRole.UNKNOWN),
                            ownerName = it.ownerName,
                            recipientName = it.recipientName,
                            actionText = it.actionText,
                            dueAtMs = it.dueAtMs,
                            dueLabel = it.dueLabel,
                            status = runCatching { CommitmentStatus.valueOf(it.status) }.getOrDefault(CommitmentStatus.PENDING),
                            linkedTaskId = it.linkedTaskId,
                            sessionId = it.sessionId,
                            sourceTranscriptId = it.sourceTranscriptId,
                            confidence = it.confidence,
                            verificationStatus = runCatching { VerificationStatus.valueOf(it.verificationStatus) }.getOrDefault(VerificationStatus.EXTRACTED),
                            createdAtMs = it.createdAtMs,
                            updatedAtMs = it.updatedAtMs
                        )
                    }
                )
            }
            if (body.opportunities.isNotEmpty()) {
                executiveDao.insertOpportunities(
                    body.opportunities.map {
                        OpportunityEntity(
                            opportunityId = it.opportunityId,
                            title = it.title,
                            description = it.description,
                            opportunityType = runCatching { OpportunityType.valueOf(it.opportunityType) }.getOrDefault(OpportunityType.INVESTMENT),
                            relatedEntityName = it.relatedEntityName,
                            potentialValueText = it.potentialValueText,
                            nextStep = it.nextStep,
                            stage = runCatching { OpportunityStage.valueOf(it.stage) }.getOrDefault(OpportunityStage.MENTIONED),
                            sessionId = it.sessionId,
                            sourceTranscriptId = it.sourceTranscriptId,
                            confidence = it.confidence,
                            verificationStatus = runCatching { VerificationStatus.valueOf(it.verificationStatus) }.getOrDefault(VerificationStatus.UNVERIFIED),
                            createdAtMs = it.createdAtMs,
                            updatedAtMs = it.updatedAtMs
                        )
                    }
                )
            }
            if (body.risks.isNotEmpty()) {
                executiveDao.insertRisks(
                    body.risks.map {
                        RiskEntity(
                            riskId = it.riskId,
                            description = it.description,
                            relatedEntityName = it.relatedEntityName,
                            severity = runCatching { RiskSeverity.valueOf(it.severity) }.getOrDefault(RiskSeverity.MEDIUM),
                            sessionId = it.sessionId,
                            sourceTranscriptId = it.sourceTranscriptId,
                            confidence = it.confidence,
                            verificationStatus = runCatching { VerificationStatus.valueOf(it.verificationStatus) }.getOrDefault(VerificationStatus.UNVERIFIED),
                            createdAtMs = it.createdAtMs,
                            updatedAtMs = it.updatedAtMs
                        )
                    }
                )
            }
            if (body.financials.isNotEmpty()) {
                executiveDao.insertFinancialRecords(
                    body.financials.map {
                        FinancialRecordEntity(
                            financialId = it.financialId,
                            metricType = runCatching { FinancialMetricType.valueOf(it.metricType) }.getOrDefault(FinancialMetricType.OTHER),
                            amountValue = it.amountValue,
                            currency = it.currency,
                            rawAmountText = it.rawAmountText,
                            periodLabel = it.periodLabel,
                            relatedEntityName = it.relatedEntityName,
                            statementKind = runCatching { StatementKind.valueOf(it.statementKind) }.getOrDefault(StatementKind.TENTATIVE),
                            originalStatement = it.originalStatement,
                            sessionId = it.sessionId,
                            sourceTranscriptId = it.sourceTranscriptId,
                            confidence = it.confidence,
                            verificationStatus = runCatching { VerificationStatus.valueOf(it.verificationStatus) }.getOrDefault(VerificationStatus.UNVERIFIED),
                            createdAtMs = it.createdAtMs,
                            updatedAtMs = it.updatedAtMs
                        )
                    }
                )
            }
            if (body.openQuestions.isNotEmpty()) {
                executiveDao.insertOpenQuestions(
                    body.openQuestions.map {
                        OpenQuestionEntity(
                            questionId = it.questionId,
                            questionText = it.questionText,
                            isAnswered = it.isAnswered,
                            answerSummary = it.answerSummary,
                            responsibleName = it.responsibleName,
                            sessionId = it.sessionId,
                            sourceTranscriptId = it.sourceTranscriptId,
                            confidence = it.confidence,
                            verificationStatus = runCatching { VerificationStatus.valueOf(it.verificationStatus) }.getOrDefault(VerificationStatus.EXTRACTED),
                            createdAtMs = it.createdAtMs,
                            updatedAtMs = it.updatedAtMs
                        )
                    }
                )
            }
            body.companies.forEach {
                executiveGraphDao.upsertCompany(
                    CompanyEntity(
                        companyId = it.companyId,
                        canonicalName = it.canonicalName,
                        normalizedName = it.normalizedName,
                        industry = it.industry,
                        businessModel = it.businessModel,
                        productsSummary = it.productsSummary,
                        revenueSummary = it.revenueSummary,
                        valuationSummary = it.valuationSummary,
                        notes = it.notes,
                        mentionCount = it.mentionCount,
                        firstSeenAtMs = it.firstSeenAtMs,
                        lastMentionedAtMs = it.lastMentionedAtMs,
                        verificationStatus = runCatching { VerificationStatus.valueOf(it.verificationStatus) }.getOrDefault(VerificationStatus.EXTRACTED),
                        createdAtMs = it.createdAtMs,
                        updatedAtMs = it.updatedAtMs
                    )
                )
            }
            body.people.forEach {
                executiveGraphDao.upsertPerson(
                    PersonEntity(
                        personId = it.personId,
                        canonicalName = it.canonicalName,
                        normalizedName = it.normalizedName,
                        primaryCompanyId = it.primaryCompanyId,
                        organization = it.organization,
                        designation = it.designation,
                        roleLabel = it.roleLabel,
                        relationshipToPrincipal = it.relationshipToPrincipal,
                        contactAssociation = it.contactAssociation,
                        voiceProfileId = null,
                        isPrincipal = it.isPrincipal,
                        notes = it.notes,
                        mentionCount = it.mentionCount,
                        firstSeenAtMs = it.firstSeenAtMs,
                        lastInteractionAtMs = it.lastInteractionAtMs,
                        verificationStatus = runCatching { VerificationStatus.valueOf(it.verificationStatus) }.getOrDefault(VerificationStatus.EXTRACTED),
                        createdAtMs = it.createdAtMs,
                        updatedAtMs = it.updatedAtMs
                    )
                )
            }
            body.relationships.forEach {
                executiveGraphDao.upsertRelationship(
                    RelationshipEntity(
                        relationshipId = it.relationshipId,
                        fromEntityType = runCatching { EntityKind.valueOf(it.fromEntityType) }.getOrDefault(EntityKind.PERSON),
                        fromEntityId = it.fromEntityId,
                        fromEntityName = it.fromEntityName,
                        toEntityType = runCatching { EntityKind.valueOf(it.toEntityType) }.getOrDefault(EntityKind.COMPANY),
                        toEntityId = it.toEntityId,
                        toEntityName = it.toEntityName,
                        relationshipType = runCatching { RelationshipType.valueOf(it.relationshipType) }.getOrDefault(RelationshipType.OTHER),
                        description = it.description,
                        sessionId = it.sessionId,
                        sourceTranscriptId = it.sourceTranscriptId,
                        confidence = it.confidence,
                        verificationStatus = runCatching { VerificationStatus.valueOf(it.verificationStatus) }.getOrDefault(VerificationStatus.EXTRACTED),
                        createdAtMs = it.createdAtMs,
                        updatedAtMs = it.updatedAtMs
                    )
                )
            }
            body.entityLinks.forEach {
                executiveGraphDao.upsertConversationLink(
                    ConversationEntityLinkEntity(
                        linkId = it.linkId,
                        sessionId = it.sessionId,
                        transcriptId = it.transcriptId,
                        entityType = runCatching { EntityKind.valueOf(it.entityType) }.getOrDefault(EntityKind.PERSON),
                        entityId = it.entityId,
                        mentionTimestampMs = it.mentionTimestampMs,
                        snippet = it.snippet
                    )
                )
            }
        }

        VaultBackupSummary(
            exportedAtMs = body.exportedAtMs,
            transcriptCount = body.transcripts.size,
            memoryCount = body.memories.size,
            taskCount = body.tasks.size,
            commitmentCount = body.commitments.size,
            decisionCount = body.decisions.size,
            opportunityCount = body.opportunities.size,
            personCount = body.people.size,
            companyCount = body.companies.size,
            backupBytes = rawEncrypted.size
        )
    }
}
