package com.example.subtitles.model.transcription.speaker;

import android.content.Context;
import android.content.SharedPreferences;

import com.example.subtitles.model.transcript.TranscriptRecorder;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Remembers the voices of people the user named, so that the next conversation shows their names by
 * itself. Only names given by the user are learned, never guesses of the app.
 */
public final class VoiceMemory implements TranscriptRecorder.Voices {

    /** Numbers per voice in the bundled speaker model. */
    private static final int DIM = 192;
    private static final String PREFS = "subrima_prefs";
    private static final String KEY_ENABLED = "remember_voices";
    /** A session's own voices belong to speaker numbers, not to people of other sessions. */
    private static final String THIS_SESSION = "-";

    private static VoiceMemory instance;

    private final File sessionDir;
    private final int dim;
    private final VoiceBook book;
    private boolean enabled;
    private SpeakerTracker tracker = new SpeakerTracker();

    VoiceMemory(File bookFile, File sessionDir, int dim, boolean enabled) {
        this.sessionDir = sessionDir;
        this.dim = dim;
        this.enabled = enabled;
        this.book = new VoiceBook(bookFile, dim);
    }

    public static synchronized VoiceMemory getInstance(Context context) {
        if (instance == null) {
            File files = context.getApplicationContext().getFilesDir();
            instance = new VoiceMemory(new File(files, "voices/people.txt"),
                    new File(files, "transcripts"), DIM, prefs(context).getBoolean(KEY_ENABLED, true));
        }
        return instance;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public void saveEnabled(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_ENABLED, on).apply();
        setEnabled(on);
    }

    synchronized void setEnabled(boolean on) {
        enabled = on;
    }

    public synchronized boolean isEnabled() {
        return enabled;
    }

    public VoiceBook book() {
        return book;
    }

    /** Tracker for a new session; it knows the remembered people. */
    public synchronized SpeakerTracker newTracker() {
        tracker = enabled ? new SpeakerTracker(book.known()) : new SpeakerTracker();
        return tracker;
    }

    @Override
    public synchronized Map<Integer, String> recognised() {
        return enabled ? tracker.recognised() : Collections.emptyMap();
    }

    @Override
    public synchronized void save(String id) throws IOException {
        if (!enabled) return;
        Map<String, float[]> voices = new TreeMap<>();
        for (Map.Entry<Integer, float[]> e : tracker.voices().entrySet()) {
            voices.put(String.valueOf(e.getKey()), e.getValue());
        }
        sessionVoices(id).rememberAll(voices, THIS_SESSION);
    }

    @Override
    public synchronized boolean named(String id, boolean running, Collection<Integer> numbers,
                                      Map<Integer, String> before, Map<Integer, String> after)
            throws IOException {
        if (!enabled) return false;
        String name = null;
        Set<String> dropped = new HashSet<>();
        for (int n : numbers) {
            if (after.get(n) != null) name = after.get(n);
            if (before.get(n) != null) dropped.add(before.get(n));
        }
        dropped.removeAll(after.values());
        if (running) tracker.setName(numbers, name);
        for (String old : dropped) book.forget(old, id);
        if (name == null) return false;

        Set<Integer> speakers = numbersOf(name, after);
        float[] voice = running ? tracker.voiceOf(speakers) : savedVoice(id, speakers);
        if (voice == null) return false;
        book.remember(name, id, voice);
        return true;
    }

    @Override
    public synchronized void finished(String id, Map<Integer, String> names) throws IOException {
        if (!enabled) return;
        save(id);
        Map<String, float[]> longer = new HashMap<>();
        for (String name : new HashSet<>(names.values())) {
            float[] voice = book.has(name, id) ? tracker.voiceOf(numbersOf(name, names)) : null;
            if (voice != null) longer.put(name, voice);
        }
        book.rememberAll(longer, id);
    }

    private VoiceBook sessionVoices(String id) {
        return new VoiceBook(new File(sessionDir, id + ".voices"), dim);
    }

    private float[] savedVoice(String id, Set<Integer> speakers) throws IOException {
        Map<String, float[]> saved = sessionVoices(id).sums();
        float[] out = null;
        for (int n : speakers) {
            float[] voice = saved.get(String.valueOf(n));
            if (voice == null) continue;
            if (out == null) out = new float[dim];
            for (int i = 0; i < dim; i++) out[i] += voice[i];
        }
        return out;
    }

    private static Set<Integer> numbersOf(String name, Map<Integer, String> names) {
        Set<Integer> out = new TreeSet<>();
        for (Map.Entry<Integer, String> e : names.entrySet()) {
            if (name.equals(e.getValue())) out.add(e.getKey());
        }
        return out;
    }
}
