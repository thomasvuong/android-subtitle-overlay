import Foundation
import Testing
@testable import CaptionCore

private struct Talk {
    var voices: [[Float]] = []
    var sentences: [Int] = []
    private var sentence = 0

    mutating func say(_ voice: [Float], _ pieces: Int) {
        sentence += 1
        for _ in 0..<pieces { add(voice) }
    }

    mutating func add(_ voice: [Float]) {
        voices.append(voice)
        sentences.append(sentence)
    }

    func label() -> [Int] {
        VoiceClusters.label(voices, [Float](repeating: 0.5, count: voices.count), sentences)
    }
}

@Suite final class VoiceClustersTests {
    private var talk = Talk()

    @Test func nothingGivesNothing() {
        #expect(talk.label().isEmpty)
    }

    @Test func littleSpeechIsOnePersonWhateverItSoundsLike() {
        talk.say(Voices.axis(0), 2)
        talk.say(Voices.axis(1), 1)
        #expect(talk.label() == [0, 0, 0])
    }

    @Test func secondPersonNeedsFourAndAHalfSeconds() {
        talk.say(Voices.axis(0), 10)
        talk.say(Voices.axis(1), 8) // 4.0 s
        #expect(talk.label()[17] == 0)
        talk.add(Voices.axis(1)) // 4.5 s
        #expect(talk.label() == [Int](repeating: 0, count: 10) + [Int](repeating: 1, count: 9))
    }

    @Test func numberedByFirstAppearanceNotBySize() {
        talk.say(Voices.axis(5), 9)
        talk.say(Voices.axis(2), 30)
        let l = talk.label()
        #expect(l[0] == 0)
        #expect(l[20] == 1)
    }

    @Test(arguments: [(81.4, 0), (82.6, 1)]) // cos 0.1495 and 0.1288
    func groupsJoinFromTheMeasuredSimilarityOn(degrees: Double, last: Int) {
        talk.say(Voices.at(0), 10)
        talk.say(Voices.at(degrees), 10)
        #expect(talk.label()[19] == last)
    }

    @Test func doubtfulPieceInsideASentenceStaysButAloneItChanges() throws {
        let nearerToB = try #require(VoiceMean.normalise([0.66, 0.75] + [Float](repeating: 0, count: 10)))
        talk.say(Voices.axis(0), 10)
        talk.say(Voices.axis(1), 10)
        talk.say(Voices.axis(0), 1)
        talk.add(nearerToB)
        talk.add(Voices.axis(0))
        talk.say(nearerToB, 1)
        #expect(Array(talk.label()[20..<24]) == [0, 0, 0, 1])
    }

    @Test func clearChangeInsideASentenceIsFound() {
        talk.say(Voices.axis(0), 5)
        for _ in 0..<9 { talk.add(Voices.axis(1)) }
        for _ in 0..<4 { talk.add(Voices.axis(0)) }
        #expect(talk.label() == [0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0])
    }

    @Test func neverMoreThanEightPeople() {
        for p in 0..<10 { talk.say(Voices.axis(p), 20 - p) }
        #expect(talk.label().max() == 7)
    }

    @Test(.timeLimit(.minutes(1))) func fiveMinutesOfSixPeopleAreSorted() throws {
        var dice = Dice(7)
        for s in 0..<60 {
            talk.say([], 0)
            for _ in 0..<10 {
                var v = (0..<192).map { _ in Float(0.1 * (dice.next() - 0.5)) }
                v[s % 6] += 1
                talk.add(try #require(VoiceMean.normalise(v)))
            }
        }
        #expect(talk.label() == (0..<600).map { $0 / 10 % 6 })
    }
}

@Suite final class VoiceRegroupTests {
    private enum Person: Int { case a, b, c }
    private var voices: [Int64: VoiceSum] = [:]
    private var all: Set<Int64> = []

    /// Line of a person, blurred by a sound of its own: cosine 0.8 with the pure voice.
    private func line(_ key: Int64, _ person: Person, _ seconds: Float) {
        var v = [Float](repeating: 0, count: 16)
        v[person.rawValue] = 0.8 * seconds
        v[3 + Int(key)] = 0.6 * seconds
        voices[key] = VoiceSum(sum: v, seconds: seconds)
        all.insert(key)
    }

    /// All lines that are not the target's belong to the person who lost one.
    private func similar(_ target: Set<Int64>, pinned: Set<Int64> = []) -> [Int64] {
        VoiceRegroup.similar(voices, target: target, rest: all.subtracting(target), pinned: pinned).sorted()
    }

    private func twoPeople() {
        for (key, person, seconds) in [(1, .a, 4), (2, .b, 3), (3, .a, 2), (4, .b, 0.5), (5, .a, 3), (6, .b, 2)]
            as [(Int64, Person, Float)] { line(key, person, seconds) }
    }

    @Test func shortLineFindsItsPersonAmongTwoTakenForOne() {
        twoPeople()
        #expect(similar([4], pinned: [4]) == [2, 6])
        #expect(similar([1]) == [3, 5])
    }

    @Test func pinnedLinesNeverMove() {
        twoPeople()
        #expect(similar([4], pinned: [2, 4]) == [6])
    }

    @Test func severalLinesOfTheTargetCountAsOne() {
        twoPeople()
        #expect(similar([2, 4]) == [6])
    }

    @Test func onePersonAndTheForeignLineMoveNothing() {
        for k in 1...5 { line(Int64(k), .a, Float(k)) }
        line(6, .b, 1)
        #expect(similar([6]).isEmpty)
    }

    @Test func linesOfOneVoiceStayTogether() {
        for k in 1...6 { line(Int64(k), .a, 2) } // halves: cosine 0.84
        #expect(similar([3]).isEmpty)
    }

    @Test func onlyThePersonOfTheLineMovesAmongThree() {
        for k in 1...9 { line(Int64(k), Person(rawValue: k % 3)!, 1 + Float(k) / 4) }
        #expect(similar([1]) == [4, 7])
        #expect(similar([5]) == [2, 8])
        #expect(similar([9]) == [3, 6])
    }

    @Test func withoutVoicesOrWithTwoLinesNothingMoves() {
        line(1, .a, 2)
        line(2, .b, 2)
        #expect(similar([1]).isEmpty)
        line(3, .a, 2)
        #expect(similar([1]) == [3])
        #expect(similar([8]).isEmpty) // the target was never heard
        #expect(VoiceRegroup.similar([:], target: [1], rest: [2, 3], pinned: []).isEmpty)
    }

    @Test func linesWithoutVoiceAreLeftOut() {
        twoPeople()
        all.insert(7)
        #expect(similar([4]) == [2, 6])
    }
}
