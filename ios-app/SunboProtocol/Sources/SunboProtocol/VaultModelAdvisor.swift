import Foundation

public enum ThinkingModePreference: String, CaseIterable, Codable, Sendable, Identifiable {
    case auto = "AUTO"
    case off = "OFF"
    case light = "LIGHT"
    case deep = "DEEP"

    public var id: String { rawValue }

    public var displayName: String {
        switch self {
        case .auto: return "Auto"
        case .off: return "Fast (Off)"
        case .light: return "Light (256)"
        case .deep: return "Deep (512)"
        }
    }

    public var shortLabel: String {
        switch self {
        case .auto: return "Auto"
        case .off: return "Off"
        case .light: return "256"
        case .deep: return "512"
        }
    }

    public var explicitTokenBudget: Int? {
        switch self {
        case .auto: return nil
        case .off: return 0
        case .light: return 256
        case .deep: return 512
        }
    }

    public func resolvedBudget(for model: RemoteModelItemDto?, profile: AskTaskProfile) -> Int {
        guard model?.supportsThinking == true else { return 0 }
        switch self {
        case .auto:
            return profile.prefersThinking ? 256 : 0
        case .off:
            return 0
        case .light:
            return 256
        case .deep:
            return 512
        }
    }
}

public enum AskTaskProfile: String, Sendable, Equatable {
    case fastFact = "FAST_FACT"
    case summary = "SUMMARY"
    case analyticalReasoning = "ANALYTICAL_REASONING"
    case multiStepComparison = "MULTI_STEP_COMPARISON"

    public var displayName: String {
        switch self {
        case .fastFact: return "Quick lookup"
        case .summary: return "Summary"
        case .analyticalReasoning: return "Analytical reasoning"
        case .multiStepComparison: return "Deep comparison"
        }
    }

    public var prefersThinking: Bool {
        self == .analyticalReasoning || self == .multiStepComparison
    }

    public static func classify(prompt: String) -> AskTaskProfile {
        let q = prompt.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let comparisonSignals = [
            "compare", "contrast", "tradeoff", "trade-off", "pros and cons",
            "versus", " vs ", "difference between", "prioritize", "rank ",
            "evaluate", "strategy", "risk analysis", "decision matrix"
        ]
        if comparisonSignals.contains(where: { q.contains($0) }) {
            return .multiStepComparison
        }

        let analyticalSignals = [
            "why ", "how should", "analyze", "analyse", "reason", "explain why",
            "implication", "impact", "plan ", "recommend", "root cause",
            "conflict", "contradict", "inconsistent", "pattern", "trend",
            "critique", "assess", "should i", "should we"
        ]
        if analyticalSignals.contains(where: { q.contains($0) }) || q.count > 180 {
            return .analyticalReasoning
        }

        let summarySignals = [
            "summarize", "summarise", "summary", "brief", "recap",
            "overview", "takeaway", "highlight", "digest", "action item",
            "minutes", "bullet"
        ]
        if summarySignals.contains(where: { q.contains($0) }) {
            return .summary
        }

        return .fastFact
    }
}

public enum ModelReadinessDecision: Sendable, Equatable {
    case readyLoaded(
        model: RemoteModelItemDto,
        taskProfile: AskTaskProfile,
        rationale: String,
        recommendedUpgrade: RemoteModelItemDto?
    )
    case downloadedNotLoaded(
        model: RemoteModelItemDto,
        taskProfile: AskTaskProfile,
        rationale: String,
        loadError: String?
    )
    case downloading(
        model: RemoteModelItemDto,
        taskProfile: AskTaskProfile,
        progress: Float,
        rationale: String
    )
    case notDownloaded(
        recommendedModel: RemoteModelItemDto?,
        alternatives: [RemoteModelItemDto],
        taskProfile: AskTaskProfile,
        rationale: String
    )
    case offline(taskProfile: AskTaskProfile, reason: String)

    public var taskProfile: AskTaskProfile {
        switch self {
        case .readyLoaded(_, let p, _, _),
             .downloadedNotLoaded(_, let p, _, _),
             .downloading(_, let p, _, _),
             .notDownloaded(_, _, let p, _),
             .offline(let p, _):
            return p
        }
    }

    public var targetModel: RemoteModelItemDto? {
        switch self {
        case .readyLoaded(let m, _, _, _),
             .downloadedNotLoaded(let m, _, _, _),
             .downloading(let m, _, _, _):
            return m
        case .notDownloaded(let m, _, _, _):
            return m
        case .offline:
            return nil
        }
    }
}

public enum VaultModelAdvisor {
    /// Evaluates whether the connected Android Sovereign Vault has an appropriate LLM
    /// downloaded and loaded for the given prompt, using real device RAM and model metadata.
    public static func evaluate(
        prompt: String,
        modelsState: SovereignModelsStatePayload?,
        isBleReady: Bool,
        preferredModelOverrideId: String? = nil
    ) -> ModelReadinessDecision {
        let profile = AskTaskProfile.classify(prompt: prompt)
        guard isBleReady else {
            return .offline(
                taskProfile: profile,
                reason: "Connect to Sovereign Vault over Bluetooth to check and run local AI models."
            )
        }
        guard let state = modelsState else {
            return .offline(
                taskProfile: profile,
                reason: "Model inventory has not synced yet from Sovereign Vault."
            )
        }

        let llmModels = state.models.filter { $0.categoryName.uppercased() == "LLM" }
        guard !llmModels.isEmpty else {
            return .notDownloaded(
                recommendedModel: nil,
                alternatives: [],
                taskProfile: profile,
                rationale: "No LLM models were reported by Sovereign Vault."
            )
        }

        let ramGb = Double(state.detectedRamGb)
        let ranked = rankModels(llmModels, detectedRamGb: ramGb, profile: profile, preferredId: preferredModelOverrideId ?? state.preferredLlmModelId)

        // Check if caller explicitly requested a model or if any suitable model is already loaded
        let explicitTarget = preferredModelOverrideId.flatMap { id in llmModels.first(where: { $0.modelId == id }) }
        if let explicit = explicitTarget {
            if explicit.isLoaded {
                return .readyLoaded(
                    model: explicit,
                    taskProfile: profile,
                    rationale: "Using selected model \(explicit.displayName).",
                    recommendedUpgrade: nil
                )
            }
            if isActivelyDownloading(explicit) {
                return .downloading(
                    model: explicit,
                    taskProfile: profile,
                    progress: explicit.downloadProgress,
                    rationale: "\(explicit.displayName) is currently downloading."
                )
            }
            if explicit.isPresent {
                return .downloadedNotLoaded(
                    model: explicit,
                    taskProfile: profile,
                    rationale: "\(explicit.displayName) is downloaded on Vault and ready to load.",
                    loadError: explicit.errorMessage
                )
            }
            return .notDownloaded(
                recommendedModel: explicit,
                alternatives: ranked.filter { $0.modelId != explicit.modelId },
                taskProfile: profile,
                rationale: "\(explicit.displayName) is not downloaded yet."
            )
        }

        // 1. Already loaded LLM? Prefer it immediately so user never waits unnecessarily.
        if let loaded = llmModels.first(where: { $0.isLoaded }) {
            let betterUpgrade = ranked.first(where: {
                $0.modelId != loaded.modelId &&
                $0.supportsThinking &&
                profile.prefersThinking &&
                !loaded.supportsThinking &&
                fitsDeviceRam($0, detectedRamGb: ramGb)
            })
            let rationale: String
            if profile.prefersThinking && loaded.supportsThinking {
                rationale = "\(loaded.displayName) is loaded and supports reasoning for \(profile.displayName.lowercased())."
            } else {
                rationale = "\(loaded.displayName) is loaded and ready."
            }
            return .readyLoaded(
                model: loaded,
                taskProfile: profile,
                rationale: rationale,
                recommendedUpgrade: betterUpgrade
            )
        }

        // 2. Any downloaded LLM ready to load? Choose best ranked present model.
        if let presentBest = ranked.first(where: { $0.isPresent }) {
            let rationale: String
            if profile.prefersThinking && presentBest.supportsThinking {
                rationale = "\(presentBest.displayName) is downloaded and best suited for \(profile.displayName.lowercased())."
            } else {
                rationale = "\(presentBest.displayName) is downloaded on Vault and needs to be loaded into RAM."
            }
            return .downloadedNotLoaded(
                model: presentBest,
                taskProfile: profile,
                rationale: rationale,
                loadError: presentBest.errorMessage
            )
        }

        // 3. Any LLM actively downloading?
        if let downloading = ranked.first(where: { isActivelyDownloading($0) }) {
            return .downloading(
                model: downloading,
                taskProfile: profile,
                progress: downloading.downloadProgress,
                rationale: "Downloading \(downloading.displayName) for \(profile.displayName.lowercased())."
            )
        }

        // 4. Recommend best missing model matching device RAM + task profile
        let recommended = ranked.first
        let alternatives = ranked.dropFirst().map { $0 }
        let rationale: String
        if let rec = recommended {
            let ramLabel = ramGb > 0 ? String(format: "%.1f GB RAM", ramGb) : "your Vault"
            if profile.prefersThinking && rec.supportsThinking {
                rationale = "Best reasoning match for \(ramLabel) and \(profile.displayName.lowercased()): \(rec.displayName)."
            } else {
                rationale = "Recommended for \(ramLabel): \(rec.displayName) (~\(rec.approxDownloadMb) MB)."
            }
        } else {
            rationale = "Download a local LLM on Sovereign Vault to answer questions offline."
        }
        return .notDownloaded(
            recommendedModel: recommended,
            alternatives: Array(alternatives),
            taskProfile: profile,
            rationale: rationale
        )
    }

    /// True if a deterministic local Vault clock/catalog/greeting/open-task query can answer without loading an LLM.
    public static func isLikelyDeterministicFastPath(prompt: String) -> Bool {
        let trimmed = prompt.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let cleaned = trimmed
            .replacingOccurrences(of: "[^a-z0-9\\s']", with: " ", options: .regularExpression)
            .replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespaces)
        let exactGreetings: Set<String> = [
            "hi", "hii", "hiii", "hello", "hey", "hey sunbo", "hi sunbo", "hello sunbo",
            "good morning", "good afternoon", "good evening", "gm", "yo", "namaste",
            "thanks", "thank you", "thank u", "thx", "ok", "okay", "cool", "great",
            "nice", "got it", "how are you", "who are you", "what can you do",
            "help", "status", "vault status", "are you there", "are you ready", "test", "ping"
        ]
        if exactGreetings.contains(cleaned) {
            return true
        }
        let exactSignals = [
            "what day", "what date", "what time", "current time", "today's date",
            "date and time", "what is the date", "what is the time", "which day is it",
            "list my meetings", "list all my meetings", "list all meetings", "list meetings",
            "list my sessions", "list all my sessions", "list all sessions", "list sessions",
            "how many meetings", "how many sessions", "how many recordings",
            "what tasks do i have", "list my tasks", "list all my tasks", "list tasks",
            "my open tasks", "show my tasks", "show tasks", "open tasks",
            "what am i supposed to do", "my to-do list", "my todo list", "pending tasks"
        ]
        return exactSignals.contains(where: { trimmed.contains($0) })
    }

    private static func isActivelyDownloading(_ model: RemoteModelItemDto) -> Bool {
        let st = model.downloadState.uppercased()
        return st == "DOWNLOADING" || st == "QUEUED" || st == "PREPARING" || st == "VERIFYING"
    }

    private static func fitsDeviceRam(_ model: RemoteModelItemDto, detectedRamGb: Double) -> Bool {
        guard detectedRamGb > 0 else { return true }
        let id = model.modelId.lowercased()
        if id.contains("e4b") || id.contains("4b") {
            return detectedRamGb >= 13.0
        }
        if id.contains("e2b") || id.contains("2b") {
            return detectedRamGb >= 8.5
        }
        return true
    }

    private static func rankModels(
        _ models: [RemoteModelItemDto],
        detectedRamGb: Double,
        profile: AskTaskProfile,
        preferredId: String?
    ) -> [RemoteModelItemDto] {
        models.sorted { a, b in
            let sa = score(a, detectedRamGb: detectedRamGb, profile: profile, preferredId: preferredId)
            let sb = score(b, detectedRamGb: detectedRamGb, profile: profile, preferredId: preferredId)
            if sa != sb { return sa > sb }
            return a.approxDownloadMb < b.approxDownloadMb
        }
    }

    private static func score(
        _ model: RemoteModelItemDto,
        detectedRamGb: Double,
        profile: AskTaskProfile,
        preferredId: String?
    ) -> Int {
        var s = 0
        let id = model.modelId.lowercased()
        let fits = fitsDeviceRam(model, detectedRamGb: detectedRamGb)
        if fits { s += 200 } else { s -= 150 }

        if model.isLoaded { s += 80 }
        if model.isPresent { s += 40 }
        if isActivelyDownloading(model) { s += 20 }

        if let pref = preferredId, !pref.isEmpty, model.modelId == pref {
            s += 25
        }

        if profile.prefersThinking && model.supportsThinking {
            s += 60
        } else if !profile.prefersThinking && model.approxDownloadMb <= 1_400 {
            s += 15
        }

        // Hardware-aware sweet-spot model preference
        if detectedRamGb >= 13.0 {
            if id.contains("gemma-4-e4b") { s += 55 }
            else if id.contains("gemma-4-e2b") { s += 40 }
            else if id.contains("qwen3-1.7b") { s += 30 }
        } else if detectedRamGb >= 8.5 {
            if id.contains("gemma-4-e2b") { s += 55 }
            else if id.contains("qwen3-1.7b") { s += 40 }
            else if id.contains("gemma-4-e4b") { s -= 40 }
        } else {
            if id.contains("qwen3-1.7b") { s += 55 }
            else if id.contains("1.5b") || id.contains("1b") { s += 35 }
            else if id.contains("e2b") { s -= 30 }
            else if id.contains("e4b") { s -= 80 }
        }

        return s
    }

    public static func summarizeStation(modelsState state: SovereignModelsStatePayload) -> VaultModelStationSummary {
        let specs: [(category: String, label: String, preferredId: String)] = [
            ("LLM", "Text", state.preferredLlmModelId),
            ("ASR", "Speech", state.activeAsrBackendId),
            ("EMBEDDINGS", "Search", state.activeEmbeddingBackendId)
        ]
        let ramGb = Double(state.detectedRamGb)
        let freeGb = Double(state.freeStorageBytes) / (1024.0 * 1024.0 * 1024.0)

        var categoryStations: [ModelCategoryStation] = []
        var unloadedLoadQueue: [RemoteModelItemDto] = []
        var missing: [ModelCategoryStation] = []
        var everyPresentCategoryHasSingle = true

        for spec in specs {
            let group = state.models.filter { $0.categoryName.uppercased() == spec.category }
            let realDownloaded = group.filter { $0.isPresent && !$0.isVirtualSharedLlm }
            let virtualLoaded = group.first(where: { $0.isVirtualSharedLlm && $0.isLoaded })
            let loaded = group.first(where: { $0.isLoaded }) ?? virtualLoaded
            let downloadingItem = group.first(where: { isActivelyDownloading($0) })

            let recommendedDownload: RemoteModelItemDto?
            if realDownloaded.isEmpty && loaded == nil {
                let notPresent = group.filter { !$0.isPresent && !$0.isVirtualSharedLlm }
                let fitsStorage = notPresent.filter { item in
                    state.freeStorageBytes <= 0 || Double(item.approxDownloadMb) * 1.4 <= freeGb * 1024.0
                }
                let pool = fitsStorage.isEmpty ? notPresent : fitsStorage
                recommendedDownload = rankModels(
                    pool,
                    detectedRamGb: ramGb,
                    profile: .summary,
                    preferredId: spec.preferredId
                ).first
            } else {
                recommendedDownload = nil
            }

            let station = ModelCategoryStation(
                categoryName: spec.category,
                displayLabel: spec.label,
                loadedModel: loaded,
                downloadedModels: realDownloaded,
                recommendedDownload: recommendedDownload,
                isDownloading: downloadingItem != nil,
                downloadProgress: downloadingItem?.downloadProgress ?? 0
            )
            categoryStations.append(station)

            if loaded == nil && !realDownloaded.isEmpty {
                if realDownloaded.count > 1 {
                    everyPresentCategoryHasSingle = false
                }
                let preferred = realDownloaded.first(where: { $0.modelId == spec.preferredId }) ?? realDownloaded.first
                if let preferred {
                    unloadedLoadQueue.append(preferred)
                }
            } else if loaded == nil && realDownloaded.isEmpty {
                missing.append(station)
            }
        }

        let allCoreLoaded = categoryStations.allSatisfy { $0.isLoaded }
        let canOneClickLoadAll = !unloadedLoadQueue.isEmpty && everyPresentCategoryHasSingle

        let ramText = state.detectedRamGb > 0 ? String(format: "%.1f GB RAM", state.detectedRamGb) : "Unknown RAM"
        let storageText = state.freeStorageBytes > 0 ? String(format: "%.1f GB free", freeGb) : "Storage unknown"
        let profileText = state.activeProfileLabel.isEmpty ? "Standard" : state.activeProfileLabel
        let capacityLabel = "\(ramText) • \(storageText) • \(profileText)"

        return VaultModelStationSummary(
            categories: categoryStations,
            detectedRamGb: state.detectedRamGb,
            freeStorageBytes: state.freeStorageBytes,
            activeProfileLabel: profileText,
            totalPssMb: state.totalPssMb,
            hardPssLimitMb: state.hardPssLimitMb,
            allCoreLoaded: allCoreLoaded,
            unloadedDownloadedModelsTextFirst: unloadedLoadQueue,
            canOneClickLoadAll: canOneClickLoadAll,
            missingCategories: missing,
            capacitySummaryLabel: capacityLabel
        )
    }
}

public struct ModelCategoryStation: Sendable, Equatable, Identifiable {
    public var id: String { categoryName }
    public let categoryName: String
    public let displayLabel: String
    public let loadedModel: RemoteModelItemDto?
    public let downloadedModels: [RemoteModelItemDto]
    public let recommendedDownload: RemoteModelItemDto?
    public let isDownloading: Bool
    public let downloadProgress: Float

    public var isLoaded: Bool { loadedModel != nil }
    public var isDownloaded: Bool { loadedModel != nil || !downloadedModels.isEmpty }
    public var hasSingleDownload: Bool { downloadedModels.count == 1 }
}

public struct VaultModelStationSummary: Sendable, Equatable {
    public let categories: [ModelCategoryStation]
    public let detectedRamGb: Float
    public let freeStorageBytes: Int64
    public let activeProfileLabel: String
    public let totalPssMb: Int
    public let hardPssLimitMb: Int
    public let allCoreLoaded: Bool
    public let unloadedDownloadedModelsTextFirst: [RemoteModelItemDto]
    public let canOneClickLoadAll: Bool
    public let missingCategories: [ModelCategoryStation]
    public let capacitySummaryLabel: String
}
