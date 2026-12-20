import Foundation

/// What the app remembers between starts, besides the conversations.
enum Settings {
    static let textSizes: [Double] = [22, 28, 34, 42, 52, 64, 80, 100]
    static let textSizeKey = "textSizeStep"
    static let defaultTextSize = 3

    private static let voicesOffKey = "voicesOff"

    static var remembersVoices: Bool {
        get { !UserDefaults.standard.bool(forKey: voicesOffKey) }
        set { UserDefaults.standard.set(!newValue, forKey: voicesOffKey) }
    }
}
