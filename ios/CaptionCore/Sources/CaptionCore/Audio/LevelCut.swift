import Foundation

/// Finds the pause between two people from the sound level alone. With room noise the voice
/// detector often stays on through such a pause, and making it stricter would lose soft and distant
/// speech. Levels are compared with the loudest window of the same segment, so a soft speaker after
/// a loud one is judged by their own voice.
public struct LevelCut {

    public static let window = 512
    private static let sampleRate = 16000
    /// A window this far below the peak counts as quiet.
    private static let dropDb = 15.0
    private static let quiet = pow(10, -dropDb / 10)
    /// A pause this long ends the turn: 16 windows.
    private static let pauseSec = 0.5
    static let pauseWindows = Int((pauseSec * Double(sampleRate) / Double(window)).rounded(.up))
    /// Something must have been said before the pause.
    static let minLoudWindows = 8
    /// The end of the pause (0.256 s) opens the next segment, so a soft first sound is not cut.
    static let keepSamples = 8 * window
    /// Keeps digital silence comparable.
    private static let floor = 1e-12

    /// Samples at the start of the segment that no window covers: pre-roll, or a piece of a window.
    private var unmeasured = 0
    private var powers: [Double] = []
    private var peak = 0.0
    private var quietRun = 0
    private var loud = 0

    public init() {}

    /// A new segment that starts with `unmeasured` samples not given to `add`.
    mutating func reset(_ unmeasured: Int) {
        self.unmeasured = unmeasured
        powers.removeAll(keepingCapacity: true)
        peak = 0
        quietRun = 0
        loud = 0
    }

    /// Adds the next window; true when the segment should be cut now.
    mutating func add(_ window: [Float]) -> Bool {
        var sum = 0.0
        for x in window { sum += Double(x) * Double(x) }
        return addPower(sum / Double(window.count) + Self.floor)
    }

    private mutating func addPower(_ power: Double) -> Bool {
        powers.append(power)
        peak = max(peak, power)
        if power < peak * Self.quiet {
            quietRun += 1
        } else {
            quietRun = 0
            loud += 1
        }
        return quietRun >= Self.pauseWindows && loud >= Self.minLoudWindows
    }

    /// The segment goes on after its first `cut` samples, as if it had begun there.
    mutating func continueAfter(_ cut: Int) {
        let from = min(powers.count, firstWindowFrom(cut))
        let rest = unmeasured + from * Self.window - cut
        let kept = Array(powers[from...])
        reset(rest)
        for p in kept { _ = addPower(p) }
    }

    /// Peak power of the windows within the first `cut` samples.
    func peak(_ cut: Int) -> Double {
        peakOf(windowsWithin(cut))
    }

    /// Samples before the first window near the peak, looking only at the first `cut`.
    func lead(_ cut: Int) -> Int {
        let n = windowsWithin(cut)
        let limit = peakOf(n) * Self.quiet
        for i in 0..<n where powers[i] >= limit { return unmeasured + i * Self.window }
        return cut
    }

    /// Samples between the last window near the peak and `cut`.
    func tail(_ cut: Int) -> Int {
        let n = windowsWithin(cut)
        let limit = peakOf(n) * Self.quiet
        for i in (0..<n).reversed() where powers[i] >= limit {
            return cut - unmeasured - (i + 1) * Self.window
        }
        return 0
    }

    /// Index of the first window that starts at or after sample `cut`.
    private func firstWindowFrom(_ cut: Int) -> Int {
        cut <= unmeasured ? 0 : (cut - unmeasured + Self.window - 1) / Self.window
    }

    /// Number of windows that end at or before sample `cut`.
    private func windowsWithin(_ cut: Int) -> Int {
        cut <= unmeasured ? 0 : min(powers.count, (cut - unmeasured) / Self.window)
    }

    private func peakOf(_ n: Int) -> Double {
        var most = 0.0
        for i in 0..<n { most = max(most, powers[i]) }
        return most
    }
}
