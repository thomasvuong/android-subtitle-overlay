import Foundation

/// Who speaks in the running session. With every finished sentence all recent speech is sorted by
/// voice again, so a person found late also gets the sentences said before. People keep their
/// number (1, 2, ...; 0 = unknown) from one sorting to the next.
public final class VoiceSession: @unchecked Sendable {

    /// A turn of no speaker analysis.
    public static let noTurn = 0

    /// About five minutes of speech; what is older keeps its number.
    static let maxPieces = 600
    /// Cosine from which a group of pieces is a person heard earlier.
    private static let tReturned: Float = 0.45
    /// Cosine from which a voice is that of a remembered person.
    private static let tKnown: Float = 0.45
    /// Less speech than this is too little to recognise a remembered person.
    static let minKnownSec: Float = 3
    /// Overlapping pieces count only with what they add.
    private static let maxPieceSec: Float = 0.5

    /// A short stretch of speech and its voice.
    public struct Piece {
        let voice: [Float]
        let sec: Float
        let centreSec: Float

        /// Nil for an unusable voice.
        ///
        /// - Parameter voice: embedding already passed through `VoiceMean.centre`
        public init?(voice: [Float], startSec: Float, lengthSec: Float) {
            guard let unit = VoiceMean.normalise(voice) else { return nil }
            self.voice = unit
            sec = min(VoiceSession.maxPieceSec, lengthSec)
            centreSec = startSec + lengthSec / 2
        }
    }

    /// Consecutive pieces of one sentence said by one person.
    public struct Turn {
        public let id: Int
        public let speaker: Int
        public let seconds: Float
        /// Where it begins in the audio of the sentence.
        public let startSec: Float
        /// Its pieces.
        public let pieces: Range<Int>
    }

    public struct Result {
        /// The turns of the new sentence, at least one.
        public let turns: [Turn]
        /// Earlier turns that turned out to be someone else's: turn id to speaker.
        public let relabels: [Int: Int]
    }

    final class TurnState {
        let id: Int
        var speaker: Int
        /// The user said whose turn it is.
        var pinned = false
        /// Too short to have a voice: belongs to whoever this turn belongs to.
        var follows: TurnState?
        var voice = VoiceSum()
        /// Pieces no longer sorted, by their final speaker.
        var old: [Int: VoiceSum] = [:]

        init(id: Int, speaker: Int) {
            self.id = id
            self.speaker = speaker
        }
    }

    final class Heard {
        let piece: Piece
        let sentence: Int
        var turn: TurnState?
        var speaker = 0
        /// Held by a number when the user named it.
        var named = false

        init(_ piece: Piece, sentence: Int) {
            self.piece = piece
            self.sentence = sentence
        }

        var isPinned: Bool { named || turn?.pinned == true }
    }

    private let monitor = Monitor()
    private var recent: [Heard] = []
    /// In the order they were said, so with ascending ids.
    private var turns: [TurnState] = []
    private var turnById: [Int: TurnState] = [:]
    private var names: SpeakerNames
    /// Numbers the user gave to a person.
    private var reserved: Set<Int> = []
    private var lastTurn: TurnState?
    private var sentences = 0
    private var lastTurnId = 0

    /// - Parameter known: people to recognise
    public init(known: [KnownVoice] = []) {
        names = SpeakerNames(known: known)
    }

    // --- sentences ---

    /// Call once per finished sentence, with its pieces in order (empty when too short).
    public func add(_ pieces: [Piece]) -> Result {
        monitor.sync {
            let before = turns.map { ($0, $0.speaker) }
            let added: [Turn]
            if pieces.isEmpty {
                added = [addSilentTurn()]
            } else {
                let heard = remember(pieces)
                renumber()
                added = addTurns(heard)
                refreshTurns()
                names.recognise(voicesByNumber(), minSeconds: Self.minKnownSec, threshold: Self.tKnown)
            }
            var changed: [Int: Int] = [:]
            for (turn, speaker) in before where turn.speaker != speaker { changed[turn.id] = turn.speaker }
            return Result(turns: added, relabels: changed)
        }
    }

    private func addSilentTurn() -> Turn {
        let previous = lastTurn
        let t = newTurn(last)
        if let previous { t.follows = previous.follows ?? previous }
        return Turn(id: t.id, speaker: t.speaker, seconds: 0, startSec: 0, pieces: 0..<0)
    }

    private func newTurn(_ speaker: Int) -> TurnState {
        lastTurnId += 1
        let t = TurnState(id: lastTurnId, speaker: speaker)
        turns.append(t)
        turnById[t.id] = t
        lastTurn = t
        return t
    }

    private func remember(_ pieces: [Piece]) -> [Heard] {
        sentences += 1
        let out = pieces.map { Heard($0, sentence: sentences) }
        recent += out
        let tooMany = max(0, recent.count - Self.maxPieces)
        for gone in recent.prefix(tooMany) {
            gone.turn?.old[gone.speaker, default: VoiceSum()].add(gone.piece.voice, gone.piece.sec)
        }
        recent.removeFirst(tooMany)
        return out
    }

    private func addTurns(_ heard: [Heard]) -> [Turn] {
        var out: [Turn] = []
        var from = 0
        for i in 1...heard.count {
            if i < heard.count && heard[i].speaker == heard[from].speaker { continue }
            let t = newTurn(heard[from].speaker)
            for h in heard[from..<i] {
                h.turn = t
                t.voice.add(h.piece.voice, h.piece.sec)
            }
            let start = from == 0 ? 0
                : (heard[from - 1].piece.centreSec + heard[from].piece.centreSec) / 2
            out.append(Turn(id: t.id, speaker: t.speaker, seconds: t.voice.seconds, startSec: start,
                            pieces: from..<i))
            from = i
        }
        return out
    }

    /// A turn belongs to whoever has most of its seconds.
    private func refreshTurns() {
        var seconds: [Int: [Int: Float]] = [:]
        for t in turns where !t.old.isEmpty { seconds[t.id] = t.old.mapValues(\.seconds) }
        for h in recent {
            guard let turn = h.turn else { continue }
            seconds[turn.id, default: [:]][h.speaker, default: 0] += h.piece.sec
        }
        for t in turns where !t.pinned {
            let bySpeaker = seconds[t.id] ?? [:]
            var most = bySpeaker[t.speaker] ?? 0
            for (speaker, sec) in bySpeaker.sorted(by: { $0.key < $1.key }) where sec > most {
                most = sec
                t.speaker = speaker
            }
            if let follows = t.follows { t.speaker = follows.speaker } // always an earlier turn
        }
    }

    /// These turns of the last sentence are one after all: the text could not be split there.
    public func join(_ ids: [Int], speaker: Int) {
        monitor.sync {
            guard let id = ids.first, let first = turnById[id] else { return }
            first.speaker = speaker
            for id in ids.dropFirst() {
                guard let gone = turnById.removeValue(forKey: id) else { continue }
                turns.removeAll { $0 === gone }
                first.voice.add(gone.voice)
                for h in recent where h.turn === gone { h.turn = first }
                if lastTurn === gone { lastTurn = first }
            }
        }
    }

    // --- numbers ---

    /// Sorts the recent pieces by voice and gives every group its number.
    private func renumber() {
        let labels = VoiceClusters.label(recent.map(\.piece.voice), recent.map(\.piece.sec),
                                         recent.map(\.sentence))
        var groups = [[Heard]](repeating: [], count: (labels.max() ?? -1) + 1)
        for (h, label) in zip(recent, labels) { groups[label].append(h) }
        let people = voicesByNumber()
        let numbers = numbersFor(groups, people)
        let leaving = leaving(numbers)
        for (group, number) in zip(groups, numbers) { apply(group, number, people, leaving) }
    }

    /// People whose last pieces are about to leave the recent ones. Those few no longer make a
    /// person, but that says nothing against the number they got when there were more.
    private func leaving(_ numbers: [Int]) -> Set<Int> {
        var out: Set<Int> = []
        for t in turns { out.formUnion(t.old.keys) }
        return out.subtracting(numbers)
    }

    private func numbersFor(_ groups: [[Heard]], _ people: [Int: VoiceSum]) -> [Int] {
        var out = [Int](repeating: 0, count: groups.count)
        var taken: Set<Int> = []
        for share in Self.shares(groups) where out[share.group] == 0 && !taken.contains(share.number) {
            out[share.group] = share.number
            taken.insert(share.number)
        }
        for g in out.indices where out[g] == 0 {
            var sum = VoiceSum()
            for h in groups[g] { sum.add(h.piece.voice, h.piece.sec) }
            var number = Self.nearest(sum.unit, people, except: taken, atLeast: Self.tReturned)
            if number == 0 { number = freeNumber(heard: people, taken) }
            // More people than numbers: the most similar one, even if it is taken
            if number == 0 { number = Self.nearest(sum.unit, people, except: [], atLeast: -2) }
            out[g] = max(1, number)
            taken.insert(out[g])
        }
        return out
    }

    private struct Share {
        let pieces: Int
        let number: Int
        let group: Int
    }

    /// How many pieces each group has of each number, biggest first, then lowest number.
    private static func shares(_ groups: [[Heard]]) -> [Share] {
        var out: [Share] = []
        for (g, group) in groups.enumerated() {
            var count: [Int: Int] = [:]
            for h in group where h.speaker > 0 { count[h.speaker, default: 0] += 1 }
            out += count.map { Share(pieces: $0.value, number: $0.key, group: g) }
        }
        return out.sorted { (-$0.pieces, $0.number, $0.group) < (-$1.pieces, $1.number, $1.group) }
    }

    private static func nearest(_ voice: [Float]?, _ people: [Int: VoiceSum], except: Set<Int>,
                                atLeast: Float) -> Int {
        guard let voice else { return 0 }
        var best = 0
        var score = atLeast
        for (number, sum) in people.sorted(by: { $0.key < $1.key }) {
            guard let other = sum.unit, !except.contains(number) else { continue }
            let s = VoiceClusters.dot(voice, other)
            if s > score || (best == 0 && s == score) {
                score = s
                best = number
            }
        }
        return best
    }

    /// The lowest number that means nobody now; 0 when all are in use.
    private func freeNumber(heard: [Int: VoiceSum], _ taken: Set<Int>) -> Int {
        for n in 1...VoiceClusters.maxPeople
        where heard[n] == nil && !taken.contains(n) && names.given[n] == nil && !reserved.contains(n) {
            names.isSomebodyNew(n)
            return n
        }
        return 0
    }

    private func apply(_ group: [Heard], _ number: Int, _ people: [Int: VoiceSum],
                       _ leaving: Set<Int>) {
        let open = group.filter { !$0.isPinned && !leaving.contains($0.speaker) }
        let rivals = rivals(group, number, people)
        if rivals.count < 2 {
            for h in open { h.speaker = number }
            return
        }
        let path = VoiceClusters.path(
            VoiceClusters.scores(open.map(\.piece.voice), rivals.map(\.voice)), open.map(\.sentence))
        for (h, r) in zip(open, path) { h.speaker = rivals[r].number }
    }

    /// The people the user told apart although the sorting takes them for one. The group's own
    /// number is one of them, or a correction by hand would be undone with the next sentence.
    private func rivals(_ group: [Heard], _ number: Int, _ people: [Int: VoiceSum])
        -> [(number: Int, voice: [Float])] {
        var candidates = Set(group.filter(\.isPinned).map(\.speaker))
        if candidates.isEmpty { return [] }
        candidates.insert(number)
        for h in group where !names.apart[h.speaker, default: []].isDisjoint(with: candidates) {
            candidates.insert(h.speaker)
        }
        var out: [(number: Int, voice: [Float])] = []
        var seen: Set<String> = []
        for n in candidates.sorted() {
            guard let voice = people[n]?.unit else { continue }
            if seen.insert(names.given[n] ?? "#\(n)").inserted { out.append((n, voice)) }
        }
        return out
    }

    private func voicesByNumber() -> [Int: VoiceSum] {
        var out: [Int: VoiceSum] = [:]
        for t in turns {
            for (number, sum) in t.old { out[number, default: VoiceSum()].add(sum) }
        }
        for h in recent where h.speaker > 0 {
            out[h.speaker, default: VoiceSum()].add(h.piece.voice, h.piece.sec)
        }
        return out
    }

    // --- remembered people and the user's corrections ---

    /// Names by number: those the user gave and those of known people recognised by voice.
    public func recognised() -> [Int: String] {
        monitor.sync { names.all }
    }

    /// The user named these numbers; a blank name means they are not who they were taken for.
    public func setName(_ numbers: [Int], _ name: String?) {
        monitor.sync {
            let speakers = Set(numbers).intersection(self.numbers())
            let clean = JavaText.trim(name ?? "")
            for h in recent where speakers.contains(h.speaker) { h.named = !clean.isEmpty }
            if clean.isEmpty {
                names.forget(speakers)
            } else {
                names.learn(speakers, clean, voice: speechOf(Array(speakers)).sum)
            }
        }
    }

    /// The user said whose turns these are.
    ///
    /// - Parameter pinned: never change them again; false for turns moved along by their sound
    public func assign(_ turnIds: [Int], to speaker: Int, pinned: Bool) {
        monitor.sync {
            reserved.insert(speaker)
            for id in turnIds {
                guard let t = turnById[id], !t.pinned || pinned else { continue }
                // Short turns after it stay with whom the user sees them
                for other in turns where other.follows === t { other.follows = nil }
                t.follows = nil
                if pinned && t.speaker > 0 && t.speaker != speaker { names.tellApart(t.speaker, speaker) }
                t.speaker = speaker
                t.pinned = t.pinned || pinned
                var old = VoiceSum()
                for (_, sum) in t.old.sorted(by: { $0.key < $1.key }) { old.add(sum) }
                t.old = old.seconds > 0 ? [speaker: old] : [:]
                for h in recent where h.turn === t { h.speaker = speaker }
            }
        }
    }

    // --- queries ---

    /// Joint voice of several numbers (the same person), or nil when none of them was heard.
    func voiceOf(_ numbers: [Int]) -> [Float]? {
        speechOf(numbers).sum
    }

    /// The same with its seconds; empty when none of them was heard.
    func speechOf(_ numbers: [Int]) -> VoiceSum {
        monitor.sync {
            var out = VoiceSum()
            let all = voicesByNumber()
            for n in Set(numbers).sorted() { out.add(all[n]) }
            return out
        }
    }

    /// The voice of one turn; nil when it has none.
    func voiceOfTurn(_ id: Int) -> VoiceSum? {
        monitor.sync {
            guard let voice = turnById[id]?.voice, voice.sum != nil else { return nil }
            return voice
        }
    }

    /// All numbers that mean somebody.
    public func numbers() -> Set<Int> {
        monitor.sync { Set(voicesByNumber().keys).union(names.given.keys).union(reserved) }
    }

    public var last: Int {
        monitor.sync { lastTurn?.speaker ?? 0 }
    }
}
