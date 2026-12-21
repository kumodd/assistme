import SunboProtocol
import SwiftUI
import UIKit
@preconcurrency import UserNotifications

/// Application delegate ensuring `AppEnvironment.shared` (and therefore `CBCentralManager` with
/// persistent restore identifier `com.personalai.sunbo.sovereign.central`) initializes immediately
/// inside `application(_:didFinishLaunchingWithOptions:)`—even when iOS wakes Sunbo headlessly
/// in the background after memory eviction via CoreBluetooth State Restoration.
@MainActor
final class SunboAppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        let env = AppEnvironment.shared
        let launchedInBackground = (application.applicationState == .background)
            || (launchOptions?[.bluetoothCentrals] != nil)
        env.bleManager.setAppForegroundState(!launchedInBackground)
        if launchedInBackground {
            env.controller.onAppEnteredBackground()
        } else {
            env.controller.refreshNotificationPermissionStatus(resyncRemindersIfAuthorized: true)
        }
        return true
    }

    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .sound, .list])
    }
}

@main
struct SunboPrimaryApp: App {
    @UIApplicationDelegateAdaptor(SunboAppDelegate.self) private var appDelegate
    @Environment(\.scenePhase) private var scenePhase
    private let env = AppEnvironment.shared

    var body: some Scene {
        WindowGroup {
            #if DEBUG
            if ProcessInfo.processInfo.arguments.contains("--debug-preview-timeline") {
                DebugTimelinePreviewHost(controller: env.controller)
                    .preferredColorScheme(env.controller.keyBundle.isStealthDark ? .dark : .light)
                    .tint(SunboPalette.linkBlue)
            } else if ProcessInfo.processInfo.arguments.contains("--e2e-timeline-ai") {
                DebugTimelineE2ERunnerHost(controller: env.controller)
                    .preferredColorScheme(env.controller.keyBundle.isStealthDark ? .dark : .light)
                    .tint(SunboPalette.linkBlue)
            } else {
                mainRootContent
            }
            #else
            mainRootContent
            #endif
        }
    }

    private var mainRootContent: some View {
        ZStack {
            RootShellView(controller: env.controller)
            if env.privacyLockManager.isLocked {
                CompanionBiometricLockScreen(lockManager: env.privacyLockManager)
                    .transition(.opacity)
            }
            if env.privacyLockManager.isPrivacyVeilVisible {
                CompanionPrivacyVeilView()
                    .transition(.opacity)
            }
        }
        .preferredColorScheme(env.controller.keyBundle.isStealthDark ? .dark : .light)
        .tint(SunboPalette.linkBlue)
        .onChange(of: scenePhase) { _, newPhase in
            env.privacyLockManager.handleScenePhaseChange(newPhase)
            switch newPhase {
            case .active:
                env.controller.onAppBecameActive()
            case .background:
                env.controller.onAppEnteredBackground()
            default:
                break
            }
        }
    }
}

#if DEBUG
@MainActor
private struct DebugTimelinePreviewHost: View {
    @Bindable var controller: RemoteSovereignController
    @State private var seeded = false

    var body: some View {
        NavigationStack {
            TranscriptChatTimelineView(controller: controller)
        }
        .onAppear {
            guard !seeded else { return }
            seeded = true
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            let samples: [(String, String, String, Int64)] = [
                ("s1", "Maya", "Let's finalize the Sunbo beta checklist today. BLE deduplication on iOS is now keyed by deviceTagHex so rotated MACs don't create duplicate pair rows.", nowMs - 600_000),
                ("s2", "Sam", "Great! On Android, we also pinned Qwen3 to 4 performance CPU cores and added /no_think, bringing summarize latency down from 132s to 34s.", nowMs - 480_000),
                ("s3", "Maya", "Before shipping Friday, please verify Action Items and Summary Markdown rendering on the iPhone Transcript Timeline screen.", nowMs - 300_000),
                ("s4", "Sam", "Will do. I'll also confirm Gemma 4 E2B stays within our 3750 MB RAM budget on the Motorola Edge 70 Fusion.", nowMs - 180_000)
            ]
            let rows = samples.enumerated().map { idx, item in
                let seg = RemoteSegmentDto(
                    segmentId: "seg-\(item.0)",
                    sessionId: "sess-preview",
                    sequenceNumber: Int64(idx + 1),
                    startTimestampMs: item.3,
                    endTimestampMs: item.3 + 20_000,
                    durationMs: 20_000,
                    wavSizeBytes: 0,
                    checksum: "chk-\(item.0)",
                    syncedAtMs: item.3,
                    asrStatusName: "COMPLETED",
                    audioDeleted: true
                )
                let tr = RemoteTranscriptDto(
                    transcriptId: "tr-\(item.0)",
                    segmentId: "seg-\(item.0)",
                    sessionId: "sess-preview",
                    text: item.2,
                    language: "en",
                    startTimeMs: item.3,
                    endTimeMs: item.3 + 20_000,
                    confidence: 0.96,
                    speakerLabel: item.1,
                    asrProvider: "Whisper Base",
                    createdAtMs: item.3,
                    memoryExtractionStatusName: "COMPLETED"
                )
                return MirroredSegmentWithTranscript(segment: seg, transcript: tr)
            }
            controller.snapshot = MirrorDatabaseSnapshot(
                segmentsWithTranscripts: rows,
                activeMemories: [],
                archivedMemories: [],
                topEntities: [],
                tasks: [],
                summaries: [],
                askHistory: [],
                pendingOutboxCount: 0,
                totalClipsCount: rows.count,
                pendingAsrCount: 0,
                failedAsrCount: 0,
                activeAudioChunkCount: 0,
                activeAudioBytes: 0
            )
            controller.timelineAskAnswer = AskAnswerState(
                queryId: "preview-q1",
                question: "Summarize key takeaways from all transcripts in crisp Markdown bullets with headings.",
                answer: """
                ### Key Takeaways
                - **BLE Pairing Fixed:** iOS deduplicates rotated Android MACs using `deviceTagHex` [S1].
                - **3.9× Faster Summarize:** Qwen3 pinned to 4 CPU threads with `/no_think` (`132s → 34s`) [S2].

                ### Action Items
                - [ ] Test Summary & Action Items Markdown on iPhone Timeline (Maya, **Today**) [S3]
                - [x] Verify Gemma 4 E2B RAM budget under `3750 MB` (Sam) [S4]

                | Owner | Item | Due |
                | --- | --- | --- |
                | Maya | Timeline AI QA | Today |
                | Sam | RAM check | Fri |
                """,
                citedSources: [
                    SovereignCitedSourceDto(sourceIndex: 1, ownerType: "TRANSCRIPT", transcriptId: "tr-s1", memoryId: nil, title: "S1", snippet: samples[0].2, timestampMs: samples[0].3, certainty: "HIGH", sessionId: "sess-preview", sourceLabel: "Ambient", speakerLabel: "Maya", relativeTimestampLabel: nil, recordType: nil, verificationLabel: nil)
                ],
                providerUsed: "LiteRT-LM (gemma-4-e2b)",
                grounded: true,
                followUpSuggestions: ["Draft follow-up email", "List risks & blockers"],
                activeModelId: "gemma-4-e2b",
                thinkingTokens: 0,
                thinkingDurationMs: 0,
                elapsedMs: 18_400
            )
        }
    }
}

@MainActor
private struct DebugTimelineE2ERunnerHost: View {
    @Bindable var controller: RemoteSovereignController

    private func log(_ msg: String) {
        print("[E2E] \(msg)")
        fflush(stdout)
    }

    var body: some View {
        NavigationStack {
            TranscriptChatTimelineView(controller: controller)
        }
        .task {
            log("Starting E2E Timeline AI test...")
            log("Initial state: isPaired=\(controller.isPaired), bleState=\(controller.bleState.rawValue), btState=\(controller.bluetoothState.rawValue), segments=\(controller.snapshot.segmentsWithTranscripts.count)")
            controller.onAppBecameActive()

            // Wait up to 25s for BLE READY
            var waited = 0
            while !controller.isReady && waited < 50 {
                try? await Task.sleep(for: .milliseconds(500))
                waited += 1
                if waited % 6 == 0 {
                    log("Waiting BLE... t=\(waited/2)s bleState=\(controller.bleState.rawValue) btState=\(controller.bluetoothState.rawValue) err=\(controller.lastBleError ?? "none")")
                }
            }
            log("Post-wait: isReady=\(controller.isReady) bleState=\(controller.bleState.rawValue) segments=\(controller.snapshot.segmentsWithTranscripts.count) modelsCount=\(controller.modelsState?.models.count ?? -1) loadedLlm=\(controller.modelsState?.models.first(where: { $0.categoryName == "LLM" && $0.isLoaded })?.modelId ?? "none")")

            if !controller.isReady {
                log("ABORT: Vault BLE not ready after 25s")
                log("[E2E-DONE]")
                return
            }

            // Give initial models/delta sync a moment if still running
            var syncWait = 0
            while controller.modelsState == nil && syncWait < 16 {
                try? await Task.sleep(for: .milliseconds(500))
                syncWait += 1
            }
            log("Before tests: segments=\(controller.snapshot.segmentsWithTranscripts.count) modelsCount=\(controller.modelsState?.models.count ?? -1) autoLoad=\(controller.autoLoadDownloadedModel) thinkingMode=\(controller.thinkingModePreference.rawValue)")

            await runPrompt(
                label: "SUMMARIZE",
                question: "Summarize key takeaways from all transcripts in crisp bullets with headings."
            )
            try? await Task.sleep(for: .seconds(2))
            await runPrompt(
                label: "ACTION_ITEMS",
                question: "List all action items, owners, and deadlines from all transcripts as a checklist."
            )
            log("[E2E-DONE]")
        }
    }

    private func runPrompt(label: String, question: String) async {
        controller.clearTimelineAskAnswer()
        try? await Task.sleep(for: .milliseconds(300))
        let start = Date()
        log("--- \(label) START ---")
        controller.askTimelineQuestion(sessionId: nil, question: question)

        var lastStage = ""
        var lastStreamLen = -1
        for tick in 0..<240 {
            try? await Task.sleep(for: .milliseconds(500))
            let elapsed = String(format: "%.1fs", Date().timeIntervalSince(start))
            let phase = controller.liveAskActivity.phase.rawValue
            let detail = controller.liveAskActivity.detail
            let streamLen = controller.streamingAskText.count
            let stageKey = "\(phase)|\(detail)|\(controller.liveAskActivity.thinkingTokens)|\(controller.liveAskActivity.activeModelId ?? "")"
            if stageKey != lastStage {
                lastStage = stageKey
                log("\(label) t=\(elapsed) phase=\(phase) model=\(controller.liveAskActivity.activeModelId ?? "-") thinkTok=\(controller.liveAskActivity.thinkingTokens) detail=\(detail)")
            }
            if streamLen != lastStreamLen && streamLen > 0 && (tick % 4 == 0 || lastStreamLen <= 0) {
                lastStreamLen = streamLen
                log("\(label) t=\(elapsed) streamingChars=\(streamLen)")
            }
            if let readiness = controller.pendingModelReadiness {
                log("\(label) BLOCKED_BY_MODEL_READINESS: \(readiness.decision)")
                return
            }
            if let ans = controller.timelineAskAnswer {
                log("\(label) SUCCESS in \(elapsed) provider=\(ans.providerUsed) model=\(ans.activeModelId ?? "-") elapsedMs=\(ans.elapsedMs) thinkTok=\(ans.thinkingTokens) cited=\(ans.citedSources.count) answerLen=\(ans.answer.count)")
                log("\(label) ANSWER:\n\(ans.answer)\n--- END \(label) ---")
                return
            }
            if controller.liveAskActivity.phase == .failed {
                log("\(label) FAILED in \(elapsed) detail=\(controller.liveAskActivity.detail) error=\(controller.liveAskActivity.errorMessage ?? "nil") partialLen=\(controller.streamingAskText.count)")
                return
            }
        }
        log("\(label) TIMEOUT after 120s phase=\(controller.liveAskActivity.phase.rawValue) streamLen=\(controller.streamingAskText.count)")
    }
}
#endif

private struct CompanionBiometricLockScreen: View {
    let lockManager: CompanionPrivacyLockManager

    var body: some View {
        ZStack {
            SunboPalette.canvas.ignoresSafeArea()
            VStack(spacing: 18) {
                Circle()
                    .fill(SunboPalette.emeraldSoft)
                    .frame(width: 76, height: 76)
                    .overlay(
                        Image(systemName: "faceid")
                            .font(.system(size: 32, weight: .semibold))
                            .foregroundStyle(SunboPalette.emerald)
                    )
                Text("Sunbo Vault Locked")
                    .font(.title2.bold())
                    .foregroundStyle(SunboPalette.inkPrimary)
                Text("Zero iCloud Sync · Local Keychain & Hardware Biometric Protection")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkMuted)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 28)
                if let err = lockManager.lastAuthError {
                    Text(err)
                        .font(.caption)
                        .foregroundStyle(SunboPalette.heroCoral)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 24)
                }
                Button {
                    lockManager.unlockWithBiometrics()
                } label: {
                    Label(lockManager.isAuthenticating ? "Verifying…" : "Unlock with Face ID", systemImage: "lock.open.fill")
                        .font(.subheadline.weight(.semibold))
                        .padding(.horizontal, 22)
                        .padding(.vertical, 12)
                        .background(SunboPalette.emerald, in: Capsule())
                        .foregroundStyle(.white)
                }
                .disabled(lockManager.isAuthenticating)
            }
        }
        .onAppear {
            lockManager.unlockWithBiometrics()
        }
    }
}

private struct CompanionPrivacyVeilView: View {
    var body: some View {
        ZStack {
            Rectangle().fill(.ultraThinMaterial).ignoresSafeArea()
            SunboPalette.canvas.opacity(0.92).ignoresSafeArea()
            VStack(spacing: 10) {
                Image(systemName: "shield.lefthalf.filled")
                    .font(.system(size: 36, weight: .semibold))
                    .foregroundStyle(SunboPalette.emerald)
                Text("Sunbo Companion")
                    .font(.headline)
                    .foregroundStyle(SunboPalette.inkPrimary)
                Text("Encrypted Boardroom Privacy Shield")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkMuted)
            }
        }
    }
}
