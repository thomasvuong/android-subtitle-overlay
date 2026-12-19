package com.example.subtitles.model.transcription.speaker;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SpeakerTrackerTest {

    private final SpeakerTracker tracker = new SpeakerTracker();

    private static float[] v(float... x) {
        return x;
    }

    /** Unit vector along one axis: cosine 0 with every other axis. */
    private static float[] axis(int i) {
        float[] out = new float[12];
        out[i] = 1f;
        return out;
    }

    @Test
    public void similarVoiceIsTheSameSpeakerWhateverItsLength() {
        assertEquals(1, tracker.assign(v(1, 0), 2f));
        assertEquals(1, tracker.assign(v(30, 40), 2f)); // cosine 0.6
        assertEquals(0.6f, tracker.lastScore(), 1e-5);
    }

    @Test
    public void differentVoiceIsANewSpeakerAndTheFirstIsRecognisedAgain() {
        assertEquals(1, tracker.assign(v(1, 0), 2f));
        assertEquals(2, tracker.assign(v(0, 1), 2f));
        assertEquals(1, tracker.assign(v(1, 0.1f), 2f));
        assertEquals(1, tracker.last());
    }

    @Test
    public void confidentSentenceRefinesTheVoice() {
        tracker.assign(v(1, 0), 2f);
        tracker.assign(v(0.6f, 0.8f), 2f); // sum (2+1.2, 1.6) = (3.2, 1.6), cosine with y = 0.447
        assertEquals(1, tracker.assign(v(0, 1), 2f));
        assertEquals(0.4472f, tracker.lastScore(), 1e-3);
    }

    @Test
    public void doubtfulSentenceGoesToTheBestVoiceWithoutChangingIt() {
        tracker.assign(v(1, 0), 2f);
        assertEquals(1, tracker.assign(v(0.2f, 0.9798f), 2f)); // between T_NEW and T_SAME
        assertEquals(2, tracker.assign(v(0, 1), 2f)); // would score 0.63 had the voice moved
    }

    @Test
    public void weightOfALongSentenceIsCapped() {
        tracker.assign(v(1, 0), 60f); // counts as 6 s
        tracker.assign(v(0.6f, 0.8f), 6f); // sum (6+3.6, 4.8) = (9.6, 4.8), cosine with y = 0.447
        assertEquals(1, tracker.assign(v(0, 1), 2f));
    }

    @Test
    public void shortSpeechKeepsTheLastSpeaker() {
        assertEquals(0, tracker.assign(v(1, 0), 0.7f));
        assertEquals(0, tracker.assign(v(1, 0), 1.4f)); // long enough to compare, not to create
        assertEquals(1, tracker.assign(v(1, 0), 1.5f));
        assertEquals(2, tracker.assign(v(0, 1), 1.5f));
        assertEquals(2, tracker.assign(v(1, 0), 0.79f));
        assertEquals(1, tracker.assign(v(1, 0), 0.8f));
    }

    @Test
    public void unknownVoiceTooShortToCreateGoesToTheBest() {
        tracker.assign(v(1, 0), 2f);
        assertEquals(1, tracker.assign(v(0, 1), 1.2f));
        assertEquals(2, tracker.assign(v(0, 1), 1.5f));
    }

    @Test
    public void neverMoreThanEightSpeakers() {
        for (int i = 0; i < 8; i++) assertEquals(i + 1, tracker.assign(axis(i), 2f));
        int ninth = tracker.assign(axis(8), 2f);
        assertTrue(ninth >= 1 && ninth <= 8);
        assertEquals(8, tracker.assign(axis(7), 2f));
    }

    @Test
    public void invalidEmbeddingKeepsTheLastSpeaker() {
        assertEquals(0, tracker.assign(null, 2f));
        tracker.assign(v(1, 0), 2f);
        tracker.assign(v(0, 1), 2f);
        assertEquals(2, tracker.assign(null, 2f));
        assertEquals(2, tracker.assign(v(), 2f));
        assertEquals(2, tracker.assign(v(0, 0), 2f));
        assertEquals(2, tracker.assign(v(Float.NaN, 1), 2f));
        assertEquals(2, tracker.assign(v(Float.POSITIVE_INFINITY, 1), 2f));
        assertEquals(2, tracker.assign(v(1, 0, 0), 2f));
        assertEquals(2, tracker.assign(v(1, 0), Float.NaN));
        assertEquals(1, tracker.assign(v(1, 0), 2f)); // the voices are still intact
    }

    @Test
    public void thresholdsAreTheMeasuredOnes() {
        tracker.assign(v(1, 0), 2f);
        assertEquals(1, tracker.assign(v(0.14f, 0.99015f), 2f)); // just above T_NEW 0.13
        assertEquals(2, tracker.assign(v(0.12f, 0.99277f), 2f)); // just below it
    }

    @Test
    public void inputIsNotModified() {
        float[] e = v(3, 4);
        tracker.assign(e, 2f);
        assertArrayEquals(v(3, 4), e, 0f);
    }

    @Test
    public void resetForgetsEverybody() {
        tracker.assign(v(1, 0), 2f);
        tracker.assign(v(0, 1), 2f);
        tracker.reset();
        assertEquals(0, tracker.last());
        assertEquals(1, tracker.assign(v(0, 1), 2f));
    }

    @Test
    public void spanDropsPreRollAndSilence() {
        SpeechSpan s = SpeechSpan.of(48000, 9600, 8000, 128000);
        assertEquals(9600, s.from);
        assertEquals(30400, s.length);
        assertEquals(30400, s.speechSamples);
    }

    @Test
    public void spanTakesTheMiddleOfLongSpeech() {
        SpeechSpan s = SpeechSpan.of(192000, 9600, 0, 128000); // 182400 of speech, 54400 too much
        assertEquals(9600 + 27200, s.from);
        assertEquals(128000, s.length);
        assertEquals(182400, s.speechSamples);
    }

    @Test
    public void spanOfNothingButSilenceIsEmpty() {
        SpeechSpan s = SpeechSpan.of(10000, 9600, 8000, 128000);
        assertEquals(0, s.length);
        assertEquals(0, s.speechSamples);
    }
}
