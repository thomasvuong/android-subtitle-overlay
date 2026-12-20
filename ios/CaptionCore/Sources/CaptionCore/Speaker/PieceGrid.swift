/// Which pieces of a sentence to analyse, while it is spoken and at its end. Unit: samples.
public struct PieceGrid {

    private static let sampleRate = 16000
    public static let length = sampleRate * 3 / 2
    static let step = sampleRate / 2
    /// Shorter speech says too little about the voice.
    static let minSpeech = sampleRate * 4 / 5
    /// This much speech at the end may stay without a piece.
    static let maxUncovered = sampleRate / 4

    private var next: Int?

    public init() {}

    /// Start of the next piece whose sound is complete, or nil. The first one begins at `lead`, the
    /// first loud sound.
    public mutating func next(size: Int, lead: Int) -> Int? {
        if next == nil && size - lead >= Self.length { next = lead }
        guard let start = next, start + Self.length <= size else { return nil }
        next = start + Self.step
        return start
    }

    /// True when a piece belongs to the finished sentence with speech from `lead` to `end`.
    public static func keeps(_ start: Int, lead: Int, end: Int, cut: Int) -> Bool {
        if end - lead < length || start + length > cut { return false }
        let inside = min(end, start + length) - max(lead, start)
        return inside * 2 >= length
    }

    /// The piece still missing at the end of the sentence; nil when none is.
    ///
    /// - Parameter covered: end of the last kept piece, `lead` when there is none
    public static func last(covered: Int, lead: Int, end: Int) -> (start: Int, length: Int)? {
        let speech = end - lead
        if speech < minSpeech { return nil }
        if speech < length { return (lead, speech) }
        return end - covered > maxUncovered ? (end - length, length) : nil
    }
}
