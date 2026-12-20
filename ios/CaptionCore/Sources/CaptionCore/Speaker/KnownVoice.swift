/// A person whose voice is remembered from an earlier conversation.
public struct KnownVoice {

    public let name: String
    /// Unit length.
    let voice: [Float]

    /// Nil for a blank name or an unusable voice.
    public init?(_ name: String, _ voice: [Float]) {
        let clean = JavaText.trim(name)
        guard !clean.isEmpty, let unit = VoiceMean.normalise(voice) else { return nil }
        self.name = clean
        self.voice = unit
    }
}
