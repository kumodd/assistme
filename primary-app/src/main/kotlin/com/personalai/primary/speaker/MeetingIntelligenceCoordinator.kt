package com.personalai.primary.speaker

import android.util.Log
import com.personalai.primary.ai.asr.WavAudioUtils
import com.personalai.primary.asr.TranscriptionCoordinator
import com.personalai.primary.data.db.ConversationSessionEntity
import com.personalai.primary.data.db.DiarizationStatus
import com.personalai.primary.data.db.ExecutiveIntelligenceDao
import com.personalai.primary.data.db.MeetingParticipantEntity
import com.personalai.primary.data.db.SpeakerCorrectionAuditEntity
import com.personalai.primary.data.db.SpeakerMatchState
import com.personalai.primary.data.db.SpeakerMeetingDao
import com.personalai.primary.data.db.SpeakerTurnEntity
import com.personalai.primary.data.db.SummaryEntity
import com.personalai.primary.data.db.SummaryType
import com.personalai.primary.data.db.SyncedContentDao
import com.personalai.primary.data.db.TranscriptDao
import com.personalai.primary.data.db.VoiceConsentStatus
import com.personalai.primary.data.db.VoiceProfileEntity
import com.personalai.primary.data.db.VoiceVerificationStatus
import com.personalai.primary.data.prefs.PrimarySettingsRepository
import com.personalai.primary.executive.EntityResolutionEngine
import com.personalai.primary.memory.MemoryCoordinator
import com.personalai.primary.memory.TranscriptChunkAggregator
import com.personalai.primary.security.PrimaryEncryptedAudioStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

@Singleton
class MeetingIntelligenceCoordinator @Inject constructor(
    private val syncedContentDao: SyncedContentDao,
    private val transcriptDao: TranscriptDao,
    private val executiveDao: ExecutiveIntelligenceDao,
    private val speakerMeetingDao: SpeakerMeetingDao,
    private val audioStorage: PrimaryEncryptedAudioStorage,
    private val settingsRepo: PrimarySettingsRepository,
    private val diarizationEngine: SpeakerDiarizationEngine,
    private val speakerEmbeddingService: SpeakerEmbeddingService,
    private val voiceprintVault: VoiceprintCryptoVault,
    private val memoryCoordinator: MemoryCoordinator,
    private val entityResolutionEngine: EntityResolutionEngine,
    private val chunkAggregator: TranscriptChunkAggregator
) {
    private val diarizeMutex = Mutex()

    suspend fun runSessionDiarization(sessionId: String): SessionDiarizationResult = withContext(Dispatchers.IO) {
        diarizeMutex.withLock {
            val now = System.currentTimeMillis()
            val segments = syncedContentDao.getSegmentsBySession(sessionId)
            val transcripts = transcriptDao.getBySession(sessionId)
                .filterNot { it.text.isBlank() || it.text.startsWith("[Inaudible") }
            val transcriptBySegmentId = transcripts.associateBy { it.segmentId }

            if (segments.isEmpty() && transcripts.isEmpty()) {
                return@withLock SessionDiarizationResult(
                    sessionId = sessionId,
                    status = DiarizationStatus.PENDING,
                    distinctSpeakers = 0,
                    turnCount = 0,
                    note = "No recorded clips or transcripts in this session yet."
                )
            }

            val sessionStartMs = transcripts.minOfOrNull { it.startTimeMs }
                ?: segments.minOfOrNull { it.startTimestampMs }
                ?: now

            val existingManualTurns = speakerMeetingDao.getTurnsForSession(sessionId)
                .filter { it.isManuallyCorrected }
            val manuallyCorrectedSegmentIds = existingManualTurns.mapNotNull { it.segmentId }.toSet()

            if (!diarizationEngine.areModelsInstalled()) {
                val missing = diarizationEngine.missingModelIds().joinToString(", ")
                val note = "Speaker models not installed ($missing). Download in Models → Speaker or Voice Profiles."
                executiveDao.updateConversationSessionDiarization(
                    sessionId = sessionId,
                    status = DiarizationStatus.UNAVAILABLE_NO_MODELS,
                    note = note,
                    updatedAtMs = now
                )
                val fallbackTurns = buildUnattributedTurnsFromTranscripts(
                    sessionId = sessionId,
                    sessionStartMs = sessionStartMs,
                    transcripts = transcripts.filterNot { it.segmentId in manuallyCorrectedSegmentIds },
                    nowMs = now
                )
                speakerMeetingDao.deleteAutoTurnsForSession(sessionId)
                if (fallbackTurns.isNotEmpty()) {
                    speakerMeetingDao.insertSpeakerTurns(fallbackTurns)
                }
                return@withLock SessionDiarizationResult(
                    sessionId = sessionId,
                    status = DiarizationStatus.UNAVAILABLE_NO_MODELS,
                    distinctSpeakers = if (fallbackTurns.isNotEmpty() || existingManualTurns.isNotEmpty()) 1 else 0,
                    turnCount = fallbackTurns.size + existingManualTurns.size,
                    note = note
                )
            }

            executiveDao.updateConversationSessionDiarization(
                sessionId = sessionId,
                status = DiarizationStatus.RUNNING,
                note = "Running offline speaker diarization…",
                updatedAtMs = now
            )

            val concatAudio = mutableListOf<Float>()
            val slices = mutableListOf<SegmentTimelineSlice>()
            var totalSamples = 0

            for (seg in segments) {
                if (seg.audioDeleted || seg.localEncryptedAudioPath.isBlank()) continue
                if (totalSamples >= MAX_SESSION_AUDIO_SAMPLES_16K) break
                val wavBytes = runCatching {
                    audioStorage.decryptWavBytes(seg.localEncryptedAudioPath, seg.sessionId, seg.segmentId)
                }.getOrNull() ?: continue

                val decoded = try {
                    WavAudioUtils.decodeWavToMono16k(wavBytes)
                } finally {
                    wavBytes.fill(0)
                }
                if (decoded.samples.isEmpty()) continue

                val startSec = totalSamples / 16_000f
                val samplesToKeep = min(decoded.samples.size, MAX_SESSION_AUDIO_SAMPLES_16K - totalSamples)
                for (i in 0 until samplesToKeep) {
                    concatAudio.add(decoded.samples[i])
                }
                totalSamples += samplesToKeep
                val endSec = totalSamples / 16_000f
                val tr = transcriptBySegmentId[seg.segmentId]
                slices.add(
                    SegmentTimelineSlice(
                        segmentId = seg.segmentId,
                        transcriptId = tr?.transcriptId,
                        transcriptText = tr?.text?.takeIf { it != TranscriptionCoordinator.NO_SPEECH_PLACEHOLDER }.orEmpty(),
                        concatStartSec = startSec,
                        concatEndSec = endSec,
                        epochStartMs = seg.startTimestampMs,
                        epochEndMs = seg.endTimestampMs
                    )
                )
            }

            // Include transcripts whose raw audio was pruned so they are never invisible on Meeting timeline.
            val sliceSegIds = slices.map { it.segmentId }.toSet()
            val orphanTranscripts = transcripts.filterNot { it.segmentId in sliceSegIds }

            if (concatAudio.size < 16_000) {
                val note = "Raw audio unavailable or shorter than 1s — showing transcript turns without voice diarization."
                executiveDao.updateConversationSessionDiarization(
                    sessionId = sessionId,
                    status = DiarizationStatus.COMPLETED,
                    note = note,
                    updatedAtMs = now
                )
                val fallback = buildUnattributedTurnsFromTranscripts(
                    sessionId = sessionId,
                    sessionStartMs = sessionStartMs,
                    transcripts = transcripts.filterNot { it.segmentId in manuallyCorrectedSegmentIds },
                    nowMs = now
                )
                speakerMeetingDao.deleteAutoTurnsForSession(sessionId)
                if (fallback.isNotEmpty()) speakerMeetingDao.insertSpeakerTurns(fallback)
                return@withLock SessionDiarizationResult(
                    sessionId = sessionId,
                    status = DiarizationStatus.COMPLETED,
                    distinctSpeakers = 1,
                    turnCount = fallback.size + existingManualTurns.size,
                    note = note
                )
            }

            val audioArray = concatAudio.toFloatArray()
            val settings = settingsRepo.getSettings()
            val diarizedRes = diarizationEngine.diarize(
                mono16kSamples = audioArray,
                expectedSpeakerCount = -1,
                clusterThreshold = settings.speakerClusterThreshold
            )

            if (diarizedRes.isFailure) {
                val errMsg = diarizedRes.exceptionOrNull()?.message ?: "Diarization failed"
                Log.w(TAG, "Diarization failed for session=$sessionId: $errMsg")
                executiveDao.updateConversationSessionDiarization(
                    sessionId = sessionId,
                    status = DiarizationStatus.FAILED,
                    note = errMsg,
                    updatedAtMs = now
                )
                return@withLock SessionDiarizationResult(
                    sessionId = sessionId,
                    status = DiarizationStatus.FAILED,
                    distinctSpeakers = 0,
                    turnCount = existingManualTurns.size,
                    note = errMsg
                )
            }

            val diarized = diarizedRes.getOrDefault(emptyList())
            val enrolledVectors = loadDecryptedEnrolledSpeakers()
            val participants = speakerMeetingDao.getParticipantsForSession(sessionId)
            val participantProfileIds = participants.mapNotNull { it.voiceProfileId }.toSet()

            // Prioritize participants if enrolled & linked, but fall back across all consented enrolled profiles
            // unless user has explicit enrolled participant list matching.
            val prioritizedEnrolled = if (participantProfileIds.isNotEmpty()) {
                val selected = enrolledVectors.filter { it.profileId in participantProfileIds || it.isPrincipal }
                if (selected.isNotEmpty()) selected else enrolledVectors
            } else {
                enrolledVectors
            }

            val matchConfig = SpeakerMatchConfig(
                identifiedThreshold = settings.speakerIdentifiedThreshold,
                suggestedThreshold = settings.speakerSuggestedThreshold
            )

            val clusterMatches = matchClustersToProfiles(
                audio16k = audioArray,
                diarized = diarized,
                enrolled = prioritizedEnrolled,
                config = matchConfig
            )

            val activeSlices = slices.filterNot { it.segmentId in manuallyCorrectedSegmentIds }
            val generatedTurns = SpeakerTurnAligner.alignToTranscripts(
                sessionId = sessionId,
                sessionStartMs = sessionStartMs,
                slices = activeSlices,
                diarized = diarized,
                clusterMatches = clusterMatches,
                nowMs = now
            ) + buildUnattributedTurnsFromTranscripts(
                sessionId = sessionId,
                sessionStartMs = sessionStartMs,
                transcripts = orphanTranscripts.filterNot { it.segmentId in manuallyCorrectedSegmentIds },
                nowMs = now
            )

            speakerMeetingDao.deleteAutoTurnsForSession(sessionId)
            if (generatedTurns.isNotEmpty()) {
                speakerMeetingDao.insertSpeakerTurns(generatedTurns)
            }

            // Propagate high-confidence labels back onto TranscriptEntity if a clip has a single clear speaker.
            generatedTurns
                .filter { it.transcriptId != null }
                .groupBy { it.transcriptId!! }
                .forEach { (trId, turnsForTr) ->
                    val distinctLabels = turnsForTr.mapNotNull { turn ->
                        when (turn.matchState) {
                            SpeakerMatchState.IDENTIFIED -> turn.matchedDisplayName ?: turn.clusterSpeakerId
                            else -> turn.clusterSpeakerId
                        }
                    }.distinct()
                    val label = distinctLabels.joinToString(" & ").takeIf { it.isNotBlank() }
                    transcriptDao.updateSpeakerLabel(trId, label)
                }

            val allTurns = speakerMeetingDao.getTurnsForSession(sessionId)
            val refreshedTranscripts = runCatching { transcriptDao.getBySession(sessionId) }.getOrDefault(emptyList())
            if (refreshedTranscripts.isNotEmpty() && allTurns.isNotEmpty()) {
                val turnsByTr = allTurns.filter { it.transcriptId != null }.groupBy { it.transcriptId!! }
                runCatching { chunkAggregator.refreshSessionChunks(sessionId, refreshedTranscripts, turnsByTr) }
            }
            val speakerCount = allTurns.map { it.matchedProfileId ?: it.matchedDisplayName ?: it.clusterSpeakerId }.distinct().size
            val identifiedCount = allTurns.count { it.matchState == SpeakerMatchState.IDENTIFIED }
            val overlapCount = allTurns.count { it.isOverlappingSpeech }
            val summaryNote = buildString {
                append("$speakerCount speaker cluster(s), ${allTurns.size} turn(s)")
                if (identifiedCount > 0) append(", $identifiedCount identified")
                if (overlapCount > 0) append(", $overlapCount overlapping")
            }

            executiveDao.updateConversationSessionDiarization(
                sessionId = sessionId,
                status = DiarizationStatus.COMPLETED,
                note = summaryNote,
                updatedAtMs = System.currentTimeMillis()
            )

            SessionDiarizationResult(
                sessionId = sessionId,
                status = DiarizationStatus.COMPLETED,
                distinctSpeakers = speakerCount,
                turnCount = allTurns.size,
                note = summaryNote
            )
        }
    }

    suspend fun generateMeetingSummary(
        sessionId: String,
        templateKey: String = "EXECUTIVE_BRIEF"
    ): Result<SummaryEntity> {
        runCatching { memoryCoordinator.extractPendingTranscripts() }
        val res = memoryCoordinator.generateSummary(
            summaryType = SummaryType.MEETING,
            sessionId = sessionId,
            templateKey = templateKey
        )
        res.onSuccess { summary ->
            executiveDao.updateConversationSessionSummaryId(
                sessionId = sessionId,
                summaryId = summary.summaryId,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        return res
    }

    suspend fun addParticipantToMeeting(
        sessionId: String,
        displayName: String,
        organization: String = "",
        designation: String = "",
        voiceProfileId: String? = null,
        isPrincipal: Boolean = false
    ) {
        val cleanName = displayName.trim()
        if (cleanName.isBlank()) return
        val existing = speakerMeetingDao.getParticipantsForSession(sessionId)
        if (existing.any { it.displayName.equals(cleanName, ignoreCase = true) }) return

        val matchedProfile = voiceProfileId?.let { speakerMeetingDao.getVoiceProfile(it) }
            ?: speakerMeetingDao.getAllVoiceProfiles().firstOrNull { it.displayName.equals(cleanName, ignoreCase = true) }

        speakerMeetingDao.upsertParticipant(
            MeetingParticipantEntity(
                participantId = UUID.randomUUID().toString(),
                sessionId = sessionId,
                displayName = cleanName,
                organization = organization.ifBlank { matchedProfile?.organization.orEmpty() },
                designation = designation.ifBlank { matchedProfile?.designation.orEmpty() },
                voiceProfileId = matchedProfile?.profileId,
                isPrincipal = isPrincipal || (matchedProfile?.isPrincipal == true),
                createdAtMs = System.currentTimeMillis()
            )
        )
        syncParticipantsCsv(sessionId)
        runCatching {
            entityResolutionEngine.syncMeetingParticipantsToPeople(
                sessionId,
                speakerMeetingDao.getParticipantsForSession(sessionId)
            )
        }
    }

    suspend fun removeParticipantFromMeeting(sessionId: String, participantId: String) {
        speakerMeetingDao.deleteParticipant(participantId)
        syncParticipantsCsv(sessionId)
    }

    suspend fun updateMeetingMetadata(sessionId: String, title: String, category: String) {
        val participants = speakerMeetingDao.getParticipantsForSession(sessionId)
        executiveDao.updateConversationSessionMetadata(
            sessionId = sessionId,
            title = title.trim(),
            category = category.trim(),
            participantsCsv = participants.joinToString(", ") { it.displayName },
            updatedAtMs = System.currentTimeMillis()
        )
    }

    /**
     * Corrects speaker attribution with a traceable audit trail and strictly never modifies
     * biometric voiceprint embeddings automatically from ad-hoc meeting turns.
     */
    suspend fun correctSpeakerAttribution(
        turnId: String,
        newDisplayName: String,
        newProfileId: String?,
        applyToWholeCluster: Boolean,
        note: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = newDisplayName.trim()
            require(cleanName.isNotEmpty()) { "Speaker name cannot be empty." }
            val turn = speakerMeetingDao.getTurnById(turnId)
                ?: throw IllegalArgumentException("Speaker turn not found.")
            val now = System.currentTimeMillis()

            speakerMeetingDao.insertCorrectionAudit(
                SpeakerCorrectionAuditEntity(
                    auditId = UUID.randomUUID().toString(),
                    sessionId = turn.sessionId,
                    turnId = turn.turnId,
                    clusterSpeakerId = turn.clusterSpeakerId,
                    previousDisplayName = turn.matchedDisplayName ?: turn.clusterSpeakerId,
                    previousProfileId = turn.matchedProfileId,
                    previousMatchState = turn.matchState,
                    newDisplayName = cleanName,
                    newProfileId = newProfileId,
                    appliedToWholeCluster = applyToWholeCluster,
                    note = note.trim(),
                    correctedAtMs = now
                )
            )

            val affectedTurns = if (applyToWholeCluster) {
                val clusterTurns = speakerMeetingDao.getTurnsForCluster(turn.sessionId, turn.clusterSpeakerId)
                speakerMeetingDao.updateClusterSpeaker(
                    sessionId = turn.sessionId,
                    clusterSpeakerId = turn.clusterSpeakerId,
                    profileId = newProfileId,
                    displayName = cleanName,
                    confidence = 1.0f,
                    matchState = SpeakerMatchState.IDENTIFIED,
                    manuallyCorrected = true,
                    updatedAtMs = now
                )
                clusterTurns
            } else {
                speakerMeetingDao.updateTurnSpeaker(
                    turnId = turn.turnId,
                    profileId = newProfileId,
                    displayName = cleanName,
                    confidence = 1.0f,
                    matchState = SpeakerMatchState.IDENTIFIED,
                    manuallyCorrected = true,
                    updatedAtMs = now
                )
                listOf(turn)
            }

            affectedTurns.mapNotNull { it.transcriptId }.distinct().forEach { trId ->
                transcriptDao.updateSpeakerLabel(trId, cleanName)
                executiveDao.updateEvidenceSpeakerLabelForTranscript(trId, cleanName)
            }

            // Cascade rename across action-item owners, decisions, session summaries, and participant metadata.
            val oldLabels = affectedTurns
                .flatMap { listOfNotNull(it.matchedDisplayName, it.clusterSpeakerId) }
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals(cleanName, ignoreCase = true) }
                .distinct()
            if (oldLabels.isNotEmpty()) {
                for (oldLabel in oldLabels) {
                    runCatching { executiveDao.renameCommitmentOwnerForSession(turn.sessionId, oldLabel, cleanName, now) }
                    runCatching { executiveDao.renameDecisionOwnerForSession(turn.sessionId, oldLabel, cleanName, now) }
                }
                runCatching { memoryCoordinator.cascadeRenameInSessionSummaries(turn.sessionId, oldLabels, cleanName) }
                runCatching {
                    val session = executiveDao.getConversationSession(turn.sessionId)
                    if (session != null) {
                        var csv = session.participantsCsv
                        for (oldLabel in oldLabels) {
                            csv = csv.replace(oldLabel, cleanName)
                        }
                        if (csv != session.participantsCsv) {
                            executiveDao.updateConversationSessionMetadata(
                                sessionId = session.sessionId,
                                title = session.title,
                                category = session.category,
                                participantsCsv = csv,
                                updatedAtMs = now
                            )
                        }
                    }
                }
            }
        }
    }

    suspend fun renameSpeakerInSession(
        sessionId: String,
        turnId: String? = null,
        oldLabel: String? = null,
        newDisplayName: String,
        note: String = "Renamed via Companion"
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanNew = newDisplayName.trim()
            require(cleanNew.isNotEmpty()) { "Speaker name cannot be empty." }
            val turns = speakerMeetingDao.getTurnsForSession(sessionId)
            val matchedTurn = (turnId?.let { id -> turns.firstOrNull { it.turnId == id } })
                ?: oldLabel?.let { old ->
                    turns.firstOrNull {
                        it.clusterSpeakerId.equals(old, ignoreCase = true) ||
                            it.matchedDisplayName.equals(old, ignoreCase = true)
                    }
                }
            if (matchedTurn != null) {
                correctSpeakerAttribution(
                    turnId = matchedTurn.turnId,
                    newDisplayName = cleanNew,
                    newProfileId = null,
                    applyToWholeCluster = true,
                    note = note
                ).getOrThrow()
            } else {
                val now = System.currentTimeMillis()
                val oldClean = oldLabel?.trim().orEmpty()
                require(oldClean.isNotEmpty()) { "Speaker label required when no turns exist." }
                transcriptDao.renameSpeakerInSession(sessionId, oldClean, cleanNew)
                executiveDao.renameCommitmentOwnerForSession(sessionId, oldClean, cleanNew, now)
                executiveDao.renameDecisionOwnerForSession(sessionId, oldClean, cleanNew, now)
                memoryCoordinator.cascadeRenameInSessionSummaries(sessionId, listOf(oldClean), cleanNew)
            }
        }
    }

    suspend fun enrollVoiceProfile(
        displayName: String,
        organization: String,
        designation: String,
        isPrincipal: Boolean,
        consentConfirmed: Boolean,
        samples16k: List<FloatArray>
    ): Result<VoiceProfileEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = displayName.trim()
            require(cleanName.isNotEmpty()) { "Speaker name is required." }
            require(consentConfirmed) { "Explicit consent is required before saving a biometric voice profile." }
            require(samples16k.isNotEmpty()) { "Record or select at least one voice sample first." }

            val vectors = mutableListOf<FloatArray>()
            var totalAudioMs = 0L
            for (samples in samples16k) {
                val vec = speakerEmbeddingService.extractEmbedding(samples).getOrThrow()
                vectors.add(vec)
                totalAudioMs += (samples.size * 1000L) / SpeakerEmbeddingService.SAMPLE_RATE_HZ
            }

            val centroid = VoiceprintCodec.averageAndNormalize(vectors)
            val now = System.currentTimeMillis()
            val profileId = "vp_${UUID.randomUUID()}"
            val personId = "person_${UUID.randomUUID()}"
            val encryptedB64 = voiceprintVault.encryptEmbedding(profileId, personId, centroid)

            val entity = VoiceProfileEntity(
                profileId = profileId,
                personId = personId,
                displayName = cleanName,
                organization = organization.trim(),
                designation = designation.trim(),
                isPrincipal = isPrincipal,
                encryptedEmbeddingB64 = encryptedB64,
                embeddingModelId = SpeakerEmbeddingService.EMBEDDING_MODEL_ID,
                embeddingDim = centroid.size,
                sampleCount = vectors.size,
                totalEnrollmentAudioMs = totalAudioMs,
                consentStatus = VoiceConsentStatus.CONSENT_GRANTED,
                consentRecordedAtMs = now,
                verificationStatus = VoiceVerificationStatus.SELF_ENROLLED,
                createdAtMs = now,
                updatedAtMs = now
            )
            speakerMeetingDao.upsertVoiceProfile(entity)
            runCatching { entityResolutionEngine.syncVoiceProfileToPerson(entity) }
            entity
        }
    }

    suspend fun enrollVoiceProfileFromSegment(
        displayName: String,
        organization: String,
        designation: String,
        isPrincipal: Boolean,
        consentConfirmed: Boolean,
        segmentId: String
    ): Result<VoiceProfileEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val seg = syncedContentDao.getSegment(segmentId)
                ?: throw IllegalArgumentException("Selected audio clip no longer exists.")
            check(!seg.audioDeleted && seg.localEncryptedAudioPath.isNotBlank()) {
                "Selected audio clip has already been pruned."
            }
            val wav = audioStorage.decryptWavBytes(seg.localEncryptedAudioPath, seg.sessionId, seg.segmentId)
            val decoded = try {
                WavAudioUtils.decodeWavToMono16k(wav)
            } finally {
                wav.fill(0)
            }
            enrollVoiceProfile(
                displayName = displayName,
                organization = organization,
                designation = designation,
                isPrincipal = isPrincipal,
                consentConfirmed = consentConfirmed,
                samples16k = listOf(decoded.samples)
            ).getOrThrow()
        }
    }

    suspend fun revokeAndDeleteVoiceProfile(profileId: String) = withContext(Dispatchers.IO) {
        speakerMeetingDao.updateVoiceProfileConsent(profileId, VoiceConsentStatus.CONSENT_REVOKED, System.currentTimeMillis())
        speakerMeetingDao.deleteVoiceProfile(profileId)
    }

    suspend fun ensureSessionCreatedForMeeting(
        sessionId: String,
        title: String,
        category: String,
        participantsCsv: String,
        consentConfirmed: Boolean
    ) {
        val now = System.currentTimeMillis()
        executiveDao.upsertConversationSession(
            ConversationSessionEntity(
                sessionId = sessionId,
                captureMode = com.personalai.primary.data.db.CaptureMode.MEETING,
                title = title.trim(),
                category = category.trim(),
                participantsCsv = participantsCsv.trim(),
                consentConfirmed = consentConfirmed,
                preserveAudio = true,
                diarizationStatus = DiarizationStatus.PENDING,
                createdAtMs = now,
                updatedAtMs = now
            )
        )
        val parsedNames = participantsCsv.split(",", ";")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
        val enrolled = speakerMeetingDao.getAllVoiceProfiles()
        val participantEntities = parsedNames.map { name ->
            val vp = enrolled.firstOrNull { it.displayName.equals(name, ignoreCase = true) }
            MeetingParticipantEntity(
                participantId = UUID.randomUUID().toString(),
                sessionId = sessionId,
                displayName = name,
                organization = vp?.organization.orEmpty(),
                designation = vp?.designation.orEmpty(),
                voiceProfileId = vp?.profileId,
                isPrincipal = vp?.isPrincipal == true || name.equals("Principal", ignoreCase = true) || name.equals("Me", ignoreCase = true),
                createdAtMs = now
            )
        }
        if (participantEntities.isNotEmpty()) {
            speakerMeetingDao.upsertParticipants(participantEntities)
            runCatching { entityResolutionEngine.syncMeetingParticipantsToPeople(sessionId, participantEntities) }
        }
    }

    private suspend fun syncParticipantsCsv(sessionId: String) {
        val session = executiveDao.getConversationSession(sessionId) ?: return
        val participants = speakerMeetingDao.getParticipantsForSession(sessionId)
        executiveDao.updateConversationSessionMetadata(
            sessionId = sessionId,
            title = session.title,
            category = session.category,
            participantsCsv = participants.joinToString(", ") { it.displayName },
            updatedAtMs = System.currentTimeMillis()
        )
    }

    private suspend fun loadDecryptedEnrolledSpeakers(): List<EnrolledSpeakerVector> {
        val profiles = speakerMeetingDao.getAllVoiceProfiles()
            .filter { it.consentStatus == VoiceConsentStatus.CONSENT_GRANTED }
        return profiles.mapNotNull { profile ->
            runCatching {
                val vec = voiceprintVault.decryptEmbedding(profile.profileId, profile.personId, profile.encryptedEmbeddingB64)
                EnrolledSpeakerVector(
                    profileId = profile.profileId,
                    personId = profile.personId,
                    displayName = profile.displayName,
                    isPrincipal = profile.isPrincipal,
                    embedding = vec
                )
            }.getOrNull()
        }
    }

    private suspend fun matchClustersToProfiles(
        audio16k: FloatArray,
        diarized: List<DiarizedSegment>,
        enrolled: List<EnrolledSpeakerVector>,
        config: SpeakerMatchConfig
    ): Map<Int, SpeakerMatchDecision> {
        if (enrolled.isEmpty() || diarized.isEmpty()) return emptyMap()
        val byCluster = diarized.groupBy { it.speakerIndex }
        val results = mutableMapOf<Int, SpeakerMatchDecision>()

        for ((clusterIdx, segs) in byCluster) {
            // Prefer non-overlapping speech spans for clean voiceprint extraction.
            val preferred = segs.filterNot { it.isOverlapping }.ifEmpty { segs }
                .sortedByDescending { it.endSec - it.startSec }

            val collectedSamples = mutableListOf<Float>()
            for (seg in preferred) {
                if (collectedSamples.size >= MAX_CLUSTER_PROBE_SAMPLES) break
                val startIdx = (seg.startSec * 16_000f).toInt().coerceIn(0, audio16k.size)
                val endIdx = (seg.endSec * 16_000f).toInt().coerceIn(startIdx, audio16k.size)
                if (endIdx - startIdx < 6_400) continue
                val remaining = MAX_CLUSTER_PROBE_SAMPLES - collectedSamples.size
                val takeEnd = min(endIdx, startIdx + remaining)
                for (i in startIdx until takeEnd) {
                    collectedSamples.add(audio16k[i])
                }
            }
            if (collectedSamples.size < 12_800) continue

            speakerEmbeddingService.extractEmbedding(collectedSamples.toFloatArray())
                .onSuccess { clusterVec ->
                    results[clusterIdx] = SpeakerMatcher.matchEmbedding(clusterVec, enrolled, config)
                }
        }
        return results
    }

    private fun buildUnattributedTurnsFromTranscripts(
        sessionId: String,
        sessionStartMs: Long,
        transcripts: List<com.personalai.primary.data.db.TranscriptEntity>,
        nowMs: Long
    ): List<SpeakerTurnEntity> {
        return transcripts.map { tr ->
            val explicitLabel = tr.speakerLabel?.takeIf { it.isNotBlank() }
            SpeakerTurnEntity(
                turnId = UUID.randomUUID().toString(),
                sessionId = sessionId,
                segmentId = tr.segmentId,
                transcriptId = tr.transcriptId,
                clusterSpeakerId = explicitLabel ?: "Speaker 1",
                startTimeMs = tr.startTimeMs,
                endTimeMs = max(tr.endTimeMs, tr.startTimeMs + 100L),
                relativeStartMs = (tr.startTimeMs - sessionStartMs).coerceAtLeast(0L),
                relativeEndMs = (tr.endTimeMs - sessionStartMs).coerceAtLeast(100L),
                text = tr.text,
                matchedProfileId = null,
                matchedDisplayName = explicitLabel,
                matchConfidence = if (explicitLabel != null) 1f else 0f,
                matchState = if (explicitLabel != null) SpeakerMatchState.IDENTIFIED else SpeakerMatchState.UNKNOWN,
                isOverlappingSpeech = false,
                isManuallyCorrected = false,
                createdAtMs = nowMs,
                updatedAtMs = nowMs
            )
        }
    }

    companion object {
        private const val TAG = "MeetingIntelCoordinator"
        private const val MAX_SESSION_AUDIO_SAMPLES_16K = 28_800_000 // ~30 min at 16 kHz
        private const val MAX_CLUSTER_PROBE_SAMPLES = 320_000 // 20s at 16 kHz
    }
}
