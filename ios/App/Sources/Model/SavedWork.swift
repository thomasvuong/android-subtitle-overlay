import CaptionCore
import Foundation

/// Everything the saved conversations can be asked to do, with its message for the user.
@MainActor
struct SavedWork {
    let model: CaptionModel

    private var recorder: TranscriptRecorder { model.recorder }
    private var store: TranscriptStore { model.store }

    struct Detail {
        let session: TranscriptStore.Session
        let lines: [TranscriptStore.Line]
        let names: [Int: String]

        var labels: [SpeakerLabels.Label] { SpeakerLabels.forLines(lines, names, unknown: "Chưa rõ ai") }
        var people: [SpeakerLabels.Person] { SpeakerLabels.people(lines.map(\.speaker), names) }
    }

    func list() async -> [TranscriptStore.Session] {
        let store = store
        return (try? await FileWork.run { store.list() }) ?? []
    }

    /// Nil when the file is gone.
    func detail(_ id: String) async -> Detail? {
        let store = store
        return try? await FileWork.run {
            store.get(id).map { Detail(session: $0, lines: store.read(id), names: store.speakerNames(id)) }
        }
    }

    /// Shows an error instead of throwing it; true when the work succeeded.
    @discardableResult
    private func attempt(_ work: () async throws -> Void) async -> Bool {
        do {
            try await work()
            return true
        } catch {
            model.show(Notice("Có lỗi: \(error.localizedDescription)"))
            return false
        }
    }

    func rename(_ session: TranscriptStore.Session, to name: String, then: @escaping () -> Void) async {
        let store = store, recorder = recorder
        let before = session.customName ?? ""
        func set(_ name: String) async throws {
            try await FileWork.run {
                // The running one is renamed by the recorder, which also keeps the name
                if recorder.currentId == session.id { try recorder.setName(name) } else { try store.rename(session.id, name) }
            }
        }
        await attempt {
            try await set(name)
            model.show(Notice("Đã đổi tên", undo: {
                Task { await attempt { try await set(before); then() } }
            }))
            then()
        }
    }

    func delete(_ session: TranscriptStore.Session) async -> Bool {
        let store = store
        return await attempt {
            try await FileWork.run { try store.delete(session.id) }
            model.deleted(session.id)
            model.show(Notice("Đã xoá"))
        }
    }

    // --- sharing ---

    private static let maxTextLength = 200_000

    /// What to hand to the share sheet; nil after a message when it cannot be made.
    func shared(_ id: String, asFile: Bool) async -> Any? {
        guard let detail = await detail(id) else {
            model.show(Notice("Không tìm thấy bản lưu này"))
            return nil
        }
        let title = detail.session.displayName
        let text = TranscriptText.format(title: title, startMillis: detail.session.startMillis,
                                         lines: detail.lines, names: detail.names)
        if !asFile {
            if text.utf16.count <= Self.maxTextLength { return text }
            model.show(Notice("Bản này dài quá, hãy chọn “Gửi file (.txt)”"))
            return nil
        }
        do {
            return try await FileWork.run { try Self.write(title, text) }
        } catch {
            model.show(Notice("Không chia sẻ được bản này: \(error.localizedDescription)"))
            return nil
        }
    }

    private nonisolated static func write(_ title: String, _ text: String) throws -> URL {
        let files = FileManager.default
        let dir = files.temporaryDirectory.appendingPathComponent("shared")
        if files.fileExists(atPath: dir.path) { try files.removeItem(at: dir) }
        try files.createDirectory(at: dir, withIntermediateDirectories: true)
        let file = dir.appendingPathComponent(ShareFileName.of(title))
        // The byte order mark makes older Windows programs show Vietnamese correctly
        try Data(("\u{FEFF}" + text).utf8).write(to: file)
        return file
    }

    // --- people ---

    /// Renames a person on all lines.
    func rename(_ label: SpeakerLabels.Label, in detail: Detail, to name: String,
                then: @escaping () -> Void) async {
        let recorder = recorder, id = detail.session.id
        let numbers = SpeakerLabels.sameName(label.speaker, Set(detail.lines.map(\.speaker)), detail.names).sorted()
        let before = detail.names[label.speaker] ?? ""
        func set(_ name: String) async throws -> Bool {
            try await FileWork.run { try recorder.setSpeakerNames(in: id, numbers, name) }
        }
        await attempt {
            let isRemembered = try await set(name)
            model.refresh()
            model.show(.renamed(name, isRemembered, undo: {
                Task {
                    await attempt {
                        _ = try await set(before)
                        model.refresh()
                        then()
                    }
                }
            }))
            then()
        }
    }

    /// Nil when there are too many people already.
    func freeSpeaker(_ id: String) -> Int? {
        let free = recorder.freeSpeaker(id)
        if free == nil { model.show(Notice("Bản này đã có quá nhiều người")) }
        return free
    }

    /// A line that was given to another person, and the lines that sound the same.
    struct Correction {
        let id: String
        let from: Int
        let to: Int
        let name: String
        let similar: Set<Int64>
        fileprivate let before: TranscriptRecorder.SpeakerState
    }

    /// Gives one line to `speaker`. Follow with `finish`, also when no line is similar.
    func correct(_ label: SpeakerLabels.Label, in id: String, to speaker: Int, newName: String) async -> Correction? {
        let recorder = recorder, store = store
        do {
            let correction = try await FileWork.run { () -> Correction in
                let before = recorder.speakerState(id)
                try recorder.correctSpeaker(id, label.line, speaker)
                if !TranscriptStore.sanitizeSpeakerName(newName).isEmpty {
                    try recorder.setSpeakerNames(in: id, [speaker], newName)
                }
                // Voices that cannot be read: only this line is changed
                let similar = (try? recorder.similarLines(id, from: label.speaker, to: speaker)) ?? []
                return Correction(id: id, from: label.speaker, to: speaker,
                                  name: SpeakerLabels.displayName(speaker, store.speakerNames(id)),
                                  similar: similar, before: before)
            }
            model.refresh()
            return correction
        } catch {
            model.show(Notice("Có lỗi: \(error.localizedDescription)"))
            return nil
        }
    }

    func finish(_ c: Correction, moveSimilar: Bool, then: @escaping () -> Void) async {
        let recorder = recorder
        await attempt {
            let (moved, isRemembered) = try await FileWork.run {
                let moved = moveSimilar ? try recorder.moveLines(c.id, c.similar, to: c.to) : 0
                return (moved, recorder.learnCorrected(c.id, from: c.from, to: c.to))
            }
            model.refresh()
            let text = moveSimilar ? "Đã chuyển \(moved) câu sang “\(c.name)”" : "Đã ghi câu này là của \(c.name)"
            model.show(Notice(text + (isRemembered ? ". Lần sau app sẽ tự nhận ra giọng này." : ""), undo: {
                Task {
                    await attempt {
                        try await FileWork.run { try recorder.restore(c.before, from: c.from, to: c.to) }
                        model.refresh()
                        then()
                    }
                }
            }))
        }
        then()
    }
}
