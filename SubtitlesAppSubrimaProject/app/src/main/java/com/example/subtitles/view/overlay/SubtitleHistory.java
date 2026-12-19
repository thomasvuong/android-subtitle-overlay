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
import java.util.function.UnaryOperator;

/**
 * Pure-Java rolling history of finalized subtitle sentences.
 */
public class SubtitleHistory {
    public static final int MAX_LINES = 300;

    /** One sentence on screen. */
    private static final class Item {
        final String text;
        final int speaker;
        /** Its line in the saved file, 0 when it is in none. */
        final long key;

        Item(String text, int speaker, long key) {
            this.text = text;
            this.speaker = speaker;
            this.key = key;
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
    /// Lines that left the screen (past the cap), without their text
    private final List<Item> gone = new ArrayList<>();
    /// Last sentences exactly as recognized: live text overlaps these even after the user edits them
    private final LinkedList<String> recentRaw = new LinkedList<>();

    /** Appends a sentence; blank input is ignored; oldest lines are dropped past the cap. */
    public void append(String sentence) {
        append(sentence, 0);
    }

    public void append(String sentence, int speaker) {
        append(sentence, speaker, 0);
    }

    /**
     * @param speaker number within the running session, 0 when unknown
     * @param key     its line in the saved file, 0 when it is in none
     */
    public void append(String sentence, int speaker, long key) {
        if (sentence == null) return;
        String s = sentence.trim();
        if (s.isEmpty()) return;
        items.addLast(new Item(s, speaker, key));
        recentRaw.addLast(s);
        while (recentRaw.size() > OVERLAP_LINES) recentRaw.removeFirst();
        trim();
    }

    private void trim() {
        while (items.size() > MAX_LINES) {
            Item first = items.removeFirst();
            gone.add(new Item("", first.speaker, first.key));
        }
    }

    /**
     * Another file was started: its window begins empty. The recognizer may go on, and its live text
     * still repeats the last words, so {@link #recentRaw} stays until {@link #forgetOverlap}.
     */
    public void startSession() {
        items.clear();
        speakerNames = new TreeMap<>();
        gone.clear();
    }

    /** Recognition restarted: the raw overlap buffer is no longer valid. */
    public void forgetOverlap() {
        recentRaw.clear();
    }

    /** Names given to speakers of the running session. */
    public void setSpeakerNames(Map<Integer, String> names) {
        speakerNames = new TreeMap<>(names);
    }

    /** Lines (by key) that turned out to be someone else's. */
    public void setSpeakers(Map<Long, Integer> speakers) {
        if (speakers.isEmpty()) return;
        UnaryOperator<Item> change = it -> {
            Integer speaker = it.key == 0 ? null : speakers.get(it.key);
            return speaker == null ? it : new Item(it.text, speaker, it.key);
        };
        items.replaceAll(change);
        gone.replaceAll(change);
    }

    /** Every speaker of the running session so far, as in its saved file. */
    public Set<Integer> sessionSpeakers() {
        Set<Integer> out = new HashSet<>();
        for (Item it : gone) out.add(it.speaker);
        for (Item it : items) out.add(it.speaker);
        return out;
    }

    private static List<String> texts(List<Item> list) {
        List<String> out = new ArrayList<>();
        for (Item it : list) out.add(it.text);
        return out;
    }

    /** All lines, each with the name of its speaker if known. */
    public List<Row> rows() {
        List<Row> out = new ArrayList<>();
        for (Item it : items) {
            out.add(new Row(it.text, SpeakerLabels.of(it.speaker, speakerNames)));
        }
        return out;
    }

    /** All lines for copying: names only where the speaker changes. */
    public List<Row> rowsToCopy() {
        List<Integer> speakers = new ArrayList<>();
        for (Item it : items) speakers.add(it.speaker);
        List<SpeakerLabels.Label> labels =
                SpeakerLabels.whereChanged(speakers, sessionSpeakers(), speakerNames);
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            out.add(new Row(items.get(i).text, labels.get(i)));
        }
        return out;
    }

    public List<String> sessionLines() {
        return lines();
    }

    public List<String> recentRaw() {
        return new ArrayList<>(recentRaw);
    }

    /**
     * Replaces the session's lines with {@code edited}, keeping the newest {@code added} ones.
     *
     * @param keys the lines of {@code edited} in the saved file
     */
    public void replaceSession(List<String> edited, int added, List<Long> keys) {
        List<Item> current = new ArrayList<>(items);
        int split = current.size() - Math.min(added, current.size());
        List<Item> old = current.subList(0, split);
        List<Item> kept = current.subList(split, current.size());
        items.clear();
        int[] sources = EditMapping.sources(texts(old), edited);
        for (int i = 0; i < sources.length; i++) {
            int speaker = sources[i] < 0 ? 0 : old.get(sources[i]).speaker;
            items.addLast(new Item(edited.get(i), speaker, keys.get(i)));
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
