/// Divides the text of a sentence among the people who said it, always between two words.
public enum TurnSplitter {

    /// The best gap between words is looked for this close to the change of voice.
    private static let searchSec: Float = 0.6

    /// What one person said.
    public struct Part {
        public let text: String
        public let speaker: Int
        /// Start of its first word in the audio; 0 for the first part.
        public let startSec: Float
        /// The turns it consists of, at least one.
        public let turnIds: [Int]
    }

    private struct Word {
        let start: Float
        /// Time since the token before it.
        let gap: Float
    }

    /// Consecutive turns that share their words.
    private struct Group {
        let firstWord: Int
        var turns: [VoiceSession.Turn]

        /// Whoever has most seconds; the first one when equal.
        var speaker: Int {
            var seconds: [Int: Float] = [:]
            for t in turns { seconds[t.speaker, default: 0] += t.seconds }
            var best = turns[0].speaker
            for t in turns where seconds[t.speaker]! > seconds[best]! { best = t.speaker }
            return best
        }
    }

    /// - Parameters:
    ///   - tokens: pieces of words; one that starts with "▁" or a space starts a word
    ///   - timestamps: start of each token in seconds
    /// - Returns: one part when the text cannot be divided; never empty
    public static func split(_ text: String, tokens: [String], timestamps: [Float],
                             turns: [VoiceSession.Turn]) -> [Part] {
        let words = JavaText.words(text)
        let times = self.words(tokens, timestamps)
        let canSplit = times.count == words.count
        var groups: [Group] = []
        for turn in turns {
            let word = groups.isEmpty ? 0 : canSplit ? firstWord(from: turn.startSec, times) : -1
            if groups.isEmpty || word > groups[groups.count - 1].firstWord {
                groups.append(Group(firstWord: word, turns: [turn]))
            } else {
                groups[groups.count - 1].turns.append(turn)
            }
        }
        return parts(words, times, withoutRepeats(groups))
    }

    private static func words(_ tokens: [String], _ timestamps: [Float]) -> [Word] {
        if tokens.count != timestamps.count { return [] }
        var out: [Word] = []
        var starts = true
        for (i, token) in tokens.enumerated() {
            let first = token.unicodeScalars.first
            starts = starts || first == "▁" || first == " "
            let blank = token.unicodeScalars.allSatisfy { $0 == "▁" || $0.value <= 32 }
            if !starts || blank { continue }
            out.append(Word(start: timestamps[i], gap: i == 0 ? 0 : timestamps[i] - timestamps[i - 1]))
            starts = false
        }
        return out
    }

    /// The word the voice from `boundary` on begins with; -1 when no word was heard of it.
    private static func firstWord(from boundary: Float, _ words: [Word]) -> Int {
        var close = -1, nearest = 0
        for i in words.indices {
            let distance = abs(words[i].start - boundary)
            if distance < abs(words[nearest].start - boundary) { nearest = i }
            // The first word has nothing before it, so it is only taken when it stands alone
            if distance <= searchSec && (close <= 0 || words[i].gap > words[close].gap) { close = i }
        }
        if close >= 0 { return close }
        return words[words.count - 1].start < boundary ? -1 : nearest
    }

    private static func withoutRepeats(_ groups: [Group]) -> [Group] {
        var out: [Group] = []
        for g in groups {
            if let previous = out.last, previous.speaker == g.speaker {
                out[out.count - 1].turns += g.turns
            } else {
                out.append(g)
            }
        }
        return out
    }

    private static func parts(_ words: [String], _ times: [Word], _ groups: [Group]) -> [Part] {
        groups.indices.map { g in
            let group = groups[g]
            let end = g + 1 < groups.count ? groups[g + 1].firstWord : words.count
            return Part(text: JavaText.capitalised(words[group.firstWord..<end].joined(separator: " ")),
                        speaker: group.speaker,
                        startSec: g == 0 ? 0 : times[group.firstWord].start,
                        turnIds: group.turns.map(\.id))
        }
    }
}
