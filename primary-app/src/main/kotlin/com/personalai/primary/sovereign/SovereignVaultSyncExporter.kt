package com.personalai.primary.sovereign

import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CommitmentOwnerRole
import com.personalai.primary.data.db.CommitmentStatus
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.ExecutiveGraphDao
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.SessionBookmarkDao
import com.personalai.primary.data.db.SessionBookmarkEntity
import com.personalai.primary.data.db.SovereignCommandDedupeEntity
import com.personalai.primary.data.db.SovereignSyncDao
import com.personalai.primary.data.db.SpeakerMatchState
import com.personalai.primary.data.db.SpeakerMeetingDao
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.data.db.VaultTombstoneEntity
import com.personalai.primary.data.db.VerificationStatus
import com.personalai.primary.executive.DailyExecutiveBriefingEngine
import com.personalai.primary.executive.ExecutiveExtractionEngine
import com.personalai.primary.memory.MemoryCoordinator
import com.personalai.primary.speaker.MeetingIntelligenceCoordinator
import com.personalai.protocol.AcknowledgementPayload
import com.personalai.protocol.CachedCommandOutcome
import com.personalai.protocol.CommandDedupeStore
import com.personalai.protocol.RemoteAskAuditDto
import com.personalai.protocol.RemoteCommitmentDto
import com.personalai.protocol.RemoteCompanyDto
import com.personalai.protocol.RemoteConversationSessionDto
import com.personalai.protocol.RemoteCrossRefDto
import com.personalai.protocol.RemoteDailyBriefingDto
import com.personalai.protocol.RemoteDailyBriefingPriorityDto
import com.personalai.protocol.RemoteDecisionDto
import com.personalai.protocol.RemoteEntityDto
import com.personalai.protocol.RemoteFinancialDto
import com.personalai.protocol.RemoteMemoryDto
import com.personalai.protocol.RemoteOpenQuestionDto
import com.personalai.protocol.RemoteOpportunityDto
import com.personalai.protocol.RemotePersonDto
import com.personalai.protocol.RemoteRelationshipDto
import com.personalai.protocol.RemoteRiskDto
import com.personalai.protocol.RemoteSegmentDto
import com.personalai.protocol.RemoteSessionBookmarkDto
import com.personalai.protocol.RemoteSessionDto
import com.personalai.protocol.RemoteSpeakerTurnDto
import com.personalai.protocol.RemoteSummaryDto
import com.personalai.protocol.RemoteTaskDto
import com.personalai.protocol.RemoteTombstoneDto
import com.personalai.protocol.RemoteTranscriptDto
import com.personalai.protocol.SovereignMutationType
import com.personalai.protocol.SovereignSyncDeltaBundle
import com.personalai.protocol.SovereignSyncTier
import com.personalai.protocol.SovereignVaultMutationPayload
import com.personalai.protocol.SovereignVaultRevisionPayload
import java.util.UUID
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Authoritative Vault Revision Coordinator & Delta Sync Exporter for Sovereign Vault Host mode.
 *
 * - Produces compact GZIP-friendly full or incremental [SovereignSyncDeltaBundle] payloads from
 *   the Sovereign Vault's [PrimaryDatabase] without touching raw encrypted audio files.
 * - Executes remote 2nd Mind mutations authoritatively via [MemoryCoordinator] (with immediate
 *   semantic re-indexing), records tombstones on permanent deletes, and notifies connected BLE
 *   clients via [vaultRevisionEvents].
 */
@Singleton
class SovereignVaultSyncExporter @Inject constructor(
    private val sovereignSettingsRepo: SovereignSettingsRepository,
    private val sovereignSyncDao: SovereignSyncDao,
    private val memoryDao: MemoryDao,
    private val memoryCoordinator: MemoryCoordinator,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val executiveGraphDao: ExecutiveGraphDao,
    private val extractionEngine: ExecutiveExtractionEngine,
    private val sessionBookmarkDao: SessionBookmarkDao,
    private val speakerMeetingDao: SpeakerMeetingDao,
    private val meetingIntelligence: dagger.Lazy<MeetingIntelligenceCoordinator>
) {
    private val _vaultRevisionEvents = MutableSharedFlow<SovereignVaultRevisionPayload>(extraBufferCapacity = 32)
    val vaultRevisionEvents: SharedFlow<SovereignVaultRevisionPayload> = _vaultRevisionEvents.asSharedFlow()

    suspend fun currentRevision(): Long = sovereignSettingsRepo.getVaultRevision()

    suspend fun notifyVaultMutated(reason: String): Long {
        val rev = sovereignSettingsRepo.bumpVaultRevision()
        _vaultRevisionEvents.tryEmit(
            SovereignVaultRevisionPayload(
                latestRevision = rev,
                reason = reason,
                timestampMs = System.currentTimeMillis()
            )
        )
        return rev
    }

    suspend fun recordDeletionTombstone(entityType: String, entityId: String): Long {
        val rev = sovereignSettingsRepo.bumpVaultRevision()
        val now = System.currentTimeMillis()
        sovereignSyncDao.insertTombstone(
            VaultTombstoneEntity(
                entityType = entityType,
                entityId = entityId,
                revision = rev,
                deletedAtMs = now
            )
        )
        // Retain 30 days of tombstones so reconnecting clients converge cleanly.
        sovereignSyncDao.pruneOldTombstones(now - 30L * 24L * 60L * 60L * 1000L)
        _vaultRevisionEvents.tryEmit(
            SovereignVaultRevisionPayload(
                latestRevision = rev,
                reason = "delete_$entityType",
                timestampMs = now
            )
        )
        return rev
    }

    suspend fun exportDelta(
        sinceRevision: Long,
        sinceTimestampMs: Long,
        syncTier: SovereignSyncTier = SovereignSyncTier.FULL,
        targetSessionId: String? = null
    ): SovereignSyncDeltaBundle {
        val latestRev = sovereignSettingsRepo.getVaultRevision()
        val now = System.currentTimeMillis()
        val full = sinceRevision <= 0L || sinceTimestampMs <= 0L
        val safeSinceMs = (sinceTimestampMs - 5_000L).coerceAtLeast(0L)

        val includeTier1 = syncTier != SovereignSyncTier.TIER2_TRANSCRIPTS
        val includeTier2 = syncTier != SovereignSyncTier.TIER1_EXEC

        val sessions = if (!includeTier1) emptyList() else if (full) {
            sovereignSyncDao.getRecentSessions(300)
        } else {
            sovereignSyncDao.getSessionsSince(safeSinceMs, 150)
        }

        val segments = if (!includeTier1) emptyList() else if (full) {
            sovereignSyncDao.getRecentSegments(400)
        } else {
            (sovereignSyncDao.getSegmentsSince(safeSinceMs, 200) + sovereignSyncDao.getRecentSegments(60))
                .distinctBy { it.segmentId }
        }

        val allRecentTranscripts = if (full) {
            sovereignSyncDao.getRecentTranscripts(400)
        } else {
            (sovereignSyncDao.getTranscriptsSince(safeSinceMs, 200) + sovereignSyncDao.getRecentTranscripts(60))
                .distinctBy { it.transcriptId }
        }
        val transcripts = if (!includeTier2) {
            emptyList()
        } else if (!targetSessionId.isNullOrBlank()) {
            allRecentTranscripts.filter { it.sessionId == targetSessionId }
        } else {
            allRecentTranscripts
        }

        val speakerTurns = if (!includeTier2) {
            emptyList()
        } else if (!targetSessionId.isNullOrBlank()) {
            speakerMeetingDao.getTurnsForSession(targetSessionId)
        } else if (full) {
            speakerMeetingDao.getRecentTurns(600)
        } else {
            (speakerMeetingDao.getTurnsSince(safeSinceMs, 300) + speakerMeetingDao.getRecentTurns(80))
                .distinctBy { it.turnId }
        }

        val bookmarks = if (full) {
            sessionBookmarkDao.getAllBookmarks(300)
        } else {
            sessionBookmarkDao.getBookmarksSince(safeSinceMs, 150)
        }.let { list ->
            if (!targetSessionId.isNullOrBlank() && syncTier == SovereignSyncTier.TIER2_TRANSCRIPTS) {
                list.filter { it.sessionId == targetSessionId }
            } else list
        }

        val memories = if (!includeTier1) emptyList() else if (full) {
            sovereignSyncDao.getAllMemories(600)
        } else {
            sovereignSyncDao.getMemoriesSince(safeSinceMs, 300)
        }

        val entities = if (includeTier1) sovereignSyncDao.getTopEntities(120) else emptyList()
        val crossRefs = if (includeTier1 && memories.isNotEmpty()) {
            memories.chunked(250).flatMap { batch ->
                sovereignSyncDao.getCrossRefsForMemories(batch.map { it.memoryId })
            }
        } else {
            emptyList()
        }

        val tasks = if (includeTier1) sovereignSyncDao.getAllTasks(400) else emptyList()
        val summaries = if (!includeTier1) emptyList() else if (full) {
            sovereignSyncDao.getAllSummaries(80)
        } else {
            sovereignSyncDao.getSummariesSince(safeSinceMs, 40)
        }
        val askHistory = if (!includeTier1) emptyList() else if (full) {
            sovereignSyncDao.getAskHistory(60)
        } else {
            sovereignSyncDao.getAskHistorySince(safeSinceMs, 30)
        }
        val tombstones = if (full || !includeTier1) {
            emptyList()
        } else {
            sovereignSyncDao.getTombstonesSince(sinceRevision)
        }

        val conversationSessions = if (includeTier1) executiveDao.getRecentConversations(120) else emptyList()
        val commitments = if (includeTier1) executiveDao.getAllCommitments(300) else emptyList()
        val decisions = if (includeTier1) executiveDao.getAllDecisions(300) else emptyList()
        val opportunities = if (includeTier1) executiveDao.getAllOpportunities(200) else emptyList()
        val risks = if (includeTier1) executiveDao.getAllRisks(200) else emptyList()
        val financials = if (includeTier1) executiveDao.getAllFinancialRecords(200) else emptyList()
        val openQuestions = if (includeTier1) executiveDao.getAllOpenQuestions(200) else emptyList()
        val people = if (includeTier1) executiveGraphDao.getAllPeople() else emptyList()
        val companies = if (includeTier1) executiveGraphDao.getAllCompanies() else emptyList()
        val relationships = if (includeTier1) executiveGraphDao.getAllRelationships(300) else emptyList()
        val evidence = if (includeTier1) executiveDao.getRecentEvidence(400) else emptyList()

        val briefingDto = if (includeTier1) {
            val briefingReport = DailyExecutiveBriefingEngine.generateReport(
                nowMs = now,
                commitments = commitments,
                decisions = decisions,
                opportunities = opportunities,
                risks = risks,
                financials = financials,
                openQuestions = openQuestions,
                people = people,
                companies = companies,
                relationships = relationships,
                sessions = conversationSessions,
                evidenceReferences = evidence
            )
            RemoteDailyBriefingDto(
                generatedAtMs = briefingReport.generatedAtMs,
                dateLabel = briefingReport.dateLabel,
                topPriorities = briefingReport.topPriorities.map { p ->
                    RemoteDailyBriefingPriorityDto(
                        title = p.title,
                        detail = p.detail,
                        categoryLabel = p.categoryLabel,
                        sessionId = p.sessionId,
                        isUrgent = p.isUrgent
                    )
                },
                overdueCount = briefingReport.overdueItems.size,
                pendingCommitmentsCount = briefingReport.pendingCommitments.size,
                upcomingDeadlinesCount = briefingReport.upcomingDeadlines.size,
                unresolvedDecisionsCount = briefingReport.unresolvedDecisions.size,
                followUpPeopleCount = briefingReport.peopleRequiringFollowUp.size,
                activeOpportunitiesCount = briefingReport.newOpportunities.size,
                emergingRisksCount = briefingReport.emergingRisks.size,
                recentMeetingsCount = briefingReport.recentMeetings.size,
                markdownBody = briefingReport.markdownBody
            )
        } else null

        val hasMoreTranscripts = syncTier == SovereignSyncTier.TIER1_EXEC && allRecentTranscripts.isNotEmpty()

        return SovereignSyncDeltaBundle(
            latestRevision = latestRev,
            fullSnapshot = full,
            serverTimeMs = now,
            sessions = sessions.map {
                RemoteSessionDto(
                    sessionId = it.sessionId,
                    deviceId = it.deviceId,
                    firstSegmentAtMs = it.firstSegmentAtMs,
                    lastSegmentAtMs = it.lastSegmentAtMs,
                    segmentCount = it.segmentCount
                )
            },
            segments = segments.map {
                RemoteSegmentDto(
                    segmentId = it.segmentId,
                    sessionId = it.sessionId,
                    sequenceNumber = it.sequenceNumber,
                    startTimestampMs = it.startTimestampMs,
                    endTimestampMs = it.endTimestampMs,
                    durationMs = it.durationMs,
                    wavSizeBytes = it.wavSizeBytes,
                    checksum = it.checksum,
                    syncedAtMs = it.syncedAtMs,
                    asrStatusName = it.asrStatus.name,
                    asrError = it.asrError,
                    audioDeleted = it.audioDeleted,
                    audioDeletedAtMs = it.audioDeletedAtMs,
                    captureModeName = it.captureMode.name,
                    sourceDeviceId = it.sourceDeviceId,
                    transferStateName = it.transferState
                )
            },
            transcripts = transcripts.map {
                RemoteTranscriptDto(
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
                    memoryExtractionStatusName = it.memoryExtractionStatus.name
                )
            },
            memories = memories.map {
                RemoteMemoryDto(
                    memoryId = it.memoryId,
                    categoryName = it.category.name,
                    title = it.title,
                    content = it.content,
                    sourceTranscriptId = it.sourceTranscriptId,
                    sourceSegmentId = it.sourceSegmentId,
                    sessionId = it.sessionId,
                    sourceTimestampMs = it.sourceTimestampMs,
                    confidence = it.confidence,
                    certaintyLevelName = it.certaintyLevel.name,
                    entitiesCsv = it.entitiesCsv,
                    extractedAtMs = it.extractedAtMs,
                    isArchived = it.isArchived,
                    isPinned = it.isPinned,
                    updatedAtMs = it.updatedAtMs
                )
            },
            entities = entities.map {
                RemoteEntityDto(
                    entityId = it.entityId,
                    name = it.name,
                    normalizedName = it.normalizedName,
                    entityTypeName = it.entityType.name,
                    mentionCount = it.mentionCount,
                    lastMentionedMs = it.lastMentionedMs
                )
            },
            crossRefs = crossRefs.map { RemoteCrossRefDto(it.memoryId, it.entityId) },
            tasks = tasks.map {
                RemoteTaskDto(
                    taskId = it.taskId,
                    memoryId = it.memoryId,
                    sourceTranscriptId = it.sourceTranscriptId,
                    title = it.title,
                    notes = it.notes,
                    dueAtMs = it.dueAtMs,
                    dueLabel = it.dueLabel,
                    statusName = it.status.name,
                    createdAtMs = it.createdAtMs,
                    priority = it.priority
                )
            },
            summaries = summaries.map {
                RemoteSummaryDto(
                    summaryId = it.summaryId,
                    summaryTypeName = it.summaryType.name,
                    title = it.title,
                    periodStartMs = it.periodStartMs,
                    periodEndMs = it.periodEndMs,
                    sessionId = it.sessionId,
                    markdownBody = it.markdownBody,
                    keyDecisionsJson = it.keyDecisionsJson,
                    pendingTasksJson = it.pendingTasksJson,
                    followUpsJson = it.followUpsJson,
                    sourceTranscriptIdsJson = it.sourceTranscriptIdsJson,
                    createdAtMs = it.createdAtMs,
                    tldr = it.tldr,
                    templateKey = it.templateKey
                )
            },
            askHistory = askHistory.map {
                RemoteAskAuditDto(
                    queryId = it.queryId,
                    question = it.question,
                    answer = it.answer,
                    citedTranscriptIdsJson = it.citedTranscriptIdsJson,
                    citedMemoryIdsJson = it.citedMemoryIdsJson,
                    providerUsed = it.providerUsed,
                    createdAtMs = it.createdAtMs
                )
            },
            tombstones = tombstones.map {
                RemoteTombstoneDto(
                    entityType = it.entityType,
                    entityId = it.entityId,
                    revision = it.revision,
                    deletedAtMs = it.deletedAtMs
                )
            },
            protocolVersion = 2,
            conversationSessions = conversationSessions.map {
                RemoteConversationSessionDto(
                    sessionId = it.sessionId,
                    captureModeName = it.captureMode.name,
                    title = it.title,
                    category = it.category,
                    participantsCsv = it.participantsCsv,
                    consentConfirmed = it.consentConfirmed,
                    preserveAudio = it.preserveAudio,
                    summaryId = it.summaryId,
                    diarizationStatusName = it.diarizationStatus.name,
                    diarizationNote = it.diarizationNote,
                    createdAtMs = it.createdAtMs,
                    updatedAtMs = it.updatedAtMs,
                    captureDeviceName = it.captureDevice,
                    sourceDeviceId = it.sourceDeviceId,
                    recordingStateName = it.recordingState,
                    transferStateName = it.transferState,
                    processingStateName = it.processingState,
                    startTimestampMs = it.startTimestampMs,
                    endTimestampMs = it.endTimestampMs,
                    userContext = it.userContext
                )
            },
            commitments = commitments.map {
                RemoteCommitmentDto(
                    commitmentId = it.commitmentId,
                    ownerRoleName = it.ownerRole.name,
                    ownerName = it.ownerName,
                    recipientName = it.recipientName,
                    actionText = it.actionText,
                    dueAtMs = it.dueAtMs,
                    dueLabel = it.dueLabel,
                    statusName = it.status.name,
                    linkedTaskId = it.linkedTaskId,
                    sessionId = it.sessionId,
                    sourceTranscriptId = it.sourceTranscriptId,
                    confidence = it.confidence,
                    verificationStatusName = it.verificationStatus.name,
                    createdAtMs = it.createdAtMs,
                    updatedAtMs = it.updatedAtMs
                )
            },
            decisions = decisions.map {
                RemoteDecisionDto(
                    decisionId = it.decisionId,
                    title = it.title,
                    description = it.description,
                    ownerName = it.ownerName,
                    participantsCsv = it.participantsCsv,
                    supportingContext = it.supportingContext,
                    attributionTypeName = it.attributionType.name,
                    statusName = it.status.name,
                    sessionId = it.sessionId,
                    sourceTranscriptId = it.sourceTranscriptId,
                    decidedAtMs = it.decidedAtMs,
                    confidence = it.confidence,
                    verificationStatusName = it.verificationStatus.name,
                    createdAtMs = it.createdAtMs,
                    updatedAtMs = it.updatedAtMs
                )
            },
            opportunities = opportunities.map {
                RemoteOpportunityDto(
                    opportunityId = it.opportunityId,
                    title = it.title,
                    description = it.description,
                    opportunityTypeName = it.opportunityType.name,
                    relatedEntityName = it.relatedEntityName,
                    potentialValueText = it.potentialValueText,
                    nextStep = it.nextStep,
                    stageName = it.stage.name,
                    sessionId = it.sessionId,
                    sourceTranscriptId = it.sourceTranscriptId,
                    confidence = it.confidence,
                    verificationStatusName = it.verificationStatus.name,
                    createdAtMs = it.createdAtMs,
                    updatedAtMs = it.updatedAtMs
                )
            },
            risks = risks.map {
                RemoteRiskDto(
                    riskId = it.riskId,
                    description = it.description,
                    relatedEntityName = it.relatedEntityName,
                    severityName = it.severity.name,
                    sessionId = it.sessionId,
                    sourceTranscriptId = it.sourceTranscriptId,
                    confidence = it.confidence,
                    verificationStatusName = it.verificationStatus.name,
                    createdAtMs = it.createdAtMs,
                    updatedAtMs = it.updatedAtMs
                )
            },
            financials = financials.map {
                RemoteFinancialDto(
                    financialId = it.financialId,
                    metricTypeName = it.metricType.name,
                    amountValue = it.amountValue,
                    currency = it.currency,
                    rawAmountText = it.rawAmountText,
                    periodLabel = it.periodLabel,
                    relatedEntityName = it.relatedEntityName,
                    statementKindName = it.statementKind.name,
                    originalStatement = it.originalStatement,
                    sessionId = it.sessionId,
                    sourceTranscriptId = it.sourceTranscriptId,
                    confidence = it.confidence,
                    verificationStatusName = it.verificationStatus.name,
                    createdAtMs = it.createdAtMs,
                    updatedAtMs = it.updatedAtMs
                )
            },
            openQuestions = openQuestions.map {
                RemoteOpenQuestionDto(
                    questionId = it.questionId,
                    questionText = it.questionText,
                    isAnswered = it.isAnswered,
                    answerSummary = it.answerSummary,
                    responsibleName = it.responsibleName,
                    sessionId = it.sessionId,
                    sourceTranscriptId = it.sourceTranscriptId,
                    confidence = it.confidence,
                    verificationStatusName = it.verificationStatus.name,
                    createdAtMs = it.createdAtMs,
                    updatedAtMs = it.updatedAtMs
                )
            },
            people = people.map {
                RemotePersonDto(
                    personId = it.personId,
                    canonicalName = it.canonicalName,
                    organization = it.organization,
                    designation = it.designation,
                    roleLabel = it.roleLabel,
                    relationshipToPrincipal = it.relationshipToPrincipal,
                    isPrincipal = it.isPrincipal,
                    hasEnrolledVoice = !it.voiceProfileId.isNullOrBlank(),
                    mentionCount = it.mentionCount,
                    lastInteractionAtMs = it.lastInteractionAtMs,
                    verificationStatusName = it.verificationStatus.name,
                    updatedAtMs = it.updatedAtMs
                )
            },
            companies = companies.map {
                RemoteCompanyDto(
                    companyId = it.companyId,
                    canonicalName = it.canonicalName,
                    industry = it.industry,
                    businessModel = it.businessModel,
                    revenueSummary = it.revenueSummary,
                    valuationSummary = it.valuationSummary,
                    mentionCount = it.mentionCount,
                    lastMentionedAtMs = it.lastMentionedAtMs,
                    verificationStatusName = it.verificationStatus.name,
                    updatedAtMs = it.updatedAtMs
                )
            },
            relationships = relationships.map {
                RemoteRelationshipDto(
                    relationshipId = it.relationshipId,
                    fromEntityTypeName = it.fromEntityType.name,
                    fromEntityId = it.fromEntityId,
                    fromEntityName = it.fromEntityName,
                    toEntityTypeName = it.toEntityType.name,
                    toEntityId = it.toEntityId,
                    toEntityName = it.toEntityName,
                    relationshipTypeName = it.relationshipType.name,
                    description = it.description,
                    confidence = it.confidence,
                    updatedAtMs = it.updatedAtMs
                )
            },
            dailyBriefing = briefingDto,
            syncTier = syncTier,
            hasMoreTranscripts = hasMoreTranscripts,
            speakerTurns = speakerTurns.mapIndexed { idx, turn ->
                RemoteSpeakerTurnDto(
                    turnId = turn.turnId,
                    sessionId = turn.sessionId,
                    segmentId = turn.segmentId,
                    speakerLabel = turn.clusterSpeakerId,
                    speakerDisplayName = turn.matchedDisplayName ?: turn.clusterSpeakerId,
                    speakerProfileId = turn.matchedProfileId,
                    text = turn.text,
                    startTimeMs = turn.startTimeMs,
                    endTimeMs = turn.endTimeMs,
                    confidence = turn.matchConfidence,
                    sequenceIndex = idx,
                    isUserCorrected = turn.isManuallyCorrected || turn.matchState == SpeakerMatchState.IDENTIFIED
                )
            },
            bookmarks = bookmarks.map { bm ->
                RemoteSessionBookmarkDto(
                    bookmarkId = bm.bookmarkId,
                    sessionId = bm.sessionId,
                    timestampMs = bm.timestampMs,
                    relativeMs = bm.relativeMs,
                    label = bm.label,
                    note = bm.note,
                    createdAtMs = bm.createdAtMs
                )
            }
        )
    }

    private fun parseRemoteCategory(raw: String?, fallback: MemoryCategory): MemoryCategory {
        val clean = raw?.trim()?.uppercase() ?: return fallback
        return when (clean) {
            "ACTION_ITEM" -> MemoryCategory.TASK
            "MEETING" -> MemoryCategory.MEETING_NOTE
            "PERSON" -> MemoryCategory.ENTITY
            "NOTE" -> MemoryCategory.FACT
            else -> runCatching { MemoryCategory.valueOf(clean) }.getOrDefault(fallback)
        }
    }

    /**
     * Executes an authoritative 2nd Mind mutation requested remotely by the paired Primary phone.
     * Returns the new Vault revision and a concise human-readable status message.
     */
    suspend fun applyRemoteMutation(req: SovereignVaultMutationPayload): Result<Pair<Long, String>> = runCatching {
        when (req.type) {
            SovereignMutationType.CAPTURE_MANUAL_MEMORY -> {
                val cat = parseRemoteCategory(req.categoryName, MemoryCategory.IDEA)
                memoryCoordinator.captureManualMemory(
                    title = req.title.orEmpty(),
                    content = req.content.orEmpty(),
                    category = cat,
                    pin = req.pinned == true,
                    createTask = req.createTask == true
                ).getOrThrow()
                val rev = notifyVaultMutated("capture_memory")
                rev to "Saved thought on Sovereign Vault"
            }
            SovereignMutationType.TOGGLE_PIN_MEMORY -> {
                val id = requireNotNull(req.memoryId) { "memoryId required" }
                val pinned = req.pinned ?: !(memoryDao.getById(id)?.isPinned ?: false)
                memoryCoordinator.togglePinMemory(id, pinned)
                val rev = notifyVaultMutated("pin_memory")
                rev to if (pinned) "Pinned memory" else "Unpinned memory"
            }
            SovereignMutationType.EDIT_MEMORY -> {
                val id = requireNotNull(req.memoryId) { "memoryId required" }
                val cat = parseRemoteCategory(req.categoryName, MemoryCategory.FACT)
                memoryCoordinator.editMemory(id, req.title.orEmpty(), req.content.orEmpty(), cat)
                val rev = notifyVaultMutated("edit_memory")
                rev to "Updated memory"
            }
            SovereignMutationType.ARCHIVE_MEMORY -> {
                val id = requireNotNull(req.memoryId) { "memoryId required" }
                memoryCoordinator.archiveMemory(id)
                val rev = notifyVaultMutated("archive_memory")
                rev to "Archived memory"
            }
            SovereignMutationType.RESTORE_MEMORY -> {
                val id = requireNotNull(req.memoryId) { "memoryId required" }
                memoryCoordinator.restoreArchivedMemory(id)
                val rev = notifyVaultMutated("restore_memory")
                rev to "Restored memory"
            }
            SovereignMutationType.DELETE_MEMORY_PERMANENTLY -> {
                val id = requireNotNull(req.memoryId) { "memoryId required" }
                memoryCoordinator.deleteMemoryPermanently(id)
                val rev = recordDeletionTombstone("MEMORY", id)
                rev to "Deleted memory permanently"
            }
            SovereignMutationType.PROMOTE_MEMORY_TO_TASK -> {
                val id = requireNotNull(req.memoryId) { "memoryId required" }
                val mem = memoryDao.getById(id) ?: error("Memory not found on Sovereign Vault")
                memoryCoordinator.promoteMemoryToTask(mem, priority = req.priority ?: 2)
                val rev = notifyVaultMutated("promote_task")
                rev to "Promoted memory to task"
            }
            SovereignMutationType.CREATE_MANUAL_TASK -> {
                memoryCoordinator.createManualTask(
                    title = req.title.orEmpty(),
                    notes = req.notes.orEmpty(),
                    dueLabel = req.dueLabel,
                    priority = req.priority ?: 1
                )
                val rev = notifyVaultMutated("create_task")
                rev to "Created task"
            }
            SovereignMutationType.EDIT_TASK -> {
                val id = requireNotNull(req.taskId) { "taskId required" }
                val existing = sovereignSyncDao.getTaskById(id) ?: error("Task not found")
                memoryCoordinator.editTask(
                    existing = existing,
                    title = req.title ?: existing.title,
                    notes = req.notes ?: existing.notes,
                    dueLabel = req.dueLabel,
                    priority = req.priority ?: existing.priority
                )
                val rev = notifyVaultMutated("edit_task")
                rev to "Updated task"
            }
            SovereignMutationType.UPDATE_TASK_STATUS -> {
                val id = requireNotNull(req.taskId) { "taskId required" }
                val status = req.taskStatusName?.let { runCatching { TaskReminderStatus.valueOf(it) }.getOrNull() }
                    ?: TaskReminderStatus.DONE
                memoryCoordinator.updateTaskStatus(id, status)
                val rev = notifyVaultMutated("task_status")
                rev to "Updated task status"
            }
            SovereignMutationType.UPDATE_TASK_PRIORITY -> {
                val id = requireNotNull(req.taskId) { "taskId required" }
                memoryCoordinator.updateTaskPriority(id, (req.priority ?: 1).coerceIn(0, 2))
                val rev = notifyVaultMutated("task_priority")
                rev to "Updated task priority"
            }
            SovereignMutationType.DELETE_SUMMARY -> {
                val id = requireNotNull(req.summaryId) { "summaryId required" }
                memoryCoordinator.deleteSummary(id)
                val rev = recordDeletionTombstone("SUMMARY", id)
                rev to "Deleted digest"
            }
            SovereignMutationType.DELETE_ASK_HISTORY_ITEM -> {
                val id = requireNotNull(req.queryId) { "queryId required" }
                memoryCoordinator.deleteAskHistoryItem(id)
                val rev = recordDeletionTombstone("ASK_AUDIT", id)
                rev to "Deleted Q&A entry"
            }
            SovereignMutationType.CLEAR_ASK_HISTORY -> {
                memoryCoordinator.clearAskHistory()
                val rev = recordDeletionTombstone("ASK_AUDIT_ALL", "*")
                rev to "Cleared Ask history"
            }
            SovereignMutationType.UPDATE_COMMITMENT_STATUS -> {
                val id = requireNotNull(req.entityId ?: req.taskId) { "commitment entityId required" }
                val status = req.statusName?.let { runCatching { CommitmentStatus.valueOf(it) }.getOrNull() }
                    ?: CommitmentStatus.COMPLETED
                val verification = req.verificationStatusName?.let { runCatching { VerificationStatus.valueOf(it) }.getOrNull() }
                    ?: VerificationStatus.USER_VERIFIED
                executiveDao.updateCommitmentStatus(
                    commitmentId = id,
                    status = status,
                    verificationStatus = verification,
                    updatedAtMs = System.currentTimeMillis()
                )
                val rev = notifyVaultMutated("commitment_status")
                rev to "Updated commitment (${status.name.lowercase()})"
            }
            SovereignMutationType.UPDATE_DECISION_STATUS -> {
                val id = requireNotNull(req.entityId) { "decision entityId required" }
                val status = req.statusName?.let { runCatching { DecisionStatus.valueOf(it) }.getOrNull() }
                    ?: DecisionStatus.DECIDED
                val attribution = req.attributionName?.let { runCatching { DecisionAttributionType.valueOf(it) }.getOrNull() }
                    ?: DecisionAttributionType.DECISION
                val verification = req.verificationStatusName?.let { runCatching { VerificationStatus.valueOf(it) }.getOrNull() }
                    ?: VerificationStatus.USER_VERIFIED
                executiveDao.updateDecisionStatusAndAttribution(
                    decisionId = id,
                    status = status,
                    attributionType = attribution,
                    verificationStatus = verification,
                    updatedAtMs = System.currentTimeMillis()
                )
                val rev = notifyVaultMutated("decision_status")
                rev to "Updated decision (${status.name.lowercase()})"
            }
            SovereignMutationType.UPDATE_OPPORTUNITY_STAGE -> {
                val id = requireNotNull(req.entityId) { "opportunity entityId required" }
                val stage = req.stageName?.let { runCatching { OpportunityStage.valueOf(it) }.getOrNull() }
                    ?: OpportunityStage.EXPLORING
                val verification = req.verificationStatusName?.let { runCatching { VerificationStatus.valueOf(it) }.getOrNull() }
                    ?: VerificationStatus.USER_VERIFIED
                executiveDao.updateOpportunityStage(
                    opportunityId = id,
                    stage = stage,
                    nextStep = req.nextStep,
                    verificationStatus = verification,
                    updatedAtMs = System.currentTimeMillis()
                )
                val rev = notifyVaultMutated("opportunity_stage")
                rev to "Updated opportunity (${stage.name.lowercase().replace('_', ' ')})"
            }
            SovereignMutationType.MARK_QUESTION_ANSWERED -> {
                val id = requireNotNull(req.entityId) { "question entityId required" }
                val answered = req.statusName?.equals("OPEN", ignoreCase = true) != true
                executiveDao.markQuestionAnswered(
                    questionId = id,
                    isAnswered = answered,
                    answerSummary = req.content,
                    updatedAtMs = System.currentTimeMillis()
                )
                val rev = notifyVaultMutated("question_status")
                rev to if (answered) "Marked question answered" else "Reopened question"
            }
            SovereignMutationType.BACKFILL_EXECUTIVE_RECORDS -> {
                val transcripts = sovereignSyncDao.getRecentTranscripts(200)
                var processed = 0
                for (tr in transcripts) {
                    if (tr.text.isBlank() || tr.text.startsWith("[Inaudible")) continue
                    if (extractionEngine.extractAndPersist(tr, useLiteRt = false).isSuccess) {
                        processed++
                    }
                }
                val rev = notifyVaultMutated("executive_backfill")
                rev to "Extracted executive intelligence across $processed transcript(s)"
            }
            SovereignMutationType.ADD_SESSION_BOOKMARK -> {
                val sessionId = requireNotNull(req.sessionId) { "sessionId required" }
                val now = System.currentTimeMillis()
                val ts = req.timestampMs ?: req.clientTimestampMs.takeIf { it > 0L } ?: now
                val conv = runCatching { executiveDao.getConversationSession(sessionId) }.getOrNull()
                val startMs = conv?.startTimestampMs?.takeIf { it > 0L } ?: conv?.createdAtMs ?: ts
                val bmId = req.entityId ?: "bm-${UUID.randomUUID()}"
                val entity = SessionBookmarkEntity(
                    bookmarkId = bmId,
                    sessionId = sessionId,
                    timestampMs = ts,
                    relativeMs = (ts - startMs).coerceAtLeast(0L),
                    label = req.title?.trim()?.ifBlank { null } ?: "Highlight",
                    note = req.content?.trim().orEmpty(),
                    createdAtMs = now
                )
                sessionBookmarkDao.insertBookmark(entity)
                val rev = notifyVaultMutated("bookmark_added")
                rev to "Bookmarked key moment"
            }
            SovereignMutationType.RENAME_SPEAKER_CLUSTER -> {
                val sessionId = requireNotNull(req.sessionId) { "sessionId required" }
                val newName = requireNotNull(req.ownerName ?: req.title) { "new speaker name required" }
                meetingIntelligence.get().renameSpeakerInSession(
                    sessionId = sessionId,
                    turnId = req.turnId,
                    oldLabel = req.speakerLabel,
                    newDisplayName = newName,
                    note = "Renamed via Companion"
                ).getOrThrow()
                val rev = notifyVaultMutated("speaker_renamed")
                rev to "Renamed speaker to $newName"
            }
            SovereignMutationType.EDIT_TRANSCRIPT_TEXT -> {
                val transcriptId = requireNotNull(req.transcriptId) { "transcriptId required" }
                val newText = requireNotNull(req.content) { "transcript text required" }
                memoryCoordinator.editTranscriptText(transcriptId, newText).getOrThrow()
                val rev = notifyVaultMutated("transcript_edited")
                rev to "Updated transcript text"
            }
            SovereignMutationType.UPDATE_COMMITMENT_OWNER -> {
                val id = requireNotNull(req.entityId) { "commitment entityId required" }
                val newOwner = requireNotNull(req.ownerName ?: req.title) { "ownerName required" }.trim()
                val role = when (req.statusName?.uppercase()) {
                    "SELF", "PRINCIPAL" -> CommitmentOwnerRole.PRINCIPAL
                    else -> req.statusName?.let { runCatching { CommitmentOwnerRole.valueOf(it) }.getOrNull() }
                        ?: if (newOwner.equals("Self", ignoreCase = true) || newOwner.equals("Me", ignoreCase = true) || newOwner.equals("Principal", ignoreCase = true)) {
                            CommitmentOwnerRole.PRINCIPAL
                        } else {
                            CommitmentOwnerRole.OTHER
                        }
                }
                executiveDao.updateCommitmentOwner(
                    commitmentId = id,
                    ownerName = newOwner,
                    ownerRole = role,
                    verificationStatus = VerificationStatus.USER_VERIFIED,
                    updatedAtMs = System.currentTimeMillis()
                )
                val rev = notifyVaultMutated("commitment_owner_updated")
                rev to "Reassigned commitment to $newOwner"
            }
            SovereignMutationType.RENAME_SESSION -> {
                val sessionId = requireNotNull(req.sessionId?.takeIf { it.isNotBlank() }) { "sessionId required" }
                val cleanTitle = requireNotNull(req.title?.trim()?.take(120)?.takeIf { it.isNotBlank() }) { "Session title required" }
                val existing = executiveDao.getConversationSession(sessionId)
                    ?: throw IllegalArgumentException("Session not found: $sessionId")
                executiveDao.upsertConversationSession(
                    existing.copy(
                        title = cleanTitle,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
                val rev = notifyVaultMutated("session_renamed")
                rev to "Renamed session to \"$cleanTitle\""
            }
        }
    }
}

@Singleton
class SovereignRoomCommandDedupeStore @Inject constructor(
    private val sovereignSyncDao: SovereignSyncDao
) : CommandDedupeStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override suspend fun find(commandId: String): CachedCommandOutcome? {
        val row = sovereignSyncDao.findCommandDedupe(commandId) ?: return null
        val ack = runCatching { json.decodeFromString<AcknowledgementPayload>(row.ackJson) }.getOrNull()
            ?: return null
        return CachedCommandOutcome(
            commandId = row.commandId,
            sequenceNumber = row.sequenceNumber,
            expiresAtMs = row.expiresAtMs,
            ack = ack
        )
    }

    override suspend fun save(outcome: CachedCommandOutcome) {
        sovereignSyncDao.upsertCommandDedupe(
            SovereignCommandDedupeEntity(
                commandId = outcome.commandId,
                sequenceNumber = outcome.sequenceNumber,
                expiresAtMs = outcome.expiresAtMs,
                ackJson = json.encodeToString(outcome.ack)
            )
        )
    }

    override suspend fun pruneExpired(nowMs: Long) {
        sovereignSyncDao.pruneCommandDedupe(nowMs)
    }
}
