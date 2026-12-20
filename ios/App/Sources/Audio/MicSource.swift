import AVFoundation

/// The phone's own microphone, also when hearing aids or headphones are connected.
final class MicSource: AudioSource {

    var onSamples: (([Float]) -> Void)?
    private let engine = AVAudioEngine()

    var isRunning: Bool {
        let inputs = AVAudioSession.sharedInstance().currentRoute.inputs
        return engine.isRunning && inputs.contains { $0.portType == .builtInMic }
    }

    func start() throws {
        try Self.openSession()
        let input = engine.inputNode
        let format = input.outputFormat(forBus: 0)
        let speech = try SpeechFormat(from: format)
        input.removeTap(onBus: 0)
        input.installTap(onBus: 0, bufferSize: 4096, format: format) { [weak self] buffer, _ in
            // Sound that cannot be converted counts as missing, which the model notices
            if let samples = try? speech.convert(buffer), !samples.isEmpty { self?.onSamples?(samples) }
        }
        engine.prepare()
        try engine.start()
    }

    func stop() {
        engine.inputNode.removeTap(onBus: 0)
        engine.stop()
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    /// Other apps keep playing, and Bluetooth devices stay listeners only: their own microphones
    /// would lower the sound quality and hear less of the room.
    private static func openSession() throws {
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .default,
                                options: [.mixWithOthers, .allowBluetoothA2DP, .defaultToSpeaker])
        try session.setAllowHapticsAndSystemSoundsDuringRecording(true)
        try session.setActive(true)
        try useBuiltInMic()
    }

    static func useBuiltInMic() throws {
        let session = AVAudioSession.sharedInstance()
        guard let mic = session.availableInputs?.first(where: { $0.portType == .builtInMic }),
              session.currentRoute.inputs.first?.portType != .builtInMic else { return }
        try session.setPreferredInput(mic)
    }
}
