import Foundation
import Testing
@testable import CaptionCore

private let X: [Float] = [1, 0]
private let Y: [Float] = [0, 1]

private extension VoiceSession {
    @discardableResult
    func say(_ voice: [Float], _ pieces: Int) -> Int {
        add(Voices.pieces(voice, pieces)).turns[0].speaker
    }
}

@Suite struct VoiceMemoryTests {
    private let tmp = TempFolder()

    private func memory(_ on: Bool = true) -> VoiceMemory {
        VoiceMemory(bookFile: tmp.file("voices/people.txt"), sessionDir: tmp.file("t"), dim: 2, enabled: on)
    }

    private func name(_ m: VoiceMemory, _ id: String = "s1", lines: [Int64: Int]? = nil, number: Int = 1,
                      before: [Int: String] = [:], after: [Int: String]) throws -> Bool {
        try m.named(id, savedLines: lines, numbers: [number], before: before, after: after)
    }

    private func sum(_ m: VoiceMemory, _ name: String, _ i: Int = 0) throws -> Float? {
        try m.book.sums()[name]?[i]
    }

    /// Saves lines of 100, 200, ... that last so many half seconds, all in the voice X.
    private func saved(_ pieces: Int...) throws {
        let m = memory()
        let t = m.newSession()
        var turnOfLine: [Int64: Int] = [:]
        for (i, n) in pieces.enumerated() {
            turnOfLine[Int64(100 * (i + 1))] = t.add(Voices.pieces(X, n)).turns[0].id
        }
        try m.save("s1", turnOfLine: turnOfLine)
    }

    @Test func savedVoiceIsThatOfTheLinesThePersonHasNow() throws {
        let m = memory()
        let t = m.newSession()
        t.say(X, 10)
        t.say(X, 4)
        t.say(Y, 10)
        try m.save("s1", turnOfLine: [100: 1, 200: 2, 300: 3])
        let later = memory()
        // the user gave the second line (2 s) to speaker 2
        _ = try name(later, lines: [100: 1, 200: 2, 300: 2], after: [1: "An"])
        #expect(close(try sum(later, "An"), 5))
        // and then the first one as well: An has nothing left here
        #expect(try later.corrected("s1", savedLines: [100: 2, 200: 2, 300: 2], from: 1, to: 2,
                                    names: [1: "An", 2: "B"]))
        #expect(later.book.names() == ["B"])
        #expect(close(try sum(later, "B"), 7))
        #expect(close(try sum(later, "B", 1), 5))
    }

    @Test func savedVoiceIsRememberedFromThreeSecondsOn() throws {
        try saved(5, 1)
        let m = memory()
        #expect(try !name(m, lines: [100: 1, 200: 2], after: [1: "An"]))
        #expect(m.book.names().isEmpty) // 2.5 s
        #expect(try name(m, lines: [100: 1, 200: 1], after: [1: "An"]))
        #expect(close(try sum(m, "An"), 3))
    }

    @Test func correctionThatLeavesLittleSpeechKeepsWhatWasRemembered() throws {
        try saved(4, 4)
        let m = memory()
        #expect(try name(m, lines: [100: 1, 200: 1], after: [1: "An"]))
        let both = [1: "An", 2: "B"]
        // 2 s each now: too little to learn B, and to learn An again
        #expect(try !m.corrected("s1", savedLines: [100: 1, 200: 2], from: 1, to: 2, names: both))
        #expect(m.book.names() == ["An"])
        #expect(close(try sum(m, "An"), 4))
        // Nothing of An is left
        #expect(try m.corrected("s1", savedLines: [100: 2, 200: 2], from: 1, to: 2, names: both))
        #expect(m.book.names() == ["B"])
    }

    @Test func personWithoutLinesIsForgottenAlsoWhenTheOtherIsNotLearned() throws {
        try saved(8, 2)
        let m = memory()
        #expect(try name(m, lines: [100: 1, 200: 3], after: [1: "An"]))
        #expect(try !m.corrected("s1", savedLines: [100: 3, 200: 2], from: 1, to: 2,
                                 names: [1: "An", 2: "B"]))
        #expect(m.book.names().isEmpty)
    }

    @Test func runningSessionIsLearnedFromLittleSpeechToo() throws {
        let m = memory()
        m.newSession().say(X, 2)
        #expect(try name(m, after: [1: "An"]))
        #expect(close(try sum(m, "An"), 1))
    }

    @Test func correctionInTheRunningSessionIsLearned() throws {
        let m = memory()
        let t = m.newSession()
        t.say(X, 10)
        t.say(X, 4)
        m.assigned([2], to: 2, byHand: true)
        #expect(m.numbers() == [1, 2])
        #expect(try !m.corrected("s1", savedLines: nil, from: 1, to: 2, names: [:])) // nobody has a name
        #expect(try m.corrected("s1", savedLines: nil, from: 1, to: 2, names: [2: "An"]))
        #expect(close(try sum(m, "An"), 2))
    }

    @Test func namesKeepPeopleApartEvenWhenNothingIsRemembered() throws {
        let m = memory(false)
        let t = m.newSession()
        t.say(Voices.at(0), 10)
        t.say(Voices.at(60), 10) // the same person for the sorting
        m.assigned([2], to: 2, byHand: true)
        #expect(try !name(m, number: 2, after: [2: "B"]))
        #expect(t.say(Voices.at(60), 4) == 2)
        #expect(t.say(Voices.at(0), 4) == 1)
        #expect(tmp.contents.isEmpty)
    }

    @Test func namedPersonIsRecognisedInTheNextSession() throws {
        let m = memory()
        #expect(m.newSession().say(X, 10) == 1)
        #expect(try name(m, after: [1: "An"]))
        let next = memory()
        let t = next.newSession()
        t.say(Y, 10)
        #expect(next.recognised().isEmpty)
        #expect(t.say(X, 10) == 2)
        #expect(next.recognised() == [2: "An"])
    }

    @Test func personNamedLaterInASavedSessionIsRemembered() throws {
        let m = memory()
        let t = m.newSession()
        t.say(X, 10)
        t.say(Y, 10)
        try m.save("s1", turnOfLine: [100: 1, 200: 2])
        let later = memory()
        #expect(try name(later, lines: [100: 1, 200: 2], number: 2, after: [2: "B"]))
        later.newSession().say(Y, 10)
        #expect(later.recognised() == [1: "B"])
    }

    @Test func correctedNameReplacesTheWrongOne() throws {
        let m = memory()
        m.newSession().say(X, 10)
        _ = try name(m, after: [1: "An"])
        _ = try name(m, before: [1: "An"], after: [1: "B"])
        #expect(m.book.names() == ["B"])
        _ = try name(m, before: [1: "B"], after: [:])
        #expect(m.book.names().isEmpty)
    }

    @Test func wrongGuessTakenBackDoesNotReturnButThePersonStaysRemembered() throws {
        let m = memory()
        m.newSession().say(X, 10)
        _ = try name(m, after: [1: "An"])
        let t = m.newSession()
        t.say(X, 10)
        #expect(try !name(m, "s2", before: m.recognised(), after: [:]))
        t.say(X, 10)
        #expect(m.recognised().isEmpty)
        #expect(m.book.names() == ["An"])
    }

    @Test func guessedNameIsNotLearnedUntilTheUserGivesIt() throws {
        let m = memory()
        m.newSession().say(X, 10)
        _ = try name(m, after: [1: "An"])
        m.newSession().say(X, 10)
        try m.finished("s2", names: m.recognised())
        #expect(!m.book.has("An", session: "s2"))
    }

    @Test func finishedSessionKeepsTheLongerVoice() throws {
        let m = memory()
        let t = m.newSession()
        t.say(X, 10)
        _ = try name(m, after: [1: "An"])
        #expect(close(try sum(m, "An"), 5))
        t.say(X, 6)
        try m.finished("s1", names: [1: "An"])
        #expect(close(try sum(m, "An"), 8))
    }

    @Test func nothingIsKeptWhenTurnedOff() throws {
        let m = memory(false)
        m.newSession().say(X, 10)
        try m.save("s1", turnOfLine: [100: 1])
        #expect(try !name(m, after: [1: "An"]))
        try m.finished("s1", names: [1: "An"])
        #expect(m.recognised().isEmpty)
        #expect(tmp.contents.isEmpty)
    }
}
