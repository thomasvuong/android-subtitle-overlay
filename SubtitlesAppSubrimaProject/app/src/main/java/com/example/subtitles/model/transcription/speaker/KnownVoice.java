package com.example.subtitles.model.transcription.speaker;

/** A person whose voice is remembered from an earlier conversation. */
public final class KnownVoice {

    public final String name;
    /** Unit length; never changed after construction. */
    final float[] voice;

    /** @throws IllegalArgumentException for a blank name or an unusable voice */
    public KnownVoice(String name, float[] voice) {
        float[] unit = VoiceMean.normalise(voice);
        if (name == null || name.trim().isEmpty() || unit == null) {
            throw new IllegalArgumentException("A known voice needs a name and a usable voice");
        }
        this.name = name.trim();
        this.voice = unit;
    }
}
