package com.example.subtitles.model.transcription.speaker;

/**
 * Average of many voices as the speaker model sees them. All its embeddings share this direction,
 * which makes different people look alike; taking it away leaves what is personal in a voice.
 */
public final class VoiceMean {

    private VoiceMean() {}

    /**
     * Reads one number per line.
     *
     * @throws IllegalArgumentException unless there are exactly {@code length} finite numbers
     */
    public static float[] parse(String text, int length) {
        String trimmed = text == null ? "" : text.trim();
        String[] parts = trimmed.isEmpty() ? new String[0] : trimmed.split("\\s+");
        if (length <= 0 || parts.length != length) {
            throw new IllegalArgumentException(
                    "Voice mean has " + parts.length + " numbers, expected " + length);
        }
        float[] out = new float[length];
        for (int i = 0; i < length; i++) {
            out[i] = Float.parseFloat(parts[i]); // NumberFormatException is an IllegalArgument too
            if (Float.isNaN(out[i]) || Float.isInfinite(out[i])) {
                throw new IllegalArgumentException("Voice mean holds a non-finite number");
            }
        }
        return out;
    }

    /** Unit-length copy of {@code normalise(emb) - mean}; null when {@code emb} is unusable. */
    public static float[] centre(float[] emb, float[] mean) {
        float[] e = normalise(emb);
        if (e == null || e.length != mean.length) return null;
        float[] out = new float[e.length];
        for (int i = 0; i < out.length; i++) out[i] = e[i] - mean[i];
        return normalise(out);
    }

    /** Unit-length copy, or null for an empty, zero or non-finite vector. */
    static float[] normalise(float[] v) {
        if (v == null || v.length == 0) return null;
        double sq = 0;
        for (float x : v) sq += (double) x * x;
        double norm = Math.sqrt(sq);
        if (!(norm > 1e-9) || Double.isInfinite(norm)) return null;
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (float) (v[i] / norm);
        return out;
    }
}
