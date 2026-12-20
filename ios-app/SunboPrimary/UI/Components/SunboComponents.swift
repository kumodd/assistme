import SunboProtocol
import SwiftUI

/// 24pt rounded editorial white card with hairline blush border.
public struct MindSurfaceCard<Content: View>: View {
    private let background: Color
    private let borderColor: Color
    private let padding: CGFloat
    private let content: () -> Content

    public init(
        background: Color = SunboPalette.surface,
        borderColor: Color = SunboPalette.border,
        padding: CGFloat = 18,
        @ViewBuilder content: @escaping () -> Content
    ) {
        self.background = background
        self.borderColor = borderColor
        self.padding = padding
        self.content = content
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            content()
        }
        .padding(padding)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(background)
        .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 24, style: .continuous)
                .stroke(borderColor, lineWidth: 1)
        )
        .shadow(color: Color.black.opacity(0.03), radius: 8, x: 0, y: 2)
    }
}

/// Compact pill status badge with optional leading dot or SF Symbol.
public struct StatusPill: View {
    public let text: String
    public let fg: Color
    public let bg: Color
    public var systemImage: String? = nil
    public var dot: Bool = false

    public init(
        _ text: String,
        fg: Color = SunboPalette.inkSecondary,
        bg: Color = SunboPalette.tonalPill,
        systemImage: String? = nil,
        dot: Bool = false
    ) {
        self.text = text
        self.fg = fg
        self.bg = bg
        self.systemImage = systemImage
        self.dot = dot
    }

    public var body: some View {
        HStack(spacing: 5) {
            if dot {
                Circle()
                    .fill(fg)
                    .frame(width: 7, height: 7)
            } else if let systemImage {
                Image(systemName: systemImage)
                    .font(.caption2.weight(.semibold))
            }
            Text(text)
                .font(SunboTypography.labelMedium.weight(.semibold))
                .lineLimit(1)
        }
        .foregroundStyle(fg)
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(bg)
        .clipShape(Capsule())
    }
}

/// Editorial soft or filled pill button with tactile response.
public struct SoftPillButton: View {
    public let title: String
    public var systemImage: String? = nil
    public var fg: Color = SunboPalette.inkPrimary
    public var bg: Color = SunboPalette.tonalPill
    public var border: Color? = SunboPalette.tonalPillBorder
    public var fullWidth: Bool = false
    public var disabled: Bool = false
    public let action: () -> Void

    public init(
        _ title: String,
        systemImage: String? = nil,
        fg: Color = SunboPalette.inkPrimary,
        bg: Color = SunboPalette.tonalPill,
        border: Color? = SunboPalette.tonalPillBorder,
        fullWidth: Bool = false,
        disabled: Bool = false,
        action: @escaping () -> Void
    ) {
        self.title = title
        self.systemImage = systemImage
        self.fg = fg
        self.bg = bg
        self.border = border
        self.fullWidth = fullWidth
        self.disabled = disabled
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if let systemImage {
                    Image(systemName: systemImage)
                        .font(.subheadline.weight(.semibold))
                }
                Text(title)
                    .font(SunboTypography.labelLarge.weight(.semibold))
                    .lineLimit(1)
            }
            .foregroundStyle(disabled ? SunboPalette.inkMuted : fg)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .frame(maxWidth: fullWidth ? .infinity : nil)
            .background(disabled ? SunboPalette.surfaceMuted : bg)
            .clipShape(Capsule())
            .overlay {
                if let border {
                    Capsule().stroke(disabled ? SunboPalette.border : border, lineWidth: 1)
                }
            }
        }
        .buttonStyle(.plain)
        .disabled(disabled)
    }
}

/// Gold-star eyebrow badge matching Sunbo's signature editorial header style.
public struct StarEyebrowBadge: View {
    public let text: String

    public init(_ text: String) {
        self.text = text
    }

    public var body: some View {
        HStack(spacing: 6) {
            Image(systemName: "sparkle")
                .font(.caption.weight(.bold))
                .foregroundStyle(SunboPalette.goldStar)
            Text(text.uppercased())
                .font(SunboTypography.labelSmall.weight(.bold))
                .tracking(0.8)
                .foregroundStyle(SunboPalette.inkSecondary)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(SunboPalette.surface)
        .clipShape(Capsule())
        .overlay(Capsule().stroke(SunboPalette.border, lineWidth: 1))
    }
}

/// Gallery section header with optional trailing action.
public struct GallerySectionLabel<Trailing: View>: View {
    public let title: String
    public var subtitle: String? = nil
    private let trailing: () -> Trailing

    public init(_ title: String, subtitle: String? = nil, @ViewBuilder trailing: @escaping () -> Trailing) {
        self.title = title
        self.subtitle = subtitle
        self.trailing = trailing
    }

    public var body: some View {
        HStack(alignment: .firstTextBaseline) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(SunboTypography.titleMedium.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                if let subtitle {
                    Text(subtitle)
                        .font(SunboTypography.labelMedium)
                        .foregroundStyle(SunboPalette.inkMuted)
                }
            }
            Spacer()
            trailing()
        }
    }
}

public extension GallerySectionLabel where Trailing == EmptyView {
    init(_ title: String, subtitle: String? = nil) {
        self.init(title, subtitle: subtitle) { EmptyView() }
    }
}

/// Compact metric card used in the 2x2 Live overview grid.
public struct MetricTile: View {
    public let value: String
    public let label: String
    public let systemImage: String
    public let tint: Color
    public let tintBg: Color

    public var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Image(systemName: systemImage)
                    .font(.footnote.weight(.bold))
                    .foregroundStyle(tint)
                    .frame(width: 28, height: 28)
                    .background(tintBg)
                    .clipShape(Circle())
                Spacer()
            }
            Text(value)
                .font(SunboTypography.headlineSmall.weight(.bold).monospacedDigit())
                .foregroundStyle(SunboPalette.inkPrimary)
            Text(label)
                .font(SunboTypography.labelMedium.weight(.medium))
                .foregroundStyle(SunboPalette.inkSecondary)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(SunboPalette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .stroke(SunboPalette.border, lineWidth: 1)
        )
    }
}

/// Renders structured Markdown headings, nested bullets, numbered lists, checkboxes,
/// blockquotes, fenced code blocks (streaming-safe with Copy), GitHub pipe tables,
/// horizontal rules, inline styling, and optional clickable `[MM:SS]` / `[S#]` citation pills.
public struct MarkdownBlockText: View {
    public let text: String
    public var font: Font = .body
    public var onCitationTap: ((String) -> Void)? = nil

    public init(_ text: String, font: Font = SunboTypography.bodyMedium, onCitationTap: ((String) -> Void)? = nil) {
        self.text = text
        self.font = font
        self.onCitationTap = onCitationTap
    }

    public var body: some View {
        let blocks = MarkdownBlockParser.parse(text)
        let citations = onCitationTap == nil ? [] : MarkdownBlockParser.extractCitationTokens(from: text)
        VStack(alignment: .leading, spacing: 7) {
            ForEach(Array(blocks.enumerated()), id: \.offset) { _, block in
                blockView(block)
            }
            if let onCitationTap, !citations.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(citations, id: \.self) { token in
                            Button {
                                onCitationTap(token)
                            } label: {
                                Label(token, systemImage: "quote.opening")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(SunboPalette.linkBlue)
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 4)
                                    .background(SunboPalette.linkBlueSoft, in: Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(.top, 2)
            }
        }
        .textSelection(.enabled)
    }

    @ViewBuilder
    private func blockView(_ block: MarkdownBlock) -> some View {
        switch block {
        case .heading(let level, let body):
            let headingFont: Font = switch level {
            case 1: SunboTypography.titleLarge.weight(.bold)
            case 2: SunboTypography.titleMedium.weight(.bold)
            default: SunboTypography.titleSmall.weight(.bold)
            }
            Text(inlineAttributed(body))
                .font(headingFont)
                .foregroundStyle(SunboPalette.inkPrimary)
                .lineSpacing(2)
                .padding(.top, level <= 2 ? 5 : 3)
                .fixedSize(horizontal: false, vertical: true)

        case .bullet(let indent, let body):
            HStack(alignment: .top, spacing: 8) {
                Text(indent == 0 ? "•" : "◦")
                    .font(font.weight(.bold))
                    .foregroundStyle(indent == 0 ? SunboPalette.heroCoral : SunboPalette.linkBlue)
                    .frame(width: 12, alignment: .center)
                Text(inlineAttributed(body))
                    .font(font)
                    .lineSpacing(4)
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.leading, CGFloat(indent) * 14)

        case .numbered(let index, let indent, let body):
            HStack(alignment: .top, spacing: 8) {
                Text("\(index).")
                    .font(font.monospacedDigit().weight(.semibold))
                    .foregroundStyle(SunboPalette.linkBlue)
                    .frame(minWidth: 20, alignment: .trailing)
                Text(inlineAttributed(body))
                    .font(font)
                    .lineSpacing(4)
                    .foregroundStyle(SunboPalette.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.leading, CGFloat(indent) * 14)

        case .checkbox(let checked, let indent, let body):
            HStack(alignment: .top, spacing: 8) {
                Image(systemName: checked ? "checkmark.circle.fill" : "circle")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(checked ? SunboPalette.emerald : SunboPalette.inkMuted)
                    .padding(.top, 2)
                Text(inlineAttributed(body))
                    .font(font)
                    .lineSpacing(4)
                    .foregroundStyle(checked ? SunboPalette.inkMuted : SunboPalette.inkPrimary)
                    .strikethrough(checked, color: SunboPalette.inkMuted)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.leading, CGFloat(indent) * 14)

        case .blockquote(let body):
            Text(inlineAttributed(body))
                .font(font)
                .italic()
                .foregroundStyle(SunboPalette.inkSecondary)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.leading, 12)
                .padding(.trailing, 10)
                .padding(.vertical, 8)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(SunboPalette.surfaceMuted, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay(alignment: .leading) {
                    RoundedRectangle(cornerRadius: 2)
                        .fill(SunboPalette.linkBlue)
                        .frame(width: 3)
                        .padding(.vertical, 4)
                }

        case .codeBlock(let language, let code):
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    Text((language ?? "code").uppercased())
                        .font(.system(size: 10, weight: .bold, design: .monospaced))
                        .foregroundStyle(SunboPalette.inkMuted)
                    Spacer()
                    Button {
                        SunboClipboard.copySensitive(code)
                    } label: {
                        Label("Copy", systemImage: "doc.on.doc")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(SunboPalette.linkBlue)
                    }
                    .buttonStyle(.plain)
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    Text(code)
                        .font(.system(.caption, design: .monospaced))
                        .foregroundStyle(SunboPalette.inkPrimary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .fixedSize(horizontal: true, vertical: true)
                }
            }
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(SunboPalette.surfaceMuted, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))

        case .table(let headers, let rows):
            ScrollView(.horizontal, showsIndicators: false) {
                VStack(alignment: .leading, spacing: 0) {
                    HStack(spacing: 0) {
                        ForEach(Array(headers.enumerated()), id: \.offset) { colIdx, cell in
                            Text(inlineAttributed(cell))
                                .font(.caption.weight(.bold))
                                .foregroundStyle(SunboPalette.inkPrimary)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 7)
                                .frame(minWidth: 92, alignment: .leading)
                                .background(SunboPalette.linkBlueSoft)
                            if colIdx < headers.count - 1 {
                                Divider().frame(height: 28)
                            }
                        }
                    }
                    ForEach(Array(rows.enumerated()), id: \.offset) { rowIdx, row in
                        Divider()
                        HStack(spacing: 0) {
                            ForEach(0..<max(headers.count, row.count), id: \.self) { colIdx in
                                let value = colIdx < row.count ? row[colIdx] : ""
                                Text(inlineAttributed(value))
                                    .font(.caption)
                                    .foregroundStyle(SunboPalette.inkPrimary)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 6)
                                    .frame(minWidth: 92, alignment: .leading)
                                    .background(rowIdx % 2 == 0 ? SunboPalette.surface : SunboPalette.surfaceMuted.opacity(0.6))
                                if colIdx < max(headers.count, row.count) - 1 {
                                    Divider().frame(height: 26)
                                }
                            }
                        }
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(SunboPalette.border, lineWidth: 1))
            }

        case .divider:
            Divider().padding(.vertical, 2)

        case .paragraph(let body):
            Text(inlineAttributed(body))
                .font(font)
                .foregroundStyle(SunboPalette.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func inlineAttributed(_ raw: String) -> AttributedString {
        (try? AttributedString(
            markdown: raw,
            options: AttributedString.MarkdownParsingOptions(interpretedSyntax: .inlineOnlyPreservingWhitespace)
        )) ?? AttributedString(raw)
    }
}

/// Non-blocking animated skeleton shimmer bar used instead of blocking full-screen spinners.
public struct SkeletonBlock: View {
    public var height: CGFloat = 14
    public var widthFraction: CGFloat = 1.0
    @State private var shimmerOpacity: Double = 0.35

    public init(height: CGFloat = 14, widthFraction: CGFloat = 1.0) {
        self.height = height
        self.widthFraction = widthFraction
    }

    public var body: some View {
        GeometryReader { geo in
            RoundedRectangle(cornerRadius: height / 2, style: .continuous)
                .fill(SunboPalette.inkMuted.opacity(shimmerOpacity))
                .frame(width: max(24, geo.size.width * widthFraction), height: height)
        }
        .frame(height: height)
        .onAppear {
            withAnimation(.easeInOut(duration: 0.9).repeatForever(autoreverses: true)) {
                shimmerOpacity = 0.72
            }
        }
    }
}

public struct SkeletonCardPlaceholder: View {
    public var lineCount: Int = 3
    public init(lineCount: Int = 3) { self.lineCount = lineCount }

    public var body: some View {
        MindSurfaceCard {
            SkeletonBlock(height: 15, widthFraction: 0.48)
            ForEach(0..<lineCount, id: \.self) { idx in
                SkeletonBlock(height: 12, widthFraction: idx == lineCount - 1 ? 0.65 : 0.94)
            }
        }
    }
}

/// Graceful inline explanation banner for Vault-only features when the Sovereign Vault is out of BLE range.
public struct InlineOfflineGateBanner: View {
    public let featureName: String
    public let detail: String

    public init(
        featureName: String,
        detail: String = "Offline cached reading & export remain available. Move within Bluetooth range of Sovereign Vault to run on-device AI."
    ) {
        self.featureName = featureName
        self.detail = detail
    }

    public var body: some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: "wave.3.left.circle.fill")
                .font(.title3)
                .foregroundStyle(SunboPalette.amber)
            VStack(alignment: .leading, spacing: 3) {
                Text("\(featureName) paused — Sovereign Vault out of range")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(SunboPalette.inkPrimary)
                Text(detail)
                    .font(.caption2)
                    .foregroundStyle(SunboPalette.inkSecondary)
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(SunboPalette.amberSoft, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(SunboPalette.amber.opacity(0.28), lineWidth: 1)
        )
    }
}

/// Subtle zero-raw-audio trust badge shown everywhere raw audio has been cryptographically wiped after ASR.
public struct AudioShreddedBadge: View {
    public var compact: Bool = true
    public init(compact: Bool = true) { self.compact = compact }

    public var body: some View {
        HStack(spacing: 5) {
            Image(systemName: "checkmark.shield.fill")
                .font(.caption2.weight(.bold))
            Text(compact ? "Audio Shredded" : "Raw Audio Shredded on Vault · Transcript Preserved")
                .font(.caption2.weight(.semibold))
        }
        .foregroundStyle(SunboPalette.emerald)
        .padding(.horizontal, 9)
        .padding(.vertical, 5)
        .background(SunboPalette.emeraldSoft, in: Capsule())
    }
}

/// Priority indicator pill for tasks (canonical 0 = Low, 1 = Normal, 2 = High).
public struct PriorityBadge: View {
    public let priority: Int

    public var body: some View {
        let (label, fg, bg): (String, Color, Color) = switch priority {
        case 2...: ("High", SunboPalette.heroCoral, SunboPalette.heroCoralSoft)
        case 1: ("Normal", SunboPalette.amber, SunboPalette.amberSoft)
        default: ("Low", SunboPalette.linkBlue, SunboPalette.linkBlueSoft)
        }
        StatusPill(label, fg: fg, bg: bg)
    }
}

/// Bluetooth link badge used across headers and settings.
public struct BleStateBadge: View {
    public let state: BleConnectionState

    public var body: some View {
        let (label, fg, bg): (String, Color, Color) = switch state {
        case .ready: ("Connected", SunboPalette.emerald, SunboPalette.emeraldSoft)
        case .synchronizing: ("Syncing", SunboPalette.linkBlue, SunboPalette.linkBlueSoft)
        case .connecting, .connected, .authenticating: ("Connecting", SunboPalette.amber, SunboPalette.amberSoft)
        case .syncError: ("Sync Retry", SunboPalette.heroCoral, SunboPalette.heroCoralSoft)
        case .disconnected: ("Offline", SunboPalette.inkMuted, SunboPalette.tonalPill)
        }
        StatusPill(label, fg: fg, bg: bg, dot: true)
    }
}

/// Low-friction executive quick-capture modal sheet with automatic Sovereign Vault entity & reminder enrichment.
public struct QuickCaptureThoughtSheet: View {
    @Environment(\.dismiss) private var dismiss
    public let isConnected: Bool
    public let onSave: (_ title: String, _ content: String, _ category: String, _ pinned: Bool, _ createTask: Bool) -> Void

    @State private var content: String = ""
    @State private var title: String = ""
    @State private var category: String = "IDEA"
    @State private var pinned: Bool = false
    @State private var createTask: Bool = false
    @State private var showMoreOptions: Bool = false
    @FocusState private var contentFocused: Bool

    public init(
        isConnected: Bool,
        onSave: @escaping (_ title: String, _ content: String, _ category: String, _ pinned: Bool, _ createTask: Bool) -> Void
    ) {
        self.isConnected = isConnected
        self.onSave = onSave
    }

    public var body: some View {
        NavigationStack {
            Form {
                if !isConnected {
                    Section {
                        Label(
                            "Offline mode — securely queued in Keychain and synced automatically once Bluetooth reconnects.",
                            systemImage: "lock.rotation"
                        )
                        .font(.footnote)
                        .foregroundStyle(SunboPalette.amber)
                    }
                }

                Section("Jot or Dictate Thought") {
                    TextField("e.g., Send Series A deck to Rahul tomorrow 5 PM…", text: $content, axis: .vertical)
                        .lineLimit(3...8)
                        .focused($contentFocused)

                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            ForEach(SunboFormatters.quickCaptureCategories, id: \.self) { cat in
                                let selected = category == cat
                                Button {
                                    category = cat
                                    if ["TASK", "COMMITMENT", "DEADLINE"].contains(cat) {
                                        createTask = true
                                    }
                                } label: {
                                    Text(SunboFormatters.formatHumanEnum(cat))
                                        .font(SunboTypography.labelMedium.weight(.semibold))
                                        .foregroundStyle(selected ? SunboPalette.onInkPrimary : SunboPalette.inkSecondary)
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

                Section {
                    DisclosureGroup("More options (custom headline, pin, follow-up task)", isExpanded: $showMoreOptions) {
                        TextField("Custom headline (auto-generated if blank)", text: $title)
                        Toggle("Pin to top of Vault", isOn: $pinned)
                        Toggle("Track in Open Tasks", isOn: $createTask)
                    }
                    .font(.footnote.weight(.semibold))
                }
            }
            .scrollContentBackground(.hidden)
            .background(SunboPalette.canvas)
            .navigationTitle("Quick Capture")
            .sunboInlineNavigationBar()
            .onAppear { contentFocused = true }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        let cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
                        let cleanContent = content.trimmingCharacters(in: .whitespacesAndNewlines)
                        let finalContent = cleanContent.isEmpty ? cleanTitle : cleanContent
                        onSave(cleanTitle, finalContent, category, pinned, createTask)
                        dismiss()
                    }
                    .fontWeight(.semibold)
                    .disabled(
                        title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                        && content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    )
                }
            }
        }
    }
}

/// Reusable 2-card appearance selector aligning Companion theme with Android Sovereign Vault:
/// Editorial Light (`SecondMindColors`) vs Sovereign Dark (`SovereignDarkColors`).
public struct SunboThemePickerView: View {
    @Bindable public var controller: RemoteSovereignController

    public init(controller: RemoteSovereignController) {
        self.controller = controller
    }

    public var body: some View {
        let isDark = controller.keyBundle.isStealthDark
        VStack(alignment: .leading, spacing: 10) {
            Text("Appearance")
                .font(SunboTypography.titleSmall)
                .foregroundStyle(SunboPalette.inkPrimary)

            HStack(spacing: 12) {
                themeCard(
                    title: "Editorial Light",
                    subtitle: "Matches Android Vault",
                    selected: !isDark,
                    canvasHex: 0xFFF5F5,
                    surfaceHex: 0xFFFFFF,
                    borderHex: 0xECE2E2,
                    coralHex: 0xDE4A41,
                    blueHex: 0x32628D,
                    inkHex: 0x1F1F1F
                ) {
                    controller.updatePrivacyPreferences(stealthDark: false)
                }

                themeCard(
                    title: "Sovereign Dark",
                    subtitle: "Boardroom low-glare",
                    selected: isDark,
                    canvasHex: 0x0B0D10,
                    surfaceHex: 0x14181F,
                    borderHex: 0x28313F,
                    coralHex: 0xF0645A,
                    blueHex: 0x38BDF8,
                    inkHex: 0xE8ECF2
                ) {
                    controller.updatePrivacyPreferences(stealthDark: true)
                }
            }
        }
    }

    private func themeCard(
        title: String,
        subtitle: String,
        selected: Bool,
        canvasHex: UInt32,
        surfaceHex: UInt32,
        borderHex: UInt32,
        coralHex: UInt32,
        blueHex: UInt32,
        inkHex: UInt32,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 10) {
                ZStack(alignment: .topLeading) {
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .fill(Color(hex: canvasHex))
                        .frame(height: 52)
                        .overlay(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .stroke(Color(hex: borderHex), lineWidth: 1)
                        )
                    VStack(alignment: .leading, spacing: 5) {
                        HStack(spacing: 4) {
                            Circle().fill(Color(hex: coralHex)).frame(width: 7, height: 7)
                            Circle().fill(Color(hex: blueHex)).frame(width: 7, height: 7)
                            Capsule().fill(Color(hex: inkHex).opacity(0.28)).frame(width: 34, height: 5)
                        }
                        RoundedRectangle(cornerRadius: 5, style: .continuous)
                            .fill(Color(hex: surfaceHex))
                            .frame(height: 22)
                            .overlay(
                                RoundedRectangle(cornerRadius: 5, style: .continuous)
                                    .stroke(Color(hex: borderHex), lineWidth: 0.75)
                            )
                    }
                    .padding(7)
                }

                HStack(alignment: .center, spacing: 6) {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(title)
                            .font(SunboTypography.titleSmall)
                            .foregroundStyle(SunboPalette.inkPrimary)
                            .lineLimit(1)
                        Text(subtitle)
                            .font(SunboTypography.labelSmall)
                            .foregroundStyle(SunboPalette.inkMuted)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)
                    Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(selected ? SunboPalette.linkBlue : SunboPalette.inkMuted.opacity(0.5))
                }
            }
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(selected ? SunboPalette.linkBlueSoft.opacity(0.55) : SunboPalette.surfaceMuted)
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .stroke(selected ? SunboPalette.linkBlue : SunboPalette.border, lineWidth: selected ? 1.5 : 1)
            )
        }
        .buttonStyle(.plain)
    }
}
