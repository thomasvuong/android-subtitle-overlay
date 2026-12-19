package com.example.subtitles.model.transcription.core;

/**
 * Spots words the recogniser invents from near-silence. After a cut in a pause the rest may hold
 * only room noise, which decodes to a single "vâng" or "đây". Two words or more are always
 * kept, so a soft speaker's sentences stay.
 */
final class GhostFilter {

    /** Measured ghosts were mostly 21 dB or more below the sentence before them. */
    private static final double DROP = Math.pow(10, -15 / 10.0);

    /// Peak power of the last sentence really sent out; 0 when there is none
    private double reference;

    void reset() {
        reference = 0;
    }

    /** Call for every sentence sent out, never for a ghost. */
    void onSent(double peak) {
        reference = peak;
    }

    /** @param continued the segment goes on after a cut, so it may hold nothing but the pause */
    boolean isGhost(String text, boolean continued, double peak) {
        String trimmed = text.trim();
        return continued && !trimmed.isEmpty() && trimmed.split("\\s+").length == 1
                && peak < reference * DROP;
    }
}
