import Foundation

/// Voices as text, for the files that keep them: base64 of little-endian floats, without padding.
enum VoiceCodec {

    static func encode(_ v: [Float]) -> String {
        var data = Data(capacity: v.count * 4)
        for x in v { withUnsafeBytes(of: x.bitPattern.littleEndian) { data.append(contentsOf: $0) } }
        return data.base64EncodedString().replacingOccurrences(of: "=", with: "")
    }

    /// Nil when the text is damaged, the voice has another length or is unusable.
    static func decode(_ text: String, dim: Int) -> [Float]? {
        let padding = String(repeating: "=", count: (4 - text.utf8.count % 4) % 4)
        guard let data = Data(base64Encoded: text + padding), data.count == dim * 4 else { return nil }
        let bytes = [UInt8](data)
        let v = (0..<dim).map { i in
            Float(bitPattern: (0..<4).reduce(UInt32(0)) { $0 | UInt32(bytes[i * 4 + $1]) << (8 * $1) })
        }
        return VoiceMean.normalise(v) == nil ? nil : v
    }
}
