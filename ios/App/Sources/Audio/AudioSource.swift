import AVFoundation

/// Gives 16 kHz mono sound. `onSamples` is called on any thread.
protocol AudioSource: AnyObject {
    var onSamples: (([Float]) -> Void)? { get set }
    /// Records as it should; false after iOS stopped it.
    var isRunning: Bool { get }
    func start() throws
    func stop()
}

struct AudioProblem: LocalizedError {
    let errorDescription: String?

    init(_ text: String) {
        errorDescription = text
    }
}

/// Converts sound of any format to what the recogniser needs.
final class SpeechFormat {
    static let rate = 16000.0

    private let converter: AVAudioConverter
    private let format: AVAudioFormat

    init(from input: AVAudioFormat) throws {
        guard input.sampleRate > 0, input.channelCount > 0,
              let format = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: Self.rate, channels: 1,
                                         interleaved: false),
              let converter = AVAudioConverter(from: input, to: format) else {
            throw AudioProblem("Micro chưa sẵn sàng")
        }
        self.format = format
        self.converter = converter
    }

    func convert(_ buffer: AVAudioPCMBuffer) throws -> [Float] {
        let room = AVAudioFrameCount(Double(buffer.frameLength) * Self.rate / buffer.format.sampleRate) + 64
        guard let out = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: room) else {
            throw AudioProblem("Không đủ bộ nhớ cho âm thanh")
        }
        var isGiven = false
        var problem: NSError?
        converter.convert(to: out, error: &problem) { _, status in
            status.pointee = isGiven ? .noDataNow : .haveData
            defer { isGiven = true }
            return isGiven ? nil : buffer
        }
        if let problem { throw problem }
        guard let data = out.floatChannelData else { return [] }
        return Array(UnsafeBufferPointer(start: data[0], count: Int(out.frameLength)))
    }
}
