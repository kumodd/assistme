import SunboProtocol
import SwiftUI

public enum SunboTab: Hashable {
    case live
    case ask
    case secondMind
    case audio
    case settings
}

/// Top-level iOS Sunbo Primary Companion shell:
/// - Unpaired → `SovereignPairingScreen` (strictly Sovereign Vault role 0x02)
/// - Paired → Persistent live remote-mic bar + 5-tab workspace (`Live`, `Ask`, `2nd Mind`, `Audio`, `Settings`)
///   + floating Undo/Notice snackbar + Quick Capture Thought modal.
public struct RootShellView: View {
    @Bindable public var controller: RemoteSovereignController

    @State private var selectedTab: SunboTab = .live
    @State private var secondMindSegment: SecondMindSegment = .vault
    @State private var showCaptureSheet = false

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
                        selectedTab = .audio
                    },
                    onOpenSettings: { selectedTab = .settings },
                    onOpenCaptureSheet: { showCaptureSheet = true }
                )
                .tabItem {
                    Label("Live", systemImage: "waveform.circle.fill")
                }
                .tag(SunboTab.live)

                AskSunboTab(
                    controller: controller,
                    onOpenTranscript: { tid in
                        controller.highlightedTranscriptId = tid
                        selectedTab = .audio
                    },
                    onOpenMemoryInVault: { memId in
                        controller.memoryVaultFilter = .active
                        controller.selectedMemoryCategory = nil
                        controller.selectedEntityFilter = nil
                        controller.highlightedMemoryId = memId
                        secondMindSegment = .vault
                        selectedTab = .secondMind
                    }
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
                        selectedTab = .audio
                    },
                    onOpenCaptureSheet: { showCaptureSheet = true },
                    onAskAboutContext: { prompt in
                        selectedTab = .ask
                        if controller.isReady && !controller.isAskingRemote {
                            controller.askQuestion(prompt)
                        } else {
                            controller.prefillAskQuestion = prompt
                        }
                    }
                )
                .tabItem {
                    Label("2nd Mind", systemImage: "brain.head.profile")
                }
                .tag(SunboTab.secondMind)

                VaultAudioTab(controller: controller)
                    .tabItem {
                        Label("Audio", systemImage: "text.bubble")
                    }
                    .tag(SunboTab.audio)

                VaultSettingsTab(controller: controller)
                    .tabItem {
                        Label("Settings", systemImage: "gearshape.fill")
                    }
                    .tag(SunboTab.settings)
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

    private var shouldShowTopStatusBar: Bool {
        if selectedTab == .live { return false }
        if iosRecordingActive { return true }
        if controller.liveStatus?.isListening == true || controller.liveStatus?.isStandby == true || controller.isAndroidWaitingForArm {
            return true
        }
        return pendingOutboxTotal > 0 || controller.iosRecorder.queuedUploadCount > 0
    }

    var body: some View {
        if shouldShowTopStatusBar {
            let isListening = controller.liveStatus?.isListening == true
            let isStandby = controller.liveStatus?.isStandby == true
            let iosActive = iosRecordingActive
            let iosPaused = controller.iosRecorder.recordingState == .paused

            HStack(spacing: 10) {
                Circle()
                    .fill(
                        iosActive
                            ? (iosPaused ? SunboPalette.amber : SunboPalette.heroCoral)
                            : (isListening ? SunboPalette.emerald : (isStandby || controller.isAndroidWaitingForArm ? SunboPalette.amber : SunboPalette.linkBlue))
                    )
                    .frame(width: 8, height: 8)

                Text(
                    iosActive
                        ? "iPhone \(controller.iosRecorder.activeMode?.displayName ?? "Audio") \(iosPaused ? "Paused" : "Recording")"
                        : (controller.isAndroidWaitingForArm
                            ? "Android Awaiting Tap to Start"
                            : (isListening
                                ? "Android \((controller.liveStatus?.activeCaptureModeName ?? "AMBIENT") == "MEETING" ? "Meeting" : "Ambient") Listening"
                                : (isStandby
                                    ? "Android Mic Paused"
                                    : (controller.iosRecorder.queuedUploadCount > 0
                                        ? "\(controller.iosRecorder.queuedUploadCount) iPhone clip(s) queued"
                                        : "\(pendingOutboxTotal) offline edit(s) queued"))))
                )
                .font(.caption.weight(.bold))
                .foregroundStyle(SunboPalette.inkPrimary)
                .lineLimit(1)

                Spacer()

                if iosActive {
                    Button(iosPaused ? "Resume" : "Pause") {
                        Task {
                            if iosPaused {
                                await controller.resumeIphoneRecording()
                            } else {
                                await controller.pauseIphoneRecording()
                            }
                        }
                    }
                    .font(.caption.weight(.bold))
                    .foregroundStyle(iosPaused ? SunboPalette.emerald : SunboPalette.amber)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 4)
                    .background(iosPaused ? SunboPalette.emeraldSoft : SunboPalette.amberSoft)
                    .clipShape(Capsule())
                } else if controller.isReady && (isListening || isStandby) {
                    Button(isListening ? "Pause" : "Resume") {
                        controller.controlCapture(isListening ? .pauseStandby : .resumeStandby)
                    }
                    .font(.caption.weight(.bold))
                    .foregroundStyle(isListening ? SunboPalette.amber : SunboPalette.emerald)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 4)
                    .background(isListening ? SunboPalette.amberSoft : SunboPalette.emeraldSoft)
                    .clipShape(Capsule())
                } else {
                    Button("Live") { selectedTab = .live }
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.linkBlue)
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
