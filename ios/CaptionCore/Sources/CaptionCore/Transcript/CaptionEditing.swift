/// The text being edited: one paragraph per sentence.
public enum CaptionEditing {

    public static let separator = "\n\n"

    public static func text(_ lines: [String]) -> String {
        lines.joined(separator: separator)
    }

    /// Where line `index` stands in `text(lines)`, in UTF-16 units.
    public static func range(of index: Int, in lines: [String]) -> Range<Int> {
        let start = lines[..<index].reduce(0) { $0 + $1.utf16.count + separator.utf16.count }
        return start..<(start + lines[index].utf16.count)
    }

    /// One sentence per non-blank line.
    public static func splitLines(_ text: String) -> [String] {
        JavaText.lines(text.replacingLineSeparators()).map(JavaText.trim).filter { !$0.isEmpty }
    }

    /// The paragraph at `position` (UTF-16 units), with the blank lines separating it.
    public static func sentenceRange(_ text: String, at position: Int) -> Range<Int> {
        let units = Array(text.utf16)
        let newline = UInt16(10)
        var start = position
        while start > 0 && units[start - 1] != newline { start -= 1 }
        var end = position
        while end < units.count && units[end] != newline { end += 1 }
        while end < units.count && units[end] == newline { end += 1 }
        if end == units.count {
            while start > 0 && units[start - 1] == newline { start -= 1 }
        }
        return start..<end
    }
}

private extension String {
    /// Pasted text may hold other line ends: vertical tab, form feed, U+0085, U+2028, U+2029.
    func replacingLineSeparators() -> String {
        var out = String.UnicodeScalarView()
        for u in unicodeScalars {
            let ends = [0x0B, 0x0C, 0x85, 0x2028, 0x2029].contains(u.value)
            out.append(ends ? "\n" : u)
        }
        return String(out)
    }
}
