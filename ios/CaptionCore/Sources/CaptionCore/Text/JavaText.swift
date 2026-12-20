import Foundation

/// Text rules of the Android app. Its files are read and written here too, and Swift's own rules
/// differ: "\r\n" is one Character, and a tab swallows an accent that follows it.
enum JavaText {

    static let vietnamese = Locale(identifier: "vi")

    /// Like String.trim(): everything up to the space character goes.
    static func trim(_ s: String) -> String {
        let all = s.unicodeScalars
        guard let first = all.firstIndex(where: { $0.value > 32 }),
              let last = all.lastIndex(where: { $0.value > 32 }) else { return "" }
        return String(all[first...last])
    }

    /// `\s` of a Java regular expression.
    static func isSpace(_ u: Unicode.Scalar) -> Bool {
        u.value == 32 || (9...13).contains(u.value)
    }

    /// The words of a text; like `trim().split("\\s+")`, a blank text is one empty word.
    static func words(_ s: String) -> [String] {
        let parts = s.unicodeScalars.split(whereSeparator: isSpace).map(String.init)
        return parts.isEmpty ? [""] : parts
    }

    static func split(_ s: String, at separator: Unicode.Scalar, max: Int) -> [String] {
        s.unicodeScalars.split(separator: separator, maxSplits: max - 1,
                               omittingEmptySubsequences: false).map(String.init)
    }

    /// Lines ended by \n, \r or \r\n; no empty line after the last end.
    static func lines(_ s: String) -> [String] {
        var out: [String] = []
        var current = String.UnicodeScalarView()
        var afterReturn = false
        for u in s.unicodeScalars {
            if u == "\n" && afterReturn {
                afterReturn = false
                continue
            }
            afterReturn = u == "\r"
            if u == "\n" || u == "\r" {
                out.append(String(current))
                current = String.UnicodeScalarView()
            } else {
                current.append(u)
            }
        }
        if !current.isEmpty { out.append(String(current)) }
        return out
    }

    /// Runs of line breaks and tabs become one space.
    static func oneLine(_ s: String) -> String {
        var out = String.UnicodeScalarView()
        var inBreak = false
        for u in s.unicodeScalars {
            let isBreak = u == "\n" || u == "\r" || u == "\t"
            if !isBreak { out.append(u) } else if !inBreak { out.append(" ") }
            inBreak = isBreak
        }
        return String(out)
    }

    /// The first `max` UTF-16 units, never half an emoji.
    static func prefix(_ s: String, _ max: Int) -> String {
        guard s.utf16.count > max else { return s }
        var units = Array(s.utf16.prefix(max))
        if let last = units.last, UTF16.isLeadSurrogate(last) { units.removeLast() }
        return String(decoding: units, as: UTF16.self)
    }

    static func capitalised(_ s: String) -> String {
        s.prefix(1).uppercased(with: vietnamese) + s.dropFirst()
    }

    /// Order of String.compareTo.
    static func precedes(_ a: String, _ b: String) -> Bool {
        a.utf16.lexicographicallyPrecedes(b.utf16)
    }
}
