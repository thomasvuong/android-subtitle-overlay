import Testing
@testable import CaptionCore

private let A = Voices.axis(0)
private let B = Voices.axis(1)
private let C = Voices.axis(2)

private func mix(_ onFirst: Float, _ onSecond: Float) -> [Float] {
    [onFirst, onSecond] + [Float](repeating: 0, count: 10)
}

private func knowing(_ voice: [Float]) -> VoiceSession {
    VoiceSession(known: [KnownVoice("An", voice)!])
}

private extension VoiceSession {
    @discardableResult
    func say(_ voice: [Float], _ pieces: Int) -> Result { add(Voices.pieces(voice, pieces)) }
}

@Suite struct VoiceSessionTests {
    private let session = VoiceSession()

    @Test func secondPersonFoundLateCorrectsTheEarlierTurn() {
        #expect(session.say(A, 10).speakers == [1])
        let early = session.say(B, 5) // 2.5 s: nobody new yet
        #expect(early.speakers == [1])
        #expect(early.relabels.isEmpty)
        let found = session.say(B, 5) // 5 s
        #expect(found.speakers == [2])
        #expect(found.relabels == [2: 2])
    }

    @Test func numbersStayWithThePeople() {
        for v in [A, B, C] { session.say(v, 10) }
        for (voice, number) in [(B, 2), (A, 1), (C, 3), (A, 1)] {
            let r = session.say(voice, 3)
            #expect(r.speakers == [number])
            #expect(r.relabels.isEmpty)
        }
    }

    @Test func oneSentenceOfTwoPeopleGivesTwoTurns() {
        session.say(A, 10)
        session.say(B, 10)
        let r = session.add(Voices.pieces([A, A, A, A, B, B, B]))
        #expect(r.speakers == [1, 2])
        #expect(r.turns.map(\.pieces) == [0..<4, 4..<7])
        #expect(close(r.turns[0].seconds, 2))
        // centres of the pieces that start at 1.5 and 2.0 are 2.25 and 2.75
        #expect(close(r.turns[1].startSec, 2.5))
    }

    @Test func speechTooShortToAnalyseKeepsTheLastSpeaker() {
        #expect(session.add([]).speakers == [0])
        #expect(session.last == 0)
        session.say(A, 10)
        session.say(B, 10)
        #expect(session.add([]).speakers == [2])
        #expect(session.last == 2)
    }

    @Test func shortTurnFollowsTheOneItWasTakenFrom() {
        session.say(A, 10)
        session.say(B, 5)
        _ = session.add([])
        #expect(session.say(B, 5).relabels == [2: 2, 3: 2])
    }

    @Test func peopleTheUserToldApartAreNeverMerged() {
        let an = Voices.at(0), binh = Voices.at(60) // cos 0.5: one person for the sorting
        session.say(an, 10)
        #expect(session.say(binh, 10).speakers == [1])
        session.assign([2], to: 2, pinned: true)
        session.setName([1], "An")
        session.setName([2], "Bình")
        for _ in 0..<5 {
            let b = session.say(binh, 12), a = session.say(an, 3)
            #expect(b.speakers == [2])
            #expect(a.speakers == [1])
            #expect(a.relabels.isEmpty && b.relabels.isEmpty)
        }
    }

    @Test func namedPiecesKeepTheirNumberWhenTheSortingChangesItsMind() {
        session.say(A, 10)
        session.say(B, 10)
        session.setName([1], "An")
        session.setName([2], "Bình")
        // a voice between both joins them to one group
        for _ in 0..<4 { #expect(session.say(mix(1, 1), 10).relabels.isEmpty) }
        #expect(session.say(A, 4).speakers == [1])
        #expect(session.say(B, 4).speakers == [2])
    }

    @Test func correctionByHandHoldsWithoutNamesAndMovedTurnsStayToo() {
        session.say(Voices.at(0), 10)
        session.say(Voices.at(60), 10)
        session.say(Voices.at(60), 4)
        session.assign([2], to: 2, pinned: true)
        session.assign([3], to: 2, pinned: false)
        let r = session.say(Voices.at(60), 4)
        #expect(r.speakers == [2])
        #expect(r.relabels.isEmpty)
        session.assign([2], to: 5, pinned: false) // moved along by sound: not over the user's word
        #expect(session.say(Voices.at(0), 4).relabels.isEmpty)
        #expect(session.voiceOf([5]) == nil)
    }

    @Test func numberGivenByTheUserIsNotUsedForSomebodyElse() {
        session.say(A, 10)
        _ = session.add([])
        session.assign([2], to: 2, pinned: true) // no voice, yet somebody
        #expect(session.say(B, 10).speakers == [3])
        #expect(session.numbers() == [1, 2, 3])
    }

    @Test func correctingOneTurnLeavesTheShortOneAfterIt() {
        session.say(A, 10)
        _ = session.add([])
        session.assign([1], to: 2, pinned: true)
        let next = session.say(A, 4)
        #expect(next.speakers == [2])
        #expect(next.relabels.isEmpty)
    }

    @Test func joinedTurnsBecomeTheFirstOne() {
        session.say(A, 10)
        session.say(B, 10)
        let ids = session.add(Voices.pieces([A, A, B, B, B])).turns.map(\.id)
        session.join(ids, speaker: 2)
        #expect(session.last == 2)
        #expect(close(session.voiceOfTurn(ids[0])?.seconds, 2.5))
        #expect(session.voiceOfTurn(ids[1]) == nil)
        let next = session.say(A, 3)
        #expect(next.relabels.isEmpty) // B has 1.5 of its 2.5 s
        #expect(next.turns[0].id > ids[1])
    }

    @Test func personLeavingTheRecentPiecesKeepsTurnsAndNumber() {
        session.say(A, 10)
        for _ in 0..<5 { session.say(B, 2) } // the last one makes B a person
        for _ in 0..<(2 * VoiceSession.maxPieces / 10) {
            let r = session.say(A, 10)
            #expect(r.speakers == [1])
            #expect(r.relabels.isEmpty) // also while only a few pieces of B are left
        }
        #expect(session.say(B, 10).speakers == [2])
        #expect(close(session.voiceOf([2])?[1], 10, 1e-3)) // 5 s before, 5 s now
    }

    @Test func neverMoreThanEightNumbers() {
        for p in 0..<8 { #expect(session.say(Voices.axis(p), 10).speakers == [p + 1]) }
        for _ in 0..<70 { session.say(Voices.axis(8), 10) }
        #expect((1...8).contains(session.last))
        #expect(session.numbers().count == 8)
    }

    @Test func handedOutVoicesAndUnusableOnes() {
        session.say(A, 4)
        #expect(close(session.voiceOf([1, 5])?[0], 2))
        #expect(session.voiceOf([5]) == nil)
        #expect(VoiceSession.Piece(voice: [.nan, 1], startSec: 0, lengthSec: 1.5) == nil)
    }
}

@Suite struct KnownPeopleTests {

    @Test func knownPersonIsRecognisedAfterThreeSeconds() {
        let s = knowing(Voices.at(0))
        s.say(Voices.at(0), 5)
        #expect(s.recognised().isEmpty)
        s.say(Voices.at(0), 1)
        #expect(s.recognised() == [1: "An"])
    }

    @Test func knownVoiceNeedsTheThreshold() {
        let near = knowing(Voices.at(0))
        near.say(Voices.at(63), 6) // cos 0.454
        #expect(near.recognised() == [1: "An"])
        let far = knowing(Voices.at(0))
        far.say(Voices.at(64), 6) // cos 0.438
        #expect(far.recognised().isEmpty)
    }

    @Test func wrongGuessTakenBackDoesNotReturn() {
        let s = knowing(Voices.at(0))
        s.say(Voices.at(0), 10)
        s.setName([1], " ")
        s.say(Voices.at(0), 10)
        #expect(s.recognised().isEmpty)
    }

    @Test func nameGuessedFromTheFirstWordsGoesToTheRightPerson() {
        let s = knowing(A)
        s.say(mix(0.5, 0.866), 14) // two people at once: cos 0.5
        #expect(s.recognised() == [1: "An"])
        // sum (7 - 4, 12.1 + 19.6): cos 0.09
        #expect(s.say(mix(-0.2, 0.98), 20).speakers == [1])
        #expect(s.recognised().isEmpty)
        #expect(s.numbers() == [1]) // only the name is gone
        #expect(s.say(A, 10).speakers == [2])
        #expect(s.recognised() == [2: "An"])
        _ = s.add([])
        #expect(s.recognised() == [2: "An"])
    }

    @Test func guessChangesToTheBetterKnownPerson() {
        let s = VoiceSession(known: [KnownVoice("An", A)!, KnownVoice("Bình", B)!])
        s.say(mix(0.8, 0.6), 10)
        #expect(s.recognised() == [1: "An"])
        #expect(s.say(B, 20).speakers == [1]) // sum (8, 26)
        #expect(s.recognised() == [1: "Bình"])
    }

    @Test func nameGivenByTheUserStaysWhateverTheVoice() {
        let s = knowing(A)
        s.say(mix(0.5, 0.866), 14)
        s.setName([1], "An")
        s.say(mix(-0.2, 0.98), 40)
        #expect(s.recognised() == [1: "An"])
        s.setName([1], "Cúc")
        s.say(A, 10) // now An herself
        #expect(s.recognised() == [1: "Cúc", 2: "An"])
    }

    @Test func personSplitInTwoHasTheNameTwice() {
        let s = knowing(Voices.at(45)) // cos 0.71 with both, which are unlike each other
        s.say(Voices.at(0), 10)
        s.say(Voices.at(90), 10)
        s.say(Voices.at(0), 4)
        #expect(s.recognised() == [1: "An", 2: "An"])
        s.setName([1], "")
        s.say(Voices.at(0), 4)
        #expect(s.recognised() == [2: "An"]) // said about 1 only
        s.setName([2], "")
        s.say(Voices.at(90), 4)
        #expect(s.recognised().isEmpty)
    }

    @Test(arguments: [5, 55]) // cos 0.99 with one, 0.57 with the other
    func ofTwoPeopleToldApartTheMoreSimilarOneGetsTheName(voice: Int) {
        let s = knowing(Voices.at(Double(voice)))
        s.say(Voices.at(0), 10)
        s.say(Voices.at(60), 10)
        s.assign([2], to: 2, pinned: true)
        for _ in 0..<3 {
            #expect(s.say(Voices.at(60), 4).speakers == [2])
            #expect(s.recognised() == [voice == 5 ? 1 : 2: "An"])
        }
    }

    @Test func namesForNobodyAreIgnored() {
        let s = VoiceSession()
        s.say(A, 10)
        s.setName([1, 7], "An")
        #expect(s.recognised() == [1: "An"])
    }
}
