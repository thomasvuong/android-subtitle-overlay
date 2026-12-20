import Foundation
import Testing
@testable import CaptionCore

@Suite final class SubtitleHistoryTests {
    private var h = SubtitleHistory()

    @Test(arguments: [
        (["Hôm nay trời đẹp quá"], "trời đẹp quá anh ơi", "anh ơi"),
        (["Hôm nay trời đẹp quá"], "trời đẹp quá", ""),
        (["Hôm nay trời đẹp quá"], "xin chào", "xin chào"),
        ([""], "xin chào", "xin chào"),
        (["a b c", "d e"], "c d e f", "f"),
        (["a b c", "d e"], "b c, d e.", ""),
        (["a b c", "d e"], "x y", "x y"),
        ([], "x y", "x y"),
        (["Hôm nay trời đẹp."], "TRỜI ĐẸP anh", "anh"),
    ] as [([String], String, String)])
    func liveTextDropsWhatWasSaid(history: [String], live: String, rest: String) {
        #expect(SubtitleHistory.liveRemainder(history, live) == rest)
    }

    private func replace(_ edited: [String], added: Int) {
        h.replaceSession(edited, added: added, keys: edited.indices.map { Int64(100 + $0) })
    }

    /// "label:text" per row.
    private func labelled(_ rows: [SubtitleHistory.Row]) -> [String] {
        rows.map { ($0.label.map { $0.name + ":" } ?? "") + $0.text }
    }

    private var rows: [String] { labelled(h.rows) }
    private var copied: [String] { labelled(h.rowsToCopy) }

    @Test func capKeepsNewest300AndBlankIsIgnored() {
        h.append("   ")
        #expect(h.lines.isEmpty)
        #expect(h.textToCopy == nil)
        for i in 1...305 { h.append("câu \(i)") }
        #expect(h.lines.count == 300)
        #expect(h.lines.first == "câu 6")
        #expect(h.lines.last == "câu 305")
    }

    @Test func startSessionEmptiesTheWindowButKeepsTheOverlap() {
        h.append("cũ một hai", speaker: 5)
        h.setSpeakerNames([5: "Old"])
        h.startSession()
        #expect(h.lines.isEmpty)
        #expect(h.sessionSpeakers.isEmpty)
        #expect(h.liveRemainder("một hai ba") == "ba")
        h.forgetOverlap()
        #expect(h.recentRaw.isEmpty)
    }

    @Test func editingDoesNotBringRecognizedWordsBackAsLiveText() {
        h.append("hôm nay trời đẹp")
        replace(["Hôm nay mưa"], added: 0)
        #expect(h.liveRemainder("trời đẹp quá") == "quá")
    }

    @Test func everyLineShowsItsSpeakerButCopiedTextOnlyTheChanges() {
        h.append("a", speaker: 1)
        h.append("b", speaker: 1)
        #expect(rows == ["Người 1:a", "Người 1:b"])
        #expect(copied == ["a", "b"])
        h.append("c", speaker: 2)
        h.append("d")
        #expect(rows == ["Người 1:a", "Người 1:b", "Người 2:c", "d"])
        #expect(copied == ["Người 1:a", "b", "Người 2:c", "d"])
        h.setSpeakerNames([2: "An"])
        #expect(copied == ["Người 1:a", "b", "An:c", "d"])
        #expect(h.textToCopy == "Người 1:\na\n\nb\n\nAn:\nc\n\nd")
    }

    @Test func editingKeepsSpeakers() {
        for (text, speaker) in [("a", 1), ("b", 2), ("c", 1), ("mới", 2)] { h.append(text, speaker: speaker) }
        replace(["a", "B", "c"], added: 1)
        #expect(rows == ["Người 1:a", "Người 2:B", "Người 1:c", "Người 2:mới"])
        replace(["a", "c"], added: 2)
        #expect(rows == ["Người 1:a", "Người 2:c", "Người 1:c", "Người 2:mới"])
        replace([], added: 1)
        #expect(rows == ["Người 2:mới"])
        #expect(copied == ["mới"])
    }

    @Test func speakerScrolledPastTheCapStillCounts() {
        h.append("a", speaker: 1)
        for i in 0..<SubtitleHistory.maxLines { h.append("c\(i)", speaker: 2) }
        #expect(Array(copied.prefix(2)) == ["Người 2:c0", "c1"])
    }

    @Test func linesFollowTheirCorrectionByKeyAlsoPastTheCapAndAfterAnEdit() {
        h.append("a", speaker: 1, key: 11)
        h.append("b", speaker: 1, key: 12)
        h.append("chưa lưu", speaker: 1)
        h.setSpeakers([12: 2, 0: 9]) // no line has the key 0
        #expect(rows == ["Người 1:a", "Người 2:b", "Người 1:chưa lưu"])
        h.replaceSession(["A", "b"], added: 1, keys: [11, 12])
        h.setSpeakers([11: 3])
        #expect(rows == ["Người 3:A", "Người 2:b", "Người 1:chưa lưu"])
        for i in 0..<SubtitleHistory.maxLines { h.append("c\(i)", speaker: 2, key: Int64(100 + i)) }
        h.setSpeakers([11: 2])
        #expect(h.sessionSpeakers == [1, 2])
    }
}

@Suite struct CaptionEditingTests {

    private func deleteAt(_ text: String, _ position: Int) -> String {
        var units = Array(text.utf16)
        units.removeSubrange(CaptionEditing.sentenceRange(text, at: position))
        return String(decoding: units, as: UTF16.self)
    }

    @Test func splitsOnBlankLines() {
        #expect(CaptionEditing.splitLines("\n một \n\n\nhai ba\r\n  \n") == ["một", "hai ba"])
        #expect(CaptionEditing.splitLines("").isEmpty)
        #expect(CaptionEditing.splitLines("a\u{2028}b") == ["a", "b"])
    }

    @Test func deletesTheSentenceAtTheCursor() {
        let t = "một\n\nhai\n\nba"
        #expect(deleteAt(t, 0) == "hai\n\nba")
        #expect(deleteAt(t, 3) == "hai\n\nba")
        #expect(deleteAt(t, 6) == "một\n\nba")
        #expect(deleteAt(t, t.utf16.count) == "một\n\nhai")
        #expect(deleteAt("một", 1) == "")
        #expect(deleteAt("", 0) == "")
    }

    @Test func rangeOfALineMatchesItsPlaceInTheText() {
        let lines = ["một 😀", "hai", "ba"]
        let units = Array(CaptionEditing.text(lines).utf16)
        for i in lines.indices {
            #expect(String(decoding: units[CaptionEditing.range(of: i, in: lines)], as: UTF16.self) == lines[i])
        }
    }
}
