package com.example.subtitles.model.transcription.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class GhostFilterTest {

    private static final double SPOKEN = 0.01;

    private final GhostFilter ghosts = new GhostFilter();

    private static double below(double db) {
        return SPOKEN * Math.pow(10, -db / 10);
    }

    @Test
    public void oneSoftWordAfterACutIsAGhost() {
        ghosts.onSent(SPOKEN);
        assertTrue(ghosts.isGhost("Vâng", true, below(21)));
        assertTrue(ghosts.isGhost(" Đấy ", true, below(15.1)));
        assertFalse(ghosts.isGhost("Vâng", true, below(14.9)));
    }

    @Test
    public void twoWordsAreKeptHoweverSoft() {
        ghosts.onSent(SPOKEN);
        assertFalse(ghosts.isGhost("Vâng ạ", true, below(30)));
    }

    @Test
    public void oneWordOfNormalLoudnessIsKept() {
        ghosts.onSent(SPOKEN);
        assertFalse(ghosts.isGhost("Vâng", true, below(10)));
    }

    @Test
    public void segmentThatDoesNotContinueIsKept() {
        ghosts.onSent(SPOKEN);
        assertFalse(ghosts.isGhost("Vâng", false, below(30)));
    }

    @Test
    public void ghostDoesNotMoveTheReferenceButASentSentenceDoes() {
        ghosts.onSent(SPOKEN);
        assertTrue(ghosts.isGhost("Vâng", true, below(30)));
        assertTrue(ghosts.isGhost("Thôi", true, below(30)));
        ghosts.onSent(below(20)); // a soft speaker: 30 is now only 10 dB lower
        assertFalse(ghosts.isGhost("Vâng", true, below(30)));
    }

    @Test
    public void noReferenceMeansNoGhost() {
        assertFalse(ghosts.isGhost("Vâng", true, below(60)));
        ghosts.onSent(SPOKEN);
        ghosts.reset();
        assertFalse(ghosts.isGhost("Vâng", true, below(60)));
    }

    @Test
    public void emptyTextIsNotAGhost() {
        ghosts.onSent(SPOKEN);
        assertFalse(ghosts.isGhost("", true, below(30)));
    }

    @Test
    public void segmentKnowsWhetherItContinuesAndItsOwnPeak() {
        OpenSegment segment = new OpenSegment();
        segment.begin(new FloatBuffer());
        float[] loud = new float[LevelCut.WINDOW];
        Arrays.fill(loud, 0.1f);
        float[] quiet = new float[LevelCut.WINDOW];
        Arrays.fill(quiet, 0.001f);
        for (int i = 0; i < 10; i++) segment.add(loud);
        for (int i = 0; i < 16; i++) segment.add(quiet);
        assertFalse(segment.isContinued());
        int cut = segment.pauseCut();
        assertEquals(0.01, segment.peak(cut), 1e-6);
        segment.continueAfter(cut);
        assertTrue(segment.isContinued());
        assertEquals(1e-6, segment.peak(segment.size()), 1e-9);
        segment.begin(new FloatBuffer());
        assertFalse(segment.isContinued());
    }
}
