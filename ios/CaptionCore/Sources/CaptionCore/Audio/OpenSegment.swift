/// The audio of the sentence being spoken, with where to cut it and where its speech lies.
public struct OpenSegment {

    private static let sampleRate = 16000

    private var audio: [Float] = []
    private var level = LevelCut()
    /// True when this is the rest of a segment that was cut.
    public private(set) var isContinued = false

    public init() {}

    /// Starts with the sound from just before the speech, which is not part of the level check.
    public mutating func begin(_ preRoll: [Float]) {
        audio = preRoll
        level.reset(preRoll.count)
        isContinued = false
    }

    /// Adds one window; true when a pause says the turn is over.
    public mutating func add(_ window: [Float]) -> Bool {
        audio.append(contentsOf: window)
        return level.add(window)
    }

    public var size: Int { audio.count }

    public mutating func clear() {
        begin([])
    }

    /// Copy of the first `cut` samples.
    public func first(_ cut: Int) -> [Float] {
        Array(audio[0..<cut])
    }

    /// Copy of `length` samples from `from` on.
    public func range(_ from: Int, _ length: Int) -> [Float] {
        Array(audio[from..<(from + length)])
    }

    public func lead(_ cut: Int) -> Int { level.lead(cut) }

    public func tail(_ cut: Int) -> Int { level.tail(cut) }

    public func peak(_ cut: Int) -> Double { level.peak(cut) }

    /// Where to cut in the pause just found: all but its end belongs to the finished sentence.
    public var pauseCut: Int { audio.count - LevelCut.keepSamples }

    /// Quietest spot of the last two seconds, for a sentence that became too long.
    public var quietestCut: Int {
        let frame = Self.sampleRate / 5
        var best = audio.count
        var bestEnergy = Double.greatestFiniteMagnitude
        var s = max(0, audio.count - 2 * Self.sampleRate)
        while s + frame <= audio.count {
            var e = 0.0
            for x in audio[s..<(s + frame)] { e += Double(x * x) }
            if e < bestEnergy {
                bestEnergy = e
                best = s + frame / 2
            }
            s += frame / 4
        }
        return best
    }

    /// Drops the finished first `cut` samples; the rest is the start of the next sentence.
    public mutating func continueAfter(_ cut: Int) {
        audio.removeFirst(min(cut, audio.count))
        level.continueAfter(cut)
        isContinued = true
    }
}
