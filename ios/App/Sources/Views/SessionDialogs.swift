import CaptionCore
import SwiftUI
import UIKit

/// Which dialog of a saved conversation is open.
@MainActor
final class SessionActions: ObservableObject {
    @Published var isRenaming = false
    @Published var isSharing = false
    @Published var isDeleting = false
}

private struct SessionDialogs: ViewModifier {
    @ObservedObject var actions: SessionActions
    let model: CaptionModel
    let session: TranscriptStore.Session?
    /// True after a deletion.
    let onChange: (Bool) -> Void

    private var work: SavedWork { SavedWork(model: model) }

    func body(content: Content) -> some View {
        content
            .sheet(isPresented: $actions.isRenaming) {
                if let session {
                    NameSheet(title: "Đổi tên bản lưu", hint: "Để trống thì dùng ngày giờ làm tên",
                              value: session.customName ?? "", maxLength: TranscriptStore.maxNameLength) { name in
                        Task { await work.rename(session, to: name) { onChange(false) } }
                    }
                }
            }
            .alert("Xoá bản này?", isPresented: $actions.isDeleting) {
                Button("Xoá", role: .destructive) {
                    guard let session else { return }
                    Task { if await work.delete(session) { onChange(true) } }
                }
                Button("Huỷ", role: .cancel) {}
            } message: {
                Text("Xoá “\(session?.displayName ?? "")”? Không thể khôi phục lại được.")
            }
            .sheet(isPresented: $actions.isSharing) {
                if let session { ShareFlow(work: work, id: session.id) }
            }
    }
}

extension View {
    func sessionDialogs(_ actions: SessionActions, model: CaptionModel, session: TranscriptStore.Session?,
                        onChange: @escaping (Bool) -> Void) -> some View {
        modifier(SessionDialogs(actions: actions, model: model, session: session, onChange: onChange))
    }
}

/// Asks how to send the conversation, then shows the system's share sheet in the same place.
private struct ShareFlow: View {
    let work: SavedWork
    let id: String

    @Environment(\.dismiss) private var dismiss
    @State private var item: Any?
    @State private var isWorking = false

    var body: some View {
        Group {
            if let item {
                ShareSheet(item: item) { dismiss() }.ignoresSafeArea()
            } else {
                choices
            }
        }
        .presentationDetents([.medium, .large])
        .preferredColorScheme(.dark)
    }

    private var choices: some View {
        NavigationStack {
            List {
                ChoiceButton(title: "Gửi file (.txt)", id: "shareFile") { make(asFile: true) }
                ChoiceButton(title: "Gửi dạng chữ", id: "shareText") { make(asFile: false) }
            }
            .disabled(isWorking)
            .navigationTitle("Chia sẻ bản lưu")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Huỷ") { dismiss() }.accessibilityIdentifier("cancelShare")
                }
            }
        }
    }

    private func make(asFile: Bool) {
        isWorking = true
        Task {
            item = await work.shared(id, asFile: asFile)
            isWorking = false
            if item == nil { dismiss() } // the message says why
        }
    }
}

private struct ShareSheet: UIViewControllerRepresentable {
    let item: Any
    let onDone: () -> Void

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let sheet = UIActivityViewController(activityItems: [item], applicationActivities: nil)
        sheet.completionWithItemsHandler = { _, _, _, _ in onDone() }
        return sheet
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
