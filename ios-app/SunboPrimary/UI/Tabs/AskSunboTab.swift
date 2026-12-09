import SunboProtocol
import SwiftUI

/// Tab 2: Remote Ask Sunbo — real-time BLE-streamed Gemma 4 Q&A executed on the Android Sovereign Vault,
/// with interactive `[S#]` citation chips and full offline Ask history.
public struct AskSunboTab: View {
    @Bindable public var controller: RemoteSovereignController
    public let onOpenTranscript: (String) -> Void

    @State private var questionText: String = ""
    @State private var expandedAuditId: String?
    @FocusState private var composerFocused: Bool

    private let starterPrompts = [
        "What decisions did I make today?",
        "Summarize my open action items",
        "Who did I talk to this week?",
        "Remind me of any deadlines or commitments"
    ]

    public var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        headerSection

                        if !controller.isReady {
                            MindSurfaceCard(background: SunboPalette.amberSoft, borderColor: SunboPalette.amber.opacity(0.3), padding: 14) {
                                HStack(spacing: 10) {
                                    Image(systemName: "antenna.radiowaves.left.and.right.slash")
                                        .foregroundStyle(SunboPalette.amber)
                                    Text("Offline — connect to your Sovereign Vault over Bluetooth to ask live questions. Past answers remain readable below.")
                                        .font(.footnote)
                                        .foregroundStyle(SunboPalette.inkPrimary)
                                }
                            }
                        }

                        if controller.isAskingRemote {
                            streamingAnswerCard
                        } else if let latest = controller.latestAskAnswer {
                            latestAnswerCard(latest)
                        } else {
                            starterPromptsCard
                        }

                        historySection
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 10)
                    .padding(.bottom, 20)
                }
                .scrollDismissesKeyboard(.interactively)

                composerBar
            }
            .background(SunboPalette.canvas.ignoresSafeArea())
            .navigationBarTitleDisplayMode(.inline)
        }
    }

    private var headerSection: some View {
        HStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 4) {
                StarEyebrowBadge("Remote Gemma 4 on Vault")
                Text("Ask Sunbo")
                    .font(.largeTitle.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                Text("Grounded answers from your Sovereign Vault transcripts & 2nd Mind memories.")
                    .font(.footnote)
                    .foregroundStyle(SunboPalette.inkSecondary)
            }
            Spacer()
            BleStateBadge(state: controller.bleState)
        }
    }

    private var starterPromptsCard: some View {
        MindSurfaceCard {
            Text("Try asking your 2nd Mind")
                .font(.subheadline.weight(.bold))
                .foregroundStyle(SunboPalette.inkPrimary)

            VStack(spacing: 8) {
                ForEach(starterPrompts, id: \.self) { prompt in
                    Button {
                        questionText = prompt
                        submitQuestion()
                    } label: {
                        HStack {
                            Image(systemName: "sparkle")
                                .font(.caption)
                                .foregroundStyle(SunboPalette.heroCoral)
                            Text(prompt)
                                .font(.subheadline)
                                .foregroundStyle(SunboPalette.inkPrimary)
                            Spacer()
                            Image(systemName: "arrow.up.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                        .padding(12)
                        .background(SunboPalette.surfaceMuted)
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                    .buttonStyle(.plain)
                    .disabled(!controller.isReady)
                }
            }
        }
    }

    private var streamingAnswerCard: some View {
        MindSurfaceCard(borderColor: SunboPalette.heroCoral.opacity(0.4)) {
            HStack {
                HStack(spacing: 8) {
                    ProgressView()
                        .controlSize(.small)
                        .tint(SunboPalette.heroCoral)
                    Text("Gemma 4 is reasoning on Sovereign Vault…")
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(SunboPalette.heroCoral)
                }
                Spacer()
                SoftPillButton("Stop", systemImage: "stop.fill", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft, border: nil) {
                    controller.stopAskAi()
                }
            }

            if controller.streamingAskText.isEmpty {
                Text("Retrieving grounded memories & transcripts over encrypted Bluetooth…")
                    .font(.subheadline)
                    .foregroundStyle(SunboPalette.inkMuted)
            } else {
                MarkdownBlockText(controller.streamingAskText)
            }
        }
    }

    private func latestAnswerCard(_ ans: AskAnswerState) -> some View {
        MindSurfaceCard(borderColor: SunboPalette.linkBlue.opacity(0.35)) {
            HStack {
                StatusPill(
                    ans.grounded ? "Grounded Answer" : "Vault Answer",
                    fg: ans.grounded ? SunboPalette.emerald : SunboPalette.linkBlue,
                    bg: ans.grounded ? SunboPalette.emeraldSoft : SunboPalette.linkBlueSoft,
                    systemImage: "checkmark.seal.fill"
                )
                Spacer()
                Text(ans.providerUsed)
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(SunboPalette.inkMuted)
            }

            Text(ans.question)
                .font(.headline.weight(.bold))
                .foregroundStyle(SunboPalette.inkPrimary)

            MarkdownBlockText(ans.answer)

            if !ans.citedSources.isEmpty {
                Divider()
                VStack(alignment: .leading, spacing: 8) {
                    Text("Cited Sources (\(ans.citedSources.count))")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(SunboPalette.inkSecondary)

                    ForEach(ans.citedSources) { src in
                        Button {
                            if !src.transcriptId.isEmpty {
                                onOpenTranscript(src.transcriptId)
                            }
                        } label: {
                            HStack(alignment: .top, spacing: 10) {
                                Text("S\(src.sourceIndex)")
                                    .font(.caption2.weight(.bold).monospacedDigit())
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 7)
                                    .padding(.vertical, 3)
                                    .background(SunboPalette.linkBlue)
                                    .clipShape(Capsule())

                                VStack(alignment: .leading, spacing: 2) {
                                    Text(src.title.isEmpty ? "Transcript excerpt" : src.title)
                                        .font(.caption.weight(.bold))
                                        .foregroundStyle(SunboPalette.inkPrimary)
                                    Text(src.snippet)
                                        .font(.caption)
                                        .foregroundStyle(SunboPalette.inkSecondary)
                                        .lineLimit(2)
                                }
                                Spacer()
                                Image(systemName: "chevron.right")
                                    .font(.caption2)
                                    .foregroundStyle(SunboPalette.inkMuted)
                            }
                            .padding(10)
                            .background(SunboPalette.surfaceMuted)
                            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    private var historySection: some View {
        VStack(alignment: .leading, spacing: 10) {
            GallerySectionLabel("Ask History", subtitle: "Available offline on iPhone")

            if controller.snapshot.askHistory.isEmpty {
                MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle, padding: 16) {
                    Text("Your recent Q&A history with Sovereign Vault will mirror here automatically.")
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            } else {
                ForEach(controller.snapshot.askHistory) { item in
                    let isExpanded = expandedAuditId == item.queryId
                    MindSurfaceCard(padding: 14) {
                        Button {
                            withAnimation(.easeInOut(duration: 0.2)) {
                                expandedAuditId = isExpanded ? nil : item.queryId
                            }
                        } label: {
                            HStack(alignment: .top) {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(item.question)
                                        .font(.subheadline.weight(.bold))
                                        .foregroundStyle(SunboPalette.inkPrimary)
                                        .multilineTextAlignment(.leading)
                                    HStack(spacing: 8) {
                                        Text(SunboFormatters.formatTimestampShort(item.createdAtMs))
                                        Text("•")
                                        Text(item.providerUsed)
                                    }
                                    .font(.caption2)
                                    .foregroundStyle(SunboPalette.inkMuted)
                                }
                                Spacer()
                                Image(systemName: isExpanded ? "chevron.up" : "chevron.down")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(SunboPalette.inkMuted)
                            }
                        }
                        .buttonStyle(.plain)

                        if isExpanded {
                            Divider()
                            MarkdownBlockText(item.answer, font: .subheadline)
                        } else {
                            Text(item.answer)
                                .font(.footnote)
                                .foregroundStyle(SunboPalette.inkSecondary)
                                .lineLimit(2)
                        }
                    }
                }
            }
        }
    }

    private var composerBar: some View {
        HStack(alignment: .bottom, spacing: 10) {
            TextField("Ask your Sovereign Vault anything…", text: $questionText, axis: .vertical)
                .lineLimit(1...4)
                .focused($composerFocused)
                .font(.subheadline)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(SunboPalette.surface)
                .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 20, style: .continuous)
                        .stroke(SunboPalette.border, lineWidth: 1)
                )
                .onSubmit(submitQuestion)

            if controller.isAskingRemote {
                Button {
                    controller.stopAskAi()
                } label: {
                    Image(systemName: "stop.fill")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(.white)
                        .frame(width: 42, height: 42)
                        .background(SunboPalette.heroCoral)
                        .clipShape(Circle())
                }
                .buttonStyle(.plain)
            } else {
                Button(action: submitQuestion) {
                    Image(systemName: "arrow.up")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(.white)
                        .frame(width: 42, height: 42)
                        .background(canSend ? SunboPalette.heroCoral : SunboPalette.inkMuted.opacity(0.35))
                        .clipShape(Circle())
                }
                .buttonStyle(.plain)
                .disabled(!canSend)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .background(SunboPalette.canvas.opacity(0.96))
        .overlay(alignment: .top) { Divider() }
    }

    private var canSend: Bool {
        controller.isReady && !questionText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    private func submitQuestion() {
        let q = questionText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return }
        questionText = ""
        composerFocused = false
        controller.askQuestion(q)
    }
}
