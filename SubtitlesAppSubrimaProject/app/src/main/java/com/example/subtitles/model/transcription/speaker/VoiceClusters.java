package com.example.subtitles.model.transcription.speaker;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Sorts short pieces of speech by voice, looking at all of them at once. The constants were tuned
 * on Vietnamese voices after {@link VoiceMean#centre} and only fit such embeddings.
 */
final class VoiceClusters {

    static final int MAX_PEOPLE = 8;
    /** Groups of pieces are joined while their average cosine is at least this. */
    private static final double T_JOIN = 0.14;
    /** Less speech than this does not make a person. */
    private static final double MIN_PERSON_SEC = 4.5;
    /** Groups whose average voices are this close are one person. */
    private static final double T_SAME_PERSON = 0.45;
    /** Price of a change of person inside a sentence. */
    private static final double CHANGE_COST = 0.1;
    private static final int ROUNDS = 3;
    private static final float NONE = -9f;

    private VoiceClusters() {}

    /**
     * @param e        unit-length voice of each piece
     * @param sec      how much each piece counts
     * @param sentence sentence of each piece; pieces of one sentence are in order
     * @return for each piece its person 0, 1, ... in order of first appearance
     */
    static int[] label(List<float[]> e, float[] sec, int[] sentence) {
        int n = e.size();
        if (n == 0) return new int[0];
        int[] groups = join(e);
        List<Integer> people = longEnough(groups, sec);
        mergeAlike(e, groups, people);
        float[][] centres = centres(e, groups, people);
        for (int round = 0; round < ROUNDS; round++) {
            int[] path = path(scores(e, centres), sentence);
            centres = pick(centres, withEnoughSpeech(path, sec, centres.length));
            path = path(scores(e, centres), sentence);
            List<Integer> used = used(path, centres.length);
            centres = used.size() == centres.length ? centres(e, path, used) : pick(centres, used);
        }
        return inOrderOfAppearance(path(scores(e, centres), sentence));
    }

    /** Average linkage: the group of each piece, named after the group's first piece. */
    private static int[] join(List<float[]> e) {
        int n = e.size();
        float[][] s = similarities(e);
        int[] size = new int[n];
        int[] group = new int[n];
        int[] partner = new int[n]; // best partner per row, so a round need not scan everything
        boolean[] alive = new boolean[n];
        Arrays.fill(size, 1);
        Arrays.fill(alive, true);
        for (int i = 0; i < n; i++) {
            group[i] = i;
            partner[i] = argmax(s[i]);
        }
        for (int left = n; left > 1; left--) {
            int i = -1;
            for (int r = 0; r < n; r++) {
                if (alive[r] && (i < 0 || s[r][partner[r]] > s[i][partner[i]])) i = r;
            }
            int j = partner[i];
            if (s[i][j] < T_JOIN) break;
            if (i > j) {
                int t = i;
                i = j;
                j = t;
            }
            joinRows(s, i, j, size, alive);
            for (int k = 0; k < n; k++) if (group[k] == j) group[k] = i;
            updatePartners(s, i, j, alive, partner);
        }
        return group;
    }

    private static float[][] similarities(List<float[]> e) {
        int n = e.size();
        float[][] s = new float[n][n];
        for (int i = 0; i < n; i++) {
            s[i][i] = NONE;
            for (int j = 0; j < i; j++) s[i][j] = s[j][i] = dot(e.get(i), e.get(j));
        }
        return s;
    }

    /** Row i becomes the average over both groups; row j is gone. */
    private static void joinRows(float[][] s, int i, int j, int[] size, boolean[] alive) {
        float a = size[i], b = size[j];
        for (int k = 0; k < s.length; k++) {
            if (!alive[k] || k == i || k == j) continue;
            s[i][k] = s[k][i] = (s[i][k] * a + s[j][k] * b) / (a + b);
            s[k][j] = NONE;
        }
        s[i][j] = NONE;
        Arrays.fill(s[j], NONE);
        size[i] += size[j];
        alive[j] = false;
    }

    private static void updatePartners(float[][] s, int i, int j, boolean[] alive, int[] partner) {
        for (int k = 0; k < s.length; k++) {
            if (!alive[k]) continue;
            int p = partner[k];
            if (k == i || p == i || p == j) partner[k] = argmax(s[k]);
            else if (s[k][i] > s[k][p] || (s[k][i] == s[k][p] && i < p)) partner[k] = i;
        }
    }

    /** Groups with enough speech, longest first; the longest one when none has. */
    private static List<Integer> longEnough(int[] groups, float[] sec) {
        double[] total = secondsOf(groups, sec, groups.length);
        List<Integer> sorted = used(groups, groups.length);
        sorted.sort((a, b) -> Double.compare(total[b], total[a])); // stable: ties stay in order
        List<Integer> out = new ArrayList<>();
        for (int g : sorted) {
            if (total[g] >= MIN_PERSON_SEC && out.size() < MAX_PEOPLE) out.add(g);
        }
        if (out.isEmpty()) out.add(sorted.get(0));
        return out;
    }

    private static void mergeAlike(List<float[]> e, int[] groups, List<Integer> people) {
        while (people.size() > 1) {
            float[][] c = centres(e, groups, people);
            int a = 0, b = 1;
            for (int i = 0; i < c.length; i++) {
                for (int j = i + 1; j < c.length; j++) {
                    if (dot(c[i], c[j]) > dot(c[a], c[b])) {
                        a = i;
                        b = j;
                    }
                }
            }
            if (dot(c[a], c[b]) < T_SAME_PERSON) return;
            int from = people.remove(b), to = people.get(a);
            for (int k = 0; k < groups.length; k++) if (groups[k] == from) groups[k] = to;
        }
    }

    private static float[][] centres(List<float[]> e, int[] groups, List<Integer> wanted) {
        float[][] out = new float[wanted.size()][];
        for (int c = 0; c < out.length; c++) {
            float[] sum = new float[e.get(0).length];
            for (int i = 0; i < groups.length; i++) {
                if (groups[i] != wanted.get(c)) continue;
                float[] v = e.get(i);
                for (int d = 0; d < sum.length; d++) sum[d] += v[d];
            }
            float[] unit = VoiceMean.normalise(sum);
            out[c] = unit == null ? sum : unit;
        }
        return out;
    }

    static float[][] scores(List<float[]> e, float[][] centres) {
        float[][] out = new float[e.size()][centres.length];
        for (int i = 0; i < out.length; i++) {
            for (int c = 0; c < centres.length; c++) out[i][c] = dot(e.get(i), centres[c]);
        }
        return out;
    }

    /** For each piece the person of the best path, where a change inside a sentence has a price. */
    static int[] path(float[][] scores, int[] sentence) {
        int n = scores.length;
        int[] out = new int[n];
        int[][] from = new int[n][];
        double[] best = null;
        for (int i = 0; i < n; i++) {
            boolean first = i == 0 || sentence[i] != sentence[i - 1];
            int k = scores[i].length;
            double[] next = new double[k];
            from[i] = new int[k];
            int b = first ? 0 : argmax(best);
            for (int c = 0; c < k; c++) {
                boolean stays = first || best[c] >= best[b] - CHANGE_COST;
                from[i][c] = stays ? c : b;
                next[c] = (first ? 0 : stays ? best[c] : best[b] - CHANGE_COST) + scores[i][c];
            }
            best = next;
            boolean last = i == n - 1 || sentence[i + 1] != sentence[i];
            if (last) trace(out, from, sentence, i, argmax(best));
        }
        return out;
    }

    private static void trace(int[] out, int[][] from, int[] sentence, int end, int person) {
        int c = person;
        for (int i = end; i >= 0 && sentence[i] == sentence[end]; i--) {
            out[i] = c;
            c = from[i][c];
        }
    }

    private static List<Integer> withEnoughSpeech(int[] path, float[] sec, int count) {
        double[] total = secondsOf(path, sec, count);
        int[] pieces = new int[count];
        for (int p : path) pieces[p]++;
        List<Integer> out = new ArrayList<>();
        int most = 0;
        for (int c = 0; c < count; c++) {
            if (total[c] >= MIN_PERSON_SEC) out.add(c);
            if (pieces[c] > pieces[most]) most = c;
        }
        if (out.isEmpty()) out.add(most);
        return out;
    }

    private static double[] secondsOf(int[] groups, float[] sec, int count) {
        double[] out = new double[count];
        for (int i = 0; i < groups.length; i++) out[groups[i]] += sec[i];
        return out;
    }

    /** The values that occur in {@code groups}, ascending. */
    private static List<Integer> used(int[] groups, int count) {
        boolean[] seen = new boolean[count];
        for (int g : groups) seen[g] = true;
        List<Integer> out = new ArrayList<>();
        for (int g = 0; g < count; g++) if (seen[g]) out.add(g);
        return out;
    }

    private static float[][] pick(float[][] centres, List<Integer> wanted) {
        float[][] out = new float[wanted.size()][];
        for (int i = 0; i < out.length; i++) out[i] = centres[wanted.get(i)];
        return out;
    }

    private static int[] inOrderOfAppearance(int[] labels) {
        List<Integer> order = new ArrayList<>();
        int[] out = new int[labels.length];
        for (int i = 0; i < out.length; i++) {
            if (!order.contains(labels[i])) order.add(labels[i]);
            out[i] = order.indexOf(labels[i]);
        }
        return out;
    }

    private static int argmax(float[] v) {
        int best = 0;
        for (int i = 1; i < v.length; i++) if (v[i] > v[best]) best = i;
        return best;
    }

    private static int argmax(double[] v) {
        int best = 0;
        for (int i = 1; i < v.length; i++) if (v[i] > v[best]) best = i;
        return best;
    }

    static float dot(float[] a, float[] b) {
        float s = 0;
        for (int i = 0; i < a.length; i++) s += a[i] * b[i];
        return s;
    }
}
