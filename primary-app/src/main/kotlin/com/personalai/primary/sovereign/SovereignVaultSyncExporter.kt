package com.personalai.primary.sovereign

import com.personalai.primary.data.db.CaptureMode
import com.personalai.primary.data.db.CommitmentStatus
import com.personalai.primary.data.db.DecisionAttributionType
import com.personalai.primary.data.db.DecisionStatus
import com.personalai.primary.data.db.ExecutiveGraphDao
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.MemoryCategory
import com.personalai.primary.data.db.MemoryDao
import com.personalai.primary.data.db.OpportunityStage
import com.personalai.primary.data.db.SovereignCommandDedupeEntity
import com.personalai.primary.data.db.SovereignSyncDao
import com.personalai.primary.data.db.TaskReminderStatus
import com.personalai.primary.data.db.VaultTombstoneEntity
import com.personalai.primary.data.db.VerificationStatus
import com.personalai.primary.executive.DailyExecutiveBriefingEngine
import com.personalai.primary.executive.ExecutiveExtractionEngine
import com.personalai.primary.memory.MemoryCoordinator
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
import com.personalai.protocol.RemoteSessionDto
import com.personalai.protocol.RemoteSummaryDto
import com.personalai.protocol.RemoteTaskDto
import com.personalai.protocol.RemoteTombstoneDto
import com.personalai.protocol.RemoteTranscriptDto
import com.personalai.protocol.SovereignMutationType
import com.personalai.protocol.SovereignSyncDeltaBundle
import com.personalai.protocol.SovereignVaultMutationPayload
import com.personalai.protocol.SovereignVaultRevisionPayload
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
    private val extractionEngine: ExecutiveExtractionEngine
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
        sinceTimestampMs: Long
    ): SovereignSyncDeltaBundle {
        val latestRev = sovereignSettingsRepo.getVaultRevision()
        val now = System.currentTimeMillis()
        val full = sinceRevision <= 0L || sinceTimestampMs <= 0L
        val safeSinceMs = (sinceTimestampMs - 5_000L).coerceAtLeast(0L)

        val sessions = if (full) {
            sovereignSyncDao.getRecentSessions(300)
        } else {
            sovereignSyncDao.getSessionsSince(safeSinceMs, 150)
        }

        // Always include the latest 60 segments on incremental syncs so in-place asrStatus /
        // audioDeleted updates propagate reliably even if syncedAtMs predated safeSinceMs.
        val segments = if (full) {
            sovereignSyncDao.getRecentSegments(400)
        } else {
            (sovereignSyncDao.getSegmentsSince(safeSinceMs, 200) + sovereignSyncDao.getRecentSegments(60))
                .distinctBy { it.segmentId }
        }

        val transcripts = if (full) {
            sovereignSyncDao.getRecentTranscripts(400)
        } else {
            (sovereignSyncDao.getTranscriptsSince(safeSinceMs, 200) + sovereignSyncDao.getRecentTranscripts(60))
                .distinctBy { it.transcriptId }
        }

        val memories = if (full) {
            sovereignSyncDao.getAllMemories(600)
        } else {
            sovereignSyncDao.getMemoriesSince(safeSinceMs, 300)
        }

        val entities = sovereignSyncDao.getTopEntities(120)
        val crossRefs = if (memories.isNotEmpty()) {
            memories.chunked(250).flatMap { batch ->
                sovereignSyncDao.getCrossRefsForMemories(batch.map { it.memoryId })
            }
        } else {
            emptyList()
        }

        // Tasks & entities are compact (<4 KB GZIP) — sending the active list guarantees in-place
        // status/priority edits never drift between Sovereign Vault and Primary.
        val tasks = sovereignSyncDao.getAllTasks(400)
        val summaries = if (full) {
            sovereignSyncDao.getAllSummaries(80)
        } else {
            sovereignSyncDao.getSummariesSince(safeSinceMs, 40)
        }
        val askHistory = if (full) {
            sovereignSyncDao.getAskHistory(60)
        } else {
            sovereignSyncDao.getAskHistorySince(safeSinceMs, 30)
        }
        val tombstones = if (full) {
            emptyList()
        } else {
            sovereignSyncDao.getTombstonesSince(sinceRevision)
        }

        // Phases 1-6 Executive Intelligence layer (exported compactly for executive parity on iPhone)
        val conversationSessions = executiveDao.getRecentConversations(120)
        val commitments = executiveDao.getAllCommitments(300)
        val decisions = executiveDao.getAllDecisions(300)
        val opportunities = executiveDao.getAllOpportunities(200)
        val risks = executiveDao.getAllRisks(200)
        val financials = executiveDao.getAllFinancialRecords(200)
        val openQuestions = executiveDao.getAllOpenQuestions(200)
        val people = executiveGraphDao.getAllPeople()
        val companies = executiveGraphDao.getAllCompanies()
        val relationships = executiveGraphDao.getAllRelationships(300)
        val evidence = executiveDao.getRecentEvidence(400)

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
        val briefingDto = RemoteDailyBriefingDto(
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
                    createdAtMs = it.createdAtMs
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
            dailyBriefing = briefingDto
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
