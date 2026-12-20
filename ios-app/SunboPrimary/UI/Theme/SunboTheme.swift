import SwiftUI
#if canImport(UIKit)
import UIKit
#elseif canImport(AppKit)
import AppKit
#endif
import UniformTypeIdentifiers

/// Sunbo — Adaptive Executive Palette aligned 1:1 with Android Sovereign Vault:
/// Editorial Light (`SecondMindColors` — default) and Boardroom Sovereign Dark (`SovereignDarkColors`).
public enum SunboPalette {
    private static func adaptive(light: UInt32, dark: UInt32) -> Color {
        #if canImport(UIKit)
        Color(uiColor: UIColor { traits in
            let hex = traits.userInterfaceStyle == .dark ? dark : light
            let r = CGFloat((hex >> 16) & 0xFF) / 255.0
            let g = CGFloat((hex >> 8) & 0xFF) / 255.0
            let b = CGFloat(hex & 0xFF) / 255.0
            return UIColor(red: r, green: g, blue: b, alpha: 1.0)
        })
        #elseif canImport(AppKit)
        Color(nsColor: NSColor(name: nil) { appearance in
            let isDark = appearance.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua
            let hex = isDark ? dark : light
            let r = CGFloat((hex >> 16) & 0xFF) / 255.0
            let g = CGFloat((hex >> 8) & 0xFF) / 255.0
            let b = CGFloat(hex & 0xFF) / 255.0
            return NSColor(srgbRed: r, green: g, blue: b, alpha: 1.0)
        })
        #endif
    }

    public static let canvas = adaptive(light: 0xFFF5F5, dark: 0x0B0D10)
    public static let topBarSurface = adaptive(light: 0xFFFFFF, dark: 0x14181F)
    public static let surface = adaptive(light: 0xFFFFFF, dark: 0x14181F)
    public static let surfaceMuted = adaptive(light: 0xF7F8FA, dark: 0x1C222C)
    public static let border = adaptive(light: 0xECE2E2, dark: 0x28313F)
    public static let borderSubtle = adaptive(light: 0xF2E8E8, dark: 0x1F2632)

    public static let heroCoral = adaptive(light: 0xDE4A41, dark: 0xF0645A)
    public static let heroCoralSoft = adaptive(light: 0xFDECEB, dark: 0x2E1618)
    public static let coralAlert = adaptive(light: 0xD93025, dark: 0xEF4444)

    public static let linkBlue = adaptive(light: 0x32628D, dark: 0x38BDF8)
    public static let linkBlueSoft = adaptive(light: 0xE8F1F8, dark: 0x0F2636)

    public static let emerald = adaptive(light: 0x1E8E3E, dark: 0x22C55E)
    public static let emeraldSoft = adaptive(light: 0xE6F4EA, dark: 0x102A1B)

    public static let amber = adaptive(light: 0xB87300, dark: 0xF59E0B)
    public static let amberSoft = adaptive(light: 0xFEF7DF, dark: 0x2B210B)

    public static let violetAi = adaptive(light: 0x6750A4, dark: 0xA78BFA)
    public static let violetAiSoft = adaptive(light: 0xF3EEFA, dark: 0x231B36)

    public static let goldStar = Color(hex: 0xFCC934)
    public static let tonalPill = adaptive(light: 0xF0F4F9, dark: 0x1C222C)
    public static let tonalPillBorder = adaptive(light: 0xDDE5EE, dark: 0x2A3342)

    public static let inkPrimary = adaptive(light: 0x1F1F1F, dark: 0xE8ECF2)
    public static let onInkPrimary = adaptive(light: 0xFFFFFF, dark: 0x0B0D10)
    public static let inkSecondary = adaptive(light: 0x444746, dark: 0xB4C0D0)
    public static let inkMuted = adaptive(light: 0x747775, dark: 0x8A99AE)

    private static let speakerColors: [Color] = [
        adaptive(light: 0x2563EB, dark: 0x38BDF8),
        adaptive(light: 0x15803D, dark: 0x34D399),
        adaptive(light: 0xB45309, dark: 0xFBBF24),
        adaptive(light: 0x6D28D9, dark: 0xA78BFA),
        adaptive(light: 0xBE185D, dark: 0xF472B6),
        adaptive(light: 0xC2410C, dark: 0xFB7185)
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

/// Editorial typography scale mirroring Android Sovereign Vault's `SecondMindTypography` on iOS,
/// and calibrated to native desktop HIG proportions on macOS.
public enum SunboTypography {
    #if os(macOS)
    public static let headlineLarge = Font.system(size: 22, weight: .bold)
    public static let headlineMedium = Font.system(size: 19, weight: .bold)
    public static let headlineSmall = Font.system(size: 16.5, weight: .semibold)
    public static let titleLarge = Font.system(size: 15, weight: .semibold)
    public static let titleMedium = Font.system(size: 14, weight: .semibold)
    public static let titleSmall = Font.system(size: 13, weight: .semibold)
    public static let bodyLarge = Font.system(size: 13.5, weight: .regular)
    public static let bodyMedium = Font.system(size: 13, weight: .regular)
    public static let bodySmall = Font.system(size: 12, weight: .regular)
    public static let labelLarge = Font.system(size: 13, weight: .medium)
    public static let labelMedium = Font.system(size: 11.5, weight: .medium)
    public static let labelSmall = Font.system(size: 10.5, weight: .medium)
    public static let monoSmall = Font.system(size: 11, weight: .medium, design: .monospaced)
    #else
    public static let headlineLarge = Font.system(size: 30, weight: .bold)
    public static let headlineMedium = Font.system(size: 26, weight: .bold)
    public static let headlineSmall = Font.system(size: 21, weight: .semibold)
    public static let titleLarge = Font.system(size: 19, weight: .semibold)
    public static let titleMedium = Font.system(size: 16, weight: .semibold)
    public static let titleSmall = Font.system(size: 14, weight: .semibold)
    public static let bodyLarge = Font.system(size: 15.5, weight: .regular)
    public static let bodyMedium = Font.system(size: 14, weight: .regular)
    public static let bodySmall = Font.system(size: 13, weight: .regular)
    public static let labelLarge = Font.system(size: 14, weight: .medium)
    public static let labelMedium = Font.system(size: 12, weight: .medium)
    public static let labelSmall = Font.system(size: 11, weight: .medium)
    public static let monoSmall = Font.system(size: 11.5, weight: .medium, design: .monospaced)
    #endif
}

public extension View {
    func sunboHeadlineLarge() -> some View {
        #if os(macOS)
        self
            .font(SunboTypography.headlineLarge)
            .tracking(-0.3)
            .lineSpacing(2)
        #else
        self
            .font(SunboTypography.headlineLarge)
            .tracking(-0.4)
            .lineSpacing(4)
        #endif
    }

    func sunboHeadlineMedium() -> some View {
        #if os(macOS)
        self
            .font(SunboTypography.headlineMedium)
            .tracking(-0.2)
            .lineSpacing(2)
        #else
        self
            .font(SunboTypography.headlineMedium)
            .tracking(-0.3)
            .lineSpacing(3)
        #endif
    }

    func sunboHeadlineSmall() -> some View {
        self
            .font(SunboTypography.headlineSmall)
            .tracking(-0.2)
            .lineSpacing(2)
    }

    func sunboTitleLarge() -> some View {
        self
            .font(SunboTypography.titleLarge)
            .tracking(-0.1)
            .lineSpacing(2)
    }

    func sunboTitleMedium() -> some View {
        self
            .font(SunboTypography.titleMedium)
            .lineSpacing(2)
    }

    func sunboBodyMedium() -> some View {
        #if os(macOS)
        self
            .font(SunboTypography.bodyMedium)
            .lineSpacing(2.5)
        #else
        self
            .font(SunboTypography.bodyMedium)
            .lineSpacing(4)
        #endif
    }

    func sunboBodyLarge() -> some View {
        #if os(macOS)
        self
            .font(SunboTypography.bodyLarge)
            .lineSpacing(3)
        #else
        self
            .font(SunboTypography.bodyLarge)
            .lineSpacing(5)
        #endif
    }
}

#if canImport(UIKit)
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
#elseif canImport(AppKit)
public enum SunboHapticImpactStyle {
    case light, medium, heavy, soft, rigid
}

public enum SunboHapticNotificationType {
    case success, warning, error
}

@MainActor
public enum SunboHaptics {
    public static func impact(_ style: SunboHapticImpactStyle = .medium) {
        NSHapticFeedbackManager.defaultPerformer.perform(.generic, performanceTime: .now)
    }

    public static func notification(_ type: SunboHapticNotificationType) {
        NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
    }
}

@MainActor
public enum SunboClipboard {
    /// Copies text strictly local-only (concealed + transient to avoid Universal Clipboard/history) and clears after expiry.
    public static func copySensitive(_ text: String, expireAfterSeconds: TimeInterval = 60) {
        let pb = NSPasteboard.general
        pb.clearContents()
        let concealed = NSPasteboard.PasteboardType("org.nspasteboard.ConcealedType")
        let transient = NSPasteboard.PasteboardType("org.nspasteboard.TransientType")
        let item = NSPasteboardItem()
        item.setString(text, forType: .string)
        item.setData(Data(), forType: concealed)
        item.setData(Data(), forType: transient)
        pb.writeObjects([item])
        let changeCountAtCopy = pb.changeCount
        if expireAfterSeconds > 0 {
            Task { @MainActor in
                try? await Task.sleep(for: .seconds(expireAfterSeconds))
                if NSPasteboard.general.changeCount == changeCountAtCopy {
                    NSPasteboard.general.clearContents()
                }
            }
        }
    }
}
#endif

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
