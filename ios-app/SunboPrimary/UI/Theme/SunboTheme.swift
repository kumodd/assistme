import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// Sunbo — Adaptive Executive Palette supporting both Boardroom Stealth Dark (default) and Clean Editorial Light.
public enum SunboPalette {
    private static func adaptive(light: UInt32, dark: UInt32) -> Color {
        Color(uiColor: UIColor { traits in
            let hex = traits.userInterfaceStyle == .dark ? dark : light
            let r = CGFloat((hex >> 16) & 0xFF) / 255.0
            let g = CGFloat((hex >> 8) & 0xFF) / 255.0
            let b = CGFloat(hex & 0xFF) / 255.0
            return UIColor(red: r, green: g, blue: b, alpha: 1.0)
        })
    }

    public static let canvas = adaptive(light: 0xFFF5F5, dark: 0x0A0C0F)
    public static let surface = adaptive(light: 0xFFFFFF, dark: 0x12151B)
    public static let surfaceMuted = adaptive(light: 0xF8F9FA, dark: 0x191E26)
    public static let border = adaptive(light: 0xECE2E2, dark: 0x252C38)
    public static let borderSubtle = adaptive(light: 0xF1E8E8, dark: 0x1E242E)

    public static let heroCoral = adaptive(light: 0xDE4A41, dark: 0xE11D48)
    public static let heroCoralSoft = adaptive(light: 0xFDECEB, dark: 0x2D1119)

    public static let linkBlue = adaptive(light: 0x32628D, dark: 0x60A5FA)
    public static let linkBlueSoft = adaptive(light: 0xE8F1F8, dark: 0x10233C)

    public static let emerald = adaptive(light: 0x1E8E3E, dark: 0x22C55E)
    public static let emeraldSoft = adaptive(light: 0xE6F4EA, dark: 0x0F291A)

    public static let amber = adaptive(light: 0xB06000, dark: 0xF59E0B)
    public static let amberSoft = adaptive(light: 0xFEF7E0, dark: 0x2C200A)

    public static let goldStar = Color(hex: 0xFCC934)
    public static let tonalPill = adaptive(light: 0xF0F4F9, dark: 0x1B212B)
    public static let tonalPillBorder = adaptive(light: 0xDDE5EE, dark: 0x2A3240)

    public static let inkPrimary = adaptive(light: 0x1F1F1F, dark: 0xF2F4F8)
    public static let inkSecondary = adaptive(light: 0x444746, dark: 0xB6C0CF)
    public static let inkMuted = adaptive(light: 0x747775, dark: 0x7D8797)

    private static let speakerColors: [Color] = [
        Color(hex: 0x38BDF8),
        Color(hex: 0x34D399),
        Color(hex: 0xFBBF24),
        Color(hex: 0xA78BFA),
        Color(hex: 0xF472B6),
        Color(hex: 0xFB7185)
    ]

    public static func speakerTint(for label: String) -> Color {
        let trimmed = label.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !trimmed.isEmpty else { return linkBlue }
        var hash: Int = 5381
        for scalar in trimmed.unicodeScalars {
            hash = ((hash << 5) &+ hash) &+ Int(scalar.value)
        }
        return speakerColors[abs(hash) % speakerColors.count]
    }
}

@MainActor
public enum SunboHaptics {
    public static func impact(_ style: UIImpactFeedbackGenerator.FeedbackStyle = .medium) {
        let gen = UIImpactFeedbackGenerator(style: style)
        gen.prepare()
        gen.impactOccurred()
    }

    public static func notification(_ type: UINotificationFeedbackGenerator.FeedbackType) {
        let gen = UINotificationFeedbackGenerator()
        gen.prepare()
        gen.notificationOccurred(type)
    }
}

@MainActor
public enum SunboClipboard {
    /// Copies text strictly local-only (never Universal Clipboard / Handoff) and auto-expires in 60s.
    public static func copySensitive(_ text: String, expireAfterSeconds: TimeInterval = 60) {
        UIPasteboard.general.setItems(
            [[UTType.plainText.identifier: text]],
            options: [
                .localOnly: true,
                .expirationDate: Date().addingTimeInterval(expireAfterSeconds)
            ]
        )
    }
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
