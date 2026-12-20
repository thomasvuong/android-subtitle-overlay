/// Sorts short pieces of speech by voice, looking at all of them at once. The constants were tuned
/// on Vietnamese voices after `VoiceMean.centre` and only fit such embeddings.
enum VoiceClusters {

    static let maxPeople = 8
    /// Groups of pieces are joined while their average cosine is at least this.
    private static let tJoin = 0.14
    /// Less speech than this does not make a person.
    private static let minPersonSec = 4.5
    /// Groups whose average voices are this close are one person.
    private static let tSamePerson = 0.45
    /// Price of a change of person inside a sentence.
    private static let changeCost = 0.1
    private static let rounds = 3
    private static let none: Float = -9

    /// - Parameters:
    ///   - e: unit-length voice of each piece
    ///   - sec: how much each piece counts
    ///   - sentence: sentence of each piece; pieces of one sentence are in order
    /// - Returns: for each piece its person 0, 1, ... in order of first appearance
    static func label(_ e: [[Float]], _ sec: [Float], _ sentence: [Int]) -> [Int] {
        if e.isEmpty { return [] }
        var groups = join(e)
        var people = longEnough(groups, sec)
        mergeAlike(e, &groups, &people)
        var centres = centres(e, groups, people)
        for _ in 0..<rounds {
            var path = path(scores(e, centres), sentence)
            centres = withEnoughSpeech(path, sec, centres.count).map { centres[$0] }
            path = Self.path(scores(e, centres), sentence)
            let used = used(path, centres.count)
            centres = used.count == centres.count ? Self.centres(e, path, used)
                : used.map { centres[$0] }
        }
        return inOrderOfAppearance(path(scores(e, centres), sentence))
    }

    // --- joining groups ---

    /// Similarities of all pairs of groups; row and column i belong to the group named i.
    private struct Table {
        let n: Int
        var s: [Float]

        init(_ e: [[Float]]) {
            n = e.count
            s = [Float](repeating: VoiceClusters.none, count: n * n)
            for first in stride(from: 0, to: n, by: 8) {
                fill(e, first..<min(n, first + 8))
            }
            for i in 0..<n { s[i * n + i] = VoiceClusters.none }
        }

        /// Eight columns at a time, each added up in the same order as `dot`.
        private mutating func fill(_ e: [[Float]], _ columns: Range<Int>) {
            let dim = e[0].count
            var side = [SIMD8<Float>](repeating: .zero, count: dim)
            for (lane, j) in columns.enumerated() {
                for d in 0..<dim { side[d][lane] = e[j][d] }
            }
            for i in columns.lowerBound..<n {
                var sum = SIMD8<Float>.zero
                for d in 0..<dim { sum += side[d] * e[i][d] }
                for (lane, j) in columns.enumerated() {
                    s[i * n + j] = sum[lane]
                    s[j * n + i] = sum[lane]
                }
            }
        }

        subscript(i: Int, j: Int) -> Float {
            get { s[i * n + j] }
            set { s[i * n + j] = newValue }
        }

        /// The first of the highest in the row. Runs very often, so it looks at 16 at a time.
        func best(_ row: Int) -> Int {
            s.withUnsafeBufferPointer { all in
                let values = UnsafeRawBufferPointer(all)
                var highest = SIMD16<Float>(repeating: -.infinity)
                let blocks = n / 16 * 16
                for at in stride(from: 0, to: blocks, by: 16) {
                    let block = values.loadUnaligned(fromByteOffset: (row * n + at) * 4, as: SIMD16<Float>.self)
                    highest.replace(with: block, where: block .> highest)
                }
                let line = all[(row * n)..<((row + 1) * n)]
                var top = highest.max()
                for v in line.dropFirst(blocks) where v > top { top = v }
                return (line.firstIndex(of: top) ?? line.startIndex) - line.startIndex
            }
        }
    }

    /// Average linkage: the group of each piece, named after the group's first piece.
    private static func join(_ e: [[Float]]) -> [Int] {
        let n = e.count
        var s = Table(e)
        var size = [Int](repeating: 1, count: n)
        var alive = [Bool](repeating: true, count: n)
        var group = Array(0..<n)
        var partner = (0..<n).map { s.best($0) } // per row, so a round need not scan everything
        for _ in 0..<(n - 1) {
            var i = -1
            for r in 0..<n where alive[r] && (i < 0 || s[r, partner[r]] > s[i, partner[i]]) { i = r }
            var j = partner[i]
            if Double(s[i, j]) < tJoin { break }
            if i > j { swap(&i, &j) }
            joinRows(&s, i, j, &size, &alive)
            for k in 0..<n where group[k] == j { group[k] = i }
            updatePartners(s, i, j, alive, &partner)
        }
        return group
    }

    /// Row i becomes the average over both groups; row j is gone.
    private static func joinRows(_ s: inout Table, _ i: Int, _ j: Int, _ size: inout [Int],
                                 _ alive: inout [Bool]) {
        let a = Float(size[i]), b = Float(size[j])
        for k in 0..<s.n where alive[k] && k != i && k != j {
            let mean = (s[i, k] * a + s[j, k] * b) / (a + b)
            s[i, k] = mean
            s[k, i] = mean
            s[k, j] = none
        }
        s[i, j] = none
        for k in 0..<s.n { s[j, k] = none }
        size[i] += size[j]
        alive[j] = false
    }

    private static func updatePartners(_ s: Table, _ i: Int, _ j: Int, _ alive: [Bool],
                                       _ partner: inout [Int]) {
        for k in 0..<s.n where alive[k] {
            let p = partner[k]
            if k == i || p == i || p == j {
                partner[k] = s.best(k)
            } else if s[k, i] > s[k, p] || (s[k, i] == s[k, p] && i < p) {
                partner[k] = i
            }
        }
    }

    /// Groups with enough speech, longest first; the longest one when none has.
    private static func longEnough(_ groups: [Int], _ sec: [Float]) -> [Int] {
        let total = secondsOf(groups, sec, groups.count)
        let sorted = used(groups, groups.count).sorted {
            total[$0] != total[$1] ? total[$0] > total[$1] : $0 < $1
        }
        let long = sorted.filter { total[$0] >= minPersonSec }.prefix(maxPeople)
        return long.isEmpty ? [sorted[0]] : Array(long)
    }

    private static func mergeAlike(_ e: [[Float]], _ groups: inout [Int], _ people: inout [Int]) {
        while people.count > 1 {
            let c = centres(e, groups, people)
            var a = 0, b = 1
            for i in c.indices {
                for j in (i + 1)..<max(c.count, i + 1) where dot(c[i], c[j]) > dot(c[a], c[b]) {
                    a = i
                    b = j
                }
            }
            if Double(dot(c[a], c[b])) < tSamePerson { return }
            let from = people.remove(at: b), to = people[a]
            for k in groups.indices where groups[k] == from { groups[k] = to }
        }
    }

    // --- people ---

    private static func centres(_ e: [[Float]], _ groups: [Int], _ wanted: [Int]) -> [[Float]] {
        wanted.map { group in
            var sum = [Float](repeating: 0, count: e[0].count)
            for i in groups.indices where groups[i] == group { add(e[i], to: &sum) }
            return VoiceMean.normalise(sum) ?? sum
        }
    }

    static func scores(_ e: [[Float]], _ centres: [[Float]]) -> [[Float]] {
        e.map { v in centres.map { dot(v, $0) } }
    }

    /// For each piece the person of the best path, where a change inside a sentence has a price.
    static func path(_ scores: [[Float]], _ sentence: [Int]) -> [Int] {
        let n = scores.count
        var out = [Int](repeating: 0, count: n)
        var from: [[Int]] = []
        from.reserveCapacity(n)
        var best: [Double] = []
        for i in 0..<n {
            let first = i == 0 || sentence[i] != sentence[i - 1]
            let k = scores[i].count
            var next = [Double](repeating: 0, count: k)
            var origin = [Int](repeating: 0, count: k)
            let b = first ? 0 : argmax(best)
            for c in 0..<k {
                let stays = first || best[c] >= best[b] - changeCost
                origin[c] = stays ? c : b
                next[c] = (first ? 0 : stays ? best[c] : best[b] - changeCost) + Double(scores[i][c])
            }
            from.append(origin)
            best = next
            if i == n - 1 || sentence[i + 1] != sentence[i] {
                trace(&out, from, sentence, i, argmax(best))
            }
        }
        return out
    }

    private static func trace(_ out: inout [Int], _ from: [[Int]], _ sentence: [Int], _ end: Int,
                              _ person: Int) {
        var c = person
        var i = end
        while i >= 0 && sentence[i] == sentence[end] {
            out[i] = c
            c = from[i][c]
            i -= 1
        }
    }

    private static func withEnoughSpeech(_ path: [Int], _ sec: [Float], _ count: Int) -> [Int] {
        let total = secondsOf(path, sec, count)
        var pieces = [Int](repeating: 0, count: count)
        for p in path { pieces[p] += 1 }
        let long = (0..<count).filter { total[$0] >= minPersonSec }
        return long.isEmpty ? [argmax(pieces)] : long
    }

    private static func secondsOf(_ groups: [Int], _ sec: [Float], _ count: Int) -> [Double] {
        var out = [Double](repeating: 0, count: count)
        for (i, g) in groups.enumerated() { out[g] += Double(sec[i]) }
        return out
    }

    /// The values that occur in `groups`, ascending.
    private static func used(_ groups: [Int], _ count: Int) -> [Int] {
        var seen = [Bool](repeating: false, count: count)
        for g in groups { seen[g] = true }
        return (0..<count).filter { seen[$0] }
    }

    private static func inOrderOfAppearance(_ labels: [Int]) -> [Int] {
        var order: [Int: Int] = [:]
        return labels.map { label in
            if let seen = order[label] { return seen }
            order[label] = order.count
            return order.count - 1
        }
    }

    /// The first of the highest ones.
    private static func argmax<T: Comparable>(_ v: [T]) -> Int {
        var best = 0
        for i in v.indices where v[i] > v[best] { best = i }
        return best
    }

    /// Added up one after the other in single precision, as on Android.
    static func dot(_ a: [Float], _ b: [Float]) -> Float {
        precondition(a.count <= b.count)
        return a.withUnsafeBufferPointer { x in
            b.withUnsafeBufferPointer { y in
                var s: Float = 0
                for i in 0..<x.count { s += x[i] * y[i] }
                return s
            }
        }
    }

    static func add(_ v: [Float], to sum: inout [Float]) {
        for i in sum.indices { sum[i] += v[i] }
    }
}
