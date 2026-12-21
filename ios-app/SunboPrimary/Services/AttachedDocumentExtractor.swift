import Foundation
import PDFKit
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#elseif canImport(AppKit)
import AppKit
#endif

public struct AttachedChatDocument: Identifiable, Sendable, Equatable {
    public let id: String
    public let fileName: String
    public let fileExtension: String
    public let byteSize: Int
    public let charCount: Int
    public let extractedText: String
    public let wasTruncated: Bool

    public init(
        id: String = UUID().uuidString.lowercased(),
        fileName: String,
        fileExtension: String,
        byteSize: Int,
        charCount: Int,
        extractedText: String,
        wasTruncated: Bool
    ) {
        self.id = id
        self.fileName = fileName
        self.fileExtension = fileExtension
        self.byteSize = byteSize
        self.charCount = charCount
        self.extractedText = extractedText
        self.wasTruncated = wasTruncated
    }

    public var shortSizeLabel: String {
        if charCount >= 1000 {
            return String(format: "%.1fk chars", Double(charCount) / 1000.0)
        }
        return "\(charCount) chars"
    }
}

/// Purely offline document text extractor for General & Docs Chat (zero network uploads).
public enum AttachedDocumentExtractor {
    public static let maxCharsPerDocument = 8_000
    public static let maxCombinedChars = 14_000

    public static let supportedContentTypes: [UTType] = {
        var types: [UTType] = [
            .pdf,
            .plainText,
            .rtf,
            .rtfd,
            .commaSeparatedText,
            .json,
            .html,
            .xml,
            .yaml,
            .sourceCode,
            .data
        ]
        if let md = UTType(filenameExtension: "md"), !types.contains(md) {
            types.insert(md, at: 2)
        }
        return types
    }()

    public static func fromPastedText(title: String, text: String) -> AttachedChatDocument? {
        let normalized = text
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !normalized.isEmpty else { return nil }

        let truncated = normalized.count > maxCharsPerDocument
        let finalText = truncated ? String(normalized.prefix(maxCharsPerDocument)) : normalized
        let trimmedTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let fileName = trimmedTitle.isEmpty ? "Pasted Note.txt" : trimmedTitle

        return AttachedChatDocument(
            fileName: fileName,
            fileExtension: "txt",
            byteSize: finalText.utf8.count,
            charCount: finalText.count,
            extractedText: finalText,
            wasTruncated: truncated
        )
    }

    public static func extract(from url: URL) throws -> AttachedChatDocument {
        let accessed = url.startAccessingSecurityScopedResource()
        defer {
            if accessed {
                url.stopAccessingSecurityScopedResource()
            }
        }

        let values = try? url.resourceValues(forKeys: [.fileSizeKey, .nameKey])
        let fileName = values?.name ?? url.lastPathComponent
        let ext = url.pathExtension.lowercased()
        let byteSize = values?.fileSize ?? ((try? Data(contentsOf: url).count) ?? 0)

        let rawText: String
        if ext == "pdf" {
            rawText = extractPdfText(url: url)
        } else if ext == "rtf" || ext == "rtfd" || ext == "html" || ext == "htm" || ext == "doc" || ext == "docx" {
            rawText = extractAttributedText(url: url) ?? extractPlainText(url: url)
        } else {
            rawText = extractPlainText(url: url)
        }

        let normalized = rawText
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .trimmingCharacters(in: .whitespacesAndNewlines)

        let truncated = normalized.count > maxCharsPerDocument
        let finalText = truncated ? String(normalized.prefix(maxCharsPerDocument)) : normalized

        return AttachedChatDocument(
            fileName: fileName,
            fileExtension: ext.isEmpty ? "txt" : ext,
            byteSize: byteSize,
            charCount: finalText.count,
            extractedText: finalText,
            wasTruncated: truncated
        )
    }

    public static func buildCombinedContext(from docs: [AttachedChatDocument]) -> String? {
        guard !docs.isEmpty else { return nil }
        var remaining = maxCombinedChars
        var sections: [String] = []
        for doc in docs {
            guard remaining > 0 else { break }
            let header = "[DOCUMENT: \(doc.fileName)]\n"
            let allowance = max(0, remaining - header.count)
            guard allowance > 64 else { break }
            let slice = doc.extractedText.count > allowance
                ? String(doc.extractedText.prefix(allowance)) + "\n[...truncated...]"
                : doc.extractedText
            let block = header + slice
            sections.append(block)
            remaining -= block.count + 2
        }
        let joined = sections.joined(separator: "\n\n").trimmingCharacters(in: .whitespacesAndNewlines)
        return joined.isEmpty ? nil : joined
    }

    private static func extractPdfText(url: URL) -> String {
        guard let doc = PDFDocument(url: url) else { return "" }
        var pages: [String] = []
        for idx in 0..<min(doc.pageCount, 40) {
            if let text = doc.page(at: idx)?.string?.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty {
                pages.append("--- Page \(idx + 1) ---\n\(text)")
            }
            if pages.reduce(0, { $0 + $1.count }) > maxCharsPerDocument * 2 {
                break
            }
        }
        return pages.joined(separator: "\n\n")
    }

    private static func extractAttributedText(url: URL) -> String? {
        guard let attr = try? NSAttributedString(
            url: url,
            options: [:],
            documentAttributes: nil
        ) else {
            return nil
        }
        return attr.string
    }

    private static func extractPlainText(url: URL) -> String {
        guard let data = try? Data(contentsOf: url) else { return "" }
        if let utf8 = String(data: data, encoding: .utf8) { return utf8 }
        if let utf16 = String(data: data, encoding: .utf16) { return utf16 }
        return String(data: data, encoding: .isoLatin1) ?? ""
    }
}
