import Foundation

/// Spots words the recogniser invents from near-silence. After a cut in a pause the rest may hold
/// only room noise, which decodes to a single "vâng" or "đây". Two words or more are always kept,
/// so a soft speaker's sentences stay.
public struct GhostFilter {

    /// Measured ghosts were mostly 21 dB or more below the sentence before them.
    private static let drop = pow(10, -15 / 10.0)

    /// Peak power of the last sentence really sent out; 0 when there is none.
    private var reference = 0.0

    public init() {}

    public mutating func reset() {
        reference = 0
    }

    /// Call for every sentence sent out, never for a ghost.
    public mutating func onSent(_ peak: Double) {
        reference = peak
    }

    /// - Parameter continued: the segment goes on after a cut, so it may hold nothing but the pause
    public func isGhost(_ text: String, continued: Bool, peak: Double) -> Bool {
        let words = JavaText.words(text)
        return continued && words.count == 1 && !words[0].isEmpty && peak < reference * Self.drop
    }
}
