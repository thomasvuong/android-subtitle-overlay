import Foundation
import Testing
@testable import CaptionCore

private let W = LevelCut.window
private let speech = 0.1

/// Constant samples: the power is amplitude squared, so -20 dB is a tenth of the amplitude.
private func sound(_ amplitude: Double) -> [Float] {
    [Float](repeating: Float(amplitude), count: W)
}

private func db(_ below: Double) -> Double {
    speech * pow(10, -below / 20)
}

/// A class, as #expect cannot call mutating functions.
private final class Level {
    private var cut = LevelCut()

    /// Adds n windows and returns the 1-based number of the first that asks for a cut, else 0.
    func feed(_ n: Int, _ amplitude: Double) -> Int {
        for i in 1...n where cut.add(sound(amplitude)) { return i }
        return 0
    }

    func reset(_ unmeasured: Int) { cut.reset(unmeasured) }
    func continueAfter(_ samples: Int) { cut.continueAfter(samples) }
    func cutInPause(_ size: Int) { cut.continueAfter(size - LevelCut.keepSamples) }
    func lead(_ samples: Int) -> Int { cut.lead(samples) }
    func tail(_ samples: Int) -> Int { cut.tail(samples) }
}

@Suite struct LevelCutTests {
    private let level = Level()

    @Test func halfASecondIsSixteenWindows() {
        #expect(LevelCut.pauseWindows == 16) // 15.6 rounded up
    }

    @Test func cutsAfterAPause() {
        #expect(level.feed(30, speech) == 0)
        #expect(level.feed(40, db(30)) == 16)
    }

    @Test func shortPauseDoesNotCut() {
        for _ in 0..<5 {
            #expect(level.feed(30, speech) == 0)
            #expect(level.feed(10, db(30)) == 0) // 0.32 s
        }
    }

    @Test func swingsOfTenDbDoNotCut() {
        for _ in 0..<10 {
            #expect(level.feed(20, speech) == 0)
            #expect(level.feed(20, db(10)) == 0)
        }
    }

    @Test func thresholdIsFifteenDb() {
        _ = level.feed(10, speech)
        #expect(level.feed(40, db(14.5)) == 0)
        #expect(level.feed(40, db(15.5)) == 16)
    }

    @Test func tooLittleSpeechBeforeThePauseDoesNotCut() {
        #expect(level.feed(7, speech) == 0)
        #expect(level.feed(40, db(30)) == 0)
        level.reset(0)
        #expect(level.feed(8, speech) == 0)
        #expect(level.feed(40, db(30)) == 16)
    }

    @Test func softSpeakerAfterALoudOneGetsAnOwnCut() {
        _ = level.feed(30, speech)
        #expect(level.feed(40, db(50)) == 16)
        level.cutInPause(46 * W)
        #expect(level.feed(10, db(50)) == 0)
        #expect(level.feed(30, db(20)) == 0) // 20 dB softer, yet now the loudest
        #expect(level.feed(40, db(50)) == 16)
    }

    @Test func steadyNoiseNeverCutsAlsoAfterACut() {
        #expect(level.feed(300, db(50)) == 0)
        level.reset(0)
        _ = level.feed(30, speech)
        #expect(level.feed(16, db(50)) == 16)
        level.cutInPause(46 * W)
        #expect(level.feed(300, db(50)) == 0)
    }

    @Test func digitalSilenceIsAPauseAndAloneNoReasonToCut() {
        #expect(level.feed(100, 0) == 0)
        #expect(level.feed(10, speech) == 0)
        #expect(level.feed(40, 0) == 16)
    }

    @Test func leadAndTailSurroundTheSpeech() {
        level.reset(9600) // pre-roll counts as lead
        for (n, amplitude) in [(2, db(30)), (10, speech), (5, db(30)), (3, db(10)), (4, db(30))] {
            _ = level.feed(n, amplitude)
        }
        let size = 9600 + 24 * W
        #expect(level.lead(size) == 9600 + 2 * W)
        #expect(level.tail(size) == 4 * W)
        // cut 100 samples into window 14 (a quiet one): 12 windows end with the loud part
        let cut = 9600 + 13 * W + 100
        #expect(level.lead(cut) == 9600 + 2 * W)
        #expect(level.tail(cut) == W + 100)
    }

    @Test func nothingMeasuredMeansNoSpeech() {
        level.reset(9600)
        #expect(level.lead(9600) == 9600)
        #expect(level.tail(9600) == 0)
    }

    @Test func pieceOfAWindowAfterACutCountsAsLead() {
        _ = level.feed(10, speech)
        level.continueAfter(3 * W + 112) // 400 samples of window 4 are left, then 6 windows
        let size = 400 + 6 * W
        #expect(level.lead(size) == 400)
        #expect(level.tail(size) == 0)
        _ = level.feed(2, db(30))
        #expect(level.tail(size + 2 * W) == 2 * W)
    }

    /// Runs the same steps as the transcriber while the voice detector stays on.
    @Test func cutsNeitherLoseNorRepeatSamples() {
        var dice = Dice(1)
        func noisy(_ amplitude: Double) -> [Float] {
            (0..<W).map { _ in
                let sign = dice.next() < 0.5 ? 1.0 : -1.0
                return Float(amplitude * sign * (0.9 + 0.2 * dice.next()))
            }
        }
        var all: [Float] = []
        for _ in 0..<18 { all += noisy(db(40)) }
        var segment = OpenSegment()
        segment.begin(all)

        // windows of speech, pause, speech, ...; the 500 reach the 12 s limit
        var parts: [Float] = []
        var pauses = 0, limits = 0
        for (i, turn) in [60, 30, 500, 40, 20, 17, 30, 5].enumerated() {
            for _ in 0..<turn {
                let w = noisy(i % 2 == 0 ? speech : db(40))
                all += w
                let pause = segment.add(w)
                if !pause && segment.size < 192000 { continue }
                let cut = pause ? segment.pauseCut : segment.quietestCut
                if pause { pauses += 1 } else { limits += 1 }
                #expect(cut > 0 && cut <= segment.size)
                #expect(segment.lead(cut) + segment.tail(cut) < cut)
                parts += segment.first(cut)
                let rest = segment.size - cut
                segment.continueAfter(cut)
                #expect(segment.size == rest)
                if pause { #expect(rest == LevelCut.keepSamples) }
            }
        }
        parts += segment.first(segment.size)
        #expect(pauses == 3)
        #expect(limits == 1)
        #expect(parts == all)
    }

    @Test func newSegmentForgetsTheOldOne() {
        var segment = OpenSegment()
        segment.begin([])
        let loud = (0..<30).map { _ in segment.add(sound(speech)) }
        segment.begin([])
        #expect(segment.size == 0)
        let soft = (0..<40).map { _ in segment.add(sound(db(30))) }
        #expect(!loud.contains(true) && !soft.contains(true))
        #expect(segment.lead(segment.size) == 0)
        #expect(segment.tail(segment.size) == 0)
    }
}

@Suite final class GhostFilterTests {
    private let spoken = 0.01
    private var ghosts = GhostFilter()

    private func below(_ db: Double) -> Double { spoken * pow(10, -db / 10) }

    private func isGhost(_ text: String, _ db: Double, continued: Bool = true) -> Bool {
        ghosts.isGhost(text, continued: continued, peak: below(db))
    }

    @Test func oneSoftWordAfterACutIsAGhost() {
        ghosts.onSent(spoken)
        #expect(isGhost("Vâng", 21))
        #expect(isGhost(" Đấy ", 15.1))
        #expect(!isGhost("Vâng", 14.9))
    }

    @Test func everythingElseIsKept() {
        ghosts.onSent(spoken)
        #expect(!isGhost("Vâng ạ", 30))
        #expect(!isGhost("Vâng", 10))
        #expect(!isGhost("Vâng", 30, continued: false))
        #expect(!isGhost("", 30))
    }

    @Test func ghostDoesNotMoveTheReferenceButASentSentenceDoes() {
        ghosts.onSent(spoken)
        #expect(isGhost("Vâng", 30))
        #expect(isGhost("Thôi", 30))
        ghosts.onSent(below(20)) // a soft speaker: 30 is now only 10 dB lower
        #expect(!isGhost("Vâng", 30))
    }

    @Test func noReferenceMeansNoGhost() {
        #expect(!isGhost("Vâng", 60))
        ghosts.onSent(spoken)
        ghosts.reset()
        #expect(!isGhost("Vâng", 60))
    }

    @Test func segmentKnowsWhetherItContinuesAndItsOwnPeak() {
        var segment = OpenSegment()
        segment.begin([])
        for _ in 0..<10 { _ = segment.add(sound(0.1)) }
        for _ in 0..<16 { _ = segment.add(sound(0.001)) }
        #expect(!segment.isContinued)
        let cut = segment.pauseCut
        #expect(abs(segment.peak(cut) - 0.01) < 1e-6)
        segment.continueAfter(cut)
        #expect(segment.isContinued)
        #expect(abs(segment.peak(segment.size) - 1e-6) < 1e-9)
        segment.begin([])
        #expect(!segment.isContinued)
    }
}
