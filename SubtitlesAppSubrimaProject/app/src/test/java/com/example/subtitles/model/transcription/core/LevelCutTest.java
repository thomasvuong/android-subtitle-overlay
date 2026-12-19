package com.example.subtitles.model.transcription.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

public class LevelCutTest {

    private static final int W = LevelCut.WINDOW;
    private static final double SPEECH = 0.1;

    private final LevelCut level = new LevelCut();

    /** Constant samples: the power is amplitude squared, so -20 dB is a tenth of the amplitude. */
    private static float[] window(double amplitude) {
        float[] w = new float[W];
        Arrays.fill(w, (float) amplitude);
        return w;
    }

    private static double db(double below) {
        return SPEECH * Math.pow(10, -below / 20);
    }

    /** Adds n windows and returns the 1-based number of the first that asks for a cut, else 0. */
    private int feed(int n, double amplitude) {
        for (int i = 1; i <= n; i++) {
            if (level.add(window(amplitude))) return i;
        }
        return 0;
    }

    private void cutInPause(int size) {
        level.continueAfter(size - LevelCut.KEEP_SAMPLES);
    }

    @Test
    public void halfASecondIsSixteenWindows() {
        assertEquals(16, LevelCut.PAUSE_WINDOWS); // 15.6 rounded up
    }

    @Test
    public void cutsAfterAPause() {
        level.reset(0);
        assertEquals(0, feed(30, SPEECH));
        assertEquals(16, feed(40, db(30)));
    }

    @Test
    public void shortPauseDoesNotCut() {
        level.reset(0);
        for (int i = 0; i < 5; i++) {
            assertEquals(0, feed(30, SPEECH));
            assertEquals(0, feed(10, db(30))); // 0.32 s
        }
    }

    @Test
    public void swingsOfTenDbDoNotCut() {
        level.reset(0);
        for (int i = 0; i < 10; i++) {
            assertEquals(0, feed(20, SPEECH));
            assertEquals(0, feed(20, db(10)));
        }
    }

    @Test
    public void thresholdIsFifteenDb() {
        level.reset(0);
        feed(10, SPEECH);
        assertEquals(0, feed(40, db(14.5)));
        assertEquals(16, feed(40, db(15.5)));
    }

    @Test
    public void tooLittleSpeechBeforeThePauseDoesNotCut() {
        level.reset(0);
        assertEquals(0, feed(7, SPEECH));
        assertEquals(0, feed(40, db(30)));
        level.reset(0);
        assertEquals(0, feed(8, SPEECH));
        assertEquals(16, feed(40, db(30)));
    }

    @Test
    public void softSpeakerAfterALoudOneGetsAnOwnCut() {
        level.reset(0);
        feed(30, SPEECH);
        assertEquals(16, feed(40, db(50)));
        cutInPause(46 * W);
        assertEquals(0, feed(10, db(50)));
        assertEquals(0, feed(30, db(20))); // 20 dB softer, yet now the loudest
        assertEquals(16, feed(40, db(50)));
    }

    @Test
    public void steadyNoiseNeverCutsAlsoAfterACut() {
        level.reset(0);
        assertEquals(0, feed(300, db(50)));
        level.reset(0);
        feed(30, SPEECH);
        assertEquals(16, feed(16, db(50)));
        cutInPause(46 * W);
        assertEquals(0, feed(300, db(50)));
    }

    @Test
    public void digitalSilenceIsAPauseAndAloneNoReasonToCut() {
        level.reset(0);
        assertEquals(0, feed(100, 0));
        assertEquals(0, feed(10, SPEECH));
        assertEquals(16, feed(40, 0));
    }

    @Test
    public void leadAndTailSurroundTheSpeech() {
        level.reset(9600); // pre-roll counts as lead
        feed(2, db(30));
        feed(10, SPEECH);
        feed(5, db(30));
        feed(3, db(10));
        feed(4, db(30));
        int size = 9600 + 24 * W;
        assertEquals(9600 + 2 * W, level.lead(size));
        assertEquals(4 * W, level.tail(size));
        // cut 100 samples into window 14 (a quiet one): 12 windows end with the loud part
        int cut = 9600 + 13 * W + 100;
        assertEquals(9600 + 2 * W, level.lead(cut));
        assertEquals(W + 100, level.tail(cut));
    }

    @Test
    public void nothingMeasuredMeansNoSpeech() {
        level.reset(9600);
        assertEquals(9600, level.lead(9600));
        assertEquals(0, level.tail(9600));
    }

    @Test
    public void pieceOfAWindowAfterACutCountsAsLead() {
        level.reset(0);
        feed(10, SPEECH);
        level.continueAfter(3 * W + 112); // 400 samples of window 4 are left, then 6 windows
        int size = 400 + 6 * W;
        assertEquals(400, level.lead(size));
        assertEquals(0, level.tail(size));
        feed(2, db(30));
        assertEquals(2 * W, level.tail(size + 2 * W));
    }

    private static float[] noisy(Random random, double amplitude) {
        float[] w = new float[W];
        for (int i = 0; i < W; i++) w[i] = (float) (amplitude * (random.nextBoolean() ? 1 : -1)
                * (0.9 + 0.2 * random.nextDouble()));
        return w;
    }

    /** Runs the same steps as the transcriber while the voice detector stays on. */
    @Test
    public void cutsNeitherLoseNorRepeatSamples() {
        Random random = new Random(1);
        FloatBuffer preRoll = new FloatBuffer();
        FloatBuffer all = new FloatBuffer();
        for (int i = 0; i < 18; i++) preRoll.add(noisy(random, db(40)), 0, W);
        all.add(preRoll.data, 0, preRoll.size);
        OpenSegment segment = new OpenSegment();
        segment.begin(preRoll);

        // windows of speech, pause, speech, ...; the 500 reach the 12 s limit
        int[] turns = {60, 30, 500, 40, 20, 17, 30, 5};
        List<float[]> parts = new ArrayList<>();
        int pauses = 0;
        int limits = 0;
        for (int i = 0; i < turns.length; i++) {
            for (int n = 0; n < turns[i]; n++) {
                float[] w = noisy(random, i % 2 == 0 ? SPEECH : db(40));
                all.add(w, 0, W);
                boolean pause = segment.add(w);
                if (!pause && segment.size() < 192000) continue;
                int cut = pause ? segment.pauseCut() : segment.quietestCut();
                if (pause) pauses++; else limits++;
                assertTrue(cut > 0 && cut <= segment.size());
                assertTrue(segment.lead(cut) + segment.tail(cut) < cut);
                parts.add(segment.first(cut));
                int rest = segment.size() - cut;
                segment.continueAfter(cut);
                assertEquals(rest, segment.size());
                if (pause) assertEquals(LevelCut.KEEP_SAMPLES, rest);
            }
        }
        parts.add(segment.first(segment.size()));
        assertEquals(3, pauses);
        assertEquals(1, limits);

        FloatBuffer joined = new FloatBuffer();
        for (float[] part : parts) joined.add(part, 0, part.length);
        assertArrayEquals(Arrays.copyOf(all.data, all.size),
                Arrays.copyOf(joined.data, joined.size), 0f);
    }

    @Test
    public void newSegmentForgetsTheOldOne() {
        FloatBuffer none = new FloatBuffer();
        OpenSegment segment = new OpenSegment();
        segment.begin(none);
        for (int i = 0; i < 30; i++) assertFalse(segment.add(window(SPEECH)));
        segment.begin(none);
        assertEquals(0, segment.size());
        for (int i = 0; i < 40; i++) assertFalse(segment.add(window(db(30))));
        assertEquals(0, segment.lead(segment.size()));
        assertEquals(0, segment.tail(segment.size()));
    }
}
