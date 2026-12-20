import Foundation

/// The voice of each line of one saved session: `key TAB seconds TAB voice`. A line's voice never
/// changes, so rows are only added; whose line it is stands in the text file alone.
struct LineVoices {

    private static let headerPrefix = "lines-v1"

    let file: URL
    let dim: Int

    func append(_ voices: [Int64: VoiceSum]) throws {
        var rows = ""
        for (key, voice) in voices.sorted(by: { $0.key < $1.key }) {
            guard let sum = voice.sum, sum.count == dim else { continue }
            rows += "\(key)\t\(voice.seconds)\t\(VoiceCodec.encode(sum))\n"
        }
        if rows.isEmpty { return }
        try FileWriting.ensureDirectory(file.deletingLastPathComponent())
        let size = (try? FileManager.default.attributesOfItem(atPath: file.path)[.size] as? Int) ?? 0
        if size == 0 { rows = "\(Self.headerPrefix)\t\(dim)\n" + rows }
        try FileWriting.append(rows, to: file)
    }

    /// Empty when nothing was kept, or only in the form of older versions.
    func read() throws -> [Int64: VoiceSum] {
        guard FileWriting.isFile(file) else { return [:] }
        let lines = JavaText.lines(try FileWriting.strictText(file))
        guard lines.first == "\(Self.headerPrefix)\t\(dim)" else { return [:] }
        var out: [Int64: VoiceSum] = [:]
        for line in lines.dropFirst() {
            // A damaged row, or the last one of a killed app, must not cost the other voices
            let parts = JavaText.split(line, at: "\t", max: 3)
            guard parts.count == 3, let key = Int64(parts[0]), let seconds = Float(parts[1]),
                  let sum = VoiceCodec.decode(parts[2], dim: dim) else { continue }
            out[key] = VoiceSum(sum: sum, seconds: seconds)
        }
        return out
    }
}
