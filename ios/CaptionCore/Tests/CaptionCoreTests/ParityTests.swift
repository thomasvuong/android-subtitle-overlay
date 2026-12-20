import Foundation
import Testing
@testable import CaptionCore

/// The same answers as the Android classes. `sessions.txt` in the Golden folder is made by
/// ios/scripts/make-golden.sh. More files are compared when CAPTION_GOLDEN names their folder:
/// sessions.txt, clusters.txt with cases.bin, regroup_golden.txt and talks/*.txt.
@Suite struct ParityTests {

    static let more = ProcessInfo.processInfo.environment["CAPTION_GOLDEN"].map(URL.init(fileURLWithPath:))

    private static func file(_ name: String) -> URL? {
        guard let url = more?.appendingPathComponent(name),
              FileManager.default.fileExists(atPath: url.path) else { return nil }
        return url
    }

    // --- whole conversations ---

    @Test func sessionsAnswerLikeAndroid() throws {
        let kept = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
            .appendingPathComponent("Golden/sessions.txt")
        for url in [kept, Self.file("sessions.txt")].compactMap({ $0 }) {
            let wanted = try String(contentsOf: url, encoding: .utf8).split(separator: "\n").map(String.init)
            var talks = 0, steps = 0, wrong = 0
            var at = 0
            while at < wanted.count {
                let head = wanted[at].split(separator: " ")
                let seed = try #require(Int64(head[1])), count = try #require(Int(head[2]))
                let lines = InventedTalk(seed: seed).run(steps: count)
                let same = at + lines.count <= wanted.count && lines.elementsEqual(wanted[at..<(at + lines.count)])
                if !same {
                    wrong += 1
                    let first = zip(lines, wanted[at...]).first { $0 != $1 }
                    Issue.record("talk \(seed): \(first?.0 ?? "") instead of \(first?.1 ?? "")")
                }
                talks += 1
                steps += count
                at += 1
                while at < wanted.count && !wanted[at].hasPrefix("talk") { at += 1 }
            }
            print("Parity sessions: \(talks) talks, \(steps) steps, \(wrong) different")
            #expect(talks > 20)
        }
    }

    // --- checks on this computer only ---

    @Test(.enabled(if: file("cases.bin") != nil)) func clustersAnswerLikeAndroid() throws {
        let data = try Data(contentsOf: #require(Self.file("cases.bin")), options: .alwaysMapped)
        let wanted = try String(contentsOf: #require(Self.file("clusters.txt")), encoding: .utf8)
            .split(separator: "\n")
        func word(_ at: Int) -> UInt32 {
            data.withUnsafeBytes { UInt32(littleEndian: $0.loadUnaligned(fromByteOffset: at, as: UInt32.self)) }
        }
        var at = 0, wrong = 0, cases = 0
        while at < data.count {
            let n = Int(word(at))
            at += 4
            var voices: [[Float]] = [], seconds: [Float] = [], sentences: [Int] = []
            for _ in 0..<n {
                sentences.append(Int(word(at)))
                seconds.append(Float(bitPattern: word(at + 4)))
                voices.append((0..<192).map { Float(bitPattern: word(at + 12 + 4 * $0)) })
                at += 4 * 195
            }
            let labels = VoiceClusters.label(voices, seconds, sentences)
            if "[" + labels.map(String.init).joined(separator: ", ") + "]" != wanted[cases] { wrong += 1 }
            cases += 1
        }
        print("Parity clusters: \(cases) cases, \(wrong) different")
        #expect(cases == wanted.count)
        #expect(wrong == 0)
    }

    @Test(.enabled(if: file("regroup_golden.txt") != nil)) func regroupAnswersLikeTheReference() throws {
        let lines = try String(contentsOf: #require(Self.file("regroup_golden.txt")), encoding: .utf8)
            .split(separator: "\n")
        var at = 0, cases = 0, wrong = 0
        while at < lines.count {
            let head = lines[at].split(separator: " ")
            let n = try #require(Int(head[1])), seed = try #require(Int64(head[2]))
            var voices: [Int64: VoiceSum] = [:], moved: Set<Int64> = []
            for i in 0..<n {
                let numbers = lines[at + 1 + i].split(separator: " ").compactMap { Float($0) }
                if numbers[0] == 1 { moved.insert(Int64(i)) }
                voices[Int64(i)] = VoiceSum(sum: Array(numbers.dropFirst(2)), seconds: numbers[1])
            }
            let rest = Set((0..<Int64(n)).filter { $0 != seed })
            if VoiceRegroup.similar(voices, target: [seed], rest: rest, pinned: []) != moved { wrong += 1 }
            cases += 1
            at += n + 1
        }
        print("Parity regroup: \(cases) cases, \(wrong) different")
        #expect(wrong == 0)
    }

    /// The reference program works in double precision, so a few doubtful pieces may differ.
    @Test(.enabled(if: file("talks") != nil)) func talksAreSortedLikeTheReference() throws {
        let folder = try #require(Self.file("talks"))
        var pieces = 0, wrong = 0, talks = 0
        for name in try FileManager.default.contentsOfDirectory(atPath: folder.path) {
            var voices: [[Float]] = [], seconds: [Float] = [], sentences: [Int] = [], wanted: [Int] = []
            for line in try String(contentsOf: folder.appendingPathComponent(name), encoding: .utf8)
                .split(separator: "\n") {
                let numbers = line.split(separator: " ").compactMap { Float($0) }
                wanted.append(Int(numbers[0]))
                sentences.append(Int(numbers[1]))
                seconds.append(numbers[2])
                voices.append(Array(numbers.dropFirst(3)))
            }
            let labels = VoiceClusters.label(voices, seconds, sentences)
            let different = zip(labels, wanted).filter { $0 != $1 }.count
            #expect(different <= wanted.count / 200, "\(name)")
            pieces += wanted.count
            wrong += different
            talks += 1
        }
        print("Parity talks: \(talks) talks, \(pieces) pieces, \(wrong) different")
    }
}

/// The conversation that GoldenTraces.java invents from the same seed.
private struct InventedTalk {
    private static let dim = 24
    private static let names = ["An", "Bình", "Cúc", ""]
    private let seed: Int64
    private var state: Int64

    init(seed: Int64) {
        self.seed = seed
        state = seed
    }

    private mutating func next() -> Double {
        state = state &* 6364136223846793005 &+ 1442695040888963407
        return Double(UInt64(bitPattern: state) >> 33) / Double(1 << 31)
    }

    private mutating func below(_ n: Int) -> Int { Int(next() * Double(n)) }

    private mutating func near(_ voice: [Float]?, _ noise: Float) -> [Float] {
        var out: [Float] = []
        for i in 0..<Self.dim { out.append((voice?[i] ?? 0) + noise * Float(next() - 0.5)) }
        return out
    }

    func run(steps: Int) -> [String] {
        var copy = self
        return copy.talk(steps)
    }

    private mutating func talk(_ steps: Int) -> [String] {
        var out = ["talk \(seed) \(steps)"]
        var people: [[Float]] = []
        for _ in 0..<(2 + below(4)) { people.append(near(nil, 1)) }
        var known: [KnownVoice] = []
        for i in (0..<below(3)).reversed() {
            let person = people[below(people.count)]
            known.append(KnownVoice("Quen \(i + 1)", near(person, 0.5))!)
        }
        let session = VoiceSession(known: known)
        var lastTurn = 0
        for _ in 0..<steps {
            let what = next()
            if what < 0.8 || lastTurn == 0 {
                let r = session.add(sentence(people))
                out.append("say \(Self.turns(r)) \(shown(r.relabels))")
                lastTurn = r.turns.last!.id
                if r.turns.count > 1 && next() < 0.3 {
                    session.join(r.turns.map(\.id), speaker: r.turns[0].speaker)
                    out.append("join")
                }
            } else if what < 0.9 {
                let turn = 1 + below(lastTurn), speaker = 1 + below(4)
                session.assign([turn], to: speaker, pinned: next() < 0.5)
                out.append("assign")
            } else {
                let number = 1 + below(4)
                session.setName([number], Self.names[below(Self.names.count)])
                out.append("name")
            }
            out.append("\(session.last) \(session.numbers().sorted()) \(shown(session.recognised())) \(Self.bits(session))")
        }
        return out
    }

    private mutating func sentence(_ people: [[Float]]) -> [VoiceSession.Piece] {
        let n = below(13)
        let first = people[below(people.count)], second = people[below(people.count)]
        let change = next() < 0.3 ? below(13) : 13
        let noise = 0.4 + Float(next())
        var out: [VoiceSession.Piece] = []
        for i in 0..<n {
            let voice = near(i < change ? first : second, noise)
            let length: Float = i == n - 1 && next() < 0.2 ? 0.4 : 1.5
            out.append(VoiceSession.Piece(voice: voice, startSec: Float(i) * 0.5, lengthSec: length)!)
        }
        return out
    }

    private static func turns(_ r: VoiceSession.Result) -> String {
        "[" + r.turns.map {
            "\($0.id):\($0.speaker):\($0.pieces.lowerBound)-\($0.pieces.upperBound):"
                + String($0.seconds.bitPattern, radix: 16) + ":" + String($0.startSec.bitPattern, radix: 16)
        }.joined(separator: ", ") + "]"
    }

    /// All voices of the session to the last bit.
    private static func bits(_ session: VoiceSession) -> String {
        var hash: UInt32 = 17
        for n in session.numbers().sorted() {
            for x in session.voiceOf([n]) ?? [] { hash = hash &* 31 &+ x.bitPattern }
        }
        return String(hash, radix: 16)
    }
}
