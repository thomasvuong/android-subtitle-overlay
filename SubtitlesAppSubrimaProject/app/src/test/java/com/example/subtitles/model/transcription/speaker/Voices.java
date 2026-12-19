package com.example.subtitles.model.transcription.speaker;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Made-up voices whose cosines are easy to read. */
final class Voices {

    private Voices() {}

    /** Cosine 0 with every other axis. */
    static float[] axis(int i) {
        float[] out = new float[12];
        out[i] = 1f;
        return out;
    }

    static float[] at(double degrees) {
        double r = Math.toRadians(degrees);
        return new float[]{(float) Math.cos(r), (float) Math.sin(r)};
    }

    /** {@code n} pieces of 1.5 s every 0.5 s; each counts as 0.5 s. */
    static List<VoiceSession.Piece> pieces(float[] voice, int n) {
        List<float[]> all = new ArrayList<>();
        for (int i = 0; i < n; i++) all.add(voice);
        return pieces(all);
    }

    static List<VoiceSession.Piece> pieces(List<float[]> voices) {
        List<VoiceSession.Piece> out = new ArrayList<>();
        for (float[] v : voices) out.add(new VoiceSession.Piece(v, out.size() * 0.5f, 1.5f));
        return out;
    }

    static List<Integer> speakers(VoiceSession.Result r) {
        List<Integer> out = new ArrayList<>();
        for (VoiceSession.Turn t : r.turns) out.add(t.speaker);
        return out;
    }

    static List<Integer> list(Integer... x) {
        return Arrays.asList(x);
    }
}
