import CaptionCore
import Foundation

/// What one person said in a finished sentence.
public struct CaptionTurn {
    public let text: String
    /// Number within the conversation, 0 when unknown.
    public let speaker: Int
    /// Number of the turn in the `VoiceSession`.
    public let turn: Int
    /// Earlier turns that turned out to be someone else's.
    public let relabels: [Int: Int]
}

public enum CaptionEvent {
    /// The models are loaded.
    case ready
    /// The sentence being spoken, after the last words before it.
    case partial(String)
    case sentence([CaptionTurn])
    case failed(Error)
}

/// Live captions from 16 kHz mono sound, wherever it comes from. Works on one thread of its own and
/// sends the events from there, each with the number of samples heard so far.
public final class LiveTranscriber: @unchecked Sendable {

    private static let window = LevelCut.window
    private static let preRollSamples = 9600
    private static let decodeInterval = 6400
    private static let minDecode = 8000
    private static let maxSegment = 192_000
    private static let previousWords = 10

    private enum Work {
        case audio([Float])
        /// The sound stops here: send what was said of the open sentence.
        case pause(() -> Void)
        case session(VoiceSession)
    }

    private let models: ModelFolder
    private let send: (CaptionEvent, Int) -> Void

    private let condition = NSCondition()
    private var queue: [Work] = []
    private var isStopped = false
    private let ended = DispatchSemaphore(value: 0)

    // Everything below belongs to the worker thread
    private var recognizer: Recognizer!
    private var detector: SpeechDetector!
    private var speakers: SpeakerIdentifier!
    private var voices: VoiceSession
    private var heard = 0
    private var pending: [Float] = []
    private var preRoll: [Float] = []
    private var segment = OpenSegment()
    private var ghosts = GhostFilter()
    private var inSegment = false
    private var lastDecodeSize = 0
    private var previousText = ""
    private var lastSent = ""
    /// Latest interim text of the open sentence, in case the last decoding finds nothing.
    private var openPartial = ""

    public init(models: ModelFolder, session: VoiceSession, onEvent: @escaping (CaptionEvent, Int) -> Void) {
        self.models = models
        voices = session
        send = onEvent
    }

    /// Loads the models and begins; sound that arrives meanwhile is kept.
    public func start() {
        let thread = Thread { [self] in run() }
        thread.name = "Captions"
        thread.qualityOfService = .userInitiated
        thread.stackSize = 4 << 20
        thread.start()
    }

    public func accept(_ samples: [Float]) {
        add(.audio(samples))
    }

    /// Finishes the open sentence; `done` is called after its event. Sound may follow later.
    public func pause(_ done: @escaping () -> Void) {
        add(.pause(done))
    }

    /// Another conversation: speaker numbers start again. Call `pause` before.
    public func use(_ session: VoiceSession) {
        add(.session(session))
    }

    /// Ends the thread and waits for the work in progress. Call it before the process exits: the
    /// library must not be computing while it is taken down.
    public func stop() {
        condition.withLock {
            isStopped = true
            condition.signal()
        }
        ended.wait()
        ended.signal() // for another call
    }

    private func add(_ work: Work) {
        let taken = condition.withLock {
            if isStopped { return false }
            queue.append(work)
            condition.signal()
            return true
        }
        if !taken { runCallbacks([work]) }
    }

    // --- worker thread ---

    private func run() {
        defer { ended.signal() }
        do {
            recognizer = try Recognizer(models)
            detector = try SpeechDetector(models)
            speakers = SpeakerIdentifier(models)
        } catch {
            condition.withLock { isStopped = true }
            send(.failed(error), 0)
            runCallbacks(take() ?? [])
            return
        }
        send(.ready, 0)
        while let batch = take() { autoreleasepool { handle(batch) } }
        speakers.close()
    }

    /// Waits for work; nil when stopped and nothing is left that somebody waits for.
    private func take() -> [Work]? {
        condition.withLock {
            while queue.isEmpty && !isStopped { condition.wait() }
            let batch = queue
            queue = []
            return batch.isEmpty ? nil : batch
        }
    }

    private func runCallbacks(_ batch: [Work]) {
        for case .pause(let done) in batch { done() }
    }

    private func handle(_ batch: [Work]) {
        for work in batch {
            switch work {
            case .audio(let samples):
                pending += samples
                heard += samples.count
                detect()
            case .pause(let done):
                finishOpenSentence()
                done()
            case .session(let session):
                voices = session
            }
        }
        decodeIfDue()
    }

    private func detect() {
        var read = 0
        while pending.count - read >= Self.window {
            let window = Array(pending[read..<(read + Self.window)])
            read += Self.window
            handle(window, isSpeech: detector.isSpeech(window))
        }
        pending.removeFirst(read)
    }

    private func handle(_ window: [Float], isSpeech: Bool) {
        if !inSegment {
            if isSpeech {
                segment.begin(preRoll)
                _ = segment.add(window)
                preRoll = []
                inSegment = true
                lastDecodeSize = 0
                openPartial = ""
            } else {
                preRoll = (preRoll + window).suffix(Self.preRollSamples)
            }
            return
        }
        let isPause = segment.add(window)
        speakers.listen(segment)
        if !isSpeech {
            finishSegment(segment.size, goesOn: false)
        } else if isPause {
            finishSegment(segment.pauseCut, goesOn: true)
        } else if segment.size >= Self.maxSegment {
            finishSegment(segment.quietestCut, goesOn: true)
        }
    }

    private func decodeIfDue() {
        guard inSegment, segment.size >= Self.minDecode,
              segment.size - lastDecodeSize >= Self.decodeInterval else { return }
        lastDecodeSize = segment.size
        let text = withoutGhost(recognizer.decode(segment.first(segment.size)).text, segment.size)
        if !text.isEmpty {
            openPartial = text
            show(CaptionText.join(previousText, text))
        }
    }

    /// Sends out the first `cut` samples as a sentence. When the segment goes on (the voice detector
    /// still hears speech), the rest is kept as the start of the next sentence.
    private func finishSegment(_ cut: Int, goesOn: Bool) {
        let audio = segment.first(cut)
        // Before the decoding, so the last piece is computed next to it and the caption hardly waits
        let job = speakers.end(audio, lead: segment.lead(cut), tail: segment.tail(cut))
        let decoded = recognizer.decode(audio)
        let text = withoutGhost(decoded.text, cut)
        openPartial = ""
        if text.isEmpty {
            speakers.discard(job)
        } else {
            ghosts.onSent(segment.peak(cut))
            sendTurns(decoded, job)
            previousText = CaptionText.lastWords(CaptionText.join(previousText, text), Self.previousWords)
            show(previousText)
        }
        lastDecodeSize = 0
        if goesOn {
            segment.continueAfter(cut)
            return
        }
        preRoll = audio.suffix(Self.preRollSamples)
        segment.clear()
        inSegment = false
    }

    /// One turn per person who spoke in the sentence.
    private func sendTurns(_ decoded: Recognizer.Decoded, _ job: SpeakerIdentifier.Job) {
        let who = speakers.finish(job, in: voices)
        let parts = TurnSplitter.split(decoded.text, tokens: decoded.tokens, timestamps: decoded.timestamps,
                                       turns: who.turns)
        for part in parts where part.turnIds.count > 1 { voices.join(part.turnIds, speaker: part.speaker) }
        send(.sentence(parts.enumerated().map { i, part in
            CaptionTurn(text: part.text, speaker: part.speaker, turn: part.turnIds[0],
                        relabels: i == 0 ? who.relabels : [:])
        }), heard)
    }

    /// Empty instead of a word invented from the pause after a cut.
    private func withoutGhost(_ text: String, _ cut: Int) -> String {
        ghosts.isGhost(text, continued: segment.isContinued, peak: segment.peak(cut)) ? "" : text
    }

    private func show(_ text: String) {
        if text == lastSent { return }
        lastSent = text
        send(.partial(text), heard)
    }

    /// The sound ends in mid-sentence: what was said so far must not be lost.
    private func finishOpenSentence() {
        if inSegment {
            let shown = openPartial
            let before = previousText
            finishSegment(segment.size, goesOn: false)
            if !shown.isEmpty && previousText == before {
                send(.sentence([CaptionTurn(text: shown, speaker: voices.last, turn: VoiceSession.noTurn,
                                            relabels: [:])]), heard)
            }
        }
        detector.reset()
        ghosts.reset()
        pending = []
        preRoll = []
        previousText = ""
        lastSent = ""
        openPartial = ""
        send(.partial(""), heard)
    }
}
