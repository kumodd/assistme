import Foundation
import SunboProtocol
import SwiftUI
#if canImport(UIKit)
import UIKit
#elseif canImport(AppKit)
import AppKit
import CoreGraphics
#endif

@MainActor
public enum SessionExportHelper {
    public static func buildMarkdown(
        title: String,
        dateLabel: String,
        summary: RemoteSummaryDto?,
        decisions: [RemoteDecisionDto],
        commitments: [RemoteCommitmentDto],
        risks: [RemoteRiskDto],
        turns: [RemoteSpeakerTurnDto],
        transcripts: [RemoteTranscriptDto],
        bookmarks: [RemoteSessionBookmarkDto]
    ) -> String {
        var lines: [String] = []
        lines.append("# \(title)")
        lines.append("_\(dateLabel)_")
        lines.append("")
        if let summary {
            let tldr = summary.tldr.trimmingCharacters(in: .whitespacesAndNewlines)
            if !tldr.isEmpty {
                lines.append("## Executive TL;DR")
                lines.append(tldr)
                lines.append("")
            }
            lines.append("## Summary")
            lines.append(summary.markdownBody)
            lines.append("")
        }
        if !decisions.isEmpty {
            lines.append("## Key Decisions")
            for d in decisions {
                lines.append("- **\(d.title)**: \(d.description)")
            }
            lines.append("")
        }
        if !risks.isEmpty {
            lines.append("## Open Risks")
            for r in risks {
                lines.append("- [\(r.severityName)] \(r.description)")
            }
            lines.append("")
        }
        if !commitments.isEmpty {
            lines.append("## Action Items")
            for c in commitments {
                let mark = c.statusName == "COMPLETED" ? "x" : " "
                let owner = c.ownerName.isEmpty ? c.ownerRoleName : c.ownerName
                let due = c.dueLabel.map { " (Due: \($0))" } ?? ""
                lines.append("- [\(mark)] **\(owner)**: \(c.actionText)\(due)")
            }
            lines.append("")
        }
        if !bookmarks.isEmpty {
            lines.append("## Bookmarked Moments")
            for bm in bookmarks {
                lines.append("- [\(SunboFormatters.formatDurationMs(bm.relativeMs))] \(bm.label)")
            }
            lines.append("")
        }
        if !turns.isEmpty {
            lines.append("## Transcript")
            for t in turns {
                let who = t.speakerDisplayName.isEmpty ? t.speakerLabel : t.speakerDisplayName
                lines.append("**\(who)**: \(t.text)")
            }
        } else if !transcripts.isEmpty {
            lines.append("## Transcript")
            for tr in transcripts {
                lines.append("**\(tr.speakerLabel ?? "Speaker")**: \(tr.text)")
            }
        }
        return lines.joined(separator: "\n")
    }

    public static func renderPdfData(title: String, markdownText: String) -> Data {
        let pageRect = CGRect(x: 0, y: 0, width: 612, height: 792)
        #if canImport(UIKit)
        let renderer = UIGraphicsPDFRenderer(bounds: pageRect)
        return renderer.pdfData { ctx in
            let margin: CGFloat = 44
            let contentWidth = pageRect.width - margin * 2
            var y: CGFloat = margin
            ctx.beginPage()

            let titleAttr: [NSAttributedString.Key: Any] = [
                .font: UIFont.boldSystemFont(ofSize: 18),
                .foregroundColor: UIColor.label
            ]
            let bodyAttr: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: 11),
                .foregroundColor: UIColor.label
            ]

            let titleHeight = (title as NSString).boundingRect(
                with: CGSize(width: contentWidth, height: 120),
                options: [.usesLineFragmentOrigin, .usesFontLeading],
                attributes: titleAttr,
                context: nil
            ).height
            (title as NSString).draw(in: CGRect(x: margin, y: y, width: contentWidth, height: titleHeight + 8), withAttributes: titleAttr)
            y += titleHeight + 16

            for paragraph in markdownText.components(separatedBy: "\n") {
                let clean = paragraph.trimmingCharacters(in: .whitespaces)
                if clean.isEmpty {
                    y += 8
                    continue
                }
                let attrString = NSAttributedString(string: clean, attributes: bodyAttr)
                let rect = attrString.boundingRect(
                    with: CGSize(width: contentWidth, height: 400),
                    options: [.usesLineFragmentOrigin, .usesFontLeading],
                    context: nil
                )
                if y + rect.height > pageRect.height - margin {
                    ctx.beginPage()
                    y = margin
                }
                attrString.draw(in: CGRect(x: margin, y: y, width: contentWidth, height: rect.height + 4))
                y += rect.height + 6
            }
        }
        #elseif canImport(AppKit)
        let mutableData = NSMutableData()
        var mediaBox = pageRect
        guard let consumer = CGDataConsumer(data: mutableData as CFMutableData),
              let pdfContext = CGContext(consumer: consumer, mediaBox: &mediaBox, nil) else {
            return Data(markdownText.utf8)
        }
        let margin: CGFloat = 44
        let contentWidth = pageRect.width - margin * 2
        var y: CGFloat = margin
        let titleAttr: [NSAttributedString.Key: Any] = [
            .font: NSFont.boldSystemFont(ofSize: 18),
            .foregroundColor: NSColor.black
        ]
        let bodyAttr: [NSAttributedString.Key: Any] = [
            .font: NSFont.systemFont(ofSize: 11),
            .foregroundColor: NSColor.black
        ]

        func beginFlippedPage() {
            pdfContext.beginPDFPage(nil)
            pdfContext.translateBy(x: 0, y: pageRect.height)
            pdfContext.scaleBy(x: 1, y: -1)
        }

        beginFlippedPage()
        NSGraphicsContext.saveGraphicsState()
        NSGraphicsContext.current = NSGraphicsContext(cgContext: pdfContext, flipped: true)

        let titleHeight = (title as NSString).boundingRect(
            with: CGSize(width: contentWidth, height: 120),
            options: [.usesLineFragmentOrigin, .usesFontLeading],
            attributes: titleAttr
        ).height
        (title as NSString).draw(in: CGRect(x: margin, y: y, width: contentWidth, height: titleHeight + 8), withAttributes: titleAttr)
        y += titleHeight + 16

        for paragraph in markdownText.components(separatedBy: "\n") {
            let clean = paragraph.trimmingCharacters(in: .whitespaces)
            if clean.isEmpty {
                y += 8
                continue
            }
            let attrString = NSAttributedString(string: clean, attributes: bodyAttr)
            let rect = attrString.boundingRect(
                with: CGSize(width: contentWidth, height: 400),
                options: [.usesLineFragmentOrigin, .usesFontLeading]
            )
            if y + rect.height > pageRect.height - margin {
                NSGraphicsContext.restoreGraphicsState()
                pdfContext.endPDFPage()
                beginFlippedPage()
                NSGraphicsContext.saveGraphicsState()
                NSGraphicsContext.current = NSGraphicsContext(cgContext: pdfContext, flipped: true)
                y = margin
            }
            attrString.draw(in: CGRect(x: margin, y: y, width: contentWidth, height: rect.height + 4))
            y += rect.height + 6
        }

        NSGraphicsContext.restoreGraphicsState()
        pdfContext.endPDFPage()
        pdfContext.closePDF()
        return mutableData as Data
        #endif
    }

    public static func writeShareFile(data: Data, fileName: String) -> URL? {
        let safeName = fileName.replacingOccurrences(of: "/", with: "-")
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(safeName)
        do {
            #if os(iOS)
            try data.write(to: url, options: .completeFileProtection)
            #else
            try data.write(to: url, options: .atomic)
            try? FileManager.default.setAttributes([.posixPermissions: NSNumber(value: 0o600)], ofItemAtPath: url.path)
            #endif
            return url
        } catch {
            return nil
        }
    }
}

#if canImport(UIKit)
public struct ActivityShareSheet: UIViewControllerRepresentable {
    public let activityItems: [Any]

    public init(activityItems: [Any]) {
        self.activityItems = activityItems
    }

    public func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: activityItems, applicationActivities: nil)
    }

    public func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
#elseif canImport(AppKit)
public struct ActivityShareSheet: View {
    public let activityItems: [Any]
    @Environment(\.dismiss) private var dismiss

    public init(activityItems: [Any]) {
        self.activityItems = activityItems
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("Export Session")
                .font(.headline)
            Text("Save your exported note or share it via macOS.")
                .font(.footnote)
                .foregroundStyle(.secondary)
            HStack {
                if let url = activityItems.first(where: { $0 is URL }) as? URL {
                    ShareLink(item: url) {
                        Label("Share…", systemImage: "square.and.arrow.up")
                    }
                    Button("Reveal in Finder") {
                        NSWorkspace.shared.activateFileViewerSelecting([url])
                    }
                } else if let text = activityItems.first(where: { $0 is String }) as? String {
                    Button("Copy to Clipboard") {
                        SunboClipboard.copySensitive(text)
                        dismiss()
                    }
                }
                Spacer()
                Button("Done") { dismiss() }
                    .keyboardShortcut(.defaultAction)
            }
        }
        .padding(20)
        .frame(minWidth: 340)
    }
}
#endif
