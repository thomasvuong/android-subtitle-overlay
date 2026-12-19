package com.example.subtitles.model.transcription.speaker;

/** The part of a recorded segment that is really speech, and what of it to analyse. */
public final class SpeechSpan {

    /** First sample to analyse and how many. */
    public final int from;
    public final int length;
    /** All speech of the segment, also what is left out of the analysis. */
    public final int speechSamples;

    private SpeechSpan(int from, int length, int speechSamples) {
        this.from = from;
        this.length = length;
        this.speechSamples = speechSamples;
    }

    /**
     * Drops {@code lead} samples (pre-roll: may hold the previous speaker) and {@code tail}
     * samples (silence), then takes at most {@code max} from the middle of the rest.
     */
    public static SpeechSpan of(int size, int lead, int tail, int max) {
        int speech = Math.max(0, size - lead - tail);
        int length = Math.min(speech, max);
        return new SpeechSpan(lead + (speech - length) / 2, length, speech);
    }
}
