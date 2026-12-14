import SunboProtocol
import SwiftUI

public enum SunboTab: Hashable {
    case live
    case sessions
    case actions
    case ask
    case secondMind
}

/// Top-level iOS Sunbo Primary Companion shell:
/// - Unpaired → `SovereignPairingScreen` (with offline iPhone Voice Journal & Quick Capture support)
/// - Paired → Dual-mic status bar + 5-tab workspace (`Live`, `Journal`, `Ask`, `2nd Mind`, `Audio`)
///   with Settings accessible via the top-bar gear button across all tabs.
public struct RootShellView: View {
    @Bindable public var controller: RemoteSovereignController

    @State private var selectedTab: SunboTab = .live
    @State private var secondMindSegment: SecondMindSegment = .vault
    @State private var showCaptureSheet = false
    @State private var showSettingsSheet = false
    @State private var showJournalSheet = false

    public init(controller: RemoteSovereignController) {
        self.controller = controller
    }

    public var body: some View {
        Group {
            if !controller.isPaired {
                SovereignPairingScreen(controller: controller)
            } else {
                pairedWorkspace
            }
        }
        .overlay(alignment: .bottom) {
            RootToastBannerHost(controller: controller)
        }
        .sheet(isPresented: $showCaptureSheet) {
            QuickCaptureThoughtSheet(isConnected: controller.isReady) { title, content, category, pinned, createTask in
                controller.captureManualMemory(
                    title: title,
                    content: content,
                    category: category,
                    pinned: pinned,
                    createTask: createTask
                )
            }
        }
        .sheet(isPresented: $showSettingsSheet) {
            NavigationStack {
                VaultSettingsTab(controller: controller)
                    .toolbar {
                        ToolbarItem(placement: .topBarLeading) {
                            Button("Done") { showSettingsSheet = false }
                                .font(.subheadline.weight(.semibold))
                        }
                    }
            }
        }
        .sheet(isPresented: $showJournalSheet) {
            JournalSpaceTab(
                controller: controller,
                onOpenSettings: {
                    showJournalSheet = false
                    showSettingsSheet = true
                },
                onAskAboutContext: { prompt in
                    showJournalSheet = false
                    selectedTab = .ask
                    if controller.isReady && !controller.isAskingRemote {
                        controller.askQuestion(prompt)
                    } else {
                        controller.prefillAskQuestion = prompt
                    }
                },
                onOpenAudioSession: { tid in
                    showJournalSheet = false
                    controller.highlightedTranscriptId = tid
                    selectedTab = .sessions
                }
            )
        }
    }

    private var pairedWorkspace: some View {
        VStack(spacing: 0) {
            CompactTopMicBarHost(controller: controller, selectedTab: $selectedTab)

            TabView(selection: $selectedTab) {
                LiveControlTab(
                    controller: controller,
                    onOpenAsk: { selectedTab = .ask },
                    onOpenSecondMind: { seg in
                        secondMindSegment = seg
                        selectedTab = .secondMind
                    },
                    onOpenAudio: { tid in
                        controller.highlightedTranscriptId = tid
                        selectedTab = .sessions
                    },
                    onOpenSettings: { showSettingsSheet = true },
                    onOpenCaptureSheet: { showCaptureSheet = true },
                    onOpenJournal: { showJournalSheet = true }
                )
                .tabItem {
                    Label("Live", systemImage: "waveform.circle.fill")
                }
                .tag(SunboTab.live)

                VaultAudioTab(
                    controller: controller,
                    onOpenSettings: { showSettingsSheet = true },
                    onOpenJournal: { showJournalSheet = true }
                )
                .tabItem {
                    Label("Sessions", systemImage: "text.bubble.fill")
                }
                .tag(SunboTab.sessions)

                ActionsTriageTab(controller: controller)
                    .tabItem {
                        Label("Actions", systemImage: "checklist")
                    }
                    .tag(SunboTab.actions)

                AskSunboTab(
                    controller: controller,
                    onOpenTranscript: { tid in
                        controller.highlightedTranscriptId = tid
                        selectedTab = .sessions
                    },
                    onOpenMemoryInVault: { memId in
                        controller.memoryVaultFilter = .active
                        controller.selectedMemoryCategory = nil
                        controller.selectedEntityFilter = nil
                        controller.highlightedMemoryId = memId
                        secondMindSegment = .vault
                        selectedTab = .secondMind
                    },
                    onOpenSettings: { showSettingsSheet = true }
                )
                .tabItem {
                    Label("Ask", systemImage: "sparkles")
                }
                .tag(SunboTab.ask)

                SecondMindHubTab(
                    controller: controller,
                    selectedSegment: $secondMindSegment,
                    onOpenTranscript: { tid in
                        controller.highlightedTranscriptId = tid
                        selectedTab = .sessions
                    },
                    onOpenCaptureSheet: { showCaptureSheet = true },
                    onAskAboutContext: { prompt in
                        selectedTab = .ask
                        if controller.isReady && !controller.isAskingRemote {
                            controller.askQuestion(prompt)
                        } else {
                            controller.prefillAskQuestion = prompt
                        }
                    },
                    onOpenSettings: { showSettingsSheet = true }
                )
                .tabItem {
                    Label("2nd Mind", systemImage: "brain.head.profile")
                }
                .tag(SunboTab.secondMind)
            }
            .tint(SunboPalette.heroCoral)
        }
        .background(SunboPalette.canvas.ignoresSafeArea())
    }
}

private struct RootToastBannerHost: View {
    @Bindable var controller: RemoteSovereignController

    var body: some View {
        Group {
            if let banner = controller.banner {
                HStack(spacing: 12) {
                    Text(banner.message)
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.white)
                        .lineLimit(2)

                    Spacer(minLength: 4)

                    if let undoLabel = banner.undoActionLabel {
                        Button(undoLabel) {
                            controller.performBannerUndo()
                        }
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(SunboPalette.goldStar)
                    }

                    Button {
                        controller.dismissBanner()
                    } label: {
                        Image(systemName: "xmark")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(.white.opacity(0.75))
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .background(SunboPalette.inkPrimary)
                .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                .shadow(color: .black.opacity(0.18), radius: 10, y: 4)
                .padding(.horizontal, 16)
                .padding(.bottom, controller.isPaired ? 64 : 20)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(.spring(response: 0.32, dampingFraction: 0.85), value: controller.banner)
    }
}

private struct CompactTopMicBarHost: View {
    @Bindable var controller: RemoteSovereignController
    @Binding var selectedTab: SunboTab

    private var pendingOutboxTotal: Int {
        max(controller.snapshot.pendingOutboxCount, controller.keyBundle.statelessOutboxQueue?.count ?? 0)
    }

    private var iosRecordingActive: Bool {
        let st = controller.iosRecorder.recordingState
        return st == .recording || st == .paused || st == .starting
    }

    private var androidActive: Bool {
        guard controller.isReady else { return false }
        return controller.liveStatus?.isListening == true || controller.liveStatus?.isStandby == true || controller.isAndroidWaitingForArm
    }

    private var shouldShowTopStatusBar: Bool {
        if selectedTab == .live { return false }
        if !controller.isReady { return true }
        if iosRecordingActive || androidActive { return true }
        return pendingOutboxTotal > 0 || controller.iosRecorder.queuedUploadCount > 0
    }

    var body: some View {
        if shouldShowTopStatusBar {
            let isListening = controller.isReady && controller.liveStatus?.isListening == true
            let isStandby = controller.isReady && controller.liveStatus?.isStandby == true
            let iosActive = iosRecordingActive
            let iosPaused = controller.iosRecorder.recordingState == .paused

            VStack(spacing: 4) {
                if !controller.isReady {
                    HStack(spacing: 8) {
                        Circle()
                            .fill(SunboPalette.amber)
                            .frame(width: 8, height: 8)
                        Text(controller.linkHealth.label)
                            .font(.caption.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        Spacer()
                        Button {
                            AppEnvironment.shared.privacyLockManager.lockNow()
                        } label: {
                            Image(systemName: "lock.fill")
                                .font(.caption)
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                        .buttonStyle(.plain)
                    }
                } else if androidActive {
                    HStack(spacing: 8) {
                        Circle()
                            .fill(isListening ? SunboPalette.emerald : SunboPalette.amber)
                            .frame(width: 8, height: 8)
                        Text(
                            controller.isAndroidWaitingForArm
                                ? "Android Awaiting Tap"
                                : "Vault \((controller.liveStatus?.activeCaptureModeName ?? "AMBIENT") == "MEETING" ? "Meeting" : "Ambient") \(isListening ? "Live" : "Paused")"
                        )
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .lineLimit(1)
                        Spacer()
                        if isListening || isStandby {
                            Button(isListening ? "Pause" : "Resume") {
                                controller.controlCapture(isListening ? .pauseStandby : .resumeStandby)
                            }
                            .font(.caption.weight(.bold))
                            .foregroundStyle(isListening ? SunboPalette.amber : SunboPalette.emerald)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 3)
                            .background(isListening ? SunboPalette.amberSoft : SunboPalette.emeraldSoft)
                            .clipShape(Capsule())
                        }
                        Button {
                            AppEnvironment.shared.privacyLockManager.lockNow()
                        } label: {
                            Image(systemName: "lock.fill")
                                .font(.caption)
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                        .buttonStyle(.plain)
                    }
                }

                if iosActive {
                    HStack(spacing: 8) {
                        Circle()
                            .fill(iosPaused ? SunboPalette.amber : SunboPalette.heroCoral)
                            .frame(width: 8, height: 8)
                        Text("iPhone \(controller.iosRecorder.activeMode?.displayName ?? "Audio") \(iosPaused ? "Paused" : "Recording")")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                            .lineLimit(1)
                        Spacer()
                        Button(iosPaused ? "Resume" : "Pause") {
                            Task {
                                if iosPaused { await controller.resumeIphoneRecording() } else { await controller.pauseIphoneRecording() }
                            }
                        }
                        .font(.caption.weight(.bold))
                        .foregroundStyle(iosPaused ? SunboPalette.emerald : SunboPalette.amber)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 3)
                        .background(iosPaused ? SunboPalette.emeraldSoft : SunboPalette.amberSoft)
                        .clipShape(Capsule())
                    }
                }

                if !androidActive && !iosActive {
                    HStack(spacing: 8) {
                        Circle()
                            .fill(SunboPalette.linkBlue)
                            .frame(width: 8, height: 8)
                        Text(controller.iosRecorder.queuedUploadCount > 0
                             ? "\(controller.iosRecorder.queuedUploadCount) iPhone clip(s) queued for BLE"
                             : "\(pendingOutboxTotal) offline edit(s) queued")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                            .lineLimit(1)
                        Spacer()
                        Button(controller.iosRecorder.queuedUploadCount > 0 ? "Sessions" : "Live") {
                            selectedTab = controller.iosRecorder.queuedUploadCount > 0 ? .sessions : .live
                        }
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.linkBlue)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .background(SunboPalette.surface)
            .overlay(alignment: .bottom) { Divider() }
            .transaction { $0.animation = nil }
        }
    }
}
