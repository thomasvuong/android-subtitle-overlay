package com.example.subtitles.model.transcription.speaker;

import java.util.ArrayList;
import java.util.List;

/**
 * Gives each sentence a speaker number (1, 2, ...; 0 = unknown) by comparing its voice embedding
 * with the running average voice of every speaker heard so far.
 */
public final class SpeakerTracker {

    /** Shorter speech says too little about the voice: keep the last speaker. */
    static final float MIN_ASSIGN_SEC = 0.8f;
    /** A new speaker is only created from speech at least this long. */
    static final float MIN_NEW_SEC = 1.5f;
    // Measured on Vietnamese voices after VoiceMean.centre, and only valid for such embeddings.
    // They lean towards splitting: one person split in two is joined again by giving both the same
    // name, but two people merged into one cannot be separated.
    /** Cosine from which a sentence surely belongs to a known speaker (and refines that voice). */
    static final float T_SAME = 0.25f;
    /** Cosine below which a sentence surely belongs to nobody known. */
    static final float T_NEW = 0.13f;
    static final int MAX_SPEAKERS = 8;
    /** One long sentence must not outweigh everything heard before. */
    static final float MAX_WEIGHT_SEC = 6f;

    /** Weighted sum of embeddings per speaker; normalised only when compared. */
    private final List<float[]> sums = new ArrayList<>();
    private int last;
    private float lastScore = Float.NaN;

    /**
     * @param emb embedding already passed through {@link VoiceMean#centre}
     * @return the speaker of the sentence; invalid or too short input gives the last speaker
     */
    public synchronized int assign(float[] emb, float durationSec) {
        lastScore = Float.NaN;
        if (!(durationSec >= MIN_ASSIGN_SEC)) return last; // also catches NaN
        float[] e = VoiceMean.normalise(emb);
        if (e == null || (!sums.isEmpty() && sums.get(0).length != e.length)) return last;
        if (sums.isEmpty()) {
            return durationSec >= MIN_NEW_SEC ? create(e, durationSec) : 0;
        }

        int best = 0;
        float score = -2f;
        for (int i = 0; i < sums.size(); i++) {
            float[] centroid = VoiceMean.normalise(sums.get(i));
            float s = centroid == null ? -1f : dot(centroid, e);
            if (s > score) {
                score = s;
                best = i;
            }
        }
        lastScore = score;
        if (score >= T_SAME) {
            sums.set(best, plusWeighted(sums.get(best), e, weight(durationSec)));
        } else if (score < T_NEW && durationSec >= MIN_NEW_SEC && sums.size() < MAX_SPEAKERS) {
            return create(e, durationSec);
        }
        last = best + 1;
        return last;
    }

    public synchronized int last() {
        return last;
    }

    /** Best cosine of the latest {@link #assign}, NaN when nothing was compared (for the log). */
    public synchronized float lastScore() {
        return lastScore;
    }

    public synchronized void reset() {
        sums.clear();
        last = 0;
        lastScore = Float.NaN;
    }

    private int create(float[] e, float durationSec) {
        sums.add(plusWeighted(new float[e.length], e, weight(durationSec)));
        last = sums.size();
        return last;
    }

    private static float weight(float durationSec) {
        return Math.min(durationSec, MAX_WEIGHT_SEC);
    }

    private static float[] plusWeighted(float[] sum, float[] e, float w) {
        float[] out = new float[sum.length];
        for (int i = 0; i < out.length; i++) out[i] = sum[i] + e[i] * w;
        return out;
    }

    private static float dot(float[] a, float[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++) s += (double) a[i] * b[i];
        return (float) s;
    }
}
