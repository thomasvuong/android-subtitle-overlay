/// Turns a session name into a file name every phone, computer and chat app accepts.
public enum ShareFileName {

    // With 3-byte Vietnamese letters this stays below the 255-byte limit of file systems
    static let maxLength = 80
    private static let fallback = "Phu de"

    public static func of(_ sessionName: String) -> String {
        var out = String.UnicodeScalarView()
        for u in sessionName.unicodeScalars {
            let mapped: Unicode.Scalar = "/\\:".unicodeScalars.contains(u) ? "-" // keeps dates readable
                : isRefused(u) || JavaText.isSpace(u) ? " " : u
            if mapped == " " && out.last == " " { continue }
            if out.isEmpty && isEdge(mapped) { continue }
            out.append(mapped)
        }
        var cut = JavaText.prefix(String(out), maxLength).unicodeScalars
        while let last = cut.last, isEdge(last) { cut.removeLast() }
        return (cut.isEmpty ? fallback : String(cut)) + ".txt"
    }

    private static func isEdge(_ u: Unicode.Scalar) -> Bool {
        u == "." || u == " "
    }

    /// Also invisible direction marks, which can disguise a file name.
    private static func isRefused(_ u: Unicode.Scalar) -> Bool {
        switch u.value {
        case 0...0x1F, 0x7F...0x9F, 0x2028, 0x2029, 0x200E, 0x200F, 0x202A...0x202E, 0x2066...0x2069:
            return true
        default:
            return "*?\"<>|".unicodeScalars.contains(u)
        }
    }
}
