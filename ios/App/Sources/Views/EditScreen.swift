import CaptionCore
import SwiftUI
import UIKit

/// The whole conversation as text: select, copy, paste, delete, correct. Listening goes on.
struct EditScreen: View {
    @ObservedObject var model: CaptionModel
    let size: Double
    @StateObject private var editor = Editor()

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                button("Huỷ", "editCancel") { model.cancelEditing() }
                Spacer()
                button("Xong", "editDone") { model.finishEditing() }
            }
            .padding(.horizontal, 8)
            EditorView(text: $model.editText, editor: editor, size: min(size, 40), selected: selected)
                .notices(model, at: .top)
            if !model.live.isEmpty {
                Text(model.live).font(.title3.bold()).foregroundStyle(Style.live).lineLimit(2, reservesSpace: true)
                    .truncationMode(.head).frame(maxWidth: .infinity, alignment: .leading).padding(8)
                    .accessibilityIdentifier("live")
            }
            HStack {
                button("Chọn hết", "editAll") { editor.selectAll() }
                button("Sao chép", "editCopy") { model.show(Notice(editor.copy() ? "Đã sao chép" : "Chưa có câu nào để chép")) }
                button("Dán", "editPaste") { if !editor.paste() { model.show(Notice("Chưa có gì để dán")) } }
                button("Xoá", "editDelete") { editor.delete() }
            }
            .padding(.horizontal, 4)
        }
    }

    private var selected: Range<Int>? {
        model.edit.flatMap { edit in edit.selected.map { CaptionEditing.range(of: $0, in: edit.original) } }
    }

    private func button(_ title: String, _ id: String, action: @escaping () -> Void) -> some View {
        Button(title, action: action).font(.headline).lineLimit(1).minimumScaleFactor(0.6)
            .frame(minWidth: 60, maxWidth: .infinity, minHeight: 48)
            .background(Style.panel, in: RoundedRectangle(cornerRadius: 10))
            .foregroundStyle(Style.text).padding(.vertical, 4)
            .accessibilityIdentifier(id)
    }
}

/// What the buttons do to the text view; undo and redo work as in every text.
@MainActor
final class Editor: ObservableObject {
    fileprivate weak var view: UITextView?

    private func selection(_ view: UITextView) -> NSRange {
        if view.selectedRange.length > 0 { return view.selectedRange }
        // Nothing selected: the sentence with the cursor
        let range = CaptionEditing.sentenceRange(view.text, at: view.selectedRange.location)
        return NSRange(location: range.lowerBound, length: range.count)
    }

    func selectAll() {
        guard let view else { return }
        view.becomeFirstResponder()
        view.selectedRange = NSRange(location: 0, length: view.text.utf16.count)
    }

    /// The selected text, or everything when nothing is selected.
    func copy() -> Bool {
        guard let view, !view.text.isEmpty else { return false }
        let range = view.selectedRange
        UIPasteboard.general.string = range.length > 0 ? (view.text as NSString).substring(with: range) : view.text
        return true
    }

    func paste() -> Bool {
        guard let view, let text = UIPasteboard.general.string, !text.isEmpty else { return false }
        replace(view, view.selectedRange, text)
        return true
    }

    func delete() {
        guard let view else { return }
        replace(view, selection(view), "")
    }

    private func replace(_ view: UITextView, _ range: NSRange, _ text: String) {
        guard let start = view.position(from: view.beginningOfDocument, offset: range.location),
              let end = view.position(from: start, offset: range.length),
              let place = view.textRange(from: start, to: end) else { return }
        view.replace(place, withText: text)
        view.delegate?.textViewDidChange?(view)
    }
}

private struct EditorView: UIViewRepresentable {
    @Binding var text: String
    let editor: Editor
    let size: Double
    let selected: Range<Int>?

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeUIView(context: Context) -> UITextView {
        let view = UITextView()
        view.backgroundColor = .black
        view.textColor = UIColor(Style.text)
        view.font = .systemFont(ofSize: size, weight: .medium)
        view.text = text
        view.delegate = context.coordinator
        view.keyboardDismissMode = .interactive
        view.autocorrectionType = .no
        view.accessibilityIdentifier = "editor"
        view.accessibilityLabel = "Nội dung cuộc nói chuyện"
        editor.view = view
        DispatchQueue.main.async { [selected] in
            view.becomeFirstResponder()
            let all = view.text.utf16.count
            view.selectedRange = selected.map { NSRange(location: $0.lowerBound, length: $0.count) }
                ?? NSRange(location: all, length: 0)
            view.scrollRangeToVisible(view.selectedRange)
        }
        return view
    }

    func updateUIView(_ view: UITextView, context: Context) {
        context.coordinator.parent = self
    }

    final class Coordinator: NSObject, UITextViewDelegate {
        var parent: EditorView

        init(_ parent: EditorView) {
            self.parent = parent
        }

        func textViewDidChange(_ view: UITextView) {
            parent.text = view.text
        }
    }
}
