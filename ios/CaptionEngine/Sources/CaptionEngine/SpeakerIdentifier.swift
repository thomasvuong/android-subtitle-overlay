import CaptionCore
import Foundation

/// Computes voices on its own queue while the sentence is still being spoken, so that the finished
/// caption hardly waits. All functions are called by the transcriber's thread.
final class SpeakerIdentifier {

    /// How long a finished caption may still wait for the voices.
    private static let maxExtraWait = 0.4
    /// Pieces that may queue up before new ones are skipped.
    private static let maxWaiting = 4

    private let queue = DispatchQueue(label: "voices", qos: .userInitiated)
    /// Used on the queue only; nil when the model is missing, then there are no speakers.
    private var extractor: VoiceExtractor?
    private let waiting = Waiting()
    private var grid = PieceGrid()
    private var pieces: [Pending] = []

    /// The pieces of a finished sentence, some still being computed.
    struct Job {
        fileprivate let pieces: [Pending]
    }

    /// How many pieces have not begun.
    private final class Waiting {
        private let lock = NSLock()
        private var number = 0

        var count: Int { lock.withLock { number } }

        func add(_ n: Int) {
            lock.withLock { number += n }
        }
    }

    fileprivate final class Pending {
        let start: Int
        let length: Int
        let done = DispatchSemaphore(value: 0)
        private let lock = NSLock()
        private var hasBegun = false
        private var isCancelled = false
        private var result: (voice: [Float], seconds: Double)?

        init(start: Int, length: Int) {
            self.start = start
            self.length = length
        }

        /// False when nobody wants the voice any more.
        func begin() -> Bool {
            lock.withLock {
                hasBegun = true
                return !isCancelled
            }
        }

        /// True when this stopped it before it began.
        func cancel() -> Bool {
            lock.withLock {
                let stopped = !hasBegun && !isCancelled
                isCancelled = true
                return stopped
            }
        }

        func finish(_ result: (voice: [Float], seconds: Double)?) {
            lock.withLock { self.result = result }
            done.signal()
        }

        func wait(until deadline: DispatchTime) -> (voice: [Float], seconds: Double)? {
            guard done.wait(timeout: deadline) == .success else { return nil }
            return lock.withLock { result }
        }
    }

    /// Returns at once; the model loads in the background so captions start as early as before.
    init(_ models: ModelFolder) {
        queue.async { [self] in
            do {
                extractor = try VoiceExtractor(models)
            } catch {
                EngineLog.error("Speaker model not loaded, captions go on without speakers: \(error)")
            }
        }
    }

    /// Hands over the pieces whose sound is complete by now. Call as the sentence grows; the next
    /// sentence begins by itself after `end`.
    func listen(_ segment: OpenSegment) {
        while let start = grid.next(size: segment.size, lead: segment.lead(segment.size)) {
            // Too slow to keep up: the next pieces overlap this one anyway
            if waiting.count >= Self.maxWaiting { continue }
            pieces.append(submit(start, segment.range(start, PieceGrid.length)))
        }
    }

    /// The sentence ends after `cut` samples; lead and tail are its ends without speech.
    func end(_ audio: [Float], lead: Int, tail: Int) -> Job {
        let speechEnd = audio.count - tail
        var kept: [Pending] = []
        var covered = lead
        for p in pieces {
            if PieceGrid.keeps(p.start, lead: lead, end: speechEnd, cut: audio.count) {
                kept.append(p)
                covered = p.start + p.length
            } else {
                cancel(p)
            }
        }
        if let last = PieceGrid.last(covered: covered, lead: lead, end: speechEnd) {
            kept.append(submit(last.start, Array(audio[last.start..<(last.start + last.length)])))
        }
        pieces = []
        grid = PieceGrid()
        return Job(pieces: kept)
    }

    private func submit(_ start: Int, _ speech: [Float]) -> Pending {
        let pending = Pending(start: start, length: speech.count)
        waiting.add(1)
        queue.async { [self] in
            guard pending.begin() else { return }
            waiting.add(-1)
            let began = DispatchTime.now()
            let voice = extractor?.voice(speech)
            pending.finish(voice.map { ($0, EngineLog.seconds(since: began)) })
        }
        return pending
    }

    private func cancel(_ p: Pending) {
        if p.cancel() { waiting.add(-1) }
    }

    /// Who said the sentence, from the pieces that are ready in time.
    func finish(_ job: Job, in session: VoiceSession) -> VoiceSession.Result {
        let began = DispatchTime.now()
        var seconds = 0.0
        var ready: [VoiceSession.Piece] = []
        for p in job.pieces {
            guard let result = p.wait(until: began + Self.maxExtraWait) else {
                cancel(p) // do not let old work pile up
                continue
            }
            seconds += result.seconds
            let piece = VoiceSession.Piece(voice: result.voice, startSec: Float(p.start) / Float(sampleRate),
                                           lengthSec: Float(p.length) / Float(sampleRate))
            if let piece { ready.append(piece) }
        }
        let waited = EngineLog.seconds(since: began)
        let sorting = DispatchTime.now()
        let result = session.add(ready)
        EngineLog.debug("pieces=\(ready.count)/\(job.pieces.count) speakers=\(result.turns.map(\.speaker)) "
            + "relabelled=\(result.relabels.count) "
            + "ms/piece=\(ready.isEmpty ? -1 : Int(seconds * 1000) / ready.count) waited=\(Int(waited * 1000)) "
            + "sorted=\(Int(EngineLog.seconds(since: sorting) * 1000))")
        return result
    }

    /// Waits for the piece being computed and frees the model.
    func close() {
        queue.sync { extractor = nil }
    }

    /// The segment held no words, so it must not become a speaker.
    func discard(_ job: Job) {
        job.pieces.forEach(cancel)
    }
}
