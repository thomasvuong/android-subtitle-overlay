/// The running session's sentences on the screen.
public struct SubtitleHistory {

    public static let maxLines = 300
    /// Number of most recent history lines compared against the live text.
    static let overlapLines = 3

    /// One sentence on screen.
    private struct Item {
        let id: Int
        let text: String
        var speaker: Int
        /// Its line in the saved file, 0 when it is in none.
        let key: Int64
    }

    /// A sentence with the speaker label to show above it (nil: none).
    public struct Row: Equatable, Identifiable {
        /// Stays the same while the sentence is on the screen.
        public let id: Int
        public let text: String
        public let label: SpeakerLabels.Label?
    }

    private var items: [Item] = []
    private var lastId = 0
    private var speakerNames: [Int: String] = [:]
    /// Lines that left the screen (past the cap), without their text.
    private var gone: [Item] = []
    /// Last sentences exactly as recognized: live text overlaps these even after the user edits them.
    public private(set) var recentRaw: [String] = []

    public init() {}

    /// Appends a sentence; blank input is ignored; oldest lines are dropped past the cap.
    ///
    /// - Parameters:
    ///   - speaker: number within the running session, 0 when unknown
    ///   - key: its line in the saved file, 0 when it is in none
    public mutating func append(_ sentence: String, speaker: Int = 0, key: Int64 = 0) {
        let s = JavaText.trim(sentence)
        if s.isEmpty { return }
        items.append(item(s, speaker, key))
        recentRaw = Array((recentRaw + [s]).suffix(Self.overlapLines))
        trim()
    }

    private mutating func item(_ text: String, _ speaker: Int, _ key: Int64) -> Item {
        lastId += 1
        return Item(id: lastId, text: text, speaker: speaker, key: key)
    }

    private mutating func trim() {
        let tooMany = max(0, items.count - Self.maxLines)
        gone += items.prefix(tooMany).map { Item(id: $0.id, text: "", speaker: $0.speaker, key: $0.key) }
        items.removeFirst(tooMany)
    }

    /// Another file was started: its window begins empty. The recognizer may go on, and its live
    /// text still repeats the last words, so `recentRaw` stays until `forgetOverlap`.
    public mutating func startSession() {
        items = []
        speakerNames = [:]
        gone = []
    }

    /// Recognition restarted: the raw overlap buffer is no longer valid.
    public mutating func forgetOverlap() {
        recentRaw = []
    }

    /// Names given to speakers of the running session.
    public mutating func setSpeakerNames(_ names: [Int: String]) {
        speakerNames = names
    }

    /// Lines (by key) that turned out to be someone else's.
    public mutating func setSpeakers(_ speakers: [Int64: Int]) {
        if speakers.isEmpty { return }
        func change(_ list: inout [Item]) {
            for i in list.indices where list[i].key != 0 {
                if let speaker = speakers[list[i].key] { list[i].speaker = speaker }
            }
        }
        change(&items)
        change(&gone)
    }

    /// Every speaker of the running session so far, as in its saved file.
    public var sessionSpeakers: Set<Int> {
        Set(gone.map(\.speaker)).union(items.map(\.speaker))
    }

    /// All lines, each with the name of its speaker if known.
    public var rows: [Row] {
        var labels: [Int: SpeakerLabels.Label] = [:]
        for speaker in Set(items.map(\.speaker)) { labels[speaker] = SpeakerLabels.of(speaker, speakerNames) }
        return items.map { Row(id: $0.id, text: $0.text, label: labels[$0.speaker]) }
    }

    /// All lines for copying: names only where the speaker changes.
    var rowsToCopy: [Row] {
        let labels = SpeakerLabels.whereChanged(items.map(\.speaker), everyone: sessionSpeakers, speakerNames)
        return zip(items, labels).map { Row(id: $0.id, text: $0.text, label: $1) }
    }

    /// Nil when there is nothing to copy.
    public var textToCopy: String? {
        if items.isEmpty { return nil }
        return rowsToCopy.map { ($0.label.map { "\($0.name):\n" } ?? "") + $0.text }
            .joined(separator: "\n\n")
    }

    public var lines: [String] { items.map(\.text) }

    /// Replaces the session's lines with `edited`, keeping the newest `added` ones.
    ///
    /// - Parameter keys: the lines of `edited` in the saved file
    public mutating func replaceSession(_ edited: [String], added: Int, keys: [Int64]) {
        let split = items.count - min(added, items.count)
        let old = Array(items[..<split]), kept = Array(items[split...])
        let sources = EditMapping.sources(old.map(\.text), edited)
        items = []
        for (i, source) in sources.enumerated() {
            items.append(item(edited[i], source.map { old[$0].speaker } ?? 0, keys[i]))
        }
        items += kept
        trim()
    }

    // --- live text ---

    /// The part of the live text that is not on the screen yet as finished sentences.
    public func liveRemainder(_ live: String) -> String {
        JavaText.trim(Self.liveRemainder(recentRaw, live))
    }

    private static func normalised(_ word: String) -> String {
        word.filter { !".,!?…;:".contains($0) }.lowercased()
    }

    /// Removes from the start of `live` the longest run of words that is also a suffix of the last
    /// `overlapLines` history lines (word-level, without case and punctuation). `live` unchanged
    /// when nothing overlaps.
    static func liveRemainder(_ history: [String], _ live: String) -> String {
        let said = history.suffix(overlapLines).flatMap { JavaText.words($0) }.map(normalised)
        let words = JavaText.words(live)
        let now = words.map(normalised)
        for n in stride(from: min(said.count, now.count), to: 0, by: -1) {
            let end = said.suffix(n)
            if end.elementsEqual(now.prefix(n)) && !end.contains("") {
                return words.dropFirst(n).joined(separator: " ")
            }
        }
        return live
    }
}
