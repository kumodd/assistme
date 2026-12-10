import SwiftUI

/// Sunbo — Your 2nd Mind (Google AI Edge Gallery Expressive Editorial Light Palette).
/// Exact visual parity with the Android Sunbo Primary & Sovereign Vault design system.
public enum SunboPalette {
    public static let canvas = Color(hex: 0xFFF5F5)
    public static let surface = Color.white
    public static let surfaceMuted = Color(hex: 0xF8F9FA)
    public static let border = Color(hex: 0xECE2E2)
    public static let borderSubtle = Color(hex: 0xF1E8E8)

    public static let heroCoral = Color(hex: 0xDE4A41)
    public static let heroCoralSoft = Color(hex: 0xFDECEB)

    public static let linkBlue = Color(hex: 0x32628D)
    public static let linkBlueSoft = Color(hex: 0xE8F1F8)

    public static let emerald = Color(hex: 0x1E8E3E)
    public static let emeraldSoft = Color(hex: 0xE6F4EA)

    public static let amber = Color(hex: 0xB06000)
    public static let amberSoft = Color(hex: 0xFEF7E0)

    public static let goldStar = Color(hex: 0xFCC934)
    public static let tonalPill = Color(hex: 0xF0F4F9)
    public static let tonalPillBorder = Color(hex: 0xDDE5EE)

    public static let inkPrimary = Color(hex: 0x1F1F1F)
    public static let inkSecondary = Color(hex: 0x444746)
    public static let inkMuted = Color(hex: 0x747775)
}

public extension Color {
    init(hex: UInt32, opacity: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: opacity)
    }
}

public enum SunboFormatters {
    public static func greetingForCurrentHour(date: Date = Date()) -> String {
        let hr = Calendar.current.component(.hour, from: date)
        switch hr {
        case 5..<12: return "Good morning"
        case 12..<17: return "Good afternoon"
        case 17..<22: return "Good evening"
        default: return "Good night"
        }
    }

    public static func formatDurationFriendly(seconds: Int) -> String {
        let clamped = max(0, seconds)
        if clamped < 60 { return "\(clamped)s" }
        let m = clamped / 60
        let s = clamped % 60
        if m < 60 {
            return s == 0 ? "\(m)m" : "\(m)m \(s)s"
        }
        let h = m / 60
        let remM = m % 60
        return remM == 0 ? "\(h)h" : "\(h)h \(remM)m"
    }

    public static func formatDurationMs(_ ms: Int64) -> String {
        formatDurationFriendly(seconds: Int(max(0, ms) / 1000))
    }

    public static func formatStorageBytes(_ bytes: Int64) -> String {
        let b = Double(max(0, bytes))
        if b < 1_024 { return "\(Int(b)) B" }
        let kb = b / 1_024
        if kb < 1_024 { return String(format: "%.0f KB", kb) }
        let mb = kb / 1_024
        if mb < 1_024 { return String(format: "%.1f MB", mb) }
        let gb = mb / 1_024
        return String(format: "%.2f GB", gb)
    }

    public static func formatHumanEnum(_ raw: String) -> String {
        raw
            .replacingOccurrences(of: "_", with: " ")
            .replacingOccurrences(of: "-", with: " ")
            .split(separator: " ")
            .map { part in
                let lower = part.lowercased()
                if ["ai", "asr", "ble", "vad", "llm", "en", "hi", "rag"].contains(lower) {
                    return lower.uppercased()
                }
                return lower.prefix(1).uppercased() + lower.dropFirst()
            }
            .joined(separator: " ")
    }

    private static let formatterLock = NSLock()
    private static let timeOnlyFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "h:mm a"
        return f
    }()
    private static let shortDateTimeFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "MMM d, h:mm a"
        return f
    }()
    private static let monthYearFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "MMMM yyyy"
        return f
    }()

    public static func formatTimestampShort(_ epochMs: Int64) -> String {
        guard epochMs > 0 else { return "—" }
        let date = Date(timeIntervalSince1970: Double(epochMs) / 1000.0)
        let cal = Calendar.current
        formatterLock.lock()
        defer { formatterLock.unlock() }
        if cal.isDateInToday(date) {
            return "Today, \(timeOnlyFormatter.string(from: date))"
        } else if cal.isDateInYesterday(date) {
            return "Yesterday, \(timeOnlyFormatter.string(from: date))"
        } else {
            return shortDateTimeFormatter.string(from: date)
        }
    }

    public static func formatRelativeSync(_ date: Date?) -> String {
        guard let date else { return "Not synced yet" }
        let secs = Int(Date().timeIntervalSince(date))
        if secs < 5 { return "Just now" }
        if secs < 60 { return "\(secs)s ago" }
        let mins = secs / 60
        if mins < 60 { return "\(mins)m ago" }
        let hrs = mins / 60
        return "\(hrs)h ago"
    }

    public static let canonicalMemoryCategories: [String] = [
        "IDEA", "TASK", "DECISION", "COMMITMENT", "MEETING_NOTE",
        "FOLLOW_UP", "DEADLINE", "PROJECT", "FACT", "PREFERENCE",
        "EVENT", "QUESTION", "ENTITY"
    ]

    public static let quickCaptureCategories: [String] = [
        "IDEA", "TASK", "DECISION", "COMMITMENT",
        "MEETING_NOTE", "FOLLOW_UP", "FACT", "PROJECT"
    ]

    public static func categoryTint(_ categoryName: String) -> (fg: Color, bg: Color) {
        switch categoryName.uppercased() {
        case "DECISION", "PROJECT", "MEETING_NOTE", "MEETING":
            return (SunboPalette.emerald, SunboPalette.emeraldSoft)
        case "TASK", "ACTION_ITEM", "COMMITMENT", "DEADLINE", "FOLLOW_UP", "REMINDER":
            return (SunboPalette.amber, SunboPalette.amberSoft)
        case "IDEA", "QUESTION", "INSIGHT":
            return (SunboPalette.linkBlue, SunboPalette.linkBlueSoft)
        case "ENTITY", "PERSON", "EVENT", "PREFERENCE":
            return (SunboPalette.heroCoral, SunboPalette.heroCoralSoft)
        default:
            return (SunboPalette.inkSecondary, SunboPalette.tonalPill)
        }
    }

    public static func temporalBucketTitle(_ epochMs: Int64) -> String {
        guard epochMs > 0 else { return "Older" }
        let date = Date(timeIntervalSince1970: Double(epochMs) / 1000.0)
        let cal = Calendar.current
        if cal.isDateInToday(date) { return "Today" }
        if cal.isDateInYesterday(date) { return "Yesterday" }
        if let weekAgo = cal.date(byAdding: .day, value: -6, to: cal.startOfDay(for: Date())), date >= weekAgo {
            return "Earlier This Week"
        }
        formatterLock.lock()
        defer { formatterLock.unlock() }
        return monthYearFormatter.string(from: date)
    }

    public static func decodeJsonStringList(_ raw: String) -> [String] {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed != "[]", let data = trimmed.data(using: .utf8) else { return [] }
        let arr = (try? JSONDecoder().decode([String].self, from: data)) ?? []
        return arr.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
    }
}
