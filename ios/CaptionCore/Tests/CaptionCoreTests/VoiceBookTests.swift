import Foundation
import Testing
@testable import CaptionCore

@Suite struct VoiceBookTests {
    private let tmp = TempFolder()

    private func book(dim: Int = 2) -> VoiceBook { VoiceBook(file: tmp.file("voices.txt"), dim: dim) }

    @Test func survivesANewInstanceWithAVietnameseName() throws {
        try book().remember("Bố", session: "s1", [1, 0])
        #expect(book().names() == ["Bố"])
        #expect(book().has("Bố", session: "s1"))
    }

    @Test func replacingInTheSameSessionKeepsThePlace() throws {
        let b = book()
        try b.remember("A", session: "s1", [1, 0])
        try b.remember("B", session: "s1", [0, 1])
        try b.remember("A", session: "s1", [2, 0])
        #expect(b.names() == ["A", "B"])
        #expect(try b.sums()["A"] == [2, 0])
    }

    @Test func sixthSessionDropsTheOldest() throws {
        let b = book()
        for i in 1...6 { try b.remember("X", session: "s\(i)", [1, 0]) }
        #expect(!b.has("X", session: "s1"))
        #expect(b.has("X", session: "s2") && b.has("X", session: "s6"))
        #expect(!book().has("X", session: "s1"))
    }

    @Test func forgettingTheLastSampleRemovesThePerson() throws {
        let b = book()
        try b.remember("A", session: "s1", [1, 0])
        try b.forget("A", session: "s1")
        #expect(b.names().isEmpty)
        #expect(!tmp.exists("voices.txt"))
    }

    @Test func renameMergesAndAddsSumsOfTheSameSession() throws {
        let b = book()
        try b.remember("A", session: "s1", [1, 0])
        try b.remember("B", session: "s1", [0, 1])
        try b.remember("B", session: "s2", [1, 1])
        try b.rename("A", to: "B")
        #expect(b.names() == ["B"])
        #expect(b.has("B", session: "s1") && b.has("B", session: "s2"))
        let known = b.known()
        #expect(known.map(\.name) == ["B"])
        #expect(close(known[0].voice[0], 0.7071) && close(known[0].voice[1], 0.7071))
    }

    @Test func renameKeepsThePlace() throws {
        let b = book()
        try b.remember("A", session: "s1", [1, 0])
        try b.remember("B", session: "s1", [0, 1])
        try b.rename("A", to: "C")
        #expect(b.names() == ["C", "B"])
    }

    @Test func blankNamesAndUnusableVoicesAreIgnored() throws {
        let b = book()
        try b.remember("  ", session: "s1", [1, 0])
        try b.remember("A", session: "s1", [1])
        try b.remember("A", session: "s1", [0, 0])
        #expect(b.names().isEmpty)
    }

    @Test func damagedLineCostsOnlyItself() throws {
        try book().remember("A", session: "s1", [1, 0])
        try tmp.write("voices.txt", tmp.text("voices.txt") + "B\ts2\tnotbase64!!!\n")
        #expect(book().names() == ["A"])
    }

    @Test func voicesOfAnotherLengthOrKindAreIgnoredAndReplaced() throws {
        try book().remember("A", session: "s1", [1, 0])
        #expect(book(dim: 3).names().isEmpty)
        let text = try tmp.text("voices.txt")
        #expect(text == "voices-v2\t2\nA\ts1\tAACAPwAAAAA\n") // as Android writes it
        try tmp.write("voices.txt", text.replacingOccurrences(of: "voices-v2", with: "voices-v1"))
        let b = book()
        #expect(b.names().isEmpty)
        try b.remember("B", session: "s2", [0, 1])
        #expect(book().names() == ["B"])
    }

    @Test func failedWriteThrowsAndLeavesTheState() throws {
        try tmp.write("blocker", "")
        let b = VoiceBook(file: tmp.file("blocker/voices.txt"), dim: 2)
        #expect(throws: (any Error).self) { try b.remember("A", session: "s1", [1, 0]) }
        #expect(b.names().isEmpty)
    }

    @Test func clearDeletesTheFile() throws {
        let b = book()
        try b.remember("A", session: "s1", [1, 0])
        #expect(tmp.exists("voices.txt"))
        try b.clear()
        #expect(!tmp.exists("voices.txt"))
        #expect(b.names().isEmpty)
    }

    @Test func oneLongConversationCountsAtMostThirty() throws {
        let b = book()
        try b.remember("X", session: "s1", [60, 0])
        try b.remember("X", session: "s2", [0, 30])
        let voice = b.known()[0].voice
        #expect(close(voice[0], 0.7071) && close(voice[1], 0.7071))
    }
}

@Suite struct LineVoicesTests {
    private let tmp = TempFolder()

    private func lines(dim: Int = 2) -> LineVoices { LineVoices(file: tmp.file("t/s.voices"), dim: dim) }

    @Test func rowsAreAddedUnderOneHeader() throws {
        #expect(try lines().read().isEmpty)
        try lines().append([:])
        #expect(!tmp.exists("t/s.voices"))
        try lines().append([5: VoiceSum(sum: [1, 2], seconds: 1.5)])
        try lines().append([9: VoiceSum(sum: [3, 0], seconds: 4)])
        // as Android writes it
        #expect(try tmp.text("t/s.voices") == "lines-v1\t2\n5\t1.5\tAACAPwAAAEA\n9\t4.0\tAABAQAAAAAA\n")
        let read = try lines().read()
        #expect(read.keys.sorted() == [5, 9])
        #expect(read[5]?.sum == [1, 2])
        #expect(read[5]?.seconds == 1.5)
    }

    @Test func damagedRowsAndOtherFormatsAreIgnored() throws {
        try lines().append([5: VoiceSum(sum: [1, 2], seconds: 1)])
        try tmp.write("t/s.voices", tmp.text("t/s.voices") + "x\t1\tAAAA\n7\t1\t%%%\n8\t2")
        #expect(try lines().read().keys.sorted() == [5])
        #expect(try lines(dim: 3).read().isEmpty)
        try tmp.write("t/s.voices", "voices-v1\t2\n1\t-\tAACAPwAAAAA\n")
        #expect(try lines().read().isEmpty)
    }
}
