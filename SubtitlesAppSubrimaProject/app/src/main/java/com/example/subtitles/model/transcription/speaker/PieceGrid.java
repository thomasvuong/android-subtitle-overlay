package com.example.subtitles.model.transcription.speaker;

/** Which pieces of a sentence to analyse, while it is spoken and at its end. Unit: samples. */
final class PieceGrid {

    private static final int SAMPLE_RATE = 16000;
    static final int LENGTH = SAMPLE_RATE * 3 / 2;
    static final int STEP = SAMPLE_RATE / 2;
    /** Shorter speech says too little about the voice. */
    static final int MIN_SPEECH = SAMPLE_RATE * 4 / 5;
    /** This much speech at the end may stay without a piece. */
    static final int MAX_UNCOVERED = SAMPLE_RATE / 4;

    private int next = -1;

    /**
     * Start of the next piece whose sound is complete, or -1. The first one begins at
     * {@code lead}, the first loud sound.
     */
    int next(int size, int lead) {
        if (next < 0 && size - lead >= LENGTH) next = lead;
        if (next < 0 || next + LENGTH > size) return -1;
        int start = next;
        next += STEP;
        return start;
    }

    /** True when a piece belongs to the finished sentence with speech from {@code lead} to {@code end}. */
    static boolean keeps(int start, int lead, int end, int cut) {
        if (end - lead < LENGTH || start + LENGTH > cut) return false;
        int inside = Math.min(end, start + LENGTH) - Math.max(lead, start);
        return inside * 2 >= LENGTH;
    }

    /**
     * The piece still missing at the end of the sentence, as {start, length}; null when none is.
     *
     * @param covered end of the last kept piece, {@code lead} when there is none
     */
    static int[] last(int covered, int lead, int end) {
        int speech = end - lead;
        if (speech < MIN_SPEECH) return null;
        if (speech < LENGTH) return new int[]{lead, speech};
        return end - covered > MAX_UNCOVERED ? new int[]{end - LENGTH, LENGTH} : null;
    }
}
