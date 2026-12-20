/// Finds which old sentence each edited sentence stems from, so it can keep its time and speaker.
enum EditMapping {

    /// For every edited sentence the index of the old one: untouched sentences map to themselves,
    /// changed ones to the line they replace. All nil when there was no old sentence.
    static func sources(_ old: [String], _ edited: [String]) -> [Int?] {
        let limit = min(old.count, edited.count)
        var head = 0
        while head < limit && old[head] == edited[head] { head += 1 }
        var tail = 0
        while tail < limit - head
                && old[old.count - 1 - tail] == edited[edited.count - 1 - tail] { tail += 1 }
        return edited.indices.map { i in
            if old.isEmpty { return nil }
            let from = i >= edited.count - tail ? old.count - (edited.count - i)
                : min(i, old.count - tail - 1)
            return max(0, from)
        }
    }

    /// For every old sentence the edited one that takes its place: the unchanged one if there is
    /// one, else the first that stems from it; nil when it was deleted.
    static func heirs(_ sources: [Int?], _ old: [String], _ edited: [String]) -> [Int?] {
        var out = [Int?](repeating: nil, count: old.count)
        for (i, source) in sources.enumerated() {
            guard let from = source else { continue }
            guard let heir = out[from] else {
                out[from] = i
                continue
            }
            if old[from] == edited[i] && old[from] != edited[heir] { out[from] = i }
        }
        return out
    }
}
