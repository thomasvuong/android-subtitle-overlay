/// Everything heard of one voice: embeddings added up, weighted by their seconds.
struct VoiceSum {

    /// Not unit length; nil until something was added.
    private(set) var sum: [Float]?
    private(set) var seconds: Float = 0

    init() {}

    init(sum: [Float], seconds: Float) {
        self.sum = sum
        self.seconds = seconds
    }

    mutating func add(_ voice: [Float], _ seconds: Float) {
        add(voice, weight: seconds, seconds: seconds)
    }

    mutating func add(_ other: VoiceSum?) {
        if let other, let sum = other.sum { add(sum, weight: 1, seconds: other.seconds) }
    }

    private mutating func add(_ v: [Float], weight: Float, seconds more: Float) {
        var total = sum ?? [Float](repeating: 0, count: v.count)
        sum = nil // so that the array is not copied
        for i in total.indices { total[i] += v[i] * weight }
        sum = total
        seconds += more
    }

    /// Nil when there is no usable voice.
    var unit: [Float]? { VoiceMean.normalise(sum) }
}
