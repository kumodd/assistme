import SunboProtocol
import SwiftUI

/// Tab 5: Sovereign Vault Bluetooth Link Management, Telemetry, and Remote AI/Mic/Retention Configuration.
public struct VaultSettingsTab: View {
    @Bindable public var controller: RemoteSovereignController

    @State private var showUnpairConfirmation = false
    @State private var vadDraft: Float = 0.5
    @State private var silenceDraftMs: Double = 1500
    @State private var maxClipDraftSec: Double = 30
    @State private var initializedSliders = false

    private let engineOptions: [(id: String, label: String)] = [
        ("maya_transcribe", "Maya Transcribe"),
        ("whisper_turbo", "Whisper Turbo"),
        ("indic_conformer", "IndicConformer"),
        ("gemma4_native_audio", "Gemma 4 Audio")
    ]

    private let languageOptions: [(id: String, label: String)] = [
        ("AUTO", "Auto Detect"),
        ("HINGLISH", "Hinglish (EN+HI)"),
        ("ENGLISH", "English"),
        ("HINDI", "Hindi")
    ]

    private let scriptOptions: [(id: String, label: String)] = [
        ("CANONICAL", "Canonical"),
        ("ROMAN", "Roman Hinglish"),
        ("DEVANAGARI", "Devanagari"),
        ("BOTH", "Both Scripts")
    ]

    private let audioSourceOptions: [(id: String, label: String)] = [
        ("VOICE_RECOGNITION", "Voice Rec"),
        ("MIC", "Standard Mic"),
        ("UNPROCESSED", "Unprocessed")
    ]

    private let retentionOptions: [(id: String, label: String)] = [
        ("SHRED_60_SECONDS", "60s Shred"),
        ("AFTER_TRANSCRIPTION", "After ASR"),
        ("HOURS_1", "1 Hr"),
        ("HOURS_6", "6 Hrs"),
        ("HOURS_12", "12 Hrs"),
        ("DAYS_1", "1 Day"),
        ("DAYS_3", "3 Days"),
        ("DAYS_5", "5 Days"),
        ("DAYS_7", "7 Days"),
        ("KEEP_FOREVER", "Keep All")
    ]

    public var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    VStack(alignment: .leading, spacing: 4) {
                        StarEyebrowBadge("Primary Companion Settings")
                        Text("Vault & Link")
                            .font(.largeTitle.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                    }

                    pairedVaultCard
                    if let st = controller.liveStatus {
                        privacyKillSwitchCard(st)
                        remoteAiSettingsCard(st)
                        remoteMicVadCard(st)
                        remoteRetentionCard(st)
                    } else {
                        MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle) {
                            Label("Connect to your Sovereign Vault over Bluetooth to inspect and adjust remote AI, Silero VAD, and audio retention settings.", systemImage: "slider.horizontal.3")
                                .font(.footnote)
                                .foregroundStyle(SunboPalette.inkSecondary)
                        }
                    }

                    iphoneCompanionInfoCard
                }
                .padding(.horizontal, 16)
                .padding(.top, 10)
                .padding(.bottom, 32)
            }
            .background(SunboPalette.canvas.ignoresSafeArea())
            .navigationBarTitleDisplayMode(.inline)
            .onAppear { syncSlidersFromLiveStatus() }
            .onChange(of: controller.liveStatus?.vadThreshold) { _, _ in syncSlidersFromLiveStatus() }
            .alert("Unpair Sovereign Vault?", isPresented: $showUnpairConfirmation) {
                Button("Unpair & Clear iPhone Mirror", role: .destructive) {
                    controller.unpairVault()
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("This removes the Bluetooth pairing key from this iPhone's Keychain and wipes the local mirror cache. Your data on the Android Sovereign Vault remains untouched.")
            }
        }
    }

    private var pairedVaultCard: some View {
        MindSurfaceCard {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(controller.keyBundle.pairedServerName ?? "Sovereign Vault")
                        .font(.headline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text("Firmware \(controller.keyBundle.firmwareVersion ?? "1.1") • Rev r\(controller.syncStatus.lastSyncedRevision)")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
                Spacer()
                BleStateBadge(state: controller.bleState)
            }

            if let st = controller.liveStatus {
                HStack(spacing: 10) {
                    StatusPill("\(st.batteryPct)%\(st.isCharging ? " Charging" : "")", fg: SunboPalette.emerald, bg: SunboPalette.emeraldSoft, systemImage: "battery.75")
                    StatusPill(SunboFormatters.formatStorageBytes(st.freeStorageBytes) + " free", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft, systemImage: "internaldrive")
                }

                HStack(spacing: 8) {
                    Image(systemName: st.localAiReady ? "checkmark.circle.fill" : "exclamationmark.circle.fill")
                        .foregroundStyle(st.localAiReady ? SunboPalette.emerald : SunboPalette.amber)
                    Text("Local AI Runtime: \(st.localAiStatusLabel)\(st.activeLlmModelName.map { " (\($0))" } ?? "")")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(SunboPalette.inkSecondary)
                }
            }

            if let rtt = controller.lastPingRttMs {
                Text("Last BLE Ping RTT: \(rtt) ms • Transport: \(controller.syncStatus.lastTransportLabel ?? "BLE")")
                    .font(.caption2)
                    .foregroundStyle(SunboPalette.inkMuted)
            }

            if let syncErr = controller.syncStatus.lastSyncError {
                Text(syncErr)
                    .font(.caption)
                    .foregroundStyle(SunboPalette.heroCoral)
            }

            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                if controller.isReady {
                    SoftPillButton("Disconnect", systemImage: "bolt.slash", fullWidth: true) {
                        controller.disconnect()
                    }
                } else {
                    SoftPillButton("Connect", systemImage: "dot.radiowaves.left.and.right", fg: .white, bg: SunboPalette.linkBlue, border: nil, fullWidth: true) {
                        controller.connectNow()
                    }
                }

                SoftPillButton("Sync Now", systemImage: "arrow.clockwise", fullWidth: true, disabled: !controller.isReady) {
                    Task {
                        await controller.flushOutboxQueue()
                        await controller.syncDeltaNow(forceFull: false)
                        await controller.refreshLiveStatus()
                    }
                }

                SoftPillButton("Full Resync", systemImage: "arrow.triangle.2.circlepath", fullWidth: true, disabled: !controller.isReady) {
                    Task { await controller.syncDeltaNow(forceFull: true) }
                }

                SoftPillButton("Ping Vault", systemImage: "waveform.path.ecg", fullWidth: true, disabled: !controller.isReady) {
                    controller.pingVault()
                }
            }

            HStack(spacing: 8) {
                SoftPillButton("Refresh Local AI", systemImage: "sparkles", fullWidth: true, disabled: !controller.isReady) {
                    controller.triggerPipeline(.refreshLocalAi)
                }
                SoftPillButton("Unpair Vault", systemImage: "trash", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft, border: SunboPalette.heroCoral.opacity(0.25), fullWidth: true) {
                    showUnpairConfirmation = true
                }
            }
        }
    }

    private func privacyKillSwitchCard(_ st: SovereignLiveStatusPayload) -> some View {
        MindSurfaceCard(
            background: st.privacyKillSwitch ? SunboPalette.heroCoralSoft : SunboPalette.surface,
            borderColor: st.privacyKillSwitch ? SunboPalette.heroCoral : SunboPalette.border
        ) {
            Toggle(isOn: Binding(
                get: { st.privacyKillSwitch },
                set: { newVal in
                    controller.updateRemoteConfig(SovereignConfigUpdatePayload(privacyKillSwitch: newVal))
                }
            )) {
                VStack(alignment: .leading, spacing: 3) {
                    Label("Vault Privacy Kill-Switch", systemImage: "mic.slash.fill")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(st.privacyKillSwitch ? SunboPalette.heroCoral : SunboPalette.inkPrimary)
                    Text("Immediately halts and blocks microphone recording on your Android Sovereign Vault.")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkSecondary)
                }
            }
            .tint(SunboPalette.heroCoral)
        }
    }

    private func remoteAiSettingsCard(_ st: SovereignLiveStatusPayload) -> some View {
        MindSurfaceCard {
            GallerySectionLabel("Remote AI & Transcription", subtitle: "Applied live on Sovereign Vault")

            settingChipGroup(title: "Local ASR Engine", options: engineOptions, selectedId: st.asrBackendId) { chosen in
                controller.updateRemoteConfig(SovereignConfigUpdatePayload(asrBackendId: chosen))
            }

            settingChipGroup(title: "Language Mode", options: languageOptions, selectedId: st.asrLanguageName) { chosen in
                controller.updateRemoteConfig(SovereignConfigUpdatePayload(asrLanguageName: chosen))
            }

            settingChipGroup(title: "Hinglish Script", options: scriptOptions, selectedId: st.asrScriptName) { chosen in
                controller.updateRemoteConfig(SovereignConfigUpdatePayload(asrScriptName: chosen))
            }

            Divider()

            Toggle("Live Streaming Captions", isOn: Binding(
                get: { st.useStreamingAsr },
                set: { controller.updateRemoteConfig(SovereignConfigUpdatePayload(useStreamingAsr: $0)) }
            ))
            .font(.subheadline.weight(.medium))

            Toggle("Auto-Transcribe New Clips", isOn: Binding(
                get: { st.autoTranscribe },
                set: { controller.updateRemoteConfig(SovereignConfigUpdatePayload(autoTranscribe: $0)) }
            ))
            .font(.subheadline.weight(.medium))

            Toggle("Auto-Extract 2nd Mind Memories", isOn: Binding(
                get: { st.autoExtractMemory },
                set: { controller.updateRemoteConfig(SovereignConfigUpdatePayload(autoExtractMemory: $0)) }
            ))
            .font(.subheadline.weight(.medium))
        }
    }

    private func remoteMicVadCard(_ st: SovereignLiveStatusPayload) -> some View {
        MindSurfaceCard {
            GallerySectionLabel("Remote Mic & Silero VAD", subtitle: st.vadBackendLabel)

            settingChipGroup(title: "Android Audio Source", options: audioSourceOptions, selectedId: st.audioSourceName) { chosen in
                controller.updateRemoteConfig(SovereignConfigUpdatePayload(audioSourceName: chosen))
            }

            Divider()

            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text("VAD Sensitivity Threshold")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.inkSecondary)
                    Spacer()
                    Text(String(format: "%.2f", vadDraft))
                        .font(.caption.monospacedDigit().weight(.bold))
                }
                Slider(value: $vadDraft, in: 0.15...0.85, step: 0.05) { editing in
                    if !editing {
                        controller.updateRemoteConfig(SovereignConfigUpdatePayload(vadThreshold: vadDraft))
                    }
                }
            }

            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text("Silence Split Timeout")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.inkSecondary)
                    Spacer()
                    Text("\(Int(silenceDraftMs)) ms")
                        .font(.caption.monospacedDigit().weight(.bold))
                }
                Slider(value: $silenceDraftMs, in: 800...5000, step: 100) { editing in
                    if !editing {
                        controller.updateRemoteConfig(SovereignConfigUpdatePayload(silenceTimeoutMs: Int(silenceDraftMs)))
                    }
                }
            }

            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text("Max Clip Length")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.inkSecondary)
                    Spacer()
                    Text("\(Int(maxClipDraftSec))s")
                        .font(.caption.monospacedDigit().weight(.bold))
                }
                Slider(value: $maxClipDraftSec, in: 10...60, step: 5) { editing in
                    if !editing {
                        controller.updateRemoteConfig(SovereignConfigUpdatePayload(maxSegmentDurationMs: Int(maxClipDraftSec) * 1000))
                    }
                }
            }
        }
    }

    private func remoteRetentionCard(_ st: SovereignLiveStatusPayload) -> some View {
        MindSurfaceCard {
            GallerySectionLabel("Vault Audio Cleanup Policy", subtitle: "\(st.activeAudioChunkCount) WAV files • \(SunboFormatters.formatStorageBytes(st.activeAudioBytes))")

            LazyVGrid(columns: [GridItem(.adaptive(minimum: 88), spacing: 8)], alignment: .leading, spacing: 8) {
                ForEach(retentionOptions, id: \.id) { opt in
                    let active = st.audioRetentionPolicyName == opt.id
                    Button {
                        controller.updateRemoteConfig(SovereignConfigUpdatePayload(audioRetentionPolicyName: opt.id))
                    } label: {
                        Text(opt.label)
                            .font(.caption.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                            .foregroundStyle(active ? .white : SunboPalette.inkSecondary)
                            .background(active ? SunboPalette.heroCoral : SunboPalette.tonalPill)
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }

            HStack(spacing: 8) {
                SoftPillButton("Purge Expired on Vault", systemImage: "sparkles.rectangle.stack", fullWidth: true, disabled: !controller.isReady) {
                    controller.triggerPipeline(.purgeExpiredAudio)
                }
                SoftPillButton("Clear iPhone Cache", systemImage: "trash.slash", fullWidth: true) {
                    controller.audioPlayer.clearCache()
                }
            }
        }
    }

    private var iphoneCompanionInfoCard: some View {
        MindSurfaceCard(background: SunboPalette.surface, borderColor: SunboPalette.border) {
            GallerySectionLabel("iPhone Stateless Storage", subtitle: "Zero iCloud Backups • Zero Disk Audio")
            Toggle(isOn: Binding(
                get: { controller.keyBundle.isStatelessMode },
                set: { controller.setStatelessMode($0) }
            )) {
                VStack(alignment: .leading, spacing: 3) {
                    Text("Stateless RAM-Only Mode")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text("Keeps transcripts, memories, and streamed audio strictly in RAM — zero user files written to iPhone flash. Only the hardware Keychain BLE key (ThisDeviceOnly) is stored.")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkSecondary)
                }
            }
            .tint(SunboPalette.emerald)

            Divider()

            Text("Bundle ID: com.personalai.sunbo • Zero IP networking (`URLSession` absent) • AES-256-GCM + HMAC-SHA256 BLE tunnel • Keychain `AfterFirstUnlockThisDeviceOnly` (never synced to iCloud).")
                .font(.caption2)
                .foregroundStyle(SunboPalette.inkMuted)
        }
    }

    private func settingChipGroup(
        title: String,
        options: [(id: String, label: String)],
        selectedId: String,
        onSelect: @escaping (String) -> Void
    ) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title)
                .font(.caption.weight(.bold))
                .foregroundStyle(SunboPalette.inkSecondary)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(options, id: \.id) { opt in
                        let active = selectedId.caseInsensitiveCompare(opt.id) == .orderedSame
                        Button {
                            onSelect(opt.id)
                        } label: {
                            Text(opt.label)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(active ? .white : SunboPalette.inkSecondary)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 7)
                                .background(active ? SunboPalette.linkBlue : SunboPalette.tonalPill)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    private func syncSlidersFromLiveStatus() {
        guard let st = controller.liveStatus else { return }
        if !initializedSliders || abs(vadDraft - st.vadThreshold) > 0.01 {
            vadDraft = min(0.85, max(0.15, st.vadThreshold))
        }
        silenceDraftMs = min(5000, max(800, Double(st.silenceTimeoutMs)))
        maxClipDraftSec = min(60, max(10, Double(st.maxSegmentDurationMs) / 1000.0))
        initializedSliders = true
    }
}
