package com.example.subtitles.view.overlay;

import com.example.subtitles.model.transcript.EditMapping;
import com.example.subtitles.model.transcript.SpeakerLabels;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Pure-Java rolling history of finalized subtitle sentences.
 */
public class SubtitleHistory {
    public static final int MAX_LINES = 300;

    /** One sentence on screen. */
    private static final class Item {
        final String text;
        final int speaker;

        Item(String text, int speaker) {
            this.text = text;
            this.speaker = speaker;
        }
    }

    /** A sentence with the speaker label to show above it (null: none). */
    public static final class Row {
        public final String text;
        public final SpeakerLabels.Label label;

        Row(String text, SpeakerLabels.Label label) {
            this.text = text;
            this.label = label;
        }
    }

    private final LinkedList<Item> items = new LinkedList<>();
    private Map<Integer, String> speakerNames = new TreeMap<>();
    /// Speakers whose lines left the screen (past the cap)
    private final Set<Integer> goneSpeakers = new HashSet<>();
    /// Last sentences exactly as recognized: live text overlaps these even after the user edits them
    private final LinkedList<String> recentRaw = new LinkedList<>();

    /** Appends a sentence; blank input is ignored; oldest lines are dropped past the cap. */
    public void append(String sentence) {
        append(sentence, 0);
    }

    /** @param speaker number within the running session, 0 when unknown */
    public void append(String sentence, int speaker) {
        if (sentence == null) return;
        String s = sentence.trim();
        if (s.isEmpty()) return;
        items.addLast(new Item(s, speaker));
        recentRaw.addLast(s);
        while (recentRaw.size() > OVERLAP_LINES) recentRaw.removeFirst();
        trim();
    }

    private void trim() {
        while (items.size() > MAX_LINES) {
            Item gone = items.removeFirst();
            goneSpeakers.add(gone.speaker);
        }
    }

    /**
     * Another file was started: its window begins empty. The recognizer may go on, and its live text
     * still repeats the last words, so {@link #recentRaw} stays until {@link #forgetOverlap}.
     */
    public void startSession() {
        items.clear();
        speakerNames = new TreeMap<>();
        goneSpeakers.clear();
    }

    /** Recognition restarted: the raw overlap buffer is no longer valid. */
    public void forgetOverlap() {
        recentRaw.clear();
    }

    /** Names given to speakers of the running session. */
    public void setSpeakerNames(Map<Integer, String> names) {
        speakerNames = new TreeMap<>(names);
    }

    /** Every speaker of the running session so far, as in its saved file. */
    public Set<Integer> sessionSpeakers() {
        Set<Integer> out = new HashSet<>(goneSpeakers);
        for (Item it : items) out.add(it.speaker);
        return out;
    }

    private boolean labelsNeeded() {
        return SpeakerLabels.needed(sessionSpeakers(), speakerNames);
    }

    private static List<String> texts(List<Item> list) {
        List<String> out = new ArrayList<>();
        for (Item it : list) out.add(it.text);
        return out;
    }

    /** All lines with the labels to show. */
    public List<Row> rows() {
        boolean labelled = labelsNeeded();
        List<Row> out = new ArrayList<>();
        SpeakerLabels.Label previous = null;
        for (Item it : items) {
            SpeakerLabels.Label label = labelled ? SpeakerLabels.of(it.speaker, speakerNames) : null;
            boolean show = SpeakerLabels.changes(previous, label);
            out.add(new Row(it.text, show ? label : null));
            previous = label;
        }
        return out;
    }

    public List<String> sessionLines() {
        return lines();
    }

    public List<String> recentRaw() {
        return new ArrayList<>(recentRaw);
    }

    /** Replaces the session's lines with {@code edited}, keeping the newest {@code added} ones. */
    public void replaceSession(List<String> edited, int added) {
        List<Item> current = new ArrayList<>(items);
        int split = current.size() - Math.min(added, current.size());
        List<Item> old = current.subList(0, split);
        List<Item> kept = current.subList(split, current.size());
        items.clear();
        int[] sources = EditMapping.sources(texts(old), edited);
        for (int i = 0; i < sources.length; i++) {
            int speaker = sources[i] < 0 ? 0 : old.get(sources[i]).speaker;
            items.addLast(new Item(edited.get(i), speaker));
        }
        items.addAll(kept);
        trim();
    }

    public List<String> lines() {
        return Collections.unmodifiableList(texts(items));
    }

    public String joined() {
        return String.join("\n", texts(items));
    }

    public String last() {
        return items.isEmpty() ? "" : items.getLast().text;
    }

    /** Number of most recent history lines compared against the live text. */
    public static final int OVERLAP_LINES = 3;

    /** Single-line variant kept for compatibility; delegates to {@link #liveRemainderAgainst}. */
    public static String liveRemainder(String lastHistoryLine, String live) {
        if (lastHistoryLine == null) return live == null ? "" : live;
        return liveRemainderAgainst(Collections.singletonList(lastHistoryLine), live);
    }

    private static String normWord(String w) {
        return w.replaceAll("[.,!?\u2026;:]", "").toLowerCase();
    }

    /**
     * Removes from the start of {@code live} the longest run of words that is also a suffix of the
     * last {@link #OVERLAP_LINES} history lines joined with spaces (word-level, case-insensitive,
     * punctuation .,!?... ignored). Returns the remaining words (original spelling) joined by a space,
     * or {@code live} unchanged when nothing overlaps.
     */
    public static String liveRemainderAgainst(List<String> historyLines, String live) {
        if (live == null) return "";
        String trimmedLive = live.trim();
        if (historyLines == null || historyLines.isEmpty() || trimmedLive.isEmpty()) return live;
        int from = Math.max(0, historyLines.size() - OVERLAP_LINES);
        StringBuilder joined = new StringBuilder();
        for (int i = from; i < historyLines.size(); i++) {
            String line = historyLines.get(i);
            if (line == null || line.trim().isEmpty()) continue;
            if (joined.length() > 0) joined.append(' ');
            joined.append(line.trim());
        }
        if (joined.length() == 0) return live;
        String[] h = joined.toString().split("\\s+");
        String[] l = trimmedLive.split("\\s+");
        int max = Math.min(h.length, l.length);
        for (int n = max; n >= 1; n--) {
            boolean match = true;
            for (int i = 0; i < n; i++) {
                String a = normWord(h[h.length - n + i]);
                String b = normWord(l[i]);
                if (a.isEmpty() || !a.equals(b)) {
                    match = false;
                    break;
                }
            }
            if (match) {
                StringBuilder sb = new StringBuilder();
                for (int i = n; i < l.length; i++) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append(l[i]);
                }
                return sb.toString();
            }
        }
        return live;
    }
}
