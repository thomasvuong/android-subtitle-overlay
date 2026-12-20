import AVFoundation

/// What iOS tells about the microphone, delivered on the main thread.
@MainActor
final class AudioEvents {

    enum Event {
        /// A phone call, Siri or another app took the microphone.
        case interrupted
        case interruptionEnded
        /// Another device was connected, or the format changed: recording has to start again.
        case changed
        /// iOS restarted its sound system; every sound object is dead.
        case reset
    }

    private var tokens: [NSObjectProtocol] = []

    init(_ handle: @escaping @MainActor (Event) -> Void) {
        func listen(_ name: Notification.Name, _ event: @escaping (Notification) -> Event?) {
            tokens.append(NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { note in
                guard let event = event(note) else { return }
                MainActor.assumeIsolated { handle(event) }
            })
        }
        listen(AVAudioSession.interruptionNotification) { note in
            let type = (note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt)
                .flatMap(AVAudioSession.InterruptionType.init)
            return type == .ended ? .interruptionEnded : .interrupted
        }
        listen(AVAudioSession.routeChangeNotification) { note in
            let reason = (note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt)
                .flatMap(AVAudioSession.RouteChangeReason.init)
            let isDevice = reason == .newDeviceAvailable || reason == .oldDeviceUnavailable
            return isDevice ? .changed : nil
        }
        listen(.AVAudioEngineConfigurationChange) { _ in .changed }
        listen(AVAudioSession.mediaServicesWereResetNotification) { _ in .reset }
    }

    deinit {
        tokens.forEach(NotificationCenter.default.removeObserver)
    }
}
