import Foundation

/// Voices of named people, kept in one text file. Each person has one sample per session, so a name
/// that turns out wrong can be taken back without losing what was learned elsewhere.
public final class VoiceBook: @unchecked Sendable {

    /// Newest sessions kept per person.
    private static let maxSamples = 5
    private static let maxPeople = 30
    /// One very long conversation must not outweigh the others.
    private static let maxSampleWeight: Float = 30
    /// v2: the average voice taken off changed, so older voices cannot be compared any more.
    private static let headerPrefix = "voices-v2"

    private struct Sample {
        let session: String
        let sum: [Float]
    }

    private struct Person {
        let name: String
        var samples: [Sample]

        mutating func put(_ sample: Sample, adding: Bool = false) {
            guard let i = samples.firstIndex(where: { $0.session == sample.session }) else {
                samples.append(sample)
                return
            }
            var sum = sample.sum
            if adding { VoiceClusters.add(samples[i].sum, to: &sum) }
            samples[i] = Sample(session: sample.session, sum: sum)
        }

        mutating func keepNewest() {
            samples.removeFirst(max(0, samples.count - VoiceBook.maxSamples))
        }
    }

    private let monitor = Monitor()
    private let file: URL
    private let dim: Int
    /// Nil until it was read without trouble.
    private var loaded: [Person]?

    init(file: URL, dim: Int) {
        self.file = file
        self.dim = dim
    }

    // --- queries ---

    public func names() -> [String] {
        monitor.sync { peopleOrNone().map(\.name) }
    }

    func has(_ name: String, session: String) -> Bool {
        monitor.sync {
            peopleOrNone().first { $0.name == Self.clean(name) }?
                .samples.contains { $0.session == Self.clean(session) } ?? false
        }
    }

    func known() -> [KnownVoice] {
        monitor.sync {
            peopleOrNone().compactMap { person in
                var all = [Float](repeating: 0, count: dim)
                for sample in person.samples {
                    guard let unit = VoiceMean.normalise(sample.sum) else { continue }
                    let weight = min(Self.length(sample.sum), Self.maxSampleWeight)
                    for i in 0..<dim { all[i] += unit[i] * weight }
                }
                return KnownVoice(person.name, all)
            }
        }
    }

    /// Per name, everything heard of this person (not unit length).
    func sums() throws -> [String: [Float]] {
        try monitor.sync {
            var out: [String: [Float]] = [:]
            for person in try people() {
                var all = [Float](repeating: 0, count: dim)
                for sample in person.samples { VoiceClusters.add(sample.sum, to: &all) }
                out[person.name] = all
            }
            return out
        }
    }

    // --- changes ---

    /// Keeps this voice for `name`; replaces what the same session gave before.
    func remember(_ name: String, session: String, _ sum: [Float]) throws {
        try rememberAll([name: sum], session: session)
    }

    /// Same for several people in one write; unusable entries are skipped.
    func rememberAll(_ voices: [String: [Float]], session: String) throws {
        try monitor.sync {
            var next = try people()
            var changed = false
            for (key, sum) in voices.sorted(by: { JavaText.precedes($0.key, $1.key) }) {
                let name = Self.clean(key)
                if name.isEmpty || sum.count != dim || VoiceMean.normalise(sum) == nil { continue }
                Self.add(Sample(session: Self.clean(session), sum: sum), of: name, to: &next)
                changed = true
            }
            if changed { try persist(next) }
        }
    }

    func forget(_ name: String, session: String) throws {
        try monitor.sync {
            var next = try people()
            guard let i = next.firstIndex(where: { $0.name == Self.clean(name) }),
                  let s = next[i].samples.firstIndex(where: { $0.session == Self.clean(session) })
            else { return }
            next[i].samples.remove(at: s)
            if next[i].samples.isEmpty { next.remove(at: i) }
            try persist(next)
        }
    }

    /// Takes the person's name everywhere; an existing person of that name is merged in.
    public func rename(_ from: String, to: String) throws {
        try monitor.sync {
            let old = Self.clean(from), new = Self.clean(to)
            var next = try people()
            guard !new.isEmpty, old != new,
                  let i = next.firstIndex(where: { $0.name == old }) else { return }
            let person = next.remove(at: i)
            guard let t = next.firstIndex(where: { $0.name == new }) else {
                next.insert(Person(name: new, samples: person.samples), at: i)
                return try persist(next)
            }
            for sample in person.samples { next[t].put(sample, adding: true) }
            next[t].keepNewest()
            try persist(next)
        }
    }

    public func delete(_ name: String) throws {
        try monitor.sync {
            var next = try people()
            guard let i = next.firstIndex(where: { $0.name == Self.clean(name) }) else { return }
            next.remove(at: i)
            try persist(next)
        }
    }

    public func clear() throws {
        try monitor.sync {
            _ = try people()
            try persist([])
        }
    }

    // --- file ---

    /// Captions go on with numbers when the file cannot be read; writing reports the problem.
    private func peopleOrNone() -> [Person] {
        (try? people()) ?? []
    }

    private func people() throws -> [Person] {
        if let loaded { return loaded }
        let read = try load()
        loaded = read
        return read
    }

    private func load() throws -> [Person] {
        guard FileManager.default.fileExists(atPath: file.path) else { return [] }
        let lines = JavaText.lines(try FileWriting.strictText(file))
        // Voices of another speaker model cannot be compared with those of this one
        guard lines.first == "\(Self.headerPrefix)\t\(dim)" else { return [] }
        var out: [Person] = []
        for line in lines.dropFirst() {
            // One damaged line must not cost the other voices
            let parts = JavaText.split(line, at: "\t", max: 3)
            guard parts.count == 3, let sum = VoiceCodec.decode(parts[2], dim: dim) else { continue }
            Self.add(Sample(session: parts[1], sum: sum), of: parts[0], to: &out)
        }
        return out
    }

    private func persist(_ state: [Person]) throws {
        if state.isEmpty {
            try FileWriting.deleteIfExists(file)
            loaded = []
            return
        }
        var text = "\(Self.headerPrefix)\t\(dim)\n"
        for person in state {
            for sample in person.samples {
                text += "\(person.name)\t\(sample.session)\t\(VoiceCodec.encode(sample.sum))\n"
            }
        }
        try FileWriting.ensureDirectory(file.deletingLastPathComponent())
        try FileWriting.replace(file, with: text)
        loaded = state
    }

    private static func add(_ sample: Sample, of name: String, to people: inout [Person]) {
        if let i = people.firstIndex(where: { $0.name == name }) {
            people[i].put(sample)
            people[i].keepNewest()
        } else {
            if people.count >= maxPeople { people.removeFirst() }
            people.append(Person(name: name, samples: [sample]))
        }
    }

    private static func clean(_ s: String) -> String {
        JavaText.trim(JavaText.oneLine(s))
    }

    private static func length(_ v: [Float]) -> Float {
        var sq = 0.0
        for x in v { sq += Double(x) * Double(x) }
        return Float(sq.squareRoot())
    }
}
