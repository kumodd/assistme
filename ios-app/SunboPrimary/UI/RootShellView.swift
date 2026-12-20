import SunboProtocol
import SwiftUI

public enum SunboRoute: Hashable {
    case sessions
    case sessionDetail(String)
    case transcriptTimeline(String?)
    case actions
    case secondMind
}

/// Top-level iOS Sunbo Primary Companion shell — ChatGPT-style single clean workspace
/// with a slide-over left drawer for Sessions, Actions, 2nd Mind, Search, and Settings.
public struct RootShellView: View {
    @Bindable public var controller: RemoteSovereignController

    @State private var navPath: [SunboRoute] = []
    @State private var secondMindSegment: SecondMindSegment = .vault
    @State private var isSidebarOpen: Bool = false
    @State private var drawerDragOffset: CGFloat = 0
    @State private var drawerSearchQuery: String = ""

    @State private var questionText: String = ""
    @State private var pendingPromptText: String?
    @FocusState private var composerFocused: Bool

    @State private var showCaptureSheet = false
    @State private var showSettingsSheet = false
    @State private var showJournalSheet = false
    @State private var showFaqToolsSheet = false
    @State private var showQuickTaskSheet = false
    @State private var showScopePickerSheet = false
    @State private var showRenameSpeakerSheet = false
    @State private var showStopVaultAlert = false
    @State private var showNamedMeetingAlert = false
    @State private var namedMeetingTitle = ""
    @State private var activeSourcesTurn: AskAnswerState?
    @State private var evidenceTarget: EvidenceLookupTarget?
    @State private var showDocFileImporter = false

    public init(controller: RemoteSovereignController) {
        self.controller = controller
    }

    public var body: some View {
        Group {
            if !controller.isPaired {
                SovereignPairingScreen(controller: controller)
            } else {
                chatShell
            }
        }
        .overlay(alignment: .bottom) {
            RootToastBannerHost(controller: controller)
        }
        .sheet(isPresented: $showCaptureSheet) {
            QuickCaptureThoughtSheet(isConnected: controller.isReady) { title, content, category, pinned, createTask in
                controller.captureManualMemory(
                    title: title,
                    content: content,
                    category: category,
                    pinned: pinned,
                    createTask: createTask
                )
            }
        }
        .sheet(isPresented: $showSettingsSheet) {
            NavigationStack {
                VaultSettingsTab(controller: controller)
                    .toolbar {
                        ToolbarItem(placement: .sunboLeading) {
                            Button("Done") { showSettingsSheet = false }
                                .font(.subheadline.weight(.semibold))
                        }
                    }
            }
        }
        .sheet(isPresented: $showJournalSheet) {
            JournalSpaceTab(
                controller: controller,
                onOpenSettings: {
                    showJournalSheet = false
                    showSettingsSheet = true
                },
                onAskAboutContext: { prompt in
                    showJournalSheet = false
                    submitPromptText(prompt)
                },
                onOpenAudioSession: { tid in
                    showJournalSheet = false
                    controller.highlightedTranscriptId = tid
                    navPath = [.sessions]
                }
            )
        }
        .sheet(isPresented: $showFaqToolsSheet) {
            ChatFaqAndToolsSheet(
                controller: controller,
                onRunPrompt: { prompt, extraHint in
                    showFaqToolsSheet = false
                    submitPromptText(prompt, extraInstruction: extraHint)
                },
                onOpenQuickTask: {
                    showFaqToolsSheet = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { showQuickTaskSheet = true }
                },
                onOpenQuickNote: {
                    showFaqToolsSheet = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { showCaptureSheet = true }
                },
                onOpenScopePicker: {
                    showFaqToolsSheet = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { showScopePickerSheet = true }
                },
                onOpenRenameSpeaker: {
                    showFaqToolsSheet = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { showRenameSpeakerSheet = true }
                },
                onOpenSettings: {
                    showFaqToolsSheet = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { showSettingsSheet = true }
                }
            )
        }
        .sheet(isPresented: $showQuickTaskSheet) {
            ChatQuickTaskSheet { title, notes, dueLabel, priority in
                controller.createManualTask(title: title, notes: notes, dueLabel: dueLabel, priority: priority)
                controller.showNotice("Created task \"\(title)\".")
            }
        }
        .sheet(isPresented: $showScopePickerSheet) {
            ChatSessionScopeSheet(controller: controller)
        }
        .sheet(isPresented: $showRenameSpeakerSheet) {
            ChatRenameSpeakerSheet(controller: controller)
        }
        .sheet(item: $activeSourcesTurn) { turn in
            ChatAnswerSourcesSheet(
                controller: controller,
                turn: turn,
                onOpenEvidence: { target in
                    activeSourcesTurn = nil
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
                        evidenceTarget = target
                    }
                },
                onOpenMemory: { mid in
                    activeSourcesTurn = nil
                    controller.memoryVaultFilter = .active
                    controller.selectedMemoryCategory = nil
                    controller.selectedEntityFilter = nil
                    controller.highlightedMemoryId = mid
                    secondMindSegment = .vault
                    navPath = [.secondMind]
                }
            )
        }
        .sheet(item: $evidenceTarget) { target in
            TranscriptEvidenceSheet(controller: controller, target: target)
        }
        .sheet(item: $controller.pendingModelReadiness) { req in
            ModelReadinessSheet(
                controller: controller,
                request: req,
                onDismiss: { controller.pendingModelReadiness = nil },
                onOpenSettings: { showSettingsSheet = true }
            )
        }
        .alert("Stop Vault Mic?", isPresented: $showStopVaultAlert) {
            Button("Pause to Standby") {
                controller.controlCapture(.pauseStandby)
            }
            Button("Stop & Process", role: .destructive) {
                controller.controlCapture(.stop)
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Pause keeps instant remote resume ready even when Android screen is locked. Stop ends the session and begins ASR + summary + shred.")
        }
        .alert("Start Meeting", isPresented: $showNamedMeetingAlert) {
            TextField("Optional meeting title…", text: $namedMeetingTitle)
            Button("Start Meeting") {
                let clean = namedMeetingTitle.trimmingCharacters(in: .whitespacesAndNewlines)
                namedMeetingTitle = ""
                Task { await controller.startAndroidRecording(.meeting, title: clean) }
            }
            Button("Cancel", role: .cancel) { namedMeetingTitle = "" }
        } message: {
            Text("Captures structured speakers & executive brief on Sovereign Vault. Ensure participants have consented to recording.")
        }
        .onChange(of: controller.latestAskAnswer?.queryId) { _, _ in
            if let q = pendingPromptText,
               controller.latestAskAnswer?.question == q {
                pendingPromptText = nil
            }
        }
        .onAppear(perform: consumePrefillIfNeeded)
        .onChange(of: controller.prefillAskQuestion) { _, _ in
            consumePrefillIfNeeded()
        }
        .fileImporter(
            isPresented: $showDocFileImporter,
            allowedContentTypes: AttachedDocumentExtractor.supportedContentTypes,
            allowsMultipleSelection: true
        ) { result in
            switch result {
            case .success(let urls):
                controller.activeChatMode = .general
                controller.attachGeneralDocuments(urls: urls)
            case .failure(let err):
                controller.showNotice("Could not open document: \(err.localizedDescription)")
            }
        }
    }

    // MARK: - Main Single-Screen ChatGPT Shell

    private var chatShell: some View {
        ZStack(alignment: .leading) {
            NavigationStack(path: $navPath) {
                VStack(spacing: 0) {
                    chatTopBar
                    VaultModelStationStrip(controller: controller) {
                        showSettingsSheet = true
                    }
                    BackgroundOperationsBanner(controller: controller) {
                        showSettingsSheet = true
                    }
                    HStack(spacing: 6) {
                        ForEach(RemoteSovereignController.CompanionChatMode.allCases, id: \.self) { mode in
                            let selected = controller.activeChatMode == mode
                            Button {
                                controller.activeChatMode = mode
                            } label: {
                                Label(
                                    mode == .vault ? "Vault Chat" : "General & Docs",
                                    systemImage: mode == .vault ? "shield" : "doc.text"
                                )
                                .font(SunboTypography.labelSmall.weight(.semibold))
                                .foregroundStyle(selected ? .white : SunboPalette.inkSecondary)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(selected ? (mode == .general ? SunboPalette.violetAi : SunboPalette.linkBlue) : SunboPalette.tonalPill, in: Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                        Spacer()
                        if controller.activeChatMode == .general {
                            Button {
                                showDocFileImporter = true
                            } label: {
                                Label(
                                    controller.generalAttachedDocuments.isEmpty ? "Attach Doc" : "\(controller.generalAttachedDocuments.count) Doc(s)",
                                    systemImage: "paperclip"
                                )
                                .font(SunboTypography.labelSmall.weight(.semibold))
                                .foregroundStyle(SunboPalette.violetAi)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 5)
                                .background(SunboPalette.violetAiSoft, in: Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 6)
                    chatScrollCanvas
                    if controller.activeChatMode == .general && !controller.generalAttachedDocuments.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach(controller.generalAttachedDocuments) { doc in
                                    HStack(spacing: 4) {
                                        Text(doc.fileName)
                                            .font(SunboTypography.labelSmall)
                                            .lineLimit(1)
                                        Button {
                                            controller.removeGeneralDocument(id: doc.id)
                                        } label: {
                                            Image(systemName: "xmark.circle.fill")
                                                .font(.caption2)
                                        }
                                        .buttonStyle(.plain)
                                    }
                                    .foregroundStyle(SunboPalette.violetAi)
                                    .padding(.horizontal, 9)
                                    .padding(.vertical, 4)
                                    .background(SunboPalette.violetAiSoft, in: Capsule())
                                }
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 4)
                        }
                    }
                    activeCaptureOrPipelineStrip
                    activeChatContextBar
                    chatComposerBar
                }
                .background(SunboPalette.canvas.ignoresSafeArea())
                .sunboHiddenNavigationBar()
                .navigationDestination(for: SunboRoute.self) { route in
                    switch route {
                    case .sessions:
                        VaultAudioTab(
                            controller: controller,
                            onOpenSettings: { showSettingsSheet = true },
                            onOpenJournal: { showJournalSheet = true }
                        )
                    case .sessionDetail(let sid):
                        SessionDetailView(controller: controller, sessionId: sid)
                    case .transcriptTimeline(let sid):
                        TranscriptChatTimelineView(controller: controller, initialSessionId: sid)
                    case .actions:
                        ActionsTriageTab(controller: controller)
                    case .secondMind:
                        SecondMindHubTab(
                            controller: controller,
                            selectedSegment: $secondMindSegment,
                            onOpenTranscript: { tid in
                                controller.highlightedTranscriptId = tid
                                navPath.append(.sessions)
                            },
                            onOpenCaptureSheet: { showCaptureSheet = true },
                            onAskAboutContext: { prompt in
                                navPath.removeAll()
                                submitPromptText(prompt)
                            },
                            onOpenSettings: { showSettingsSheet = true }
                        )
                    }
                }
            }

            if isSidebarOpen {
                Color.black.opacity(0.38)
                    .ignoresSafeArea()
                    .onTapGesture {
                        withAnimation(.easeOut(duration: 0.22)) {
                            isSidebarOpen = false
                        }
                    }
                    .transition(.opacity)

                sidebarDrawer
                    .offset(x: min(0, drawerDragOffset))
                    .gesture(
                        DragGesture()
                            .onChanged { val in
                                if val.translation.width < 0 {
                                    drawerDragOffset = val.translation.width
                                }
                            }
                            .onEnded { val in
                                if val.translation.width < -70 {
                                    withAnimation(.easeOut(duration: 0.22)) {
                                        isSidebarOpen = false
                                    }
                                }
                                drawerDragOffset = 0
                            }
                    )
                    .transition(.move(edge: .leading))
            }
        }
        .animation(.spring(response: 0.28, dampingFraction: 0.88), value: isSidebarOpen)
    }

    // MARK: - Top Bar (ChatGPT Style)

    private var hasPendingWorkBadge: Bool {
        controller.snapshot.pendingOutboxCount > 0 || controller.iosRecorder.queuedUploadCount > 0
    }

    private var chatTopBar: some View {
        HStack {
            Button {
                composerFocused = false
                withAnimation(.spring(response: 0.28, dampingFraction: 0.88)) {
                    isSidebarOpen = true
                }
            } label: {
                ZStack(alignment: .topTrailing) {
                    Image(systemName: "line.3.horizontal")
                        .font(.title3.weight(.medium))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .frame(width: 36, height: 36)
                    if hasPendingWorkBadge {
                        Circle()
                            .fill(SunboPalette.amber)
                            .frame(width: 7, height: 7)
                            .offset(x: -4, y: 6)
                    }
                }
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Open Menu")

            Spacer()

            Button {
                if !controller.isReady {
                    controller.connectNow()
                } else {
                    showSettingsSheet = true
                }
            } label: {
                HStack(spacing: 6) {
                    Text("Sunbo")
                        .font(SunboTypography.titleMedium.weight(.semibold))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    Circle()
                        .fill(statusDotColor)
                        .frame(width: 7, height: 7)
                    Text(shortLinkWord)
                        .font(SunboTypography.labelMedium.weight(.medium))
                        .foregroundStyle(SunboPalette.inkMuted)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(SunboPalette.surfaceMuted, in: Capsule())
            }
            .buttonStyle(.plain)

            Spacer()

            HStack(spacing: 4) {
                Button {
                    composerFocused = false
                    navPath = [.transcriptTimeline(controller.activeChatSessionId)]
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "bubble.left.and.text.bubble.right")
                            .font(.caption.weight(.semibold))
                        Text("Timeline")
                            .font(.caption.weight(.semibold))
                    }
                    .foregroundStyle(SunboPalette.linkBlue)
                    .padding(.horizontal, 9)
                    .padding(.vertical, 6)
                    .background(SunboPalette.linkBlueSoft, in: Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Transcript Timeline")

                Button {
                    composerFocused = false
                    showFaqToolsSheet = true
                } label: {
                    Image(systemName: "sparkles.rectangle.stack")
                        .font(.body.weight(.medium))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .frame(width: 34, height: 34)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("FAQs and Built-in Tools")

                Button {
                    pendingPromptText = nil
                    controller.startNewAskSession()
                } label: {
                    Image(systemName: "square.and.pencil")
                        .font(.body.weight(.medium))
                        .foregroundStyle(
                            (controller.askSessionTurns.isEmpty && !controller.isAskingRemote)
                                ? SunboPalette.inkMuted
                                : SunboPalette.inkPrimary
                        )
                        .frame(width: 34, height: 34)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("New Chat")
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 6)
    }

    private var statusDotColor: Color {
        switch controller.linkHealth {
        case .readyEncrypted: return SunboPalette.emerald
        case .connecting, .reconnecting, .staleLink: return SunboPalette.amber
        case .disconnected, .unpaired: return SunboPalette.inkMuted
        }
    }

    private var shortLinkWord: String {
        switch controller.linkHealth {
        case .readyEncrypted: return "Ready"
        case .connecting, .reconnecting: return "Linking"
        case .staleLink: return "Stale"
        case .disconnected: return "Offline"
        case .unpaired: return "Unpaired"
        }
    }

    // MARK: - Chat Canvas

    private var activeDisplayedTurns: [AskAnswerState] {
        controller.activeChatMode == .general ? controller.generalChatTurns : controller.askSessionTurns
    }

    private var hasActiveThread: Bool {
        !activeDisplayedTurns.isEmpty ||
        controller.isAskingRemote ||
        controller.askPartialInterrupted ||
        controller.liveAskActivity.phase == .failed ||
        pendingPromptText != nil
    }

    private var chatScrollCanvas: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 18) {
                    if !hasActiveThread {
                        if controller.activeChatMode == .general {
                            VStack(spacing: 12) {
                                StatusPill("General & Docs • Isolated from Meetings", fg: SunboPalette.violetAi, bg: SunboPalette.violetAiSoft, systemImage: "lock.doc")
                                Text("Ask anything or attach PDFs & docs")
                                    .font(SunboTypography.titleLarge)
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                Text("Uses your local Vault Text model without mixing into meeting notes or tasks.")
                                    .font(SunboTypography.bodySmall)
                                    .foregroundStyle(SunboPalette.inkSecondary)
                                    .multilineTextAlignment(.center)
                                SoftPillButton("Attach PDF, TXT, MD, CSV…", systemImage: "paperclip", fg: .white, bg: SunboPalette.violetAi, border: nil) {
                                    showDocFileImporter = true
                                }
                            }
                            .padding(.top, 42)
                            .frame(maxWidth: .infinity)
                        } else {
                            emptyChatWelcomeState
                        }
                    } else {
                        ForEach(activeDisplayedTurns) { turn in
                            userBubble(turn.question)
                            assistantTurnView(
                                turn,
                                isLastTurn: turn.queryId == activeDisplayedTurns.last?.queryId && !controller.isAskingRemote
                            )
                        }

                        if controller.isAskingRemote || controller.askPartialInterrupted || controller.liveAskActivity.phase == .failed {
                            if let pending = pendingPromptText {
                                userBubble(pending)
                            }
                            streamingAssistantView
                        }

                        Color.clear
                            .frame(height: 8)
                            .id("chat_bottom")
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 12)
                .padding(.bottom, 16)
            }
            .scrollDismissesKeyboard(.interactively)
            .refreshable {
                await controller.flushOutboxQueue()
                await controller.syncDeltaNow(forceFull: false)
                await controller.refreshLiveStatus()
            }
            .onChange(of: controller.streamingAskText) { _, _ in
                withAnimation(.easeOut(duration: 0.12)) {
                    proxy.scrollTo("chat_bottom", anchor: .bottom)
                }
            }
            .onChange(of: controller.askSessionTurns.count) { _, _ in
                withAnimation(.easeOut(duration: 0.2)) {
                    proxy.scrollTo("chat_bottom", anchor: .bottom)
                }
            }
        }
    }

    private var dynamicEmptySuggestions: [String] {
        var list: [String] = []
        if let latest = controller.snapshot.conversationSessions.sorted(by: { $0.updatedAtMs > $1.updatedAtMs }).first {
            let name = latest.title.isEmpty ? "my latest session" : latest.title
            list.append("Summarize decisions & next steps from \(name)")
        }
        let waitingCount = controller.snapshot.commitments.filter { $0.statusName != "COMPLETED" }.count
        if waitingCount > 0 {
            list.append("What am I supposed to do today & what is overdue?")
        }
        list.append("List my meetings & notes from this week")
        list.append("What did we discuss in my recent meetings?")
        return Array(list.prefix(3))
    }

    private var emptyChatWelcomeState: some View {
        let latestSession = controller.snapshot.conversationSessions
            .sorted { $0.updatedAtMs > $1.updatedAtMs }
            .first

        return VStack(spacing: 20) {
            Spacer(minLength: 24)

            VStack(spacing: 10) {
                Image(systemName: "sparkles")
                    .font(.system(size: 28, weight: .semibold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .frame(width: 52, height: 52)
                    .background(SunboPalette.surfaceMuted, in: Circle())

                Text("What can I help with?")
                    .font(.title2.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)

                let activeLlm = controller.liveStatus?.activeLlmModelName ?? "On-Device LLM"
                Text(controller.isReady
                    ? "\(activeLlm) · Calendar, Voice & Custom Tools Ready"
                    : "Vault out of range · Past sessions & tasks in sidebar")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkMuted)
                    .multilineTextAlignment(.center)
            }

            // One-tap Quick Built-In Tools (ChatGPT action strip style)
            HStack(spacing: 8) {
                quickWelcomeToolButton(title: "Timeline", systemImage: "bubble.left.and.text.bubble.right", tint: SunboPalette.heroCoral) {
                    navPath = [.transcriptTimeline(controller.activeChatSessionId)]
                }
                quickWelcomeToolButton(title: "FAQs", systemImage: "sparkles.rectangle.stack", tint: SunboPalette.linkBlue) {
                    showFaqToolsSheet = true
                }
                quickWelcomeToolButton(title: "New Task", systemImage: "checklist", tint: SunboPalette.emerald) {
                    showQuickTaskSheet = true
                }
                quickWelcomeToolButton(title: "Quick Note", systemImage: "note.text.badge.plus", tint: SunboPalette.amber) {
                    showCaptureSheet = true
                }
                quickWelcomeToolButton(
                    title: controller.activeChatSessionId == nil ? "Scope" : "Scoped",
                    systemImage: "scope",
                    tint: controller.activeChatSessionId == nil ? SunboPalette.inkSecondary : SunboPalette.heroCoral
                ) {
                    showScopePickerSheet = true
                }
            }

            VStack(spacing: 8) {
                ForEach(dynamicEmptySuggestions, id: \.self) { prompt in
                    Button {
                        submitPromptText(prompt)
                    } label: {
                        HStack(spacing: 10) {
                            Text(prompt)
                                .font(.subheadline)
                                .foregroundStyle(SunboPalette.inkPrimary)
                                .multilineTextAlignment(.leading)
                            Spacer()
                            Image(systemName: "arrow.up.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkMuted)
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 12)
                        .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                    .disabled(!controller.isReady)
                    .opacity(controller.isReady ? 1 : 0.6)
                }
            }

            HStack(spacing: 10) {
                if let latest = latestSession {
                    Button {
                        navPath.append(.sessionDetail(latest.sessionId))
                    } label: {
                        HStack(spacing: 5) {
                            Image(systemName: "doc.text")
                                .font(.caption2)
                            Text("Latest: \(latest.title.isEmpty ? (UnifiedRecordingMode.fromWire(latest.captureModeName)?.displayName ?? "Session") : latest.title)")
                                .font(.caption.weight(.medium))
                                .lineLimit(1)
                        }
                        .foregroundStyle(SunboPalette.linkBlue)
                        .padding(.horizontal, 11)
                        .padding(.vertical, 7)
                        .background(SunboPalette.linkBlueSoft, in: Capsule())
                    }
                    .buttonStyle(.plain)
                }

                Button {
                    showSettingsSheet = true
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "slider.horizontal.3")
                            .font(.caption2)
                        Text("Custom Prompts")
                            .font(.caption.weight(.medium))
                    }
                    .foregroundStyle(SunboPalette.inkSecondary)
                    .padding(.horizontal, 11)
                    .padding(.vertical, 7)
                    .background(SunboPalette.surfaceMuted, in: Capsule())
                }
                .buttonStyle(.plain)
            }

            Spacer(minLength: 14)
        }
        .frame(maxWidth: .infinity)
    }

    private func quickWelcomeToolButton(
        title: String,
        systemImage: String,
        tint: Color,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            VStack(spacing: 5) {
                Image(systemName: systemImage)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(tint)
                Text(title)
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(SunboPalette.inkSecondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 10)
            .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    private func userBubble(_ text: String) -> some View {
        HStack {
            Spacer(minLength: 48)
            Text(text)
                .font(.subheadline)
                .foregroundStyle(SunboPalette.inkPrimary)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(SunboPalette.tonalPill, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
    }

    private func assistantTurnView(_ turn: AskAnswerState, isLastTurn: Bool) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            MarkdownBlockText(turn.answer)

            CompletedTurnMetadataBar(turn: turn)

            HStack(spacing: 16) {
                Button {
                    SunboClipboard.copySensitive("\(turn.question)\n\n\(turn.answer)")
                    controller.showNotice("Copied answer (auto-expires from clipboard in 60s).")
                } label: {
                    Image(systemName: "doc.on.doc")
                        .font(.caption)
                }
                .buttonStyle(.plain)

                ShareLink(item: "\(turn.question)\n\n\(turn.answer)") {
                    Image(systemName: "square.and.arrow.up")
                        .font(.caption)
                }
                .buttonStyle(.plain)

                Button {
                    controller.createManualTask(
                        title: String(turn.question.prefix(64)),
                        notes: String(turn.answer.prefix(260)),
                        dueLabel: nil,
                        priority: 1
                    )
                    controller.showNotice("Added to Actions.")
                } label: {
                    Image(systemName: "checkmark.circle.badge.plus")
                        .font(.caption)
                }
                .buttonStyle(.plain)

                if !turn.citedSources.isEmpty {
                    Button {
                        activeSourcesTurn = turn
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: "doc.text.magnifyingglass")
                                .font(.caption2)
                            Text("Sources (\(turn.citedSources.count))")
                                .font(.caption2.weight(.semibold))
                        }
                        .foregroundStyle(SunboPalette.linkBlue)
                        .padding(.horizontal, 9)
                        .padding(.vertical, 4)
                        .background(SunboPalette.linkBlueSoft, in: Capsule())
                    }
                    .buttonStyle(.plain)
                }

                Spacer()
            }
            .foregroundStyle(SunboPalette.inkMuted)

            if isLastTurn && !turn.followUpSuggestions.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(turn.followUpSuggestions.prefix(2), id: \.self) { suggestion in
                        Button {
                            submitPromptText(suggestion)
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "arrow.turn.down.right")
                                    .font(.caption2)
                                Text(suggestion)
                                    .font(.caption)
                                    .lineLimit(2)
                                    .multilineTextAlignment(.leading)
                            }
                            .foregroundStyle(SunboPalette.inkSecondary)
                            .padding(.vertical, 3)
                        }
                        .buttonStyle(.plain)
                        .disabled(!controller.isReady || controller.isAskingRemote)
                    }
                }
                .padding(.top, 2)
            }
        }
    }

    private var streamingAssistantView: some View {
        LiveAskActivityCard(
            activity: controller.liveAskActivity,
            streamingText: controller.streamingAskText,
            partialInterrupted: controller.askPartialInterrupted,
            onStop: { controller.stopAskAi() },
            onRetry: { controller.retryLastAsk() },
            onOpenModels: { showSettingsSheet = true }
        )
    }

    // MARK: - Conditional Live Capture / Pipeline Strip Above Composer

    private var iosRecordingActive: Bool {
        let st = controller.iosRecorder.recordingState
        return st == .recording || st == .paused || st == .starting
    }

    @ViewBuilder
    private var activeCaptureOrPipelineStrip: some View {
        let st = controller.liveStatus
        let vaultCapturing = controller.isReady && (controller.isAndroidSessionActive || controller.isAndroidWaitingForArm)
        let vaultPaused = st?.isStandby == true
        let isProcessing = controller.isReady && st != nil && (
            st?.isTranscribing == true || st?.isExtracting == true || (st?.queuedCount ?? 0) > 0 || st?.thermalPaused == true
        )

        if vaultCapturing {
            VStack(spacing: 6) {
                if let capText = controller.liveCaption?.text.trimmingCharacters(in: .whitespacesAndNewlines),
                   !capText.isEmpty,
                   st?.isListening == true {
                    Text(capText)
                        .font(.caption2)
                        .foregroundStyle(SunboPalette.inkSecondary)
                        .lineLimit(2)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 14)
                }

                HStack(spacing: 10) {
                    Circle()
                        .fill(vaultPaused ? SunboPalette.amber : SunboPalette.emerald)
                        .frame(width: 8, height: 8)
                    let modeName = (st?.activeCaptureModeName ?? "AMBIENT") == "MEETING" ? "Meeting" : "Ambient"
                    let clips = st?.sessionClipsCount ?? 0
                    Text(controller.isAndroidWaitingForArm
                        ? "Tap Android to confirm mic"
                        : "\(modeName) \(vaultPaused ? "Paused" : "Live") · \(clips) clip\(clips == 1 ? "" : "s")")
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .lineLimit(1)

                    Spacer()

                    if !vaultPaused && !controller.isAndroidWaitingForArm {
                        Button {
                            controller.addActiveBookmark(label: "Highlight")
                        } label: {
                            Image(systemName: "bookmark.fill")
                                .font(.caption)
                                .foregroundStyle(SunboPalette.amber)
                                .padding(6)
                                .background(SunboPalette.amberSoft, in: Circle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Bookmark Moment")
                    }

                    Button {
                        controller.controlCapture(vaultPaused ? .resumeStandby : .pauseStandby)
                    } label: {
                        Image(systemName: vaultPaused ? "mic.fill" : "pause.fill")
                            .font(.caption)
                            .foregroundStyle(vaultPaused ? SunboPalette.emerald : SunboPalette.inkPrimary)
                            .padding(6)
                            .background(SunboPalette.surfaceMuted, in: Circle())
                    }
                    .buttonStyle(.plain)

                    Button {
                        showStopVaultAlert = true
                    } label: {
                        Image(systemName: "stop.fill")
                            .font(.caption)
                            .foregroundStyle(.white)
                            .padding(6)
                            .background(SunboPalette.heroCoral, in: Circle())
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(SunboPalette.surface, in: Capsule())
                .overlay(Capsule().stroke(SunboPalette.border, lineWidth: 1))
                .padding(.horizontal, 14)
            }
            .padding(.bottom, 4)
        } else if iosRecordingActive {
            let iosPaused = controller.iosRecorder.recordingState == .paused
            HStack(spacing: 10) {
                Circle()
                    .fill(iosPaused ? SunboPalette.amber : SunboPalette.heroCoral)
                    .frame(width: 8, height: 8)
                Text("iPhone \(controller.iosRecorder.activeMode?.displayName ?? "Voice") · \(SunboFormatters.formatDurationMs(Int64(controller.iosRecorder.recordingDurationSeconds * 1000)))")
                    .font(.caption.weight(.semibold).monospacedDigit())
                    .foregroundStyle(SunboPalette.inkPrimary)
                Spacer()
                Button {
                    Task {
                        if iosPaused { await controller.resumeIphoneRecording() } else { await controller.pauseIphoneRecording() }
                    }
                } label: {
                    Image(systemName: iosPaused ? "mic.fill" : "pause.fill")
                        .font(.caption)
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .padding(6)
                        .background(SunboPalette.surfaceMuted, in: Circle())
                }
                .buttonStyle(.plain)
                Button {
                    Task { await controller.stopIphoneRecording() }
                } label: {
                    Image(systemName: "stop.fill")
                        .font(.caption)
                        .foregroundStyle(.white)
                        .padding(6)
                        .background(SunboPalette.heroCoral, in: Circle())
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(SunboPalette.surface, in: Capsule())
            .overlay(Capsule().stroke(SunboPalette.border, lineWidth: 1))
            .padding(.horizontal, 14)
            .padding(.bottom, 4)
        } else if isProcessing, let st {
            let stageName = st.thermalPaused
                ? "Vault thermal cooldown — audio safe in queue"
                : "\(SunboFormatters.formatHumanEnum(st.pipelineStageName ?? (st.isTranscribing ? "TRANSCRIBING" : "SUMMARIZING")))\(st.estimatedQueueSecondsRemaining > 0 ? " (~\(st.estimatedQueueSecondsRemaining)s)" : "")"
            HStack(spacing: 8) {
                ProgressView()
                    .controlSize(.mini)
                Text(stageName)
                    .font(.caption)
                    .foregroundStyle(st.thermalPaused ? SunboPalette.amber : SunboPalette.inkSecondary)
                    .lineLimit(1)
                Spacer()
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 4)
        }
    }

    // MARK: - Active Context Bar (Scope / Custom Prompt Indicator)

    @ViewBuilder
    private var activeChatContextBar: some View {
        let scopedSession = controller.activeChatSessionId.flatMap { sid in
            controller.snapshot.conversationSessions.first(where: { $0.sessionId == sid })
        }
        let hasCustomPrompt = !controller.keyBundle.effectiveCustomPromptInstructions
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .isEmpty
        let toolMode = controller.keyBundle.effectiveAskToolPolicyMode
        let thinkingPref = controller.thinkingModePreference

        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                Menu {
                    ForEach(ThinkingModePreference.allCases) { mode in
                        Button {
                            controller.thinkingModePreference = mode
                        } label: {
                            HStack {
                                Text(mode.displayName)
                                if controller.thinkingModePreference == mode {
                                    Image(systemName: "checkmark")
                                }
                            }
                        }
                    }
                } label: {
                    Label("Think: \(thinkingPref.shortLabel)", systemImage: "brain")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(thinkingPref == .off ? SunboPalette.inkMuted : SunboPalette.amber)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(thinkingPref == .off ? SunboPalette.surfaceMuted : SunboPalette.amberSoft, in: Capsule())
                }

                if let sess = scopedSession {
                        let label = sess.title.isEmpty
                            ? (UnifiedRecordingMode.fromWire(sess.captureModeName)?.displayName ?? "Session")
                            : sess.title
                        HStack(spacing: 6) {
                            Button {
                                showScopePickerSheet = true
                            } label: {
                                Label("Scope: \(label)", systemImage: "scope")
                                    .font(.caption2.weight(.semibold))
                                    .lineLimit(1)
                            }
                            .buttonStyle(.plain)

                            Button {
                                controller.setChatScopeSession(nil)
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .font(.caption2)
                            }
                            .buttonStyle(.plain)
                        }
                        .foregroundStyle(SunboPalette.heroCoral)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(SunboPalette.heroCoralSoft, in: Capsule())
                    }

                    if hasCustomPrompt {
                        Button {
                            showSettingsSheet = true
                        } label: {
                            Label("Custom Prompt On", systemImage: "slider.horizontal.3")
                                .font(.caption2.weight(.semibold))
                        }
                        .buttonStyle(.plain)
                        .foregroundStyle(SunboPalette.linkBlue)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(SunboPalette.linkBlueSoft, in: Capsule())
                    }

                    if toolMode != "AUTO_ALL" {
                        Button {
                            showSettingsSheet = true
                        } label: {
                            Label(toolMode == "READ_ONLY" ? "Tools: Lookup Only" : "Tools: Off", systemImage: "wrench")
                                .font(.caption2.weight(.semibold))
                        }
                        .buttonStyle(.plain)
                        .foregroundStyle(SunboPalette.amber)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(SunboPalette.surfaceMuted, in: Capsule())
                    }
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 6)
        }
    }

    // MARK: - ChatGPT Floating Composer Bar

    private var chatComposerBar: some View {
        let trimmed = questionText.trimmingCharacters(in: .whitespacesAndNewlines)

        return HStack(alignment: .bottom, spacing: 8) {
            Menu {
                Section("Quick Built-in Tools") {
                    Button {
                        showFaqToolsSheet = true
                    } label: {
                        Label("FAQs & Custom Prompts…", systemImage: "sparkles.rectangle.stack")
                    }
                    Button {
                        showQuickTaskSheet = true
                    } label: {
                        Label("Add Task / Reminder…", systemImage: "checklist")
                    }
                    Button {
                        showCaptureSheet = true
                    } label: {
                        Label("Save Quick Text Note…", systemImage: "note.text.badge.plus")
                    }
                    Button {
                        showScopePickerSheet = true
                    } label: {
                        Label(
                            controller.activeChatSessionId == nil ? "Scope Chat to Session…" : "Change Chat Scope…",
                            systemImage: "scope"
                        )
                    }
                    Button {
                        showRenameSpeakerSheet = true
                    } label: {
                        Label("Rename Diarized Speaker…", systemImage: "person.crop.circle.badge.checkmark")
                    }
                    .disabled(controller.snapshot.conversationSessions.isEmpty)
                    Button {
                        submitPromptText("Summarize my latest meeting end-to-end with decisions and action items")
                    } label: {
                        Label("Summarize Latest Meeting", systemImage: "doc.text.magnifyingglass")
                    }
                    .disabled(!controller.isReady)
                    Button {
                        controller.generateReport(.dailyExecutiveBriefing)
                    } label: {
                        Label("Generate Today's Brief", systemImage: "newspaper")
                    }
                    .disabled(!controller.isReady)
                }

                Section("Record on Sovereign Vault") {
                    Button {
                        Task { await controller.startAndroidRecording(.meeting) }
                    } label: {
                        Label("Start Meeting", systemImage: "person.2.wave.2")
                    }
                    .disabled(!controller.isReady || controller.isAndroidSessionActive)

                    Button {
                        namedMeetingTitle = ""
                        showNamedMeetingAlert = true
                    } label: {
                        Label("Named Meeting…", systemImage: "square.and.pencil")
                    }
                    .disabled(!controller.isReady || controller.isAndroidSessionActive)

                    Button {
                        Task { await controller.startAndroidRecording(.ambient) }
                    } label: {
                        Label("Start Ambient Listening", systemImage: "mic.fill")
                    }
                    .disabled(!controller.isReady || controller.isAndroidSessionActive)
                }

                Section("Capture on iPhone") {
                    Button {
                        Task { await controller.startIphoneRecording(.voiceJournal) }
                    } label: {
                        Label("Voice Journal", systemImage: "book.closed")
                    }
                    Button {
                        Task { await controller.startQuickCaptureOneTap() }
                    } label: {
                        Label("1-Tap Quick Voice", systemImage: "iphone")
                    }
                }

                Section("Settings") {
                    Button {
                        showSettingsSheet = true
                    } label: {
                        Label("Customize Tool Prompts & AI…", systemImage: "slider.horizontal.3")
                    }
                }
            } label: {
                Image(systemName: "plus")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(SunboPalette.inkSecondary)
                    .frame(width: 34, height: 34)
                    .background(SunboPalette.surfaceMuted, in: Circle())
            }

            TextField("Message Sunbo", text: $questionText, axis: .vertical)
                .lineLimit(1...5)
                .focused($composerFocused)
                .font(.subheadline)
                .padding(.vertical, 7)
                .onSubmit {
                    if !trimmed.isEmpty { submitCurrentComposer() }
                }

            if controller.isAskingRemote {
                Button {
                    controller.stopAskAi()
                } label: {
                    Image(systemName: "stop.fill")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(.white)
                        .frame(width: 34, height: 34)
                        .background(SunboPalette.heroCoral, in: Circle())
                }
                .buttonStyle(.plain)
            } else if !trimmed.isEmpty {
                Button(action: submitCurrentComposer) {
                    Image(systemName: "arrow.up")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(controller.isReady ? SunboPalette.onInkPrimary : .white)
                        .frame(width: 34, height: 34)
                        .background(controller.isReady ? SunboPalette.inkPrimary : SunboPalette.inkMuted.opacity(0.45), in: Circle())
                }
                .buttonStyle(.plain)
                .disabled(!controller.isReady)
            } else {
                Menu {
                    if controller.isReady && controller.isAndroidSessionActive {
                        Button {
                            controller.addActiveBookmark(label: "Highlight")
                        } label: {
                            Label("Bookmark Moment", systemImage: "bookmark.fill")
                        }
                        Button {
                            showStopVaultAlert = true
                        } label: {
                            Label("Pause / Stop Vault Mic", systemImage: "stop.circle")
                        }
                    } else {
                        Button {
                            Task { await controller.startAndroidRecording(.meeting) }
                        } label: {
                            Label("Record Meeting (Vault)", systemImage: "person.2.wave.2")
                        }
                        .disabled(!controller.isReady)

                        Button {
                            Task { await controller.startAndroidRecording(.ambient) }
                        } label: {
                            Label("Start Ambient (Vault)", systemImage: "mic.fill")
                        }
                        .disabled(!controller.isReady)

                        Button {
                            Task { await controller.startQuickCaptureOneTap() }
                        } label: {
                            Label("1-Tap Quick Voice (iPhone)", systemImage: "iphone")
                        }
                    }
                } label: {
                    Image(systemName: controller.isAndroidSessionActive ? "waveform" : "mic.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(controller.isAndroidSessionActive ? .white : SunboPalette.onInkPrimary)
                        .frame(width: 34, height: 34)
                        .background(controller.isAndroidSessionActive ? SunboPalette.emerald : SunboPalette.inkPrimary, in: Circle())
                }
                .accessibilityLabel("Capture Options")
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background(SunboPalette.surface, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
    }

    // MARK: - Slide-Over Left Sidebar Drawer (ChatGPT Style)

    private var filteredHistoryItems: [RemoteAskAuditDto] {
        let q = drawerSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let base = controller.snapshot.askHistory
        guard !q.isEmpty else { return Array(base.prefix(25)) }
        return base.filter { $0.question.lowercased().contains(q) || $0.answer.lowercased().contains(q) }
    }

    private var filteredSessionItems: [RemoteConversationSessionDto] {
        let q = drawerSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let sorted = controller.snapshot.conversationSessions.sorted { $0.updatedAtMs > $1.updatedAtMs }
        guard !q.isEmpty else { return Array(sorted.prefix(3)) }
        return sorted.filter { $0.title.lowercased().contains(q) || $0.captureModeName.lowercased().contains(q) }
    }

    private var sidebarDrawer: some View {
        let openActionsCount = controller.snapshot.commitments.filter { $0.statusName != "COMPLETED" && $0.statusName != "CANCELLED" }.count
            + controller.snapshot.tasks.filter { $0.statusName == "OPEN" }.count

        return VStack(spacing: 0) {
            // Drawer Search Bar
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .font(.caption)
                    .foregroundStyle(SunboPalette.inkMuted)
                TextField("Search", text: $drawerSearchQuery)
                    .font(.subheadline)
                if !drawerSearchQuery.isEmpty {
                    Button { drawerSearchQuery = "" } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.caption)
                            .foregroundStyle(SunboPalette.inkMuted)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(SunboPalette.surfaceMuted, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .padding(.horizontal, 14)
            .padding(.top, 12)
            .padding(.bottom, 8)

            ScrollView {
                VStack(alignment: .leading, spacing: 4) {
                    drawerNavRow(
                        title: "New Chat",
                        systemImage: "square.and.pencil",
                        badge: nil
                    ) {
                        pendingPromptText = nil
                        controller.startNewAskSession()
                        closeSidebar()
                    }

                    drawerNavRow(
                        title: "Transcript Timeline",
                        systemImage: "bubble.left.and.text.bubble.right",
                        badge: controller.snapshot.segmentsWithTranscripts.isEmpty ? nil : "\(controller.snapshot.segmentsWithTranscripts.count)"
                    ) {
                        closeSidebar()
                        navPath = [.transcriptTimeline(nil)]
                    }

                    drawerNavRow(
                        title: "Sessions",
                        systemImage: "text.bubble",
                        badge: controller.snapshot.conversationSessions.isEmpty ? nil : "\(controller.snapshot.conversationSessions.count)"
                    ) {
                        closeSidebar()
                        navPath = [.sessions]
                    }

                    drawerNavRow(
                        title: "Actions",
                        systemImage: "checklist",
                        badge: openActionsCount == 0 ? nil : "\(openActionsCount)"
                    ) {
                        closeSidebar()
                        navPath = [.actions]
                    }

                    drawerNavRow(
                        title: "2nd Mind & Briefings",
                        systemImage: "brain.head.profile",
                        badge: nil
                    ) {
                        closeSidebar()
                        navPath = [.secondMind]
                    }

                    if !drawerSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !filteredSessionItems.isEmpty {
                        Divider().padding(.vertical, 6)
                        Text("Matching Sessions")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(SunboPalette.inkMuted)
                            .padding(.horizontal, 12)
                        ForEach(filteredSessionItems.prefix(6)) { session in
                            Button {
                                closeSidebar()
                                navPath = [.sessionDetail(session.sessionId)]
                            } label: {
                                Text(session.title.isEmpty ? (UnifiedRecordingMode.fromWire(session.captureModeName)?.displayName ?? "Session") : session.title)
                                    .font(.subheadline)
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                    .lineLimit(1)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 8)
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    if !filteredHistoryItems.isEmpty {
                        Divider().padding(.vertical, 6)
                        Text("Chats")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(SunboPalette.inkMuted)
                            .padding(.horizontal, 12)
                            .padding(.bottom, 2)

                        ForEach(filteredHistoryItems) { item in
                            Button {
                                pendingPromptText = nil
                                controller.openHistoricalAskItem(item)
                                closeSidebar()
                            } label: {
                                Text(item.question)
                                    .font(.subheadline)
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                    .lineLimit(1)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 9)
                                    .background(
                                        controller.latestAskAnswer?.queryId == item.queryId
                                            ? SunboPalette.surfaceMuted
                                            : Color.clear,
                                        in: RoundedRectangle(cornerRadius: 10, style: .continuous)
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
            }

            Divider()

            // Pinned Vault & Settings Footer (ChatGPT account bar style)
            HStack(spacing: 10) {
                Button {
                    closeSidebar()
                    showSettingsSheet = true
                } label: {
                    HStack(spacing: 8) {
                        Circle()
                            .fill(statusDotColor)
                            .frame(width: 8, height: 8)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(controller.keyBundle.pairedServerName ?? "Sovereign Vault")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(SunboPalette.inkPrimary)
                                .lineLimit(1)
                            if let st = controller.liveStatus, controller.isReady {
                                Text("\(st.batteryPct)%\(st.isCharging ? "⚡" : "") · \(SunboFormatters.formatStorageBytes(st.freeStorageBytes))")
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(SunboPalette.inkMuted)
                            } else {
                                Text(controller.linkHealth.label)
                                    .font(.caption2)
                                    .foregroundStyle(SunboPalette.inkMuted)
                            }
                        }
                    }
                }
                .buttonStyle(.plain)

                Spacer()

                Button {
                    closeSidebar()
                    AppEnvironment.shared.privacyLockManager.lockNow()
                } label: {
                    Image(systemName: "lock.fill")
                        .font(.subheadline)
                        .foregroundStyle(SunboPalette.inkMuted)
                        .padding(6)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Lock Sunbo")

                Button {
                    closeSidebar()
                    showSettingsSheet = true
                } label: {
                    Image(systemName: "gearshape")
                        .font(.subheadline)
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .padding(6)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Settings")
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
        }
        .frame(width: 300)
        .frame(maxHeight: .infinity)
        .background(SunboPalette.canvas.ignoresSafeArea())
        .overlay(alignment: .trailing) { Divider() }
    }

    private func drawerNavRow(title: String, systemImage: String, badge: String?, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: systemImage)
                    .font(.subheadline)
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .frame(width: 22)
                Text(title)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(SunboPalette.inkPrimary)
                Spacer()
                if let badge {
                    Text(badge)
                        .font(.caption2.weight(.semibold).monospacedDigit())
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
        }
        .buttonStyle(.plain)
    }

    // MARK: - Helpers

    private func closeSidebar() {
        withAnimation(.easeOut(duration: 0.2)) {
            isSidebarOpen = false
        }
    }

    private func submitCurrentComposer() {
        let q = questionText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return }
        questionText = ""
        composerFocused = false
        submitPromptText(q)
    }

    private func submitPromptText(_ q: String, extraInstruction: String? = nil) {
        let clean = q.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return }
        pendingPromptText = clean
        controller.askQuestion(clean, extraInstruction: extraInstruction)
    }

    private func consumePrefillIfNeeded() {
        guard let pre = controller.prefillAskQuestion?.trimmingCharacters(in: .whitespacesAndNewlines), !pre.isEmpty else {
            return
        }
        controller.prefillAskQuestion = nil
        questionText = pre
        composerFocused = true
    }
}

struct ChatAnswerSourcesSheet: View {
    @Environment(\.dismiss) private var dismiss
    let controller: RemoteSovereignController
    let turn: AskAnswerState
    let onOpenEvidence: (EvidenceLookupTarget) -> Void
    let onOpenMemory: (String) -> Void

    private var spokenTranscriptIds: Set<String> {
        Set(
            controller.snapshot.segmentsWithTranscripts
                .filter { $0.segment.sessionId != "manual_notes" }
                .compactMap { $0.transcript?.transcriptId }
        )
    }

    var body: some View {
        let spoken = spokenTranscriptIds
        NavigationStack {
            List {
                ForEach(turn.citedSources) { src in
                    let isSpoken = !src.transcriptId.isEmpty && spoken.contains(src.transcriptId)
                    let segDeleted = controller.snapshot.segmentsWithTranscripts
                        .first { $0.transcript?.transcriptId == src.transcriptId }?
                        .segment.audioDeleted ?? true
                    Button {
                        if isSpoken {
                            onOpenEvidence(
                                EvidenceLookupTarget(
                                    transcriptId: src.transcriptId,
                                    citationLabel: src.relativeTimestampLabel ?? "S\(src.sourceIndex)",
                                    timestampMs: src.timestampMs,
                                    audioShredded: segDeleted
                                )
                            )
                        } else if let mid = src.memoryId, !mid.isEmpty {
                            onOpenMemory(mid)
                        }
                    } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            HStack(spacing: 6) {
                                Text("S\(src.sourceIndex)")
                                    .font(.caption2.weight(.bold).monospacedDigit())
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(SunboPalette.linkBlue, in: Capsule())
                                Text(src.sourceLabel ?? SunboFormatters.formatHumanEnum(src.ownerType))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                if let rel = src.relativeTimestampLabel {
                                    Text(rel)
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(SunboPalette.linkBlue)
                                }
                            }
                            Text(src.snippet)
                                .font(.caption)
                                .foregroundStyle(SunboPalette.inkSecondary)
                                .lineLimit(3)
                        }
                    }
                    .disabled(!isSpoken && (src.memoryId ?? "").isEmpty)
                }
            }
            .navigationTitle("Sources (\(turn.citedSources.count))")
            .sunboInlineNavigationBar()
            .toolbar {
                ToolbarItem(placement: .sunboLeading) {
                    Button("Close") { dismiss() }
                }
            }
        }
    }
}

struct RootToastBannerHost: View {
    @Bindable var controller: RemoteSovereignController

    var body: some View {
        Group {
            if let banner = controller.banner {
                HStack(spacing: 12) {
                    Text(banner.message)
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(SunboPalette.canvas)
                        .lineLimit(2)

                    Spacer(minLength: 4)

                    if let undoLabel = banner.undoActionLabel {
                        Button(undoLabel) {
                            controller.performBannerUndo()
                        }
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(SunboPalette.goldStar)
                    }

                    Button {
                        controller.dismissBanner()
                    } label: {
                        Image(systemName: "xmark")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(SunboPalette.onInkPrimary.opacity(0.75))
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .background(SunboPalette.inkPrimary)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                .shadow(color: .black.opacity(0.18), radius: 10, y: 4)
                .padding(.horizontal, 16)
                .padding(.bottom, 68)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(.spring(response: 0.3, dampingFraction: 0.85), value: controller.banner)
    }
}

struct ChatFaqAndToolsSheet: View {
    @Environment(\.dismiss) private var dismiss
    let controller: RemoteSovereignController
    let onRunPrompt: (String, String?) -> Void
    let onOpenQuickTask: () -> Void
    let onOpenQuickNote: () -> Void
    let onOpenScopePicker: () -> Void
    let onOpenRenameSpeaker: () -> Void
    let onOpenSettings: () -> Void

    @State private var selectedCategory: String = "Calendar & Ops"

    private let faqCategories: [(name: String, items: [(title: String, prompt: String, icon: String)])] = [
        (
            "Calendar & Ops",
            [
                ("Today's Date & Schedule", "What day, date, and time is it right now?", "clock"),
                ("Open Commitments & Overdue", "What am I supposed to do today and which commitments are overdue?", "checklist"),
                ("Meetings & Notes This Week", "List all my meetings, voice journals, and notes from this week", "calendar"),
                ("Upcoming Friday Deadlines", "What tasks or deadlines are due this Friday or next week?", "calendar.badge.exclamationmark"),
                ("Who Needs My Reply?", "Who is waiting for my response across recent meetings and notes?", "bubble.left.and.bubble.right")
            ]
        ),
        (
            "Meetings & Notes",
            [
                ("Summarize Latest Meeting", "Summarize my latest meeting from start to end with key decisions and action items", "person.2.wave.2"),
                ("Follow-Up Email Draft", "Draft a concise executive follow-up email based on my latest meeting", "envelope"),
                ("Voice Journals vs Notes", "Summarize my recent voice journals and quick captures separately from meetings", "book.closed"),
                ("Bookmarked Highlights", "Show all highlighted or bookmarked moments and key quotes from my sessions", "bookmark"),
                ("All Confirmed Decisions", "List confirmed decisions vs tentative ideas from this week", "checkmark.seal")
            ]
        ),
        (
            "Deals & Risks",
            [
                ("Active Deals & Valuations", "Which companies or deals discussed revenue, funding, or valuations?", "indianrupeesign.circle"),
                ("Postponed Decisions", "What decisions have I postponed or left unresolved?", "pause.circle"),
                ("Recurring Blockers & Risks", "What problems, bottlenecks, or risks keep recurring across meetings?", "exclamationmark.triangle"),
                ("Unanswered Open Questions", "Which open questions from meetings are still unanswered?", "questionmark.circle")
            ]
        )
    ]

    var body: some View {
        NavigationStack {
            List {
                Section("Quick Built-in Vault Tools") {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            toolActionPill("New Task", icon: "checklist", tint: SunboPalette.emerald, action: onOpenQuickTask)
                            toolActionPill("Quick Note", icon: "note.text.badge.plus", tint: SunboPalette.amber, action: onOpenQuickNote)
                            toolActionPill("Scope Session", icon: "scope", tint: SunboPalette.heroCoral, action: onOpenScopePicker)
                            toolActionPill("Rename Speaker", icon: "person.crop.circle.badge.checkmark", tint: SunboPalette.linkBlue, action: onOpenRenameSpeaker)
                            toolActionPill("Prompt Studio", icon: "slider.horizontal.3", tint: SunboPalette.inkPrimary, action: onOpenSettings)
                        }
                        .padding(.vertical, 4)
                    }
                    .listRowInsets(EdgeInsets(top: 6, leading: 12, bottom: 6, trailing: 12))
                }

                Section {
                    let customPrompts = controller.keyBundle.effectiveCustomToolPrompts
                    if customPrompts.isEmpty {
                        Button {
                            onOpenSettings()
                        } label: {
                            Label("Create Custom Tool Prompts in Settings…", systemImage: "plus.circle")
                                .font(.subheadline)
                        }
                    } else {
                        ForEach(customPrompts) { preset in
                            Button {
                                let hint = preset.systemHint.trimmingCharacters(in: .whitespacesAndNewlines)
                                onRunPrompt(preset.prompt, hint.isEmpty ? nil : hint)
                            } label: {
                                HStack(spacing: 12) {
                                    Image(systemName: preset.iconName)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(SunboPalette.linkBlue)
                                        .frame(width: 28, height: 28)
                                        .background(SunboPalette.linkBlueSoft, in: Circle())
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(preset.title)
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(SunboPalette.inkPrimary)
                                        Text(preset.prompt)
                                            .font(.caption)
                                            .foregroundStyle(SunboPalette.inkSecondary)
                                            .lineLimit(2)
                                    }
                                    Spacer()
                                    Image(systemName: "arrow.up.right")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(SunboPalette.inkMuted)
                                }
                            }
                            .disabled(!controller.isReady)
                        }
                    }
                } header: {
                    HStack {
                        Text("Customised Tool Prompts")
                        Spacer()
                        Button("Edit") { onOpenSettings() }
                            .font(.caption2.weight(.semibold))
                    }
                }

                Section {
                    Picker("Category", selection: $selectedCategory) {
                        ForEach(faqCategories, id: \.name) { cat in
                            Text(cat.name).tag(cat.name)
                        }
                    }
                    .pickerStyle(.segmented)
                    .listRowInsets(EdgeInsets(top: 8, leading: 12, bottom: 8, trailing: 12))

                    let currentItems = faqCategories.first(where: { $0.name == selectedCategory })?.items ?? []
                    ForEach(currentItems, id: \.title) { item in
                        Button {
                            onRunPrompt(item.prompt, nil)
                        } label: {
                            HStack(spacing: 12) {
                                Image(systemName: item.icon)
                                    .font(.subheadline)
                                    .foregroundStyle(SunboPalette.inkSecondary)
                                    .frame(width: 24)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(item.title)
                                        .font(.subheadline.weight(.medium))
                                        .foregroundStyle(SunboPalette.inkPrimary)
                                    Text(item.prompt)
                                        .font(.caption)
                                        .foregroundStyle(SunboPalette.inkMuted)
                                        .lineLimit(2)
                                }
                                Spacer()
                                Image(systemName: "arrow.up.right")
                                    .font(.caption)
                                    .foregroundStyle(SunboPalette.inkMuted)
                            }
                        }
                        .disabled(!controller.isReady)
                    }
                } header: {
                    Text("FAQ Prompts")
                }
            }
            .navigationTitle("Prompts & Built-in Tools")
            .sunboInlineNavigationBar()
            .toolbar {
                ToolbarItem(placement: .sunboLeading) {
                    Button("Close") { dismiss() }
                }
            }
        }
    }

    private func toolActionPill(_ title: String, icon: String, tint: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 6) {
                Image(systemName: icon)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(tint)
                Text(title)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(SunboPalette.inkPrimary)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(SunboPalette.tonalPill, in: Capsule())
        }
        .buttonStyle(.plain)
    }
}

struct ChatQuickTaskSheet: View {
    @Environment(\.dismiss) private var dismiss
    let onSave: (String, String, String?, Int) -> Void

    @State private var title = ""
    @State private var notes = ""
    @State private var dueLabel = ""
    @State private var priority = 1

    private let dueQuickPicks = ["Today 6 PM", "Tomorrow 10 AM", "Friday 5 PM", "Next Monday"]

    var body: some View {
        NavigationStack {
            Form {
                Section("Action Item") {
                    TextField("e.g. Send Q4 pricing deck to Rahul", text: $title)
                    TextField("Optional context or owner notes", text: $notes, axis: .vertical)
                        .lineLimit(2...4)
                }

                Section("Due Reminder") {
                    TextField("Due date/time (optional)", text: $dueLabel)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(dueQuickPicks, id: \.self) { pick in
                                Button(pick) {
                                    dueLabel = pick
                                }
                                .font(.caption.weight(.semibold))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(dueLabel == pick ? SunboPalette.linkBlue : SunboPalette.tonalPill, in: Capsule())
                                .foregroundStyle(dueLabel == pick ? .white : SunboPalette.inkSecondary)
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
            .navigationTitle("Quick Task & Reminder")
            .sunboInlineNavigationBar()
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Add Task") {
                        let cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !cleanTitle.isEmpty else { return }
                        let trimmedDue = dueLabel.trimmingCharacters(in: .whitespacesAndNewlines)
                        let cleanDue: String? = trimmedDue.isEmpty ? nil : trimmedDue
                        onSave(cleanTitle, notes.trimmingCharacters(in: .whitespacesAndNewlines), cleanDue, priority)
                        dismiss()
                    }
                    .disabled(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }
}

struct ChatSessionScopeSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Bindable var controller: RemoteSovereignController

    @State private var searchText = ""

    private var filteredSessions: [RemoteConversationSessionDto] {
        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let sorted = controller.snapshot.conversationSessions.sorted { $0.updatedAtMs > $1.updatedAtMs }
        guard !q.isEmpty else { return sorted }
        return sorted.filter { sess in
            sess.title.lowercased().contains(q) ||
                sess.userContext.lowercased().contains(q) ||
                sess.captureModeName.lowercased().contains(q)
        }
    }

    var body: some View {
        NavigationStack {
            List {
                Button {
                    controller.setChatScopeSession(nil)
                    dismiss()
                } label: {
                    HStack {
                        Label("All Vault (Global Meetings, Journals & Notes)", systemImage: "globe")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(SunboPalette.inkPrimary)
                        Spacer()
                        if controller.activeChatSessionId == nil {
                            Image(systemName: "checkmark.circle.fill")
                                .foregroundStyle(SunboPalette.emerald)
                        }
                    }
                }

                Section("Pin Chat to Specific Session") {
                    ForEach(filteredSessions) { sess in
                        scopeSessionRow(sess)
                    }
                }
            }
            .searchable(text: $searchText, prompt: "Filter meetings, journals, notes…")
            .navigationTitle("Chat Knowledge Scope")
            .sunboInlineNavigationBar()
            .toolbar {
                ToolbarItem(placement: .sunboLeading) {
                    Button("Close") { dismiss() }
                }
            }
        }
    }

    private func scopeSessionRow(_ sess: RemoteConversationSessionDto) -> some View {
        let title = sess.title.isEmpty
            ? (UnifiedRecordingMode.fromWire(sess.captureModeName)?.displayName ?? "Session")
            : sess.title
        let modeName = UnifiedRecordingMode.fromWire(sess.captureModeName)?.displayName ?? sess.captureModeName
        return Button {
            controller.setChatScopeSession(sess.sessionId)
            dismiss()
        } label: {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(SunboPalette.inkPrimary)
                    HStack(spacing: 6) {
                        Text(modeName)
                        Text("·")
                        Text(SunboFormatters.formatTimestampShort(sess.updatedAtMs))
                    }
                    .font(.caption2)
                    .foregroundStyle(SunboPalette.inkMuted)
                    if !sess.userContext.isEmpty {
                        Text(sess.userContext)
                            .font(.caption2)
                            .foregroundStyle(SunboPalette.inkSecondary)
                            .lineLimit(1)
                    }
                }
                Spacer()
                if controller.activeChatSessionId == sess.sessionId {
                    Image(systemName: "checkmark.circle.fill")
                        .foregroundStyle(SunboPalette.emerald)
                }
            }
        }
    }
}

struct ChatRenameSpeakerSheet: View {
    @Environment(\.dismiss) private var dismiss
    let controller: RemoteSovereignController

    @State private var selectedSessionId: String = ""
    @State private var oldLabel: String = ""
    @State private var newName: String = ""

    private var availableSessions: [RemoteConversationSessionDto] {
        controller.snapshot.conversationSessions.sorted { $0.updatedAtMs > $1.updatedAtMs }
    }

    private var speakerLabelsInSession: [String] {
        let turns = controller.snapshot.speakerTurns.filter { $0.sessionId == selectedSessionId }
        let labels = turns.compactMap { turn -> String? in
            let disp = turn.speakerDisplayName.trimmingCharacters(in: .whitespacesAndNewlines)
            if !disp.isEmpty { return disp }
            let raw = turn.speakerLabel.trimmingCharacters(in: .whitespacesAndNewlines)
            return raw.isEmpty ? nil : raw
        }
        let unique = Array(NSOrderedSet(array: labels)) as? [String] ?? []
        return unique.isEmpty ? ["Speaker 1", "Speaker 2"] : unique
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Select Session") {
                    Picker("Session", selection: $selectedSessionId) {
                        ForEach(availableSessions) { sess in
                            let label = sess.title.isEmpty
                                ? (UnifiedRecordingMode.fromWire(sess.captureModeName)?.displayName ?? "Session")
                                : sess.title
                            Text(label).tag(sess.sessionId)
                        }
                    }
                }

                Section("Speaker Label to Rename") {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(speakerLabelsInSession, id: \.self) { label in
                                Button(label) {
                                    oldLabel = label
                                }
                                .font(.caption.weight(.semibold))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(oldLabel == label ? SunboPalette.linkBlue : SunboPalette.tonalPill, in: Capsule())
                                .foregroundStyle(oldLabel == label ? .white : SunboPalette.inkSecondary)
                                .buttonStyle(.plain)
                            }
                        }
                    }
                    TextField("Existing label (e.g. Speaker 1)", text: $oldLabel)
                }

                Section("New Speaker Name") {
                    TextField("e.g. Rahul Verma", text: $newName)
                }
            }
            .navigationTitle("Cascade Speaker Rename")
            .sunboInlineNavigationBar()
            .onAppear {
                if selectedSessionId.isEmpty {
                    selectedSessionId = controller.activeChatSessionId
                        ?? availableSessions.first?.sessionId
                        ?? ""
                }
                if oldLabel.isEmpty {
                    oldLabel = speakerLabelsInSession.first ?? "Speaker 1"
                }
            }
            .onChange(of: selectedSessionId) { _, _ in
                if !speakerLabelsInSession.contains(oldLabel) {
                    oldLabel = speakerLabelsInSession.first ?? "Speaker 1"
                }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Rename All") {
                        let cleanOld = oldLabel.trimmingCharacters(in: .whitespacesAndNewlines)
                        let cleanNew = newName.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !selectedSessionId.isEmpty, !cleanOld.isEmpty, !cleanNew.isEmpty else { return }
                        controller.renameSpeakerCluster(
                            sessionId: selectedSessionId,
                            turnId: nil,
                            oldLabel: cleanOld,
                            newName: cleanNew
                        )
                        controller.showNotice("Renamed \(cleanOld) → \(cleanNew) across transcript & actions.")
                        dismiss()
                    }
                    .disabled(selectedSessionId.isEmpty || oldLabel.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || newName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }
}
