import CaptionCore
import CaptionEngine
import Foundation

/// Where the app keeps its data: in Application Support, which survives installing a new version.
enum AppFiles {

    private static let root = URL.applicationSupportDirectory.appendingPathComponent("PhuDe")
    static let transcripts = root.appendingPathComponent("transcripts")
    static let voices = root.appendingPathComponent("voices")
    static let voiceBook = voices.appendingPathComponent("book.txt")

    /// Conversations stay on this phone, so they are left out of backups, as on Android.
    static func prepare() throws {
        #if DEBUG
        if TestOptions.resetData {
            try? FileManager.default.removeItem(at: root)
            Bundle.main.bundleIdentifier.map(UserDefaults.standard.removePersistentDomain)
        }
        #endif
        for dir in [transcripts, voices] {
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        }
        var folder = root
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try folder.setResourceValues(values)
    }

    static func models() throws -> ModelFolder {
        guard let url = Bundle.main.url(forResource: "sherpa_vi", withExtension: nil) else {
            throw FileProblem("Thiếu mô hình nhận giọng nói trong app")
        }
        return ModelFolder(url)
    }
}

/// Reads and writes away from the main thread, one after the other.
enum FileWork {
    private static let queue = DispatchQueue(label: "files", qos: .userInitiated)

    static func run<T>(_ work: @escaping () throws -> T) async throws -> T {
        try await withCheckedThrowingContinuation { done in
            queue.async { done.resume(with: Result(catching: work)) }
        }
    }
}

#if DEBUG
/// Launch arguments for the UI tests, e.g. `-testAudio /path/to/file.wav -resetData YES`.
enum TestOptions {
    private static let given = UserDefaults.standard

    static var resetData: Bool { given.bool(forKey: "resetData") }
    static var isInterrupted: Bool { given.bool(forKey: "testInterrupted") }
    static var isDenied: Bool { given.bool(forKey: "testDenied") }
    /// Messages stay longer: a CI machine can stop for longer than a message lasts.
    static var isSlow: Bool { given.bool(forKey: "testSlow") }

    /// A file in the app or anywhere else the app can read.
    static var audio: URL? {
        guard let name = given.string(forKey: "testAudio") else { return nil }
        return Bundle.main.url(forResource: name, withExtension: nil) ?? URL(fileURLWithPath: name)
    }
}
#endif
