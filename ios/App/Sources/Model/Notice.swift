import CaptionCore
import Foundation

/// A short message at the bottom of the screen.
struct Notice: Identifiable {
    let id = UUID()
    let text: String
    /// Takes the change back.
    let undo: (() -> Void)?

    init(_ text: String, undo: (() -> Void)? = nil) {
        self.text = text
        self.undo = undo
    }

    var seconds: Double {
        let usual: Double = undo == nil ? 4 : 10
        #if DEBUG
        return TestOptions.isSlow ? usual * 3 : usual
        #else
        return usual
        #endif
    }

    static func renamed(_ name: String, _ isRemembered: Bool, undo: (() -> Void)? = nil) -> Notice {
        let clean = TranscriptStore.sanitizeSpeakerName(name)
        if clean.isEmpty { return Notice("Đã trở lại tên mặc định", undo: undo) }
        return Notice("Đã đổi tên thành: \(clean)."
                      + (isRemembered ? " Lần sau app sẽ tự nhận ra giọng này." : ""), undo: undo)
    }
}
