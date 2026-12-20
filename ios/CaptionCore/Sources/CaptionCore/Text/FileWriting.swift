import Foundation

/// A problem with a saved file, in words the user can read.
public struct FileProblem: LocalizedError, Equatable {
    public let message: String

    public init(_ message: String) {
        self.message = message
    }

    public var errorDescription: String? { message }
}

enum FileWriting {

    /// Files stay writable while the phone is locked (after its first unlocking).
    private static let attributes: [FileAttributeKey: Any]? = {
        #if os(iOS)
        return [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication]
        #else
        return nil
        #endif
    }()

    static func ensureDirectory(_ url: URL) throws {
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true,
                                                attributes: attributes)
    }

    /// False when the file exists already.
    static func createNew(_ url: URL) throws -> Bool {
        let fd = open(url.path, O_WRONLY | O_CREAT | O_EXCL, 0o600)
        if fd >= 0 {
            close(fd)
            return true
        }
        if errno == EEXIST { return false }
        throw posixProblem()
    }

    /// Opens and closes the file, so a killed app loses nothing already written.
    static func append(_ text: String, to url: URL) throws {
        let fd = open(url.path, O_WRONLY | O_CREAT | O_APPEND, 0o600)
        guard fd >= 0 else { throw posixProblem() }
        defer { close(fd) }
        try writeAll(text, to: fd)
    }

    /// Writes a temporary file first, so a killed app leaves either the old or the new content.
    static func replace(_ url: URL, with text: String) throws {
        let tmp = url.path + ".tmp"
        let fd = open(tmp, O_WRONLY | O_CREAT | O_TRUNC, 0o600)
        guard fd >= 0 else { throw posixProblem() }
        do {
            try writeAll(text, to: fd)
            guard fsync(fd) == 0 else { throw posixProblem() }
        } catch {
            close(fd)
            unlink(tmp)
            throw error
        }
        close(fd)
        guard rename(tmp, url.path) == 0 else { throw posixProblem() }
    }

    static func deleteIfExists(_ url: URL) throws {
        if unlink(url.path) != 0 && errno != ENOENT { throw posixProblem() }
    }

    static func isFile(_ url: URL) -> Bool {
        var isDirectory: ObjCBool = false
        return FileManager.default.fileExists(atPath: url.path, isDirectory: &isDirectory)
            && !isDirectory.boolValue
    }

    /// Fails on text that is not UTF-8: writing back what was half understood would lose the rest.
    static func strictText(_ url: URL) throws -> String {
        guard let text = String(data: try Data(contentsOf: url), encoding: .utf8) else {
            throw FileProblem("File hỏng: \(url.lastPathComponent)")
        }
        return text
    }

    private static func writeAll(_ text: String, to fd: Int32) throws {
        var rest = Data(text.utf8)
        while !rest.isEmpty {
            let written = rest.withUnsafeBytes { write(fd, $0.baseAddress, $0.count) }
            if written < 0 {
                if errno == EINTR { continue }
                throw posixProblem()
            }
            rest = Data(rest.dropFirst(written))
        }
    }

    private static func posixProblem() -> FileProblem {
        errno == ENOSPC ? FileProblem("iPhone hết chỗ trống")
            : FileProblem(String(cString: strerror(errno)))
    }
}
