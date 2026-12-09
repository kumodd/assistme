import Charts
import SunboProtocol
import SwiftUI

public enum SecondMindSegment: String, CaseIterable, Sendable {
    case vault = "Vault"
    case insights = "Insights"
    case digests = "Digests"
    case tasks = "Tasks"
}

/// Tab 3: Complete 2nd Mind Hub mirroring Sovereign Vault memories, Swift Charts Insights,
/// Daily/Weekly Digests, and authoritative Tasks with offline outbox queueing.
public struct SecondMindHubTab: View {
    @Bindable public var controller: RemoteSovereignController
    @Binding public var selectedSegment: SecondMindSegment
    public let onOpenTranscript: (String) -> Void
    public let onOpenCaptureSheet: () -> Void

    @State private var editingMemory: RemoteMemoryDto?
    @State private var deletingMemory: RemoteMemoryDto?
    @State private var readingSummary: RemoteSummaryDto?
    @State private var taskFilter: String = "OPEN"
    @State private var showCreateTaskSheet = false
    @State private var editingTask: RemoteTaskDto?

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
                    }

                    Picker("Section", selection: $selectedSegment) {
                        ForEach(SecondMindSegment.allCases, id: \.self) { seg in
                            Text(seg.rawValue).tag(seg)
                        }
                    }
                    .pickerStyle(.segmented)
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
                SummaryReaderSheet(summary: summary)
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

    private var vaultSegmentView: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(SunboPalette.inkMuted)
                TextField("Search memories, facts, people…", text: $controller.memorySearchQuery)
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

            // Active / Pinned / Archived pills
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

                    if let ent = controller.selectedEntityFilter {
                        SoftPillButton(
                            "Entity: \(ent)",
                            systemImage: "xmark.circle.fill",
                            fg: SunboPalette.heroCoral,
                            bg: SunboPalette.heroCoralSoft,
                            border: SunboPalette.heroCoral.opacity(0.3)
                        ) {
                            controller.selectedEntityFilter = nil
                        }
                    }
                }
            }

            // Category chips
            if !controller.insights.topCategories.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        categoryChip(title: "All Categories", value: nil)
                        ForEach(controller.insights.topCategories) { cat in
                            categoryChip(title: "\(SunboFormatters.formatHumanEnum(cat.categoryName)) (\(cat.count))", value: cat.categoryName)
                        }
                    }
                }
            }

            if controller.filteredMemories.isEmpty {
                MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle) {
                    Text("No memories match this filter yet. Tap + Capture to add a thought or speak near your Sovereign Vault.")
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            } else {
                ForEach(controller.filteredMemories) { memory in
                    memoryCard(memory)
                }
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
        let entityTags = memory.entitiesCsv
            .split(separator: ",")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }

        return MindSurfaceCard(padding: 15) {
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

            if !memory.content.isEmpty && memory.content != memory.title {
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

            HStack(spacing: 14) {
                Button {
                    controller.togglePinMemory(memory)
                } label: {
                    Label(memory.isPinned ? "Unpin" : "Pin", systemImage: memory.isPinned ? "pin.slash" : "pin")
                }

                Button {
                    editingMemory = memory
                } label: {
                    Label("Edit", systemImage: "pencil")
                }

                Button {
                    controller.promoteMemoryToTask(memory)
                } label: {
                    Label("Task", systemImage: "checkmark.circle.badge.plus")
                }

                if !memory.sourceTranscriptId.isEmpty {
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
        return VStack(alignment: .leading, spacing: 14) {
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
                    .frame(height: 165)
                    .chartYAxis {
                        AxisMarks(position: .leading)
                    }
                }
            }

            MindSurfaceCard {
                GallerySectionLabel("Remote Gemma 4 Productivity Brief") {
                    SoftPillButton(
                        controller.isGeneratingReport ? "Generating…" : "Generate",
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
                } else {
                    Text("Run an on-device Gemma 4 analysis on your Sovereign Vault to synthesize patterns, focus themes, and follow-ups.")
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            }

            if !ins.topCategories.isEmpty {
                MindSurfaceCard {
                    GallerySectionLabel("Memory Breakdown")
                    ForEach(ins.topCategories) { cat in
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
                }
            }

            let totalLang = ins.englishCount + ins.hindiCount + ins.otherLangCount
            if totalLang > 0 {
                MindSurfaceCard {
                    GallerySectionLabel("Spoken Languages")
                    HStack(spacing: 10) {
                        StatusPill("English \(ins.englishCount)", fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                        StatusPill("Hindi / Hinglish \(ins.hindiCount)", fg: SunboPalette.heroCoral, bg: SunboPalette.heroCoralSoft)
                        if ins.otherLangCount > 0 {
                            StatusPill("Other \(ins.otherLangCount)", fg: SunboPalette.inkSecondary, bg: SunboPalette.tonalPill)
                        }
                    }
                }
            }

            if !ins.cleanTopEntities.isEmpty {
                MindSurfaceCard {
                    GallerySectionLabel("Top Entities", subtitle: "Tap any entity to filter Vault")
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 95), spacing: 8)], alignment: .leading, spacing: 8) {
                        ForEach(ins.cleanTopEntities) { entity in
                            Button {
                                controller.selectedEntityFilter = entity.name
                                selectedSegment = .vault
                            } label: {
                                HStack(spacing: 4) {
                                    Text(entity.name)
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
        }
    }

    // MARK: - 3. Digests Segment

    private var digestsSegmentView: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                SoftPillButton(
                    controller.isGeneratingReport ? "Working…" : "Daily Digest",
                    systemImage: "sun.max.fill",
                    fg: .white,
                    bg: SunboPalette.heroCoral,
                    border: nil,
                    fullWidth: true,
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
                    fullWidth: true,
                    disabled: !controller.isReady || controller.isGeneratingReport
                ) {
                    controller.generateReport(.weeklyDigest)
                }
            }

            if controller.snapshot.summaries.isEmpty {
                MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle) {
                    Text("No Daily or Weekly Digests yet. Tap above to synthesize one on your Sovereign Vault.")
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            } else {
                ForEach(controller.snapshot.summaries) { summary in
                    MindSurfaceCard(padding: 15) {
                        HStack {
                            StatusPill(SunboFormatters.formatHumanEnum(summary.summaryTypeName), fg: SunboPalette.linkBlue, bg: SunboPalette.linkBlueSoft)
                            Spacer()
                            Text(SunboFormatters.formatTimestampShort(summary.createdAtMs))
                                .font(.caption2)
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                        Text(summary.title)
                            .font(.headline.weight(.bold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        Text(summary.markdownBody)
                            .font(.subheadline)
                            .foregroundStyle(SunboPalette.inkSecondary)
                            .lineLimit(4)
                        Button {
                            readingSummary = summary
                        } label: {
                            Label("Read Full Digest", systemImage: "book.pages")
                                .font(.caption.weight(.bold))
                                .foregroundStyle(SunboPalette.linkBlue)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    // MARK: - 4. Tasks Segment

    private var tasksSegmentView: some View {
        let filteredTasks = controller.snapshot.tasks.filter { t in
            switch taskFilter {
            case "OPEN": t.statusName == "OPEN"
            case "DONE": t.statusName == "DONE"
            default: true
            }
        }

        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                ForEach([("OPEN", "Open (\(controller.insights.openTasksCount))"), ("DONE", "Completed (\(controller.insights.completedTasksCount))"), ("ALL", "All")], id: \.0) { code, label in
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

            if filteredTasks.isEmpty {
                MindSurfaceCard(background: SunboPalette.surfaceMuted, borderColor: SunboPalette.borderSubtle) {
                    Text(taskFilter == "OPEN"
                         ? "All caught up! Tap + New Task to queue an action item."
                         : "No tasks in this list yet.")
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            } else {
                ForEach(filteredTasks) { task in
                    let isDone = task.statusName == "DONE"
                    MindSurfaceCard(padding: 14) {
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

                            VStack(alignment: .leading, spacing: 4) {
                                Text(task.title)
                                    .font(.subheadline.weight(.bold))
                                    .strikethrough(isDone)
                                    .foregroundStyle(isDone ? SunboPalette.inkMuted : SunboPalette.inkPrimary)
                                if !task.notes.isEmpty {
                                    Text(task.notes)
                                        .font(.caption)
                                        .foregroundStyle(SunboPalette.inkSecondary)
                                }
                                HStack(spacing: 8) {
                                    if let due = task.dueLabel, !due.isEmpty {
                                        StatusPill(due, fg: SunboPalette.amber, bg: SunboPalette.amberSoft, systemImage: "calendar")
                                    }
                                    Menu {
                                        Button("High Priority") { controller.updateTaskPriority(taskId: task.taskId, priority: 3) }
                                        Button("Medium Priority") { controller.updateTaskPriority(taskId: task.taskId, priority: 2) }
                                        Button("Normal Priority") { controller.updateTaskPriority(taskId: task.taskId, priority: 1) }
                                    } label: {
                                        PriorityBadge(priority: task.priority)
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

// MARK: - Supporting Modal Sheets

private struct EditMemorySheet: View {
    @Environment(\.dismiss) private var dismiss
    let memory: RemoteMemoryDto
    let onSave: (String, String, String) -> Void

    @State private var title: String
    @State private var content: String
    @State private var category: String
    private let categories = ["FACT", "IDEA", "DECISION", "ACTION_ITEM", "MEETING", "PERSON", "NOTE"]

    init(memory: RemoteMemoryDto, onSave: @escaping (String, String, String) -> Void) {
        self.memory = memory
        self.onSave = onSave
        _title = State(initialValue: memory.title)
        _content = State(initialValue: memory.content)
        _category = State(initialValue: memory.categoryName)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Edit Memory") {
                    TextField("Title", text: $title)
                    TextField("Content", text: $content, axis: .vertical).lineLimit(4...10)
                    Picker("Category", selection: $category) {
                        ForEach(categories, id: \.self) { c in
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
                        onSave(title.trimmingCharacters(in: .whitespacesAndNewlines), content.trimmingCharacters(in: .whitespacesAndNewlines), category)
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

    init(existing: RemoteTaskDto?, onSave: @escaping (String, String, String?, Int) -> Void) {
        self.existing = existing
        self.onSave = onSave
        _title = State(initialValue: existing?.title ?? "")
        _notes = State(initialValue: existing?.notes ?? "")
        _dueLabel = State(initialValue: existing?.dueLabel ?? "")
        _priority = State(initialValue: existing?.priority ?? 2)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Task") {
                    TextField("What needs to get done?", text: $title)
                    TextField("Notes (optional)", text: $notes, axis: .vertical).lineLimit(2...5)
                    TextField("Due label (e.g. Tomorrow 5 PM)", text: $dueLabel)
                }
                Section("Priority") {
                    Picker("Priority", selection: $priority) {
                        Text("Normal").tag(1)
                        Text("Medium").tag(2)
                        Text("High").tag(3)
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

    var body: some View {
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
                    Divider()
                    MarkdownBlockText(summary.markdownBody)
                }
                .padding(18)
            }
            .background(SunboPalette.canvas.ignoresSafeArea())
            .navigationTitle("Digest")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}
