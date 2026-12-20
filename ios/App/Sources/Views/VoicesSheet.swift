import CaptionCore
import SwiftUI

/// Whose voices the app remembers; every one can be renamed or forgotten.
struct VoicesSheet: View {
    let model: CaptionModel

    @Environment(\.dismiss) private var dismiss
    @State private var isOn = true
    @State private var names: [String] = []
    @State private var renamed: Person?
    @State private var forgotten: Person?
    @State private var forgetsAll = false

    private struct Person: Identifiable {
        let id: String
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Toggle("Nhớ giọng", isOn: $isOn).font(.title3).accessibilityIdentifier("voicesOn")
                } footer: {
                    Text("Khi bật lại, app nhận ra người quen từ lần mở app sau. Giọng chỉ lưu trên điện thoại này.").font(.callout)
                }
                if names.isEmpty {
                    Text("Chưa nhớ giọng ai. Khi đang nghe hoặc khi mở một bản đã lưu, chạm vào “Người 1”, “Người 2” và đặt tên. Lần sau người đó nói, app tự hiện tên.")
                        .font(.body).foregroundStyle(Style.faint).accessibilityIdentifier("noVoices")
                } else {
                    people
                }
            }
            .notices(model)
            .navigationTitle(isOn ? "Giọng đã nhớ" : "Giọng đã nhớ (đang tắt)")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Đóng") { dismiss() }.accessibilityIdentifier("closeVoices")
                }
            }
        }
        .onAppear {
            isOn = model.memory.isEnabled
            reload()
        }
        .onChange(of: isOn) {
            model.memory.isEnabled = $0
            Settings.remembersVoices = $0
        }
        .sheet(item: $renamed) { person in
            NameSheet(title: "Đổi tên “\(person.id)”", hint: "Tên người này", value: person.id,
                      maxLength: TranscriptStore.maxSpeakerNameLength) { name in
                change { try model.memory.book.rename(person.id, to: TranscriptStore.sanitizeSpeakerName(name)) }
            }
        }
        .alert("Quên giọng của “\(forgotten?.id ?? "")”?", isPresented: isForgetting, presenting: forgotten) { person in
            Button("Quên", role: .destructive) { change { try model.memory.book.delete(person.id) } }
            Button("Huỷ", role: .cancel) {}
        } message: { _ in
            Text("Các bản đã lưu vẫn giữ tên.")
        }
        .alert("Quên tất cả các giọng đã nhớ?", isPresented: $forgetsAll) {
            Button("Quên hết", role: .destructive) { change { try model.memory.book.clear() } }
            Button("Huỷ", role: .cancel) {}
        } message: {
            Text("Các bản đã lưu vẫn giữ tên.")
        }
        .preferredColorScheme(.dark)
    }

    private var people: some View {
        Section {
            ForEach(names, id: \.self) { name in
                HStack {
                    Text(name).font(.title3).frame(maxWidth: .infinity, alignment: .leading)
                        .accessibilityIdentifier("voice")
                    Button("Đổi tên") { renamed = Person(id: name) }.accessibilityIdentifier("renameVoice")
                        .frame(minHeight: 44)
                    Button("Quên", role: .destructive) { forgotten = Person(id: name) }
                        .accessibilityIdentifier("forgetVoice").frame(minHeight: 44)
                }
                .buttonStyle(.borderless)
            }
            ChoiceButton(title: "Quên hết", id: "forgetAll", role: .destructive) { forgetsAll = true }
        }
    }

    private var isForgetting: Binding<Bool> {
        Binding(get: { forgotten != nil }, set: { if !$0 { forgotten = nil } })
    }

    private func reload() {
        names = model.memory.book.names()
    }

    private func change(_ work: () throws -> Void) {
        do {
            try work()
        } catch {
            model.show(Notice("Có lỗi: \(error.localizedDescription)"))
        }
        reload()
    }
}
