package com.example.subtitles.model.transcript;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** One place that decides when a speaker label is shown, what it says and in which colour. */
public final class SpeakerLabels {

    // Readable on black, and none close to the live-text blue 0xFF64B5F6
    private static final int[] COLORS = {
            0xFFFFD54F, 0xFF81C784, 0xFFFF8A65, 0xFFF48FB1,
            0xFF4DD0B5, 0xFFCE93D8, 0xFFDCE775, 0xFFFFAB91};

    private static final int UNKNOWN_COLOR = 0xFF9E9E9E;

    /** Who speaks a line. */
    public static final class Label {
        /** Key of the line it stands above; 0 when it is about no line in particular. */
        public final long line;
        /** 0 when unknown. */
        public final int speaker;
        public final String name;
        public final int color;

        Label(long line, int speaker, String name, int color) {
            this.line = line;
            this.speaker = speaker;
            this.name = name;
            this.color = color;
        }
    }

    /** Everything said under one display name; several numbers when the user merged them. */
    public static final class Person {
        public final Label label;
        public final int sentences;

        Person(Label label, int sentences) {
            this.label = label;
            this.sentences = sentences;
        }
    }

    private SpeakerLabels() {}

    public static String displayName(int speaker, Map<Integer, String> names) {
        String custom = names.get(speaker);
        return custom != null && !custom.isEmpty() ? custom : "Người " + speaker;
    }

    /** In shared text one person talking alone stays clean, unless that person was given a name. */
    private static boolean needed(Collection<Integer> speakers, Map<Integer, String> names) {
        if (!names.isEmpty()) return true;
        Set<Integer> known = new HashSet<>(speakers);
        known.remove(0);
        return known.size() >= 2;
    }

    /** Null for an unknown speaker. People with the same name share the lowest number's colour. */
    public static Label of(int speaker, Map<Integer, String> names) {
        if (speaker <= 0) return null;
        String name = displayName(speaker, names);
        int first = speaker;
        for (int n = speaker - 1; n >= 1; n--) {
            if (displayName(n, names).equals(name)) first = n;
        }
        return new Label(0, speaker, name, COLORS[(first - 1) % COLORS.length]);
    }

    /** True when {@code current} must be written out after a line labelled {@code previous}. */
    private static boolean changes(Label previous, Label current) {
        return current != null && (previous == null || !previous.name.equals(current.name));
    }

    /** For text that leaves the app: the label where the speaker changes, else null. */
    public static List<Label> whereChanged(List<Integer> speakers, Map<Integer, String> names) {
        return whereChanged(speakers, speakers, names);
    }

    /** @param everyone all speakers of the session, also those of lines that are left out */
    public static List<Label> whereChanged(List<Integer> speakers, Collection<Integer> everyone,
                                           Map<Integer, String> names) {
        boolean show = needed(everyone, names);
        List<Label> out = new ArrayList<>();
        Label previous = null;
        for (int speaker : speakers) {
            Label label = show ? of(speaker, names) : null;
            out.add(changes(previous, label) ? label : null);
            previous = label;
        }
        return out;
    }

    /**
     * The label of every line of a saved session.
     *
     * @param unknown what to write above a line of an unknown speaker
     */
    public static List<Label> forLines(List<TranscriptStore.Line> lines,
                                       Map<Integer, String> names, String unknown) {
        List<Label> out = new ArrayList<>();
        for (TranscriptStore.Line line : lines) {
            Label label = of(line.speaker, names);
            out.add(label == null ? new Label(line.millis, 0, unknown, UNKNOWN_COLOR)
                    : new Label(line.millis, label.speaker, label.name, label.color));
        }
        return out;
    }

    /** All numbers shown under the same name as {@code speaker}: they are renamed together. */
    public static Set<Integer> sameName(int speaker, Collection<Integer> speakers,
                                        Map<Integer, String> names) {
        String name = displayName(speaker, names);
        Set<Integer> candidates = new TreeSet<>(speakers);
        candidates.addAll(names.keySet());
        Set<Integer> out = new TreeSet<>();
        out.add(speaker);
        for (int n : candidates) {
            if (n > 0 && displayName(n, names).equals(name)) out.add(n);
        }
        return out;
    }

    /** The people of a session, lowest number first. */
    public static List<Person> people(List<Integer> speakers, Map<Integer, String> names) {
        List<Person> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int speaker : new TreeSet<>(speakers)) {
            Label label = of(speaker, names);
            if (label == null || !seen.add(label.name)) continue;
            int count = 0;
            for (int s : speakers) {
                if (s > 0 && displayName(s, names).equals(label.name)) count++;
            }
            out.add(new Person(label, count));
        }
        return out;
    }
}
