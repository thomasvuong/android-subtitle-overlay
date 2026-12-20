import Foundation
import Testing
@testable import CaptionCore

private func line(_ minute: Int64, _ text: String, _ speaker: Int) -> TranscriptStore.Line {
    TranscriptStore.Line(minute * 60_000, text, speaker)
}

@Suite struct SpeakerLabelsTests {

    /// Labels in shared text.
    private func shownLabels(_ names: [Int: String] = [:], _ speakers: Int...) -> [String] {
        SpeakerLabels.whereChanged(speakers, names).map { $0?.name ?? "-" }
    }

    @Test func onePersonHasNoLabelsUnlessNamed() {
        #expect(shownLabels([:], 1, 1) == ["-", "-"])
        #expect(shownLabels([:], 0, 1) == ["-", "-"]) // unknown is not a second person
        #expect(shownLabels().isEmpty)
        #expect(shownLabels([1: "An"], 1, 1) == ["An", "-"])
    }

    @Test func labelOnlyWhereTheSpeakerChanges() {
        #expect(shownLabels([:], 1, 1, 2, 1) == ["Người 1", "-", "Người 2", "Người 1"])
        #expect(shownLabels([:], 0, 1, 0, 1, 2) == ["-", "Người 1", "-", "Người 1", "Người 2"])
    }

    @Test func sameNameMergesLinesAndColour() {
        let names = [1: "An", 3: "An"]
        #expect(shownLabels(names, 1, 3, 2, 3) == ["An", "-", "Người 2", "An"])
        #expect(SpeakerLabels.of(1, names)?.color == SpeakerLabels.of(3, names)?.color)
        #expect(SpeakerLabels.of(3, [:])?.color != SpeakerLabels.of(3, names)?.color)
    }

    @Test func mergedPeopleAreRenamedTogether() {
        let names = [1: "An", 3: "An", 4: "Bình"]
        #expect(SpeakerLabels.sameName(3, [1, 2, 3, 4], names) == [1, 3])
        #expect(SpeakerLabels.sameName(2, [0, 1, 2, 3], names) == [2])
    }

    @Test func eightSpeakersHaveEightColoursNoneTheLiveBlue() {
        let colors = Set((1...8).compactMap { SpeakerLabels.of($0, [:])?.color })
        #expect(colors.count == 8)
        #expect(!colors.contains(0x64B5F6))
        #expect(SpeakerLabels.of(0, [:]) == nil)
    }

    @Test func peopleAreListedWithTheirSentences() {
        let people = SpeakerLabels.people([0, 2, 1, 2, 3, 2], [1: "An", 3: "An"])
        #expect(people.map(\.label.name) == ["An", "Người 2"])
        #expect(people.map(\.sentences) == [2, 3])
        #expect(SpeakerLabels.people([0, 0], [:]).isEmpty)
    }

    @Test func everySavedLineIsLabelledAlsoForOnePerson() {
        let labels = SpeakerLabels.forLines([line(1, "a", 1), line(2, "b", 1), line(3, "c", 0), line(4, "d", 2)],
                                            [2: "An"], unknown: "Chưa rõ ai")
        #expect(labels.map { "\($0.line / 60_000):\($0.speaker):\($0.name)" }
                == ["1:1:Người 1", "2:1:Người 1", "3:0:Chưa rõ ai", "4:2:An"])
    }

    @Test func sharedText() {
        let utc = TimeZone(identifier: "UTC")!
        #expect(TranscriptText.format(title: "Tên", startMillis: 0, lines: [line(1, "a", 1), line(2, "b", 1)],
                                      names: [:], zone: utc)
                == "Tên\n01/01/1970 00:00\n\n00:01  a\n00:02  b\n")
        #expect(TranscriptText.format(title: "Tên", startMillis: 0,
                                      lines: [line(1, "a", 1), line(2, "b", 1), line(3, "c", 2)],
                                      names: [1: "An"], zone: utc)
                == "Tên\n01/01/1970 00:00\n\nAn:\n00:01  a\n00:02  b\n\nNgười 2:\n00:03  c\n")
    }

    @Test func fileNameIsSafeAndKeepsVietnamese() {
        #expect(ShareFileName.of("19/12/2026 08:05") == "19-12-2026 08-05.txt")
        #expect(ShareFileName.of("Gọi với Ấn Độ") == "Gọi với Ấn Độ.txt")
        #expect(ShareFileName.of("a\\b*c?\"<>|\t\u{7}d") == "a-b c d.txt")
        #expect(ShareFileName.of("..etc/passwd") == "etc-passwd.txt")
        #expect(ShareFileName.of(" . ten. . ") == "ten.txt")
        #expect(ShareFileName.of("a\u{202E}txt.exe").replacingOccurrences(of: " ", with: "") == "atxt.exe.txt")
    }

    @Test func fileNameIsNeverBlankOrTooLong() {
        for blank in ["", "  ...  ", "???"] { #expect(ShareFileName.of(blank) == "Phu de.txt") }
        let long = String(repeating: "ế", count: 100)
        #expect(ShareFileName.of(long).utf16.count == 84) // 80 + ".txt"
        // 79 letters, then an emoji of two units that would be cut in half
        #expect(ShareFileName.of(long.prefix(79) + "😀x") == long.prefix(79) + ".txt")
    }
}
