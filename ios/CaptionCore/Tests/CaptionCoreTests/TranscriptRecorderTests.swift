import Foundation
import Testing
@testable import CaptionCore

private final class FakeVoices: SessionVoices {
    var known: [Int: String] = [:]
    var calls: [String] = []
    var savedTurns: [Int] = []
    var used: Set<Int> = []
    var broken = false

    func recognised() -> [Int: String] { known }
    func numbers() -> Set<Int> { used }

    func save(_ id: String, turnOfLine: [Int64: Int]) {
        calls.append("save " + id)
        savedTurns += turnOfLine.values.sorted()
    }

    func assigned(_ turns: [Int], to speaker: Int, byHand: Bool) {
        calls.append("assigned \(turns)\(speaker)\(byHand)")
    }

    func corrected(_ id: String, savedLines: [Int64: Int]?, from: Int, to: Int, names: [Int: String]) -> Bool {
        calls.append("corrected \(savedLines.map(shown) ?? "nil")\(from)\(to)\(shown(names))")
        return true
    }

    func similar(_ id: String, lines: [TranscriptStore.Line], from: Set<Int>, to: Set<Int>) -> Set<Int64> {
        calls.append("similar \(lines.count)\(from.sorted())\(to.sorted())")
        return [1]
    }

    func named(_ id: String, savedLines: [Int64: Int]?, numbers: [Int], before: [Int: String],
               after: [Int: String]) throws -> Bool {
        if broken { throw FileProblem("voice") }
        calls.append("named \(savedLines == nil)\(numbers)\(shown(before))\(shown(after))")
        return true
    }

    func finished(_ id: String, names: [Int: String]) {
        calls.append("finished \(id)\(shown(names))")
    }
}

private final class Sink: RecorderSink {
    var errors = 0, ignored = 0
    var saved: [TranscriptStore.Session] = []

    func onError(_ error: Error) { errors += 1 }
    func onIgnored(_ reason: String) { ignored += 1 }
    func onSaved(_ session: TranscriptStore.Session) { saved.append(session) }
}

private final class Clock {
    var now = at(2026, 12, 19, 9, 0, 0)
}

@Suite struct TranscriptRecorderTests {
    private let tmp = TempFolder()
    private let store: TranscriptStore
    private let sink = Sink()
    private let clock = Clock()
    private let recorder: TranscriptRecorder

    init() {
        store = TranscriptStore(dir: tmp.url, zone: vietnam)
        recorder = TranscriptRecorder(store: store, sink: sink, clock: { [clock] in clock.now })
    }

    private var id: String { recorder.currentId ?? "" }

    private func speakers(_ id: String) -> [Int] { store.read(id).map(\.speaker) }

    private func begin(_ known: [Int: String] = [:]) -> FakeVoices {
        let v = FakeVoices()
        v.known = known
        recorder.voices = v
        recorder.begin()
        return v
    }

    /// On screen and in the file.
    private func hasNames(_ names: [Int: String]) -> Bool {
        recorder.speakerNames == names && store.speakerNames(id) == names
    }

    // --- sessions ---

    @Test func silentSessionLeavesNoFile() {
        recorder.begin()
        recorder.onSentence("   ")
        recorder.finish()
        #expect(store.list().isEmpty)
        #expect(sink.saved.isEmpty)
    }

    @Test func fileIsCreatedOnFirstSentenceWithSessionStartId() {
        recorder.begin()
        clock.now += 40_000
        #expect(store.list().isEmpty)
        recorder.onSentence("Xin chào")
        #expect(store.list().map(\.id) == ["2026-12-19_09-00-00"])
        #expect(store.read(id)[0].millis == clock.now)
    }

    @Test func pendingNameIsAppliedWhenFileAppears() throws {
        recorder.begin()
        try recorder.setName("  Gọi với An ")
        #expect(recorder.currentName == "Gọi với An")
        #expect(store.list().isEmpty)
        recorder.onSentence("Alô")
        #expect(store.list()[0].customName == "Gọi với An")
        try recorder.setName("Bác sĩ")
        #expect(store.list()[0].customName == "Bác sĩ")
        #expect(recorder.currentName == "Bác sĩ")
    }

    @Test func twoSessionsMakeTwoFilesAndNameDoesNotLeak() throws {
        recorder.begin()
        try recorder.setName("Một")
        recorder.onSentence("a")
        recorder.finish()
        clock.now = at(2026, 12, 19, 10, 0, 0)
        recorder.begin()
        recorder.onSentence("b")
        recorder.finish()
        #expect(store.list().map(\.id) == ["2026-12-19_10-00-00", "2026-12-19_09-00-00"])
        #expect(store.list().map(\.customName) == [nil, "Một"])
    }

    @Test func sentenceAfterFinishIsIgnored() {
        recorder.begin()
        recorder.onSentence("a")
        recorder.finish()
        recorder.onSentence("late")
        #expect(store.list().map(\.lineCount) == [1])
        #expect(sink.ignored == 1)
    }

    @Test func deletingCurrentFileStartsANewOneOnNextSentence() throws {
        recorder.begin()
        recorder.onSentence("a", speaker: 1)
        try recorder.setSpeakerNames([1], "An")
        let first = id
        try store.delete(first)
        recorder.onDeleted(first)
        recorder.onSentence("b", speaker: 1)
        #expect(store.list().map(\.preview) == ["b"])
        #expect(store.speakerNames(id) == [1: "An"])
    }

    @Test func errorIsReportedOncePerSession() throws {
        try tmp.write("blocker", "")
        let blocked = TranscriptRecorder(store: TranscriptStore(dir: tmp.file("blocker")), sink: sink)
        blocked.begin()
        blocked.onSentence("a")
        blocked.onSentence("b")
        #expect(sink.errors == 1)
        blocked.finish()
        blocked.begin()
        blocked.onSentence("c")
        #expect(sink.errors == 2)
    }

    @Test func typedTextCreatesTheSessionFileAndSpeechContinuesInIt() throws {
        recorder.begin()
        _ = try recorder.addTyped(["gõ một", "gõ hai"])
        recorder.onSentence("nói ba")
        #expect(store.list().map(\.lineCount) == [3])
        #expect(store.list()[0].id == id)
    }

    @Test func typedTextAfterTheSessionEndedIsStillSaved() throws {
        recorder.begin()
        recorder.finish()
        _ = try recorder.addTyped(["gõ"])
        #expect(store.list().count == 1)
        #expect(recorder.currentId == nil)
    }

    @Test func finishAnnouncesTheSavedSession() {
        recorder.begin()
        recorder.onSentence("a")
        recorder.onSentence("b")
        recorder.finish()
        #expect(sink.saved.map(\.lineCount) == [2])
    }

    @Test func startNewOpensASecondFileWithOnlyNewSentences() throws {
        recorder.begin()
        let number = recorder.sessionNumber
        recorder.startNew() // nothing said yet
        #expect(recorder.sessionNumber == number)
        #expect(sink.saved.isEmpty)
        recorder.onSentence("a", speaker: 1)
        try recorder.setSpeakerNames([1], "An")
        let first = id
        clock.now += 5000
        recorder.startNew()
        #expect(recorder.currentId == nil)
        #expect(sink.saved.map(\.lineCount) == [1])
        clock.now += 1000
        recorder.onSentence("b", speaker: 1)
        #expect(store.list().map(\.id) == [id, first]) // newest first
        #expect(store.list().map(\.preview) == ["b", "a"])
        #expect(store.speakerNames(id) == [1: "An"])
        #expect(recorder.sessionNumber == number + 1)
    }

    @Test func longSilenceOpensANewFile() {
        recorder.begin()
        recorder.onSentence("a")
        clock.now += TranscriptRecorder.newFileAfterMillis
        recorder.onSentence("b")
        #expect(store.list().count == 2)
        clock.now += TranscriptRecorder.newFileAfterMillis - 1000
        recorder.onSentence("c")
        #expect(store.list().count == 2)
    }

    // --- names ---

    @Test func speakerNameGivenBeforeTheFileExistsIsSavedWithIt() throws {
        recorder.begin()
        try recorder.setSpeakerNames([2], " An ")
        #expect(recorder.speakerNames == [2: "An"])
        #expect(store.list().isEmpty)
        recorder.onSentence("Alô", speaker: 2)
        #expect(hasNames([2: "An"]))
        #expect(speakers(id) == [2])
        try recorder.setSpeakerNames([2], "")
        #expect(hasNames([:]))
    }

    @Test func speakerNamesDoNotLeakIntoTheNextSession() throws {
        recorder.begin()
        recorder.onSentence("a", speaker: 1)
        let first = id
        try recorder.setSpeakerNames([1], "An")
        recorder.finish()
        #expect(recorder.speakerNames == [1: "An"]) // still on screen
        clock.now += 3_600_000
        recorder.begin()
        recorder.onSentence("b", speaker: 1)
        #expect(hasNames([:]))
        // renaming in the saved screen: the old session leaves the running one alone
        try recorder.setSpeakerNames(in: first, [1], "Bình")
        #expect(store.speakerNames(first) == [1: "Bình"])
        #expect(hasNames([:]))
        try recorder.setSpeakerNames(in: id, [1], "Cúc")
        #expect(hasNames([1: "Cúc"]))
    }

    @Test func failedRenameChangesNothing() throws {
        recorder.begin()
        recorder.onSentence("a", speaker: 1)
        try store.delete(id) // behind the recorder's back
        #expect(throws: FileProblem.self) { try recorder.setSpeakerNames([1], "An") }
        #expect(recorder.speakerNames.isEmpty)
    }

    @Test func failedVoiceMemoryDoesNotUndoTheRename() throws {
        let v = begin()
        recorder.onSentence("a", speaker: 1)
        v.broken = true
        #expect(try !recorder.setSpeakerNames([1], "An"))
        #expect(recorder.speakerNames == [1: "An"])
        #expect(sink.errors == 1)
    }

    @Test func renamingASavedSessionTellsBothNameSets() throws {
        let v = begin()
        recorder.onSentence("a", speaker: 1)
        let first = id
        recorder.finish()
        v.calls = []
        #expect(try recorder.setSpeakerNames(in: first, [1], "An"))
        #expect(try recorder.setSpeakerNames(in: first, [1], "B"))
        #expect(v.calls == ["named false[1]{}{1=An}", "named false[1]{1=An}{1=B}"])
    }

    @Test func recognisedNameMovesToTheRightSpeaker() throws {
        let v = begin([1: "Lan"])
        recorder.onSentence("a", speaker: 1)
        #expect(hasNames([1: "Lan"]))
        v.known[2] = "Lan"
        recorder.onSentence("b", speaker: 2)
        #expect(hasNames([1: "Lan", 2: "Lan"])) // one person may have two numbers
        v.known[1] = nil
        recorder.onSentence("c", speaker: 2)
        #expect(hasNames([2: "Lan"]))
        #expect(try tmp.text(id + ".speakers") == "2\tLan\n")
        v.known[2] = "Hoa"
        recorder.onSentence("d") // also when nobody is known to say this one
        #expect(hasNames([2: "Hoa"]))
        v.known = [:]
        recorder.onSentence("e", speaker: 1, turn: 5, relabels: [1: 2])
        #expect(hasNames([:]))
    }

    @Test func namesOfTheUserAreNotTouchedByVoices() throws {
        let v = begin([1: "Lan"])
        recorder.onSentence("a", speaker: 1)
        try recorder.setSpeakerNames([1], "Cúc")
        try recorder.setSpeakerNames([2], "Lan") // typed, so it stays without a similar voice
        recorder.onSentence("b", speaker: 2)
        #expect(hasNames([1: "Cúc", 2: "Lan"]))
        v.known = [:]
        recorder.onSentence("c", speaker: 1)
        #expect(hasNames([1: "Cúc", 2: "Lan"]))
        v.known[1] = "Lan"
        try recorder.setSpeakerNames([1], "")
        recorder.onSentence("d", speaker: 1)
        #expect(hasNames([2: "Lan"]))
    }

    @Test func recognisedNamesGoOnInANewFileAndStillFollowTheVoice() throws {
        let v = begin([1: "Lan"])
        recorder.onSentence("a", speaker: 1)
        let first = id
        clock.now += 5000
        recorder.startNew()
        recorder.onSentence("b", speaker: 1)
        #expect(hasNames([1: "Lan"]))
        clock.now += TranscriptRecorder.newFileAfterMillis
        v.known = [2: "Lan"]
        recorder.onSentence("c", speaker: 2)
        #expect(hasNames([2: "Lan"]))
        #expect(store.list().count == 3)
        #expect(store.speakerNames(first) == [1: "Lan"])
        try recorder.setSpeakerNames([2], "")
        clock.now += 5000
        recorder.startNew()
        recorder.onSentence("d", speaker: 2)
        #expect(hasNames([:])) // the numbers still mean the same people
        recorder.finish()
        clock.now += 5000
        recorder.begin()
        recorder.onSentence("e", speaker: 2)
        #expect(hasNames([2: "Lan"])) // other people now
    }

    @Test func namesAreWrittenOnlyWhenTheyChange() throws {
        let v = begin([1: "Lan"])
        recorder.onSentence("a", speaker: 1)
        let path = tmp.file(id + ".speakers").path
        let old = Date(timeIntervalSince1970: 1000)
        func date() throws -> Date? {
            try FileManager.default.attributesOfItem(atPath: path)[.modificationDate] as? Date
        }
        try FileManager.default.setAttributes([.modificationDate: old], ofItemAtPath: path)
        recorder.onSentence("b", speaker: 1)
        recorder.onSentence("c", speaker: 2)
        #expect(try date() == old)
        v.known[2] = "Hoa"
        recorder.onSentence("d", speaker: 2)
        #expect(try date() ?? old > old)
    }

    // --- voices ---

    @Test func voicesAreSavedForNewSpeakersAndNowAndThen() {
        let v = begin()
        recorder.onSentence("a", speaker: 1)
        recorder.onSentence("b", speaker: 1)
        #expect(v.calls.count == 1)
        recorder.onSentence("c", speaker: 2)
        #expect(v.calls.count == 2)
        clock.now += TranscriptRecorder.voiceSaveMillis
        recorder.onSentence("d", speaker: 1)
        #expect(v.calls.count == 3)
        let first = id
        recorder.startNew()
        #expect(Array(v.calls[3...]) == ["save \(first)", "finished \(first){}"])
        recorder.onSentence("e", speaker: 1)
        #expect(v.calls.last == "save \(id)")
    }

    @Test func everyVoiceIsWrittenOnceAlsoWithACheckpoint() {
        let v = begin()
        recorder.onSentence("a", speaker: 1, turn: 1)
        recorder.onSentence("b", speaker: 1, turn: 2)
        recorder.checkpoint()
        #expect(v.savedTurns == [1, 2])
        recorder.onSentence("c", speaker: 1, turn: 3)
        recorder.finish()
        #expect(v.savedTurns == [1, 2, 3])
        #expect(store.list().map(\.lineCount) == [3])
    }

    // --- corrections ---

    @Test func earlierLinesFollowTheirTurn() {
        recorder.begin()
        let a = recorder.onSentence("a", speaker: 1, turn: 1)
        let b = recorder.onSentence("b", speaker: 1, turn: 2)
        #expect(a == clock.now)
        #expect(b == a + 1) // said in the same moment, still two keys
        recorder.onSentence("c", speaker: 2, turn: 3, relabels: [2: 2, 77: 5])
        #expect(speakers(id) == [1, 2, 2])
        #expect(recorder.changedSpeakers == [b: 2])
    }

    @Test func relabelsStayInTheRunningFile() {
        recorder.begin()
        recorder.onSentence("a", speaker: 1, turn: 1)
        let first = id
        clock.now += 5000
        recorder.startNew()
        recorder.onSentence("b", speaker: 1, turn: 2)
        recorder.onSentence("c", speaker: 2, turn: 3, relabels: [1: 2, 2: 2])
        #expect(speakers(first) == [1])
        #expect(speakers(id) == [2, 2])
        #expect(recorder.changedSpeakers.count == 1)
        recorder.begin()
        #expect(recorder.changedSpeakers.isEmpty)
    }

    @Test func correctionByHandReachesTheWindowAndSurvivesRelabels() throws {
        let v = begin()
        let a = recorder.onSentence("a", speaker: 1, turn: 1)
        let b = recorder.onSentence("b", speaker: 1, turn: 2)
        v.calls = []
        try recorder.correctSpeaker(id, a, 2)
        #expect(try recorder.moveLines(id, [a, b], to: 3) == 1) // a is pinned
        #expect(v.calls == ["assigned [1]2true", "assigned [2]3false"])
        #expect(recorder.changedSpeakers == [a: 2, b: 3])
        recorder.onSentence("c", speaker: 1, turn: 3, relabels: [1: 1, 2: 1])
        #expect(speakers(id) == [2, 1, 1])
        #expect(recorder.changedSpeakers[a] == 2)
    }

    @Test func correctionOfASavedSessionLeavesTheRunningOneAlone() throws {
        let v = begin()
        let a = recorder.onSentence("a", speaker: 1, turn: 1)
        let first = id
        recorder.startNew()
        clock.now += 5000
        recorder.onSentence("b", speaker: 1, turn: 2)
        v.calls = []
        try recorder.correctSpeaker(first, a, 2)
        #expect(recorder.learnCorrected(first, from: 1, to: 2))
        #expect(v.calls == ["corrected {\(a)=2}12{}"])
        #expect(recorder.changedSpeakers.isEmpty)
        #expect(speakers(first) == [2])
    }

    @Test func freeNumberMeansNobodyInFileNamesOrSession() throws {
        let v = begin()
        v.used = [4]
        recorder.onSentence("a", speaker: 1)
        try recorder.setSpeakerNames([2], "An")
        let first = id
        #expect(recorder.freeSpeaker(first) == 3)
        try store.append(first, 0, "b", speaker: 3)
        #expect(recorder.freeSpeaker(first) == 5)
        recorder.finish()
        #expect(recorder.freeSpeaker(first) == 4) // numbers of the session mean nothing here
    }

    @Test func similarLinesAreAskedByPersonNotByNumber() throws {
        let v = begin()
        for (text, speaker) in [("a", 1), ("b", 2), ("c", 3)] { recorder.onSentence(text, speaker: speaker) }
        try recorder.setSpeakerNames([1, 3], "An")
        v.calls = []
        #expect(try recorder.similarLines(id, from: 1, to: 2) == [1])
        #expect(v.calls == ["save \(id)", "similar 3[1, 3][2]"])
        #expect(try recorder.similarLines(id, from: 1, to: 3).isEmpty) // the same person
        #expect(try recorder.similarLines(id, from: 0, to: 1).isEmpty)
    }

    @Test func sentenceThatIsNotSavedHasNoKey() {
        #expect(recorder.onSentence("a", speaker: 1, turn: 1) == TranscriptRecorder.notSaved)
        recorder.begin()
        #expect(recorder.onSentence(" ", speaker: 1, turn: 1) == TranscriptRecorder.notSaved)
    }

    @Test func correctionCanBeTakenBack() throws {
        let v = begin()
        let a = recorder.onSentence("a", speaker: 1, turn: 1)
        let b = recorder.onSentence("b", speaker: 1, turn: 2)
        let before = recorder.speakerState(id)
        try recorder.correctSpeaker(id, a, 2)
        _ = try recorder.moveLines(id, [b], to: 2)
        try recorder.setSpeakerNames(in: id, [2], "An")
        let c = recorder.onSentence("c", speaker: 2, turn: 3) // said before the user took it back
        v.calls = []
        try recorder.restore(before, from: 1, to: 2)
        #expect(store.read(id).map(\.speaker) == [1, 1, 2])
        #expect(store.read(id).allSatisfy { !$0.pinned })
        #expect(recorder.changedSpeakers == [a: 1, b: 1])
        #expect(hasNames([:]))
        #expect(c > b)
        #expect(v.calls == ["assigned [1, 2]1true", "corrected nil21{2=An}", "named true[2]{2=An}{}"])
    }
}
