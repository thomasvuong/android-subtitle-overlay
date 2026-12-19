package com.example.subtitles.model.transcription.speaker;

/** Everything heard of one voice: embeddings added up, weighted by their seconds. */
final class VoiceSum {

    private float[] sum; // null until something was added
    private float sec;

    static VoiceSum of(float[] sum, float sec) {
        VoiceSum out = new VoiceSum();
        out.sum = sum.clone();
        out.sec = sec;
        return out;
    }

    void add(float[] voice, float seconds) {
        add(voice, seconds, seconds);
    }

    void add(VoiceSum other) {
        if (other != null && other.sum != null) add(other.sum, 1f, other.sec);
    }

    private void add(float[] v, float weight, float seconds) {
        if (sum == null) sum = new float[v.length];
        for (int i = 0; i < sum.length; i++) sum[i] += v[i] * weight;
        sec += seconds;
    }

    float seconds() {
        return sec;
    }

    /** Copy, not unit length; null when nothing was added. */
    float[] sum() {
        return sum == null ? null : sum.clone();
    }

    /** Null when there is no usable voice. */
    float[] unit() {
        return VoiceMean.normalise(sum);
    }
}
