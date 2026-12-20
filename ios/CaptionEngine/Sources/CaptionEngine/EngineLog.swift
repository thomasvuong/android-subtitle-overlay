import Dispatch
import os

/// Only numbers are logged, never what was said.
enum EngineLog {
    private static let logger = Logger(subsystem: "com.thomasvuong.phudetiengviet", category: "engine")

    static func error(_ text: String) {
        logger.error("\(text, privacy: .public)")
    }

    static func debug(_ text: String) {
        logger.debug("\(text, privacy: .public)")
    }

    static func seconds(since start: DispatchTime) -> Double {
        Double(DispatchTime.now().uptimeNanoseconds - start.uptimeNanoseconds) / 1e9
    }
}
