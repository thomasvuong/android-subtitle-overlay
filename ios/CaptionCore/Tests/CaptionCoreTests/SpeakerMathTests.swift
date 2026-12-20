import Foundation
import Testing
@testable import CaptionCore

@Suite struct VoiceMeanTests {

    @Test func readsOneNumberPerLine() throws {
        #expect(try VoiceMean.parse("0.5\n-0.25\r\n1e-3\n", length: 3) == [0.5, -0.25, 0.001])
    }

    @Test(arguments: [("", 2), ("", 0), ("1\n", 2), ("1\n2\n3\n", 2), ("1\nabc\n", 2), ("1\nNaN\n", 2),
                      ("1\nInfinity\n", 2), ("1\n1e99\n", 2)])
    func refusesAnythingElse(text: String, length: Int) {
        #expect(throws: VoiceMean.BadFile.self) { try VoiceMean.parse(text, length: length) }
    }

    @Test func centreNormalisesSubtractsAndNormalisesAgain() {
        // (3,4) -> (0.6,0.8); minus (0.6,0.3) -> (0,0.5) -> (0,1)
        let c = VoiceMean.centre([3, 4], mean: [0.6, 0.3])
        #expect(close(c?[0], 0, 1e-6) && close(c?[1], 1, 1e-6))
    }

    @Test func centreOfUnusableInputIsNil() {
        #expect(VoiceMean.centre([0, 0], mean: [0, 0]) == nil)
        #expect(VoiceMean.centre([.nan, 1], mean: [0, 0]) == nil)
        #expect(VoiceMean.centre([1, 0, 0], mean: [0, 0]) == nil)
        #expect(VoiceMean.centre([2, 0], mean: [1, 0]) == nil) // exactly the average voice
    }

    @Test func sharedOffsetNoLongerMakesDifferentVoicesLookAlike() throws {
        // Unit vectors sharing 0.8 on the last axis: cosine 0.64, although the rest is unrelated
        let a: [Float] = [0.6, 0, 0.8], b: [Float] = [0, 0.6, 0.8], mean: [Float] = [0, 0, 0.8]
        let raw = VoiceSession()
        _ = raw.add(Voices.pieces(a, 10))
        _ = raw.add(Voices.pieces(b, 10))
        #expect(raw.last == 1)
        let centred = VoiceSession()
        for (voice, number) in [(a, 1), (b, 2), (a, 1)] {
            let v = try #require(VoiceMean.centre(voice, mean: mean))
            _ = centred.add(Voices.pieces(v, 10))
            #expect(centred.last == number)
        }
    }
}

@Suite struct PieceGridTests {
    private let sec = 16000

    @Test func piecesComeEveryHalfSecondFromTheFirstLoudSound() {
        var g = PieceGrid()
        var starts: [Int?] = []
        // the start does not move with a later lead
        for (size, lead) in [(33599, 9600), (33600, 9600), (33600, 9600), (49600, 12000), (49600, 12000),
                             (49600, 12000)] {
            starts.append(g.next(size: size, lead: lead))
        }
        #expect(starts == [nil, 9600, nil, 17600, 25600, nil])
    }

    @Test func pieceMostlyOutsideTheSpeechIsDropped() {
        let lead = sec, end = 4 * sec, cut = 6 * sec
        #expect(PieceGrid.keeps(sec, lead: lead, end: end, cut: cut))
        #expect(PieceGrid.keeps(end - 12000, lead: lead, end: end, cut: cut)) // exactly half inside
        #expect(!PieceGrid.keeps(end - 11999, lead: lead, end: end, cut: cut))
        #expect(!PieceGrid.keeps(lead - 12001, lead: lead, end: end, cut: cut))
        #expect(!PieceGrid.keeps(sec * 3, lead: lead, end: end, cut: sec * 4)) // past the cut
    }

    @Test func shortSpeechGetsOneShortPieceOrNone() throws {
        #expect(PieceGrid.last(covered: 0, lead: 0, end: 12799) == nil)
        #expect(try #require(PieceGrid.last(covered: 100, lead: 100, end: 12900)) == (100, 12800))
        #expect(!PieceGrid.keeps(0, lead: 0, end: 23999, cut: sec * 2)) // replaced by the short piece
        #expect(try #require(PieceGrid.last(covered: 0, lead: 0, end: 23999)) == (0, 23999))
    }

    @Test func uncoveredEndGetsALastPiece() throws {
        let end = 5 * sec
        #expect(PieceGrid.last(covered: end - 4000, lead: 0, end: end) == nil)
        #expect(try #require(PieceGrid.last(covered: end - 4001, lead: 0, end: end)) == (end - 24000, 24000))
        #expect(try #require(PieceGrid.last(covered: 0, lead: 0, end: end)) == (end - 24000, 24000))
    }
}

@Suite struct TurnSplitterTests {
    private let text = "Xin chào tôi là an"
    private let tokens = ["▁XIN", "▁CH", "ÀO", "▁TÔI", "▁LÀ", "▁AN"]
    private let times: [Float] = [0.6, 0.9, 1.0, 2.0, 2.2, 2.5]

    private func turn(_ id: Int, _ speaker: Int, _ seconds: Float, _ start: Float) -> VoiceSession.Turn {
        VoiceSession.Turn(id: id, speaker: speaker, seconds: seconds, startSec: start, pieces: 0..<0)
    }

    /// "speaker:text" of every part.
    private func split(_ tokens: [String], _ times: [Float], _ turns: VoiceSession.Turn...) -> String {
        let parts = TurnSplitter.split(text, tokens: tokens, timestamps: times, turns: turns)
        // nothing lost or doubled
        #expect(parts.map(\.text).joined(separator: " ").lowercased() == text.lowercased())
        return parts.map { "\($0.speaker):\($0.text)" }.joined(separator: "|")
    }

    @Test func splitsAtTheLongestGapNearTheBoundary() {
        // before "tôi" there is 1.0 s, before "là" 0.2 s
        #expect(split(tokens, times, turn(1, 1, 2, 0), turn(2, 2, 2, 2.15)) == "1:Xin chào|2:Tôi là an")
    }

    @Test func startAndIdsOfTheParts() {
        let parts = TurnSplitter.split(text, tokens: tokens, timestamps: times,
                                       turns: [turn(4, 1, 2, 0), turn(5, 2, 2, 1.8)])
        #expect(parts.map(\.startSec) == [0, 2])
        #expect(parts.map(\.turnIds) == [[4], [5]])
    }

    @Test func withoutAWordCloseByTheNearestOneIsTaken() {
        // 2.2 is 0.8 from "tôi", 1.4 from "chào"
        #expect(split(tokens, [0.5, 0.8, 0.9, 3.0, 3.2, 3.4], turn(1, 1, 2, 0), turn(2, 2, 2, 2.2))
                == "1:Xin chào|2:Tôi là an")
    }

    @Test func spacesStartWordsToo() {
        // five words against four: do not guess
        #expect(split([" xin", " ch", "ào", " ", "tôi", " là an"], times,
                      turn(1, 1, 1, 0), turn(2, 2, 2, 1.8)) == "2:Xin chào tôi là an")
        #expect(split([" xin", " chào", " ", "tôi", " là", " an"], times,
                      turn(1, 1, 1, 0), turn(2, 2, 2, 1.8)) == "1:Xin chào|2:Tôi là an")
    }

    @Test func sideWithoutWordsJoinsAndTheLongerOneSpeaks() {
        #expect(split(tokens, times, turn(1, 1, 3, 0), turn(2, 2, 1, 5)) == "1:Xin chào tôi là an")
        #expect(split(tokens, times, turn(1, 1, 1, 0), turn(2, 2, 2, 0.1)) == "2:Xin chào tôi là an")
    }

    @Test func wordlessTurnInTheMiddleDisappears() {
        // both boundaries lead to "tôi"; the middle turn joins the last one, which is longer
        #expect(split(tokens, times, turn(1, 1, 2, 0), turn(2, 2, 0.5, 1.7), turn(3, 1, 2, 2))
                == "1:Xin chào tôi là an")
    }

    @Test func threePeople() {
        #expect(split(tokens, [0.5, 2.0, 2.1, 2.4, 4.0, 4.3], turn(1, 1, 1, 0), turn(2, 2, 1, 1.6),
                      turn(3, 3, 1, 3.6)) == "1:Xin|2:Chào tôi|3:Là an")
    }

    @Test func withoutUsableTokensNothingIsSplit() {
        let a = turn(1, 1, 1, 0), b = turn(2, 2, 3, 1.8)
        for (tokens, times) in [([], times), (tokens, []), (tokens, [1]), ([], [])] as [([String], [Float])] {
            #expect(split(tokens, times, a, b) == "2:" + text)
        }
    }
}
