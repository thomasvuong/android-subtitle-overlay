package com.example.subtitles.model.transcription.speaker;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;

/** Voices as text, for the files that keep them. */
final class VoiceCodec {

    private VoiceCodec() {}

    static String encode(float[] v) {
        ByteBuffer bb = ByteBuffer.allocate(v.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float x : v) bb.putFloat(x);
        return Base64.getEncoder().withoutPadding().encodeToString(bb.array());
    }

    /**
     * Null when the voice has another length or is unusable.
     *
     * @throws IllegalArgumentException when {@code text} is damaged
     */
    static float[] decode(String text, int dim) {
        byte[] raw = Base64.getDecoder().decode(text);
        if (raw.length != dim * 4) return null;
        float[] v = new float[dim];
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(v);
        return VoiceMean.normalise(v) == null ? null : v;
    }
}
