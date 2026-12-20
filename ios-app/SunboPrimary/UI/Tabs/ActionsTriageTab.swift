import SwiftUI
import SunboProtocol

public enum ActionsTriageBucket: String, CaseIterable, Sendable {
    case mine = "Mine"
    case waitingOnOthers = "Others"
    case allOpen = "Open"
    case done = "Done"
}

public struct ActionsTriageTab: View {
    public let controller: RemoteSovereignController

    @State private var bucket: ActionsTriageBucket = .mine
    @State private var query: String = ""
    @State private var evidenceTarget: EvidenceLookupTarget?
    @State private var reassignTarget: RemoteCommitmentDto?
    @State private var ownerDraft: String = ""

    public init(controller: RemoteSovereignController) {
        self.controller = controller
    }

    private var filteredCommitments: [RemoteCommitmentDto] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return controller.snapshot.commitments.filter { c in
            let isDone = c.statusName == "COMPLETED" || c.statusName == "CANCELLED"
            let owner = c.ownerName.trimmingCharacters(in: .whitespacesAndNewlines)
            let isSelf = c.ownerRoleName == "PRINCIPAL" || c.ownerRoleName == "SELF"
                || owner.caseInsensitiveCompare("Principal") == .orderedSame
                || owner.caseInsensitiveCompare("Self") == .orderedSame
                || owner.caseInsensitiveCompare("Me") == .orderedSame
            let matchesBucket: Bool = switch bucket {
            case .mine: !isDone && isSelf
            case .waitingOnOthers: !isDone && !isSelf
            case .allOpen: !isDone
            case .done: isDone
            }
            guard matchesBucket else { return false }
            if q.isEmpty { return true }
            return c.actionText.lowercased().contains(q)
                || owner.lowercased().contains(q)
                || (c.dueLabel?.lowercased().contains(q) ?? false)
        }
    }

    private var filteredManualTasks: [RemoteTaskDto] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return controller.snapshot.tasks.filter { t in
            let isDone = t.statusName == "DONE" || t.statusName == "DISMISSED"
            let matchesBucket: Bool = switch bucket {
            case .mine, .allOpen: !isDone
            case .waitingOnOthers: false
            case .done: isDone
            }
            guard matchesBucket else { return false }
            if q.isEmpty { return true }
            return t.title.lowercased().contains(q) || t.notes.lowercased().contains(q)
        }
    }

    private var hasUpcomingDueItems: Bool {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let hasTask = controller.snapshot.tasks.contains { $0.statusName == "OPEN" && ($0.dueAtMs ?? 0) > nowMs }
        let hasCommit = controller.snapshot.commitments.contains {
            $0.statusName != "COMPLETED" && $0.statusName != "CANCELLED" && ($0.dueAtMs ?? 0) > nowMs
        }
        return hasTask || hasCommit
    }

    public var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                    #if os(iOS)
                    if hasUpcomingDueItems && !controller.notificationPermissionGuidance.canDeliverSystemAlerts {
                        let guidance = controller.notificationPermissionGuidance
                        let isDenied = guidance.state == .denied
                        MindSurfaceCard(
                            background: isDenied ? SunboPalette.heroCoralSoft : SunboPalette.amberSoft,
                            borderColor: (isDenied ? SunboPalette.coralAlert : SunboPalette.amber).opacity(0.25),
                            padding: 14
                        ) {
                            HStack(alignment: .center, spacing: 10) {
                                Image(systemName: isDenied ? "bell.slash.fill" : "bell.badge.fill")
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundStyle(isDenied ? SunboPalette.coralAlert : SunboPalette.amber)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(guidance.bannersDisabled ? "Task banners are turned off" : (isDenied ? "Task reminders disabled" : "Enable task reminders"))
                                        .font(SunboTypography.titleSmall)
                                        .foregroundStyle(SunboPalette.inkPrimary)
                                    Text("Get on-device alerts before meeting tasks are due.")
                                        .font(SunboTypography.labelSmall)
                                        .foregroundStyle(SunboPalette.inkSecondary)
                                }
                                Spacer()
                                if let label = guidance.primaryActionLabel, guidance.primaryAction != .none {
                                    SoftPillButton(
                                        guidance.primaryAction == .requestSystemPrompt ? "Enable" : "Settings",
                                        fg: .white,
                                        bg: isDenied ? SunboPalette.coralAlert : SunboPalette.heroCoral,
                                        border: nil
                                    ) {
                                        controller.requestOrOpenNotificationSettings()
                                    }
                                    .accessibilityLabel(label)
                                }
                            }
                        }
                    }
                    #endif

                    Picker("Bucket", selection: $bucket) {
                        ForEach(ActionsTriageBucket.allCases, id: \.self) { b in
                            Text(b.rawValue).tag(b)
                        }
                    }
                    .pickerStyle(.segmented)

                    HStack(spacing: 8) {
                        Image(systemName: "magnifyingglass")
                            .foregroundStyle(SunboPalette.inkMuted)
                        TextField("Filter commitments or owners offline…", text: $query)
                            .textFieldStyle(.plain)
                        if !query.isEmpty {
                            Button { query = "" } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .foregroundStyle(SunboPalette.inkMuted)
                            }
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 9)
                    .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))

                    if filteredCommitments.isEmpty && filteredManualTasks.isEmpty {
                        MindSurfaceCard {
                            Text("No \(bucket.rawValue.lowercased()) items right now")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkPrimary)
                            Text("Commitments extracted from meetings and promoted thoughts appear here cleanly and work 100% offline.")
                                .font(.caption)
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                    } else {
                        ForEach(filteredCommitments) { item in
                            commitmentRow(item)
                        }
                        if !filteredManualTasks.isEmpty {
                            GallerySectionLabel("Captured Tasks (\(filteredManualTasks.count))")
                            ForEach(filteredManualTasks) { task in
                                taskRow(task)
                            }
                        }
                    }
                }
                .padding(16)
            }
            .background(SunboPalette.canvas.ignoresSafeArea())
            .navigationTitle("Actions")
            .sunboInlineNavigationBar()
            .sheet(item: $evidenceTarget) { target in
                TranscriptEvidenceSheet(controller: controller, target: target)
            }
            .alert("Reassign Owner", isPresented: Binding(
                get: { reassignTarget != nil },
                set: { if !$0 { reassignTarget = nil } }
            )) {
                TextField("Owner name", text: $ownerDraft)
                Button("Assign to Self (Me)") {
                    if let c = reassignTarget {
                        controller.reassignCommitmentOwner(commitmentId: c.commitmentId, newOwner: "Principal", isSelf: true)
                    }
                    reassignTarget = nil
                }
                Button("Assign Custom") {
                    if let c = reassignTarget {
                        controller.reassignCommitmentOwner(commitmentId: c.commitmentId, newOwner: ownerDraft)
                    }
                    reassignTarget = nil
                }
                Button("Cancel", role: .cancel) { reassignTarget = nil }
            } message: {
                Text("Updates optimistically locally and queues a delta sync to the Sovereign Vault.")
            }
    }

    private func commitmentRow(_ item: RemoteCommitmentDto) -> some View {
        let done = item.statusName == "COMPLETED"
        return MindSurfaceCard {
            HStack(alignment: .top, spacing: 10) {
                Button {
                    SunboHaptics.impact(.light)
                    controller.updateCommitmentStatus(
                        commitmentId: item.commitmentId,
                        status: done ? "PENDING" : "COMPLETED"
                    )
                } label: {
                    Image(systemName: done ? "checkmark.circle.fill" : "circle")
                        .font(.title3)
                        .foregroundStyle(done ? SunboPalette.emerald : SunboPalette.inkMuted)
                }
                .buttonStyle(.plain)

                VStack(alignment: .leading, spacing: 6) {
                    Text(item.actionText)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(done ? SunboPalette.inkMuted : SunboPalette.inkPrimary)
                        .strikethrough(done)

                    HStack(spacing: 6) {
                        Button {
                            reassignTarget = item
                            ownerDraft = item.ownerName
                        } label: {
                            let label = item.ownerName.isEmpty ? SunboFormatters.formatHumanEnum(item.ownerRoleName) : item.ownerName
                            Label(label, systemImage: "person.fill")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(SunboPalette.linkBlue)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(SunboPalette.linkBlueSoft, in: Capsule())
                        }
                        .buttonStyle(.plain)

                        if let due = item.dueLabel, !due.isEmpty {
                            StatusPill(due, fg: SunboPalette.amber, bg: SunboPalette.amberSoft)
                        }
                        Spacer()
                        if !item.sourceTranscriptId.isEmpty {
                            Button {
                                evidenceTarget = EvidenceLookupTarget(
                                    transcriptId: item.sourceTranscriptId,
                                    citationLabel: SunboFormatters.formatTimestampShort(item.createdAtMs),
                                    timestampMs: item.createdAtMs
                                )
                            } label: {
                                Label("Evidence", systemImage: "quote.opening")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(SunboPalette.inkSecondary)
                                    .padding(.horizontal, 7)
                                    .padding(.vertical, 4)
                                    .background(SunboPalette.tonalPill, in: Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    if !item.sessionId.isEmpty {
                        NavigationLink {
                            SessionDetailView(controller: controller, sessionId: item.sessionId)
                        } label: {
                            let title = controller.snapshot.conversationSessions.first { $0.sessionId == item.sessionId }?.title
                            Label(title?.isEmpty == false ? title! : "Open Session", systemImage: "arrow.up.right.square")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(SunboPalette.linkBlue)
                        }
                    }
                }
            }
        }
    }

    private func taskRow(_ task: RemoteTaskDto) -> some View {
        let done = task.statusName == "DONE"
        return MindSurfaceCard {
            HStack(alignment: .top, spacing: 10) {
                Button {
                    SunboHaptics.impact(.light)
                    controller.updateTaskStatus(
                        taskId: task.taskId,
                        status: done ? "OPEN" : "DONE",
                        offerUndo: !done
                    )
                } label: {
                    Image(systemName: done ? "checkmark.circle.fill" : "circle")
                        .font(.title3)
                        .foregroundStyle(done ? SunboPalette.emerald : SunboPalette.inkMuted)
                }
                .buttonStyle(.plain)

                VStack(alignment: .leading, spacing: 4) {
                    Text(task.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(done ? SunboPalette.inkMuted : SunboPalette.inkPrimary)
                        .strikethrough(done)
                    if !task.notes.isEmpty {
                        Text(task.notes)
                            .font(.caption)
                            .foregroundStyle(SunboPalette.inkSecondary)
                            .lineLimit(2)
                    }
                    HStack {
                        PriorityBadge(priority: task.priority)
                        if let due = task.dueLabel, !due.isEmpty {
                            StatusPill(due, fg: SunboPalette.amber, bg: SunboPalette.amberSoft)
                        }
                    }
                }
            }
        }
    }
}
