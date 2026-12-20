/// One place that decides when a speaker label is shown, what it says and in which colour.
public enum SpeakerLabels {

    // Readable on black, and none close to the live-text blue 0x64B5F6
    private static let colors: [UInt32] = [
        0xFFD54F, 0x81C784, 0xFF8A65, 0xF48FB1, 0x4DD0B5, 0xCE93D8, 0xDCE775, 0xFFAB91]

    private static let unknownColor: UInt32 = 0x9E9E9E

    /// Who speaks a line.
    public struct Label: Equatable {
        /// Key of the line it stands above; 0 when it is about no line in particular.
        public let line: Int64
        /// 0 when unknown.
        public let speaker: Int
        public let name: String
        /// 0xRRGGBB
        public let color: UInt32
    }

    /// Everything said under one display name; several numbers when the user merged them.
    public struct Person: Equatable {
        public let label: Label
        public let sentences: Int
    }

    public static func displayName(_ speaker: Int, _ names: [Int: String]) -> String {
        if let custom = names[speaker], !custom.isEmpty { return custom }
        return "Người \(speaker)"
    }

    /// In shared text one person talking alone stays clean, unless that person was given a name.
    private static func needed(_ speakers: Set<Int>, _ names: [Int: String]) -> Bool {
        !names.isEmpty || speakers.subtracting([0]).count >= 2
    }

    /// Nil for an unknown speaker. People with the same name share the lowest number's colour.
    public static func of(_ speaker: Int, _ names: [Int: String]) -> Label? {
        if speaker <= 0 { return nil }
        let name = displayName(speaker, names)
        let first = (1...speaker).first { displayName($0, names) == name } ?? speaker
        return Label(line: 0, speaker: speaker, name: name, color: colors[(first - 1) % colors.count])
    }

    /// For text that leaves the app: the label where the speaker changes, else nil.
    ///
    /// - Parameter everyone: all speakers of the session, also those of lines that are left out
    public static func whereChanged(_ speakers: [Int], everyone: Set<Int>? = nil,
                                    _ names: [Int: String]) -> [Label?] {
        let show = needed(everyone ?? Set(speakers), names)
        var previous: Label?
        return speakers.map { speaker in
            let label = show ? of(speaker, names) : nil
            defer { previous = label }
            return label?.name == previous?.name ? nil : label
        }
    }

    /// The label of every line of a saved session.
    ///
    /// - Parameter unknown: what to write above a line of an unknown speaker
    public static func forLines(_ lines: [TranscriptStore.Line], _ names: [Int: String],
                                unknown: String) -> [Label] {
        lines.map { line in
            let label = of(line.speaker, names)
            return Label(line: line.millis, speaker: label?.speaker ?? 0, name: label?.name ?? unknown,
                         color: label?.color ?? unknownColor)
        }
    }

    /// All numbers shown under the same name as `speaker`: they are renamed together.
    public static func sameName(_ speaker: Int, _ speakers: Set<Int>,
                                _ names: [Int: String]) -> Set<Int> {
        let name = displayName(speaker, names)
        let same = speakers.union(names.keys).filter { $0 > 0 && displayName($0, names) == name }
        return same.union([speaker])
    }

    /// The people of a session, lowest number first.
    public static func people(_ speakers: [Int], _ names: [Int: String]) -> [Person] {
        var seen: Set<String> = []
        return Set(speakers).sorted().compactMap { speaker in
            guard let label = of(speaker, names), seen.insert(label.name).inserted else { return nil }
            let count = speakers.filter { $0 > 0 && displayName($0, names) == label.name }.count
            return Person(label: label, sentences: count)
        }
    }
}
