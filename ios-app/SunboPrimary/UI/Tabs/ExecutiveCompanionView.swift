import SunboProtocol
import SwiftUI

public enum ExecutiveCompanionSegment: String, CaseIterable, Sendable {
    case briefing = "Briefing"
    case commitments = "Commitments"
    case deals = "Deals & Risks"
    case people = "People"
}

/// Executive Chief of Staff companion sheet for iPhone:
/// displays Daily Executive Briefing, Commitments/Decisions/Questions with offline-safe mutations,
/// Investment Pipeline / Financials / Risks (strictly separating tentative claims vs verified records),
/// and People / Companies / Meeting Sessions.
public struct ExecutiveCompanionSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Bindable public var controller: RemoteSovereignController
    @State public var selectedSegment: ExecutiveCompanionSegment
    public var onAskAboutContext: (String) -> Void = { _ in }
    public var onOpenTranscript: (String) -> Void = { _ in }

    public init(
        controller: RemoteSovereignController,
        initialSegment: ExecutiveCompanionSegment = .briefing,
        onAskAboutContext: @escaping (String) -> Void = { _ in },
        onOpenTranscript: @escaping (String) -> Void = { _ in }
    ) {
        self.controller = controller
        self._selectedSegment = State(initialValue: initialSegment)
        self.onAskAboutContext = onAskAboutContext
        self.onOpenTranscript = onOpenTranscript
    }

    public var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Picker("Section", selection: $selectedSegment) {
                    ForEach(ExecutiveCompanionSegment.allCases, id: \.self) { seg in
                        Text(seg.rawValue).tag(seg)
                    }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.vertical, 10)

                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        switch selectedSegment {
                        case .briefing: briefingSection
                        case .commitments: commitmentsAndDecisionsSection
                        case .deals: dealsAndRisksSection
                        case .people: peopleAndMeetingsSection
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, 28)
                }
            }
            .background(SunboPalette.canvas.ignoresSafeArea())
            .navigationTitle("Executive Chief of Staff")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Done") { dismiss() }
                        .font(.subheadline.weight(.semibold))
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        controller.refreshDailyExecutiveBriefing()
                    } label: {
                        if controller.isGeneratingReport {
                            ProgressView().controlSize(.small)
                        } else {
                            Image(systemName: "arrow.clockwise")
                        }
                    }
                    .disabled(!controller.isReady || controller.isGeneratingReport)
                }
            }
        }
    }

    // MARK: - Briefing

    @ViewBuilder
    private var briefingSection: some View {
        let brief = controller.snapshot.dailyBriefing
        MindSurfaceCard(borderColor: SunboPalette.linkBlue.opacity(0.3)) {
            HStack {
                StarEyebrowBadge("Daily Executive Briefing")
                Spacer()
                if let b = brief, !b.dateLabel.isEmpty {
                    Text(b.dateLabel)
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            }

            if let b = brief, !b.topPriorities.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text("Top Priorities")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    ForEach(b.topPriorities) { p in
                        HStack(alignment: .top, spacing: 8) {
                            StatusPill(
                                p.categoryLabel,
                                fg: p.isUrgent ? SunboPalette.heroCoral : SunboPalette.linkBlue,
                                bg: p.isUrgent ? SunboPalette.heroCoralSoft : SunboPalette.linkBlueSoft
                            )
                            VStack(alignment: .leading, spacing: 2) {
                                Text(p.title)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                Text(p.detail)
                                    .font(.caption)
                                    .foregroundStyle(SunboPalette.inkSecondary)
                            }
                        }
                        .padding(10)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(SunboPalette.surfaceMuted)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                }
            } else if let b = brief, !b.markdownBody.isEmpty {
                MarkdownBlockText(b.markdownBody, font: .subheadline)
            } else {
                Text("No structured executive briefing mirrored yet. Run Refresh Briefing or scan past transcripts on Sovereign Vault.")
                    .font(.subheadline)
                    .foregroundStyle(SunboPalette.inkSecondary)
            }

            HStack(spacing: 8) {
                SoftPillButton("Refresh Briefing", systemImage: "sparkles", fg: .white, bg: SunboPalette.linkBlue, border: nil, disabled: !controller.isReady || controller.isGeneratingReport) {
                    controller.refreshDailyExecutiveBriefing()
                }
                SoftPillButton("Scan Transcripts", systemImage: "doc.text.magnifyingglass", disabled: !controller.isReady) {
                    controller.requestExecutiveBackfill()
                }
            }
        }

        if let b = brief {
            LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                MetricTile(value: "\(b.pendingCommitmentsCount + b.overdueCount)", label: "Open Commitments", systemImage: "handshake", tint: SunboPalette.heroCoral, tintBg: SunboPalette.heroCoralSoft)
                MetricTile(value: "\(b.unresolvedDecisionsCount)", label: "Decisions Pending", systemImage: "checklist", tint: SunboPalette.linkBlue, tintBg: SunboPalette.linkBlueSoft)
                MetricTile(value: "\(b.activeOpportunitiesCount)", label: "Active Deals", systemImage: "chart.line.uptrend.xyaxis", tint: SunboPalette.emerald, tintBg: SunboPalette.emeraldSoft)
                MetricTile(value: "\(b.emergingRisksCount)", label: "Risks Flagged", systemImage: "exclamationmark.triangle", tint: SunboPalette.amber, tintBg: SunboPalette.amberSoft)
            }
        }
    }

    // MARK: - Commitments, Decisions & Questions

    @ViewBuilder
    private var commitmentsAndDecisionsSection: some View {
        let openCommitments = controller.snapshot.commitments.filter { $0.statusName != "COMPLETED" && $0.statusName != "CANCELLED" }
        GallerySectionLabel("Commitments", subtitle: "\(openCommitments.count) open of \(controller.snapshot.commitments.count)")
        if openCommitments.isEmpty {
            MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle, padding: 14) {
                Text("No pending commitments extracted yet.")
                    .font(.footnote)
                    .foregroundStyle(SunboPalette.inkMuted)
            }
        } else {
            ForEach(openCommitments.prefix(25)) { c in
                MindSurfaceCard(padding: 14) {
                    HStack {
                        StatusPill(
                            c.statusName == "OVERDUE" ? "Overdue" : c.ownerRoleName,
                            fg: c.statusName == "OVERDUE" ? SunboPalette.heroCoral : SunboPalette.linkBlue,
                            bg: c.statusName == "OVERDUE" ? SunboPalette.heroCoralSoft : SunboPalette.linkBlueSoft
                        )
                        if let rec = c.recipientName, !rec.isEmpty {
                            Text("\(c.ownerName) → \(rec)")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkSecondary)
                                .lineLimit(1)
                        }
                        Spacer()
                        StatusPill(SunboFormatters.formatHumanEnum(c.verificationStatusName))
                    }
                    Text(c.actionText)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    if let due = c.dueLabel, !due.isEmpty {
                        Text("Due: \(due)")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(SunboPalette.amber)
                    }
                    HStack(spacing: 8) {
                        SoftPillButton("Mark Done", systemImage: "checkmark", fg: SunboPalette.emerald, bg: SunboPalette.emeraldSoft, border: nil) {
                            controller.updateCommitmentStatus(commitmentId: c.commitmentId, status: "COMPLETED")
                        }
                        if c.verificationStatusName != "USER_VERIFIED" {
                            SoftPillButton("Verify", systemImage: "checkmark.seal") {
                                controller.updateCommitmentStatus(commitmentId: c.commitmentId, status: c.statusName, verification: "USER_VERIFIED")
                            }
                        }
                        if !c.sourceTranscriptId.isEmpty {
                            SoftPillButton("Source", systemImage: "waveform") {
                                dismiss()
                                onOpenTranscript(c.sourceTranscriptId)
                            }
                        }
                    }
                }
            }
        }

        GallerySectionLabel("Decisions & Ideas", subtitle: "\(controller.snapshot.decisions.count) tracked")
        if controller.snapshot.decisions.isEmpty {
            MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle, padding: 14) {
                Text("No recorded decisions yet.")
                    .font(.footnote)
                    .foregroundStyle(SunboPalette.inkMuted)
            }
        } else {
            ForEach(controller.snapshot.decisions.prefix(20)) { d in
                MindSurfaceCard(padding: 14) {
                    HStack {
                        StatusPill("\(SunboFormatters.formatHumanEnum(d.attributionTypeName)) • \(SunboFormatters.formatHumanEnum(d.statusName))")
                        Spacer()
                        Text(SunboFormatters.formatTimestampShort(d.decidedAtMs))
                            .font(.caption2)
                            .foregroundStyle(SunboPalette.inkMuted)
                    }
                    Text(d.title.isEmpty ? d.description : d.title)
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    if !d.description.isEmpty && d.description != d.title {
                        Text(d.description)
                            .font(.caption)
                            .foregroundStyle(SunboPalette.inkSecondary)
                    }
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            SoftPillButton("Confirm Decision", systemImage: "checkmark.seal") {
                                controller.updateDecisionStatus(decisionId: d.decisionId, status: "DECIDED", attribution: "DECISION")
                            }
                            SoftPillButton("Defer", systemImage: "clock") {
                                controller.updateDecisionStatus(decisionId: d.decisionId, status: "DEFERRED", attribution: d.attributionTypeName)
                            }
                            SoftPillButton("Mark Idea", systemImage: "lightbulb") {
                                controller.updateDecisionStatus(decisionId: d.decisionId, status: "PROPOSED", attribution: "IDEA")
                            }
                        }
                    }
                }
            }
        }

        let unanswered = controller.snapshot.openQuestions.filter { !$0.isAnswered }
        if !unanswered.isEmpty {
            GallerySectionLabel("Open Questions", subtitle: "\(unanswered.count) unanswered")
            ForEach(unanswered.prefix(15)) { q in
                MindSurfaceCard(padding: 14) {
                    Text(q.questionText)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    HStack {
                        if let resp = q.responsibleName, !resp.isEmpty {
                            StatusPill("Owner: \(resp)")
                        }
                        Spacer()
                        SoftPillButton("Mark Answered", systemImage: "checkmark.circle") {
                            controller.markQuestionAnswered(questionId: q.questionId, answered: true)
                        }
                    }
                }
            }
        }
    }

    // MARK: - Deals, Financials & Risks

    @ViewBuilder
    private var dealsAndRisksSection: some View {
        GallerySectionLabel("Opportunities & Deals", subtitle: "\(controller.snapshot.opportunities.count) tracked")
        if controller.snapshot.opportunities.isEmpty {
            MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle, padding: 14) {
                Text("No investment or business opportunities recorded yet.")
                    .font(.footnote)
                    .foregroundStyle(SunboPalette.inkMuted)
            }
        } else {
            ForEach(controller.snapshot.opportunities.prefix(20)) { opp in
                let isExploratory = opp.verificationStatusName != "USER_VERIFIED" && opp.stageName != "COMMITTED"
                MindSurfaceCard(padding: 14) {
                    HStack {
                        StatusPill(
                            isExploratory ? "Exploratory • \(SunboFormatters.formatHumanEnum(opp.stageName))" : SunboFormatters.formatHumanEnum(opp.stageName),
                            fg: isExploratory ? SunboPalette.amber : SunboPalette.emerald,
                            bg: isExploratory ? SunboPalette.amberSoft : SunboPalette.emeraldSoft
                        )
                        Spacer()
                        if let val = opp.potentialValueText, !val.isEmpty {
                            Text(val)
                                .font(.caption.weight(.bold))
                                .foregroundStyle(SunboPalette.linkBlue)
                        }
                    }
                    Text(opp.title.isEmpty ? opp.description : opp.title)
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    if !opp.description.isEmpty {
                        Text(opp.description)
                            .font(.caption)
                            .foregroundStyle(SunboPalette.inkSecondary)
                    }
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            SoftPillButton("Due Diligence") {
                                controller.updateOpportunityStage(opportunityId: opp.opportunityId, stage: "DUE_DILIGENCE")
                            }
                            SoftPillButton("Committed", fg: SunboPalette.emerald, bg: SunboPalette.emeraldSoft, border: nil) {
                                controller.updateOpportunityStage(opportunityId: opp.opportunityId, stage: "COMMITTED")
                            }
                            SoftPillButton("Pass", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft, border: nil) {
                                controller.updateOpportunityStage(opportunityId: opp.opportunityId, stage: "PASSED")
                            }
                        }
                    }
                }
            }
        }

        if !controller.snapshot.financials.isEmpty {
            GallerySectionLabel("Financial Mentions", subtitle: "Exact claims preserved with verification state")
            ForEach(controller.snapshot.financials.prefix(15)) { f in
                MindSurfaceCard(padding: 14) {
                    HStack {
                        StatusPill(SunboFormatters.formatHumanEnum(f.metricTypeName), fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                        StatusPill(SunboFormatters.formatHumanEnum(f.statementKindName))
                        Spacer()
                        Text(f.rawAmountText)
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                    }
                    if !f.originalStatement.isEmpty {
                        Text("“\(f.originalStatement)”")
                            .font(.caption)
                            .foregroundStyle(SunboPalette.inkSecondary)
                    }
                }
            }
        }

        if !controller.snapshot.risks.isEmpty {
            GallerySectionLabel("Risks & Blockers", subtitle: "\(controller.snapshot.risks.count) flagged")
            ForEach(controller.snapshot.risks.prefix(15)) { r in
                MindSurfaceCard(padding: 14) {
                    HStack {
                        StatusPill(
                            r.severityName,
                            fg: (r.severityName == "CRITICAL" || r.severityName == "HIGH") ? SunboPalette.heroCoral : SunboPalette.amber,
                            bg: (r.severityName == "CRITICAL" || r.severityName == "HIGH") ? SunboPalette.heroCoralSoft : SunboPalette.amberSoft
                        )
                        if let rel = r.relatedEntityName, !rel.isEmpty {
                            Text(rel)
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkSecondary)
                        }
                    }
                    Text(r.description)
                        .font(.subheadline)
                        .foregroundStyle(SunboPalette.inkPrimary)
                }
            }
        }
    }

    // MARK: - People, Companies & Meetings

    @ViewBuilder
    private var peopleAndMeetingsSection: some View {
        let nonPrincipal = controller.snapshot.people.filter { !$0.isPrincipal }
        GallerySectionLabel("People & Relationships", subtitle: "\(nonPrincipal.count) contact(s)")
        if nonPrincipal.isEmpty {
            MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle, padding: 14) {
                Text("People identified in meetings and voice notes will appear here.")
                    .font(.footnote)
                    .foregroundStyle(SunboPalette.inkMuted)
            }
        } else {
            ForEach(nonPrincipal.prefix(25)) { p in
                MindSurfaceCard(padding: 14) {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(p.canonicalName)
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(SunboPalette.inkPrimary)
                            let roleLine = [p.designation, p.organization].filter { !$0.isEmpty }.joined(separator: " • ")
                            if !roleLine.isEmpty {
                                Text(roleLine)
                                    .font(.caption)
                                    .foregroundStyle(SunboPalette.inkSecondary)
                            }
                        }
                        Spacer()
                        if p.hasEnrolledVoice {
                            StatusPill("Voice Enrolled", fg: SunboPalette.emerald, bg: SunboPalette.emeraldSoft, systemImage: "waveform")
                        } else {
                            StatusPill("\(p.mentionCount) mention(s)")
                        }
                    }
                    SoftPillButton("Ask Sunbo about \(p.canonicalName)", systemImage: "sparkles", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft, border: nil) {
                        dismiss()
                        onAskAboutContext("What did I discuss or agree to with \(p.canonicalName)?")
                    }
                }
            }
        }

        if !controller.snapshot.companies.isEmpty {
            GallerySectionLabel("Companies", subtitle: "\(controller.snapshot.companies.count) tracked")
            ForEach(controller.snapshot.companies.prefix(15)) { c in
                MindSurfaceCard(padding: 14) {
                    HStack {
                        Text(c.canonicalName)
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        Spacer()
                        StatusPill("\(c.mentionCount) mention(s)")
                    }
                    if !c.industry.isEmpty || !c.valuationSummary.isEmpty {
                        Text([c.industry, c.valuationSummary].filter { !$0.isEmpty }.joined(separator: " • "))
                            .font(.caption)
                            .foregroundStyle(SunboPalette.inkSecondary)
                    }
                }
            }
        }

        if !controller.snapshot.conversationSessions.isEmpty {
            GallerySectionLabel("Recent Meetings & Captures", subtitle: "\(controller.snapshot.conversationSessions.count) session(s)")
            ForEach(controller.snapshot.conversationSessions.prefix(15)) { cs in
                NavigationLink {
                    SessionDetailView(controller: controller, sessionId: cs.sessionId)
                } label: {
                    MindSurfaceCard(padding: 14) {
                        HStack {
                            StatusPill(SunboFormatters.formatHumanEnum(cs.captureModeName), fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                            Spacer()
                            StatusPill("Diarization: \(SunboFormatters.formatHumanEnum(cs.diarizationStatusName))")
                        }
                        Text(cs.title.isEmpty ? "Conversation \(SunboFormatters.formatTimestampShort(cs.createdAtMs))" : cs.title)
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        if !cs.participantsCsv.isEmpty {
                            Text("Participants: \(cs.participantsCsv)")
                                .font(.caption)
                                .foregroundStyle(SunboPalette.inkSecondary)
                        }
                    }
                }
                .buttonStyle(.plain)
            }
        }
    }
}
