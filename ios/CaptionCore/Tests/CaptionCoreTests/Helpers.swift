import Foundation
@testable import CaptionCore

/// A folder of its own for one test.
final class TempFolder {
    let url: URL

    init() {
        url = FileManager.default.temporaryDirectory.appendingPathComponent("captions-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
    }

    deinit {
        try? FileManager.default.removeItem(at: url)
    }

    func file(_ path: String) -> URL { url.appendingPathComponent(path) }

    func text(_ path: String) throws -> String { try String(contentsOf: file(path), encoding: .utf8) }

    func write(_ path: String, _ text: String) throws {
        try Data(text.utf8).write(to: file(path))
    }

    func exists(_ path: String) -> Bool { FileManager.default.fileExists(atPath: file(path).path) }

    var contents: [String] { (try? FileManager.default.contentsOfDirectory(atPath: url.path)) ?? [] }
}

/// Made-up voices whose cosines are easy to read.
enum Voices {

    /// Cosine 0 with every other axis.
    static func axis(_ i: Int) -> [Float] {
        (0..<12).map { $0 == i ? 1 : 0 }
    }

    static func at(_ degrees: Double) -> [Float] {
        let r = degrees * .pi / 180
        return [Float(cos(r)), Float(sin(r))]
    }

    /// `n` pieces of 1.5 s every 0.5 s; each counts as 0.5 s.
    static func pieces(_ voice: [Float], _ n: Int) -> [VoiceSession.Piece] {
        pieces([[Float]](repeating: voice, count: n))
    }

    static func pieces(_ voices: [[Float]]) -> [VoiceSession.Piece] {
        voices.enumerated().map {
            VoiceSession.Piece(voice: $1, startSec: Float($0) * 0.5, lengthSec: 1.5)!
        }
    }
}

extension VoiceSession.Result {
    var speakers: [Int] { turns.map(\.speaker) }
}

/// "{1=An, 2=Bình}"
func shown<K: Comparable, V>(_ map: [K: V]) -> String {
    "{" + map.sorted { $0.key < $1.key }.map { "\($0.key)=\($0.value)" }.joined(separator: ", ") + "}"
}

func close(_ a: Float?, _ b: Float, _ tolerance: Float = 1e-4) -> Bool {
    a.map { abs($0 - b) <= tolerance } ?? false
}

let vietnam = TimeZone(identifier: "Asia/Ho_Chi_Minh")!

/// Milliseconds of a time in Vietnam.
func at(_ y: Int, _ mo: Int, _ d: Int, _ h: Int, _ mi: Int, _ s: Int) -> Int64 {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = vietnam
    let date = calendar.date(from: DateComponents(year: y, month: mo, day: d, hour: h, minute: mi, second: s))!
    return Int64(date.timeIntervalSince1970) * 1000
}

/// The same numbers every time.
struct Dice {
    private var state: UInt64

    init(_ seed: UInt64) { state = seed }

    mutating func next() -> Double {
        state = state &* 6364136223846793005 &+ 1442695040888963407
        return Double(state >> 33) / Double(1 << 31)
    }
}
