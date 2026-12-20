import Foundation

/// Notices a microphone that has gone quiet without iOS saying so.
final class SoundMonitor {

    enum Finding {
        case fine
        /// No sound arrives at all.
        case missing
        /// Only digital silence arrives: the microphone is switched off somewhere.
        case muted
    }

    private static let missingAfter = 4.0
    private static let mutedAfter = 8.0

    private let lock = NSLock()
    private var lastSamples = Date()
    private var lastSound = Date()

    func restart() {
        lock.withLock {
            lastSamples = Date()
            lastSound = lastSamples
        }
    }

    func note(_ samples: [Float]) {
        let hasSound = samples.contains { $0 != 0 }
        lock.withLock {
            lastSamples = Date()
            if hasSound { lastSound = lastSamples }
        }
    }

    var finding: Finding {
        lock.withLock {
            let now = Date()
            if now.timeIntervalSince(lastSamples) > Self.missingAfter { return .missing }
            return now.timeIntervalSince(lastSound) > Self.mutedAfter ? .muted : .fine
        }
    }
}
