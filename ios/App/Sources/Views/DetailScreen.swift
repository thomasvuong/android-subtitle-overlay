import CaptionCore
import SwiftUI

/// One saved conversation: readable text, names, sharing, deleting.
struct DetailScreen: View {
    @ObservedObject var model: CaptionModel
    let id: String

    @Environment(\.dismiss) private var dismiss
    @AppStorage(Settings.textSizeKey) private var step = Settings.defaultTextSize
    @StateObject private var actions = SessionActions()
    @State private var detail: SavedWork.Detail?
    @State private var line: LineChoice?
    @State private var isPickingPerson = false
    @State private var renamed: LineChoice?

    struct LineChoice: Identifiable {
        let label: SpeakerLabels.Label
        var id: String { "\(label.line)/\(label.speaker)" }
    }

    private var work: SavedWork { SavedWork(model: model) }
    private var size: Double { min(36, Settings.textSizes[min(max(step, 0), Settings.textSizes.count - 1)]) }

    var body: some View {
        VStack(spacing: 0) {
            text.notices(model)
            tools
        }
        .background(Color.black.ignoresSafeArea())
        .navigationTitle(detail?.session.displayName ?? "")
        .navigationBarTitleDisplayMode(.inline)
        .task { await load() }
        .onChange(of: model.rows) { _ in if id == model.recorder.currentId { reload() } }
        .sessionDialogs(actions, model: model, session: detail?.session) { isDeleted in
            if isDeleted { dismiss() } else { reload() }
        }
        .sheet(item: $line) { choice in
            if let detail {
                LineSpeakerSheet(model: model, detail: detail, label: choice.label, onChange: reload)
            }
        }
        .sheet(isPresented: $isPickingPerson, onDismiss: { renamed = nil }) {
            if let renamed { renameSheet(renamed.label) } else { peopleSheet }
        }
    }

    private var text: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 14) {
                if let detail {
                    Text(TranscriptText.dateTime(detail.session.startMillis)).font(.body).foregroundStyle(Style.faint)
                    if detail.lines.isEmpty { Text("(Chưa có câu nào)").font(.title3).foregroundStyle(Style.faint) }
                    ForEach(Array(zip(detail.lines, detail.labels)), id: \.0.millis) { line, label in
                        VStack(alignment: .leading, spacing: 0) {
                            SpeakerName(label: label, size: size * 0.7) { self.line = LineChoice(label: label) }
                            (Text(TranscriptText.time(line.millis) + "  ").font(.callout).foregroundColor(Style.faint)
                                + Text(line.text).font(.system(size: size)).foregroundColor(Style.text))
                                .textSelection(.enabled)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .accessibilityIdentifier("savedLine")
                        }
                    }
                }
            }
            .padding(16)
        }
        .accessibilityIdentifier("detail")
    }

    private var tools: some View {
        HStack(spacing: 8) {
            if detail?.people.isEmpty == false {
                ToolButton(title: "Người nói", icon: "person.2", id: "people") { isPickingPerson = true }
            }
            ToolButton(title: "Đổi tên", icon: "pencil", id: "renameSession") { actions.isRenaming = true }
            ToolButton(title: "Chia sẻ", icon: "square.and.arrow.up", id: "share") { actions.isSharing = true }
            ToolButton(title: "Xoá", icon: "trash", id: "delete", tint: .red) { actions.isDeleting = true }
        }
        .padding(8)
        .disabled(detail == nil)
    }

    /// For people who do not guess that the names in the text can be tapped.
    private var peopleSheet: some View {
        NavigationStack {
            List(detail?.people ?? [], id: \.label.speaker) { person in
                ChoiceButton(title: "\(person.label.name) · \(person.sentences) câu", id: "person") {
                    renamed = LineChoice(label: person.label)
                }
                .foregroundStyle(Color(hex: person.label.color))
            }
            .navigationTitle("Chọn người để đổi tên")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Huỷ") { isPickingPerson = false }.accessibilityIdentifier("cancelPeople")
                }
            }
        }
        .presentationDetents([.medium, .large])
        .preferredColorScheme(.dark)
    }

    @ViewBuilder private func renameSheet(_ label: SpeakerLabels.Label) -> some View {
        if let detail {
            NameSheet(title: "Đổi tên “\(label.name)”", hint: "Để trống thì dùng tên mặc định",
                      value: detail.names[label.speaker] ?? "", maxLength: TranscriptStore.maxSpeakerNameLength) { name in
                Task { await work.rename(label, in: detail, to: name, then: reload) }
            }
        }
    }

    private func reload() {
        Task { await load() }
    }

    private func load() async {
        guard let next = await work.detail(id) else {
            if detail != nil { return } // just deleted
            model.show(Notice("Không tìm thấy bản lưu này"))
            dismiss()
            return
        }
        detail = next
    }
}
