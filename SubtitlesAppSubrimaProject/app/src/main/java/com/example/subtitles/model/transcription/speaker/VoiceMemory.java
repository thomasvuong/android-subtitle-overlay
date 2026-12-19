package com.example.subtitles.model.transcription.speaker;

import android.content.Context;
import android.content.SharedPreferences;

import com.example.subtitles.model.transcript.TranscriptRecorder;
import com.example.subtitles.model.transcript.TranscriptStore;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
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

    private static VoiceMemory instance;

    private final File sessionDir;
    private final int dim;
    private final VoiceBook book;
    private boolean enabled;
    private VoiceSession session = new VoiceSession();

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

    /** Speakers of a new session; it knows the remembered people. */
    public synchronized VoiceSession newSession() {
        session = enabled ? new VoiceSession(book.known()) : new VoiceSession();
        return session;
    }

    @Override
    public synchronized Map<Integer, String> recognised() {
        return enabled ? session.recognised() : Collections.emptyMap();
    }

    @Override
    public synchronized Set<Integer> numbers() {
        return session.numbers();
    }

    @Override
    public synchronized void assigned(Collection<Integer> turns, int speaker, boolean byHand) {
        session.assign(turns, speaker, byHand);
    }

    @Override
    public synchronized void save(String id, Map<Long, Integer> turnOfLine) throws IOException {
        if (!enabled) return;
        Map<Long, VoiceSum> voices = new TreeMap<>();
        for (Map.Entry<Long, Integer> e : turnOfLine.entrySet()) {
            VoiceSum voice = session.voiceOfTurn(e.getValue());
            if (voice != null) voices.put(e.getKey(), voice);
        }
        lineVoices(id).append(voices);
    }

    @Override
    public synchronized boolean named(String id, Map<Long, Integer> savedLines,
                                      Collection<Integer> numbers, Map<Integer, String> before,
                                      Map<Integer, String> after) throws IOException {
        String name = null;
        Set<String> dropped = new HashSet<>();
        for (int n : numbers) {
            if (after.get(n) != null) name = after.get(n);
            if (before.get(n) != null) dropped.add(before.get(n));
        }
        dropped.removeAll(after.values());
        // Also when nothing is remembered: people the user named must stay apart
        if (savedLines == null) session.setName(numbers, name);
        if (!enabled) return false;
        for (String old : dropped) book.forget(old, id);
        return name != null && learn(id, savedLines, name, speechOf(id, savedLines, name, after));
    }

    @Override
    public synchronized boolean corrected(String id, Map<Long, Integer> savedLines, int from,
                                          int to, Map<Integer, String> names) throws IOException {
        if (!enabled) return false;
        String loser = names.get(from);
        if (loser != null && book.has(loser, id)) {
            VoiceSum left = speechOf(id, savedLines, loser, names);
            if (left.sum() == null) book.forget(loser, id);
            else learn(id, savedLines, loser, left);
        }
        String winner = names.get(to);
        return winner != null
                && learn(id, savedLines, winner, speechOf(id, savedLines, winner, names));
    }

    /** False when there is too little; what this session gave before then stays. */
    private boolean learn(String id, Map<Long, Integer> savedLines, String name, VoiceSum speech)
            throws IOException {
        if (speech.sum() == null) return false;
        // A running session goes on, so finished() gets more of the voice
        if (savedLines != null && speech.seconds() < VoiceSession.MIN_KNOWN_SEC) return false;
        book.remember(name, id, speech.sum());
        return true;
    }

    /** All speech of a person in a session; empty when there is none. */
    private VoiceSum speechOf(String id, Map<Long, Integer> savedLines, String name,
                              Map<Integer, String> names) throws IOException {
        Set<Integer> speakers = numbersOf(name, names);
        return savedLines == null ? session.speechOf(speakers)
                : savedSpeech(id, savedLines, speakers);
    }

    @Override
    public synchronized Set<Long> similar(String id, List<TranscriptStore.Line> lines,
                                          Set<Integer> from, Set<Integer> to) throws IOException {
        Set<Long> target = new TreeSet<>(), rest = new TreeSet<>(), pinned = new TreeSet<>();
        for (TranscriptStore.Line line : lines) {
            if (to.contains(line.speaker)) target.add(line.millis);
            else if (from.contains(line.speaker)) rest.add(line.millis);
            if (line.pinned) pinned.add(line.millis);
        }
        return VoiceRegroup.similar(lineVoices(id).read(), target, rest, pinned);
    }

    @Override
    public synchronized void finished(String id, Map<Integer, String> names) throws IOException {
        if (!enabled) return;
        Map<String, float[]> longer = new HashMap<>();
        for (String name : new HashSet<>(names.values())) {
            float[] voice = book.has(name, id) ? session.voiceOf(numbersOf(name, names)) : null;
            if (voice != null) longer.put(name, voice);
        }
        book.rememberAll(longer, id);
    }

    private LineVoices lineVoices(String id) {
        return new LineVoices(new File(sessionDir, id + ".voices"), dim);
    }

    private VoiceSum savedSpeech(String id, Map<Long, Integer> speakerOfLine,
                                 Set<Integer> speakers) throws IOException {
        VoiceSum out = new VoiceSum();
        for (Map.Entry<Long, VoiceSum> e : lineVoices(id).read().entrySet()) {
            Integer speaker = speakerOfLine.get(e.getKey());
            if (speaker != null && speakers.contains(speaker)) out.add(e.getValue());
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
