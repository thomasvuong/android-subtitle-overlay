package com.example.subtitles.model.transcription.speaker;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * After one line was given to another person: finds more lines that sound like that person. The
 * person who lost it may still be several people, so the lines are split in two by voice, and the
 * side with the given line again, as long as its halves are clearly two voices.
 */
final class VoiceRegroup {

    /** Halves more alike than this (cosine) are one voice: nothing to move. */
    private static final float ONE_VOICE = 0.5f;
    /** The same for splitting the side with the given line again. */
    private static final float ONE_VOICE_AGAIN = 0.4f;
    /** A line must be this much closer to the given line's half (cosine) to move. */
    private static final float MARGIN = 0.1f;
    private static final int MIN_LINES = 3;
    private static final int LONGEST_STARTS = 6;
    private static final int ROUNDS = 12;

    private VoiceRegroup() {}

    /** A line; the seed is all lines of the target together. */
    private static final class Item {
        final long key;
        final boolean seed;
        final float[] sum;
        final float[] unit;
        final float seconds;

        Item(long key, boolean seed, VoiceSum voice) {
            this.key = key;
            this.seed = seed;
            this.sum = voice.sum();
            this.unit = voice.unit();
            this.seconds = voice.seconds();
        }
    }

    /** Items sorted to two sides. */
    private static final class Split {
        final boolean[] first;
        final float[] firstVoice;
        final float[] secondVoice;
        boolean seedIsFirst;
        /** How well every side holds together. */
        final float score;

        Split(List<Item> items, boolean[] first) {
            this.first = first;
            float[] a = sumOf(items, first, true), b = sumOf(items, first, false);
            this.firstVoice = unit(a);
            this.secondVoice = unit(b);
            this.score = length(a) + length(b);
            for (int i = 0; i < first.length; i++) if (items.get(i).seed) seedIsFirst = first[i];
        }
    }

    /**
     * @param voices  voice per line; lines without one are never moved
     * @param target  lines of the person who got a line
     * @param rest    lines of the person who lost it
     * @param pinned  lines the user assigned by hand: they stay where they are
     * @return the lines of {@code rest} that sound like the target
     */
    static Set<Long> similar(Map<Long, VoiceSum> voices, Collection<Long> target,
                             Collection<Long> rest, Collection<Long> pinned) {
        List<Item> items = items(voices, target, rest);
        if (items.isEmpty()) return Collections.emptySet();
        List<Item> side = sideOfSeed(items, ONE_VOICE);
        if (side.size() == 1) return Collections.emptySet();
        while (true) {
            List<Item> smaller = sideOfSeed(side, ONE_VOICE_AGAIN);
            if (smaller.size() == 1 || smaller.size() == side.size()) break;
            side = smaller;
        }
        Set<Long> out = new TreeSet<>();
        for (Item item : side) if (!item.seed && !pinned.contains(item.key)) out.add(item.key);
        return out;
    }

    /** In the order of the lines, the seed at its first one; empty when the target has no voice. */
    private static List<Item> items(Map<Long, VoiceSum> voices, Collection<Long> target,
                                    Collection<Long> rest) {
        VoiceSum seed = new VoiceSum();
        for (long key : target) seed.add(voices.get(key));
        if (seed.unit() == null) return Collections.emptyList();
        List<Item> out = new ArrayList<>();
        out.add(new Item(Collections.min(target), true, seed));
        for (long key : new TreeSet<>(rest)) {
            VoiceSum voice = voices.get(key);
            if (voice != null && voice.unit() != null) out.add(new Item(key, false, voice));
        }
        out.sort((a, b) -> Long.compare(a.key, b.key));
        return out;
    }

    /** The seed and all items clearly on its side; only the seed when there are no two voices. */
    private static List<Item> sideOfSeed(List<Item> items, float oneVoice) {
        Split split = bestSplit(items);
        boolean two = split != null
                && VoiceClusters.dot(split.firstVoice, split.secondVoice) <= oneVoice;
        List<Item> out = new ArrayList<>();
        for (Item item : items) {
            if (item.seed || (two && leaning(item, split) > MARGIN)) out.add(item);
        }
        return out;
    }

    /** How much closer the item is to the seed's side than to the other one. */
    private static float leaning(Item item, Split split) {
        float toFirst = VoiceClusters.dot(item.unit, split.firstVoice)
                - VoiceClusters.dot(item.unit, split.secondVoice);
        return split.seedIsFirst ? toFirst : -toFirst;
    }

    /** Null when no start leads to two sides. */
    private static Split bestSplit(List<Item> items) {
        if (items.size() < MIN_LINES) return null;
        Split best = null;
        for (int start : starts(items)) {
            Split split = splitFrom(items, start);
            if (split != null && (best == null || split.score > best.score)) best = split;
        }
        return best;
    }

    /** The seed and the longest items. */
    private static Set<Integer> starts(List<Item> items) {
        List<Integer> longest = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) longest.add(i);
        longest.sort((a, b) -> Float.compare(items.get(b).seconds, items.get(a).seconds));
        Set<Integer> out = new TreeSet<>(longest.subList(0, Math.min(LONGEST_STARTS, items.size())));
        for (int i = 0; i < items.size(); i++) if (items.get(i).seed) out.add(i);
        return out;
    }

    /** 2-means from this item and the one least like it. */
    private static Split splitFrom(List<Item> items, int start) {
        float[] a = items.get(start).unit;
        float[] b = leastLike(a, items);
        Split split = null;
        for (int round = 0; round < ROUNDS; round++) {
            boolean[] first = new boolean[items.size()];
            int count = 0;
            for (int i = 0; i < first.length; i++) {
                float[] v = items.get(i).unit;
                first[i] = VoiceClusters.dot(v, a) > VoiceClusters.dot(v, b);
                if (first[i]) count++;
            }
            if (count == 0 || count == first.length) break;
            if (split != null && Arrays.equals(first, split.first)) break;
            split = new Split(items, first);
            a = split.firstVoice;
            b = split.secondVoice;
        }
        return split;
    }

    private static float[] leastLike(float[] voice, List<Item> items) {
        float[] out = voice;
        float least = Float.MAX_VALUE;
        for (Item item : items) {
            float s = VoiceClusters.dot(item.unit, voice);
            if (s < least) {
                least = s;
                out = item.unit;
            }
        }
        return out;
    }

    private static float[] sumOf(List<Item> items, boolean[] first, boolean side) {
        float[] out = new float[items.get(0).sum.length];
        for (int i = 0; i < first.length; i++) {
            if (first[i] != side) continue;
            float[] v = items.get(i).sum;
            for (int d = 0; d < out.length; d++) out[d] += v[d];
        }
        return out;
    }

    private static float[] unit(float[] sum) {
        float[] out = VoiceMean.normalise(sum);
        return out == null ? new float[sum.length] : out; // voices that cancel out: like nobody
    }

    private static float length(float[] v) {
        return (float) Math.sqrt(VoiceClusters.dot(v, v));
    }
}
