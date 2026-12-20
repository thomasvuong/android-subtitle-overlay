import Foundation

/// Saved sessions as plain files, the same as in the Android app. `<id>.txt` holds one sentence per
/// line: `time TAB text`, then `TAB speaker` when known (with `!` when the user said so). The time
/// is different in every line and serves as its key. `<id>.name` optionally holds a user-chosen
/// name and `<id>.speakers` the names given to speakers (`number TAB name`).
public final class TranscriptStore: @unchecked Sendable {

    public static let maxNameLength = 80
    public static let maxSpeakerNameLength = 40

    /// One saved session.
    public struct Session: Identifiable, Equatable {
        public let id: String
        public let startMillis: Int64
        /// User-chosen name, or nil when the date/time name is used.
        public let customName: String?
        public let lineCount: Int
        /// First sentence, empty when the session has none.
        public let preview: String
        let dateName: String

        public var displayName: String { customName ?? dateName }
    }

    /// One finalized sentence.
    public struct Line: Equatable {
        public let millis: Int64
        public let text: String
        /// 1, 2, ... within the session; 0 when unknown (also in files of older versions).
        public let speaker: Int
        /// The user said who it is: the app must not change it.
        public let pinned: Bool

        init(_ millis: Int64, _ text: String, _ speaker: Int, pinned: Bool = false) {
            self.millis = millis
            self.text = text
            self.speaker = speaker
            self.pinned = pinned
        }

        var row: String {
            "\(millis)\t\(text)" + (speaker > 0 ? "\t\(speaker)\(pinned ? "!" : "")" : "") + "\n"
        }

        func at(_ millis: Int64) -> Line {
            Line(millis, text, speaker, pinned: pinned)
        }
    }

    private static let changedWhileEditing = FileProblem("Bản lưu đã thay đổi trong lúc sửa")

    private let monitor = Monitor()
    private let dir: URL
    private let dates: DateText
    /// Highest key of the session written last, so that appending need not read the file.
    private var lastKey: (id: String, key: Int64)?

    public init(dir: URL, zone: TimeZone = .current) {
        self.dir = dir
        dates = DateText(zone)
    }

    // --- sentences ---

    /// Reserves a new id for a session starting at `startMillis` and creates its empty file.
    public func create(_ startMillis: Int64) throws -> String {
        try monitor.sync {
            try FileWriting.ensureDirectory(dir)
            let base = dates.id(startMillis)
            var id = base
            var n = 2
            while try !FileWriting.createNew(txt(id)) {
                id = "\(base)-\(n)"
                n += 1
            }
            return id
        }
    }

    /// - Returns: the time really stored: later than that of every line before, so it is unique
    @discardableResult
    public func append(_ id: String, _ millis: Int64, _ text: String, speaker: Int = 0) throws -> Int64 {
        try monitor.sync {
            try Self.check(id)
            try FileWriting.ensureDirectory(dir)
            let last = lastKey?.id == id ? lastKey?.key : try linesOrThrow(id).map(\.millis).max()
            let key = last.map { max(millis, $0 + 1) } ?? millis
            try FileWriting.append(Line(key, Self.sanitizeText(text), speaker).row, to: txt(id))
            lastKey = (id, key)
            return key
        }
    }

    /// Gives lines another speaker; unknown keys and lines the user assigned by hand are left out.
    ///
    /// - Returns: what was really changed
    func setSpeakers(_ id: String, _ speakers: [Int64: Int]) throws -> [Int64: Int] {
        guard speakers.values.allSatisfy({ $0 > 0 }) else { throw FileProblem("Bad speaker number") }
        return try changeLines(id) { line in
            guard let speaker = speakers[line.millis], !line.pinned, line.speaker != speaker else {
                return nil
            }
            return Line(line.millis, line.text, speaker)
        }
    }

    /// The user said who spoke this line; `setSpeakers` will not change it any more.
    func pinSpeaker(_ id: String, _ key: Int64, _ speaker: Int) throws {
        guard speaker > 0 else { throw FileProblem("Bad speaker number") }
        let changed = try changeLines(id) {
            $0.millis == key ? Line(key, $0.text, speaker, pinned: true) : nil
        }
        if changed.isEmpty { throw FileProblem("Không tìm thấy câu này") }
    }

    /// Gives lines back the speaker they had in `before`; later and deleted lines do not matter.
    func restoreSpeakers(_ id: String, _ before: [Line]) throws -> [Int64: Int] {
        let old = Dictionary(uniqueKeysWithValues: before.map { ($0.millis, $0) })
        return try changeLines(id) { line in
            guard let was = old[line.millis],
                  was.speaker != line.speaker || was.pinned != line.pinned else { return nil }
            return Line(line.millis, line.text, was.speaker, pinned: was.pinned)
        }
    }

    /// Writes the file when `change` gives a new line for at least one; returns their speakers.
    private func changeLines(_ id: String, _ change: (Line) -> Line?) throws -> [Int64: Int] {
        try monitor.sync {
            try requireSession(id)
            var changed: [Int64: Int] = [:]
            let out = try linesOrThrow(id).map { line in
                guard let new = change(line) else { return line }
                changed[new.millis] = new.speaker
                return new
            }
            if !changed.isEmpty { try write(id, out) }
            return changed
        }
    }

    /// Replaces the sentences `original` with `edited`. `original` must sit right before the newest
    /// `added` lines of the file; anything else means the caller is out of step with the file, and
    /// nothing is written.
    ///
    /// - Returns: the keys of the edited sentences
    @discardableResult
    public func replaceTail(_ id: String, original: [String], added: Int,
                            edited: [String]) throws -> [Int64] {
        try monitor.sync {
            try requireSession(id)
            let lines = try linesOrThrow(id)
            let end = lines.count - added
            let start = end - original.count
            guard start >= 0, zip(original, lines[start..<end]).allSatisfy({
                JavaText.trim(Self.sanitizeText($0)) == JavaText.trim($1.text)
            }) else { throw Self.changedWhileEditing }
            let replaced = withTimes(lines, start..<end, edited, fallback: startMillis(id) ?? 0)
            try write(id, lines[..<start] + replaced + lines[end...])
            lastKey = nil // a sentence added at the end may have a higher key
            return replaced.map(\.millis)
        }
    }

    /// The edited form of the lines in `range`. Untouched sentences keep time and speaker; changed
    /// ones take those of the line they replace. When several stem from one line, only one can keep
    /// its time; the others get the next free ones.
    private func withTimes(_ all: [Line], _ range: Range<Int>, _ edited: [String],
                           fallback: Int64) -> [Line] {
        let old = Array(all[range])
        let oldTexts = old.map { JavaText.trim($0.text) }
        let sources = EditMapping.sources(oldTexts, edited)
        let heirs = EditMapping.heirs(sources, oldTexts, edited)
        var used = Set(all.map(\.millis))
        return edited.indices.map { i in
            let text = Self.sanitizeText(edited[i])
            guard let source = sources[i] else {
                return Line(Self.firstFree(fallback, &used), text, 0)
            }
            let from = old[source]
            let millis = heirs[source] == i ? from.millis : Self.firstFree(from.millis, &used)
            return Line(millis, text, from.speaker, pinned: from.pinned)
        }
    }

    private static func firstFree(_ millis: Int64, _ used: inout Set<Int64>) -> Int64 {
        var free = millis
        while !used.insert(free).inserted { free += 1 }
        return free
    }

    // --- names of speakers ---

    /// Names given to speakers of the session; speakers without one are not in the map.
    public func speakerNames(_ id: String) -> [Int: String] {
        // The text stays readable with default names
        monitor.sync { (try? readSpeakerNames(id)) ?? [:] }
    }

    /// Gives several speakers the same name in one write; a blank name brings the default back.
    func setSpeakerNames(_ id: String, _ numbers: [Int], _ name: String) throws {
        try monitor.sync {
            try requireSession(id)
            // Read strictly: after a failed read, writing would wipe the other names
            try writeSpeakerNames(id, Self.with(try readSpeakerNames(id), numbers, name))
        }
    }

    func writeSpeakerNames(_ id: String, _ names: [Int: String]) throws {
        try monitor.sync {
            try requireSession(id)
            if names.isEmpty { return try FileWriting.deleteIfExists(file(id, "speakers")) }
            let rows = names.sorted { $0.key < $1.key }.map { "\($0.key)\t\($0.value)\n" }
            try FileWriting.replace(file(id, "speakers"), with: rows.joined())
        }
    }

    /// Copy of `names` with the given speakers renamed (blank = default name again).
    static func with(_ names: [Int: String], _ numbers: [Int], _ name: String) throws -> [Int: String] {
        let clean = sanitizeSpeakerName(name)
        var out = names
        for number in numbers {
            guard number > 0 else { throw FileProblem("Bad speaker number") }
            out[number] = clean.isEmpty ? nil : clean
        }
        return out
    }

    private func readSpeakerNames(_ id: String) throws -> [Int: String] {
        try Self.check(id)
        guard FileWriting.isFile(file(id, "speakers")) else { return [:] }
        var out: [Int: String] = [:]
        for line in JavaText.lines(String(decoding: try Data(contentsOf: file(id, "speakers")), as: UTF8.self)) {
            let parts = JavaText.split(line, at: "\t", max: 2)
            guard parts.count == 2, let number = Self.parseSpeaker(parts[0]), number > 0 else { continue }
            let name = Self.sanitizeSpeakerName(parts[1])
            if !name.isEmpty { out[number] = name }
        }
        return out
    }

    // --- sessions ---

    /// Sets the custom name; a blank name removes it so the date name is used again.
    public func rename(_ id: String, _ name: String) throws {
        try monitor.sync {
            try requireSession(id)
            let clean = Self.sanitizeName(name)
            if clean.isEmpty {
                try FileWriting.deleteIfExists(file(id, "name"))
            } else {
                try FileWriting.replace(file(id, "name"), with: clean)
            }
        }
    }

    public func delete(_ id: String) throws {
        try monitor.sync {
            try Self.check(id)
            if lastKey?.id == id { lastKey = nil }
            for kind in ["name", "speakers", "voices", "txt"] {
                try FileWriting.deleteIfExists(file(id, kind))
            }
        }
    }

    /// All sessions, newest first.
    public func list() -> [Session] {
        monitor.sync {
            let files = (try? FileManager.default.contentsOfDirectory(atPath: dir.path)) ?? []
            return files.filter { $0.hasSuffix(".txt") }.map { String($0.dropLast(4)) }
                .compactMap(get)
                .sorted { $0.startMillis != $1.startMillis ? $0.startMillis > $1.startMillis
                    : JavaText.precedes($1.id, $0.id) }
        }
    }

    /// Nil when the session does not exist.
    public func get(_ id: String) -> Session? {
        monitor.sync {
            guard Self.isId(id), FileWriting.isFile(txt(id)), let start = startMillis(id) else {
                return nil
            }
            let lines = read(id)
            return Session(id: id, startMillis: start, customName: customName(id), lineCount: lines.count,
                           preview: lines.first?.text ?? "", dateName: dates.dateTime(start))
        }
    }

    /// Empty when the file cannot be read.
    public func read(_ id: String) -> [Line] {
        monitor.sync { (try? linesOrThrow(id)) ?? [] }
    }

    /// Calendar-day label: "Hôm nay", "Hôm qua", else "Thứ Bảy, 19/12/2026".
    public static func dayLabel(_ startMillis: Int64, now: Int64, zone: TimeZone = .current) -> String {
        DateText(zone).dayLabel(startMillis, now: now)
    }

    private func customName(_ id: String) -> String? {
        guard let data = try? Data(contentsOf: file(id, "name")) else { return nil }
        let name = Self.sanitizeName(JavaText.lines(String(decoding: data, as: UTF8.self)).first ?? "")
        return name.isEmpty ? nil : name
    }

    private func startMillis(_ id: String) -> Int64? {
        dates.millis(id: String(id.prefix(19)))
    }

    // --- text rules ---

    public static func sanitizeName(_ name: String) -> String {
        sanitize(name, maxNameLength)
    }

    public static func sanitizeSpeakerName(_ name: String) -> String {
        sanitize(name, maxSpeakerNameLength)
    }

    private static func sanitize(_ name: String, _ max: Int) -> String {
        JavaText.trim(JavaText.prefix(JavaText.trim(JavaText.oneLine(name)), max))
    }

    private static func sanitizeText(_ text: String) -> String {
        var out = String.UnicodeScalarView()
        for u in text.unicodeScalars { out.append(u == "\n" || u == "\r" || u == "\t" ? " " : u) }
        return String(out)
    }

    /// yyyy-MM-dd_HH-mm-ss, then perhaps -2, -3, ...: also keeps paths out.
    private static func isId(_ id: String) -> Bool {
        id.range(of: "\\A[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2}(-[0-9]+)?\\z",
                 options: .regularExpression) != nil
    }

    private static func check(_ id: String) throws {
        if !isId(id) { throw FileProblem("Bad session id") }
    }

    private func requireSession(_ id: String) throws {
        try Self.check(id)
        if !FileWriting.isFile(txt(id)) { throw FileProblem("Không tìm thấy bản lưu này") }
    }

    // --- files ---

    private func write(_ id: String, _ lines: [Line]) throws {
        try FileWriting.replace(txt(id), with: lines.map(\.row).joined())
    }

    private func linesOrThrow(_ id: String) throws -> [Line] {
        try Self.check(id)
        guard FileWriting.isFile(txt(id)) else { return [] }
        var used: Set<Int64> = []
        return JavaText.lines(String(decoding: try Data(contentsOf: txt(id)), as: UTF8.self))
            .compactMap(Self.parse)
            // Older versions could give several lines the same time
            .map { $0.at(Self.firstFree($0.millis, &used)) }
    }

    private static func parse(_ raw: String) -> Line? {
        var parts = JavaText.split(raw, at: "\t", max: .max)
        guard parts.count > 1, let millis = Int64(parts[0]) else { return nil }
        parts.removeFirst()
        var speaker = 0, pinned = false
        // Texts are stored without tabs, so a second tab can only start the speaker column
        if parts.count > 1, let column = parts.last {
            let marked = column.hasSuffix("!")
            if let number = parseSpeaker(marked ? String(column.dropLast()) : column) {
                speaker = number
                pinned = marked
                parts.removeLast()
            }
        }
        let text = parts.joined(separator: "\t")
        return JavaText.trim(text).isEmpty ? nil : Line(millis, text, speaker, pinned: pinned)
    }

    /// Nil when `s` is not a speaker number.
    private static func parseSpeaker(_ s: String) -> Int? {
        (1...4).contains(s.utf8.count) && s.utf8.allSatisfy({ (48...57).contains($0) }) ? Int(s) : nil
    }

    private func txt(_ id: String) -> URL { file(id, "txt") }

    private func file(_ id: String, _ kind: String) -> URL {
        dir.appendingPathComponent("\(id).\(kind)")
    }
}
