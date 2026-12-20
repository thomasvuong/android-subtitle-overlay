import AVFoundation
import CallKit
import CaptionCore
import CaptionEngine
import SwiftUI

/// The running conversation: what the caption screen shows and what its buttons do.
@MainActor
final class CaptionModel: ObservableObject {

    enum State: Equatable {
        case starting
        case listening
        case paused
        /// iOS gave the microphone to a phone call or another app.
        case interrupted
        case failed(String)
        /// The user has not allowed the microphone.
        case denied
    }

    struct Edit {
        /// Nil until the conversation has a file.
        var id: String?
        let original: [String]
        /// Sentences that arrived since editing began.
        var added = 0
        /// The sentence to select first.
        let selected: Int?
    }

    @Published private(set) var state = State.starting {
        didSet { keepScreenOn() }
    }
    /// The models are loaded; sound that arrived before is recognised late, but not lost.
    @Published private(set) var isReady = false
    /// The microphone gives only silence.
    @Published private(set) var isMuted = false
    @Published private(set) var rows: [SubtitleHistory.Row] = []
    @Published private(set) var live = ""
    @Published private(set) var edit: Edit?
    @Published var editText = ""
    @Published private(set) var notice: Notice?

    let recorder: TranscriptRecorder
    let memory: VoiceMemory

    private static let maxRestarts = 3
    private static let steadyAfter = 10.0
    private static let retryAfter = 5.0

    private var history = SubtitleHistory()
    private var shownSession = 0
    private var rawLive = ""
    private var engine: LiveTranscriber?
    private var source: AudioSource?
    private var events: AudioEvents?
    private let sound = SoundMonitor()
    private var timer: Timer?
    private var restarts = 0
    private var isChecking = false
    private var lastRetry = Date()
    private let calls = CXCallObserver()
    private var startedAt = Date()
    private let sink = Sink()

    init() {
        recorder = TranscriptRecorder(store: TranscriptStore(dir: AppFiles.transcripts), sink: sink)
        memory = VoiceMemory(bookFile: AppFiles.voiceBook, sessionDir: AppFiles.voices,
                             enabled: Settings.remembersVoices)
        recorder.voices = memory
        sink.model = self
    }

    var store: TranscriptStore { recorder.store }

    // --- listening ---

    func launch() {
        do {
            try AppFiles.prepare()
        } catch {
            show(Notice("Không chuẩn bị được chỗ lưu: \(error.localizedDescription)"))
        }
        events = AudioEvents { [weak self] in self?.handle($0) }
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.checkSound() }
        }
        recorder.begin()
        openEngine()
        #if DEBUG
        if TestOptions.isDenied { state = .denied; return }
        if TestOptions.isInterrupted { state = .interrupted; return }
        #endif
        listen()
    }

    private func openEngine() {
        do {
            let engine = LiveTranscriber(models: try AppFiles.models(), session: memory.newSession()) { [weak self] event, _ in
                // In the order of the events, and in step with the file, which editing relies on
                DispatchQueue.main.async { self?.take(event) }
            }
            self.engine = engine
            engine.start()
        } catch {
            state = .failed(error.localizedDescription)
        }
    }

    /// Starts or continues listening; asks for the microphone the first time.
    func listen() {
        if engine == nil {
            recorder.begin() // speaker numbers start again with a new engine
            openEngine()
        }
        guard engine != nil else { return }
        if usesMicrophone {
            switch AVAudioSession.sharedInstance().recordPermission {
            case .granted: break
            case .undetermined:
                AVAudioSession.sharedInstance().requestRecordPermission { [weak self] _ in
                    DispatchQueue.main.async { self?.listen() }
                }
                return
            default:
                state = .denied
                return
            }
        }
        restarts = 0
        startSource()
    }

    private var usesMicrophone: Bool {
        #if DEBUG
        return TestOptions.audio == nil
        #else
        return true
        #endif
    }

    private func makeSource() -> AudioSource {
        #if DEBUG
        if let file = TestOptions.audio { return FileSource(file) }
        #endif
        return MicSource()
    }

    private func startSource() {
        guard let engine else { return }
        do {
            let source = self.source ?? makeSource()
            self.source = source
            let sound = self.sound
            source.onSamples = { samples in
                sound.note(samples)
                engine.accept(samples)
            }
            sound.restart()
            try source.start()
            startedAt = Date()
            isMuted = false
            state = .listening
        } catch {
            stopSource()
            let isTaken = state == .interrupted || Self.meansTaken(error)
            state = isTaken ? .interrupted : .failed(error.localizedDescription)
        }
    }

    /// iOS refuses the microphone while a call or another app has it.
    private static func meansTaken(_ error: Error) -> Bool {
        let codes: [AVAudioSession.ErrorCode] = [.insufficientPriority, .cannotStartRecording, .isBusy,
                                                 .siriIsRecording, .cannotInterruptOthers]
        return codes.contains { $0.rawValue == (error as NSError).code }
    }

    private func stopSource() {
        source?.stop()
        // A recorder that was stopped may keep the sound format of a device that is gone
        if usesMicrophone { source = nil }
    }

    /// Stops the sound and saves the sentence being spoken.
    private func stopListening(_ next: State) {
        stopSource()
        isMuted = false
        state = next
        finishSentence()
    }

    /// Asks iOS for the time to write what was said when the app is in the background.
    private func finishSentence(then: @escaping () -> Void = {}) {
        let task = UIApplication.shared.beginBackgroundTask()
        let done = { [recorder] in
            then()
            recorder.checkpoint()
            UIApplication.shared.endBackgroundTask(task)
        }
        guard let engine else { return done() }
        engine.pause { DispatchQueue.main.async { done() } }
    }

    func pause() {
        stopListening(.paused)
    }

    private func handle(_ event: AudioEvents.Event) {
        guard usesMicrophone else { return }
        switch event {
        case .interrupted:
            if state == .listening { stopListening(.interrupted) }
        case .interruptionEnded:
            if state == .interrupted { listen() }
        case .changed:
            restartIfStopped()
        case .reset:
            let wasListening = state == .listening || state == .interrupted
            source = nil
            if wasListening { listen() }
        }
    }

    /// One new device causes several events, so this looks at the result a little later.
    private func restartIfStopped() {
        if isChecking { return }
        isChecking = true
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { [weak self] in
            guard let self else { return }
            self.isChecking = false
            if self.state == .listening, self.source?.isRunning != true { self.restart() }
        }
    }

    /// The recogniser keeps its sentence: only a moment of sound is missing.
    private func restart() {
        if Date().timeIntervalSince(startedAt) > Self.steadyAfter { restarts = 0 }
        restarts += 1
        if restarts > Self.maxRestarts {
            stopListening(.failed("Micro không hoạt động"))
            return
        }
        stopSource()
        source = nil
        startSource()
        if state != .listening { finishSentence() }
    }

    private func checkSound() {
        guard usesMicrophone else { return }
        if state == .interrupted { retry() }
        guard state == .listening else { return }
        switch sound.finding {
        case .fine: isMuted = false
        case .muted: isMuted = true
        case .missing: restart()
        }
    }

    /// iOS does not always say when the microphone is free again.
    private func retry() {
        guard Date().timeIntervalSince(lastRetry) > Self.retryAfter,
              UIApplication.shared.applicationState == .active,
              !calls.calls.contains(where: { !$0.hasEnded }) else { return }
        lastRetry = Date()
        listen()
    }

    func onPhase(_ phase: ScenePhase) {
        switch phase {
        case .active:
            keepScreenOn()
            guard usesMicrophone else { return }
            if state == .interrupted { listen() }
            if state == .denied && AVAudioSession.sharedInstance().recordPermission == .granted { listen() }
        case .background:
            recorder.checkpoint()
        default:
            break
        }
    }

    private func keepScreenOn() {
        UIApplication.shared.isIdleTimerDisabled = state == .listening
    }

    /// iOS ends the app: write the open sentence and let the library finish its work.
    func terminate() {
        guard let engine else { return }
        stopSource()
        var isDone = false
        finishSentence { isDone = true }
        let end = Date(timeIntervalSinceNow: 3)
        while !isDone && Date() < end { RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.02)) }
        recorder.finish()
        engine.stop()
    }

    // --- captions ---

    private func take(_ event: CaptionEvent) {
        switch event {
        case .ready:
            isReady = true
        case .partial(let text):
            rawLive = text
            renderLive()
        case .sentence(let turns):
            turns.forEach(add)
            refresh()
        case .failed(let error):
            engine = nil
            isReady = false
            stopSource()
            state = .failed(error.localizedDescription)
        }
    }

    private func add(_ turn: CaptionTurn) {
        let key = recorder.onSentence(turn.text, speaker: turn.speaker, turn: turn.turn, relabels: turn.relabels)
        followRecorder()
        history.append(turn.text, speaker: turn.speaker, key: key)
        if edit != nil {
            edit?.added += 1
            if edit?.id == nil { edit?.id = recorder.currentId }
        }
    }

    /// Takes over a new conversation, new names and lines that became someone else's.
    private func followRecorder() {
        let current = recorder.sessionNumber
        if current != shownSession {
            shownSession = current
            if edit != nil { // the edit belongs to the file that just ended
                _ = commitEdit()
                edit = nil
            }
            history.startSession()
        }
        history.setSpeakerNames(recorder.speakerNames)
        history.setSpeakers(recorder.changedSpeakers)
    }

    /// Call after names or lines were changed elsewhere.
    func refresh() {
        followRecorder()
        rows = history.rows
        renderLive()
    }

    private func renderLive() {
        live = history.liveRemainder(rawLive)
    }

    var textToCopy: String? { history.textToCopy }

    func copyAll() {
        guard let text = history.textToCopy else {
            show(Notice("Chưa có câu nào để chép"))
            return
        }
        UIPasteboard.general.string = text
        show(Notice("Đã sao chép toàn bộ"))
    }

    // --- the conversation ---

    /// The sentence being spoken still belongs to the old file.
    func startNew() {
        if recorder.currentId == nil && live.isEmpty {
            show(Notice("Bản này còn trống, cứ nói tiếp"))
            return
        }
        finishSentence { [weak self] in
            self?.recorder.startNew()
            self?.refresh()
        }
    }

    var name: String { recorder.currentName }

    func setName(_ name: String) {
        do {
            try recorder.setName(name)
            let clean = TranscriptStore.sanitizeName(name)
            show(Notice(clean.isEmpty ? "Đã lưu theo ngày giờ" : "Đã lưu với tên: \(clean)"))
        } catch {
            show(Notice("Không lưu được tên: \(error.localizedDescription)"))
        }
    }

    func deleted(_ id: String) {
        let isRunning = id == recorder.currentId
        recorder.onDeleted(id)
        if isRunning {
            edit = nil
            history.startSession()
        }
        refresh()
    }

    /// Renames a person in every sentence of the running conversation.
    func rename(_ label: SpeakerLabels.Label, session: Int, to name: String) {
        guard session == recorder.sessionNumber else {
            show(Notice("Đã sang bản mới. Mở “Bản đã lưu” để đổi tên trong bản cũ."))
            return
        }
        let numbers = SpeakerLabels.sameName(label.speaker, history.sessionSpeakers, recorder.speakerNames)
        do {
            let isRemembered = try recorder.setSpeakerNames(numbers.sorted(), name)
            refresh()
            show(Notice.renamed(name, isRemembered))
        } catch {
            show(Notice("Không lưu được tên: \(error.localizedDescription)"))
        }
    }

    var sessionNumber: Int { recorder.sessionNumber }

    // --- editing ---

    func startEditing(_ row: Int? = nil) {
        guard edit == nil else { return }
        refresh()
        let lines = history.lines
        edit = Edit(id: recorder.currentId, original: lines, selected: rows.firstIndex { $0.id == row })
        editText = CaptionEditing.text(lines)
    }

    /// False when the file could not be written; the text stays open then.
    private func commitEdit() -> Bool {
        guard let edit else { return true }
        let edited = CaptionEditing.splitLines(editText)
        if edited == edit.original { return true }
        do {
            let keys = try edit.id.map {
                try store.replaceTail($0, original: edit.original, added: edit.added, edited: edited)
            } ?? recorder.addTyped(edited)
            history.replaceSession(edited, added: edit.added, keys: keys)
            show(Notice("Đã lưu phần sửa"))
            return true
        } catch {
            show(Notice("Không lưu được phần sửa: \(error.localizedDescription)"))
            return false
        }
    }

    func finishEditing() {
        if commitEdit() { cancelEditing() }
    }

    func cancelEditing() {
        edit = nil
        refresh()
    }

    // --- messages ---

    func show(_ notice: Notice) {
        self.notice = notice
        UIAccessibility.post(notification: .announcement, argument: notice.text)
        DispatchQueue.main.asyncAfter(deadline: .now() + notice.seconds) { [weak self] in
            if self?.notice?.id == notice.id { self?.notice = nil }
        }
    }

    func dismissNotice() {
        notice = nil
    }
}

/// Passes on what the recorder says, which may come from any thread.
private final class Sink: RecorderSink, @unchecked Sendable {
    weak var model: CaptionModel?

    private func show(_ text: String) {
        DispatchQueue.main.async { [weak self] in self?.model?.show(Notice(text)) }
    }

    func onError(_ error: Error) {
        show("Không lưu được: \(error.localizedDescription)")
    }

    func onIgnored(_ reason: String) {
        NSLog("Recorder: %@", reason)
    }

    func onSaved(_ session: TranscriptStore.Session) {
        show("Đã lưu: \(session.displayName)")
    }
}
