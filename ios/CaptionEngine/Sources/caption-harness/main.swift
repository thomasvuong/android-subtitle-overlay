import AVFoundation
import CaptionCore
import CaptionEngine

// caption-harness <models folder> <16 kHz mono file> [--fast]
// Plays a recording into the engine at the speed of speech and prints the captions and delays.

struct Failure: Error { let reason: String }

func samples(_ path: String) throws -> [Float] {
    let file = try AVAudioFile(forReading: URL(fileURLWithPath: path), commonFormat: .pcmFormatFloat32,
                               interleaved: false)
    guard file.processingFormat.sampleRate == 16000, file.processingFormat.channelCount == 1,
          let buffer = AVAudioPCMBuffer(pcmFormat: file.processingFormat, frameCapacity: AVAudioFrameCount(file.length))
    else { throw Failure(reason: "needs 16 kHz mono") }
    try file.read(into: buffer)
    return Array(UnsafeBufferPointer(start: buffer.floatChannelData![0], count: Int(buffer.frameLength)))
}

final class Report: @unchecked Sendable {
    let recorder: TranscriptRecorder
    let fast: Bool
    var began = Date()
    var partialDelays: [Double] = []
    var finalDelays: [Double] = []
    var problem: Error?
    let ready = DispatchSemaphore(value: 0)

    init(recorder: TranscriptRecorder, fast: Bool) {
        self.recorder = recorder
        self.fast = fast
    }

    func take(_ event: CaptionEvent, _ heard: Int) {
        let at = Double(heard) / 16000
        let delay = Date().timeIntervalSince(began) - at
        switch event {
        case .ready:
            ready.signal()
        case .partial(let text):
            if !text.isEmpty { partialDelays.append(delay) }
        case .sentence(let turns):
            finalDelays.append(delay)
            for t in turns {
                print(String(format: "%6.1f s  %d  ", at, t.speaker) + t.text
                      + (t.relabels.isEmpty ? "" : "   \(t.relabels)"))
                recorder.onSentence(t.text, speaker: t.speaker, turn: t.turn, relabels: t.relabels)
            }
        case .failed(let error):
            problem = error
            ready.signal()
        }
    }

    func summary(_ name: String, _ delays: [Double]) {
        guard !delays.isEmpty, !fast else { return }
        let sorted = delays.sorted()
        print(String(format: "%@: %d, median %.0f ms, 90%% %.0f ms, longest %.0f ms", name, sorted.count,
                     sorted[sorted.count / 2] * 1000, sorted[sorted.count * 9 / 10] * 1000, sorted.last! * 1000))
    }
}

setvbuf(stdout, nil, _IOLBF, 0)
let arguments = CommandLine.arguments
guard arguments.count >= 3 else { throw Failure(reason: "caption-harness <models> <file> [--fast]") }
let fast = arguments.contains("--fast")
let sound = try samples(arguments[2])
let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
defer { try? FileManager.default.removeItem(at: folder) }

let store = TranscriptStore(dir: folder)
let recorder = TranscriptRecorder(store: store, sink: nil)
let session = VoiceSession()
let report = Report(recorder: recorder, fast: fast)
recorder.begin()
let loading = Date()
let engine = LiveTranscriber(models: ModelFolder(URL(fileURLWithPath: arguments[1])), session: session,
                             onEvent: report.take)
engine.start()
report.ready.wait()
if let problem = report.problem { throw problem }
print(String(format: "models loaded in %.0f ms", Date().timeIntervalSince(loading) * 1000))

let chunk = 1600
report.began = Date()
for start in stride(from: 0, to: sound.count, by: chunk) {
    let end = min(sound.count, start + chunk)
    if !fast {
        let due = report.began.addingTimeInterval(Double(end) / 16000)
        Thread.sleep(forTimeInterval: max(0, due.timeIntervalSinceNow))
    }
    engine.accept(Array(sound[start..<end]))
}
let finished = DispatchSemaphore(value: 0)
engine.pause { finished.signal() }
finished.wait()
let id = recorder.currentId
recorder.finish()
engine.stop()

print("--- saved file")
let lines = id.map(store.read) ?? []
for line in lines { print("\(line.speaker)  \(line.text)") }
print("lines: \(lines.count), speakers: \(Set(lines.map(\.speaker)).sorted())")
report.summary("partial delay", report.partialDelays)
report.summary("final delay (after the pause was heard)", report.finalDelays)
