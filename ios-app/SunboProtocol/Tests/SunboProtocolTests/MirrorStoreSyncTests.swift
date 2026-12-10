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
}
