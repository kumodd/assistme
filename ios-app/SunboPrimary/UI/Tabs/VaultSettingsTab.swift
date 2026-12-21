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
    @State private var customPromptDraft: String = ""
    @State private var initializedPromptDraft = false
    @State private var editingToolPreset: SunboCustomToolPrompt?
    @State private var showAddToolPreset = false

    private let toolPolicyOptions: [(id: String, label: String, hint: String)] = [
        ("AUTO_ALL", "Auto Tools", "Read + create reminders, notes & speaker renames"),
        ("READ_ONLY", "Lookup Only", "Search Vault, calendar & tasks without edits"),
        ("NO_TOOLS", "Chat Only", "Grounded transcript/memory answers only")
    ]

    private let instructionPresets: [(label: String, text: String)] = [
        ("Executive Bullets", "Always lead with a 1-sentence answer followed by crisp bullet points with owners, dates, and exact numbers."),
        ("Hinglish Friendly", "Reply concisely in natural Hinglish when my note or question is in Hindi/Hinglish; highlight action items first."),
        ("Decisions & Risks", "Always separate Confirmed Decisions, Tentative Ideas, and Open Risks explicitly. Surface dates clearly."),
        ("Brief + Actions", "Keep responses under 140 words and end with concrete next steps.")
    ]

    private let engineOptions: [(id: String, label: String)] = [
        ("maya_transcribe", "Maya Transcribe"),
        ("whisper_turbo", "Whisper Turbo"),
        ("whisper_small", "Whisper Small"),
        ("whisper_base", "Whisper Base"),
        ("whisper_tiny", "Whisper Tiny"),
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
                        #if os(macOS)
                        StarEyebrowBadge("Mac Companion Settings")
                        #else
                        StarEyebrowBadge("Primary Companion Settings")
                        #endif
                        Text("Vault & Link")
                            .sunboHeadlineMedium()
                            .foregroundStyle(SunboPalette.inkPrimary)
                    }

                    pairedVaultCard
                    #if os(iOS)
                    notificationsPermissionCard
                    #endif
                    aiPromptAndToolsStudioCard
                    if let st = controller.liveStatus {
                        privacyKillSwitchCard(st)
                        vaultModelsControlCard(st)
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
            .sunboInlineNavigationBar()
            .onAppear {
                syncSlidersFromLiveStatus()
                #if os(iOS)
                controller.refreshNotificationPermissionStatus(resyncRemindersIfAuthorized: false)
                #endif
                if !initializedPromptDraft {
                    customPromptDraft = controller.keyBundle.effectiveCustomPromptInstructions
                    initializedPromptDraft = true
                }
            }
            .onChange(of: controller.liveStatus?.vadThreshold) { _, _ in syncSlidersFromLiveStatus() }
            .sheet(isPresented: $showAddToolPreset) {
                CustomToolPromptEditorSheet(
                    existing: nil,
                    onSave: { preset in
                        controller.upsertCustomToolPrompt(preset)
                        controller.showNotice("Saved custom tool prompt \"\(preset.title)\".")
                    }
                )
            }
            .sheet(item: $editingToolPreset) { preset in
                CustomToolPromptEditorSheet(
                    existing: preset,
                    onSave: { updated in
                        controller.upsertCustomToolPrompt(updated)
                        controller.showNotice("Updated \"\(updated.title)\".")
                    },
                    onDelete: {
                        controller.deleteCustomToolPrompt(id: preset.id)
                        controller.showNotice("Removed \"\(preset.title)\".")
                    }
                )
            }
            .alert("Unpair Sovereign Vault?", isPresented: $showUnpairConfirmation) {
                Button("Unpair & Clear Local Mirror", role: .destructive) {
                    controller.unpairVault()
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                #if os(macOS)
                Text("This removes the Bluetooth pairing key from this Mac's Keychain and wipes the local mirror cache. Your data on the Android Sovereign Vault remains untouched.")
                #else
                Text("This removes the Bluetooth pairing key from this iPhone's Keychain and wipes the local mirror cache. Your data on the Android Sovereign Vault remains untouched.")
                #endif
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

    #if os(iOS)
    private var notificationsPermissionCard: some View {
        let guidance = controller.notificationPermissionGuidance
        let badgeFg: Color
        let badgeBg: Color
        switch guidance.state {
        case .authorized:
            badgeFg = guidance.bannersDisabled ? SunboPalette.amber : SunboPalette.emerald
            badgeBg = guidance.bannersDisabled ? SunboPalette.amberSoft : SunboPalette.emeraldSoft
        case .provisional, .ephemeral:
            badgeFg = SunboPalette.amber
            badgeBg = SunboPalette.amberSoft
        case .denied:
            badgeFg = SunboPalette.coralAlert
            badgeBg = SunboPalette.heroCoralSoft
        case .notDetermined, .unavailable:
            badgeFg = SunboPalette.amber
            badgeBg = SunboPalette.amberSoft
        }

        return MindSurfaceCard {
            HStack(alignment: .top) {
                GallerySectionLabel(
                    "Notifications & Reminders",
                    subtitle: "On-device meeting task & commitment alerts"
                )
                Spacer()
                StatusPill(guidance.badgeLabel, fg: badgeFg, bg: badgeBg, dot: true)
            }

            Text(guidance.detailMessage)
                .font(SunboTypography.bodySmall)
                .foregroundStyle(guidance.canDeliverSystemAlerts ? SunboPalette.inkSecondary : SunboPalette.inkPrimary)
                .lineSpacing(2)

            if guidance.canDeliverSystemAlerts {
                Text("\(controller.scheduledLocalReminderCount) upcoming reminder(s) scheduled on this iPhone.")
                    .font(SunboTypography.labelSmall)
                    .foregroundStyle(SunboPalette.inkMuted)
            }

            HStack(spacing: 8) {
                if let actionLabel = guidance.primaryActionLabel, guidance.primaryAction != .none {
                    SoftPillButton(
                        actionLabel,
                        systemImage: guidance.primaryAction == .requestSystemPrompt ? "bell.badge.fill" : "gear",
                        fg: .white,
                        bg: guidance.state == .denied ? SunboPalette.coralAlert : SunboPalette.heroCoral,
                        border: nil,
                        fullWidth: true
                    ) {
                        controller.requestOrOpenNotificationSettings()
                    }
                }
                SoftPillButton("Test Alert", systemImage: "bell.and.waves.left.and.right") {
                    controller.sendTestLocalNotification()
                }
            }
        }
    }
    #endif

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

            Divider()

            Toggle(isOn: Binding(
                get: { st.vaultTabEnabled },
                set: { newVal in
                    controller.setAndroidVaultTabEnabled(newVal)
                }
            )) {
                VStack(alignment: .leading, spacing: 3) {
                    Label("Android Vault Tab Access", systemImage: st.vaultTabEnabled ? "lock.open.fill" : "lock.fill")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(st.vaultTabEnabled ? SunboPalette.inkPrimary : SunboPalette.heroCoral)
                    Text(
                        st.vaultTabEnabled
                            ? "Enabled — transcripts & sessions can be read on the Android Vault screen."
                            : "Disabled (Private) — Vault tab is locked on Android so nobody holding it can read anything."
                    )
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkSecondary)
                }
            }
            .tint(SunboPalette.emerald)
        }
    }

    private func vaultModelsControlCard(_ st: SovereignLiveStatusPayload) -> some View {
        let m = controller.modelsState
        let loadedCount = m?.models.filter(\.isLoaded).count ?? 0
        let installedCount = m?.models.filter(\.isPresent).count ?? 0
        let totalCount = m?.models.count ?? 0
        let activeDownloads = m?.activeDownloadCount ?? 0

        return MindSurfaceCard {
            HStack {
                GallerySectionLabel("Vault AI Models & Memory", subtitle: m?.activeProfileLabel ?? st.localAiStatusLabel)
                Spacer()
                if activeDownloads > 0 {
                    StatusPill("\(activeDownloads) Downloading", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft, systemImage: "arrow.down.circle.fill")
                } else if let m {
                    StatusPill("\(m.totalPssMb)/\(m.hardPssLimitMb) MB", fg: m.totalPssMb <= m.hardPssLimitMb ? SunboPalette.emerald : SunboPalette.heroCoral, bg: m.totalPssMb <= m.hardPssLimitMb ? SunboPalette.emeraldSoft : SunboPalette.heroCoralSoft)
                }
            }

            if let m {
                Text("Loaded in RAM: \(loadedCount) • Installed: \(installedCount)/\(totalCount) • Free Flash: \(SunboFormatters.formatStorageBytes(m.freeStorageBytes))")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkSecondary)
            } else {
                Text("Load, unload, download over HTTPS once, or delete AI models directly on your Android Sovereign Vault.")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkSecondary)
            }

            Divider()

            Toggle(isOn: Binding(
                get: { controller.autoLoadAllModelsOnVault },
                set: { controller.setVaultAutoLoadAllModels($0) }
            )) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Auto-Load All Models (Vault)")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text("Automatically loads all installed Vault models and reloads them if somehow unloaded.")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkSecondary)
                }
            }
            .tint(SunboPalette.emerald)
            .disabled(!controller.isReady)

            Toggle(isOn: $controller.autoLoadDownloadedModel) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Auto-Load Downloaded Model")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text("Automatically load a present Vault model into RAM when Ask Sunbo needs it, with live loading progress.")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkSecondary)
                }
            }
            .tint(SunboPalette.linkBlue)

            SoftPillButton(
                controller.isLoadingAllModels ? (controller.loadingAllProgressLabel ?? "Loading All Models…") : "Load All Models",
                systemImage: "play.fill",
                fg: .white,
                bg: (controller.modelStation?.allCoreLoaded == true) ? SunboPalette.emerald : SunboPalette.heroCoral,
                border: nil,
                fullWidth: true,
                disabled: !controller.isReady || controller.isLoadingAllModels || (controller.modelStation?.allCoreLoaded == true)
            ) {
                controller.loadAllDownloadedModelsTextFirst()
            }

            VStack(alignment: .leading, spacing: 6) {
                Text("Reasoning / Thinking Mode")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(SunboPalette.inkSecondary)
                HStack(spacing: 6) {
                    ForEach(ThinkingModePreference.allCases) { mode in
                        let selected = controller.thinkingModePreference == mode
                        Button {
                            controller.thinkingModePreference = mode
                        } label: {
                            Text(mode.shortLabel)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(selected ? .white : SunboPalette.inkSecondary)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 7)
                                .background(selected ? SunboPalette.amber : SunboPalette.tonalPill)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                Text("Applied only to models that support thinking (e.g., Qwen3 1.7B, Gemma 4). Internal chain-of-thought is never exposed.")
                    .font(.caption2)
                    .foregroundStyle(SunboPalette.inkMuted)
            }

            HStack(spacing: 8) {
                NavigationLink {
                    VaultModelManagerView(controller: controller)
                } label: {
                    Label("Manage Vault Models", systemImage: "cpu.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                        .background(SunboPalette.linkBlue)
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)

                SoftPillButton("Release RAM", systemImage: "memorychip", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft, border: SunboPalette.heroCoral.opacity(0.25), fullWidth: true, disabled: !controller.isReady) {
                    controller.unloadAllTransientRemoteModels()
                }
            }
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
                #if os(macOS)
                SoftPillButton("Clear Mac Cache", systemImage: "trash.slash", fullWidth: true) {
                    controller.audioPlayer.clearCache()
                }
                #else
                SoftPillButton("Clear iPhone Cache", systemImage: "trash.slash", fullWidth: true) {
                    controller.audioPlayer.clearCache()
                }
                #endif
            }
        }
    }

    private var iphoneCompanionInfoCard: some View {
        MindSurfaceCard(background: SunboPalette.surface, borderColor: SunboPalette.border) {
            GallerySectionLabel("Companion Security & Storage", subtitle: "Zero iCloud Backups · Hardware Keychain")

            SunboThemePickerView(controller: controller)

            Divider()

            Toggle(isOn: Binding(
                get: { AppEnvironment.shared.privacyLockManager.lockFeatureFlagEnabled },
                set: { AppEnvironment.shared.privacyLockManager.setLockFeatureFlag($0) }
            )) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("App Lock Feature Flag")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text(AppEnvironment.shared.privacyLockManager.lockFeatureFlagEnabled
                         ? "Enabled: Face ID & passcode lock rules are enforced."
                         : "Disabled by default for fast access — toggle on anytime without rebuilding.")
                        .font(.caption)
                        .foregroundStyle(AppEnvironment.shared.privacyLockManager.lockFeatureFlagEnabled ? SunboPalette.emerald : SunboPalette.amber)
                }
            }
            .tint(SunboPalette.emerald)

            Divider()

            Toggle(isOn: Binding(
                get: { controller.keyBundle.isFaceIdLockEnabled },
                set: { controller.updatePrivacyPreferences(faceIdLock: $0) }
            )) {
                VStack(alignment: .leading, spacing: 2) {
                    #if os(macOS)
                    Text("Touch ID & Password Lock")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text("Locks cached notes automatically using Touch ID or login password.")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkSecondary)
                    #else
                    Text("Face ID & Passcode Lock")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text("Blurs screen in App Switcher and locks notes automatically.")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkSecondary)
                    #endif
                }
            }
            .tint(SunboPalette.emerald)
            .disabled(!AppEnvironment.shared.privacyLockManager.lockFeatureFlagEnabled)

            if AppEnvironment.shared.privacyLockManager.lockFeatureFlagEnabled && controller.keyBundle.isFaceIdLockEnabled {
                HStack(spacing: 6) {
                    Text("Auto-Lock:")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.inkSecondary)
                    ForEach([(0, "Immediate"), (60, "1 min"), (300, "5 min")], id: \.0) { sec, label in
                        let selected = controller.keyBundle.effectiveAutoLockTimeoutSeconds == sec
                        Button(label) {
                            controller.updatePrivacyPreferences(autoLockSeconds: sec)
                        }
                        .font(.caption2.weight(.semibold))
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(selected ? SunboPalette.linkBlue : SunboPalette.tonalPill, in: Capsule())
                        .foregroundStyle(selected ? Color.white : SunboPalette.inkPrimary)
                        .buttonStyle(.plain)
                    }
                }
            }

            Divider()

            Toggle(isOn: Binding(
                get: { controller.keyBundle.isStatelessMode },
                set: { controller.setStatelessMode($0) }
            )) {
                VStack(alignment: .leading, spacing: 3) {
                    Text("RAM-Only Burn Mode (Ephemeral)")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text("Off (Default): Encrypted SQLite cache (`FileProtectionComplete`, `isExcludedFromBackup = true`) keeps notes offline. On: RAM-only `:memory:` with instant shred.")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkSecondary)
                }
            }
            .tint(SunboPalette.amber)

            HStack {
                StatusPill("iCloud Sync: Disabled", fg: SunboPalette.emerald, bg: SunboPalette.emeraldSoft, systemImage: "icloud.slash.fill")
                Spacer()
                SoftPillButton(
                    "Panic Quick-Wipe",
                    systemImage: "flame.fill",
                    fg: SunboPalette.heroCoral,
                    bg: SunboPalette.heroCoralSoft,
                    border: SunboPalette.heroCoral.opacity(0.3)
                ) {
                    controller.triggerPanicWipe(includeVaultUnpair: false)
                }
            }

            Divider()

            #if os(macOS)
            Text("Bundle ID: com.personalai.sunbo.mac • Zero IP networking (`URLSession` absent) • AES-256-GCM + HMAC-SHA256 BLE tunnel • Keychain `AfterFirstUnlockThisDeviceOnly` (never synced to iCloud).")
                .font(SunboTypography.labelSmall)
                .foregroundStyle(SunboPalette.inkMuted)
            #else
            Text("Bundle ID: com.personalai.sunbo • Zero IP networking (`URLSession` absent) • AES-256-GCM + HMAC-SHA256 BLE tunnel • Keychain `AfterFirstUnlockThisDeviceOnly` (never synced to iCloud).")
                .font(SunboTypography.labelSmall)
                .foregroundStyle(SunboPalette.inkMuted)
            #endif
        }
    }

    private var aiPromptAndToolsStudioCard: some View {
        let activeMode = controller.keyBundle.effectiveAskToolPolicyMode
        let presets = controller.keyBundle.effectiveCustomToolPrompts

        return MindSurfaceCard {
            HStack {
                GallerySectionLabel(
                    "AI Prompts & Built-in Tools",
                    subtitle: "Customizes Ask Sunbo tone, tool permissions & quick shortcuts"
                )
                Spacer()
                StatusPill(
                    toolPolicyOptions.first(where: { $0.id == activeMode })?.label ?? "Auto Tools",
                    fg: SunboPalette.linkBlue,
                    bg: SunboPalette.linkBlueSoft,
                    systemImage: "wrench.and.screwdriver"
                )
            }

            VStack(alignment: .leading, spacing: 6) {
                Text("Built-in Vault Tool Permissions")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(SunboPalette.inkSecondary)
                HStack(spacing: 8) {
                    ForEach(toolPolicyOptions, id: \.id) { opt in
                        let selected = activeMode.caseInsensitiveCompare(opt.id) == .orderedSame
                        Button {
                            controller.updateAiCustomization(toolPolicyMode: opt.id)
                        } label: {
                            Text(opt.label)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(selected ? .white : SunboPalette.inkSecondary)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 8)
                                .background(selected ? SunboPalette.linkBlue : SunboPalette.tonalPill)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                if let activeHint = toolPolicyOptions.first(where: { $0.id == activeMode })?.hint {
                    Text(activeHint)
                        .font(.caption2)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            }

            Divider()

            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text("Custom Chief-of-Staff Instructions")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.inkSecondary)
                    Spacer()
                    if !customPromptDraft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Button("Clear") {
                            customPromptDraft = ""
                            controller.updateAiCustomization(customInstructions: "")
                            controller.showNotice("Cleared custom instructions.")
                        }
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(SunboPalette.heroCoral)
                    }
                }

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(instructionPresets, id: \.label) { preset in
                            Button(preset.label) {
                                customPromptDraft = preset.text
                                controller.updateAiCustomization(customInstructions: preset.text)
                                controller.showNotice("Applied \"\(preset.label)\" instructions.")
                            }
                            .font(.caption2.weight(.semibold))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(SunboPalette.tonalPill, in: Capsule())
                            .foregroundStyle(SunboPalette.inkSecondary)
                            .buttonStyle(.plain)
                        }
                    }
                }

                TextEditor(text: $customPromptDraft)
                    .font(.caption)
                    .frame(minHeight: 74, maxHeight: 110)
                    .padding(8)
                    .scrollContentBackground(.hidden)
                    .background(SunboPalette.canvas, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(SunboPalette.border, lineWidth: 1)
                    )
                    .overlay(alignment: .topLeading) {
                        if customPromptDraft.isEmpty {
                            Text("e.g. Lead with a 1-sentence answer, use crisp bullets, show INR amounts & owners first…")
                                .font(.caption)
                                .foregroundStyle(SunboPalette.inkMuted)
                                .padding(.horizontal, 13)
                                .padding(.vertical, 15)
                                .allowsHitTesting(false)
                        }
                    }

                Button {
                    controller.updateAiCustomization(customInstructions: customPromptDraft)
                    controller.showNotice("Saved custom AI instructions to local Keychain.")
                } label: {
                    Label("Save Custom Instructions", systemImage: "checkmark.circle.fill")
                        .font(SunboTypography.labelMedium.weight(.semibold))
                        .foregroundStyle(SunboPalette.onInkPrimary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .background(SunboPalette.inkPrimary, in: Capsule())
                }
                .buttonStyle(.plain)
            }

            Divider()

            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text("Customised Tool Prompts (\(presets.count))")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.inkSecondary)
                    Spacer()
                    Button("Reset") {
                        controller.resetCustomToolPrompts()
                        controller.showNotice("Restored default tool prompts.")
                    }
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(SunboPalette.inkMuted)

                    Button {
                        showAddToolPreset = true
                    } label: {
                        Label("New Prompt", systemImage: "plus.circle.fill")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(SunboPalette.linkBlue)
                    }
                    .buttonStyle(.plain)
                }

                ForEach(presets) { preset in
                    Button {
                        editingToolPreset = preset
                    } label: {
                        HStack(spacing: 10) {
                            Image(systemName: preset.iconName)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(SunboPalette.linkBlue)
                                .frame(width: 26, height: 26)
                                .background(SunboPalette.linkBlueSoft, in: Circle())
                            VStack(alignment: .leading, spacing: 2) {
                                Text(preset.title)
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                Text(preset.prompt)
                                    .font(.caption2)
                                    .foregroundStyle(SunboPalette.inkMuted)
                                    .lineLimit(1)
                            }
                            Spacer()
                            Image(systemName: "pencil")
                                .font(.caption2)
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 8)
                        .background(SunboPalette.canvas, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
            }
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

private struct CustomToolPromptEditorSheet: View {
    @Environment(\.dismiss) private var dismiss
    let existing: SunboCustomToolPrompt?
    let onSave: (SunboCustomToolPrompt) -> Void
    var onDelete: (() -> Void)? = nil

    @State private var title: String
    @State private var prompt: String
    @State private var systemHint: String
    @State private var iconName: String

    private let iconChoices = [
        "sparkles", "sunrise.fill", "envelope.fill", "calendar.badge.clock",
        "chart.line.uptrend.xyaxis", "checklist", "person.2.fill", "exclamationmark.triangle"
    ]

    init(
        existing: SunboCustomToolPrompt?,
        onSave: @escaping (SunboCustomToolPrompt) -> Void,
        onDelete: (() -> Void)? = nil
    ) {
        self.existing = existing
        self.onSave = onSave
        self.onDelete = onDelete
        _title = State(initialValue: existing?.title ?? "")
        _prompt = State(initialValue: existing?.prompt ?? "")
        _systemHint = State(initialValue: existing?.systemHint ?? "")
        _iconName = State(initialValue: existing?.iconName ?? "sparkles")
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Shortcut Name & Icon") {
                    TextField("e.g. Board Prep Audit", text: $title)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            ForEach(iconChoices, id: \.self) { sym in
                                Button {
                                    iconName = sym
                                } label: {
                                    Image(systemName: sym)
                                        .font(.body)
                                        .foregroundStyle(iconName == sym ? .white : SunboPalette.inkSecondary)
                                        .frame(width: 34, height: 34)
                                        .background(iconName == sym ? SunboPalette.linkBlue : SunboPalette.tonalPill, in: Circle())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }

                Section("Prompt Question / Tool Command") {
                    TextEditor(text: $prompt)
                        .frame(minHeight: 84)
                }

                Section("Optional Tool / Format Instruction") {
                    TextEditor(text: $systemHint)
                        .frame(minHeight: 70)
                    Text("Example: Group output by speaker, or use create_task_or_reminder for urgent items.")
                        .font(.caption2)
                        .foregroundStyle(SunboPalette.inkMuted)
                }

                if let onDelete {
                    Section {
                        Button("Delete Custom Prompt", role: .destructive) {
                            onDelete()
                            dismiss()
                        }
                    }
                }
            }
            .navigationTitle(existing == nil ? "New Tool Prompt" : "Edit Tool Prompt")
            .sunboInlineNavigationBar()
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        let cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
                        let cleanPrompt = prompt.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !cleanTitle.isEmpty, !cleanPrompt.isEmpty else { return }
                        onSave(
                            SunboCustomToolPrompt(
                                id: existing?.id ?? UUID().uuidString.lowercased(),
                                title: cleanTitle,
                                prompt: cleanPrompt,
                                systemHint: systemHint.trimmingCharacters(in: .whitespacesAndNewlines),
                                iconName: iconName
                            )
                        )
                        dismiss()
                    }
                    .disabled(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }
}

private struct RemotePackItem: Identifiable {
    let categoryLabel: String
    let modelId: String
    let reason: String
    var id: String { modelId }
}

private struct RemotePackPlan {
    let tierTitle: String
    let capabilitySummary: String
    let items: [RemotePackItem]
}

public struct VaultModelManagerView: View {
    @Bindable public var controller: RemoteSovereignController

    @State private var selectedTab: String = "LLM"
    @State private var showRecommendedPackSheet = false
    @State private var showHfTokenSheet = false
    @State private var hfTokenInput = ""
    @State private var deleteTarget: RemoteModelItemDto?
    @State private var customUrlTarget: RemoteModelItemDto?
    @State private var customUrlInput = ""

    private let tabs: [(id: String, label: String)] = [
        ("LLM", "LLM"),
        ("ASR", "ASR"),
        ("EMBEDDINGS", "Emb"),
        ("SPEAKER", "Speaker")
    ]

    private let tierOptions: [(id: String, label: String)] = [
        ("AUTO", "Auto Detect"),
        ("MODE_B_12GB", "Force Mode B (12GB)"),
        ("MODE_A_16GB", "Force Mode A (16GB)"),
        ("MODE_A_24GB", "Force Mode A (24GB)")
    ]

    public var body: some View {
        VStack(spacing: 0) {
            if let m = controller.modelsState {
                let pack = resolveRecommendedPack(m)
                let recommendedIds = Set(pack.items.map { $0.modelId })

                VStack(spacing: 10) {
                    vaultSummaryCard(m, pack: pack)
                    categoryTabBar(m)
                }
                .padding(.horizontal, 16)
                .padding(.top, 12)
                .padding(.bottom, 10)

                let visibleModels = m.models.filter {
                    $0.categoryName.caseInsensitiveCompare(selectedTab) == .orderedSame
                }
                ScrollView {
                    LazyVStack(spacing: 10) {
                        ForEach(visibleModels) { item in
                            modelCard(
                                item,
                                modelsState: m,
                                isRecommended: recommendedIds.contains(item.modelId)
                            )
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 2)
                    .padding(.bottom, 24)
                }
            } else {
                VStack(spacing: 12) {
                    SkeletonCardPlaceholder(lineCount: 3)
                    SkeletonCardPlaceholder(lineCount: 2)
                }
                .padding(16)
                Spacer()
            }
        }
        .background(SunboPalette.canvas.ignoresSafeArea())
        .navigationTitle("Vault Models")
        .sunboInlineNavigationBar()
        .toolbar {
            ToolbarItemGroup(placement: .sunboTrailing) {
                Button {
                    Task { await controller.refreshRemoteModelsState() }
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .disabled(!controller.isReady)

                Menu {
                    Button("Recommended Pack", systemImage: "arrow.down.circle") {
                        showRecommendedPackSheet = true
                    }
                    .disabled(!controller.isReady || controller.modelsState == nil)

                    Button("Download All Missing", systemImage: "square.and.arrow.down.on.square") {
                        controller.downloadAllMissingRemoteModels()
                    }
                    .disabled(!controller.isReady)

                    Button(controller.modelsState?.hasHfToken == true ? "HF Token (Set)" : "Add HF Token", systemImage: "key") {
                        hfTokenInput = ""
                        showHfTokenSheet = true
                    }
                    .disabled(!controller.isReady)

                    Menu("Device Tier") {
                        ForEach(tierOptions, id: \.id) { opt in
                            Button {
                                controller.setRemoteDeviceTierOverride(opt.id)
                            } label: {
                                if controller.modelsState?.tierOverrideName == opt.id {
                                    Label(opt.label, systemImage: "checkmark")
                                } else {
                                    Text(opt.label)
                                }
                            }
                        }
                    }
                    .disabled(!controller.isReady)

                    if controller.modelsState?.models.contains(where: { $0.isLoaded }) == true {
                        Divider()
                        Button("Release Transient RAM", systemImage: "memorychip") {
                            controller.unloadAllTransientRemoteModels()
                        }
                        .disabled(!controller.isReady)
                    }

                    if let activeCount = controller.modelsState?.activeDownloadCount, activeCount > 0 {
                        Divider()
                        Button("Cancel Downloads (\(activeCount))", systemImage: "xmark.circle", role: .destructive) {
                            controller.cancelRemoteDownload(nil)
                        }
                        .disabled(!controller.isReady)
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                }
            }
        }
        .task {
            await controller.refreshRemoteModelsState()
        }
        .sheet(isPresented: $showRecommendedPackSheet) {
            if let m = controller.modelsState {
                recommendedPackSheet(m, pack: resolveRecommendedPack(m))
            }
        }
        .alert("Delete Model on Vault?", isPresented: Binding(
            get: { deleteTarget != nil },
            set: { if !$0 { deleteTarget = nil } }
        )) {
            Button("Delete", role: .destructive) {
                if let target = deleteTarget {
                    controller.deleteRemoteModel(target.modelId)
                }
                deleteTarget = nil
            }
            Button("Cancel", role: .cancel) { deleteTarget = nil }
        } message: {
            Text("Unloads \(deleteTarget?.displayName ?? "model") if loaded and removes its weights from Android storage.")
        }
        .sheet(isPresented: $showHfTokenSheet) {
            NavigationStack {
                Form {
                    Section("Hugging Face Token (Encrypted on Vault)") {
                        SecureField("hf_...", text: $hfTokenInput)
                        Text("Optional — required only for gated repos such as FunctionGemma 270M.")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Section {
                        Button("Save Token on Vault") {
                            controller.setRemoteHfToken(hfTokenInput)
                            showHfTokenSheet = false
                        }
                        if controller.modelsState?.hasHfToken == true {
                            Button("Clear Vault Token", role: .destructive) {
                                controller.setRemoteHfToken("")
                                showHfTokenSheet = false
                            }
                        }
                    }
                }
                .navigationTitle("HF Token")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Close") { showHfTokenSheet = false }
                    }
                }
            }
        }
        .sheet(item: $customUrlTarget) { target in
            NavigationStack {
                Form {
                    Section("Custom HTTPS URL for \(target.displayName)") {
                        TextField("https://...", text: $customUrlInput)
                            .sunboUrlKeyboard()
                            .autocorrectionDisabled()
                        Button("Start Download on Vault") {
                            controller.downloadRemoteModel(target.modelId, customUrl: customUrlInput)
                            customUrlTarget = nil
                        }
                        .disabled(customUrlInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
                .navigationTitle("Custom Model URL")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Cancel") { customUrlTarget = nil }
                    }
                }
            }
        }
    }

    private func resolveRecommendedPack(_ m: SovereignModelsStatePayload) -> RemotePackPlan {
        let ramDisplay = String(format: "%.1f", m.detectedRamGb > 0 ? m.detectedRamGb : 12.0)
        let isModeA = m.activeProfileLabel.contains("Mode A") || m.tierOverrideName.hasPrefix("MODE_A")
        if isModeA {
            return RemotePackPlan(
                tierTitle: "Flagship Starter Pack",
                capabilitySummary: "\(ramDisplay) GB RAM • Flagship Mode — simultaneous LLM, ASR & RAG",
                items: [
                    RemotePackItem(categoryLabel: "LLM", modelId: "gemma-4-e4b", reason: "Highest accuracy & 8K context; stays resident on GPU"),
                    RemotePackItem(categoryLabel: "ASR", modelId: "maya_transcribe", reason: "Best English, Hindi & Hinglish accuracy pinned to CPU"),
                    RemotePackItem(categoryLabel: "Emb", modelId: "embeddinggemma-2-740m", reason: "768-dim multilingual embeddings for full-day RAG")
                ]
            )
        } else if m.detectedRamGb >= 0.1 && m.detectedRamGb < 10.0 {
            return RemotePackPlan(
                tierTitle: "Compact Starter Pack",
                capabilitySummary: "\(ramDisplay) GB RAM • Lightweight picks sized to stay smooth on ≤8 GB devices",
                items: [
                    RemotePackItem(categoryLabel: "LLM", modelId: "qwen3-1.7b", reason: "Fast, low-RAM JSON & Hinglish LLM tailored for 8 GB phones"),
                    RemotePackItem(categoryLabel: "ASR", modelId: "whisper_small", reason: "Fast ~181 MB multilingual Whisper — low RAM & quick CPU decode on 8 GB phones"),
                    RemotePackItem(categoryLabel: "Emb", modelId: "multilingual-e5-small", reason: "Ultra-lightweight ONNX embeddings for local search")
                ]
            )
        } else {
            return RemotePackPlan(
                tierTitle: "Balanced Starter Pack",
                capabilitySummary: "\(ramDisplay) GB RAM • 12 GB Mode — keeps active usage under 3.8 GB RAM",
                items: [
                    RemotePackItem(categoryLabel: "LLM", modelId: "gemma-4-e2b", reason: "Balanced 2K–4K context LLM loaded on-demand within 12 GB RAM"),
                    RemotePackItem(categoryLabel: "ASR", modelId: "maya_transcribe", reason: "Always-on Hinglish speech recognition pinned to CPU"),
                    RemotePackItem(categoryLabel: "Emb", modelId: "embeddinggemma-2-740m", reason: "768-dim multilingual RAG loaded on-demand")
                ]
            )
        }
    }

    private func recommendedPackSheet(_ m: SovereignModelsStatePayload, pack: RemotePackPlan) -> some View {
        let byId = Dictionary(uniqueKeysWithValues: m.models.map { ($0.modelId, $0) })
        let missing = pack.items.filter { byId[$0.modelId]?.isPresent != true }
        let missingMb = missing.reduce(0) { $0 + (byId[$1.modelId]?.approxDownloadMb ?? 0) }

        return NavigationStack {
            List {
                Section {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(pack.capabilitySummary)
                            .font(.subheadline)
                            .foregroundStyle(SunboPalette.inkSecondary)
                        Text("Only 1 model is needed per category (LLM, ASR, Emb).")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                    }
                    .padding(.vertical, 4)
                }

                Section("Tailored for Your Vault") {
                    ForEach(pack.items) { item in
                        let dto = byId[item.modelId]
                        let isDownloading = dto.map { ["QUEUED", "DOWNLOADING", "EXTRACTING"].contains($0.downloadState) } ?? false
                        let sizeText: String = {
                            guard let dto else { return "—" }
                            if dto.sizeBytes > 0 { return SunboFormatters.formatStorageBytes(dto.sizeBytes) }
                            return dto.approxDownloadMb > 0 ? "~\(dto.approxDownloadMb) MB" : "—"
                        }()
                        let statusText = isDownloading ? "Downloading" : (dto?.isPresent == true ? "Installed" : "To download")
                        let statusColor = isDownloading ? SunboPalette.linkBlue : (dto?.isPresent == true ? SunboPalette.emerald : SunboPalette.amber)

                        VStack(alignment: .leading, spacing: 4) {
                            HStack {
                                Text("\(item.categoryLabel) • \(dto?.displayName ?? item.modelId)")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                Spacer()
                                Text("\(statusText) • \(sizeText)")
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(statusColor)
                            }
                            Text(item.reason)
                                .font(.caption)
                                .foregroundStyle(SunboPalette.inkSecondary)
                        }
                        .padding(.vertical, 2)
                    }
                }

                Section {
                    if missing.isEmpty {
                        Label("All recommended models are installed on Vault.", systemImage: "checkmark.circle.fill")
                            .foregroundStyle(SunboPalette.emerald)
                    } else {
                        let totalText = missingMb >= 1024
                            ? String(format: "%.2f GB", Double(missingMb) / 1024.0)
                            : "~\(missingMb) MB"
                        Button {
                            controller.downloadRecommendedRemoteModels()
                            showRecommendedPackSheet = false
                        } label: {
                            HStack {
                                Label("Download Starter Pack on Vault", systemImage: "arrow.down.circle.fill")
                                    .fontWeight(.semibold)
                                Spacer()
                                Text(totalText)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .disabled(!controller.isReady)
                    }
                }
            }
            .navigationTitle(pack.tierTitle)
            .sunboInlineNavigationBar()
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { showRecommendedPackSheet = false }
                }
            }
        }
    }

    private func vaultSummaryCard(_ m: SovereignModelsStatePayload, pack: RemotePackPlan) -> some View {
        let pssRatio = m.hardPssLimitMb > 0 ? min(1.0, Double(m.totalPssMb) / Double(m.hardPssLimitMb)) : 0
        let withinBudget = m.totalPssMb <= m.hardPssLimitMb
        let anyLoaded = m.models.contains { $0.isLoaded }
        let allRecommendedReady = pack.items.allSatisfy { item in
            m.models.contains { $0.modelId == item.modelId && $0.isPresent }
        }

        return MindSurfaceCard {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("RAM \(m.totalPssMb) / \(m.hardPssLimitMb) MB")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text("\(m.activeProfileLabel) • \(SunboFormatters.formatStorageBytes(m.freeStorageBytes)) free")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkSecondary)
                        .lineLimit(1)
                }
                Spacer()
                if m.activeDownloadCount > 0 {
                    SoftPillButton("Cancel (\(m.activeDownloadCount))", systemImage: "xmark", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft, border: nil, fullWidth: false, disabled: !controller.isReady) {
                        controller.cancelRemoteDownload(nil)
                    }
                } else if anyLoaded {
                    SoftPillButton("Free RAM", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft, border: nil, fullWidth: false, disabled: !controller.isReady) {
                        controller.unloadAllTransientRemoteModels()
                    }
                } else if !allRecommendedReady {
                    SoftPillButton("Starter Pack", systemImage: "arrow.down.circle", fg: SunboPalette.onInkPrimary, bg: SunboPalette.inkPrimary, border: nil, fullWidth: false, disabled: !controller.isReady) {
                        showRecommendedPackSheet = true
                    }
                }
            }

            ProgressView(value: pssRatio)
                .tint(withinBudget ? SunboPalette.emerald : SunboPalette.heroCoral)
        }
    }

    private func categoryTabBar(_ m: SovereignModelsStatePayload) -> some View {
        HStack(spacing: 4) {
            ForEach(tabs, id: \.id) { tab in
                let selected = selectedTab.caseInsensitiveCompare(tab.id) == .orderedSame
                let group = m.models.filter { $0.categoryName.caseInsensitiveCompare(tab.id) == .orderedSame }
                let hasReady = group.contains { $0.isPresent && !$0.isVirtualSharedLlm }
                let hasLoaded = group.contains { $0.isLoaded }
                let hasDownloading = group.contains { ["QUEUED", "DOWNLOADING", "EXTRACTING"].contains($0.downloadState) }

                Button {
                    selectedTab = tab.id
                } label: {
                    HStack(spacing: 5) {
                        if hasDownloading {
                            Circle()
                                .fill(SunboPalette.linkBlue)
                                .frame(width: 6, height: 6)
                        } else if hasLoaded {
                            Circle()
                                .fill(SunboPalette.emerald)
                                .frame(width: 6, height: 6)
                        } else if hasReady {
                            Image(systemName: "checkmark")
                                .font(.caption2.weight(.bold))
                                .foregroundStyle(selected ? SunboPalette.onInkPrimary.opacity(0.85) : SunboPalette.emerald)
                        }
                        Text(tab.label)
                            .font(SunboTypography.labelLarge.weight(.semibold))
                            .foregroundStyle(selected ? SunboPalette.onInkPrimary : SunboPalette.inkPrimary)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
                    .background(selected ? SunboPalette.inkPrimary : Color.clear)
                    .clipShape(Capsule())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(4)
        .background(SunboPalette.tonalPill)
        .clipShape(Capsule())
    }

    private func modelCard(
        _ item: RemoteModelItemDto,
        modelsState m: SovereignModelsStatePayload,
        isRecommended: Bool
    ) -> some View {
        let isBusy = controller.busyModelIds.contains(item.modelId)
        let isDownloading = ["QUEUED", "DOWNLOADING", "EXTRACTING"].contains(item.downloadState)
        let isDefault = (item.categoryName == "LLM" && m.preferredLlmModelId == item.modelId) ||
            (item.categoryName == "ASR" && m.activeAsrBackendId == item.modelId) ||
            (item.categoryName == "EMBEDDINGS" && m.activeEmbeddingBackendId == item.modelId)
        let sizeText = item.sizeBytes > 0
            ? SunboFormatters.formatStorageBytes(item.sizeBytes)
            : (item.approxDownloadMb > 0 ? "~\(item.approxDownloadMb) MB" : "Shared")

        let stateLabel: String
        let dotColor: Color
        if isDownloading {
            stateLabel = item.downloadState.capitalized
            dotColor = SunboPalette.linkBlue
        } else if item.isLoaded {
            stateLabel = "Loaded"
            dotColor = SunboPalette.emerald
        } else if item.isVirtualSharedLlm {
            stateLabel = "Shared"
            dotColor = SunboPalette.inkMuted
        } else if item.isPresent {
            stateLabel = "Ready"
            dotColor = SunboPalette.emerald
        } else {
            stateLabel = "Not installed"
            dotColor = SunboPalette.amber
        }

        let tagSuffix = isDefault ? " • Default" : (isRecommended ? " • Recommended" : "")

        return MindSurfaceCard(
            background: item.isLoaded ? SunboPalette.emeraldSoft.opacity(0.55) : SunboPalette.surface,
            borderColor: item.isLoaded ? SunboPalette.emerald.opacity(0.5) : (isRecommended ? SunboPalette.linkBlue.opacity(0.3) : SunboPalette.border)
        ) {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(item.displayName)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .lineLimit(1)
                    HStack(spacing: 5) {
                        Circle()
                            .fill(dotColor)
                            .frame(width: 6, height: 6)
                        Text("\(stateLabel) • \(sizeText)\(tagSuffix)")
                            .font(.caption)
                            .foregroundStyle(isRecommended && !isDefault ? SunboPalette.linkBlue : SunboPalette.inkSecondary)
                            .lineLimit(1)
                    }
                }

                Spacer()

                HStack(spacing: 6) {
                    if isDownloading {
                        SoftPillButton("Cancel", systemImage: "xmark", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft, border: nil, fullWidth: false, disabled: !controller.isReady) {
                            controller.cancelRemoteDownload(item.modelId)
                        }
                    } else if item.isVirtualSharedLlm {
                        StatusPill("Shared", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                    } else if !item.isPresent {
                        SoftPillButton("Download", systemImage: "arrow.down.circle", fg: SunboPalette.onInkPrimary, bg: SunboPalette.inkPrimary, border: nil, fullWidth: false, disabled: !controller.isReady || isBusy) {
                            controller.downloadRemoteModel(item.modelId)
                        }
                    } else if item.isLoaded {
                        SoftPillButton("Unload", systemImage: "stop.fill", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft, border: nil, fullWidth: false, disabled: !controller.isReady || isBusy) {
                            controller.unloadRemoteModel(item.modelId, categoryName: item.categoryName)
                        }
                    } else {
                        SoftPillButton("Load", systemImage: "play.fill", fg: SunboPalette.onInkPrimary, bg: SunboPalette.inkPrimary, border: nil, fullWidth: false, disabled: !controller.isReady || isBusy) {
                            controller.loadRemoteModel(item.modelId, categoryName: item.categoryName)
                        }
                    }

                    if !item.isVirtualSharedLlm && !isDownloading {
                        Menu {
                            if item.isPresent && !isDefault {
                                Button("Set as Default", systemImage: "checkmark.circle") {
                                    switch item.categoryName {
                                    case "LLM": controller.setRemotePreferredLlm(item.modelId)
                                    case "ASR": controller.updateRemoteConfig(SovereignConfigUpdatePayload(asrBackendId: item.modelId))
                                    default: controller.setRemoteEmbeddingBackend(item.modelId)
                                    }
                                }
                            }
                            Button("Custom HTTPS URL", systemImage: "link") {
                                customUrlInput = ""
                                customUrlTarget = item
                            }
                            if item.isPresent {
                                Divider()
                                Button("Delete Model", systemImage: "trash", role: .destructive) {
                                    deleteTarget = item
                                }
                            }
                        } label: {
                            Image(systemName: "ellipsis.circle")
                                .font(.title3)
                                .foregroundStyle(SunboPalette.inkSecondary)
                                .frame(width: 28, height: 28)
                        }
                        .disabled(!controller.isReady || isBusy)
                    }
                }
            }

            if isDownloading {
                ProgressView(value: Double(item.downloadProgress))
                    .tint(SunboPalette.linkBlue)
                let dlMb = Double(item.bytesDownloaded) / (1024 * 1024)
                let totMb = Double(item.totalBytes) / (1024 * 1024)
                Text(String(format: "%.1f / %.1f MB (%.0f%%)", dlMb, max(totMb, dlMb), item.downloadProgress * 100))
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(SunboPalette.linkBlue)
            } else if let err = item.errorMessage, !err.isEmpty, item.downloadState == "FAILED" {
                Text(err)
                    .font(.caption2)
                    .foregroundStyle(SunboPalette.heroCoral)
            }
        }
    }
}
