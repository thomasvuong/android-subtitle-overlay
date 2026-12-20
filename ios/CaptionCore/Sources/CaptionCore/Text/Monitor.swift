import Foundation

/// Like a Java monitor: one thread at a time, which may enter again.
final class Monitor {
    private let lock = NSRecursiveLock()

    func sync<T>(_ body: () throws -> T) rethrows -> T {
        lock.lock()
        defer { lock.unlock() }
        return try body()
    }
}
