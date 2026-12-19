package com.example.subtitles.model.transcript;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.LongSupplier;

/**
 * Saves every finalized sentence of the running subtitle session. The file is created lazily on
 * the first sentence, so a session in which nothing was said leaves nothing behind.
 */
public final class TranscriptRecorder {

    private static final String TAG = "TranscriptRecorder";
    /** After a silence this long the next sentence belongs to another conversation. */
    static final long NEW_FILE_AFTER_MILLIS = 10 * 60 * 1000L;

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

    private boolean active;
    private int sessionNumber;
    private long startMillis;
    private String currentId;
    private String pendingName = "";
    /// Speaker names of the running session; kept in memory since every caption redraw needs them
    private Map<Integer, String> speakerNames = new TreeMap<>();
    private boolean errorReported;
    private long lastSentenceMillis;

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
                    instance = new TranscriptRecorder(store, new AndroidSink(app), System::currentTimeMillis);
                }
                local = instance;
            }
        }
        return local;
    }

    public TranscriptStore store() {
        return store;
    }

    public synchronized void begin() {
        active = true;
        sessionNumber++;
        startMillis = clock.getAsLong();
        currentId = null;
        pendingName = "";
        speakerNames = new TreeMap<>();
        errorReported = false;
    }

    public synchronized void finish() {
        if (active) announceSaved();
        active = false;
        currentId = null;
        pendingName = "";
    }

    public synchronized void onSentence(String text) {
        onSentence(text, 0);
    }

    /** @param speaker number within the session, 0 when unknown */
    public synchronized void onSentence(String text, int speaker) {
        if (text == null || text.trim().isEmpty()) return;
        if (!active) {
            sink.onIgnored("sentence outside a session");
            return;
        }
        long now = clock.getAsLong();
        if (currentId != null && now - lastSentenceMillis >= NEW_FILE_AFTER_MILLIS) startNew();
        lastSentenceMillis = now;
        try {
            if (currentId == null) {
                currentId = store.create(startMillis);
                applyPendingNames(currentId);
            }
            store.append(currentId, now, text, speaker);
        } catch (IOException e) {
            if (!errorReported) {
                errorReported = true;
                sink.onError(e);
            }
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

    /** Saves sentences the user typed or pasted before anything was recognized. */
    public synchronized void addTyped(java.util.List<String> lines) throws IOException {
        if (lines.isEmpty()) return;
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
        for (String line : lines) store.append(id, now, line);
    }

    private void applyPendingNames(String id) throws IOException {
        if (!pendingName.isEmpty()) store.rename(id, pendingName);
        for (Map.Entry<Integer, String> e : speakerNames.entrySet()) {
            store.setSpeakerName(id, e.getKey(), e.getValue());
        }
    }

    /** Names a speaker of the running session now, or as soon as its file exists; blank = default. */
    public synchronized void setSpeakerName(int number, String name) throws IOException {
        setSpeakerNames(Collections.singleton(number), name);
    }

    public synchronized void setSpeakerNames(Collection<Integer> numbers, String name)
            throws IOException {
        Map<Integer, String> next = TranscriptStore.withSpeakerNames(speakerNames, numbers, name);
        if (currentId != null) store.setSpeakerNames(currentId, numbers, name);
        speakerNames = next;
    }

    /** Renames speakers of any saved session; when it is the running one, captions follow too. */
    public synchronized void setSpeakerNames(String id, Collection<Integer> numbers, String name)
            throws IOException {
        if (id.equals(currentId)) setSpeakerNames(numbers, name);
        else store.setSpeakerNames(id, numbers, name);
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
            currentId = null;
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
        sessionNumber++;
        startMillis = clock.getAsLong();
        currentId = null;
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
