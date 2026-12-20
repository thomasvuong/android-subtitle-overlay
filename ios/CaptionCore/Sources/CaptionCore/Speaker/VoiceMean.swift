import Foundation

/// Average of many voices as the speaker model sees them. All its embeddings share this direction,
/// which makes different people look alike; taking it away leaves what is personal in a voice.
public enum VoiceMean {

    public struct BadFile: Error {
        public let reason: String
    }

    /// Reads one number per line; fails unless there are exactly `length` finite numbers.
    public static func parse(_ text: String, length: Int) throws -> [Float] {
        let parts = JavaText.words(text).filter { !$0.isEmpty }
        guard length > 0, parts.count == length else {
            throw BadFile(reason: "Voice mean has \(parts.count) numbers, expected \(length)")
        }
        return try parts.map {
            guard let x = Float($0), x.isFinite else {
                throw BadFile(reason: "Voice mean holds an unusable number")
            }
            return x
        }
    }

    /// Unit-length copy of `normalise(emb) - mean`; nil when `emb` is unusable.
    public static func centre(_ emb: [Float], mean: [Float]) -> [Float]? {
        guard var e = normalise(emb), e.count == mean.count else { return nil }
        for i in e.indices { e[i] -= mean[i] }
        return normalise(e)
    }

    /// Unit-length copy, or nil for an empty, zero or non-finite vector.
    static func normalise(_ v: [Float]?) -> [Float]? {
        guard let v, !v.isEmpty else { return nil }
        var sq = 0.0
        for x in v { sq += Double(x) * Double(x) }
        let norm = sq.squareRoot()
        guard norm > 1e-9, norm.isFinite else { return nil }
        return v.map { Float(Double($0) / norm) }
    }
}
