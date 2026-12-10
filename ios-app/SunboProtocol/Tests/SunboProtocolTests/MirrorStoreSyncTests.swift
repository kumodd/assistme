import Foundation
import XCTest
@testable import SunboProtocol

final class MirrorStoreSyncTests: XCTestCase {

    func testDeltaApplyTombstonesFts5SearchAndOfflineOutbox() async throws {
        let store = try SovereignMirrorStore(path: ":memory:")
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        let initial = SovereignSyncDeltaBundle(
            latestRevision: 10,
            fullSnapshot: true,
            serverTimeMs: nowMs,
            sessions: [
                RemoteSessionDto(sessionId: "sess-1", deviceId: "sovereign_local", firstSegmentAtMs: nowMs, lastSegmentAtMs: nowMs, segmentCount: 1)
            ],
            segments: [
                RemoteSegmentDto(
                    segmentId: "seg-1",
                    sessionId: "sess-1",
                    sequenceNumber: 1,
                    startTimestampMs: nowMs,
                    endTimestampMs: nowMs + 4_500,
                    durationMs: 4_500,
                    wavSizeBytes: 144_044,
                    checksum: "abc",
                    syncedAtMs: nowMs,
                    asrStatusName: "COMPLETED"
                )
            ],
            transcripts: [
                RemoteTranscriptDto(
                    transcriptId: "tr-1",
                    segmentId: "seg-1",
                    sessionId: "sess-1",
                    text: "Ship the Sovereign Vault iPhone app over Bluetooth L2CAP.",
                    language: "en",
                    startTimeMs: nowMs,
                    endTimeMs: nowMs + 4_500,
                    confidence: 0.95,
                    asrProvider: "Maya Transcribe • Qwen3-ASR-0.6B",
                    createdAtMs: nowMs,
                    memoryExtractionStatusName: "COMPLETED"
                )
            ],
            memories: [
                RemoteMemoryDto(
                    memoryId: "mem-1",
                    categoryName: "DECISION",
                    title: "iPhone Bluetooth Architecture",
                    content: "Use CoreBluetooth GATT and L2CAP CoC with CryptoKit.",
                    sourceTranscriptId: "tr-1",
                    sourceSegmentId: "seg-1",
                    sessionId: "sess-1",
                    sourceTimestampMs: nowMs,
                    confidence: 0.94,
                    certaintyLevelName: "EXPLICIT",
                    entitiesCsv: "CoreBluetooth,iPhone",
                    extractedAtMs: nowMs,
                    isPinned: false,
                    updatedAtMs: nowMs
                ),
                RemoteMemoryDto(
                    memoryId: "mem-2",
                    categoryName: "IDEA",
                    title: "Temporary Draft",
                    content: "Will be deleted via tombstone.",
                    sourceTranscriptId: "tr-1",
                    sourceSegmentId: "seg-1",
                    sessionId: "sess-1",
                    sourceTimestampMs: nowMs - 10_000,
                    confidence: 0.80,
                    certaintyLevelName: "INFERRED_MEDIUM",
                    extractedAtMs: nowMs,
                    updatedAtMs: nowMs
                )
            ],
            tasks: [
                RemoteTaskDto(
                    taskId: "task-1",
                    memoryId: "mem-1",
                    sourceTranscriptId: "tr-1",
                    title: "Verify SAS pairing on iPhone 15",
                    notes: "Test against Android Sovereign Vault",
                    statusName: "OPEN",
                    createdAtMs: nowMs,
                    priority: 2
                )
            ]
        )

        try await store.applyDeltaBundle(initial)
        let snap1 = try await store.fetchSnapshot()
        XCTAssertEqual(snap1.totalClipsCount, 1)
        XCTAssertEqual(snap1.activeMemories.count, 2)
        XCTAssertEqual(snap1.tasks.count, 1)
        XCTAssertEqual(snap1.segmentsWithTranscripts.first?.transcript?.transcriptId, "tr-1")

        // FTS5 prefix search across memories & transcripts
        let memHits = try await store.searchMemoryIdsFts(query: "CoreBlue")
        XCTAssertEqual(memHits, ["mem-1"])
        let trHits = try await store.searchTranscriptIdsFts(query: "Sovereign L2CAP")
        XCTAssertEqual(trHits, ["tr-1"])

        // Incremental delta deleting mem-2 via tombstone & completing task-1
        let delta = SovereignSyncDeltaBundle(
            latestRevision: 11,
            fullSnapshot: false,
            serverTimeMs: nowMs + 5_000,
            tasks: [
                RemoteTaskDto(
                    taskId: "task-1",
                    memoryId: "mem-1",
                    sourceTranscriptId: "tr-1",
                    title: "Verify SAS pairing on iPhone 15",
                    notes: "Test against Android Sovereign Vault",
                    statusName: "DONE",
                    createdAtMs: nowMs,
                    priority: 2
                )
            ],
            tombstones: [
                RemoteTombstoneDto(entityType: "MEMORY", entityId: "mem-2", revision: 11, deletedAtMs: nowMs + 5_000)
            ]
        )
        try await store.applyDeltaBundle(delta)
        let snap2 = try await store.fetchSnapshot()
        XCTAssertEqual(snap2.activeMemories.map(\.memoryId), ["mem-1"])
        XCTAssertEqual(snap2.tasks.first?.statusName, "DONE")

        // Offline outbox FIFO queue & optimistic pin
        let pinPayload = SovereignVaultMutationPayload(
            mutationId: "mut-pin-1",
            type: .togglePinMemory,
            memoryId: "mem-1",
            pinned: true
        )
        try await store.applyOptimisticMutation(pinPayload)
        let jsonStr = String(data: try JSONEncoder().encode(pinPayload), encoding: .utf8)!
        try await store.enqueueOutbox(PendingRemoteMutation(mutationId: "mut-pin-1", payloadJson: jsonStr, createdAtMs: nowMs + 6_000))

        let snap3 = try await store.fetchSnapshot()
        XCTAssertTrue(snap3.activeMemories.first?.isPinned == true)
        XCTAssertEqual(snap3.pendingOutboxCount, 1)
        let pending = try await store.pendingOutbox()
        XCTAssertEqual(pending.first?.mutationId, "mut-pin-1")

        // Insights computation
        let insights = SecondMindInsightsEngine.compute(
            segments: snap3.segmentsWithTranscripts,
            memories: snap3.activeMemories,
            tasks: snap3.tasks,
            entities: snap3.topEntities
        )
        XCTAssertEqual(insights.todayClipsCount, 1)
        XCTAssertEqual(insights.todaySpokenSeconds, 4)
        XCTAssertEqual(insights.pinnedCount, 1)
        XCTAssertEqual(insights.completedTasksCount, 1)
        XCTAssertEqual(insights.captureStreakDays, 1)
        XCTAssertEqual(insights.last7Days.count, 7)

        try await store.wipeAll()
        let empty = try await store.fetchSnapshot()
        XCTAssertEqual(empty.totalClipsCount, 0)
        XCTAssertEqual(empty.pendingOutboxCount, 0)
    }

    func testExecutiveSyncDuplicatePreventionAndOptimisticMutations() async throws {
        let store = try SovereignMirrorStore(path: ":memory:")
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        let execBundle = SovereignSyncDeltaBundle(
            latestRevision: 50,
            fullSnapshot: false,
            serverTimeMs: nowMs,
            protocolVersion: 2,
            conversationSessions: [
                RemoteConversationSessionDto(
                    sessionId: "mtg-1",
                    captureModeName: "MEETING",
                    title: "Series A Partner Sync",
                    participantsCsv: "Rahul,Ananya",
                    diarizationStatusName: "COMPLETED",
                    createdAtMs: nowMs,
                    updatedAtMs: nowMs
                )
            ],
            commitments: [
                RemoteCommitmentDto(
                    commitmentId: "com-1",
                    ownerRoleName: "PRINCIPAL",
                    ownerName: "Principal",
                    recipientName: "Rahul",
                    actionText: "Share term sheet feedback",
                    statusName: "PENDING",
                    sessionId: "mtg-1",
                    sourceTranscriptId: "tr-1",
                    verificationStatusName: "EXTRACTED",
                    createdAtMs: nowMs,
                    updatedAtMs: nowMs
                )
            ],
            decisions: [
                RemoteDecisionDto(
                    decisionId: "dec-1",
                    title: "Proceed with diligence",
                    description: "Review customer cohort metrics",
                    attributionTypeName: "DECISION",
                    statusName: "DECIDED",
                    sessionId: "mtg-1",
                    sourceTranscriptId: "tr-1",
                    decidedAtMs: nowMs,
                    createdAtMs: nowMs,
                    updatedAtMs: nowMs
                )
            ],
            opportunities: [
                RemoteOpportunityDto(
                    opportunityId: "opp-1",
                    title: "Acme Robotics Seed",
                    description: "Exploratory robotics deal",
                    potentialValueText: "INR 5 Cr",
                    stageName: "EXPLORING",
                    sessionId: "mtg-1",
                    sourceTranscriptId: "tr-1",
                    verificationStatusName: "UNVERIFIED",
                    createdAtMs: nowMs,
                    updatedAtMs: nowMs
                )
            ],
            people: [
                RemotePersonDto(
                    personId: "per-1",
                    canonicalName: "Rahul",
                    organization: "Acme Robotics",
                    designation: "Founder",
                    hasEnrolledVoice: true,
                    mentionCount: 3,
                    lastInteractionAtMs: nowMs,
                    updatedAtMs: nowMs
                )
            ],
            dailyBriefing: RemoteDailyBriefingDto(
                generatedAtMs: nowMs,
                dateLabel: "Thursday, Dec 10",
                topPriorities: [
                    RemoteDailyBriefingPriorityDto(title: "Share term sheet feedback", detail: "Rahul", categoryLabel: "Pending")
                ],
                pendingCommitmentsCount: 1,
                markdownBody: "# Daily Executive Briefing"
            )
        )

        let firstOutcome = try await store.applyDeltaBundle(execBundle, payloadSha256: "digest-50")
        XCTAssertEqual(firstOutcome, .applied)

        // Duplicate identical (revision, digest) must be safely skipped
        let dupOutcome = try await store.applyDeltaBundle(execBundle, payloadSha256: "digest-50")
        XCTAssertEqual(dupOutcome, .skippedDuplicate)

        let snap = try await store.fetchSnapshot()
        XCTAssertEqual(snap.conversationSessions.count, 1)
        XCTAssertEqual(snap.commitments.first?.actionText, "Share term sheet feedback")
        XCTAssertEqual(snap.decisions.count, 1)
        XCTAssertEqual(snap.opportunities.first?.potentialValueText, "INR 5 Cr")
        XCTAssertEqual(snap.people.first?.hasEnrolledVoice, true)
        XCTAssertEqual(snap.dailyBriefing?.topPriorities.count, 1)

        // Optimistic executive mutation on iPhone updates mirror immediately
        try await store.applyOptimisticMutation(
            SovereignVaultMutationPayload(
                mutationId: "mut-com-1",
                type: .updateCommitmentStatus,
                entityId: "com-1",
                statusName: "COMPLETED",
                verificationStatusName: "USER_VERIFIED"
            )
        )
        let afterMut = try await store.fetchSnapshot()
        XCTAssertEqual(afterMut.commitments.first?.statusName, "COMPLETED")
        XCTAssertEqual(afterMut.commitments.first?.verificationStatusName, "USER_VERIFIED")

        // Legacy v1 JSON delta without executive fields still decodes cleanly
        let legacyJson = """
        {"latestRevision":1,"fullSnapshot":false,"serverTimeMs":1000}
        """
        let legacyDecoded = try JSONDecoder().decode(SovereignSyncDeltaBundle.self, from: Data(legacyJson.utf8))
        XCTAssertEqual(legacyDecoded.protocolVersion, 1)
        XCTAssertTrue(legacyDecoded.commitments.isEmpty)
        XCTAssertNil(legacyDecoded.dailyBriefing)
    }
}
