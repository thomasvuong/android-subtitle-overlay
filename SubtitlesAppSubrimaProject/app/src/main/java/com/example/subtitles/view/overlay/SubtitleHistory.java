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
        final int session;
        /// Label of a line from an earlier session, fixed when that session ended; may be null
        final SpeakerLabels.Label oldLabel;

        Item(String text, int speaker, int session, SpeakerLabels.Label oldLabel) {
            this.text = text;
            this.speaker = speaker;
            this.session = session;
            this.oldLabel = oldLabel;
        }
    }

    /** A sentence with the speaker label to show above it (null: none). */
    public static final class Row {
        public final String text;
        public final SpeakerLabels.Label label;
        /** False for earlier sessions: their speaker numbers mean other people now. */
        public final boolean renameable;

        Row(String text, SpeakerLabels.Label label, boolean renameable) {
            this.text = text;
            this.label = label;
            this.renameable = renameable;
        }
    }

    private final LinkedList<Item> items = new LinkedList<>();
    private int session = 0;
    private Map<Integer, String> speakerNames = new TreeMap<>();
    /// Speakers of this session whose lines left the screen (cleared, or past the cap)
    private final Set<Integer> goneSpeakers = new HashSet<>();
    /// Last sentences exactly as recognized: live text overlaps these even after the user edits them
    private final LinkedList<String> recentRaw = new LinkedList<>();
    /// How many of the newest items belong to the running session
    private int sessionSize = 0;

    /** Appends a sentence; blank input is ignored; oldest lines are dropped past the cap. */
    public void append(String sentence) {
        append(sentence, 0);
    }

    /** @param speaker number within the running session, 0 when unknown */
    public void append(String sentence, int speaker) {
        if (sentence == null) return;
        String s = sentence.trim();
        if (s.isEmpty()) return;
        items.addLast(new Item(s, speaker, session, null));
        sessionSize++;
        recentRaw.addLast(s);
        while (recentRaw.size() > OVERLAP_LINES) recentRaw.removeFirst();
        trim();
    }

    private void trim() {
        while (items.size() > MAX_LINES) {
            Item gone = items.removeFirst();
            if (gone.session == session) goneSpeakers.add(gone.speaker);
        }
        sessionSize = Math.min(sessionSize, items.size());
    }

    public void clear() {
        goneSpeakers.addAll(sessionSpeakers());
        items.clear();
        recentRaw.clear();
        sessionSize = 0;
    }

    /** Lines already shown stay on screen but no longer belong to the running session. */
    public void startSession() {
        boolean labelled = labelsNeeded();
        List<Item> ended = new ArrayList<>(sessionItems());
        for (int i = 0; i < ended.size(); i++) items.removeLast();
        for (Item it : ended) {
            items.addLast(new Item(it.text, it.speaker, it.session,
                    labelled ? SpeakerLabels.of(it.speaker, speakerNames) : null));
        }
        session++;
        sessionSize = 0;
        speakerNames = new TreeMap<>();
        goneSpeakers.clear();
    }

    /** Names given to speakers of the running session. */
    public void setSpeakerNames(Map<Integer, String> names) {
        speakerNames = new TreeMap<>(names);
    }

    /** Every speaker of the running session so far, as in its saved file. */
    public Set<Integer> sessionSpeakers() {
        Set<Integer> out = new HashSet<>(goneSpeakers);
        for (Item it : sessionItems()) out.add(it.speaker);
        return out;
    }

    private boolean labelsNeeded() {
        return SpeakerLabels.needed(sessionSpeakers(), speakerNames);
    }

    private List<Item> sessionItems() {
        return items.subList(items.size() - sessionSize, items.size());
    }

    private static List<String> texts(List<Item> list) {
        List<String> out = new ArrayList<>();
        for (Item it : list) out.add(it.text);
        return out;
    }

    /** All lines with the labels to show; a new session always starts with its own label. */
    public List<Row> rows() {
        boolean labelled = labelsNeeded();
        List<Row> out = new ArrayList<>();
        SpeakerLabels.Label previous = null;
        int previousSession = -1;
        for (Item it : items) {
            boolean running = it.session == session;
            SpeakerLabels.Label label = !running ? it.oldLabel
                    : labelled ? SpeakerLabels.of(it.speaker, speakerNames) : null;
            boolean show = SpeakerLabels.changes(it.session == previousSession ? previous : null, label);
            out.add(new Row(it.text, show ? label : null, running));
            previous = label;
            previousSession = it.session;
        }
        return out;
    }

    public List<String> sessionLines() {
        return texts(sessionItems());
    }

    public List<String> recentRaw() {
        return new ArrayList<>(recentRaw);
    }

    /** Replaces the session's lines with {@code edited}, keeping the newest {@code added} ones. */
    public void replaceSession(List<String> edited, int added) {
        List<Item> current = new ArrayList<>(sessionItems());
        int split = current.size() - Math.min(added, current.size());
        List<Item> old = current.subList(0, split);
        List<Item> kept = current.subList(split, current.size());
        for (int i = 0; i < current.size(); i++) items.removeLast();
        int[] sources = EditMapping.sources(texts(old), edited);
        for (int i = 0; i < sources.length; i++) {
            int speaker = sources[i] < 0 ? 0 : old.get(sources[i]).speaker;
            items.addLast(new Item(edited.get(i), speaker, session, null));
        }
        items.addAll(kept);
        sessionSize = edited.size() + kept.size();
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
