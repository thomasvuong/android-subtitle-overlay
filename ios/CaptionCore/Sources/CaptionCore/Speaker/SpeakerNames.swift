/// The names of a running session's numbers: what the user said, and which remembered people the
/// voices sound like.
struct SpeakerNames {

    /// Names given by the user.
    private(set) var given: [Int: String] = [:]
    /// Names of known people with a similar voice; found anew with every sentence.
    private var guessed: [Int: String] = [:]
    /// Numbers the user said are not who they were taken for.
    private var rejected: Set<Int> = []
    /// Numbers the user told apart by giving a turn of one to the other.
    private(set) var apart: [Int: Set<Int>] = [:]
    private var known: [KnownVoice]

    init(known: [KnownVoice]) {
        self.known = known
    }

    var all: [Int: String] { guessed.merging(given) { $1 } }

    private struct Match {
        let number: Int
        let name: String
        let score: Float

        func isBetter(than other: Match) -> Bool {
            if score != other.score { return score > other.score }
            if number != other.number { return number < other.number }
            return JavaText.precedes(name, other.name)
        }
    }

    /// Compares all voices with the known people anew: what a voice was taken for after its first
    /// words may be wrong. The best match is settled first, so that of two numbers the user told
    /// apart the more similar one gets the name.
    mutating func recognise(_ voices: [Int: VoiceSum], minSeconds: Float, threshold: Float) {
        guessed = [:]
        for m in matches(voices, minSeconds, threshold)
        where guessed[m.number] == nil && !namesApart(from: m.number).contains(m.name) {
            guessed[m.number] = m.name
        }
    }

    /// Best first.
    private func matches(_ voices: [Int: VoiceSum], _ minSeconds: Float, _ threshold: Float) -> [Match] {
        var out: [Match] = []
        for (n, sum) in voices {
            guard given[n] == nil, !rejected.contains(n), sum.seconds >= minSeconds,
                  let voice = sum.unit else { continue }
            for k in known where k.voice.count == voice.count {
                let score = VoiceClusters.dot(k.voice, voice)
                if score >= threshold { out.append(Match(number: n, name: k.name, score: score)) }
            }
        }
        return out.sorted { $0.isBetter(than: $1) }
    }

    /// People this number is not, as the user gave a line of one to the other.
    private func namesApart(from number: Int) -> Set<String> {
        Set(apart[number, default: []].compactMap { given[$0] ?? guessed[$0] })
    }

    mutating func tellApart(_ a: Int, _ b: Int) {
        apart[a, default: []].insert(b)
        apart[b, default: []].insert(a)
    }

    /// What was said against this number was about somebody else.
    mutating func isSomebodyNew(_ number: Int) {
        rejected.remove(number)
    }

    /// These numbers are not who they were taken for.
    mutating func forget(_ speakers: Set<Int>) {
        var others = all
        var wrong = Set(speakers.compactMap { others.removeValue(forKey: $0) })
        wrong.subtract(others.values) // somebody else still is that person
        known.removeAll { wrong.contains($0.name) }
        for n in speakers {
            given[n] = nil
            guessed[n] = nil
        }
        rejected.formUnion(speakers)
    }

    mutating func learn(_ speakers: Set<Int>, _ name: String, voice sum: [Float]?) {
        for n in speakers {
            given[n] = name
            guessed[n] = nil
        }
        rejected.subtract(speakers)
        guard var voice = VoiceMean.normalise(sum) else { return }
        let place = known.lastIndex { $0.name == name }
        if let place, known[place].voice.count == voice.count {
            var both = VoiceSum(sum: known[place].voice, seconds: 1)
            both.add(voice, 1)
            voice = both.unit ?? voice
        }
        if let place { known.remove(at: place) }
        if let person = KnownVoice(name, voice) { known.append(person) }
    }
}
