package com.example.subtitles.model.transcription.speaker;

import java.io.DataInputStream;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;

/**
 * Writes what the Android classes answer, for ParityTests.swift to compare. See
 * ios/scripts/make-golden.sh. {@code sessions <seeds> <long seeds>} invents its voices from a seed,
 * the same way as the Swift test; {@code clusters <cases.bin>} reads them from a file.
 */
public final class GoldenTraces {

    private static final int DIM = 24;
    private static final String[] NAMES = {"An", "Bình", "Cúc", ""};

    private long state;

    private GoldenTraces(long seed) {
        state = seed;
    }

    private double next() {
        state = state * 6364136223846793005L + 1442695040888963407L;
        return (state >>> 33) / (double) (1L << 31);
    }

    private int below(int n) {
        return (int) (next() * n);
    }

    private float[] near(float[] voice, float noise) {
        float[] out = new float[DIM];
        for (int i = 0; i < DIM; i++) {
            out[i] = (voice == null ? 0 : voice[i]) + noise * (float) (next() - 0.5);
        }
        return out;
    }

    public static void main(String[] args) throws IOException {
        PrintStream out = new PrintStream(System.out, false, "UTF-8");
        if (args[0].equals("clusters")) {
            clusters(Paths.get(args[1]), out);
        } else {
            for (int s = 1; s <= Integer.parseInt(args[1]); s++) new GoldenTraces(s).talk(s, 40, out);
            for (int s = 1; s <= Integer.parseInt(args[2]); s++) {
                new GoldenTraces(-s).talk(-s, 150, out);
            }
        }
        out.flush();
    }

    private void talk(int seed, int steps, PrintStream out) {
        out.println("talk " + seed + " " + steps);
        float[][] people = new float[2 + below(4)][];
        for (int i = 0; i < people.length; i++) people[i] = near(null, 1f);
        List<KnownVoice> known = new ArrayList<>();
        for (int i = below(3); i > 0; i--) {
            known.add(new KnownVoice("Quen " + i, near(people[below(people.length)], 0.5f)));
        }
        VoiceSession session = new VoiceSession(known);
        int lastTurn = 0;
        for (int step = 0; step < steps; step++) {
            double what = next();
            if (what < 0.8 || lastTurn == 0) {
                VoiceSession.Result r = session.add(sentence(people));
                out.println("say " + turns(r) + " " + new TreeMap<>(r.relabels));
                lastTurn = r.turns.get(r.turns.size() - 1).id;
                if (r.turns.size() > 1 && next() < 0.3) {
                    List<Integer> ids = new ArrayList<>();
                    for (VoiceSession.Turn t : r.turns) ids.add(t.id);
                    session.join(ids, r.turns.get(0).speaker);
                    out.println("join");
                }
            } else if (what < 0.9) {
                session.assign(Arrays.asList(1 + below(lastTurn)), 1 + below(4), next() < 0.5);
                out.println("assign");
            } else {
                session.setName(Arrays.asList(1 + below(4)), NAMES[below(NAMES.length)]);
                out.println("name");
            }
            out.println(session.last() + " " + session.numbers() + " "
                    + new TreeMap<>(session.recognised()) + " " + bits(session));
        }
    }

    private List<VoiceSession.Piece> sentence(float[][] people) {
        int n = below(13);
        float[] first = people[below(people.length)];
        float[] second = people[below(people.length)];
        int change = next() < 0.3 ? below(13) : 13;
        float noise = 0.4f + (float) next();
        List<VoiceSession.Piece> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(new VoiceSession.Piece(near(i < change ? first : second, noise), i * 0.5f,
                    i == n - 1 && next() < 0.2 ? 0.4f : 1.5f));
        }
        return out;
    }

    private static String turns(VoiceSession.Result r) {
        List<String> out = new ArrayList<>();
        for (VoiceSession.Turn t : r.turns) {
            out.add(t.id + ":" + t.speaker + ":" + t.from + "-" + t.to + ":"
                    + Integer.toHexString(Float.floatToIntBits(t.seconds)) + ":"
                    + Integer.toHexString(Float.floatToIntBits(t.startSec)));
        }
        return out.toString();
    }

    /** All voices of the session to the last bit. */
    private static String bits(VoiceSession session) {
        int hash = 17;
        for (int n : session.numbers()) {
            float[] voice = session.voiceOf(Arrays.asList(n));
            if (voice == null) continue;
            for (float x : voice) hash = hash * 31 + Float.floatToIntBits(x);
        }
        return Integer.toHexString(hash);
    }

    /** Per case: int n, then n times int sentence, float seconds, int (unused), 192 floats. */
    private static void clusters(Path file, PrintStream out) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            while (true) {
                byte[] head = new byte[4];
                if (in.read(head) < 4) return;
                int n = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getInt();
                List<float[]> voices = new ArrayList<>();
                float[] sec = new float[n];
                int[] sentence = new int[n];
                for (int i = 0; i < n; i++) {
                    byte[] row = new byte[4 * 195];
                    in.readFully(row);
                    ByteBuffer b = ByteBuffer.wrap(row).order(ByteOrder.LITTLE_ENDIAN);
                    sentence[i] = b.getInt();
                    sec[i] = b.getFloat();
                    b.getInt();
                    float[] v = new float[192];
                    for (int d = 0; d < 192; d++) v[d] = b.getFloat();
                    voices.add(v);
                }
                out.println(Arrays.toString(VoiceClusters.label(voices, sec, sentence)));
            }
        }
    }
}
