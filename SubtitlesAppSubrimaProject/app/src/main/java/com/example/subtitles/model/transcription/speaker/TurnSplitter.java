package com.example.subtitles.model.transcription.speaker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Divides the text of a sentence among the people who said it, always between two words. */
public final class TurnSplitter {

    /** The best gap between words is looked for this close to the change of voice. */
    private static final float SEARCH_SEC = 0.6f;
    private static final Locale VI = new Locale("vi");

    /** What one person said. */
    public static final class Part {
        public final String text;
        public final int speaker;
        /** Start of its first word in the audio; 0 for the first part. */
        public final float startSec;
        /** The turns it consists of, at least one. */
        public final List<Integer> turnIds;

        Part(String text, int speaker, float startSec, List<Integer> turnIds) {
            this.text = text;
            this.speaker = speaker;
            this.startSec = startSec;
            this.turnIds = Collections.unmodifiableList(turnIds);
        }
    }

    private static final class Word {
        final float start;
        /** Time since the token before it. */
        final float gap;

        Word(float start, float gap) {
            this.start = start;
            this.gap = gap;
        }
    }

    /** Consecutive turns that share their words. */
    private static final class Group {
        final int firstWord;
        final List<VoiceSession.Turn> turns = new ArrayList<>();

        Group(int firstWord) {
            this.firstWord = firstWord;
        }

        /** Whoever has most seconds; the first one when equal. */
        int speaker() {
            Map<Integer, Float> seconds = new TreeMap<>();
            for (VoiceSession.Turn t : turns) seconds.merge(t.speaker, t.seconds, Float::sum);
            int best = turns.get(0).speaker;
            for (VoiceSession.Turn t : turns) {
                if (seconds.get(t.speaker) > seconds.get(best)) best = t.speaker;
            }
            return best;
        }
    }

    private TurnSplitter() {}

    /**
     * @param tokens     pieces of words; one that starts with '▁' or a space starts a word
     * @param timestamps start of each token in seconds
     * @return one part when the text cannot be divided; never empty
     */
    public static List<Part> split(String text, String[] tokens, float[] timestamps,
                                   List<VoiceSession.Turn> turns) {
        String[] words = text.trim().split("\\s+");
        List<Word> times = words(tokens, timestamps);
        boolean canSplit = times.size() == words.length;
        List<Group> groups = new ArrayList<>();
        for (VoiceSession.Turn turn : turns) {
            int word = groups.isEmpty() ? 0 : canSplit ? firstWordFrom(turn.startSec, times) : -1;
            boolean hasWords = groups.isEmpty() || word > groups.get(groups.size() - 1).firstWord;
            if (hasWords) groups.add(new Group(word));
            groups.get(groups.size() - 1).turns.add(turn);
        }
        return parts(words, times, withoutRepeats(groups));
    }

    private static List<Word> words(String[] tokens, float[] timestamps) {
        List<Word> out = new ArrayList<>();
        if (tokens == null || timestamps == null || tokens.length != timestamps.length) return out;
        boolean starts = true;
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i] == null ? "" : tokens[i];
            starts |= token.startsWith("▁") || token.startsWith(" ");
            if (!starts || token.replace("▁", "").trim().isEmpty()) continue;
            out.add(new Word(timestamps[i], i == 0 ? 0f : timestamps[i] - timestamps[i - 1]));
            starts = false;
        }
        return out;
    }

    /** The word the voice from {@code boundary} on begins with; -1 when no word was heard of it. */
    private static int firstWordFrom(float boundary, List<Word> words) {
        int close = -1, nearest = 0;
        for (int i = 0; i < words.size(); i++) {
            float distance = Math.abs(words.get(i).start - boundary);
            if (distance < Math.abs(words.get(nearest).start - boundary)) nearest = i;
            // The first word has nothing before it, so it is only taken when it stands alone
            if (distance <= SEARCH_SEC && (close < 0 || close == 0
                    || words.get(i).gap > words.get(close).gap)) close = i;
        }
        if (close >= 0) return close;
        boolean nothingAfter = words.get(words.size() - 1).start < boundary;
        return nothingAfter ? -1 : nearest;
    }

    private static List<Group> withoutRepeats(List<Group> groups) {
        List<Group> out = new ArrayList<>();
        for (Group g : groups) {
            Group previous = out.isEmpty() ? null : out.get(out.size() - 1);
            if (previous != null && previous.speaker() == g.speaker()) previous.turns.addAll(g.turns);
            else out.add(g);
        }
        return out;
    }

    private static List<Part> parts(String[] words, List<Word> times, List<Group> groups) {
        List<Part> out = new ArrayList<>();
        for (int g = 0; g < groups.size(); g++) {
            Group group = groups.get(g);
            int end = g + 1 < groups.size() ? groups.get(g + 1).firstWord : words.length;
            String text = String.join(" ",
                    java.util.Arrays.copyOfRange(words, group.firstWord, end));
            List<Integer> ids = new ArrayList<>();
            for (VoiceSession.Turn t : group.turns) ids.add(t.id);
            out.add(new Part(capitalised(text), group.speaker(),
                    g == 0 ? 0f : times.get(group.firstWord).start, ids));
        }
        return out;
    }

    private static String capitalised(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(VI) + s.substring(1);
    }
}
