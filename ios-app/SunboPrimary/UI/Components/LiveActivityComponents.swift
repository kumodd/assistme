import SunboProtocol
import SwiftUI

/// Live transparency card shown while Ask Sunbo checks/loads models, searches Vault,
/// runs tools, thinks (real token counts & elapsed time only — never fabricated CoT),
/// or streams tokens. Also handles error recovery cleanly.
public struct LiveAskActivityCard: View {
    public let activity: LiveAskActivityState
    public let streamingText: String
    public let partialInterrupted: Bool
    public let onStop: () -> Void
    public let onRetry: () -> Void
    public let onOpenModels: () -> Void

    private let stepLabels = ["Model", "Vault", "Reason", "Answer"]

    public init(
        activity: LiveAskActivityState,
        streamingText: String,
        partialInterrupted: Bool,
        onStop: @escaping () -> Void,
        onRetry: @escaping () -> Void,
        onOpenModels: @escaping () -> Void
    ) {
        self.activity = activity
        self.streamingText = streamingText
        self.partialInterrupted = partialInterrupted
        self.onStop = onStop
        self.onRetry = onRetry
        self.onOpenModels = onOpenModels
    }

    public var body: some View {
        TimelineView(.periodic(from: .now, by: 1.0)) { context in
            let elapsedSec = max(0, Int(context.date.timeIntervalSince(activity.startedAt)))
            let isError = activity.phase == .failed
            let accent = isError || partialInterrupted ? SunboPalette.amber : SunboPalette.heroCoral

            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 8) {
                    if isError {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(SunboPalette.heroCoral)
                    } else if activity.phase.isActive {
                        ProgressView()
                            .controlSize(.mini)
                            .tint(accent)
                    } else {
                        Circle()
                            .fill(accent)
                            .frame(width: 7, height: 7)
                    }

                    Text(headerText)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(isError ? SunboPalette.heroCoral : SunboPalette.inkPrimary)
                        .lineLimit(1)

                    Spacer()

                    if activity.phase.isActive {
                        Text(formatElapsed(elapsedSec))
                            .font(.caption2.monospacedDigit().weight(.semibold))
                            .foregroundStyle(SunboPalette.inkMuted)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 3)
                            .background(SunboPalette.surfaceMuted, in: Capsule())

                        Button("Stop", action: onStop)
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(SunboPalette.heroCoral)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3)
                            .background(SunboPalette.heroCoralSoft, in: Capsule())
                            .buttonStyle(.plain)
                    }
                }

                // 4-step progress strip
                if !isError {
                    HStack(spacing: 6) {
                        ForEach(Array(stepLabels.enumerated()), id: \.offset) { idx, label in
                            let current = activity.phase.stepIndex
                            let done = idx < current
                            let active = idx == current && activity.phase.isActive
                            VStack(spacing: 4) {
                                Capsule()
                                    .fill(done ? SunboPalette.emerald : (active ? SunboPalette.heroCoral : SunboPalette.border))
                                    .frame(height: 3)
                                Text(label)
                                    .font(.system(size: 10, weight: active || done ? .semibold : .regular))
                                    .foregroundStyle(active ? SunboPalette.inkPrimary : (done ? SunboPalette.emerald : SunboPalette.inkMuted))
                            }
                            .frame(maxWidth: .infinity)
                        }
                    }
                }

                // Real telemetry chips (model, tool, thinking tokens/duration)
                if hasTelemetryChips {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            if let modelId = activity.activeModelId, !modelId.isEmpty {
                                StatusPill(modelId, fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft, systemImage: "cpu")
                            }
                            if let tool = activity.activeToolName, !tool.isEmpty {
                                StatusPill(SunboFormatters.formatHumanEnum(tool), fg: SunboPalette.emerald, bg: SunboPalette.emeraldSoft, systemImage: "wrench.and.screwdriver")
                            }
                            if activity.thinkingTokens > 0 || activity.thinkingDurationMs > 0 {
                                let sec = Double(activity.thinkingDurationMs) / 1000.0
                                let label = activity.thinkingTokens > 0
                                    ? String(format: "Thought %d tok · %.1fs", activity.thinkingTokens, sec)
                                    : String(format: "Reasoning %.1fs", sec)
                                StatusPill(label, fg: SunboPalette.amber, bg: SunboPalette.amberSoft, systemImage: "brain")
                            }
                        }
                    }
                }

                if isError, let err = activity.errorMessage, !err.isEmpty {
                    Text(err)
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkSecondary)

                    HStack(spacing: 8) {
                        SoftPillButton("Retry", systemImage: "arrow.clockwise", fg: .white, bg: SunboPalette.linkBlue, border: nil) {
                            onRetry()
                        }
                        SoftPillButton("Check Models", systemImage: "cpu") {
                            onOpenModels()
                        }
                    }
                } else if streamingText.isEmpty {
                    VStack(alignment: .leading, spacing: 7) {
                        SkeletonBlock(height: 12, widthFraction: 0.90)
                        SkeletonBlock(height: 12, widthFraction: 0.72)
                        SkeletonBlock(height: 12, widthFraction: 0.48)
                    }

                    if elapsedSec >= 8 && activity.phase.isActive {
                        Text(reassuranceHint(for: activity.phase))
                            .font(.caption2)
                            .foregroundStyle(SunboPalette.inkMuted)
                    }
                } else {
                    MarkdownBlockText(streamingText)
                }
            }
            .padding(14)
            .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .stroke(isError ? SunboPalette.heroCoral.opacity(0.45) : SunboPalette.border, lineWidth: 1)
            )
        }
    }

    private var headerText: String {
        if partialInterrupted { return "Connection dropped — partial reply preserved" }
        if !activity.detail.isEmpty { return activity.detail }
        return activity.phase.title
    }

    private var hasTelemetryChips: Bool {
        (activity.activeModelId?.isEmpty == false) ||
        (activity.activeToolName?.isEmpty == false) ||
        activity.thinkingTokens > 0 ||
        activity.thinkingDurationMs > 0
    }

    private func formatElapsed(_ seconds: Int) -> String {
        let m = seconds / 60
        let s = seconds % 60
        return String(format: "%d:%02d", m, s)
    }

    private func reassuranceHint(for phase: CompanionActivityPhase) -> String {
        switch phase {
        case .loadingModel:
            return "Cold-loading a local model on Android CPU/GPU typically takes 15–35s once per session."
        case .downloadingModel:
            return "Downloading directly to Sovereign Vault over HTTPS — stays offline afterward."
        case .thinking:
            return "Reasoning locally on Sovereign Vault. Internal chain-of-thought stays private."
        default:
            return "Processing locally on Sovereign Vault — takes longer on battery-friendly CPU models. You can Stop anytime."
        }
    }
}

/// Compact pill bar displaying strictly real execution telemetry under a completed answer.
public struct CompletedTurnMetadataBar: View {
    public let turn: AskAnswerState

    public init(turn: AskAnswerState) {
        self.turn = turn
    }

    public var body: some View {
        let showModel = turn.activeModelId?.isEmpty == false
        let showThinking = turn.thinkingTokens > 0 || turn.thinkingDurationMs > 0
        let showElapsed = turn.elapsedMs > 0

        if showModel || showThinking || showElapsed {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    if let model = turn.activeModelId, !model.isEmpty {
                        StatusPill(model, fg: SunboPalette.inkSecondary, bg: SunboPalette.surfaceMuted, systemImage: "cpu")
                    }
                    if showThinking {
                        let sec = Double(turn.thinkingDurationMs) / 1000.0
                        let text = turn.thinkingTokens > 0
                            ? String(format: "Thought %d tok (%.1fs)", turn.thinkingTokens, sec)
                            : String(format: "Reasoned %.1fs", sec)
                        StatusPill(text, fg: SunboPalette.amber, bg: SunboPalette.amberSoft, systemImage: "brain")
                    }
                    if showElapsed {
                        let sec = Double(turn.elapsedMs) / 1000.0
                        StatusPill(String(format: "%.1fs", sec), fg: SunboPalette.inkMuted, bg: SunboPalette.surfaceMuted, systemImage: "clock")
                    }
                }
            }
        }
    }
}

/// Subtle banner surfaced at the top of the workspace for active background downloads or Tier 2 sync.
public struct BackgroundOperationsBanner: View {
    @Bindable public var controller: RemoteSovereignController
    public let onOpenSettings: () -> Void

    public init(controller: RemoteSovereignController, onOpenSettings: @escaping () -> Void) {
        self.controller = controller
        self.onOpenSettings = onOpenSettings
    }

    public var body: some View {
        let activeDownloads = controller.modelsState?.models.filter {
            let st = $0.downloadState.uppercased()
            return st == "DOWNLOADING" || st == "QUEUED" || st == "PREPARING" || st == "VERIFYING"
        } ?? []

        if let dl = activeDownloads.first {
            let pct = Int((dl.downloadProgress * 100).rounded())
            Button(action: onOpenSettings) {
                HStack(spacing: 8) {
                    ProgressView(value: Double(dl.downloadProgress))
                        .frame(width: 48)
                        .tint(SunboPalette.linkBlue)
                    Text("Downloading \(dl.displayName) (\(pct)%)")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .lineLimit(1)
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.caption2)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 6)
                .background(SunboPalette.linkBlueSoft)
            }
            .buttonStyle(.plain)
        } else if controller.isSyncingTier2Transcripts {
            HStack(spacing: 8) {
                ProgressView()
                    .controlSize(.mini)
                Text("Syncing transcripts in background…")
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(SunboPalette.inkSecondary)
                Spacer()
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 5)
            .background(SunboPalette.surfaceMuted)
        }
    }
}

/// Interactive sheet presented when Ask Sunbo detects a missing, unloading, or downloading model.
public struct ModelReadinessSheet: View {
    @Bindable public var controller: RemoteSovereignController
    public let request: PendingModelReadinessRequest
    public let onDismiss: () -> Void
    public let onOpenSettings: () -> Void

    public init(
        controller: RemoteSovereignController,
        request: PendingModelReadinessRequest,
        onDismiss: @escaping () -> Void,
        onOpenSettings: @escaping () -> Void
    ) {
        self.controller = controller
        self.request = request
        self.onDismiss = onDismiss
        self.onOpenSettings = onOpenSettings
    }

    public var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle) {
                        HStack {
                            StatusPill(request.decision.taskProfile.displayName, fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft, systemImage: "sparkles")
                            Spacer()
                            if let station = controller.modelStation {
                                StatusPill(station.capacitySummaryLabel, fg: SunboPalette.inkSecondary, bg: SunboPalette.surface, systemImage: "memorychip")
                            } else if let ram = controller.modelsState?.detectedRamGb, ram > 0 {
                                StatusPill(String(format: "%.1f GB RAM", ram), fg: SunboPalette.inkSecondary, bg: SunboPalette.surface, systemImage: "memorychip")
                            }
                        }
                        Text("\"\(request.question)\"")
                            .font(SunboTypography.bodyMedium)
                            .foregroundStyle(SunboPalette.inkPrimary)
                            .lineLimit(3)
                    }

                    contentForDecision
                }
                .padding(16)
            }
            .background(SunboPalette.canvas.ignoresSafeArea())
            .navigationTitle("Local Model Check")
            .sunboInlineNavigationBar()
            .toolbar {
                ToolbarItem(placement: .sunboLeading) {
                    Button("Close", action: onDismiss)
                }
                ToolbarItem(placement: .sunboTrailing) {
                    Button("All Models") {
                        onDismiss()
                        onOpenSettings()
                    }
                    .font(.subheadline.weight(.semibold))
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    @ViewBuilder
    private var contentForDecision: some View {
        switch request.decision {
        case .downloadedNotLoaded(let model, _, let rationale, let loadError):
            MindSurfaceCard {
                Text(model.displayName)
                    .font(.headline.weight(.bold))
                Text(rationale)
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkSecondary)

                if let err = loadError, !err.isEmpty {
                    Text(err)
                        .font(.caption)
                        .foregroundStyle(SunboPalette.heroCoral)
                        .padding(10)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(SunboPalette.heroCoralSoft, in: RoundedRectangle(cornerRadius: 10))
                }

                SoftPillButton("Load & Ask", systemImage: "bolt.fill", fg: .white, bg: SunboPalette.linkBlue, border: nil, fullWidth: true) {
                    controller.confirmLoadModelForPendingAsk(request, model: model)
                }
            }

        case .downloading(let model, _, let progress, let rationale):
            let liveModel = controller.modelsState?.models.first(where: { $0.modelId == model.modelId }) ?? model
            let pct = Int((max(progress, liveModel.downloadProgress) * 100).rounded())
            MindSurfaceCard {
                Text("Downloading \(liveModel.displayName)")
                    .font(.headline.weight(.bold))
                Text(rationale)
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkSecondary)
                ProgressView(value: Double(max(progress, liveModel.downloadProgress)))
                    .tint(SunboPalette.linkBlue)
                Text("\(pct)% complete • Will auto-load & ask when finished")
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(SunboPalette.inkMuted)
                SoftPillButton("Cancel Download", systemImage: "xmark.circle", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft, border: nil, fullWidth: true) {
                    controller.cancelRemoteDownload(liveModel.modelId)
                    onDismiss()
                }
            }

        case .notDownloaded(let recommended, let alternatives, _, let rationale):
            if let rec = recommended {
                let liveRec = controller.modelsState?.models.first(where: { $0.modelId == rec.modelId }) ?? rec
                let isDl = request.isWaitingForDownload || liveRec.downloadState.uppercased() == "DOWNLOADING"
                MindSurfaceCard {
                    HStack {
                        Text(liveRec.displayName)
                            .font(.headline.weight(.bold))
                        Spacer()
                        StatusPill("Recommended", fg: SunboPalette.emerald, bg: SunboPalette.emeraldSoft)
                    }
                    Text(rationale)
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkSecondary)

                    HStack(spacing: 8) {
                        StatusPill("~\(liveRec.approxDownloadMb) MB", fg: SunboPalette.inkSecondary, bg: SunboPalette.surfaceMuted, systemImage: "arrow.down.circle")
                        if liveRec.supportsThinking {
                            StatusPill("Supports Thinking", fg: SunboPalette.amber, bg: SunboPalette.amberSoft, systemImage: "brain")
                        }
                    }

                    if isDl {
                        let pct = Int((liveRec.downloadProgress * 100).rounded())
                        ProgressView(value: Double(liveRec.downloadProgress))
                            .tint(SunboPalette.linkBlue)
                        Text("Downloading on Vault… \(pct)% (auto-loads when ready)")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(SunboPalette.inkMuted)
                    } else {
                        SoftPillButton("Download & Ask", systemImage: "arrow.down.circle.fill", fg: .white, bg: SunboPalette.linkBlue, border: nil, fullWidth: true) {
                            controller.confirmDownloadModelForPendingAsk(request, model: liveRec)
                        }
                    }
                }
            }

            if !alternatives.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text("Other Models")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.inkMuted)
                    ForEach(alternatives.prefix(3), id: \.modelId) { alt in
                        MindSurfaceCard(padding: 12) {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(alt.displayName)
                                        .font(.subheadline.weight(.semibold))
                                    Text("~\(alt.approxDownloadMb) MB • \(alt.supportsThinking ? "Thinking" : "Standard")")
                                        .font(.caption2)
                                        .foregroundStyle(SunboPalette.inkMuted)
                                }
                                Spacer()
                                SoftPillButton(alt.isPresent ? "Load" : "Download") {
                                    if alt.isPresent {
                                        controller.confirmLoadModelForPendingAsk(request, model: alt)
                                    } else {
                                        controller.confirmDownloadModelForPendingAsk(request, model: alt)
                                    }
                                }
                            }
                        }
                    }
                }
            }

        case .offline(_, let reason):
            MindSurfaceCard {
                Text("Vault Offline")
                    .font(.headline.weight(.bold))
                Text(reason)
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkSecondary)
                SoftPillButton("Reconnect", systemImage: "dot.radiowaves.left.and.right", fg: .white, bg: SunboPalette.linkBlue, border: nil, fullWidth: true) {
                    controller.connectNow()
                    onDismiss()
                }
            }

        case .readyLoaded(let model, _, let rationale, _):
            MindSurfaceCard {
                Text("\(model.displayName) Ready")
                    .font(.headline.weight(.bold))
                Text(rationale)
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkSecondary)
                SoftPillButton("Ask Now", systemImage: "arrow.up.circle.fill", fg: .white, bg: SunboPalette.linkBlue, border: nil, fullWidth: true) {
                    onDismiss()
                    controller.askSessionQuestion(sessionId: request.sessionId, question: request.question, extraInstruction: request.extraInstruction)
                }
            }
        }
    }
}

/// Compact Model Station strip displaying Text (LLM), Speech (ASR), and Search (Emb) readiness,
/// a 1-click "Load All Models" button (Text first) when each category has 1 downloaded model,
/// and RAM/storage-capacity-aware download suggestions when missing.
public struct VaultModelStationStrip: View {
    @Bindable public var controller: RemoteSovereignController
    public let onOpenModels: () -> Void

    public init(controller: RemoteSovereignController, onOpenModels: @escaping () -> Void) {
        self.controller = controller
        self.onOpenModels = onOpenModels
    }

    public var body: some View {
        if controller.isReady, let station = controller.modelStation {
            VStack(alignment: .leading, spacing: 6) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(station.categories) { cat in
                            categoryPill(cat)
                        }

                        if controller.isLoadingAllModels {
                            HStack(spacing: 5) {
                                ProgressView()
                                    .controlSize(.mini)
                                    .tint(SunboPalette.linkBlue)
                                Text(controller.loadingAllProgressLabel ?? "Loading…")
                                    .font(SunboTypography.labelSmall.weight(.semibold))
                                    .foregroundStyle(SunboPalette.linkBlue)
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 4)
                            .background(SunboPalette.linkBlueSoft, in: Capsule())
                        } else if station.allCoreLoaded {
                            StatusPill("All Loaded", fg: SunboPalette.emerald, bg: SunboPalette.emeraldSoft, systemImage: "checkmark.circle.fill")
                        } else if station.canOneClickLoadAll {
                            Button {
                                controller.loadAllDownloadedModelsTextFirst()
                            } label: {
                                Label("Load All Models", systemImage: "play.fill")
                                    .font(SunboTypography.labelSmall.weight(.semibold))
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 4)
                                    .background(SunboPalette.heroCoral, in: Capsule())
                            }
                            .buttonStyle(.plain)
                            .help("Loads Text model first, then Speech & Search models")
                        } else if !station.unloadedDownloadedModelsTextFirst.isEmpty {
                            if let textModel = station.unloadedDownloadedModelsTextFirst.first(where: { $0.categoryName.uppercased() == "LLM" }) {
                                Button {
                                    controller.loadRemoteModel(textModel.modelId, categoryName: textModel.categoryName)
                                } label: {
                                    Label("Load Text", systemImage: "play.fill")
                                        .font(SunboTypography.labelSmall.weight(.semibold))
                                        .foregroundStyle(.white)
                                        .padding(.horizontal, 9)
                                        .padding(.vertical, 4)
                                        .background(SunboPalette.heroCoral, in: Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                            Button("Choose Models", action: onOpenModels)
                                .font(SunboTypography.labelSmall.weight(.semibold))
                                .foregroundStyle(SunboPalette.linkBlue)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 4)
                                .background(SunboPalette.linkBlueSoft, in: Capsule())
                                .buttonStyle(.plain)
                        } else {
                            Button("Manage Models", action: onOpenModels)
                                .font(SunboTypography.labelSmall.weight(.semibold))
                                .foregroundStyle(SunboPalette.linkBlue)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 4)
                                .background(SunboPalette.linkBlueSoft, in: Capsule())
                                .buttonStyle(.plain)
                        }
                    }
                }

                if let missingText = station.missingCategories.first(where: { $0.categoryName == "LLM" }),
                   let rec = missingText.recommendedDownload,
                   !missingText.isDownloading {
                    HStack(spacing: 8) {
                        Image(systemName: "arrow.down.circle.fill")
                            .font(.system(size: 11.5))
                            .foregroundStyle(SunboPalette.amber)
                        Text("Suggested for \(station.capacitySummaryLabel): \(rec.displayName) (~\(rec.approxDownloadMb) MB)")
                            .font(SunboTypography.labelSmall)
                            .foregroundStyle(SunboPalette.inkSecondary)
                            .lineLimit(1)
                        Spacer()
                        Button("Download") {
                            controller.downloadRemoteModel(rec.modelId)
                        }
                        .font(SunboTypography.labelSmall.weight(.semibold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(SunboPalette.linkBlue, in: Capsule())
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 7)
            .background(SunboPalette.surfaceMuted)
            .overlay(alignment: .bottom) {
                Rectangle()
                    .fill(SunboPalette.border)
                    .frame(height: 1)
            }
        }
    }

    private func categoryPill(_ cat: ModelCategoryStation) -> some View {
        let dotColor: Color
        let fg: Color
        let bg: Color
        let suffix: String
        if cat.isDownloading {
            dotColor = SunboPalette.linkBlue
            fg = SunboPalette.linkBlue
            bg = SunboPalette.linkBlueSoft
            suffix = "\(Int((cat.downloadProgress * 100).rounded()))%"
        } else if cat.isLoaded {
            dotColor = SunboPalette.emerald
            fg = SunboPalette.emerald
            bg = SunboPalette.emeraldSoft
            suffix = "Loaded"
        } else if cat.isDownloaded {
            dotColor = SunboPalette.amber
            fg = SunboPalette.amber
            bg = SunboPalette.amberSoft
            suffix = cat.hasSingleDownload ? "Ready" : "\(cat.downloadedModels.count) ready"
        } else {
            dotColor = SunboPalette.inkMuted
            fg = SunboPalette.inkMuted
            bg = SunboPalette.surface
            suffix = "Missing"
        }
        return HStack(spacing: 4) {
            Circle().fill(dotColor).frame(width: 6, height: 6)
            Text("\(cat.displayLabel): \(suffix)")
                .font(SunboTypography.labelSmall.weight(.medium))
                .foregroundStyle(fg)
                .lineLimit(1)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 3)
        .background(bg, in: Capsule())
        .overlay(Capsule().stroke(SunboPalette.borderSubtle, lineWidth: 1))
    }
}
