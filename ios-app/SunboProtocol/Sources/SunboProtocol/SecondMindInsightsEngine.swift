import Foundation

public struct DailyActivityPoint: Sendable, Equatable, Identifiable {
    public var id: String { dayLabel }
    public let dayLabel: String
    public let clipsCount: Int
    public let memoriesCount: Int
    public let spokenSeconds: Int

    public init(dayLabel: String, clipsCount: Int, memoriesCount: Int, spokenSeconds: Int) {
        self.dayLabel = dayLabel
        self.clipsCount = clipsCount
        self.memoriesCount = memoriesCount
        self.spokenSeconds = spokenSeconds
    }
}

public struct CategoryShareItem: Sendable, Equatable, Identifiable {
    public var id: String { categoryName }
    public let categoryName: String
    public let count: Int
    public let fraction: Double

    public init(categoryName: String, count: Int, fraction: Double) {
        self.categoryName = categoryName
        self.count = count
        self.fraction = fraction
    }
}

public struct SecondMindInsightsSnapshot: Sendable, Equatable {
    public let todayClipsCount: Int
    public let todaySpokenSeconds: Int
    public let todayMemoriesCount: Int
    public let captureStreakDays: Int
    public let pinnedCount: Int
    public let openTasksCount: Int
    public let completedTasksCount: Int
    public let englishCount: Int
    public let hindiCount: Int
    public let otherLangCount: Int
    public let last7Days: [DailyActivityPoint]
    public let topCategories: [CategoryShareItem]
    public let cleanTopEntities: [RemoteEntityDto]

    public static let empty = SecondMindInsightsSnapshot(
        todayClipsCount: 0,
        todaySpokenSeconds: 0,
        todayMemoriesCount: 0,
        captureStreakDays: 0,
        pinnedCount: 0,
        openTasksCount: 0,
        completedTasksCount: 0,
        englishCount: 0,
        hindiCount: 0,
        otherLangCount: 0,
        last7Days: [],
        topCategories: [],
        cleanTopEntities: []
    )
}

/// Pure Swift port of Android's `SecondMindInsightsEngine` + `EntityHygiene`.
public enum SecondMindInsightsEngine {
    private static let stopEntities: Set<String> = [
        "the", "and", "for", "that", "this", "with", "from", "have", "will", "about",
        "today", "tomorrow", "yesterday", "meeting", "note", "notes", "thing", "things",
        "just", "okay", "yeah", "well", "like", "also", "some", "none", "null", "unknown"
    ]

    public static func compute(
        segments: [MirroredSegmentWithTranscript],
        memories: [RemoteMemoryDto],
        tasks: [RemoteTaskDto],
        entities: [RemoteEntityDto],
        now: Date = Date()
    ) -> SecondMindInsightsSnapshot {
        let cal = Calendar.current
        let startOfToday = cal.startOfDay(for: now)
        let todayStartMs = Int64(startOfToday.timeIntervalSince1970 * 1000)

        var todayClips = 0
        var todaySpokenMs: Int64 = 0
        var enCount = 0
        var hiCount = 0
        var otherCount = 0
        var activeDays = Set<Date>()

        for item in segments {
            let seg = item.segment
            if seg.durationMs > 0 {
                let d = Date(timeIntervalSince1970: Double(seg.startTimestampMs) / 1000.0)
                activeDays.insert(cal.startOfDay(for: d))
                if seg.startTimestampMs >= todayStartMs {
                    todayClips += 1
                    todaySpokenMs += seg.durationMs
                }
            }
            if let lang = item.transcript?.language.lowercased() {
                if lang.hasPrefix("en") { enCount += 1 }
                else if lang.hasPrefix("hi") { hiCount += 1 }
                else { otherCount += 1 }
            }
        }

        let todayMemories = memories.filter { $0.sourceTimestampMs >= todayStartMs }.count
        for m in memories {
            let d = Date(timeIntervalSince1970: Double(m.sourceTimestampMs) / 1000.0)
            activeDays.insert(cal.startOfDay(for: d))
        }

        // Capture streak ending today or yesterday
        var streak = 0
        var cursorDay = activeDays.contains(startOfToday)
            ? startOfToday
            : (cal.date(byAdding: .day, value: -1, to: startOfToday) ?? startOfToday)
        while activeDays.contains(cursorDay) {
            streak += 1
            guard let prev = cal.date(byAdding: .day, value: -1, to: cursorDay) else { break }
            cursorDay = prev
        }

        // 7-day activity histogram
        let dayFmt = DateFormatter()
        dayFmt.dateFormat = "EEE"
        var last7: [DailyActivityPoint] = []
        for offset in stride(from: 6, through: 0, by: -1) {
            let dayStart = cal.date(byAdding: .day, value: -offset, to: startOfToday) ?? startOfToday
            let dayEnd = cal.date(byAdding: .day, value: 1, to: dayStart) ?? dayStart
            let sMs = Int64(dayStart.timeIntervalSince1970 * 1000)
            let eMs = Int64(dayEnd.timeIntervalSince1970 * 1000)
            let daySegs = segments.filter { $0.segment.durationMs > 0 && $0.segment.startTimestampMs >= sMs && $0.segment.startTimestampMs < eMs }
            let dayMems = memories.filter { $0.sourceTimestampMs >= sMs && $0.sourceTimestampMs < eMs }
            let secs = Int(daySegs.reduce(Int64(0)) { $0 + $1.segment.durationMs } / 1000)
            last7.append(DailyActivityPoint(dayLabel: dayFmt.string(from: dayStart), clipsCount: daySegs.count, memoriesCount: dayMems.count, spokenSeconds: secs))
        }

        // Category breakdown
        var catCounts: [String: Int] = [:]
        for m in memories {
            catCounts[m.categoryName, default: 0] += 1
        }
        let totalMems = max(1, memories.count)
        let topCats = catCounts
            .sorted { $0.value > $1.value }
            .prefix(6)
            .map { CategoryShareItem(categoryName: $0.key, count: $0.value, fraction: Double($0.value) / Double(totalMems)) }

        let cleanEntities = entities.filter { e in
            let norm = e.normalizedName.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            return norm.count >= 2 && !stopEntities.contains(norm)
        }

        return SecondMindInsightsSnapshot(
            todayClipsCount: todayClips,
            todaySpokenSeconds: Int(todaySpokenMs / 1000),
            todayMemoriesCount: todayMemories,
            captureStreakDays: streak,
            pinnedCount: memories.filter(\.isPinned).count,
            openTasksCount: tasks.filter { $0.statusName == "OPEN" }.count,
            completedTasksCount: tasks.filter { $0.statusName == "DONE" }.count,
            englishCount: enCount,
            hindiCount: hiCount,
            otherLangCount: otherCount,
            last7Days: last7,
            topCategories: topCats,
            cleanTopEntities: Array(cleanEntities.prefix(16))
        )
    }
}
