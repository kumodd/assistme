import SunboProtocol
import SwiftUI

public struct SessionDateGroup: Identifiable {
    public let title: String
    public let sessions: [RemoteConversationSessionDto]
    public var id: String { title }
}

public enum SessionOrganizer {
    private static let timeFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "h:mm a"
        return f
    }()

    private static let shortDateTimeFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "MMM d, h:mm a"
        return f
    }()

    private static let shortDateFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "MMM d"
        return f
    }()

    public static func sortTimestampMs(for session: RemoteConversationSessionDto) -> Int64 {
        max(session.updatedAtMs, max(session.startTimestampMs, session.createdAtMs))
    }

    public static func displayTitle(for session: RemoteConversationSessionDto) -> String {
        let clean = session.title.trimmingCharacters(in: .whitespacesAndNewlines)
        if !clean.isEmpty { return clean }
        let modeLabel = SunboFormatters.formatHumanEnum(session.captureModeName)
        let ts = sortTimestampMs(for: session)
        if ts > 0 {
            return "\(modeLabel) · \(formatTimeOrDate(ts))"
        }
        return modeLabel
    }

    public static func formatTimeOrDate(_ epochMs: Int64, includeTimeForOlder: Bool = false) -> String {
        guard epochMs > 0 else { return "" }
        let date = Date(timeIntervalSince1970: Double(epochMs) / 1000.0)
        let cal = Calendar.current
        if cal.isDateInToday(date) {
            return timeFormatter.string(from: date)
        }
        if includeTimeForOlder {
            return shortDateTimeFormatter.string(from: date)
        }
        if cal.isDateInYesterday(date) {
            return "Yesterday, \(timeFormatter.string(from: date))"
        }
        return shortDateFormatter.string(from: date)
    }

    public static func deviceOriginCode(for session: RemoteConversationSessionDto) -> String {
        let dev = session.captureDeviceName.uppercased()
        if dev == "MACOS" || session.sourceDeviceId.lowercased().hasPrefix("mac_") || session.sessionId.hasPrefix("mac_") {
            return "MACOS"
        }
        if dev == "IPHONE" || session.sourceDeviceId.lowercased().hasPrefix("iphone") || session.sessionId.hasPrefix("ip_") {
            return "IPHONE"
        }
        return "ANDROID"
    }

    public static func deviceDisplayName(for session: RemoteConversationSessionDto) -> String {
        switch deviceOriginCode(for: session) {
        case "MACOS": return "Mac"
        case "IPHONE": return "iPhone"
        default: return "Vault"
        }
    }

    public static func deviceDisplayName(captureDeviceName: String, sourceDeviceId: String = "", sessionId: String = "") -> String {
        let dev = captureDeviceName.uppercased()
        if dev == "MACOS" || sourceDeviceId.lowercased().hasPrefix("mac_") || sessionId.hasPrefix("mac_") {
            return "Mac"
        }
        if dev == "IPHONE" || sourceDeviceId.lowercased().hasPrefix("iphone") || sessionId.hasPrefix("ip_") {
            return "iPhone"
        }
        return "Vault"
    }

    public static func matchesMode(_ session: RemoteConversationSessionDto, filterCode: String) -> Bool {
        switch filterCode.uppercased() {
        case "ALL", "":
            return true
        case "IPHONE":
            return deviceOriginCode(for: session) == "IPHONE"
        case "MACOS":
            return deviceOriginCode(for: session) == "MACOS"
        case "ANDROID", "VAULT":
            return deviceOriginCode(for: session) == "ANDROID"
        case "JOURNAL", "JOURNALS":
            let mode = session.captureModeName.uppercased()
            return mode == "VOICE_JOURNAL" || mode == "QUICK_CAPTURE"
        default:
            return session.captureModeName.uppercased() == filterCode.uppercased()
        }
    }

    public static func groupByDate(_ sessions: [RemoteConversationSessionDto]) -> [SessionDateGroup] {
        let cal = Calendar.current
        let now = Date()
        let startOfWeek = cal.date(byAdding: .day, value: -6, to: cal.startOfDay(for: now)) ?? now

        var today: [RemoteConversationSessionDto] = []
        var yesterday: [RemoteConversationSessionDto] = []
        var thisWeek: [RemoteConversationSessionDto] = []
        var earlier: [RemoteConversationSessionDto] = []

        for s in sessions {
            let ts = sortTimestampMs(for: s)
            guard ts > 0 else {
                earlier.append(s)
                continue
            }
            let d = Date(timeIntervalSince1970: Double(ts) / 1000.0)
            if cal.isDateInToday(d) {
                today.append(s)
            } else if cal.isDateInYesterday(d) {
                yesterday.append(s)
            } else if d >= startOfWeek {
                thisWeek.append(s)
            } else {
                earlier.append(s)
            }
        }

        var result: [SessionDateGroup] = []
        if !today.isEmpty { result.append(SessionDateGroup(title: "Today", sessions: today)) }
        if !yesterday.isEmpty { result.append(SessionDateGroup(title: "Yesterday", sessions: yesterday)) }
        if !thisWeek.isEmpty { result.append(SessionDateGroup(title: "This Week", sessions: thisWeek)) }
        if !earlier.isEmpty { result.append(SessionDateGroup(title: "Earlier", sessions: earlier)) }
        return result
    }
}

/// Tab 4: Vault Audio & Transcripts — full FTS5 search, remote ASR batch & per-clip triggers,
/// on-demand encrypted L2CAP WAV streaming into 25 MB temp LRU cache, and remote audio deletion.
public struct VaultAudioTab: View {
    @Bindable public var controller: RemoteSovereignController
    public var onOpenSettings: () -> Void = {}
    public var onOpenJournal: () -> Void = {}

    public var embeddedClipsOnly: Bool = false

    @State private var segmentPendingDelete: RemoteSegmentDto?
    @State private var viewMode: Int = 0 // 0 = Sessions (Executive), 1 = Raw Clips

    private let filterOptions: [(code: String, label: String)] = [
        ("ALL", "All"),
        ("PENDING", "Pending"),
        ("FAILED", "Failed"),
        ("EN", "English"),
        ("HI", "Hindi"),
        ("AUDIO_ONLY", "Has Audio")
    ]

    private let modeFilterOptions: [(code: String, label: String)] = [
        ("ALL", "All Modes"),
        ("AMBIENT", "Ambient • Vault"),
        ("MEETING", "Meeting"),
        ("VOICE_JOURNAL", "Journal"),
        ("QUICK_CAPTURE", "Quick Capture"),
        ("MACOS", "Mac"),
        ("IPHONE", "iPhone")
    ]

    public var body: some View {
        let effectiveViewMode = embeddedClipsOnly ? 1 : viewMode
        VStack(spacing: 0) {
            searchAndFilterHeader
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12) {
                        if !embeddedClipsOnly {
                            Picker("View", selection: $viewMode) {
                                Text("Sessions (\(controller.snapshot.conversationSessions.count))").tag(0)
                                Text("Clips (\(controller.filteredSegments.count))").tag(1)
                            }
                            .pickerStyle(.segmented)
                        }

                        if !embeddedClipsOnly && (!controller.iosRecorder.localSessions.isEmpty || controller.iosRecorder.queuedUploadCount > 0) {
                            iphoneQueueSection
                        }

                        if controller.snapshot.pendingAsrCount > 0 || controller.snapshot.failedAsrCount > 0 {
                            batchAsrActionsRow
                        }

                        if effectiveViewMode == 0 {
                            let groupedSessions = organizedSessionGroups
                            if groupedSessions.isEmpty {
                                MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle) {
                                    Text(
                                        controller.snapshot.conversationSessions.isEmpty
                                            ? "No sessions synced yet. Start listening on Live or open Voice Journal."
                                            : "No sessions match the current search or mode filter."
                                    )
                                        .font(.footnote)
                                        .foregroundStyle(SunboPalette.inkMuted)
                                    if controller.snapshot.conversationSessions.isEmpty {
                                        SoftPillButton("Open Voice Journal", systemImage: "book.closed", action: onOpenJournal)
                                    } else {
                                        SoftPillButton("Reset Filters", systemImage: "arrow.counterclockwise") {
                                            controller.audioSearchQuery = ""
                                            controller.audioModeFilter = "ALL"
                                        }
                                    }
                                }
                            } else {
                                ForEach(groupedSessions) { group in
                                    VStack(alignment: .leading, spacing: 8) {
                                        Text("\(group.title.uppercased()) (\(group.sessions.count))")
                                            .font(.system(size: 10.5, weight: .bold))
                                            .tracking(0.8)
                                            .foregroundStyle(SunboPalette.inkMuted)
                                            .padding(.horizontal, 4)
                                            .padding(.top, 4)
                                        ForEach(group.sessions) { cs in
                                            NavigationLink {
                                                SessionDetailView(controller: controller, sessionId: cs.sessionId)
                                            } label: {
                                                SessionFeedRowCard(controller: controller, session: cs)
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                }
                            }
                        } else {
                            if controller.highlightedTranscriptId != nil {
                                HStack {
                                    StatusPill("Showing Cited Source", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft, systemImage: "pin.fill")
                                    Spacer()
                                    Button("Clear Highlight") {
                                        controller.highlightedTranscriptId = nil
                                    }
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(SunboPalette.linkBlue)
                                }
                            }

                            let segments = controller.filteredSegments
                            if segments.isEmpty {
                                MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle) {
                                    Text("No clips match this filter. Clips captured on your Sovereign Vault appear here with zero automatic raw audio transfer.")
                                        .font(.footnote)
                                        .foregroundStyle(SunboPalette.inkMuted)
                                }
                            } else {
                                let highlightedId = controller.highlightedTranscriptId
                                let sessLookup = controller.sessionLookupById
                                ForEach(segments) { item in
                                    let conv = sessLookup[item.segment.sessionId]
                                    VaultAudioSegmentCardView(
                                        item: item,
                                        sessionMeta: conv,
                                        isHighlighted: item.transcript?.transcriptId != nil && item.transcript?.transcriptId == highlightedId,
                                        controller: controller,
                                        onRequestDeleteAudio: { seg in segmentPendingDelete = seg }
                                    )
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                    .padding(.bottom, 28)
                }
                .refreshable {
                    await controller.syncDeltaNow(forceFull: false)
                    await controller.refreshLiveStatus()
                }
        }
        .background(SunboPalette.canvas.ignoresSafeArea())
        .navigationTitle("Sessions")
        .sunboInlineNavigationBar()
        .toolbar {
            ToolbarItem(placement: .sunboTrailing) {
                HStack(spacing: 12) {
                    NavigationLink {
                        TranscriptChatTimelineView(controller: controller)
                    } label: {
                        Image(systemName: "bubble.left.and.text.bubble.right")
                    }
                    .accessibilityLabel("Transcript Timeline")
                    Button(action: onOpenJournal) {
                        Image(systemName: "book.closed")
                    }
                    .accessibilityLabel("Voice Journal")
                    Button(action: onOpenSettings) {
                        Image(systemName: "gearshape")
                    }
                    .accessibilityLabel("Settings")
                }
            }
        }
        .alert("Delete Raw Audio on Vault?", isPresented: Binding(
            get: { segmentPendingDelete != nil },
            set: { if !$0 { segmentPendingDelete = nil } }
        )) {
            Button("Delete Raw Audio", role: .destructive) {
                if let seg = segmentPendingDelete {
                    controller.triggerPipeline(.deleteSegmentAudio, segmentId: seg.segmentId)
                }
                segmentPendingDelete = nil
            }
            Button("Cancel", role: .cancel) { segmentPendingDelete = nil }
        } message: {
            Text("This permanently deletes the encrypted WAV file on your Sovereign Vault while preserving the transcript and extracted 2nd Mind memories.")
        }
    }

    private var organizedSessionGroups: [SessionDateGroup] {
        let q = controller.audioSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let modeFilter = controller.audioModeFilter
        let summariesBySession = Dictionary(grouping: controller.snapshot.summaries, by: { $0.sessionId })
        let segmentsBySession = Dictionary(grouping: controller.snapshot.segmentsWithTranscripts, by: { $0.segment.sessionId })

        let filtered = controller.snapshot.conversationSessions.filter { sess in
            guard SessionOrganizer.matchesMode(sess, filterCode: modeFilter) else { return false }
            guard !q.isEmpty else { return true }
            if sess.title.lowercased().contains(q) || sess.captureModeName.lowercased().contains(q) {
                return true
            }
            if let sums = summariesBySession[sess.sessionId],
               sums.contains(where: { $0.tldr.lowercased().contains(q) || $0.markdownBody.lowercased().contains(q) }) {
                return true
            }
            if let segs = segmentsBySession[sess.sessionId],
               segs.contains(where: { $0.transcript?.text.lowercased().contains(q) == true }) {
                return true
            }
            return false
        }
        .sorted { SessionOrganizer.sortTimestampMs(for: $0) > SessionOrganizer.sortTimestampMs(for: $1) }

        return SessionOrganizer.groupByDate(filtered)
    }

    private var searchAndFilterHeader: some View {
        HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(SunboPalette.inkMuted)
                TextField("Search transcripts or sessions…", text: $controller.audioSearchQuery)
                    .font(.subheadline)
                if !controller.audioSearchQuery.isEmpty {
                    Button { controller.audioSearchQuery = "" } label: {
                        Image(systemName: "xmark.circle.fill").foregroundStyle(SunboPalette.inkMuted)
                    }
                    .buttonStyle(.plain)
                }
                let hasFilter = controller.audioLanguageFilter != "ALL" || controller.audioModeFilter != "ALL"
                Menu {
                    Section("Mode") {
                        ForEach(modeFilterOptions, id: \.code) { opt in
                            Button {
                                controller.audioModeFilter = opt.code
                            } label: {
                                HStack {
                                    Text(opt.label)
                                    if controller.audioModeFilter == opt.code { Image(systemName: "checkmark") }
                                }
                            }
                        }
                    }
                    Section("Status & Language") {
                        ForEach(filterOptions, id: \.code) { opt in
                            Button {
                                controller.audioLanguageFilter = opt.code
                            } label: {
                                HStack {
                                    Text(opt.label)
                                    if controller.audioLanguageFilter == opt.code { Image(systemName: "checkmark") }
                                }
                            }
                        }
                    }
                    if hasFilter {
                        Button("Reset Filters", role: .destructive) {
                            controller.audioLanguageFilter = "ALL"
                            controller.audioModeFilter = "ALL"
                        }
                    }
                } label: {
                    Image(systemName: hasFilter ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease.circle")
                        .font(.title3)
                        .foregroundStyle(hasFilter ? SunboPalette.linkBlue : SunboPalette.inkMuted)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .background(SunboPalette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 6)
    }

    private var iphoneQueueSection: some View {
        let localSegs = controller.iosRecorder.localSegments
        let pendingSegs = localSegs.filter { !$0.committedOnAndroid }
        return MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.border) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("iPhone Local Capture Queue")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Text(
                        pendingSegs.isEmpty
                            ? "All iPhone Voice Journal & Quick Capture audio verified on Android."
                            : "\(pendingSegs.count) clip(s) safely saved locally — retained until Android SHA-256 ACK."
                    )
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkMuted)
                }
                Spacer()
                if !pendingSegs.isEmpty {
                    SoftPillButton(
                        controller.iosTransferManager.isTransferring ? "Sending…" : "Send BLE",
                        systemImage: "arrow.up.circle.fill",
                        fg: .white,
                        bg: SunboPalette.linkBlue,
                        border: nil,
                        disabled: !controller.isReady || controller.iosTransferManager.isTransferring
                    ) {
                        controller.triggerIphoneAudioUploadNow()
                    }
                }
            }

            ForEach(pendingSegs.prefix(4)) { seg in
                let prog = controller.iosTransferManager.activeProgressBySegment[seg.segmentId]
                    ?? (seg.wavSizeBytes > 0 ? Float(seg.uploadedBytes) / Float(seg.wavSizeBytes) : 0)
                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        Text("#\(seg.sequenceNumber) • \(SunboFormatters.formatDurationMs(seg.durationMs)) • \(SunboFormatters.formatStorageBytes(seg.wavSizeBytes))")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        Spacer()
                        Text(seg.transferState.rawValue.replacingOccurrences(of: "_", with: " "))
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(SunboPalette.linkBlue)
                    }
                    ProgressView(value: Double(min(1, max(0, prog))))
                        .tint(SunboPalette.linkBlue)
                }
            }
        }
    }

    private var batchAsrActionsRow: some View {
        HStack(spacing: 10) {
            if controller.snapshot.pendingAsrCount > 0 {
                SoftPillButton(
                    "Run Pending ASR (\(controller.snapshot.pendingAsrCount))",
                    systemImage: "waveform.badge.magnifyingglass",
                    fg: .white,
                    bg: SunboPalette.linkBlue,
                    border: nil,
                    fullWidth: true,
                    disabled: !controller.isReady
                ) {
                    controller.triggerPipeline(.runPendingAsr)
                }
            }
            if controller.snapshot.failedAsrCount > 0 {
                SoftPillButton(
                    "Retry Failed (\(controller.snapshot.failedAsrCount))",
                    systemImage: "arrow.clockwise",
                    fg: SunboPalette.heroCoral,
                    bg: SunboPalette.heroCoralSoft,
                    border: SunboPalette.heroCoral.opacity(0.3),
                    fullWidth: true,
                    disabled: !controller.isReady
                ) {
                    controller.triggerPipeline(.retryAllFailedAsr)
                }
            }
        }
    }
}

private struct VaultAudioSegmentCardView: View {
    let item: MirroredSegmentWithTranscript
    let sessionMeta: RemoteConversationSessionDto?
    let isHighlighted: Bool
    let controller: RemoteSovereignController
    let onRequestDeleteAudio: (RemoteSegmentDto) -> Void

    var body: some View {
        let seg = item.segment
        let tr = item.transcript
        let modeName = (sessionMeta?.captureModeName ?? seg.captureModeName).uppercased()
        let deviceName = sessionMeta?.captureDeviceName ?? ""
        let modeBadge: String = {
            let prettyMode = switch modeName {
            case "MEETING": "Meeting"
            case "VOICE_JOURNAL": "Voice Journal"
            case "QUICK_CAPTURE": "Quick Capture"
            default: "Ambient"
            }
            let dev = SessionOrganizer.deviceDisplayName(
                captureDeviceName: deviceName,
                sourceDeviceId: seg.sourceDeviceId,
                sessionId: seg.sessionId
            )
            let streamLabel: String = {
                if seg.segmentId.hasPrefix("mac_mic_") { return " • You" }
                if seg.segmentId.hasPrefix("mac_sys_") { return " • System" }
                return ""
            }()
            return "\(prettyMode) • \(dev)\(streamLabel)"
        }()

        MindSurfaceCard(
            background: isHighlighted ? SunboPalette.heroCoralSoft.opacity(0.35) : SunboPalette.surface,
            borderColor: isHighlighted ? SunboPalette.heroCoral : SunboPalette.border,
            padding: 15
        ) {
            VaultAudioSegmentHeaderBlock(
                sequenceNumber: seg.sequenceNumber,
                asrStatusName: seg.asrStatusName,
                modeOriginLabel: modeBadge,
                durationMs: seg.durationMs,
                startTimestampMs: seg.startTimestampMs,
                language: tr?.language,
                asrProvider: tr?.asrProvider,
                transcriptText: tr?.text,
                asrError: seg.asrError
            )
            .equatable()

            VaultSegmentPlaybackAccessoryView(
                controller: controller,
                segment: seg,
                onRequestDeleteAudio: { onRequestDeleteAudio(seg) }
            )
        }
        .transaction { $0.animation = nil }
    }
}

private struct SessionFeedRowCard: View {
    let controller: RemoteSovereignController
    let session: RemoteConversationSessionDto

    var body: some View {
        let segs = controller.snapshot.segmentsWithTranscripts.filter { $0.segment.sessionId == session.sessionId }
        let allShredded = !segs.isEmpty && segs.allSatisfy { $0.segment.audioDeleted }
        let summary = controller.snapshot.summaries.first { $0.sessionId == session.sessionId }
        let actionCount = controller.snapshot.commitments.filter { $0.sessionId == session.sessionId }.count
        let ts = SessionOrganizer.sortTimestampMs(for: session)
        let metaParts = [
            SessionOrganizer.formatTimeOrDate(ts, includeTimeForOlder: true),
            segs.isEmpty ? nil : "\(segs.count) clip\(segs.count == 1 ? "" : "s")"
        ].compactMap { $0?.isEmpty == false ? $0 : nil }

        MindSurfaceCard(padding: 14) {
            HStack(spacing: 8) {
                StatusPill(SunboFormatters.formatHumanEnum(session.captureModeName), fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                if allShredded {
                    AudioShreddedBadge(compact: true)
                }
                Spacer()
                if actionCount > 0 {
                    StatusPill("\(actionCount) Action(s)", fg: SunboPalette.amber, bg: SunboPalette.amberSoft)
                }
            }
            Text(SessionOrganizer.displayTitle(for: session))
                .font(.subheadline.weight(.bold))
                .foregroundStyle(SunboPalette.inkPrimary)
                .frame(maxWidth: .infinity, alignment: .leading)
            if !metaParts.isEmpty {
                Text(metaParts.joined(separator: " · "))
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(SunboPalette.inkMuted)
            }
            if let tldr = summary?.tldr, !tldr.isEmpty {
                Text(tldr)
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkSecondary)
                    .lineLimit(2)
            } else if let preview = segs.compactMap({ $0.transcript?.text }).first, !preview.isEmpty {
                Text(preview)
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkSecondary)
                    .lineLimit(2)
            }
        }
    }
}

private struct VaultAudioSegmentHeaderBlock: View, Equatable {
    let sequenceNumber: Int64
    let asrStatusName: String
    let modeOriginLabel: String
    let durationMs: Int64
    let startTimestampMs: Int64
    let language: String?
    let asrProvider: String?
    let transcriptText: String?
    let asrError: String?

    var body: some View {
        let (asrLabel, asrFg, asrBg): (String, Color, Color) = switch asrStatusName {
        case "COMPLETED", "DONE": ("Transcribed", SunboPalette.emerald, SunboPalette.emeraldSoft)
        case "PROCESSING": ("Transcribing…", SunboPalette.linkBlue, SunboPalette.linkBlueSoft)
        case "FAILED": ("ASR Failed", SunboPalette.heroCoral, SunboPalette.heroCoralSoft)
        default: ("Pending ASR", SunboPalette.amber, SunboPalette.amberSoft)
        }

        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Text("Clip #\(sequenceNumber)")
                    .font(.subheadline.weight(.bold).monospacedDigit())
                    .foregroundStyle(SunboPalette.inkPrimary)
                StatusPill(asrLabel, fg: asrFg, bg: asrBg)
                Spacer()
                Text(SunboFormatters.formatDurationMs(durationMs))
                    .font(.caption.monospacedDigit().weight(.semibold))
                    .foregroundStyle(SunboPalette.inkSecondary)
            }

            HStack(spacing: 8) {
                Text(SunboFormatters.formatTimestampShort(startTimestampMs))
                Text("• \(modeOriginLabel)")
                if let lang = language, !lang.isEmpty {
                    Text("• \(lang.uppercased())")
                }
                if let prov = asrProvider, !prov.isEmpty {
                    Text("• \(prov)")
                }
            }
            .font(.caption2)
            .foregroundStyle(SunboPalette.inkMuted)

            if let text = transcriptText, !text.isEmpty {
                Text(text)
                    .font(.subheadline)
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .textSelection(.enabled)
                    .fixedSize(horizontal: false, vertical: true)
            } else if let err = asrError, !err.isEmpty {
                Text(err)
                    .font(.caption)
                    .foregroundStyle(SunboPalette.heroCoral)
            } else {
                Text("Waiting for Sovereign Vault ASR pipeline…")
                    .font(.footnote)
                    .foregroundStyle(SunboPalette.inkMuted)
            }
        }
    }
}

private struct VaultSegmentPlaybackAccessoryView: View {
    let controller: RemoteSovereignController
    let segment: RemoteSegmentDto
    let onRequestDeleteAudio: () -> Void

    var body: some View {
        let isPlaying = controller.audioPlayer.playingSegmentId == segment.segmentId
        let isFetching = controller.fetchingAudioSegmentId == segment.segmentId

        VStack(alignment: .leading, spacing: 10) {
            if isFetching {
                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        ProgressView().controlSize(.mini)
                        Text("Streaming encrypted WAV over Bluetooth L2CAP… \(Int(controller.fetchingAudioProgress * 100))%")
                            .font(.caption.weight(.medium).monospacedDigit())
                            .foregroundStyle(SunboPalette.linkBlue)
                    }
                    ProgressView(value: Double(controller.fetchingAudioProgress))
                        .tint(SunboPalette.linkBlue)
                }
                .padding(10)
                .background(SunboPalette.linkBlueSoft.opacity(0.6))
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            } else if isPlaying {
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Image(systemName: "speaker.wave.2.fill")
                            .foregroundStyle(SunboPalette.heroCoral)
                        Text("Playing clip #\(segment.sequenceNumber)")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        Spacer()
                        Button("Stop") {
                            controller.audioPlayer.stop()
                        }
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.heroCoral)
                    }
                    ProgressView(value: Double(controller.audioPlayer.playbackProgress))
                        .tint(SunboPalette.heroCoral)
                }
                .padding(10)
                .background(SunboPalette.heroCoralSoft.opacity(0.6))
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }

            Divider()

            HStack(spacing: 10) {
                if segment.audioDeleted {
                    AudioShreddedBadge(compact: true)
                } else {
                    SoftPillButton(
                        isPlaying ? "Stop" : "Stream Over BLE",
                        systemImage: isPlaying ? "stop.fill" : "play.fill",
                        fg: isPlaying ? .white : SunboPalette.linkBlue,
                        bg: isPlaying ? SunboPalette.heroCoral : SunboPalette.linkBlueSoft,
                        border: nil,
                        disabled: isFetching || !controller.isReady
                    ) {
                        controller.togglePlayClip(segment)
                    }
                }

                Spacer()

                if !segment.audioDeleted {
                    Button {
                        controller.triggerPipeline(.retrySegmentAsr, segmentId: segment.segmentId)
                    } label: {
                        Image(systemName: "arrow.triangle.2.circlepath")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(SunboPalette.inkSecondary)
                            .padding(8)
                            .background(SunboPalette.tonalPill)
                            .clipShape(Circle())
                    }
                    .buttonStyle(.plain)
                    .disabled(!controller.isReady)
                    .accessibilityLabel("Re-transcribe clip on Sovereign Vault")

                    Button(action: onRequestDeleteAudio) {
                        Image(systemName: "trash")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(SunboPalette.heroCoral)
                            .padding(8)
                            .background(SunboPalette.heroCoralSoft)
                            .clipShape(Circle())
                    }
                    .buttonStyle(.plain)
                    .disabled(!controller.isReady)
                    .accessibilityLabel("Delete raw audio on Sovereign Vault")
                }
            }
        }
        .transaction { $0.animation = nil }
    }
}
