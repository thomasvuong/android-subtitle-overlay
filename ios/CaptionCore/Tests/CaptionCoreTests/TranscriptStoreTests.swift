import Foundation
import Testing
@testable import CaptionCore

@Suite struct TranscriptStoreTests {
    private let tmp = TempFolder()
    private let store: TranscriptStore
    private let t = at(2026, 12, 19, 8, 0, 0)

    init() {
        store = TranscriptStore(dir: tmp.url, zone: vietnam)
    }

    private func raw(_ id: String) throws -> String { try tmp.text(id + ".txt") }

    private func texts(_ id: String) -> [String] { store.read(id).map(\.text) }

    private func session(_ lines: (String, Int)...) throws -> String {
        let id = try store.create(t)
        for (i, line) in lines.enumerated() { try store.append(id, Int64(i + 1), line.0, speaker: line.1) }
        return id
    }

    private func fiveLines() throws -> String {
        let id = try store.create(t)
        for i in 0..<5 { try store.append(id, t + Int64(i), "câu \(i)") }
        return id
    }

    @Test func roundTripKeepsVietnameseText() throws {
        let start = at(2026, 12, 19, 8, 5, 9)
        let id = try store.create(start)
        #expect(id == "2026-12-19_08-05-09")
        try store.append(id, start + 1000, "Xin chào, tôi là Nguyễn Văn An")
        try store.append(id, start + 5000, "Hôm nay trời đẹp quá")
        #expect(store.read(id).map(\.millis) == [start + 1000, start + 5000])
        #expect(texts(id) == ["Xin chào, tôi là Nguyễn Văn An", "Hôm nay trời đẹp quá"])
        let s = try #require(store.get(id))
        #expect(s.lineCount == 2)
        #expect(s.preview == "Xin chào, tôi là Nguyễn Văn An")
        #expect(s.startMillis == start)
        #expect(s.customName == nil)
        #expect(s.displayName == "19/12/2026 08:05")
    }

    @Test func sameSecondGetsNumberedSuffix() throws {
        #expect(try (0..<3).map { _ in try store.create(t) }
                == ["2026-12-19_08-00-00", "2026-12-19_08-00-00-2", "2026-12-19_08-00-00-3"])
        #expect(store.get("2026-12-19_08-00-00-3")?.startMillis == t)
    }

    @Test func newlinesAndTabsInTextBecomeSpaces() throws {
        let id = try store.create(t)
        try store.append(id, 42, "một\nhai\tba\r\nbốn")
        #expect(try raw(id) == "42\tmột hai ba  bốn\n")
        #expect(store.read(id).count == 1)
    }

    @Test func renameTrimsAndBlankRestoresDateName() throws {
        let id = try store.create(t)
        try store.rename(id, "  Gọi với An\nlúc sáng ")
        #expect(store.get(id)?.customName == "Gọi với An lúc sáng")
        #expect(store.get(id)?.displayName == "Gọi với An lúc sáng")
        try store.rename(id, "   ")
        #expect(store.get(id)?.displayName == "19/12/2026 08:00")
        #expect(!tmp.exists(id + ".name"))
        try store.rename(id, String(repeating: "ế", count: 100))
        #expect(store.get(id)?.customName?.count == 80)
    }

    @Test func deleteRemovesAllFiles() throws {
        let id = try session(("a", 1))
        try store.rename(id, "Tên")
        try store.setSpeakerNames(id, [1], "An")
        try store.delete(id)
        #expect(tmp.contents.isEmpty)
        #expect(store.get(id) == nil)
        #expect(store.list().isEmpty)
        #expect(throws: FileProblem.self) { try store.setSpeakerNames(id, [1], "An") }
        #expect(tmp.contents.isEmpty)
    }

    @Test func listIsNewestFirst() throws {
        let a = try store.create(at(2026, 12, 17, 10, 0, 0))
        let c = try store.create(at(2026, 12, 19, 7, 0, 0))
        let b = try store.create(at(2026, 12, 18, 23, 59, 59))
        #expect(store.list().map(\.id) == [c, b, a])
    }

    @Test func malformedLinesAreSkipped() throws {
        let id = try store.create(t)
        try tmp.write(id + ".txt", "garbage\nabc\tnotanumber\n123\t\n\t77\n5\tgood\n\n9\tfine too\n")
        #expect(texts(id) == ["good", "fine too"])
        #expect(store.read(id).last?.millis == 9)
        #expect(store.get(id)?.lineCount == 2)
    }

    @Test(arguments: ["../evil", "", "2026-12-19_08-05-09/../../x", "2026-12-19_08-05-09.txt", "abc",
                      "2026-12-19_08-05-09-", "2026-12-19_08-05-09\n"])
    func badIdsAreRejected(id: String) {
        #expect(store.read(id).isEmpty)
        #expect(store.get(id) == nil)
        #expect(throws: FileProblem.self) { try store.append(id, 1, "x") }
        #expect(throws: FileProblem.self) { try store.delete(id) }
    }

    @Test func fileWithAnImpossibleDateIsNotListed() throws {
        try tmp.write("2026-13-45_08-05-09.txt", "1\ta\n")
        try tmp.write("2026-12-19_25-05-09.txt", "1\ta\n")
        #expect(store.list().isEmpty)
    }

    @Test func dayLabelUsesCalendarDays() {
        func label(_ day: Int64, _ now: Int64) -> String {
            TranscriptStore.dayLabel(day, now: now, zone: vietnam)
        }
        let now = at(2026, 12, 19, 0, 1, 0), later = at(2026, 12, 25, 9, 0, 0)
        #expect(label(at(2026, 12, 19, 0, 0, 30), now) == "Hôm nay")
        #expect(label(at(2026, 12, 18, 23, 59, 0), now) == "Hôm qua")
        #expect(label(at(2026, 12, 18, 0, 0, 1), at(2026, 12, 19, 23, 59, 0)) == "Hôm qua")
        #expect(label(at(2026, 12, 17, 10, 0, 0), now) == "Thứ Năm, 17/12/2026")
        #expect(label(at(2026, 12, 14, 10, 0, 0), now) == "Thứ Hai, 14/12/2026")
        #expect(label(at(2026, 12, 20, 9, 0, 0), later) == "Chủ Nhật, 20/12/2026")
        #expect(label(at(2026, 12, 19, 9, 0, 0), later) == "Thứ Bảy, 19/12/2026")
    }

    // --- editing ---

    @Test func replaceTailKeepsOlderAndNewerLinesAndTimes() throws {
        let id = try fiveLines()
        // the screen shows lines 1..3, line 4 arrived while editing, line 0 was cleared earlier
        try store.replaceTail(id, original: ["câu 1", "câu 2", "câu 3"], added: 1,
                              edited: ["câu 1", "đã sửa", "câu 3"])
        #expect(texts(id) == ["câu 0", "câu 1", "đã sửa", "câu 3", "câu 4"])
        #expect(store.read(id).map(\.millis) == (0..<5).map { t + $0 })
    }

    @Test func replaceTailCanDeleteAndAddLines() throws {
        let id = try fiveLines()
        try store.replaceTail(id, original: ["câu 3", "câu 4"], added: 0, edited: ["câu 4"])
        #expect(texts(id) == ["câu 0", "câu 1", "câu 2", "câu 4"])
        #expect(store.read(id)[3].millis == t + 4)
        try store.replaceTail(id, original: ["câu 4"], added: 0, edited: ["câu 4", "thêm\ttab"])
        #expect(texts(id) == ["câu 0", "câu 1", "câu 2", "câu 4", "thêm tab"])
        try store.replaceTail(id, original: ["câu 4", "thêm tab"], added: 0, edited: [])
        #expect(store.read(id).count == 3)
    }

    @Test func replaceTailRefusesWhenFileDiffers() throws {
        let id = try fiveLines()
        #expect(throws: FileProblem.self) {
            try store.replaceTail(id, original: ["khác"], added: 0, edited: ["x"])
        }
        #expect(throws: FileProblem.self) {
            try store.replaceTail(id, original: ["câu 4"], added: 9, edited: ["x"])
        }
        #expect(store.read(id).count == 5)
        #expect(texts(id).last == "câu 4")
    }

    @Test func editingKeepsTheSpeakers() throws {
        let id = try session(("a", 1), ("b", 2), ("c", 1), ("d", 3))
        // b changed, d arrived while editing
        try store.replaceTail(id, original: ["a", "b", "c"], added: 1, edited: ["a", "B", "c"])
        #expect(try raw(id) == "1\ta\t1\n2\tB\t2\n3\tc\t1\n4\td\t3\n")
        // a deleted: the rest keep their own speakers
        try store.replaceTail(id, original: ["a", "B", "c", "d"], added: 0, edited: ["B", "c", "d"])
        #expect(try raw(id) == "2\tB\t2\n3\tc\t1\n4\td\t3\n")
    }

    @Test func editingKeepsPinsAndKeysAndNewLinesGetFreeOnes() throws {
        let id = try session(("a", 1), ("b", 2), ("c", 1))
        try store.pinSpeaker(id, 2, 3)
        // x put before a
        #expect(try store.replaceTail(id, original: ["a", "b"], added: 1, edited: ["x", "a", "b"]) == [4, 1, 2])
        #expect(try raw(id) == "4\tx\t1\n1\ta\t1\n2\tb\t3!\n3\tc\t1\n")
        try store.replaceTail(id, original: ["b", "c"], added: 0, edited: ["B", "c"])
        #expect(try raw(id) == "4\tx\t1\n1\ta\t1\n2\tB\t3!\n3\tc\t1\n")
        #expect(try store.append(id, 3, "d") == 5)
    }

    @Test func editWorksWhenSpeakersChangedMeanwhile() throws {
        let id = try session(("a", 1), ("b", 1))
        _ = try store.setSpeakers(id, [2: 2])
        try store.replaceTail(id, original: ["a", "b"], added: 0, edited: ["A", "b"])
        #expect(try raw(id) == "1\tA\t1\n2\tb\t2\n")
    }

    // --- speakers ---

    @Test func speakerColumnIsWrittenOnlyWhenKnown() throws {
        let id = try session(("a", 0), ("b\t7", 2))
        #expect(try raw(id) == "1\ta\n2\tb 7\t2\n")
        #expect(texts(id) == ["a", "b 7"])
        #expect(store.read(id).map(\.speaker) == [0, 2])
    }

    @Test func oldFilesReadUnchanged() throws {
        let id = try store.create(t)
        try tmp.write(id + ".txt", "5\tcó 3\n6\t12\n7\tlạ\tchữ\n8\t\t2\n")
        #expect(texts(id) == ["có 3", "12", "lạ\tchữ"])
        #expect(store.read(id).map(\.speaker) == [0, 0, 0])
        #expect(store.speakerNames(id).isEmpty)
    }

    @Test func speakerNamesAreSavedCleanedAndReset() throws {
        let id = try store.create(t)
        try store.setSpeakerNames(id, [2], " Chị\tLan\n")
        try store.setSpeakerNames(id, [1, 3], "An")
        #expect(store.speakerNames(id) == [1: "An", 2: "Chị Lan", 3: "An"])
        #expect(try tmp.text(id + ".speakers") == "1\tAn\n2\tChị Lan\n3\tAn\n")
        try store.setSpeakerNames(id, [2], "  ")
        #expect(store.speakerNames(id) == [1: "An", 3: "An"])
        try store.setSpeakerNames(id, [1, 3], "")
        #expect(tmp.contents == [id + ".txt"])
        try store.setSpeakerNames(id, [1], String(repeating: "ế", count: 50))
        #expect(store.speakerNames(id)[1]?.count == 40)
    }

    @Test func damagedSpeakerNamesAreSkippedAndBadNumbersRefused() throws {
        let id = try store.create(t)
        try tmp.write(id + ".speakers", "rác\nx\tA\n0\tB\n2\tBình\n3\t \n")
        #expect(store.speakerNames(id) == [2: "Bình"])
        #expect(throws: FileProblem.self) { try store.setSpeakerNames(id, [0], "A") }
        #expect(store.speakerNames(id) == [2: "Bình"])
    }

    @Test func everyLineGetsItsOwnTime() throws {
        let id = try store.create(t)
        #expect(try store.append(id, 50, "a", speaker: 1) == 50)
        #expect(try store.append(id, 50, "b", speaker: 2) == 51)
        #expect(try store.append(id, 40, "c", speaker: 2) == 52) // the clock was set back
        let other = TranscriptStore(dir: tmp.url, zone: vietnam) // asks the file, not only memory
        #expect(try other.append(id, 50, "d") == 53)
        #expect(other.read(id).map(\.millis) == [50, 51, 52, 53])
        try other.delete(id)
        #expect(try other.append(other.create(t), 7, "x") == 7)
    }

    @Test func equalTimesOfOlderVersionsAreToldApart() throws {
        let id = try store.create(t)
        try tmp.write(id + ".txt", "5\ta\n5\tb\n6\tc\n")
        #expect(store.read(id).map(\.millis) == [5, 6, 7])
        try store.pinSpeaker(id, 6, 3)
        #expect(try raw(id) == "5\ta\n6\tb\t3!\n7\tc\n")
    }

    @Test func speakersChangeExceptWhereTheUserSaidWho() throws {
        let id = try session(("a", 1), ("b", 1), ("c", 0))
        try store.pinSpeaker(id, 2, 4)
        let wanted: [Int64: Int] = [1: 2, 2: 2, 3: 2, 4: 2] // line 4 does not exist
        #expect(try store.setSpeakers(id, wanted) == [1: 2, 3: 2])
        #expect(try raw(id) == "1\ta\t2\n2\tb\t4!\n3\tc\t2\n")
        #expect(try store.setSpeakers(id, wanted).isEmpty) // nothing left to change
        #expect(store.read(id).map(\.pinned) == [false, true, false])
        try store.pinSpeaker(id, 2, 1) // the user may change their mind
        #expect(store.read(id)[1].speaker == 1)
        #expect(!tmp.exists(id + ".txt.tmp"))
        #expect(throws: FileProblem.self) { try store.pinSpeaker(id, 99, 1) }
        #expect(store.read(id).count == 3)
    }

    @Test func aFileWithWindowsLineEndsAndAccentsAfterTabsIsRead() throws {
        let id = try store.create(t)
        try tmp.write(id + ".txt", "1\ta\t1\r\n2\t\u{301}b\t2\r\n")
        #expect(texts(id) == ["a", "\u{301}b"])
        #expect(store.read(id).map(\.speaker) == [1, 2])
    }
}
