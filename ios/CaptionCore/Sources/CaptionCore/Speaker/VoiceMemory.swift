import Foundation

/// Remembers the voices of people the user named, so that the next conversation shows their names
/// by itself. Only names given by the user are learned, never guesses of the app.
public final class VoiceMemory: SessionVoices, @unchecked Sendable {

    /// Numbers per voice in the bundled speaker model.
    public static let modelDim = 192

    private let monitor = Monitor()
    private let sessionDir: URL
    private let dim: Int
    public let book: VoiceBook
    private var enabled: Bool
    private var session = VoiceSession()

    public init(bookFile: URL, sessionDir: URL, dim: Int = VoiceMemory.modelDim, enabled: Bool) {
        self.sessionDir = sessionDir
        self.dim = dim
        self.enabled = enabled
        book = VoiceBook(file: bookFile, dim: dim)
    }

    public var isEnabled: Bool {
        get { monitor.sync { enabled } }
        set { monitor.sync { enabled = newValue } }
    }

    /// Speakers of a new session; it knows the remembered people.
    public func newSession() -> VoiceSession {
        monitor.sync {
            session = VoiceSession(known: enabled ? book.known() : [])
            return session
        }
    }

    public func recognised() -> [Int: String] {
        monitor.sync { enabled ? session.recognised() : [:] }
    }

    public func numbers() -> Set<Int> {
        monitor.sync { session.numbers() }
    }

    public func assigned(_ turns: [Int], to speaker: Int, byHand: Bool) {
        monitor.sync { session.assign(turns, to: speaker, pinned: byHand) }
    }

    public func save(_ id: String, turnOfLine: [Int64: Int]) throws {
        try monitor.sync {
            if enabled { try lineVoices(id).append(turnOfLine.compactMapValues(session.voiceOfTurn)) }
        }
    }

    public func named(_ id: String, savedLines: [Int64: Int]?, numbers: [Int],
                      before: [Int: String], after: [Int: String]) throws -> Bool {
        try monitor.sync {
            let name = numbers.compactMap { after[$0] }.last
            let dropped = Set(numbers.compactMap { before[$0] }).subtracting(after.values)
            // Also when nothing is remembered: people the user named must stay apart
            if savedLines == nil { session.setName(numbers, name) }
            guard enabled else { return false }
            for old in dropped { try book.forget(old, session: id) }
            guard let name else { return false }
            return try learn(id, savedLines, name, speechOf(id, savedLines, name, after))
        }
    }

    public func corrected(_ id: String, savedLines: [Int64: Int]?, from: Int, to: Int,
                          names: [Int: String]) throws -> Bool {
        try monitor.sync {
            guard enabled else { return false }
            if let loser = names[from], book.has(loser, session: id) {
                let left = try speechOf(id, savedLines, loser, names)
                if left.sum == nil {
                    try book.forget(loser, session: id)
                } else {
                    _ = try learn(id, savedLines, loser, left)
                }
            }
            guard let winner = names[to] else { return false }
            return try learn(id, savedLines, winner, speechOf(id, savedLines, winner, names))
        }
    }

    /// False when there is too little; what this session gave before then stays.
    private func learn(_ id: String, _ savedLines: [Int64: Int]?, _ name: String,
                       _ speech: VoiceSum) throws -> Bool {
        guard let sum = speech.sum else { return false }
        // A running session goes on, so finished() gets more of the voice
        if savedLines != nil && speech.seconds < VoiceSession.minKnownSec { return false }
        try book.remember(name, session: id, sum)
        return true
    }

    /// All speech of a person in a session; empty when there is none.
    private func speechOf(_ id: String, _ savedLines: [Int64: Int]?, _ name: String,
                          _ names: [Int: String]) throws -> VoiceSum {
        let speakers = Self.numbersOf(name, names)
        guard let savedLines else { return session.speechOf(speakers) }
        var out = VoiceSum()
        for (key, voice) in try lineVoices(id).read().sorted(by: { $0.key < $1.key }) {
            if let speaker = savedLines[key], speakers.contains(speaker) { out.add(voice) }
        }
        return out
    }

    public func similar(_ id: String, lines: [TranscriptStore.Line], from: Set<Int>,
                        to: Set<Int>) throws -> Set<Int64> {
        try monitor.sync {
            var target: Set<Int64> = [], rest: Set<Int64> = [], pinned: Set<Int64> = []
            for line in lines {
                if to.contains(line.speaker) {
                    target.insert(line.millis)
                } else if from.contains(line.speaker) {
                    rest.insert(line.millis)
                }
                if line.pinned { pinned.insert(line.millis) }
            }
            return VoiceRegroup.similar(try lineVoices(id).read(), target: target, rest: rest,
                                        pinned: pinned)
        }
    }

    public func finished(_ id: String, names: [Int: String]) throws {
        try monitor.sync {
            guard enabled else { return }
            var longer: [String: [Float]] = [:]
            for name in Set(names.values) where book.has(name, session: id) {
                longer[name] = session.voiceOf(Self.numbersOf(name, names))
            }
            try book.rememberAll(longer, session: id)
        }
    }

    private func lineVoices(_ id: String) -> LineVoices {
        LineVoices(file: sessionDir.appendingPathComponent("\(id).voices"), dim: dim)
    }

    private static func numbersOf(_ name: String, _ names: [Int: String]) -> [Int] {
        names.filter { $0.value == name }.keys.sorted()
    }
}
