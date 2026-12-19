package com.example.subtitles.model.transcription.speaker;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Who speaks in the running session. With every finished sentence all recent speech is sorted by
 * voice again, so a person found late also gets the sentences said before. People keep their number
 * (1, 2, ...; 0 = unknown) from one sorting to the next.
 */
public final class VoiceSession {

    /** A turn of no speaker analysis. */
    public static final int NO_TURN = 0;

    /** About five minutes of speech; what is older keeps its number. */
    static final int MAX_PIECES = 600;
    /** Cosine from which a group of pieces is a person heard earlier. */
    static final float T_RETURNED = 0.45f;
    /** Cosine from which a voice is that of a remembered person. */
    static final float T_KNOWN = 0.45f;
    /** Less speech than this is too little to recognise a remembered person. */
    static final float MIN_KNOWN_SEC = 3f;
    /** Overlapping pieces count only with what they add. */
    private static final float MAX_PIECE_SEC = 0.5f;

    /** A short stretch of speech and its voice. */
    public static final class Piece {
        final float[] voice;
        final float sec;
        final float centreSec;

        /** @param voice embedding already passed through {@link VoiceMean#centre} */
        public Piece(float[] voice, float startSec, float lengthSec) {
            this.voice = VoiceMean.normalise(voice);
            if (this.voice == null) throw new IllegalArgumentException("Unusable voice");
            this.sec = Math.min(MAX_PIECE_SEC, lengthSec);
            this.centreSec = startSec + lengthSec / 2;
        }
    }

    /** Consecutive pieces of one sentence said by one person. */
    public static final class Turn {
        public final int id;
        public final int speaker;
        public final float seconds;
        /** Where it begins in the audio of the sentence. */
        public final float startSec;
        /** Its pieces: from (inclusive) to (exclusive). */
        public final int from;
        public final int to;

        Turn(int id, int speaker, float seconds, float startSec, int from, int to) {
            this.id = id;
            this.speaker = speaker;
            this.seconds = seconds;
            this.startSec = startSec;
            this.from = from;
            this.to = to;
        }
    }

    public static final class Result {
        /** The turns of the new sentence, at least one. */
        public final List<Turn> turns;
        /** Earlier turns that turned out to be someone else's: turn id to speaker. */
        public final Map<Integer, Integer> relabels;

        Result(List<Turn> turns, Map<Integer, Integer> relabels) {
            this.turns = Collections.unmodifiableList(turns);
            this.relabels = Collections.unmodifiableMap(relabels);
        }
    }

    private static final class TurnState {
        final int id;
        int speaker;
        /** The user said whose turn it is. */
        boolean pinned;
        /** Too short to have a voice: belongs to whoever this turn belongs to. */
        TurnState follows;
        final VoiceSum voice = new VoiceSum();
        /** Pieces no longer sorted, by their final speaker. */
        final Map<Integer, VoiceSum> old = new TreeMap<>();

        TurnState(int id, int speaker) {
            this.id = id;
            this.speaker = speaker;
        }
    }

    private static final class Heard {
        final Piece piece;
        final int sentence;
        TurnState turn;
        int speaker;
        /** Held by a number when the user named it. */
        boolean named;

        Heard(Piece piece, int sentence) {
            this.piece = piece;
            this.sentence = sentence;
        }

        boolean isPinned() {
            return named || (turn != null && turn.pinned);
        }
    }

    private final List<Heard> recent = new ArrayList<>();
    private final Map<Integer, TurnState> turns = new LinkedHashMap<>();
    /** Names given by the user. */
    private final Map<Integer, String> given = new TreeMap<>();
    /** Names of known people with a similar voice; found anew with every sentence. */
    private final Map<Integer, String> guessed = new TreeMap<>();
    /** Numbers the user said are not who they were taken for. */
    private final Set<Integer> rejected = new HashSet<>();
    /** Numbers the user gave to a person. */
    private final Set<Integer> reserved = new TreeSet<>();
    /** Numbers the user told apart by giving a turn of one to the other. */
    private final Map<Integer, Set<Integer>> apart = new TreeMap<>();
    private final List<KnownVoice> known;
    private TurnState lastTurn;
    private int sentences;
    private int lastTurnId;

    public VoiceSession() {
        this(Collections.emptyList());
    }

    /** @param known people to recognise */
    public VoiceSession(List<KnownVoice> known) {
        this.known = new ArrayList<>(known);
    }

    // --- sentences ---

    /** Call once per finished sentence, with its pieces in order (empty when too short). */
    public synchronized Result add(List<Piece> pieces) {
        Map<Integer, Integer> before = speakersOfTurns();
        List<Turn> added;
        if (pieces.isEmpty()) {
            added = Collections.singletonList(addSilentTurn());
        } else {
            List<Heard> heard = remember(pieces);
            renumber();
            added = addTurns(heard);
            refreshTurns();
            recognise();
        }
        Map<Integer, Integer> changed = new TreeMap<>();
        for (Map.Entry<Integer, Integer> e : before.entrySet()) {
            int now = turns.get(e.getKey()).speaker;
            if (now != e.getValue()) changed.put(e.getKey(), now);
        }
        return new Result(added, changed);
    }

    private Map<Integer, Integer> speakersOfTurns() {
        Map<Integer, Integer> out = new TreeMap<>();
        for (TurnState t : turns.values()) out.put(t.id, t.speaker);
        return out;
    }

    private Turn addSilentTurn() {
        TurnState previous = lastTurn;
        TurnState t = newTurn(last());
        if (previous != null) t.follows = previous.follows != null ? previous.follows : previous;
        return new Turn(t.id, t.speaker, 0f, 0f, 0, 0);
    }

    private TurnState newTurn(int speaker) {
        TurnState t = new TurnState(++lastTurnId, speaker);
        turns.put(t.id, t);
        lastTurn = t;
        return t;
    }

    private List<Heard> remember(List<Piece> pieces) {
        sentences++;
        List<Heard> out = new ArrayList<>();
        for (Piece p : pieces) out.add(new Heard(p, sentences));
        recent.addAll(out);
        while (recent.size() > MAX_PIECES) {
            Heard gone = recent.remove(0);
            if (gone.turn != null) sumFor(gone.turn.old, gone.speaker).add(gone.piece.voice, gone.piece.sec);
        }
        return out;
    }

    private List<Turn> addTurns(List<Heard> heard) {
        List<Turn> out = new ArrayList<>();
        int from = 0;
        for (int i = 1; i <= heard.size(); i++) {
            if (i < heard.size() && heard.get(i).speaker == heard.get(from).speaker) continue;
            TurnState t = newTurn(heard.get(from).speaker);
            for (Heard h : heard.subList(from, i)) {
                h.turn = t;
                t.voice.add(h.piece.voice, h.piece.sec);
            }
            float start = from == 0 ? 0f : (heard.get(from - 1).piece.centreSec
                    + heard.get(from).piece.centreSec) / 2;
            out.add(new Turn(t.id, t.speaker, t.voice.seconds(), start, from, i));
            from = i;
        }
        return out;
    }

    /** A turn belongs to whoever has most of its seconds. */
    private void refreshTurns() {
        Map<TurnState, Map<Integer, Float>> seconds = new LinkedHashMap<>();
        for (TurnState t : turns.values()) {
            Map<Integer, Float> bySpeaker = new TreeMap<>();
            for (Map.Entry<Integer, VoiceSum> e : t.old.entrySet()) {
                bySpeaker.put(e.getKey(), e.getValue().seconds());
            }
            seconds.put(t, bySpeaker);
        }
        for (Heard h : recent) seconds.get(h.turn).merge(h.speaker, h.piece.sec, Float::sum);
        for (TurnState t : turns.values()) {
            if (t.pinned) continue;
            float most = seconds.get(t).getOrDefault(t.speaker, 0f);
            for (Map.Entry<Integer, Float> e : seconds.get(t).entrySet()) {
                if (e.getValue() > most) {
                    most = e.getValue();
                    t.speaker = e.getKey();
                }
            }
            if (t.follows != null) t.speaker = t.follows.speaker; // always an earlier turn
        }
    }

    /** These turns of the last sentence are one after all: the text could not be split there. */
    public synchronized void join(List<Integer> ids, int speaker) {
        TurnState first = turns.get(ids.get(0));
        first.speaker = speaker;
        for (int id : ids.subList(1, ids.size())) {
            TurnState gone = turns.remove(id);
            first.voice.add(gone.voice);
            for (Heard h : recent) if (h.turn == gone) h.turn = first;
            if (lastTurn == gone) lastTurn = first;
        }
    }

    // --- numbers ---

    /** Sorts the recent pieces by voice and gives every group its number. */
    private void renumber() {
        int n = recent.size();
        List<float[]> voices = new ArrayList<>(n);
        float[] sec = new float[n];
        int[] sentence = new int[n];
        for (int i = 0; i < n; i++) {
            voices.add(recent.get(i).piece.voice);
            sec[i] = recent.get(i).piece.sec;
            sentence[i] = recent.get(i).sentence;
        }
        int[] labels = VoiceClusters.label(voices, sec, sentence);
        List<List<Heard>> groups = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (labels[i] == groups.size()) groups.add(new ArrayList<>());
            groups.get(labels[i]).add(recent.get(i));
        }
        Map<Integer, VoiceSum> people = voicesByNumber();
        int[] numbers = numbersFor(groups, people);
        Set<Integer> leaving = leaving(numbers);
        for (int g = 0; g < numbers.length; g++) apply(groups.get(g), numbers[g], people, leaving);
    }

    /**
     * People whose last pieces are about to leave the recent ones. Those few no longer make a
     * person, but that says nothing against the number they got when there were more.
     */
    private Set<Integer> leaving(int[] numbers) {
        Set<Integer> out = new HashSet<>();
        for (TurnState t : turns.values()) out.addAll(t.old.keySet());
        for (int n : numbers) out.remove(n);
        return out;
    }

    private int[] numbersFor(List<List<Heard>> groups, Map<Integer, VoiceSum> people) {
        int[] out = new int[groups.size()];
        Set<Integer> taken = new HashSet<>();
        for (int[] share : shares(groups)) { // {pieces, number, group}
            if (out[share[2]] != 0 || taken.contains(share[1])) continue;
            out[share[2]] = share[1];
            taken.add(share[1]);
        }
        for (int g = 0; g < out.length; g++) {
            if (out[g] != 0) continue;
            float[] voice = sumOf(groups.get(g)).unit();
            int number = nearest(voice, people, taken, T_RETURNED);
            if (number == 0) number = freeNumber(people.keySet(), taken);
            // More people than numbers: the most similar one, even if it is taken
            if (number == 0) number = nearest(voice, people, Collections.emptySet(), -2f);
            out[g] = Math.max(1, number);
            taken.add(out[g]);
        }
        return out;
    }

    /** How many pieces each group has of each number, biggest first, then lowest number. */
    private static List<int[]> shares(List<List<Heard>> groups) {
        List<int[]> out = new ArrayList<>();
        for (int g = 0; g < groups.size(); g++) {
            Map<Integer, Integer> count = new TreeMap<>();
            for (Heard h : groups.get(g)) if (h.speaker > 0) count.merge(h.speaker, 1, Integer::sum);
            for (Map.Entry<Integer, Integer> e : count.entrySet()) {
                out.add(new int[]{e.getValue(), e.getKey(), g});
            }
        }
        out.sort((a, b) -> a[0] != b[0] ? b[0] - a[0] : a[1] != b[1] ? a[1] - b[1] : a[2] - b[2]);
        return out;
    }

    private static int nearest(float[] voice, Map<Integer, VoiceSum> people, Set<Integer> except,
                               float atLeast) {
        int best = 0;
        float score = atLeast;
        for (Map.Entry<Integer, VoiceSum> e : people.entrySet()) {
            float[] other = e.getValue().unit();
            if (voice == null || other == null || except.contains(e.getKey())) continue;
            float s = VoiceClusters.dot(voice, other);
            if (s > score || (best == 0 && s == score)) {
                score = s;
                best = e.getKey();
            }
        }
        return best;
    }

    /** The lowest number that means nobody now; 0 when all are in use. */
    private int freeNumber(Set<Integer> heard, Set<Integer> taken) {
        for (int n = 1; n <= VoiceClusters.MAX_PEOPLE; n++) {
            if (heard.contains(n) || taken.contains(n) || given.containsKey(n)
                    || reserved.contains(n)) continue;
            rejected.remove(n); // that was about somebody else
            return n;
        }
        return 0;
    }

    private void apply(List<Heard> group, int number, Map<Integer, VoiceSum> people,
                       Set<Integer> leaving) {
        List<Heard> open = new ArrayList<>();
        for (Heard h : group) if (!h.isPinned() && !leaving.contains(h.speaker)) open.add(h);
        List<Integer> rivals = rivals(group, number, people);
        if (rivals.size() < 2) {
            for (Heard h : open) h.speaker = number;
            return;
        }
        float[][] centres = new float[rivals.size()][];
        for (int r = 0; r < centres.length; r++) centres[r] = people.get(rivals.get(r)).unit();
        List<float[]> voices = new ArrayList<>();
        int[] sentence = new int[open.size()];
        for (int i = 0; i < sentence.length; i++) {
            voices.add(open.get(i).piece.voice);
            sentence[i] = open.get(i).sentence;
        }
        int[] path = VoiceClusters.path(VoiceClusters.scores(voices, centres), sentence);
        for (int i = 0; i < path.length; i++) open.get(i).speaker = rivals.get(path[i]);
    }

    /**
     * The people the user told apart although the sorting takes them for one. The group's own
     * number is one of them, or a correction by hand would be undone with the next sentence.
     */
    private List<Integer> rivals(List<Heard> group, int number, Map<Integer, VoiceSum> people) {
        Set<Integer> candidates = new TreeSet<>();
        for (Heard h : group) if (h.isPinned()) candidates.add(h.speaker);
        if (candidates.isEmpty()) return Collections.emptyList();
        candidates.add(number);
        for (Heard h : group) {
            Set<Integer> others = apart.getOrDefault(h.speaker, Collections.emptySet());
            if (!Collections.disjoint(others, candidates)) candidates.add(h.speaker);
        }
        List<Integer> out = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (int n : candidates) {
            VoiceSum voice = people.get(n);
            if (voice == null || voice.unit() == null) continue;
            if (names.add(given.getOrDefault(n, "#" + n))) out.add(n);
        }
        return out;
    }

    private Map<Integer, VoiceSum> voicesByNumber() {
        Map<Integer, VoiceSum> out = new TreeMap<>();
        for (TurnState t : turns.values()) {
            for (Map.Entry<Integer, VoiceSum> e : t.old.entrySet()) {
                sumFor(out, e.getKey()).add(e.getValue());
            }
        }
        for (Heard h : recent) {
            if (h.speaker > 0) sumFor(out, h.speaker).add(h.piece.voice, h.piece.sec);
        }
        return out;
    }

    private static VoiceSum sumFor(Map<Integer, VoiceSum> sums, int number) {
        return sums.computeIfAbsent(number, k -> new VoiceSum());
    }

    private static VoiceSum sumOf(List<Heard> group) {
        VoiceSum out = new VoiceSum();
        for (Heard h : group) out.add(h.piece.voice, h.piece.sec);
        return out;
    }

    // --- remembered people and the user's corrections ---

    private static final class Match {
        final int number;
        final String name;
        final float score;

        Match(int number, String name, float score) {
            this.number = number;
            this.name = name;
            this.score = score;
        }
    }

    /**
     * Compares all voices with the known people anew: what a voice was taken for after its first
     * words may be wrong. The best match is settled first, so that of two numbers the user told
     * apart the more similar one gets the name.
     */
    private void recognise() {
        guessed.clear();
        for (Match m : matches()) {
            if (!guessed.containsKey(m.number) && !namesApartFrom(m.number).contains(m.name)) {
                guessed.put(m.number, m.name);
            }
        }
    }

    /** Best first. */
    private List<Match> matches() {
        List<Match> out = new ArrayList<>();
        for (Map.Entry<Integer, VoiceSum> e : voicesByNumber().entrySet()) {
            int n = e.getKey();
            float[] voice = e.getValue().unit();
            if (given.containsKey(n) || rejected.contains(n) || voice == null
                    || e.getValue().seconds() < MIN_KNOWN_SEC) continue;
            for (KnownVoice k : known) {
                if (k.voice.length != voice.length) continue;
                float score = VoiceClusters.dot(k.voice, voice);
                if (score >= T_KNOWN) out.add(new Match(n, k.name, score));
            }
        }
        out.sort((a, b) -> a.score != b.score ? Float.compare(b.score, a.score)
                : a.number != b.number ? a.number - b.number : a.name.compareTo(b.name));
        return out;
    }

    /** People this number is not, as the user gave a line of one to the other. */
    private Set<String> namesApartFrom(int number) {
        Set<String> out = new HashSet<>();
        for (int other : apart.getOrDefault(number, Collections.emptySet())) {
            String name = given.getOrDefault(other, guessed.get(other));
            if (name != null) out.add(name);
        }
        return out;
    }

    /** Names by number: those the user gave and those of known people recognised by voice. */
    public synchronized Map<Integer, String> recognised() {
        Map<Integer, String> out = new TreeMap<>(guessed);
        out.putAll(given);
        return out;
    }

    /** The user named these numbers; a blank name means they are not who they were taken for. */
    public synchronized void setName(Collection<Integer> numbers, String name) {
        Set<Integer> speakers = new TreeSet<>(numbers);
        speakers.retainAll(numbers());
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) forgetPeopleOf(speakers);
        else learn(speakers, clean);
    }

    private void forgetPeopleOf(Set<Integer> speakers) {
        Map<Integer, String> others = recognised();
        Set<String> wrong = new HashSet<>();
        for (int n : speakers) if (others.containsKey(n)) wrong.add(others.remove(n));
        wrong.removeAll(others.values()); // somebody else still is that person
        known.removeIf(k -> wrong.contains(k.name));
        given.keySet().removeAll(speakers);
        guessed.keySet().removeAll(speakers);
        for (Heard h : recent) if (speakers.contains(h.speaker)) h.named = false;
        rejected.addAll(speakers);
    }

    private void learn(Set<Integer> speakers, String name) {
        for (int n : speakers) given.put(n, name);
        guessed.keySet().removeAll(speakers);
        rejected.removeAll(speakers);
        for (Heard h : recent) if (speakers.contains(h.speaker)) h.named = true;
        float[] voice = VoiceMean.normalise(voiceOf(speakers));
        if (voice == null) return;
        KnownVoice old = null;
        for (KnownVoice k : known) if (k.name.equals(name)) old = k;
        if (old != null && old.voice.length == voice.length) {
            VoiceSum both = VoiceSum.of(old.voice, 1f);
            both.add(voice, 1f);
            if (both.unit() != null) voice = both.unit();
        }
        known.remove(old);
        known.add(new KnownVoice(name, voice));
    }

    /**
     * The user said whose turns these are.
     *
     * @param pinned never change them again; false for turns moved along by their sound
     */
    public synchronized void assign(Collection<Integer> turnIds, int speaker, boolean pinned) {
        reserved.add(speaker);
        for (int id : turnIds) {
            TurnState t = turns.get(id);
            if (t == null || (t.pinned && !pinned)) continue;
            // Short turns after it stay with whom the user sees them
            for (TurnState other : turns.values()) if (other.follows == t) other.follows = null;
            t.follows = null;
            if (pinned && t.speaker > 0 && t.speaker != speaker) tellApart(t.speaker, speaker);
            t.speaker = speaker;
            t.pinned |= pinned;
            VoiceSum old = new VoiceSum();
            for (VoiceSum v : t.old.values()) old.add(v);
            t.old.clear();
            if (old.seconds() > 0) t.old.put(speaker, old);
            for (Heard h : recent) if (h.turn == t) h.speaker = speaker;
        }
    }

    private void tellApart(int a, int b) {
        apart.computeIfAbsent(a, k -> new TreeSet<>()).add(b);
        apart.computeIfAbsent(b, k -> new TreeSet<>()).add(a);
    }

    // --- queries ---

    /** Joint voice of several numbers (the same person), or null when none of them was heard. */
    public synchronized float[] voiceOf(Collection<Integer> numbers) {
        return speechOf(numbers).sum();
    }

    /** The same with its seconds; empty when none of them was heard. */
    synchronized VoiceSum speechOf(Collection<Integer> numbers) {
        VoiceSum out = new VoiceSum();
        Map<Integer, VoiceSum> all = voicesByNumber();
        for (int n : new TreeSet<>(numbers)) out.add(all.get(n));
        return out;
    }

    /** Copy of the voice of one turn; null when it has none. */
    synchronized VoiceSum voiceOfTurn(int id) {
        TurnState t = turns.get(id);
        return t == null || t.voice.sum() == null ? null
                : VoiceSum.of(t.voice.sum(), t.voice.seconds());
    }

    /** All numbers that mean somebody. */
    public synchronized Set<Integer> numbers() {
        Set<Integer> out = new TreeSet<>(voicesByNumber().keySet());
        out.addAll(given.keySet());
        out.addAll(reserved);
        return out;
    }

    public synchronized int last() {
        return lastTurn == null ? 0 : lastTurn.speaker;
    }
}
