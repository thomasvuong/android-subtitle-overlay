#if DEBUG
import AVFoundation

/// Plays a recording into the app at the speed of speech instead of the microphone, then silence.
final class FileSource: AudioSource {

    private static let step = 1600

    var onSamples: (([Float]) -> Void)?
    private let file: URL
    private let queue = DispatchQueue(label: "test sound")
    private var timer: DispatchSourceTimer?
    private var samples: [Float]?
    private var position = 0

    init(_ file: URL) {
        self.file = file
    }

    var isRunning: Bool { timer != nil }

    func start() throws {
        if samples == nil { samples = try Self.read(file) }
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now(), repeating: Double(Self.step) / SpeechFormat.rate)
        timer.setEventHandler { [weak self] in self?.sendNext() }
        timer.resume()
        self.timer = timer
    }

    func stop() {
        timer?.cancel()
        timer = nil
        queue.sync {} // nothing may arrive after this
    }

    private func sendNext() {
        guard let samples else { return }
        let end = min(samples.count, position + Self.step)
        let next = Array(samples[position..<end])
        position = end
        // Not exactly 0, which would look like a microphone that is switched off
        onSamples?(next.isEmpty ? [Float](repeating: 1e-6, count: Self.step) : next)
    }

    private static func read(_ url: URL) throws -> [Float] {
        let file = try AVAudioFile(forReading: url)
        guard let buffer = AVAudioPCMBuffer(pcmFormat: file.processingFormat,
                                            frameCapacity: AVAudioFrameCount(file.length)) else {
            throw AudioProblem("Không đọc được file thử")
        }
        try file.read(into: buffer)
        return try SpeechFormat(from: file.processingFormat).convert(buffer)
    }
}
#endif
