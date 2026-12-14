import SwiftUI
import SunboProtocol

public struct EvidenceLookupTarget: Identifiable, Sendable, Equatable {
    public let id: String
    public let transcriptId: String
    public let citationLabel: String
    public let timestampMs: Int64?
    public let audioShredded: Bool

    public init(
        transcriptId: String,
        citationLabel: String,
        timestampMs: Int64? = nil,
        audioShredded: Bool = true
    ) {
        self.id = "\(transcriptId)-\(citationLabel)"
        self.transcriptId = transcriptId
        self.citationLabel = citationLabel
        self.timestampMs = timestampMs
        self.audioShredded = audioShredded
    }
}

public struct TranscriptEvidenceSheet: View {
    @Environment(\.dismiss) private var dismiss
    public let controller: RemoteSovereignController
    public let target: EvidenceLookupTarget

    @State private var windowLines: [RemoteTranscriptDto] = []
    @State private var isLoading: Bool = true

    public init(controller: RemoteSovereignController, target: EvidenceLookupTarget) {
        self.controller = controller
        self.target = target
    }

    public var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    HStack {
                        StatusPill(target.citationLabel, fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                        if target.audioShredded {
                            AudioShreddedBadge(compact: true)
                        }
                        Spacer()
                    }

                    if isLoading {
                        SkeletonCardPlaceholder(lineCount: 4)
                    } else if windowLines.isEmpty {
                        MindSurfaceCard {
                            Text("Synced transcript excerpt unavailable offline.")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkPrimary)
                            if controller.isReady {
                                Button("Sync Full Transcripts Now") {
                                    Task {
                                        await controller.syncDeltaNow(forceFull: false)
                                        await loadWindow()
                                    }
                                }
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(SunboPalette.linkBlue)
                            }
                        }
                    } else {
                        ForEach(windowLines) { line in
                            let isExact = line.transcriptId == target.transcriptId
                            let speaker = line.speakerLabel ?? "Speaker"
                            VStack(alignment: .leading, spacing: 6) {
                                HStack {
                                    Text(speaker)
                                        .font(.caption.weight(.bold))
                                        .foregroundStyle(SunboPalette.speakerTint(for: speaker))
                                    Text(SunboFormatters.formatTimestampShort(line.startTimeMs))
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(SunboPalette.inkMuted)
                                    Spacer()
                                    if isExact {
                                        StatusPill("Cited", fg: SunboPalette.emerald, bg: SunboPalette.emeraldSoft)
                                    }
                                }
                                Text(line.text)
                                    .font(.subheadline)
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                            .padding(12)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(
                                isExact ? SunboPalette.linkBlueSoft : SunboPalette.surface,
                                in: RoundedRectangle(cornerRadius: 14, style: .continuous)
                            )
                            .overlay(
                                RoundedRectangle(cornerRadius: 14, style: .continuous)
                                    .stroke(isExact ? SunboPalette.linkBlue.opacity(0.45) : SunboPalette.border, lineWidth: 1)
                            )
                        }
                    }
                }
                .padding(16)
            }
            .background(SunboPalette.canvas.ignoresSafeArea())
            .navigationTitle("Source Evidence")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
            .task {
                await loadWindow()
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func loadWindow() async {
        isLoading = true
        windowLines = await controller.transcriptEvidenceWindow(
            transcriptId: target.transcriptId,
            timestampMs: target.timestampMs,
            windowRadius: 2
        )
        isLoading = false
    }
}
