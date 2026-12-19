package com.example.subtitles.model.transcript;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.function.LongSupplier;

/**
 * Saves every finalized sentence of the running subtitle session. The file is created lazily on
 * the first sentence, so a session in which nothing was said leaves nothing behind.
 */
public final class TranscriptRecorder {

    private static final String TAG = "TranscriptRecorder";

    /** Receives problems; the Android implementation logs and shows a Toast. */
    interface Sink {
        void onError(IOException e);

        void onIgnored(String reason);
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
    private boolean errorReported;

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
        errorReported = false;
    }

    public synchronized void finish() {
        active = false;
        currentId = null;
        pendingName = "";
    }

    public synchronized void onSentence(String text) {
        if (text == null || text.trim().isEmpty()) return;
        if (!active) {
            sink.onIgnored("sentence outside a session");
            return;
        }
        try {
            if (currentId == null) {
                currentId = store.create(startMillis);
                if (!pendingName.isEmpty()) store.rename(currentId, pendingName);
            }
            store.append(currentId, clock.getAsLong(), text);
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
        String id = currentId;
        if (id == null) {
            id = store.create(active ? startMillis : now);
            if (!pendingName.isEmpty()) store.rename(id, pendingName);
            if (active) currentId = id;
        }
        for (String line : lines) store.append(id, now, line);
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

    /** Call after a session file was deleted from a screen. */
    public synchronized void onDeleted(String id) {
        if (id != null && id.equals(currentId)) {
            currentId = null;
            pendingName = "";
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
    }
}
