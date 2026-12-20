import CaptionCore
import Foundation
import SherpaOnnxC

/// Where the model files are. They are the same as in the Android app.
public struct ModelFolder {
    let url: URL

    public init(_ url: URL) {
        self.url = url
    }

    /// A missing file would end the app inside the library, so it is checked first.
    func path(_ name: String) throws -> String {
        let path = url.appendingPathComponent(name).path
        guard FileManager.default.isReadableFile(atPath: path) else {
            throw EngineProblem("Thiếu mô hình \(name)")
        }
        return path
    }
}

public struct EngineProblem: LocalizedError {
    public let message: String

    init(_ message: String) {
        self.message = message
    }

    public var errorDescription: String? { message }
}

/// Texts for the library, valid as long as this object.
private final class CTexts {
    private var all: [UnsafeMutablePointer<CChar>] = []

    func callAsFunction(_ text: String) -> UnsafePointer<CChar> {
        guard let copy = strdup(text) else { fatalError("out of memory") }
        all.append(copy)
        return UnsafePointer(copy)
    }

    deinit {
        all.forEach { free($0) }
    }
}

let sampleRate = 16000

/// Turns the sound of a sentence into words.
final class Recognizer {

    private static let threads: Int32 = 4
    private let recognizer: OpaquePointer

    /// The tokens are the pieces of the words, with their start in seconds.
    struct Decoded {
        let text: String
        let tokens: [String]
        let timestamps: [Float]
    }

    init(_ models: ModelFolder) throws {
        let c = CTexts()
        var config = SherpaOnnxOfflineRecognizerConfig()
        config.feat_config.sample_rate = Int32(sampleRate)
        config.feat_config.feature_dim = 80
        config.model_config.transducer.encoder = c(try models.path("encoder.int8.onnx"))
        config.model_config.transducer.decoder = c(try models.path("decoder.onnx"))
        config.model_config.transducer.joiner = c(try models.path("joiner.int8.onnx"))
        config.model_config.tokens = c(try models.path("tokens.txt"))
        config.model_config.num_threads = Self.threads
        config.model_config.provider = c("cpu")
        config.model_config.model_type = c("transducer")
        config.decoding_method = c("modified_beam_search")
        config.max_active_paths = 4
        let created = withExtendedLifetime(c) { SherpaOnnxCreateOfflineRecognizer(&config) }
        guard let created else { throw EngineProblem("Không mở được mô hình tiếng Việt") }
        recognizer = created
    }

    deinit {
        SherpaOnnxDestroyOfflineRecognizer(recognizer)
    }

    func decode(_ samples: [Float]) -> Decoded {
        let nothing = Decoded(text: "", tokens: [], timestamps: [])
        guard let stream = SherpaOnnxCreateOfflineStream(recognizer) else { return nothing }
        defer { SherpaOnnxDestroyOfflineStream(stream) }
        SherpaOnnxAcceptWaveformOffline(stream, Int32(sampleRate), samples, Int32(samples.count))
        SherpaOnnxDecodeOfflineStream(recognizer, stream)
        guard let result = SherpaOnnxGetOfflineStreamResult(stream) else { return nothing }
        defer { SherpaOnnxDestroyOfflineRecognizerResult(result) }
        let count = Int(result.pointee.count)
        let text = result.pointee.text.map { String(cString: $0) } ?? ""
        guard count > 0, let tokens = result.pointee.tokens_arr, let times = result.pointee.timestamps else {
            return Decoded(text: CaptionText.normalise(text), tokens: [], timestamps: [])
        }
        return Decoded(text: CaptionText.normalise(text),
                       tokens: (0..<count).map { i in tokens[i].map { String(cString: $0) } ?? "" },
                       timestamps: (0..<count).map { times[$0] })
    }
}

/// Says whether somebody speaks.
final class SpeechDetector {

    private let vad: OpaquePointer

    init(_ models: ModelFolder) throws {
        let c = CTexts()
        var config = SherpaOnnxVadModelConfig()
        config.silero_vad.model = c(try models.path("silero_vad.onnx"))
        config.silero_vad.threshold = 0.30
        config.silero_vad.min_silence_duration = 0.50
        config.silero_vad.min_speech_duration = 0.10
        config.silero_vad.window_size = Int32(LevelCut.window)
        config.silero_vad.max_speech_duration = 20
        config.sample_rate = Int32(sampleRate)
        config.num_threads = 1
        config.provider = c("cpu")
        let created = withExtendedLifetime(c) { SherpaOnnxCreateVoiceActivityDetector(&config, 60) }
        guard let created else { throw EngineProblem("Không mở được bộ nhận biết tiếng nói") }
        vad = created
    }

    deinit {
        SherpaOnnxDestroyVoiceActivityDetector(vad)
    }

    /// Takes one window.
    func isSpeech(_ window: [Float]) -> Bool {
        SherpaOnnxVoiceActivityDetectorAcceptWaveform(vad, window, Int32(window.count))
        if SherpaOnnxVoiceActivityDetectorEmpty(vad) == 0 { SherpaOnnxVoiceActivityDetectorClear(vad) }
        return SherpaOnnxVoiceActivityDetectorDetected(vad) == 1
    }

    func reset() {
        SherpaOnnxVoiceActivityDetectorReset(vad)
        SherpaOnnxVoiceActivityDetectorClear(vad)
    }
}

/// Describes a voice in numbers.
final class VoiceExtractor {

    private let extractor: OpaquePointer
    private let mean: [Float]

    init(_ models: ModelFolder) throws {
        let c = CTexts()
        var config = SherpaOnnxSpeakerEmbeddingExtractorConfig()
        config.model = c(try models.path("speaker.onnx"))
        config.num_threads = 1
        config.provider = c("cpu")
        let text = try String(contentsOfFile: models.path("speaker_mean.txt"), encoding: .utf8)
        let created = withExtendedLifetime(c) { SherpaOnnxCreateSpeakerEmbeddingExtractor(&config) }
        guard let created else { throw EngineProblem("Không mở được mô hình giọng nói") }
        do {
            // Without a usable mean the thresholds mean nothing
            mean = try VoiceMean.parse(text, length: Int(SherpaOnnxSpeakerEmbeddingExtractorDim(created)))
        } catch {
            SherpaOnnxDestroySpeakerEmbeddingExtractor(created)
            throw error
        }
        extractor = created
    }

    deinit {
        SherpaOnnxDestroySpeakerEmbeddingExtractor(extractor)
    }

    /// Nil when the sound cannot be analysed.
    func voice(_ speech: [Float]) -> [Float]? {
        guard let stream = SherpaOnnxSpeakerEmbeddingExtractorCreateStream(extractor) else { return nil }
        defer { SherpaOnnxDestroyOnlineStream(stream) }
        SherpaOnnxOnlineStreamAcceptWaveform(stream, Int32(sampleRate), speech, Int32(speech.count))
        SherpaOnnxOnlineStreamInputFinished(stream)
        guard SherpaOnnxSpeakerEmbeddingExtractorIsReady(extractor, stream) == 1,
              let raw = SherpaOnnxSpeakerEmbeddingExtractorComputeEmbedding(extractor, stream) else { return nil }
        defer { SherpaOnnxSpeakerEmbeddingExtractorDestroyEmbedding(raw) }
        return VoiceMean.centre(Array(UnsafeBufferPointer(start: raw, count: mean.count)), mean: mean)
    }
}
