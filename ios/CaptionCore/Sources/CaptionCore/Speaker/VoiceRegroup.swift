/// After one line was given to another person: finds more lines that sound like that person. The
/// person who lost it may still be several people, so the lines are split in two by voice, and the
/// side with the given line again, as long as its halves are clearly two voices.
enum VoiceRegroup {

    /// Halves more alike than this (cosine) are one voice: nothing to move.
    private static let oneVoice: Float = 0.5
    /// The same for splitting the side with the given line again.
    private static let oneVoiceAgain: Float = 0.4
    /// A line must be this much closer to the given line's half (cosine) to move.
    private static let margin: Float = 0.1
    private static let minLines = 3
    private static let longestStarts = 6
    private static let rounds = 12

    /// A line; the seed is all lines of the target together.
    private struct Item {
        let key: Int64
        let seed: Bool
        let sum: [Float]
        let unit: [Float]
        let seconds: Float

        init?(_ key: Int64, seed: Bool, _ voice: VoiceSum?) {
            guard let voice, let sum = voice.sum, let unit = voice.unit else { return nil }
            self.key = key
            self.seed = seed
            self.sum = sum
            self.unit = unit
            seconds = voice.seconds
        }
    }

    /// Items sorted to two sides.
    private struct Split {
        let first: [Bool]
        let firstVoice: [Float]
        let secondVoice: [Float]
        let seedIsFirst: Bool
        /// How well every side holds together.
        let score: Float

        init(_ items: [Item], _ first: [Bool]) {
            self.first = first
            let a = Self.sum(items, first, side: true), b = Self.sum(items, first, side: false)
            firstVoice = Self.unit(a)
            secondVoice = Self.unit(b)
            score = Self.length(a) + Self.length(b)
            seedIsFirst = zip(items, first).contains { $0.seed && $1 }
        }

        private static func sum(_ items: [Item], _ first: [Bool], side: Bool) -> [Float] {
            var out = [Float](repeating: 0, count: items[0].sum.count)
            for (item, isFirst) in zip(items, first) where isFirst == side {
                VoiceClusters.add(item.sum, to: &out)
            }
            return out
        }

        /// Voices that cancel out are like nobody.
        private static func unit(_ sum: [Float]) -> [Float] {
            VoiceMean.normalise(sum) ?? [Float](repeating: 0, count: sum.count)
        }

        private static func length(_ v: [Float]) -> Float {
            Float(Double(VoiceClusters.dot(v, v)).squareRoot())
        }
    }

    /// - Parameters:
    ///   - voices: voice per line; lines without one are never moved
    ///   - target: lines of the person who got a line
    ///   - rest: lines of the person who lost it
    ///   - pinned: lines the user assigned by hand: they stay where they are
    /// - Returns: the lines of `rest` that sound like the target
    static func similar(_ voices: [Int64: VoiceSum], target: Set<Int64>, rest: Set<Int64>,
                        pinned: Set<Int64>) -> Set<Int64> {
        let items = items(voices, target, rest)
        if items.isEmpty { return [] }
        var side = sideOfSeed(items, oneVoice)
        if side.count == 1 { return [] }
        while true {
            let smaller = sideOfSeed(side, oneVoiceAgain)
            if smaller.count == 1 || smaller.count == side.count { break }
            side = smaller
        }
        return Set(side.filter { !$0.seed && !pinned.contains($0.key) }.map(\.key))
    }

    /// In the order of the lines, the seed at its first one; empty when the target has no voice.
    private static func items(_ voices: [Int64: VoiceSum], _ target: Set<Int64>,
                              _ rest: Set<Int64>) -> [Item] {
        var sum = VoiceSum()
        for key in target.sorted() { sum.add(voices[key]) }
        guard let first = target.min(), let seed = Item(first, seed: true, sum) else { return [] }
        let others = rest.sorted().compactMap { Item($0, seed: false, voices[$0]) }
        let before = others.prefix { $0.key < first }
        return before + [seed] + others.dropFirst(before.count)
    }

    /// The seed and all items clearly on its side; only the seed when there are no two voices.
    private static func sideOfSeed(_ items: [Item], _ oneVoice: Float) -> [Item] {
        guard let split = bestSplit(items),
              VoiceClusters.dot(split.firstVoice, split.secondVoice) <= oneVoice else {
            return items.filter(\.seed)
        }
        return items.filter { $0.seed || leaning($0, split) > margin }
    }

    /// How much closer the item is to the seed's side than to the other one.
    private static func leaning(_ item: Item, _ split: Split) -> Float {
        let toFirst = VoiceClusters.dot(item.unit, split.firstVoice)
            - VoiceClusters.dot(item.unit, split.secondVoice)
        return split.seedIsFirst ? toFirst : -toFirst
    }

    /// Nil when no start leads to two sides.
    private static func bestSplit(_ items: [Item]) -> Split? {
        if items.count < minLines { return nil }
        var best: Split?
        for start in starts(items) {
            guard let split = split(items, from: start) else { continue }
            if best == nil || split.score > best!.score { best = split }
        }
        return best
    }

    /// The seed and the longest items.
    private static func starts(_ items: [Item]) -> [Int] {
        let longest = items.indices.sorted {
            items[$0].seconds != items[$1].seconds ? items[$0].seconds > items[$1].seconds : $0 < $1
        }
        return Set(longest.prefix(longestStarts) + items.indices.filter { items[$0].seed }).sorted()
    }

    /// 2-means from this item and the one least like it.
    private static func split(_ items: [Item], from start: Int) -> Split? {
        var a = items[start].unit
        var b = leastLike(a, items)
        var split: Split?
        for _ in 0..<rounds {
            let first = items.map { VoiceClusters.dot($0.unit, a) > VoiceClusters.dot($0.unit, b) }
            if !first.contains(true) || !first.contains(false) || first == split?.first { break }
            let next = Split(items, first)
            a = next.firstVoice
            b = next.secondVoice
            split = next
        }
        return split
    }

    private static func leastLike(_ voice: [Float], _ items: [Item]) -> [Float] {
        var out = voice
        var least = Float.greatestFiniteMagnitude
        for item in items {
            let s = VoiceClusters.dot(item.unit, voice)
            if s < least {
                least = s
                out = item.unit
            }
        }
        return out
    }
}
