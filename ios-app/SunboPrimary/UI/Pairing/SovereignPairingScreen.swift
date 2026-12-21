import CoreBluetooth
import SunboProtocol
import SwiftUI

/// First-launch & unpair screen for discovering and pairing strictly with an Android **Sovereign Vault** host.
/// Filters out Secondary Recorders at the CoreBluetooth advertisement layer (`role == 0x02`).
public struct SovereignPairingScreen: View {
    @Bindable public var controller: RemoteSovereignController

    public init(controller: RemoteSovereignController) {
        self.controller = controller
    }

    public var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    heroHeader

                    if let sas = controller.pendingSas {
                        sasVerificationCard(sas)
                    } else {
                        bluetoothStatusBanner
                        discoveryCard
                        #if os(iOS)
                        offlineCaptureBeforePairingCard
                        #endif
                        howToPairCard
                    }
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 20)
                #if os(macOS)
                .frame(maxWidth: 680, alignment: .leading)
                .frame(maxWidth: .infinity)
                #endif
            }
            .background(SunboPalette.canvas.ignoresSafeArea())
            .sunboInlineNavigationBar()
            .onAppear {
                if controller.bluetoothState == .poweredOn &&
                    !controller.isScanning &&
                    controller.pendingSas == nil &&
                    controller.discoveredVaults.isEmpty {
                    controller.startScan()
                }
            }
            .onDisappear {
                if controller.isScanning {
                    controller.stopScan()
                }
            }
        }
    }

    private var heroHeader: some View {
        VStack(alignment: .leading, spacing: 10) {
            #if os(macOS)
            StarEyebrowBadge("Sunbo • Mac Companion")
            #else
            StarEyebrowBadge("Sunbo • iPhone Primary Companion")
            #endif

            Text("Connect to your\nSovereign Vault")
                .sunboHeadlineLarge()
                .foregroundStyle(SunboPalette.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)

            #if os(macOS)
            Text("Ambient & Meeting capture, offline ASR, extraction, and on-device LLM AI stay private on your Android Sovereign Vault. This Mac stays connected over encrypted local Bluetooth with native notifications and reminders.")
                .sunboBodyMedium()
                .foregroundStyle(SunboPalette.inkSecondary)
                .fixedSize(horizontal: false, vertical: true)
            #else
            Text("Ambient & Meeting capture, offline ASR, extraction, and on-device LLM AI stay private on Android. Executive Voice Journal & Quick Capture record natively on iPhone and sync securely over Bluetooth.")
                .sunboBodyMedium()
                .foregroundStyle(SunboPalette.inkSecondary)
                .fixedSize(horizontal: false, vertical: true)
            #endif
        }
        .padding(.top, 4)
    }

    @ViewBuilder
    private var bluetoothStatusBanner: some View {
        if controller.bluetoothState == .poweredOff {
            MindSurfaceCard(background: SunboPalette.amberSoft, borderColor: SunboPalette.amber.opacity(0.25)) {
                HStack(spacing: 12) {
                    Image(systemName: "bolt.horizontal.circle.fill")
                        .font(.title2)
                        .foregroundStyle(SunboPalette.amber)
                    VStack(alignment: .leading, spacing: 3) {
                        Text("Bluetooth is Off")
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        Text("Turn on Bluetooth in Control Center or Settings to discover your Sovereign Vault.")
                            .font(.caption)
                            .foregroundStyle(SunboPalette.inkSecondary)
                    }
                }
            }
        } else if controller.bluetoothState == .unauthorized {
            MindSurfaceCard(background: SunboPalette.heroCoralSoft, borderColor: SunboPalette.heroCoral.opacity(0.25)) {
                HStack(spacing: 12) {
                    Image(systemName: "hand.raised.circle.fill")
                        .font(.title2)
                        .foregroundStyle(SunboPalette.heroCoral)
                    VStack(alignment: .leading, spacing: 6) {
                        Text("Bluetooth Permission Needed")
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        #if os(macOS)
                        Text("Allow Sunbo to use Bluetooth in System Settings → Privacy & Security → Bluetooth to link with your Sovereign Vault.")
                            .sunboBodyMedium()
                            .foregroundStyle(SunboPalette.inkSecondary)
                        Button {
                            SunboSystemSettings.openBluetoothSettings()
                        } label: {
                            Label("Open System Settings", systemImage: "gear")
                                .font(SunboTypography.labelMedium.weight(.semibold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(SunboPalette.heroCoral, in: Capsule())
                        }
                        .buttonStyle(.plain)
                        #else
                        Text("Allow Sunbo to use Bluetooth in iOS Settings → Sunbo to link with your Sovereign Vault.")
                            .font(.caption)
                            .foregroundStyle(SunboPalette.inkSecondary)
                        Button {
                            SunboSystemSettings.openBluetoothSettings()
                        } label: {
                            Label("Open iOS Settings", systemImage: "gear")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(SunboPalette.heroCoral, in: Capsule())
                        }
                        .buttonStyle(.plain)
                        #endif
                    }
                }
            }
        }

        if let err = controller.lastBleError, !err.isEmpty {
            MindSurfaceCard(background: SunboPalette.heroCoralSoft, borderColor: SunboPalette.heroCoral.opacity(0.3), padding: 14) {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .foregroundStyle(SunboPalette.heroCoral)
                    Text(err)
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(SunboPalette.inkPrimary)
                }
            }
        }
    }

    private var discoveryCard: some View {
        MindSurfaceCard {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text("Nearby Sovereign Vaults")
                        .font(.headline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text(controller.isScanning ? "Scanning for Sovereign Vault beacons…" : "Only Sovereign Vault devices (0x02) appear here")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
                Spacer()
                if controller.isScanning {
                    ProgressView()
                        .tint(SunboPalette.heroCoral)
                }
            }

            HStack(spacing: 10) {
                SoftPillButton(
                    controller.isScanning ? "Stop Scan" : "Scan for Vault",
                    systemImage: controller.isScanning ? "stop.fill" : "dot.radiowaves.left.and.right",
                    fg: controller.isScanning ? SunboPalette.onInkPrimary : .white,
                    bg: controller.isScanning ? SunboPalette.inkPrimary : SunboPalette.heroCoral,
                    border: nil,
                    fullWidth: true,
                    disabled: controller.bluetoothState == .poweredOff || controller.bluetoothState == .unauthorized
                ) {
                    if controller.isScanning {
                        controller.stopScan()
                    } else {
                        controller.startScan()
                    }
                }
            }

            if controller.discoveredVaults.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "antenna.radiowaves.left.and.right")
                        .font(.title2)
                        .foregroundStyle(SunboPalette.inkMuted.opacity(0.6))
                    Text(controller.isScanning
                         ? "Listening for your Android Sovereign Vault…"
                         : "Tap \"Scan for Vault\" while your Android Sovereign Vault has its Pairing Window open.")
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.inkMuted)
                        .multilineTextAlignment(.center)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 18)
                .background(SunboPalette.surfaceMuted)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            } else {
                VStack(spacing: 10) {
                    ForEach(controller.discoveredVaults) { vault in
                        discoveredVaultRow(vault)
                    }
                }
            }
        }
    }

    private func discoveredVaultRow(_ vault: DiscoveredSovereignVault) -> some View {
        let isThisConnecting = controller.pairingVaultStableId == vault.id
        let anyConnecting = controller.pairingVaultStableId != nil
        let signalColor: Color = vault.rssi >= -65
            ? SunboPalette.emerald
            : (vault.rssi >= -82 ? SunboPalette.amber : SunboPalette.heroCoral)
        let signalIcon = vault.rssi >= -65
            ? "wifi"
            : (vault.rssi >= -82 ? "antenna.radiowaves.left.and.right" : "wifi.exclamationmark")

        return HStack(spacing: 12) {
            Image(systemName: "cpu.fill")
                .font(.title3)
                .foregroundStyle(SunboPalette.heroCoral)
                .frame(width: 42, height: 42)
                .background(SunboPalette.heroCoralSoft)
                .clipShape(Circle())

            VStack(alignment: .leading, spacing: 3) {
                Text(vault.name)
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .lineLimit(1)
                HStack(spacing: 6) {
                    StatusPill("Sovereign Vault", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                    HStack(spacing: 3) {
                        Image(systemName: signalIcon)
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(signalColor)
                        Text("\(vault.rssi) dBm")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(SunboPalette.inkMuted)
                    }
                }
                if let tag = vault.deviceTagHex {
                    Text("ID \(tag.prefix(8).uppercased())")
                        .font(.caption2.monospaced())
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            }

            Spacer()

            if isThisConnecting {
                HStack(spacing: 6) {
                    ProgressView()
                        .controlSize(.mini)
                        .tint(.white)
                    Text("Linking…")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.white)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(SunboPalette.linkBlue, in: Capsule())
            } else {
                SoftPillButton(
                    "Pair",
                    fg: .white,
                    bg: SunboPalette.linkBlue,
                    border: nil,
                    disabled: anyConnecting
                ) {
                    controller.beginPairing(vault)
                }
            }
        }
        .padding(12)
        .background(SunboPalette.surfaceMuted)
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke(isThisConnecting ? SunboPalette.linkBlue.opacity(0.55) : SunboPalette.borderSubtle, lineWidth: 1)
        )
    }

    private func sasVerificationCard(_ sas: PendingSovereignSas) -> some View {
        MindSurfaceCard(background: SunboPalette.surface, borderColor: SunboPalette.emerald.opacity(0.45)) {
            HStack(spacing: 10) {
                Image(systemName: "lock.shield.fill")
                    .font(.title2)
                    .foregroundStyle(SunboPalette.emerald)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Verify 6-Digit Security Code")
                        .font(.headline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text("Confirm this code matches \(sas.serverDeviceName)")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkSecondary)
                }
            }

            Text(formattedSas(sas.sasCode))
                .font(.system(size: 40, weight: .bold, design: .monospaced))
                .tracking(6)
                .foregroundStyle(SunboPalette.inkPrimary)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 20)
                .background(SunboPalette.emeraldSoft)
                .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))

            #if os(macOS)
            Text("ECDH P-256 + HKDF-SHA256 Master Key will be stored strictly in this Mac's hardware Keychain (never synced to iCloud).")
                .font(SunboTypography.labelMedium)
                .foregroundStyle(SunboPalette.inkSecondary)
            #else
            Text("ECDH P-256 + HKDF-SHA256 Master Key will be stored strictly in this iPhone's hardware Keychain (never synced to iCloud).")
                .font(SunboTypography.labelMedium)
                .foregroundStyle(SunboPalette.inkSecondary)
            #endif

            HStack(spacing: 10) {
                SoftPillButton("Cancel", fg: SunboPalette.inkSecondary, bg: SunboPalette.tonalPill, fullWidth: true) {
                    controller.cancelPendingPairing()
                }
                SoftPillButton("Codes Match • Pair", systemImage: "checkmark.shield.fill", fg: .white, bg: SunboPalette.emerald, border: nil, fullWidth: true) {
                    controller.confirmSasAndSavePairing()
                }
            }
        }
    }

    private var howToPairCard: some View {
        MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle) {
            Text("How to Pair in 15 Seconds")
                .font(.subheadline.weight(.bold))
                .foregroundStyle(SunboPalette.inkPrimary)

            VStack(alignment: .leading, spacing: 10) {
                stepRow(number: "1", text: "On your Android phone running Sunbo in Sovereign Vault role, open Settings → Remote Primary Bluetooth.")
                stepRow(number: "2", text: "Enable Remote Control Host and tap Open Pairing Window (3 min).")
                stepRow(number: "3", text: "Tap Scan for Vault above, select your Sovereign Vault, and confirm the matching 6-digit code on both devices.")
            }

            Divider()

            HStack(spacing: 8) {
                Image(systemName: "lock.fill")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.emerald)
                #if os(macOS)
                Text("100% Local Encrypted Bluetooth • Zero Cloud Servers • Zero iCloud Sync")
                    .font(SunboTypography.labelSmall)
                    .foregroundStyle(SunboPalette.inkMuted)
                #else
                Text("100% Local Encrypted Bluetooth • Zero Cloud Servers • Offline iPhone Voice Notes Queued Locally")
                    .font(SunboTypography.labelSmall)
                    .foregroundStyle(SunboPalette.inkMuted)
                #endif
            }
        }
    }

    private var offlineCaptureBeforePairingCard: some View {
        let rec = controller.iosRecorder
        let isRecording = rec.recordingState == .recording || rec.recordingState == .paused || rec.recordingState == .starting
        let isPaused = rec.recordingState == .paused
        return MindSurfaceCard(background: SunboPalette.surface, borderColor: SunboPalette.border) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Offline iPhone Capture")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text(
                        isRecording
                            ? "\(rec.activeMode?.displayName ?? "Audio") • \(SunboFormatters.formatDurationMs(Int64(rec.recordingDurationSeconds * 1000)))"
                            : "Record Voice Journal or Quick Capture offline now; transfers once paired."
                    )
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkSecondary)
                }
                Spacer()
                if rec.queuedUploadCount > 0 {
                    StatusPill("\(rec.queuedUploadCount) queued", fg: SunboPalette.amber, bg: SunboPalette.amberSoft)
                }
            }

            if isRecording {
                HStack(spacing: 8) {
                    SoftPillButton(
                        isPaused ? "Resume" : "Pause",
                        systemImage: isPaused ? "mic.fill" : "pause.fill",
                        fg: isPaused ? .white : SunboPalette.inkPrimary,
                        bg: isPaused ? SunboPalette.emerald : SunboPalette.amberSoft,
                        fullWidth: true
                    ) {
                        Task {
                            if isPaused { await controller.resumeIphoneRecording() } else { await controller.pauseIphoneRecording() }
                        }
                    }
                    SoftPillButton("Stop & Save", systemImage: "stop.fill", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft) {
                        Task { await controller.stopIphoneRecording() }
                    }
                }
            } else {
                HStack(spacing: 8) {
                    SoftPillButton("Voice Journal", systemImage: "mic.fill", fg: .white, bg: SunboPalette.heroCoral, fullWidth: true) {
                        Task { await controller.startOrSwitchMode(.voiceJournal) }
                    }
                    SoftPillButton("Quick Capture", systemImage: "waveform", fg: SunboPalette.inkPrimary, bg: SunboPalette.surfaceMuted, border: SunboPalette.border, fullWidth: true) {
                        Task { await controller.startQuickCaptureOneTap() }
                    }
                }
            }
        }
    }

    private func stepRow(number: String, text: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Text(number)
                .font(.caption.weight(.bold))
                .foregroundStyle(SunboPalette.heroCoral)
                .frame(width: 22, height: 22)
                .background(SunboPalette.heroCoralSoft)
                .clipShape(Circle())
            Text(text)
                .font(.footnote)
                .foregroundStyle(SunboPalette.inkSecondary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func formattedSas(_ code: String) -> String {
        guard code.count == 6 else { return code }
        let idx = code.index(code.startIndex, offsetBy: 3)
        return "\(code[..<idx]) \(code[idx...])"
    }
}
