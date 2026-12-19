package com.example.subtitles.model.transcription.speaker;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Gives each sentence a speaker number (1, 2, ...; 0 = unknown) by comparing its voice embedding
 * with the running average voice of every speaker heard so far.
 */
public final class SpeakerTracker {

    /** Shorter speech says too little about the voice: keep the last speaker. */
    static final float MIN_ASSIGN_SEC = 0.8f;
    /** A new speaker is only created from speech at least this long. */
    static final float MIN_NEW_SEC = 1.5f;
    // Measured on Vietnamese voices after VoiceMean.centre, and only valid for such embeddings.
    // They lean towards splitting: one person split in two is joined again by giving both the same
    // name, but two people merged into one cannot be separated.
    /** Cosine from which a sentence surely belongs to a known speaker (and refines that voice). */
    static final float T_SAME = 0.25f;
    /** Cosine below which a sentence surely belongs to nobody known. */
    static final float T_NEW = 0.13f;
    /** Cosine from which a voice is that of a remembered person. */
    static final float T_KNOWN = 0.35f;
    static final int MAX_SPEAKERS = 8;
    /** One long sentence must not outweigh everything heard before. */
    static final float MAX_WEIGHT_SEC = 6f;

    /** Weighted sum of embeddings per speaker; normalised only when compared. */
    private final List<float[]> sums = new ArrayList<>();
    /** Name of the person behind each speaker, parallel to {@link #sums}; null when unknown. */
    private final List<String> links = new ArrayList<>();
    /** Speakers the user said are not who they were taken for. */
    private final Set<Integer> rejected = new HashSet<>();
    private final List<KnownVoice> known;
    private int last;
    private float lastScore = Float.NaN;

    public SpeakerTracker() {
        this(new ArrayList<>());
    }

    /** @param known people to recognise from their first sentence on */
    public SpeakerTracker(List<KnownVoice> known) {
        this.known = new ArrayList<>(known);
    }

    /**
     * @param emb embedding already passed through {@link VoiceMean#centre}
     * @return the speaker of the sentence; invalid or too short input gives the last speaker
     */
    public synchronized int assign(float[] emb, float durationSec) {
        lastScore = Float.NaN;
        if (!(durationSec >= MIN_ASSIGN_SEC)) return last; // also catches NaN
        float[] e = VoiceMean.normalise(emb);
        if (e == null || (!sums.isEmpty() && sums.get(0).length != e.length)) return last;
        int best = -1;
        float score = -2f;
        for (int i = 0; i < sums.size(); i++) {
            float s = scoreOf(i, e);
            if (s > score) {
                score = s;
                best = i;
            }
        }
        if (best >= 0) lastScore = score;

        boolean mayCreate = durationSec >= MIN_NEW_SEC && sums.size() < MAX_SPEAKERS;
        KnownVoice person = nearestKnown(e);
        if (mayCreate && person != null && !links.contains(person.name)) {
            float s = dot(person.voice, e);
            if (s >= T_KNOWN && s > score) {
                lastScore = s;
                return create(e, durationSec, person.name);
            }
        }
        if (best < 0) return mayCreate ? create(e, durationSec, null) : 0;

        // A named person split in two gets the same name again, but a stranger taken for a named
        // person is simply wrong: be quicker to open a new speaker there.
        float newBelow = links.get(best) != null ? T_SAME : T_NEW;
        if (score >= T_SAME) {
            sums.set(best, plusWeighted(sums.get(best), e, weight(durationSec)));
        } else if (score < newBelow && mayCreate) {
            return create(e, durationSec, null);
        }
        last = best + 1;
        recognise(best);
        return last;
    }

    private float scoreOf(int speaker, float[] e) {
        float[] centroid = VoiceMean.normalise(sums.get(speaker));
        float s = centroid == null ? -1f : dot(centroid, e);
        KnownVoice person = knownByName(links.get(speaker));
        return person == null || person.voice.length != e.length ? s
                : Math.max(s, dot(person.voice, e));
    }

    /** One sentence may be too unclear to tell who it is; the average of several often is not. */
    private void recognise(int speaker) {
        if (links.get(speaker) != null || rejected.contains(speaker + 1)) return;
        float[] centroid = VoiceMean.normalise(sums.get(speaker));
        KnownVoice person = centroid == null ? null : nearestKnown(centroid);
        if (person != null && dot(person.voice, centroid) >= T_KNOWN) {
            links.set(speaker, person.name);
        }
    }

    private KnownVoice nearestKnown(float[] e) {
        KnownVoice best = null;
        float score = -2f;
        for (KnownVoice k : known) {
            if (k.voice.length != e.length) continue;
            float s = dot(k.voice, e);
            if (s > score) {
                score = s;
                best = k;
            }
        }
        return best;
    }

    private KnownVoice knownByName(String name) {
        for (KnownVoice k : known) {
            if (k.name.equals(name)) return k;
        }
        return null;
    }

    /** Speakers whose voice is that of a known person. */
    public synchronized Map<Integer, String> recognised() {
        Map<Integer, String> out = new TreeMap<>();
        for (int i = 0; i < links.size(); i++) {
            if (links.get(i) != null) out.put(i + 1, links.get(i));
        }
        return out;
    }

    /** Everything heard of each speaker so far (not unit length). */
    public synchronized Map<Integer, float[]> voices() {
        Map<Integer, float[]> out = new TreeMap<>();
        for (int i = 0; i < sums.size(); i++) out.put(i + 1, sums.get(i).clone());
        return out;
    }

    /** Joint voice of several speakers (the same person), or null when none of them exists. */
    public synchronized float[] voiceOf(Collection<Integer> numbers) {
        float[] out = null;
        for (int n : existing(numbers)) {
            float[] sum = sums.get(n - 1);
            out = out == null ? sum.clone() : plusWeighted(out, sum, 1f);
        }
        return out;
    }

    /** The user named these speakers; a blank name means they are not who they were taken for. */
    public synchronized void setName(Collection<Integer> numbers, String name) {
        Set<Integer> speakers = existing(numbers);
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) forgetPeopleOf(speakers);
        else learn(speakers, clean);
    }

    private void forgetPeopleOf(Set<Integer> speakers) {
        Set<String> wrong = new HashSet<>();
        for (int n : speakers) {
            if (links.get(n - 1) != null) wrong.add(links.get(n - 1));
        }
        known.removeIf(k -> wrong.contains(k.name));
        links.replaceAll(link -> wrong.contains(link) ? null : link);
        rejected.addAll(speakers);
    }

    private void learn(Set<Integer> speakers, String name) {
        for (int n : speakers) links.set(n - 1, name);
        rejected.removeAll(speakers);
        float[] voice = VoiceMean.normalise(voiceOf(speakers));
        if (voice == null) return;
        KnownVoice old = knownByName(name);
        if (old != null && old.voice.length == voice.length) {
            float[] joint = VoiceMean.normalise(plusWeighted(old.voice, voice, 1f));
            if (joint != null) voice = joint;
        }
        known.remove(old);
        known.add(new KnownVoice(name, voice));
    }

    private Set<Integer> existing(Collection<Integer> numbers) {
        Set<Integer> out = new TreeSet<>(numbers);
        out.removeIf(n -> n < 1 || n > sums.size());
        return out;
    }

    public synchronized int last() {
        return last;
    }

    /** Best cosine of the latest {@link #assign}, NaN when nothing was compared (for the log). */
    public synchronized float lastScore() {
        return lastScore;
    }

    public synchronized void reset() {
        sums.clear();
        links.clear();
        rejected.clear();
        last = 0;
        lastScore = Float.NaN;
    }

    private int create(float[] e, float durationSec, String name) {
        sums.add(plusWeighted(new float[e.length], e, weight(durationSec)));
        links.add(name);
        last = sums.size();
        return last;
    }

    private static float weight(float durationSec) {
        return Math.min(durationSec, MAX_WEIGHT_SEC);
    }

    private static float[] plusWeighted(float[] sum, float[] e, float w) {
        float[] out = new float[sum.length];
        for (int i = 0; i < out.length; i++) out[i] = sum[i] + e[i] * w;
        return out;
    }

    private static float dot(float[] a, float[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++) s += (double) a[i] * b[i];
        return (float) s;
    }
}
