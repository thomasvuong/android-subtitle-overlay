package com.example.subtitles.model.transcription.speaker;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PieceGridTest {

    private static final int SEC = 16000;

    @Test
    public void piecesComeEveryHalfSecondFromTheFirstLoudSound() {
        PieceGrid g = new PieceGrid();
        assertEquals(-1, g.next(9600 + 24000 - 1, 9600));
        assertEquals(9600, g.next(9600 + 24000, 9600));
        assertEquals(-1, g.next(9600 + 24000, 9600));
        assertEquals(17600, g.next(9600 + 24000 + 16000, 12000)); // the start does not move
        assertEquals(25600, g.next(9600 + 24000 + 16000, 12000));
        assertEquals(-1, g.next(9600 + 24000 + 16000, 12000));
    }

    @Test
    public void pieceMostlyOutsideTheSpeechIsDropped() {
        int lead = SEC, end = 4 * SEC, cut = 6 * SEC;
        assertTrue(PieceGrid.keeps(SEC, lead, end, cut));
        assertTrue(PieceGrid.keeps(end - 12000, lead, end, cut)); // exactly half inside
        assertFalse(PieceGrid.keeps(end - 11999, lead, end, cut));
        assertFalse(PieceGrid.keeps(lead - 12001, lead, end, cut));
        assertFalse(PieceGrid.keeps(SEC * 3, lead, end, SEC * 4)); // past the cut
    }

    @Test
    public void shortSpeechGetsOneShortPieceOrNone() {
        assertNull(PieceGrid.last(0, 0, 12799));
        assertArrayEquals(new int[]{100, 12800}, PieceGrid.last(100, 100, 12900));
        assertFalse(PieceGrid.keeps(0, 0, 23999, SEC * 2)); // replaced by the short piece
        assertArrayEquals(new int[]{0, 23999}, PieceGrid.last(0, 0, 23999));
    }

    @Test
    public void uncoveredEndGetsALastPiece() {
        int end = 5 * SEC;
        assertNull(PieceGrid.last(end - 4000, 0, end));
        assertArrayEquals(new int[]{end - 24000, 24000}, PieceGrid.last(end - 4001, 0, end));
        assertArrayEquals(new int[]{end - 24000, 24000}, PieceGrid.last(0, 0, end)); // none was ready
    }
}
