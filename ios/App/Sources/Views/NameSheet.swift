import SwiftUI

/// Asks for a name; a blank one means the default.
struct NameSheet: View {
    let title: String
    let hint: String
    let maxLength: Int
    /// False when the same sheet goes on with another question.
    let closes: Bool
    let onSave: (String) -> Void

    @Environment(\.dismiss) private var dismiss
    @FocusState private var isFocused: Bool
    @State private var name: String

    init(title: String, hint: String, value: String, maxLength: Int, closes: Bool = true,
         onSave: @escaping (String) -> Void) {
        self.title = title
        self.hint = hint
        self.maxLength = maxLength
        self.closes = closes
        self.onSave = onSave
        _name = State(initialValue: value)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Tên", text: $name)
                        .font(.title2).focused($isFocused).submitLabel(.done).onSubmit(save)
                        .autocorrectionDisabled()
                        .onChange(of: name) { if $0.count > maxLength { name = String($0.prefix(maxLength)) } }
                        .accessibilityIdentifier("nameField")
                } header: {
                    Text(title).font(.title3.bold()).textCase(nil).foregroundStyle(Style.text)
                } footer: {
                    Text(hint).font(.body)
                }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Huỷ") { dismiss() }.accessibilityIdentifier("cancelName")
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Lưu", action: save).accessibilityIdentifier("saveName")
                }
            }
            .navigationBarTitleDisplayMode(.inline)
        }
        .onAppear { isFocused = true }
        .presentationDetents([.medium, .large])
        .preferredColorScheme(.dark)
    }

    private func save() {
        if closes { dismiss() }
        onSave(name)
    }
}
