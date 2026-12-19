package com.example.subtitles.model.transcription.core;

import java.util.Arrays;

/** The audio of the sentence being spoken, with where to cut it and where its speech lies. */
final class OpenSegment {

    private static final int SAMPLE_RATE = 16000;

    private final FloatBuffer audio = new FloatBuffer();
    private final LevelCut level = new LevelCut();
    private boolean continued;

    /** Starts with the sound from just before the speech, which is not part of the level check. */
    void begin(FloatBuffer preRoll) {
        audio.clear();
        audio.add(preRoll.data, 0, preRoll.size);
        level.reset(preRoll.size);
        continued = false;
    }

    /** Adds one window; true when a pause says the turn is over. */
    boolean add(float[] window) {
        audio.add(window, 0, window.length);
        return level.add(window);
    }

    int size() {
        return audio.size;
    }

    void clear() {
        audio.clear();
        level.reset(0);
        continued = false;
    }

    /** Copy of the first {@code cut} samples. */
    float[] first(int cut) {
        return Arrays.copyOf(audio.data, cut);
    }

    /** Copy of {@code length} samples from {@code from} on. */
    float[] range(int from, int length) {
        return Arrays.copyOfRange(audio.data, from, from + length);
    }

    int lead(int cut) {
        return level.lead(cut);
    }

    int tail(int cut) {
        return level.tail(cut);
    }

    /** Where to cut in the pause just found: all but its end belongs to the finished sentence. */
    int pauseCut() {
        return audio.size - LevelCut.KEEP_SAMPLES;
    }

    /** Quietest spot of the last two seconds, for a sentence that became too long. */
    int quietestCut() {
        int from = Math.max(0, audio.size - 2 * SAMPLE_RATE);
        int frame = SAMPLE_RATE / 5;
        int best = audio.size;
        double bestEnergy = Double.MAX_VALUE;
        for (int s = from; s + frame <= audio.size; s += frame / 4) {
            double e = 0;
            for (int i = s; i < s + frame; i++) {
                e += audio.data[i] * audio.data[i];
            }
            if (e < bestEnergy) {
                bestEnergy = e;
                best = s + frame / 2;
            }
        }
        return best;
    }

    /** Drops the finished first {@code cut} samples; the rest is the start of the next sentence. */
    void continueAfter(int cut) {
        audio.dropFront(cut);
        level.continueAfter(cut);
        continued = true;
    }

    /** True when this is the rest of a segment that was cut. */
    boolean isContinued() {
        return continued;
    }

    double peak(int cut) {
        return level.peak(cut);
    }
}
