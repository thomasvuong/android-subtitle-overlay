import Foundation

/// Receives what the recorder has to say to the user.
public protocol RecorderSink: AnyObject {
    func onError(_ error: Error)
    func onIgnored(_ reason: String)
    func onSaved(_ session: TranscriptStore.Session)
}

/// Saves every finalized sentence of the running subtitle session. The file is created lazily on
/// the first sentence, so a session in which nothing was said leaves nothing behind.
public final class TranscriptRecorder: @unchecked Sendable {

    /// After a silence this long the next sentence belongs to another conversation.
    static let newFileAfterMillis: Int64 = 10 * 60 * 1000
    /// How often the voices of a running session are written, so a killed app loses little.
    static let voiceSaveMillis: Int64 = 15_000
    /// Key of a sentence that is in no file.
    public static let notSaved: Int64 = 0
    private static let maxSpeaker = 99

    public let store: TranscriptStore
    private let monitor = Monitor()
    private weak var sink: RecorderSink?
    private let clock: () -> Int64

    private var active = false
    private var number = 0
    private var startMillis: Int64 = 0
    private var id: String?
    private var pendingName = ""
    /// Speaker names of the running session; in memory since every caption redraw needs them.
    private var names: [Int: String] = [:]
    /// Speakers whose name the user set or took away; the other names are recognised voices.
    private var namedByUser: Set<Int> = []
    private var errorReported = false
    private var lastSentenceMillis: Int64 = 0
    private var voicesSavedMillis: Int64 = 0
    private var voicesSavedUpTo = 0
    /// Line of each turn, in the current file only.
    private var keyOfTurn: [Int: Int64] = [:]
    /// Lines of the current file whose speaker changed after they were said.
    private var changed: [Int64: Int] = [:]
    /// Lines whose voice is not written yet, with their turn.
    private var unsavedVoices: [Int64: Int] = [:]

    /// Nil: people are not recognised across sessions.
    public var voices: SessionVoices?

    public init(store: TranscriptStore, sink: RecorderSink?,
                clock: @escaping () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) }) {
        self.store = store
        self.sink = sink
        self.clock = clock
    }

    // --- sessions ---

    public func begin() {
        monitor.sync {
            finishVoices() // a quick restart skips finish()
            active = true
            number += 1
            startMillis = clock()
            leaveFile()
            names = [:]
            namedByUser = []
            errorReported = false
        }
    }

    private func leaveFile() {
        id = nil
        pendingName = ""
        keyOfTurn = [:]
        changed = [:]
        unsavedVoices = [:]
    }

    public func finish() {
        monitor.sync {
            if active { announceSaved() }
            finishVoices()
            active = false
            id = nil
            pendingName = ""
        }
    }

    /// Writes what is only in memory; the session goes on. iOS may end the app without a word.
    public func checkpoint() {
        monitor.sync { finishVoices() }
    }

    /// Closes the running file; the next sentence opens a new one while listening goes on. Speaker
    /// names stay, since the speaker numbers still mean the same people.
    public func startNew() {
        monitor.sync {
            guard active, id != nil else { return }
            announceSaved()
            finishVoices()
            number += 1
            startMillis = clock()
            leaveFile()
            errorReported = false
        }
    }

    private func announceSaved() {
        if let id, let session = store.get(id), session.lineCount > 0 { sink?.onSaved(session) }
    }

    /// Changes every time a new session begins.
    public var sessionNumber: Int { monitor.sync { number } }

    /// Nil until the first sentence of the session is saved.
    public var currentId: String? { monitor.sync { id } }

    /// Call after a session file was deleted from a screen. Speaker names stay: the running session
    /// goes on in a new file with the same speaker numbers.
    public func onDeleted(_ deleted: String) {
        monitor.sync { if deleted == id { leaveFile() } }
    }

    // --- sentences ---

    /// - Parameters:
    ///   - speaker: number within the session, 0 when unknown
    ///   - relabels: earlier turns that turned out to be someone else's: turn to speaker
    /// - Returns: the key of the line in the file, `notSaved` when there is none
    @discardableResult
    public func onSentence(_ text: String, speaker: Int = 0, turn: Int = VoiceSession.noTurn,
                           relabels: [Int: Int] = [:]) -> Int64 {
        monitor.sync {
            if JavaText.trim(text).isEmpty { return Self.notSaved }
            if !active {
                sink?.onIgnored("sentence outside a session")
                return Self.notSaved
            }
            let now = clock()
            if id != nil && now - lastSentenceMillis >= Self.newFileAfterMillis { startNew() }
            lastSentenceMillis = now
            var key = Self.notSaved
            do {
                let id = try openFile()
                key = try store.append(id, now, text, speaker: speaker)
                if turn != VoiceSession.noTurn {
                    keyOfTurn[turn] = key
                    unsavedVoices[key] = turn
                }
                try relabel(id, relabels)
                if let voices {
                    try followRecognised(id, voices)
                    if speaker > 0 { try saveVoicesInTime(id, voices, now, speaker) }
                }
            } catch {
                if !errorReported { sink?.onError(error) }
                errorReported = true
            }
            return key
        }
    }

    private func openFile() throws -> String {
        if let id { return id }
        let created = try store.create(startMillis)
        id = created
        try applyPendingNames(created)
        return created
    }

    private func applyPendingNames(_ id: String) throws {
        if !pendingName.isEmpty { try store.rename(id, pendingName) }
        if !names.isEmpty { try store.writeSpeakerNames(id, names) }
    }

    private func relabel(_ id: String, _ relabels: [Int: Int]) throws {
        var speakers: [Int64: Int] = [:]
        for (turn, speaker) in relabels {
            if let key = keyOfTurn[turn] { speakers[key] = speaker } // none: said in an earlier file
        }
        if speakers.isEmpty { return }
        changed.merge(try store.setSpeakers(id, speakers)) { $1 }
    }

    /// A name given by voice goes or changes when more speech says otherwise.
    private func followRecognised(_ id: String, _ voices: SessionVoices) throws {
        let recognised = voices.recognised()
        var next = names
        for n in Set(names.keys).union(recognised.keys).subtracting(namedByUser) {
            next = try TranscriptStore.with(next, [n], recognised[n] ?? "")
        }
        if next == names { return }
        try store.writeSpeakerNames(id, next)
        names = next
    }

    /// Saves sentences the user typed or pasted before anything was recognized.
    ///
    /// - Returns: their keys
    public func addTyped(_ lines: [String]) throws -> [Int64] {
        try monitor.sync {
            if lines.isEmpty { return [] }
            let now = clock()
            lastSentenceMillis = now
            let file: String
            if active {
                file = try openFile()
            } else {
                file = try id ?? store.create(now)
                if !pendingName.isEmpty { try store.rename(file, pendingName) }
            }
            return try lines.map { try store.append(file, now, $0) }
        }
    }

    /// Speakers by line key, for lines of the running session that changed after they were said.
    public var changedSpeakers: [Int64: Int] { monitor.sync { changed } }

    // --- voices ---

    private func saveVoicesInTime(_ id: String, _ voices: SessionVoices, _ now: Int64,
                                  _ speaker: Int) throws {
        guard speaker > voicesSavedUpTo || now - voicesSavedMillis >= Self.voiceSaveMillis else { return }
        try saveVoices(id, voices)
        voicesSavedUpTo = max(voicesSavedUpTo, speaker)
        voicesSavedMillis = now
    }

    private func saveVoices(_ id: String, _ voices: SessionVoices) throws {
        try voices.save(id, turnOfLine: unsavedVoices)
        unsavedVoices = [:]
    }

    private func finishVoices() {
        voicesSavedUpTo = 0
        guard let id, let voices else { return }
        do {
            try saveVoices(id, voices)
            try voices.finished(id, names: names)
        } catch {
            sink?.onError(error)
        }
    }

    // --- names ---

    /// Names speakers of the running session now, or as soon as its file exists; blank = default.
    ///
    /// - Returns: true when these voices will be recognised in later sessions
    @discardableResult
    public func setSpeakerNames(_ numbers: [Int], _ name: String) throws -> Bool {
        try monitor.sync {
            let before = names
            let after = try TranscriptStore.with(before, numbers, name)
            if let id { try store.setSpeakerNames(id, numbers, name) }
            names = after
            namedByUser.formUnion(numbers)
            guard let id else { return false }
            return learnVoices(id, numbers, before, after)
        }
    }

    /// Renames speakers of any saved session; when it is the running one, captions follow too.
    @discardableResult
    public func setSpeakerNames(in saved: String, _ numbers: [Int], _ name: String) throws -> Bool {
        try monitor.sync {
            if saved == id { return try setSpeakerNames(numbers, name) }
            let before = store.speakerNames(saved)
            try store.setSpeakerNames(saved, numbers, name)
            return learnVoices(saved, numbers, before, store.speakerNames(saved))
        }
    }

    /// The new name is saved already: trouble with the voice must not look like a failed rename.
    private func learnVoices(_ id: String, _ numbers: [Int], _ before: [Int: String],
                             _ after: [Int: String]) -> Bool {
        do {
            return try voices?.named(id, savedLines: savedLines(id), numbers: numbers, before: before,
                                     after: after) ?? false
        } catch {
            sink?.onError(error)
            return false
        }
    }

    /// Names in the running session; still those of the last one until a new session begins.
    public var speakerNames: [Int: String] { monitor.sync { names } }

    /// Names the current session now, or as soon as its file exists.
    public func setName(_ name: String) throws {
        try monitor.sync {
            let clean = TranscriptStore.sanitizeName(name)
            if let id { try store.rename(id, clean) }
            pendingName = clean
        }
    }

    public var currentName: String {
        monitor.sync {
            if let id, let session = store.get(id) { return session.customName ?? "" }
            return pendingName
        }
    }

    // --- one line said by someone else ---

    /// The user said who spoke this line of any saved session.
    public func correctSpeaker(_ saved: String, _ key: Int64, _ speaker: Int) throws {
        try monitor.sync {
            try store.pinSpeaker(saved, key, speaker)
            follow(saved, [key: speaker], speaker, byHand: true)
        }
    }

    /// Gives more lines to the same speaker, except those the user assigned by hand.
    public func moveLines(_ saved: String, _ keys: Set<Int64>, to speaker: Int) throws -> Int {
        try monitor.sync {
            let wanted = Dictionary(uniqueKeysWithValues: keys.map { ($0, speaker) })
            let moved = try store.setSpeakers(saved, wanted)
            follow(saved, moved, speaker, byHand: false)
            return moved.count
        }
    }

    /// The running session goes on from what the user corrected in its file.
    private func follow(_ saved: String, _ lines: [Int64: Int], _ speaker: Int, byHand: Bool) {
        guard saved == id else { return }
        changed.merge(lines) { $1 }
        let turns = keyOfTurn.filter { lines[$0.value] != nil }.keys.sorted()
        voices?.assigned(turns, to: speaker, byHand: byHand)
    }

    /// Lowest number that means nobody in this session; nil when there is none left.
    public func freeSpeaker(_ saved: String) -> Int? {
        monitor.sync {
            var used = Set(store.read(saved).map(\.speaker)).union(store.speakerNames(saved).keys)
            if saved == id, let voices { used.formUnion(voices.numbers()) }
            return (1...Self.maxSpeaker).first { !used.contains($0) }
        }
    }

    /// Lines of `from` that sound like those of `to`; empty without saved voices.
    public func similarLines(_ saved: String, from: Int, to: Int) throws -> Set<Int64> {
        try monitor.sync {
            guard let voices, from > 0 else { return [] }
            if saved == id { try saveVoices(saved, voices) }
            let lines = store.read(saved)
            let names = store.speakerNames(saved)
            let speakers = Set(lines.map(\.speaker))
            let source = SpeakerLabels.sameName(from, speakers, names)
            if source.contains(to) { return [] }
            return try voices.similar(saved, lines: lines, from: source,
                                      to: SpeakerLabels.sameName(to, speakers, names))
        }
    }

    /// Call when all lines of a correction are moved.
    ///
    /// - Returns: true when the voice of `to` will be recognised in later sessions
    @discardableResult
    public func learnCorrected(_ saved: String, from: Int, to: Int) -> Bool {
        monitor.sync {
            do {
                return try voices?.corrected(saved, savedLines: savedLines(saved), from: from, to: to,
                                             names: store.speakerNames(saved)) ?? false
            } catch {
                sink?.onError(error) // the lines are corrected already
                return false
            }
        }
    }

    /// Speaker per line key; nil for the running session, which knows its voices itself.
    private func savedLines(_ saved: String) -> [Int64: Int]? {
        if saved == id { return nil }
        return Dictionary(uniqueKeysWithValues: store.read(saved).map { ($0.millis, $0.speaker) })
    }

    // --- taking a correction back ---

    /// What a correction changes.
    public struct SpeakerState {
        fileprivate let id: String
        fileprivate let lines: [TranscriptStore.Line]
        fileprivate let names: [Int: String]
    }

    public func speakerState(_ saved: String) -> SpeakerState {
        monitor.sync {
            SpeakerState(id: saved, lines: store.read(saved), names: store.speakerNames(saved))
        }
    }

    /// Undoes a correction that moved lines from one speaker to another.
    public func restore(_ state: SpeakerState, from: Int, to: Int) throws {
        try monitor.sync {
            let back = try store.restoreSpeakers(state.id, state.lines)
            for (speaker, lines) in Dictionary(grouping: back.keys, by: { back[$0] ?? 0 }) {
                let part = Dictionary(uniqueKeysWithValues: lines.map { ($0, speaker) })
                if speaker > 0 { follow(state.id, part, speaker, byHand: true) }
            }
            // While the names are still there: a person left without lines is forgotten
            learnCorrected(state.id, from: to, to: from)
            let added = store.speakerNames(state.id).keys.filter { state.names[$0] == nil }
            if !added.isEmpty { try setSpeakerNames(in: state.id, added.sorted(), "") }
        }
    }
}
