import Charts
import SunboProtocol
import SwiftUI
import UIKit

public enum SecondMindSegment: String, CaseIterable, Sendable {
    case vault = "Vault"
    case insights = "Insights"
    case digests = "Digests"
    case tasks = "Tasks"
}

private struct MemorySectionGroup: Identifiable {
    let id: String
    let title: String
    let items: [RemoteMemoryDto]
}

private struct TaskSectionGroup: Identifiable {
    let id: String
    let title: String
    let items: [RemoteTaskDto]
}

/// Tab 3: Complete executive 2nd Mind Hub mirroring Sovereign Vault memories, Entity Dossiers,
/// Attention-first Insights, 4-type Digests with interactive Decisions & Action Items, and triaged Tasks.
public struct SecondMindHubTab: View {
    @Bindable public var controller: RemoteSovereignController
    @Binding public var selectedSegment: SecondMindSegment
    public let onOpenTranscript: (String) -> Void
    public let onOpenCaptureSheet: () -> Void
    public var onAskAboutContext: (String) -> Void = { _ in }
    public var onOpenSettings: () -> Void = {}

    @State private var editingMemory: RemoteMemoryDto?
    @State private var deletingMemory: RemoteMemoryDto?
    @State private var readingSummary: RemoteSummaryDto?
    @State private var taskFilter: String = "OPEN"
    @State private var taskSearchQuery: String = ""
    @State private var showCreateTaskSheet = false
    @State private var editingTask: RemoteTaskDto?
    @State private var executiveSheetSegment: ExecutiveCompanionSegment? = nil

    public init(
        controller: RemoteSovereignController,
        selectedSegment: Binding<SecondMindSegment>,
        onOpenTranscript: @escaping (String) -> Void,
        onOpenCaptureSheet: @escaping () -> Void,
        onAskAboutContext: @escaping (String) -> Void = { _ in },
        onOpenSettings: @escaping () -> Void = {}
    ) {
        self.controller = controller
        self._selectedSegment = selectedSegment
        self.onOpenTranscript = onOpenTranscript
        self.onOpenCaptureSheet = onOpenCaptureSheet
        self.onAskAboutContext = onAskAboutContext
        self.onOpenSettings = onOpenSettings
    }

    private var spokenTranscriptIds: Set<String> {
        Set(
            controller.snapshot.segmentsWithTranscripts
                .filter { $0.segment.sessionId != "manual_notes" }
                .compactMap { $0.transcript?.transcriptId }
        )
    }

    public var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            StarEyebrowBadge("Mirrored 2nd Mind")
                            Text("2nd Mind")
                                .font(.largeTitle.weight(.bold))
                                .foregroundStyle(SunboPalette.inkPrimary)
                        }
                        Spacer()
                        HStack(spacing: 8) {
                            SoftPillButton(
                                selectedSegment == .tasks ? "New Task" : "Capture",
                                systemImage: "plus",
                                fg: .white,
                                bg: SunboPalette.heroCoral,
                                border: nil
                            ) {
                                if selectedSegment == .tasks {
                                    showCreateTaskSheet = true
                                } else {
                                    onOpenCaptureSheet()
                                }
                            }
                            Button(action: onOpenSettings) {
                                Image(systemName: "gearshape.fill")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                    .frame(width: 34, height: 34)
                                    .background(SunboPalette.surface)
                                    .clipShape(Circle())
                                    .overlay(Circle().stroke(SunboPalette.border, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Settings")
                        }
                    }

                    Picker("Section", selection: $selectedSegment) {
                        ForEach(SecondMindSegment.allCases, id: \.self) { seg in
                            Text(seg.rawValue).tag(seg)
                        }
                    }
                    .pickerStyle(.segmented)

                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            SoftPillButton("Briefing", systemImage: "doc.plaintext", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft, border: nil) {
                                executiveSheetSegment = .briefing
                            }
                            SoftPillButton("Commitments (\(controller.snapshot.commitments.filter { $0.statusName != "COMPLETED" }.count))", systemImage: "checklist") {
                                executiveSheetSegment = .commitments
                            }
                            SoftPillButton("Deals (\(controller.snapshot.opportunities.count))", systemImage: "chart.line.uptrend.xyaxis") {
                                executiveSheetSegment = .deals
                            }
                            SoftPillButton("People (\(controller.snapshot.people.filter { !$0.isPrincipal }.count))", systemImage: "person.2") {
                                executiveSheetSegment = .people
                            }
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 10)
                .padding(.bottom, 10)

                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        switch selectedSegment {
                        case .vault: vaultSegmentView
                        case .insights: insightsSegmentView
                        case .digests: digestsSegmentView
                        case .tasks: tasksSegmentView
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, 28)
                }
                .refreshable {
                    await controller.flushOutboxQueue()
                    await controller.syncDeltaNow(forceFull: false)
                }
            }
            .background(SunboPalette.canvas.ignoresSafeArea())
            .navigationBarTitleDisplayMode(.inline)
            .sheet(item: $editingMemory) { mem in
                EditMemorySheet(memory: mem) { title, content, cat in
                    controller.editMemory(memoryId: mem.memoryId, title: title, content: content, category: cat)
                }
            }
            .sheet(isPresented: Binding(
                get: { executiveSheetSegment != nil },
                set: { if !$0 { executiveSheetSegment = nil } }
            )) {
                ExecutiveCompanionSheet(
                    controller: controller,
                    initialSegment: executiveSheetSegment ?? .briefing,
                    onAskAboutContext: { prompt in
                        onAskAboutContext(prompt)
                    },
                    onOpenTranscript: { tid in
                        onOpenTranscript(tid)
                    }
                )
            }
            .alert("Delete Memory Permanently?", isPresented: Binding(
                get: { deletingMemory != nil },
                set: { if !$0 { deletingMemory = nil } }
            )) {
                Button("Delete Permanently", role: .destructive) {
                    if let mem = deletingMemory {
                        controller.deleteMemoryPermanently(mem.memoryId)
                    }
                    deletingMemory = nil
                }
                Button("Cancel", role: .cancel) { deletingMemory = nil }
            } message: {
                Text("This permanently deletes the memory on your Sovereign Vault and cannot be undone.")
            }
            .sheet(item: $readingSummary) { summary in
                SummaryReaderSheet(
                    summary: summary,
                    onPinDecision: { dec in
                        controller.captureManualMemory(
                            title: String(dec.prefix(58)),
                            content: dec,
                            category: "DECISION",
                            pinned: true,
                            createTask: false
                        )
                    },
                    onCreateTask: { act in
                        controller.createManualTask(
                            title: String(act.prefix(96)),
                            notes: "From Sunbo Digest",
                            dueLabel: nil,
                            priority: 1
                        )
                        controller.showNotice("Added to Open Tasks.")
                    }
                )
            }
            .sheet(isPresented: $showCreateTaskSheet) {
                TaskEditorSheet(existing: nil) { title, notes, due, priority in
                    controller.createManualTask(title: title, notes: notes, dueLabel: due, priority: priority)
                }
            }
            .sheet(item: $editingTask) { task in
                TaskEditorSheet(existing: task) { title, notes, due, priority in
                    controller.editTask(task, title: title, notes: notes, dueLabel: due, priority: priority)
                }
            }
        }
    }

    // MARK: - 1. Vault Segment

    private var groupedMemories: [MemorySectionGroup] {
        var order: [String] = []
        var buckets: [String: [RemoteMemoryDto]] = [:]
        for mem in controller.filteredMemories {
            let bucket: String
            if mem.memoryId == controller.highlightedMemoryId {
                bucket = "Cited Source"
            } else if mem.isPinned && controller.memoryVaultFilter == .active {
                bucket = "Pinned"
            } else {
                bucket = SunboFormatters.temporalBucketTitle(mem.sourceTimestampMs)
            }
            if buckets[bucket] == nil {
                order.append(bucket)
                buckets[bucket] = []
            }
            buckets[bucket]?.append(mem)
        }
        return order.map { key in
            MemorySectionGroup(id: key, title: key, items: buckets[key] ?? [])
        }
    }

    private var pendingExtractionCount: Int {
        controller.snapshot.segmentsWithTranscripts.filter {
            $0.transcript?.memoryExtractionStatusName == "PENDING"
        }.count
    }

    private var failedExtractionCount: Int {
        controller.snapshot.segmentsWithTranscripts.filter {
            $0.transcript?.memoryExtractionStatusName == "FAILED"
        }.count
    }

    private var vaultSegmentView: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(SunboPalette.inkMuted)
                TextField("Search memories, decisions, people…", text: $controller.memorySearchQuery)
                    .font(.subheadline)
                if !controller.memorySearchQuery.isEmpty {
                    Button { controller.memorySearchQuery = "" } label: {
                        Image(systemName: "xmark.circle.fill").foregroundStyle(SunboPalette.inkMuted)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .background(SunboPalette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))

            // Active / Pinned / Archived pills + Pipeline extraction controls
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(MemoryVaultFilter.allCases, id: \.self) { f in
                        let selected = controller.memoryVaultFilter == f
                        SoftPillButton(
                            f.rawValue,
                            fg: selected ? .white : SunboPalette.inkSecondary,
                            bg: selected ? SunboPalette.inkPrimary : SunboPalette.surface,
                            border: selected ? nil : SunboPalette.border
                        ) {
                            controller.memoryVaultFilter = f
                        }
                    }

                    if controller.highlightedMemoryId != nil {
                        SoftPillButton("Clear Highlight", systemImage: "xmark.circle") {
                            controller.highlightedMemoryId = nil
                        }
                    }

                    SecondMindExtractActionsView(
                        controller: controller,
                        pendingExtractionCount: pendingExtractionCount,
                        failedExtractionCount: failedExtractionCount
                    )
                }
            }

            // Category chips
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    categoryChip(title: "All Categories", value: nil)
                    ForEach(SunboFormatters.canonicalMemoryCategories, id: \.self) { catName in
                        categoryChip(title: SunboFormatters.formatHumanEnum(catName), value: catName)
                    }
                }
            }

            // Executive Counterparty / Project Dossier Card
            if let ent = controller.selectedEntityFilter {
                entityDossierCard(ent)
            }

            if controller.filteredMemories.isEmpty {
                MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle) {
                    Text("No memories match this filter yet. Tap + Capture to add a thought or speak near your Sovereign Vault.")
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.inkMuted)
                    if controller.selectedMemoryCategory != nil || controller.selectedEntityFilter != nil || !controller.memorySearchQuery.isEmpty {
                        SoftPillButton("Clear Filters") {
                            controller.memorySearchQuery = ""
                            controller.selectedMemoryCategory = nil
                            controller.selectedEntityFilter = nil
                        }
                    }
                }
            } else {
                LazyVStack(alignment: .leading, spacing: 12) {
                    ForEach(groupedMemories) { section in
                        GallerySectionLabel("\(section.title) (\(section.items.count))")
                        ForEach(section.items) { memory in
                            memoryCard(memory)
                        }
                    }
                }
            }
        }
    }

    private func entityDossierCard(_ entityName: String) -> some View {
        let node = controller.snapshot.topEntities.first { $0.name.caseInsensitiveCompare(entityName) == .orderedSame }
        let typeLabel = SunboFormatters.formatHumanEnum(node?.entityTypeName ?? "ENTITY")
        let openCommitments = controller.snapshot.tasks.filter { t in
            t.statusName == "OPEN" &&
                (t.title.localizedCaseInsensitiveContains(entityName) || t.notes.localizedCaseInsensitiveContains(entityName))
        }.count
        let decisionsCount = controller.filteredMemories.filter { $0.categoryName == "DECISION" }.count

        return MindSurfaceCard(borderColor: SunboPalette.linkBlue.opacity(0.45)) {
            HStack {
                StatusPill("\(typeLabel) Dossier", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft, systemImage: "person.text.rectangle")
                Spacer()
                Button("Close") {
                    controller.selectedEntityFilter = nil
                }
                .font(.caption.weight(.semibold))
                .foregroundStyle(SunboPalette.inkMuted)
            }
            Text(entityName)
                .font(.title3.weight(.bold))
                .foregroundStyle(SunboPalette.inkPrimary)
            Text("\(controller.filteredMemories.count) mention(s) • \(openCommitments) open commitment(s) • \(decisionsCount) decision(s)")
                .font(.caption)
                .foregroundStyle(SunboPalette.inkSecondary)

            SoftPillButton(
                "Brief me on \(entityName)",
                systemImage: "sparkles",
                fg: .white,
                bg: SunboPalette.inkPrimary,
                border: nil
            ) {
                onAskAboutContext("Give me a concise executive pre-meeting brief on \(entityName): recent discussions, key decisions, and open commitments.")
            }
        }
    }

    private func categoryChip(title: String, value: String?) -> some View {
        let active = controller.selectedMemoryCategory == value
        return Button {
            controller.selectedMemoryCategory = active ? nil : value
        } label: {
            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(active ? SunboPalette.linkBlue : SunboPalette.inkSecondary)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(active ? SunboPalette.linkBlueSoft : SunboPalette.tonalPill)
                .clipShape(Capsule())
        }
        .buttonStyle(.plain)
    }

    private func memoryCard(_ memory: RemoteMemoryDto) -> some View {
        let tint = SunboFormatters.categoryTint(memory.categoryName)
        let isHighlighted = memory.memoryId == controller.highlightedMemoryId
        let isSpokenClip = memory.sessionId != "manual_notes" && spokenTranscriptIds.contains(memory.sourceTranscriptId)
        let entityTags = memory.entitiesCsv
            .split(separator: ",")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }

        return MindSurfaceCard(
            borderColor: isHighlighted ? SunboPalette.linkBlue : (memory.isPinned ? SunboPalette.goldStar : SunboPalette.border),
            padding: 15
        ) {
            if isHighlighted {
                StarEyebrowBadge("Cited Source in Ask Sunbo")
            }
            HStack(spacing: 8) {
                StatusPill(SunboFormatters.formatHumanEnum(memory.categoryName), fg: tint.fg, bg: tint.bg)
                if memory.isPinned {
                    StatusPill("Pinned", fg: SunboPalette.amber, bg: SunboPalette.amberSoft, systemImage: "pin.fill")
                }
                Spacer()
                Text(SunboFormatters.formatTimestampShort(memory.sourceTimestampMs))
                    .font(.caption2)
                    .foregroundStyle(SunboPalette.inkMuted)
            }

            Text(memory.title)
                .font(.headline.weight(.bold))
                .foregroundStyle(SunboPalette.inkPrimary)

            if !memory.content.isEmpty && memory.content.caseInsensitiveCompare(memory.title) != .orderedSame {
                Text(memory.content)
                    .font(.subheadline)
                    .foregroundStyle(SunboPalette.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if !entityTags.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(entityTags.prefix(6), id: \.self) { tag in
                            Button {
                                controller.selectedEntityFilter = tag
                            } label: {
                                Text("#\(tag)")
                                    .font(.caption2.weight(.medium))
                                    .foregroundStyle(SunboPalette.linkBlue)
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 4)
                                    .background(SunboPalette.linkBlueSoft.opacity(0.7))
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            Divider()

            HStack(spacing: 12) {
                Button {
                    onAskAboutContext("Regarding \"\(memory.title)\": summarize related context, decisions, and next steps.")
                } label: {
                    Label("Ask", systemImage: "sparkles")
                }

                Button {
                    controller.togglePinMemory(memory)
                } label: {
                    Label(memory.isPinned ? "Unpin" : "Pin", systemImage: memory.isPinned ? "pin.slash" : "pin")
                }

                Button {
                    controller.promoteMemoryToTask(memory)
                } label: {
                    Label("+Task", systemImage: "checkmark.circle.badge.plus")
                }

                Button {
                    editingMemory = memory
                } label: {
                    Label("Edit", systemImage: "pencil")
                }

                if isSpokenClip {
                    Button {
                        onOpenTranscript(memory.sourceTranscriptId)
                    } label: {
                        Label("Clip", systemImage: "waveform")
                    }
                }

                Spacer()

                Menu {
                    if memory.isArchived {
                        Button("Restore Memory") { controller.restoreMemory(memory.memoryId) }
                    } else {
                        Button("Archive Memory") { controller.archiveMemory(memory.memoryId) }
                    }
                    Button("Delete Permanently", role: .destructive) {
                        deletingMemory = memory
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .font(.body)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            }
            .font(.caption.weight(.semibold))
            .foregroundStyle(SunboPalette.inkSecondary)
            .buttonStyle(.plain)
        }
    }

    // MARK: - 2. Insights Segment

    private var insightsSegmentView: some View {
        let ins = controller.insights
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let overdueCount = controller.snapshot.tasks.filter {
            $0.statusName == "OPEN" && ($0.dueAtMs ?? Int64.max) < nowMs
        }.count
        let highPrioCount = controller.snapshot.tasks.filter {
            $0.statusName == "OPEN" && $0.priority >= 2
        }.count
        let decisionsCount = controller.snapshot.activeMemories.filter {
            $0.categoryName == "DECISION"
        }.count

        return VStack(alignment: .leading, spacing: 14) {
            MindSurfaceCard(borderColor: overdueCount > 0 ? SunboPalette.heroCoral.opacity(0.45) : SunboPalette.border) {
                StarEyebrowBadge("Executive Signal")
                Text("What Needs Your Attention")
                    .font(.headline.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)

                HStack(spacing: 10) {
                    MetricTile(
                        value: "\(overdueCount)",
                        label: "Overdue",
                        systemImage: "exclamationmark.clock.fill",
                        tint: overdueCount > 0 ? SunboPalette.heroCoral : SunboPalette.emerald,
                        tintBg: overdueCount > 0 ? SunboPalette.heroCoralSoft : SunboPalette.emeraldSoft
                    )
                    MetricTile(
                        value: "\(highPrioCount)",
                        label: "High Priority",
                        systemImage: "flag.fill",
                        tint: SunboPalette.amber,
                        tintBg: SunboPalette.amberSoft
                    )
                    MetricTile(
                        value: "\(decisionsCount)",
                        label: "Decisions",
                        systemImage: "checkmark.seal.fill",
                        tint: SunboPalette.linkBlue,
                        tintBg: SunboPalette.linkBlueSoft
                    )
                }

                HStack(spacing: 8) {
                    SoftPillButton("Triage Tasks (\(ins.openTasksCount))", systemImage: "checklist") {
                        selectedSegment = .tasks
                    }
                    if decisionsCount > 0 {
                        SoftPillButton("View Decisions", systemImage: "checkmark.seal") {
                            controller.memoryVaultFilter = .active
                            controller.selectedMemoryCategory = "DECISION"
                            selectedSegment = .vault
                        }
                    }
                }
            }

            MindSurfaceCard {
                GallerySectionLabel("Executive Productivity Brief") {
                    SoftPillButton(
                        controller.isGeneratingReport ? "Generating…" : (controller.aiBrief == nil ? "Generate" : "Refresh"),
                        systemImage: "sparkles",
                        fg: .white,
                        bg: SunboPalette.linkBlue,
                        border: nil,
                        disabled: !controller.isReady || controller.isGeneratingReport
                    ) {
                        controller.generateReport(.productivityBrief)
                    }
                }

                if let brief = controller.aiBrief, !brief.isEmpty {
                    MarkdownBlockText(brief, font: .subheadline)
                    HStack(spacing: 8) {
                        SoftPillButton("Copy", systemImage: "doc.on.doc") {
                            UIPasteboard.general.string = brief
                            controller.showNotice("Copied brief to clipboard.")
                        }
                        ShareLink(item: brief) {
                            Label("Share", systemImage: "square.and.arrow.up")
                                .font(.caption.weight(.bold))
                                .foregroundStyle(SunboPalette.inkPrimary)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 7)
                                .background(SunboPalette.tonalPill)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                } else {
                    Text("Run an on-device Gemma 4 analysis on your Sovereign Vault to synthesize focus themes, priority actions, and commitments.")
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            }

            if !ins.cleanTopEntities.isEmpty {
                MindSurfaceCard {
                    GallerySectionLabel("Key People, Projects & Orgs", subtitle: "Tap to open Dossier in Vault")
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 105), spacing: 8)], alignment: .leading, spacing: 8) {
                        ForEach(ins.cleanTopEntities) { entity in
                            let prefix: String = switch entity.entityTypeName {
                            case "PERSON": "@"
                            case "PROJECT": "★ "
                            case "ORGANIZATION": "◆ "
                            default: "#"
                            }
                            Button {
                                controller.selectedEntityFilter = entity.name
                                selectedSegment = .vault
                            } label: {
                                HStack(spacing: 4) {
                                    Text("\(prefix)\(entity.name)")
                                        .lineLimit(1)
                                    Text("\(entity.mentionCount)")
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(SunboPalette.inkMuted)
                                }
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkPrimary)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(SunboPalette.tonalPill)
                                .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            MindSurfaceCard {
                GallerySectionLabel("7-Day Capture Activity", subtitle: "\(ins.captureStreakDays)-day streak • \(SunboFormatters.formatDurationFriendly(seconds: ins.todaySpokenSeconds)) today")
                if ins.last7Days.isEmpty {
                    Text("Activity histogram will populate as Sovereign Vault captures conversations.")
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.inkMuted)
                } else {
                    Chart(ins.last7Days) { pt in
                        BarMark(
                            x: .value("Day", pt.dayLabel),
                            y: .value("Clips", pt.clipsCount)
                        )
                        .foregroundStyle(SunboPalette.heroCoral.gradient)
                        .cornerRadius(6)
                    }
                    .frame(height: 160)
                    .chartYAxis {
                        AxisMarks(position: .leading)
                    }
                }
            }

            if !ins.topCategories.isEmpty {
                MindSurfaceCard {
                    GallerySectionLabel("Knowledge Distribution")
                    ForEach(ins.topCategories) { cat in
                        Button {
                            controller.memoryVaultFilter = .active
                            controller.selectedMemoryCategory = cat.categoryName
                            selectedSegment = .vault
                        } label: {
                            VStack(alignment: .leading, spacing: 4) {
                                HStack {
                                    Text(SunboFormatters.formatHumanEnum(cat.categoryName))
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(SunboPalette.inkPrimary)
                                    Spacer()
                                    Text("\(cat.count) (\(Int(cat.fraction * 100))%)")
                                        .font(.caption.monospacedDigit())
                                        .foregroundStyle(SunboPalette.inkMuted)
                                }
                                ProgressView(value: cat.fraction)
                                    .tint(SunboFormatters.categoryTint(cat.categoryName).fg)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    // MARK: - 3. Digests Segment

    private var digestsSegmentView: some View {
        VStack(alignment: .leading, spacing: 12) {
            MindSurfaceCard(padding: 14) {
                Text("Synthesize Executive Digest on Vault")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(SunboPalette.inkSecondary)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        SoftPillButton(
                            controller.isGeneratingReport ? "Working…" : "Daily Brief",
                            systemImage: "sun.max.fill",
                            fg: .white,
                            bg: SunboPalette.heroCoral,
                            border: nil,
                            disabled: !controller.isReady || controller.isGeneratingReport
                        ) {
                            controller.generateReport(.dailyDigest)
                        }
                        SoftPillButton(
                            "Weekly Digest",
                            systemImage: "calendar",
                            fg: SunboPalette.linkBlue,
                            bg: SunboPalette.linkBlueSoft,
                            border: nil,
                            disabled: !controller.isReady || controller.isGeneratingReport
                        ) {
                            controller.generateReport(.weeklyDigest)
                        }
                        SoftPillButton(
                            "Meeting",
                            systemImage: "person.2.fill",
                            disabled: !controller.isReady || controller.isGeneratingReport
                        ) {
                            controller.generateReport(.meetingDigest)
                        }
                        SoftPillButton(
                            "Conversation",
                            systemImage: "waveform",
                            disabled: !controller.isReady || controller.isGeneratingReport
                        ) {
                            controller.generateReport(.conversationDigest)
                        }
                    }
                }
            }

            if controller.snapshot.summaries.isEmpty {
                MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle) {
                    Text("No Digests yet. Tap Daily Brief, Weekly Digest, Meeting, or Conversation above to synthesize one on your Sovereign Vault.")
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            } else {
                LazyVStack(alignment: .leading, spacing: 12) {
                    ForEach(controller.snapshot.summaries) { summary in
                        let decisions = SunboFormatters.decodeJsonStringList(summary.keyDecisionsJson)
                    let actions = Array(Set(
                        SunboFormatters.decodeJsonStringList(summary.pendingTasksJson)
                            + SunboFormatters.decodeJsonStringList(summary.followUpsJson)
                    ))
                    MindSurfaceCard(padding: 15) {
                        HStack {
                            StatusPill(SunboFormatters.formatHumanEnum(summary.summaryTypeName), fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                            Spacer()
                            Text(SunboFormatters.formatTimestampShort(summary.createdAtMs))
                                .font(.caption2)
                                .foregroundStyle(SunboPalette.inkMuted)
                            Button {
                                controller.deleteSummary(summary.summaryId)
                            } label: {
                                Image(systemName: "trash")
                                    .font(.caption)
                                    .foregroundStyle(SunboPalette.inkMuted)
                            }
                            .buttonStyle(.plain)
                        }
                        Text(summary.title)
                            .font(.headline.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)

                        if !decisions.isEmpty {
                            VStack(alignment: .leading, spacing: 6) {
                                Text("Key Decisions (\(decisions.count))")
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(SunboPalette.emerald)
                                ForEach(decisions.prefix(3), id: \.self) { dec in
                                    HStack(alignment: .top) {
                                        Text("• \(dec)")
                                            .font(.caption)
                                            .foregroundStyle(SunboPalette.inkPrimary)
                                        Spacer()
                                        Button("Pin") {
                                            controller.captureManualMemory(
                                                title: String(dec.prefix(58)),
                                                content: dec,
                                                category: "DECISION",
                                                pinned: true,
                                                createTask: false
                                            )
                                        }
                                        .font(.caption2.weight(.bold))
                                        .foregroundStyle(SunboPalette.emerald)
                                    }
                                }
                            }
                            .padding(10)
                            .background(SunboPalette.emeraldSoft.opacity(0.75))
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }

                        if !actions.isEmpty {
                            VStack(alignment: .leading, spacing: 6) {
                                Text("Action Items & Follow-Ups (\(actions.count))")
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(SunboPalette.amber)
                                ForEach(actions.prefix(4), id: \.self) { act in
                                    HStack(alignment: .top) {
                                        Text("• \(act)")
                                            .font(.caption)
                                            .foregroundStyle(SunboPalette.inkPrimary)
                                        Spacer()
                                        Button("+Task") {
                                            controller.createManualTask(
                                                title: String(act.prefix(96)),
                                                notes: "From Sunbo Digest",
                                                dueLabel: nil,
                                                priority: 1
                                            )
                                            controller.showNotice("Added to Open Tasks.")
                                        }
                                        .font(.caption2.weight(.bold))
                                        .foregroundStyle(SunboPalette.heroCoral)
                                    }
                                }
                            }
                            .padding(10)
                            .background(SunboPalette.amberSoft.opacity(0.8))
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }

                        Text(summary.markdownBody)
                            .font(.subheadline)
                            .foregroundStyle(SunboPalette.inkSecondary)
                            .lineLimit(4)

                        HStack(spacing: 10) {
                            SoftPillButton("Read Full", systemImage: "book.pages", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft, border: nil) {
                                readingSummary = summary
                            }
                            SoftPillButton("Copy", systemImage: "doc.on.doc") {
                                UIPasteboard.general.string = "\(summary.title)\n\n\(summary.markdownBody)"
                                controller.showNotice("Copied digest.")
                            }
                            ShareLink(item: "\(summary.title)\n\n\(summary.markdownBody)") {
                                Label("Share", systemImage: "square.and.arrow.up")
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 7)
                                    .background(SunboPalette.tonalPill)
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
        }
    }
    }

    // MARK: - 4. Tasks Segment

    private var filteredTasks: [RemoteTaskDto] {
        let q = taskSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return controller.snapshot.tasks.filter { t in
            let statusOk: Bool = switch taskFilter {
            case "OPEN": t.statusName == "OPEN"
            case "DONE": t.statusName == "DONE"
            case "DISMISSED": t.statusName == "DISMISSED"
            default: true
            }
            guard statusOk else { return false }
            guard !q.isEmpty else { return true }
            return t.title.lowercased().contains(q)
                || t.notes.lowercased().contains(q)
                || (t.dueLabel?.lowercased().contains(q) == true)
        }
    }

    private var groupedTasks: [TaskSectionGroup] {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let cal = Calendar.current
        let endOfToday = cal.date(bySettingHour: 23, minute: 59, second: 59, of: Date()) ?? Date()
        let endOfTodayMs = Int64(endOfToday.timeIntervalSince1970 * 1000)

        var order: [String] = []
        var map: [String: [RemoteTaskDto]] = [:]
        for t in filteredTasks {
            let bucket: String
            if t.statusName != "OPEN" {
                bucket = SunboFormatters.formatHumanEnum(t.statusName)
            } else if let due = t.dueAtMs, due < nowMs {
                bucket = "Overdue"
            } else if let due = t.dueAtMs, due <= endOfTodayMs {
                bucket = "Due Today"
            } else if t.dueAtMs != nil {
                bucket = "Upcoming"
            } else if t.priority >= 2 {
                bucket = "High Priority • Unscheduled"
            } else {
                bucket = "Open Action Items"
            }
            if map[bucket] == nil {
                order.append(bucket)
                map[bucket] = []
            }
            map[bucket]?.append(t)
        }
        return order.map { key in
            TaskSectionGroup(id: key, title: key, items: map[key] ?? [])
        }
    }

    private var tasksSegmentView: some View {
        let spokenIds = spokenTranscriptIds
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(SunboPalette.inkMuted)
                TextField("Search commitments, people, due dates…", text: $taskSearchQuery)
                    .font(.subheadline)
                if !taskSearchQuery.isEmpty {
                    Button { taskSearchQuery = "" } label: {
                        Image(systemName: "xmark.circle.fill").foregroundStyle(SunboPalette.inkMuted)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .background(SunboPalette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach([
                        ("OPEN", "Open (\(controller.insights.openTasksCount))"),
                        ("DONE", "Done (\(controller.insights.completedTasksCount))"),
                        ("DISMISSED", "Dismissed"),
                        ("ALL", "All")
                    ], id: \.0) { code, label in
                        let active = taskFilter == code
                        SoftPillButton(
                            label,
                            fg: active ? .white : SunboPalette.inkSecondary,
                            bg: active ? SunboPalette.inkPrimary : SunboPalette.surface,
                            border: active ? nil : SunboPalette.border
                        ) {
                            taskFilter = code
                        }
                    }
                }
            }

            if filteredTasks.isEmpty {
                MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle) {
                    Text(taskFilter == "OPEN" && taskSearchQuery.isEmpty
                         ? "All caught up — zero open commitments pending. Tap + New Task above."
                         : "No tasks match this filter.")
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            } else {
                LazyVStack(alignment: .leading, spacing: 12) {
                    ForEach(groupedTasks) { group in
                        GallerySectionLabel("\(group.title) (\(group.items.count))")
                    ForEach(group.items) { task in
                        let isDone = task.statusName == "DONE"
                        let isDismissed = task.statusName == "DISMISSED"
                        let isOverdue = !isDone && !isDismissed && (task.dueAtMs ?? Int64.max) < nowMs
                        let hasSpokenSource = spokenIds.contains(task.sourceTranscriptId)

                        MindSurfaceCard(
                            borderColor: isOverdue
                                ? SunboPalette.heroCoral.opacity(0.6)
                                : (!isDone && !isDismissed && task.priority >= 2 ? SunboPalette.heroCoral.opacity(0.32) : SunboPalette.border),
                            padding: 14
                        ) {
                            HStack(alignment: .top, spacing: 12) {
                                Button {
                                    controller.updateTaskStatus(
                                        taskId: task.taskId,
                                        status: isDone ? "OPEN" : "DONE",
                                        offerUndo: !isDone
                                    )
                                } label: {
                                    Image(systemName: isDone ? "checkmark.circle.fill" : "circle")
                                        .font(.title2)
                                        .foregroundStyle(isDone ? SunboPalette.emerald : SunboPalette.inkMuted)
                                }
                                .buttonStyle(.plain)

                                VStack(alignment: .leading, spacing: 5) {
                                    Text(task.title)
                                        .font(.subheadline.weight(.bold))
                                        .strikethrough(isDone || isDismissed)
                                        .foregroundStyle(isDone || isDismissed ? SunboPalette.inkMuted : SunboPalette.inkPrimary)

                                    if !task.notes.isEmpty && task.notes.caseInsensitiveCompare(task.title) != .orderedSame {
                                        Text(task.notes)
                                            .font(.caption)
                                            .foregroundStyle(SunboPalette.inkSecondary)
                                    }

                                    ScrollView(.horizontal, showsIndicators: false) {
                                        HStack(spacing: 8) {
                                            if let due = task.dueLabel, !due.isEmpty {
                                                StatusPill(
                                                    isOverdue ? "Overdue • \(due)" : due,
                                                    fg: isOverdue ? SunboPalette.heroCoral : SunboPalette.amber,
                                                    bg: isOverdue ? SunboPalette.heroCoralSoft : SunboPalette.amberSoft,
                                                    systemImage: task.dueAtMs != nil ? "bell.badge.fill" : "calendar"
                                                )
                                            } else if let dueMs = task.dueAtMs {
                                                let dueText = SunboFormatters.formatTimestampShort(dueMs)
                                                StatusPill(
                                                    isOverdue ? "Overdue • \(dueText)" : dueText,
                                                    fg: isOverdue ? SunboPalette.heroCoral : SunboPalette.amber,
                                                    bg: isOverdue ? SunboPalette.heroCoralSoft : SunboPalette.amberSoft,
                                                    systemImage: "bell.badge.fill"
                                                )
                                            }

                                            // Canonical 0 = Low, 1 = Normal, 2 = High
                                            Menu {
                                                Button("High Priority") { controller.updateTaskPriority(taskId: task.taskId, priority: 2) }
                                                Button("Normal Priority") { controller.updateTaskPriority(taskId: task.taskId, priority: 1) }
                                                Button("Low Priority") { controller.updateTaskPriority(taskId: task.taskId, priority: 0) }
                                            } label: {
                                                PriorityBadge(priority: task.priority)
                                            }

                                            if hasSpokenSource {
                                                Button {
                                                    onOpenTranscript(task.sourceTranscriptId)
                                                } label: {
                                                    StatusPill("Source", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft, systemImage: "waveform")
                                                }
                                                .buttonStyle(.plain)
                                            }

                                            if isDismissed {
                                                Button("Reopen") {
                                                    controller.updateTaskStatus(taskId: task.taskId, status: "OPEN")
                                                }
                                                .font(.caption2.weight(.bold))
                                                .foregroundStyle(SunboPalette.linkBlue)
                                            } else {
                                                Button("Dismiss") {
                                                    controller.updateTaskStatus(taskId: task.taskId, status: "DISMISSED")
                                                }
                                                .font(.caption2.weight(.semibold))
                                                .foregroundStyle(SunboPalette.inkMuted)
                                            }
                                        }
                                    }
                                }
                                Spacer()
                                Button {
                                    editingTask = task
                                } label: {
                                    Image(systemName: "pencil.circle")
                                        .font(.title3)
                                        .foregroundStyle(SunboPalette.inkMuted)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

private struct SecondMindExtractActionsView: View {
    let controller: RemoteSovereignController
    let pendingExtractionCount: Int
    let failedExtractionCount: Int

    var body: some View {
        let isExtracting = controller.liveStatus?.isExtracting == true
        Group {
            if controller.isReady && (pendingExtractionCount > 0 || isExtracting) {
                SoftPillButton(
                    isExtracting ? "Extracting…" : "Extract Pending (\(pendingExtractionCount))",
                    systemImage: "sparkles",
                    fg: SunboPalette.linkBlue,
                    bg: SunboPalette.linkBlueSoft,
                    border: nil,
                    disabled: isExtracting
                ) {
                    controller.triggerPipeline(.extractMemories)
                }
            }

            if controller.isReady && failedExtractionCount > 0 {
                SoftPillButton(
                    "Retry Failed (\(failedExtractionCount))",
                    systemImage: "arrow.clockwise",
                    fg: SunboPalette.amber,
                    bg: SunboPalette.amberSoft,
                    border: nil
                ) {
                    controller.triggerPipeline(.retryFailedExtraction)
                }
            }
        }
    }
}

// MARK: - Supporting Modal Sheets

private struct EditMemorySheet: View {
    @Environment(\.dismiss) private var dismiss
    let memory: RemoteMemoryDto
    let onSave: (String, String, String) -> Void

    @State private var title: String
    @State private var content: String
    @State private var category: String

    init(memory: RemoteMemoryDto, onSave: @escaping (String, String, String) -> Void) {
        self.memory = memory
        self.onSave = onSave
        _title = State(initialValue: memory.title)
        _content = State(initialValue: memory.content)
        let normalizedCat = SunboFormatters.canonicalMemoryCategories.contains(memory.categoryName)
            ? memory.categoryName
            : "FACT"
        _category = State(initialValue: normalizedCat)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Edit Memory") {
                    TextField("Title", text: $title)
                    TextField("Content", text: $content, axis: .vertical).lineLimit(4...10)
                    Picker("Category", selection: $category) {
                        ForEach(SunboFormatters.canonicalMemoryCategories, id: \.self) { c in
                            Text(SunboFormatters.formatHumanEnum(c)).tag(c)
                        }
                    }
                }
            }
            .navigationTitle("Edit Memory")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        onSave(
                            title.trimmingCharacters(in: .whitespacesAndNewlines),
                            content.trimmingCharacters(in: .whitespacesAndNewlines),
                            category
                        )
                        dismiss()
                    }
                    .fontWeight(.semibold)
                    .disabled(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }
}

private struct TaskEditorSheet: View {
    @Environment(\.dismiss) private var dismiss
    let existing: RemoteTaskDto?
    let onSave: (String, String, String?, Int) -> Void

    @State private var title: String
    @State private var notes: String
    @State private var dueLabel: String
    @State private var priority: Int

    private let duePresets = [
        "In 2 hours",
        "Tonight 8 PM",
        "Tomorrow 10 AM",
        "Tomorrow 5 PM",
        "Friday 10 AM",
        "Next Monday"
    ]

    init(existing: RemoteTaskDto?, onSave: @escaping (String, String, String?, Int) -> Void) {
        self.existing = existing
        self.onSave = onSave
        _title = State(initialValue: existing?.title ?? "")
        _notes = State(initialValue: existing?.notes ?? "")
        _dueLabel = State(initialValue: existing?.dueLabel ?? "")
        // Canonical Android scale: 0 = Low, 1 = Normal, 2 = High
        _priority = State(initialValue: min(2, max(0, existing?.priority ?? 1)))
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Commitment / Task") {
                    TextField("What needs to get done?", text: $title)
                    TextField("Context or owner (optional)", text: $notes, axis: .vertical).lineLimit(2...5)
                }

                Section("Due & Reminder") {
                    HStack {
                        TextField("When? (e.g. Tomorrow 5 PM, Friday, in 2 hours)", text: $dueLabel)
                        if !dueLabel.isEmpty {
                            Button("Clear") { dueLabel = "" }
                                .font(.caption)
                        }
                    }

                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            ForEach(duePresets, id: \.self) { preset in
                                let selected = dueLabel.caseInsensitiveCompare(preset) == .orderedSame
                                Button {
                                    dueLabel = preset
                                } label: {
                                    Text(preset)
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(selected ? .white : SunboPalette.inkSecondary)
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 6)
                                        .background(selected ? SunboPalette.inkPrimary : SunboPalette.tonalPill)
                                        .clipShape(Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.vertical, 2)
                    }
                }

                Section("Priority") {
                    Picker("Priority", selection: $priority) {
                        Text("Low").tag(0)
                        Text("Normal").tag(1)
                        Text("High").tag(2)
                    }
                    .pickerStyle(.segmented)
                }
            }
            .navigationTitle(existing == nil ? "New Task" : "Edit Task")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        let cleanDue = dueLabel.trimmingCharacters(in: .whitespacesAndNewlines)
                        onSave(
                            title.trimmingCharacters(in: .whitespacesAndNewlines),
                            notes.trimmingCharacters(in: .whitespacesAndNewlines),
                            cleanDue.isEmpty ? nil : cleanDue,
                            priority
                        )
                        dismiss()
                    }
                    .fontWeight(.semibold)
                    .disabled(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }
}

private struct SummaryReaderSheet: View {
    @Environment(\.dismiss) private var dismiss
    let summary: RemoteSummaryDto
    let onPinDecision: (String) -> Void
    let onCreateTask: (String) -> Void

    var body: some View {
        let decisions = SunboFormatters.decodeJsonStringList(summary.keyDecisionsJson)
        let actions = Array(Set(
            SunboFormatters.decodeJsonStringList(summary.pendingTasksJson)
                + SunboFormatters.decodeJsonStringList(summary.followUpsJson)
        ))

        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    HStack {
                        StatusPill(SunboFormatters.formatHumanEnum(summary.summaryTypeName), fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                        Spacer()
                        Text(SunboFormatters.formatTimestampShort(summary.createdAtMs))
                            .font(.caption)
                            .foregroundStyle(SunboPalette.inkMuted)
                    }
                    Text(summary.title)
                        .font(.title2.weight(.bold))
                        .foregroundStyle(SunboPalette.inkPrimary)

                    if !decisions.isEmpty {
                        MindSurfaceCard(background: SunboPalette.emeraldSoft.opacity(0.75), borderColor: SunboPalette.emerald.opacity(0.25), padding: 14) {
                            Text("Key Decisions")
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(SunboPalette.emerald)
                            ForEach(decisions, id: \.self) { dec in
                                HStack(alignment: .top) {
                                    Text("• \(dec)")
                                        .font(.footnote)
                                        .foregroundStyle(SunboPalette.inkPrimary)
                                    Spacer()
                                    Button("Pin") { onPinDecision(dec) }
                                        .font(.caption.weight(.bold))
                                        .foregroundStyle(SunboPalette.emerald)
                                }
                            }
                        }
                    }

                    if !actions.isEmpty {
                        MindSurfaceCard(background: SunboPalette.amberSoft.opacity(0.85), borderColor: SunboPalette.amber.opacity(0.25), padding: 14) {
                            Text("Action Items & Follow-Ups")
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(SunboPalette.amber)
                            ForEach(actions, id: \.self) { act in
                                HStack(alignment: .top) {
                                    Text("• \(act)")
                                        .font(.footnote)
                                        .foregroundStyle(SunboPalette.inkPrimary)
                                    Spacer()
                                    Button("+Task") { onCreateTask(act) }
                                        .font(.caption.weight(.bold))
                                        .foregroundStyle(SunboPalette.heroCoral)
                                }
                            }
                        }
                    }

                    Divider()
                    MarkdownBlockText(summary.markdownBody)
                }
                .padding(18)
            }
            .background(SunboPalette.canvas.ignoresSafeArea())
            .navigationTitle("Digest")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    ShareLink(item: "\(summary.title)\n\n\(summary.markdownBody)") {
                        Image(systemName: "square.and.arrow.up")
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}
