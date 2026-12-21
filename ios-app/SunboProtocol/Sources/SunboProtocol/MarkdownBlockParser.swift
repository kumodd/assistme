import Foundation

/// Structured block representation produced by `MarkdownBlockParser` for crisp,
/// streaming-safe Markdown rendering across Sunbo iOS views.
public enum MarkdownBlock: Sendable, Equatable {
    case heading(level: Int, text: String)
    case bullet(indent: Int, text: String)
    case numbered(index: String, indent: Int, text: String)
    case checkbox(checked: Bool, indent: Int, text: String)
    case blockquote(text: String)
    case codeBlock(language: String?, code: String)
    case table(headers: [String], rows: [[String]])
    case divider
    case paragraph(text: String)
}

/// Pure Swift 6 Markdown block parser supporting headings, nested bullets, numbered lists,
/// checkboxes, blockquotes, fenced code blocks (including unclosed fences while streaming),
/// GitHub-style pipe tables, horizontal rules, and `[S#]` / `[MM:SS]` citation extraction.
public enum MarkdownBlockParser: Sendable {
    public static func parse(_ raw: String) -> [MarkdownBlock] {
        let normalized = raw.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n")
        let lines = normalized.components(separatedBy: "\n")
        var blocks: [MarkdownBlock] = []
        var i = 0

        while i < lines.count {
            let rawLine = lines[i]
            let trimmed = rawLine.trimmingCharacters(in: .whitespaces)

            if trimmed.isEmpty {
                i += 1
                continue
            }

            // Fenced code block (```lang ... ```; tolerates unclosed fence during streaming)
            if trimmed.hasPrefix("```") {
                let langRaw = String(trimmed.dropFirst(3)).trimmingCharacters(in: .whitespaces)
                let lang = langRaw.isEmpty ? nil : langRaw
                var codeLines: [String] = []
                i += 1
                while i < lines.count {
                    let candidate = lines[i].trimmingCharacters(in: .whitespaces)
                    if candidate.hasPrefix("```") {
                        i += 1
                        break
                    }
                    codeLines.append(lines[i])
                    i += 1
                }
                blocks.append(.codeBlock(language: lang, code: codeLines.joined(separator: "\n")))
                continue
            }

            // Horizontal rule (---, ***, ___)
            if isHorizontalRule(trimmed) {
                blocks.append(.divider)
                i += 1
                continue
            }

            // Heading (# .. ####)
            if let (level, headingText) = parseHeading(trimmed) {
                blocks.append(.heading(level: level, text: headingText))
                i += 1
                continue
            }

            // GitHub-style pipe table (header row + separator row)
            if trimmed.contains("|"), i + 1 < lines.count, isTableSeparator(lines[i + 1]) {
                let headers = parseTableRow(trimmed)
                i += 2
                var rows: [[String]] = []
                while i < lines.count {
                    let rowLine = lines[i].trimmingCharacters(in: .whitespaces)
                    if rowLine.isEmpty || !rowLine.contains("|") { break }
                    rows.append(parseTableRow(rowLine))
                    i += 1
                }
                blocks.append(.table(headers: headers, rows: rows))
                continue
            }

            // Blockquote (merges consecutive `>` lines)
            if trimmed.hasPrefix(">") {
                var quoteLines: [String] = []
                while i < lines.count {
                    let qLine = lines[i].trimmingCharacters(in: .whitespaces)
                    guard qLine.hasPrefix(">") else { break }
                    let stripped = String(qLine.dropFirst()).trimmingCharacters(in: .whitespaces)
                    quoteLines.append(stripped)
                    i += 1
                }
                blocks.append(.blockquote(text: quoteLines.joined(separator: "\n")))
                continue
            }

            // Indentation calculation for list items
            let leadingSpaces = countLeadingIndentColumns(rawLine)
            let indentLevel = min(3, leadingSpaces / 2)

            // Checkbox (- [ ] / - [x] / * [X])
            if let (checked, body) = parseCheckbox(trimmed) {
                blocks.append(.checkbox(checked: checked, indent: indentLevel, text: body))
                i += 1
                continue
            }

            // Bullet (- / * / •)
            if trimmed.hasPrefix("- ") || trimmed.hasPrefix("* ") || trimmed.hasPrefix("• ") {
                let body = String(trimmed.dropFirst(2)).trimmingCharacters(in: .whitespaces)
                blocks.append(.bullet(indent: indentLevel, text: body))
                i += 1
                continue
            }

            // Numbered list (1. / 2) etc.)
            if let (idxStr, body) = parseNumberedItem(trimmed) {
                blocks.append(.numbered(index: idxStr, indent: indentLevel, text: body))
                i += 1
                continue
            }

            // Paragraph (merge consecutive plain lines until blank or block starter)
            var paraLines: [String] = [trimmed]
            i += 1
            while i < lines.count {
                let nextRaw = lines[i]
                let nextTrim = nextRaw.trimmingCharacters(in: .whitespaces)
                if nextTrim.isEmpty ||
                    nextTrim.hasPrefix("```") ||
                    nextTrim.hasPrefix(">") ||
                    nextTrim.hasPrefix("- ") ||
                    nextTrim.hasPrefix("* ") ||
                    nextTrim.hasPrefix("• ") ||
                    isHorizontalRule(nextTrim) ||
                    parseHeading(nextTrim) != nil ||
                    parseCheckbox(nextTrim) != nil ||
                    parseNumberedItem(nextTrim) != nil ||
                    (nextTrim.contains("|") && i + 1 < lines.count && isTableSeparator(lines[i + 1])) {
                    break
                }
                paraLines.append(nextTrim)
                i += 1
            }
            blocks.append(.paragraph(text: paraLines.joined(separator: "\n")))
        }

        return blocks
    }

    public static func extractCitationTokens(from raw: String, limit: Int = 8) -> [String] {
        let pattern = #"\[(S\d+|\d{1,2}:\d{2}(?::\d{2})?)\]"#
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return [] }
        let ns = raw as NSString
        var seen = Set<String>()
        var out: [String] = []
        for match in regex.matches(in: raw, range: NSRange(location: 0, length: ns.length)) {
            let token = ns.substring(with: match.range(at: 1))
            if seen.insert(token).inserted {
                out.append(token)
            }
            if out.count >= limit { break }
        }
        return out
    }

    private static func isHorizontalRule(_ trimmed: String) -> Bool {
        let compact = trimmed.filter { !$0.isWhitespace }
        guard compact.count >= 3 else { return false }
        let first = compact.first!
        return (first == "-" || first == "*" || first == "_") && compact.allSatisfy { $0 == first }
    }

    private static func parseHeading(_ trimmed: String) -> (Int, String)? {
        var count = 0
        for ch in trimmed {
            if ch == "#" { count += 1 } else { break }
        }
        guard (1...4).contains(count) else { return nil }
        let restIdx = trimmed.index(trimmed.startIndex, offsetBy: count)
        guard restIdx < trimmed.endIndex, trimmed[restIdx] == " " else { return nil }
        let text = String(trimmed[restIdx...]).trimmingCharacters(in: .whitespaces)
        return (count, text)
    }

    private static func parseCheckbox(_ trimmed: String) -> (Bool, String)? {
        guard trimmed.count >= 6 else { return nil }
        let prefix = String(trimmed.prefix(6))
        if prefix == "- [ ] " || prefix == "* [ ] " {
            return (false, String(trimmed.dropFirst(6)).trimmingCharacters(in: .whitespaces))
        }
        if prefix == "- [x] " || prefix == "- [X] " || prefix == "* [x] " || prefix == "* [X] " {
            return (true, String(trimmed.dropFirst(6)).trimmingCharacters(in: .whitespaces))
        }
        return nil
    }

    private static func parseNumberedItem(_ trimmed: String) -> (String, String)? {
        var digits = ""
        var idx = trimmed.startIndex
        while idx < trimmed.endIndex, trimmed[idx].isNumber {
            digits.append(trimmed[idx])
            idx = trimmed.index(after: idx)
        }
        guard !digits.isEmpty, digits.count <= 3, idx < trimmed.endIndex else { return nil }
        let sep = trimmed[idx]
        guard sep == "." || sep == ")" else { return nil }
        let afterSep = trimmed.index(after: idx)
        guard afterSep < trimmed.endIndex, trimmed[afterSep] == " " else { return nil }
        let body = String(trimmed[trimmed.index(after: afterSep)...]).trimmingCharacters(in: .whitespaces)
        return (digits, body)
    }

    private static func countLeadingIndentColumns(_ line: String) -> Int {
        var cols = 0
        for ch in line {
            if ch == " " { cols += 1 }
            else if ch == "\t" { cols += 2 }
            else { break }
        }
        return cols
    }

    private static func isTableSeparator(_ line: String) -> Bool {
        let trimmed = line.trimmingCharacters(in: .whitespaces)
        guard trimmed.contains("|") && trimmed.contains("-") else { return false }
        let cells = parseTableRow(trimmed)
        guard !cells.isEmpty else { return false }
        return cells.allSatisfy { cell in
            let cleaned = cell.trimmingCharacters(in: .whitespaces)
            guard !cleaned.isEmpty else { return false }
            return cleaned.allSatisfy { $0 == "-" || $0 == ":" } && cleaned.contains("-")
        }
    }

    private static func parseTableRow(_ line: String) -> [String] {
        var s = line.trimmingCharacters(in: .whitespaces)
        if s.hasPrefix("|") { s.removeFirst() }
        if s.hasSuffix("|") { s.removeLast() }
        return s.components(separatedBy: "|").map { $0.trimmingCharacters(in: .whitespaces) }
    }
}
