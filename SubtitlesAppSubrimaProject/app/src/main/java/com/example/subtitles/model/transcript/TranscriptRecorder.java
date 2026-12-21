package com.example.subtitles.model.transcript;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import com.example.subtitles.model.audio.AacFileEncoder;
import com.example.subtitles.model.audio.SessionAudio;
import com.example.subtitles.model.send.SendScheduler;
import com.example.subtitles.model.transcription.speaker.VoiceMemory;
import com.example.subtitles.model.transcription.speaker.VoiceSession;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Saves every finalized sentence of the running subtitle session. The file is created lazily on
 * the first sentence, so a session in which nothing was said leaves nothing behind.
 */
public final class TranscriptRecorder {

    private static final String TAG = "TranscriptRecorder";
    /** After a silence this long the next sentence belongs to another conversation. */
    public static final String PREF_RECORD_VOICE = "pref_record_voice";
    private static final String PREFS = "subrima_prefs";
    private static final int SAMPLE_RATE = 16000;
    static final long NEW_FILE_AFTER_MILLIS = 10 * 60 * 1000L;

    /** How often the voices of a running session are written, so a killed app loses little. */
    static final long VOICE_SAVE_MILLIS = 15_000L;

    /** Recognises people across sessions. Every file gets the voices heard in it beside its text. */
    public interface Voices {
        /** Names of the running session by speaker, also of remembered people; may change. */
        Map<Integer, String> recognised();

        /** Every number of the running session that means somebody. */
        Set<Integer> numbers();

        /** Keeps the voices of these new lines (line key to turn) beside the text. */
        void save(String id, Map<Long, Integer> turnOfLine) throws IOException;

        /**
         * The user gave {@code numbers} one name (or took it away).
         *
         * @param savedLines speaker per line key; null for the running session
         * @return true when the voice will be recognised next time
         */
        boolean named(String id, Map<Long, Integer> savedLines, Collection<Integer> numbers,
                      Map<Integer, String> before, Map<Integer, String> after) throws IOException;

        /**
         * Turns of the running session belong to this speaker.
         *
         * @param byHand the user said so about each of them
         */
        void assigned(Collection<Integer> turns, int speaker, boolean byHand);

        /**
         * Lines went from one speaker to another: learns the named ones among the two anew.
         *
         * @return true when the voice of {@code to} will be recognised next time
         */
        boolean corrected(String id, Map<Long, Integer> savedLines, int from, int to,
                          Map<Integer, String> names) throws IOException;

        /** Keys of the lines of {@code from} that sound more like the people {@code to}. */
        Set<Long> similar(String id, List<TranscriptStore.Line> lines, Set<Integer> from,
                          Set<Integer> to) throws IOException;

        void finished(String id, Map<Integer, String> names) throws IOException;
    }

    /** Key of a sentence that is in no file. */
    public static final long NOT_SAVED = 0;
    private static final int MAX_SPEAKER = 99;

    /** Receives problems; the Android implementation logs and shows a Toast. */
    interface Sink {
        void onError(IOException e);

        void onIgnored(String reason);

        void onSaved(TranscriptStore.Session session);
    }

    private static volatile TranscriptRecorder instance;

    private final TranscriptStore store;
    private final Sink sink;
    private final LongSupplier clock;
    /** Records the voice of the running session; null: never. */
    private volatile SessionAudio audio;
    private BooleanSupplier recordVoice = () -> false;
    /** Told the id of every session that ended with a file, after its recording is complete. */
    private Consumer<String> sessionDone = id -> {};

    private boolean active;
    private int sessionNumber;
    private long startMillis;
    private String currentId;
    private String pendingName = "";
    /// Speaker names of the running session; kept in memory since every caption redraw needs them
    private Map<Integer, String> speakerNames = new TreeMap<>();
    /// Speakers whose name the user set or took away; the other names are recognised voices
    private final Set<Integer> namedByUser = new HashSet<>();
    private boolean errorReported;
    private long lastSentenceMillis;
    private Voices voices; // null: people are not recognised across sessions
    private long voicesSavedMillis;
    private int voicesSavedUpTo;
    /// Line of each turn, in the current file only
    private final Map<Integer, Long> keyOfTurn = new TreeMap<>();
    /// Lines of the current file whose speaker changed after they were said
    private final Map<Long, Integer> changedSpeakers = new TreeMap<>();
    /// Lines whose voice is not written yet, with their turn
    private final Map<Long, Integer> unsavedVoices = new TreeMap<>();

    TranscriptRecorder(TranscriptStore store, Sink sink, LongSupplier clock) {
        this.store = store;
        this.sink = sink;
        this.clock = clock;
    }

    public static TranscriptRecorder getInstance(Context context) {
        TranscriptRecorder local = instance;
        if (local == null) {
            synchronized (TranscriptRecorder.class) {
                if (instance == null) {
                    Context app = context.getApplicationContext();
                    TranscriptStore store = new TranscriptStore(new File(app.getFilesDir(), "transcripts"));
                    TranscriptRecorder created = new TranscriptRecorder(store, new AndroidSink(app), System::currentTimeMillis);
                    created.setVoices(VoiceMemory.getInstance(app));
                    File dir = new File(app.getFilesDir(), "transcripts");
                    SessionAudio.deleteLeftovers(dir);
                    created.setAudio(new SessionAudio(dir, f -> new AacFileEncoder(f, SAMPLE_RATE),
                                    (what, e) -> Log.e(TAG, "Recording: " + what, e)),
                            () -> app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                                    .getBoolean(PREF_RECORD_VOICE, false));
                    ExecutorService sender = Executors.newSingleThreadExecutor();
                    created.setSessionDone(id -> sender.execute(() -> {
                        try {
                            SendScheduler.maybeEnqueue(app, id);
                        } catch (RuntimeException e) {
                            Log.e(TAG, "Cannot queue sending", e);
                        }
                    }));
                    instance = created;
                }
                local = instance;
            }
        }
        return local;
    }

    /** @param done called with the id of each session that ended with a file; must be quick */
    synchronized void setSessionDone(Consumer<String> done) {
        sessionDone = done;
    }

    private void announceDone(String id) {
        if (id == null) return;
        try {
            sessionDone.accept(id);
        } catch (RuntimeException e) {
            sink.onIgnored("session-done listener failed: " + e); // never stops the caption
        }
    }

    synchronized void setVoices(Voices v) {
        voices = v;
    }

    /** @param recordVoice read when a session starts: whether to record it */
    synchronized void setAudio(SessionAudio audio, BooleanSupplier recordVoice) {
        this.audio = audio;
        this.recordVoice = recordVoice;
    }

    /** Microphone samples of the running session; called on the microphone thread. */
    public void acceptAudio(short[] pcm, int length) {
        SessionAudio running = audio;
        if (running != null) running.accept(pcm, length);
    }

    /** The recording gets the name of the file it belongs to, or is dropped if there is none. */
    private void endAudio() {
        if (audio != null) audio.end(currentId);
    }

    private void startAudio() {
        if (audio != null && recordVoice.getAsBoolean()) audio.start(startMillis);
    }

    public TranscriptStore store() {
        return store;
    }

    public synchronized void begin() {
        finishVoices(); // a quick restart skips finish()
        endAudio();
        announceDone(currentId);
        active = true;
        sessionNumber++;
        startMillis = clock.getAsLong();
        leaveFile();
        startAudio();
        pendingName = "";
        speakerNames = new TreeMap<>();
        namedByUser.clear();
        errorReported = false;
    }

    private void leaveFile() {
        currentId = null;
        keyOfTurn.clear();
        changedSpeakers.clear();
        unsavedVoices.clear();
    }

    public synchronized void finish() {
        if (active) announceSaved();
        finishVoices();
        endAudio();
        announceDone(currentId);
        active = false;
        currentId = null;
        pendingName = "";
    }

    public synchronized void onSentence(String text) {
        onSentence(text, 0);
    }

    public synchronized long onSentence(String text, int speaker) {
        return onSentence(text, speaker, VoiceSession.NO_TURN, Collections.emptyMap());
    }

    /**
     * @param speaker  number within the session, 0 when unknown
     * @param relabels earlier turns that turned out to be someone else's: turn to speaker
     * @return the key of the line in the file, {@link #NOT_SAVED} when there is none
     */
    public synchronized long onSentence(String text, int speaker, int turnId,
                                        Map<Integer, Integer> relabels) {
        if (text == null || text.trim().isEmpty()) return NOT_SAVED;
        if (!active) {
            sink.onIgnored("sentence outside a session");
            return NOT_SAVED;
        }
        long now = clock.getAsLong();
        if (currentId != null && now - lastSentenceMillis >= NEW_FILE_AFTER_MILLIS) startNew();
        lastSentenceMillis = now;
        long key = NOT_SAVED;
        try {
            if (currentId == null) {
                currentId = store.create(startMillis);
                applyPendingNames(currentId);
            }
            key = store.append(currentId, now, text, speaker);
            if (turnId != VoiceSession.NO_TURN) {
                keyOfTurn.put(turnId, key);
                unsavedVoices.put(key, turnId);
            }
            relabel(relabels);
            if (voices != null) {
                followRecognised();
                if (speaker > 0) saveVoicesInTime(now, speaker);
            }
        } catch (IOException e) {
            if (!errorReported) {
                errorReported = true;
                sink.onError(e);
            }
        }
        return key;
    }

    private void relabel(Map<Integer, Integer> relabels) throws IOException {
        Map<Long, Integer> speakers = new TreeMap<>();
        for (Map.Entry<Integer, Integer> e : relabels.entrySet()) {
            Long key = keyOfTurn.get(e.getKey()); // null: said in an earlier file
            if (key != null) speakers.put(key, e.getValue());
        }
        if (!speakers.isEmpty()) changedSpeakers.putAll(store.setSpeakers(currentId, speakers));
    }

    /** A name given by voice goes or changes when more speech says otherwise. */
    private void followRecognised() throws IOException {
        Map<Integer, String> recognised = voices.recognised();
        Set<Integer> numbers = new TreeSet<>(speakerNames.keySet());
        numbers.addAll(recognised.keySet());
        numbers.removeAll(namedByUser);
        for (int n : numbers) {
            Map<Integer, String> names = TranscriptStore.withSpeakerNames(speakerNames,
                    Collections.singleton(n), recognised.getOrDefault(n, ""));
            if (names.equals(speakerNames)) continue;
            store.setSpeakerName(currentId, n, names.get(n));
            speakerNames = names;
        }
    }

    private void saveVoicesInTime(long now, int speaker) throws IOException {
        if (speaker > voicesSavedUpTo || now - voicesSavedMillis >= VOICE_SAVE_MILLIS) {
            saveVoices();
            voicesSavedUpTo = Math.max(voicesSavedUpTo, speaker);
            voicesSavedMillis = now;
        }
    }

    private void saveVoices() throws IOException {
        voices.save(currentId, new TreeMap<>(unsavedVoices));
        unsavedVoices.clear();
    }

    private void finishVoices() {
        voicesSavedUpTo = 0;
        if (currentId == null || voices == null) return;
        try {
            saveVoices();
            voices.finished(currentId, speakerNames);
        } catch (IOException e) {
            sink.onError(e);
        }
    }

    /** Changes every time a new session begins. */
    public synchronized int sessionNumber() {
        return sessionNumber;
    }

    /** Null until the first sentence of the session is saved. */
    public synchronized String currentId() {
        return currentId;
    }

    /** Speakers by line key, for lines of the running session that changed after they were said. */
    public synchronized Map<Long, Integer> changedSpeakers() {
        return new TreeMap<>(changedSpeakers);
    }

    /**
     * Saves sentences the user typed or pasted before anything was recognized.
     *
     * @return their keys
     */
    public synchronized List<Long> addTyped(List<String> lines) throws IOException {
        List<Long> keys = new ArrayList<>();
        if (lines.isEmpty()) return keys;
        long now = clock.getAsLong();
        lastSentenceMillis = now;
        String id = currentId;
        if (id == null) {
            id = store.create(active ? startMillis : now);
            if (active) {
                currentId = id;
                applyPendingNames(id);
            } else if (!pendingName.isEmpty()) {
                store.rename(id, pendingName);
            }
        }
        for (String line : lines) keys.add(store.append(id, now, line));
        return keys;
    }

    private void applyPendingNames(String id) throws IOException {
        if (!pendingName.isEmpty()) store.rename(id, pendingName);
        for (Map.Entry<Integer, String> e : speakerNames.entrySet()) {
            store.setSpeakerName(id, e.getKey(), e.getValue());
        }
    }

    /** Names a speaker of the running session now, or as soon as its file exists; blank = default. */
    public synchronized boolean setSpeakerName(int number, String name) throws IOException {
        return setSpeakerNames(Collections.singleton(number), name);
    }

    /** @return true when these voices will be recognised in later sessions */
    public synchronized boolean setSpeakerNames(Collection<Integer> numbers, String name)
            throws IOException {
        Map<Integer, String> before = speakerNames;
        Map<Integer, String> after = TranscriptStore.withSpeakerNames(before, numbers, name);
        if (currentId != null) store.setSpeakerNames(currentId, numbers, name);
        speakerNames = after;
        namedByUser.addAll(numbers);
        return currentId != null && learnVoices(currentId, numbers, before, after);
    }

    /** Renames speakers of any saved session; when it is the running one, captions follow too. */
    public synchronized boolean setSpeakerNames(String id, Collection<Integer> numbers, String name)
            throws IOException {
        if (id.equals(currentId)) return setSpeakerNames(numbers, name);
        Map<Integer, String> before = store.speakerNames(id);
        store.setSpeakerNames(id, numbers, name);
        return learnVoices(id, numbers, before, store.speakerNames(id));
    }

    // --- one line said by someone else ---

    /** The user said who spoke this line of any saved session. */
    public synchronized void correctSpeaker(String id, long key, int speaker) throws IOException {
        store.pinSpeaker(id, key, speaker);
        follow(id, Collections.singletonMap(key, speaker), speaker, true);
    }

    /** Gives more lines to the same speaker, except those the user assigned by hand. */
    public synchronized int moveLines(String id, Collection<Long> keys, int speaker)
            throws IOException {
        Map<Long, Integer> wanted = new TreeMap<>();
        for (long key : keys) wanted.put(key, speaker);
        Map<Long, Integer> moved = store.setSpeakers(id, wanted);
        follow(id, moved, speaker, false);
        return moved.size();
    }

    /** The running session goes on from what the user corrected in its file. */
    private void follow(String id, Map<Long, Integer> changed, int speaker, boolean byHand) {
        if (!id.equals(currentId)) return;
        changedSpeakers.putAll(changed);
        List<Integer> turns = new ArrayList<>();
        for (Map.Entry<Integer, Long> e : keyOfTurn.entrySet()) {
            if (changed.containsKey(e.getValue())) turns.add(e.getKey());
        }
        if (voices != null) voices.assigned(turns, speaker, byHand);
    }

    /** Lowest number that means nobody in this session; 0 when there is none left. */
    public synchronized int freeSpeaker(String id) {
        Set<Integer> used = new HashSet<>(TranscriptText.speakersOf(store.read(id)));
        used.addAll(store.speakerNames(id).keySet());
        if (id.equals(currentId) && voices != null) used.addAll(voices.numbers());
        for (int n = 1; n <= MAX_SPEAKER; n++) if (!used.contains(n)) return n;
        return 0;
    }

    /** Lines of {@code from} that sound like those of {@code to}; empty without saved voices. */
    public synchronized Set<Long> similarLines(String id, int from, int to) throws IOException {
        if (voices == null || from <= 0) return Collections.emptySet();
        if (id.equals(currentId)) saveVoices();
        List<TranscriptStore.Line> lines = store.read(id);
        Map<Integer, String> names = store.speakerNames(id);
        List<Integer> speakers = TranscriptText.speakersOf(lines);
        Set<Integer> source = SpeakerLabels.sameName(from, speakers, names);
        if (source.contains(to)) return Collections.emptySet();
        return voices.similar(id, lines, source, SpeakerLabels.sameName(to, speakers, names));
    }

    /**
     * Call when all lines of a correction are moved.
     *
     * @return true when the voice of {@code to} will be recognised in later sessions
     */
    public synchronized boolean learnCorrected(String id, int from, int to) {
        if (voices == null) return false;
        try {
            return voices.corrected(id, savedLines(id), from, to, store.speakerNames(id));
        } catch (IOException e) {
            sink.onError(e); // the lines are corrected already
            return false;
        }
    }

    /** Speaker per line key; null for the running session, which knows its voices itself. */
    private Map<Long, Integer> savedLines(String id) {
        if (id.equals(currentId)) return null;
        Map<Long, Integer> out = new TreeMap<>();
        for (TranscriptStore.Line line : store.read(id)) out.put(line.millis, line.speaker);
        return out;
    }

    /** The new name is saved already: trouble with the voice must not look like a failed rename. */
    private boolean learnVoices(String id, Collection<Integer> numbers,
                                Map<Integer, String> before, Map<Integer, String> after) {
        if (voices == null) return false;
        try {
            return voices.named(id, savedLines(id), numbers, before, after);
        } catch (IOException e) {
            sink.onError(e);
            return false;
        }
    }

    /** Names in the running session; still those of the last one until a new session begins. */
    public synchronized Map<Integer, String> speakerNames() {
        return new TreeMap<>(speakerNames);
    }

    /** Names the current session now, or as soon as its file exists. */
    public synchronized void setName(String name) throws IOException {
        String clean = TranscriptStore.sanitizeName(name);
        if (currentId != null) store.rename(currentId, clean);
        pendingName = clean;
    }

    public synchronized String currentName() {
        if (currentId != null) {
            TranscriptStore.Session s = store.get(currentId);
            if (s != null) return s.customName == null ? "" : s.customName;
        }
        return pendingName;
    }

    /**
     * Call after a session file was deleted from a screen. Speaker names stay: the running session
     * goes on in a new file with the same speaker numbers.
     */
    public synchronized void onDeleted(String id) {
        if (id != null && id.equals(currentId)) {
            leaveFile();
            pendingName = "";
        }
    }

    /**
     * Closes the running file; the next sentence opens a new one while listening goes on. Speaker
     * names stay, since the speaker numbers still mean the same people.
     */
    public synchronized void startNew() {
        if (!active || currentId == null) return;
        announceSaved();
        finishVoices();
        endAudio();
        announceDone(currentId);
        sessionNumber++;
        startMillis = clock.getAsLong();
        leaveFile();
        startAudio();
        pendingName = "";
        errorReported = false;
    }

    private void announceSaved() {
        if (currentId != null) {
            TranscriptStore.Session s = store.get(currentId);
            if (s != null && s.lineCount > 0) sink.onSaved(s);
        }
    }

    private static final class AndroidSink implements Sink {
        private final Context app;
        private final Handler main = new Handler(Looper.getMainLooper());

        AndroidSink(Context app) {
            this.app = app;
        }

        @Override
        public void onError(IOException e) {
            Log.e(TAG, "Saving subtitles failed", e);
            main.post(() -> Toast.makeText(app,
                    "Không lưu được phụ đề: " + e.getMessage(), Toast.LENGTH_LONG).show());
        }

        @Override
        public void onIgnored(String reason) {
            Log.w(TAG, "Ignored: " + reason);
        }

        @Override
        public void onSaved(TranscriptStore.Session session) {
            main.post(() -> Toast.makeText(app,
                    "Đã tự lưu: " + session.displayName() + " (" + session.lineCount + " câu)",
                    Toast.LENGTH_LONG).show());
        }
    }
}
