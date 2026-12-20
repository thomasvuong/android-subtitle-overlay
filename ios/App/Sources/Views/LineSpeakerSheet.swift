import CaptionCore
import SwiftUI

/// Says who spoke one line, then offers the lines that sound the same.
struct LineSpeakerSheet: View {
    let model: CaptionModel
    let detail: SavedWork.Detail
    let label: SpeakerLabels.Label
    let onChange: () -> Void

    private enum Step {
        case choose
        case rename
        case newPerson(Int)
        case similar(SavedWork.Correction)
    }

    @Environment(\.dismiss) private var dismiss
    @State private var step = Step.choose
    @State private var isWorking = false

    private var work: SavedWork { SavedWork(model: model) }

    var body: some View {
        Group {
            switch step {
            case .choose:
                choices
            case .rename:
                NameSheet(title: "Đổi tên “\(label.name)”", hint: "Để trống thì dùng tên mặc định",
                          value: detail.names[label.speaker] ?? "",
                          maxLength: TranscriptStore.maxSpeakerNameLength) { name in
                    Task { await work.rename(label, in: detail, to: name, then: onChange) }
                }
            case .newPerson(let number):
                NameSheet(title: "Tên người mới", hint: "Để trống thì dùng “\(SpeakerLabels.displayName(number, [:]))”",
                          value: "", maxLength: TranscriptStore.maxSpeakerNameLength, closes: false) {
                    correct(to: number, $0)
                }
                .disabled(isWorking)
            case .similar(let correction):
                offer(correction)
            }
        }
        .presentationDetents([.medium, .large])
        .preferredColorScheme(.dark)
    }

    private var choices: some View {
        NavigationStack {
            List {
                Section {
                    if let person = detail.people.first(where: isCurrent) {
                        ChoiceButton(title: "Đổi tên “\(label.name)” ở tất cả \(person.sentences) câu",
                                     id: "renameAll") { step = .rename }
                    }
                    ForEach(detail.people.filter { !isCurrent($0) }, id: \.label.speaker) { person in
                        ChoiceButton(title: "Câu này là của \(person.label.name)", id: "isOther") {
                            correct(to: person.label.speaker, "")
                        }
                    }
                    ChoiceButton(title: "Câu này là của người khác (người mới)", id: "isNew") {
                        if let free = work.freeSpeaker(detail.session.id) { step = .newPerson(free) } else { dismiss() }
                    }
                } header: {
                    Text("“\(label.name)” – câu này là của ai?").font(.title3.bold()).textCase(nil)
                        .foregroundStyle(Style.text)
                }
            }
            .disabled(isWorking)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Huỷ") { dismiss() }.accessibilityIdentifier("cancelLine")
                }
            }
        }
    }

    private func isCurrent(_ person: SpeakerLabels.Person) -> Bool {
        label.speaker > 0 && person.label.name == label.name
    }

    private func correct(to speaker: Int, _ name: String) {
        isWorking = true
        Task {
            let correction = await work.correct(label, in: detail.session.id, to: speaker, newName: name)
            onChange()
            isWorking = false
            guard let correction else { return dismiss() }
            if correction.similar.isEmpty {
                await work.finish(correction, moveSimilar: false, then: onChange)
                dismiss()
            } else {
                step = .similar(correction)
            }
        }
    }

    private func offer(_ c: SavedWork.Correction) -> some View {
        List {
            Section {
                ChoiceButton(title: "Chuyển \(c.similar.count) câu", id: "moveSimilar") { finish(c, true) }
                ChoiceButton(title: "Chỉ câu này", id: "onlyThis") { finish(c, false) }
            } header: {
                Text("Có \(c.similar.count) câu nghe giống giọng này. Chuyển luôn sang “\(c.name)”?")
                    .font(.title3.bold()).textCase(nil).foregroundStyle(Style.text)
            }
        }
        .interactiveDismissDisabled()
    }

    private func finish(_ c: SavedWork.Correction, _ moveSimilar: Bool) {
        dismiss()
        Task { await work.finish(c, moveSimilar: moveSimilar, then: onChange) }
    }
}
