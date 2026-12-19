package com.example.subtitles.model.transcription.core;

import java.util.Arrays;

/**
 * Finds the pause between two people from the sound level alone. With room noise the voice detector
 * often stays on through such a pause, and making it stricter would lose soft and distant speech.
 * Levels are compared with the loudest window of the same segment, so a soft speaker after a loud
 * one is judged by their own voice.
 */
final class LevelCut {

    static final int WINDOW = 512;
    private static final int SAMPLE_RATE = 16000;
    /** A window this far below the peak counts as quiet. */
    private static final double DROP_DB = 15;
    private static final double QUIET = Math.pow(10, -DROP_DB / 10);
    /** A pause this long ends the turn: 16 windows. */
    private static final double PAUSE_SEC = 0.5;
    static final int PAUSE_WINDOWS = (int) Math.ceil(PAUSE_SEC * SAMPLE_RATE / WINDOW);
    /** Something must have been said before the pause. */
    static final int MIN_LOUD_WINDOWS = 8;
    /** The end of the pause (0.256 s) opens the next segment, so a soft first sound is not cut. */
    static final int KEEP_SAMPLES = 8 * WINDOW;
    /** Keeps digital silence comparable. */
    private static final double FLOOR = 1e-12;

    /// Samples at the start of the segment that no window covers: pre-roll, or a piece of a window
    private int unmeasured;
    private double[] powers = new double[400];
    private int count;
    private double peak;
    private int quietRun;
    private int loud;

    /** A new segment that starts with {@code unmeasured} samples not given to {@link #add}. */
    void reset(int unmeasured) {
        this.unmeasured = unmeasured;
        count = 0;
        peak = 0;
        quietRun = 0;
        loud = 0;
    }

    /** Adds the next window; true when the segment should be cut now. */
    boolean add(float[] window) {
        double sum = 0;
        for (float x : window) sum += (double) x * x;
        return addPower(sum / window.length + FLOOR);
    }

    private boolean addPower(double power) {
        if (count == powers.length) powers = Arrays.copyOf(powers, count * 2);
        powers[count++] = power;
        peak = Math.max(peak, power);
        if (power < peak * QUIET) {
            quietRun++;
        } else {
            quietRun = 0;
            loud++;
        }
        return quietRun >= PAUSE_WINDOWS && loud >= MIN_LOUD_WINDOWS;
    }

    /** The segment goes on after its first {@code cut} samples, as if it had begun there. */
    void continueAfter(int cut) {
        int from = Math.min(count, firstWindowFrom(cut));
        int rest = unmeasured + from * WINDOW - cut;
        double[] kept = Arrays.copyOfRange(powers, from, count);
        reset(rest);
        for (double p : kept) addPower(p);
    }

    /** Peak power of the windows within the first {@code cut} samples. */
    double peak(int cut) {
        return peakOf(windowsWithin(cut));
    }

    /** Samples before the first window near the peak, looking only at the first {@code cut}. */
    int lead(int cut) {
        int n = windowsWithin(cut);
        double limit = peakOf(n) * QUIET;
        for (int i = 0; i < n; i++) {
            if (powers[i] >= limit) return unmeasured + i * WINDOW;
        }
        return cut;
    }

    /** Samples between the last window near the peak and {@code cut}. */
    int tail(int cut) {
        int n = windowsWithin(cut);
        double limit = peakOf(n) * QUIET;
        for (int i = n - 1; i >= 0; i--) {
            if (powers[i] >= limit) return cut - unmeasured - (i + 1) * WINDOW;
        }
        return 0;
    }

    /** Index of the first window that starts at or after sample {@code cut}. */
    private int firstWindowFrom(int cut) {
        return cut <= unmeasured ? 0 : (cut - unmeasured + WINDOW - 1) / WINDOW;
    }

    /** Number of windows that end at or before sample {@code cut}. */
    private int windowsWithin(int cut) {
        return cut <= unmeasured ? 0 : Math.min(count, (cut - unmeasured) / WINDOW);
    }

    private double peakOf(int n) {
        double max = 0;
        for (int i = 0; i < n; i++) max = Math.max(max, powers[i]);
        return max;
    }
}
