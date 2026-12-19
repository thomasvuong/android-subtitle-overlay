package com.example.subtitles.model.transcription.speaker;

import static com.example.subtitles.model.transcription.speaker.Voices.at;
import static com.example.subtitles.model.transcription.speaker.Voices.axis;
import static com.example.subtitles.model.transcription.speaker.Voices.list;
import static com.example.subtitles.model.transcription.speaker.Voices.pieces;
import static com.example.subtitles.model.transcription.speaker.Voices.speakers;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class VoiceSessionTest {

    private static final float[] A = axis(0);
    private static final float[] B = axis(1);
    private static final float[] C = axis(2);
    private static final List<VoiceSession.Piece> SILENT = Collections.emptyList();

    private final VoiceSession session = new VoiceSession();

    private VoiceSession.Result say(float[] voice, int pieces) {
        return session.add(pieces(voice, pieces));
    }

    @Test
    public void secondPersonFoundLateCorrectsTheEarlierTurn() {
        assertEquals(list(1), speakers(say(A, 10)));
        VoiceSession.Result early = say(B, 5); // 2.5 s: nobody new yet
        assertEquals(list(1), speakers(early));
        assertTrue(early.relabels.isEmpty());
        VoiceSession.Result found = say(B, 5); // 5 s
        assertEquals(list(2), speakers(found));
        assertEquals("{2=2}", found.relabels.toString());
    }

    @Test
    public void numbersStayWithThePeople() {
        say(A, 10);
        say(B, 10);
        say(C, 10);
        for (float[][] next : new float[][][]{{B, {2}}, {A, {1}}, {C, {3}}, {A, {1}}}) {
            VoiceSession.Result r = say(next[0], 3);
            assertEquals(list((int) next[1][0]), speakers(r));
            assertTrue(r.relabels.isEmpty());
        }
    }

    @Test
    public void oneSentenceOfTwoPeopleGivesTwoTurns() {
        say(A, 10);
        say(B, 10);
        List<float[]> voices = new ArrayList<>(Collections.nCopies(4, A));
        voices.addAll(Collections.nCopies(3, B));
        VoiceSession.Result r = session.add(pieces(voices));
        assertEquals(list(1, 2), speakers(r));
        VoiceSession.Turn first = r.turns.get(0), second = r.turns.get(1);
        assertEquals("0-4 4-7", first.from + "-" + first.to + " " + second.from + "-" + second.to);
        assertEquals(2f, first.seconds, 1e-5f);
        // centres of the pieces that start at 1.5 and 2.0 are 2.25 and 2.75
        assertEquals(2.5f, second.startSec, 1e-5f);
    }

    @Test
    public void speechTooShortToAnalyseKeepsTheLastSpeaker() {
        assertEquals(list(0), speakers(session.add(SILENT)));
        assertEquals(0, session.last());
        say(A, 10);
        say(B, 10);
        assertEquals(list(2), speakers(session.add(SILENT)));
        assertEquals(2, session.last());
    }

    @Test
    public void shortTurnFollowsTheOneItWasTakenFrom() {
        say(A, 10);
        say(B, 5);
        session.add(SILENT);
        assertEquals("{2=2, 3=2}", say(B, 5).relabels.toString());
    }

    @Test
    public void peopleTheUserToldApartAreNeverMerged() {
        float[] an = at(0), binh = at(60); // cos 0.5: one person for the sorting
        session.add(pieces(an, 10));
        assertEquals(list(1), speakers(session.add(pieces(binh, 10))));
        session.assign(list(2), 2, true);
        session.setName(list(1), "An");
        session.setName(list(2), "Bình");
        for (int i = 0; i < 5; i++) {
            VoiceSession.Result b = session.add(pieces(binh, 12));
            VoiceSession.Result a = session.add(pieces(an, 3));
            assertEquals(list(2), speakers(b));
            assertEquals(list(1), speakers(a));
            assertTrue(a.relabels.isEmpty() && b.relabels.isEmpty());
        }
    }

    @Test
    public void namedPiecesKeepTheirNumberWhenTheSortingChangesItsMind() {
        say(A, 10);
        say(B, 10);
        session.setName(list(1), "An");
        session.setName(list(2), "Bình");
        // a voice between both joins them to one group
        float[] between = VoiceMean.normalise(new float[]{1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
        for (int i = 0; i < 4; i++) assertTrue(say(between, 10).relabels.isEmpty());
        assertEquals(list(1), speakers(say(A, 4)));
        assertEquals(list(2), speakers(say(B, 4)));
    }

    @Test
    public void correctionByHandHoldsWithoutNamesAndMovedTurnsStayToo() {
        session.add(pieces(at(0), 10));
        session.add(pieces(at(60), 10));
        session.add(pieces(at(60), 4));
        session.assign(list(2), 2, true);
        session.assign(list(3), 2, false);
        VoiceSession.Result r = session.add(pieces(at(60), 4));
        assertEquals(list(2), speakers(r));
        assertTrue(r.relabels.isEmpty());
        session.assign(list(2), 5, false); // moved along by sound: not over the user's word
        assertTrue(session.add(pieces(at(0), 4)).relabels.isEmpty());
        assertNull(session.voiceOf(list(5)));
    }

    @Test
    public void numberGivenByTheUserIsNotUsedForSomebodyElse() {
        say(A, 10);
        session.add(SILENT);
        session.assign(list(2), 2, true); // no voice, yet somebody
        assertEquals(list(3), speakers(say(B, 10)));
        assertEquals("[1, 2, 3]", session.numbers().toString());
    }

    @Test
    public void correctingOneTurnLeavesTheShortOneAfterIt() {
        say(A, 10);
        session.add(SILENT);
        session.assign(list(1), 2, true);
        VoiceSession.Result next = say(A, 4);
        assertEquals(list(2), speakers(next));
        assertTrue(next.relabels.isEmpty());
    }

    @Test
    public void joinedTurnsBecomeTheFirstOne() {
        say(A, 10);
        say(B, 10);
        List<float[]> voices = new ArrayList<>(Collections.nCopies(2, A));
        voices.addAll(Collections.nCopies(3, B));
        VoiceSession.Result r = session.add(pieces(voices));
        session.join(list(r.turns.get(0).id, r.turns.get(1).id), 2);
        assertEquals(2, session.last());
        assertEquals(2.5f, session.voiceOfTurn(r.turns.get(0).id).seconds(), 1e-5f);
        assertNull(session.voiceOfTurn(r.turns.get(1).id));
        VoiceSession.Result next = say(A, 3);
        assertTrue(next.relabels.isEmpty()); // B has 1.5 of its 2.5 s
        assertTrue(next.turns.get(0).id > r.turns.get(1).id);
    }

    @Test
    public void personLeavingTheRecentPiecesKeepsTurnsAndNumber() {
        say(A, 10);
        for (int i = 0; i < 5; i++) say(B, 2); // the last one makes B a person
        for (int i = 0; i < 2 * VoiceSession.MAX_PIECES / 10; i++) {
            VoiceSession.Result r = say(A, 10);
            assertEquals(list(1), speakers(r));
            assertTrue(r.relabels.isEmpty()); // also while only a few pieces of B are left
        }
        assertEquals(list(2), speakers(say(B, 10)));
        assertEquals(10f, session.voiceOf(list(2))[1], 1e-3f); // 5 s before, 5 s now
    }

    @Test
    public void neverMoreThanEightNumbers() {
        for (int p = 0; p < 8; p++) assertEquals(list(p + 1), speakers(say(axis(p), 10)));
        for (int i = 0; i < 70; i++) say(axis(8), 10);
        assertTrue(session.last() >= 1 && session.last() <= 8);
        assertEquals(8, session.numbers().size());
    }

    // --- remembered people ---

    private static VoiceSession knowing(float[] voice) {
        return new VoiceSession(Collections.singletonList(new KnownVoice("An", voice)));
    }

    @Test
    public void knownPersonIsRecognisedAfterThreeSeconds() {
        VoiceSession s = knowing(at(0));
        s.add(pieces(at(0), 5));
        assertEquals("{}", s.recognised().toString());
        s.add(pieces(at(0), 1));
        assertEquals("{1=An}", s.recognised().toString());
    }

    @Test
    public void knownVoiceNeedsTheThreshold() {
        VoiceSession near = knowing(at(0));
        near.add(pieces(at(63), 6)); // cos 0.454
        assertEquals("{1=An}", near.recognised().toString());
        VoiceSession far = knowing(at(0));
        far.add(pieces(at(64), 6)); // cos 0.438
        assertEquals("{}", far.recognised().toString());
    }

    @Test
    public void wrongGuessTakenBackDoesNotReturn() {
        VoiceSession s = knowing(at(0));
        s.add(pieces(at(0), 10));
        s.setName(list(1), " ");
        s.add(pieces(at(0), 10));
        assertEquals("{}", s.recognised().toString());
    }

    private static float[] mix(double onFirst, double onSecond) {
        float[] v = new float[12];
        v[0] = (float) onFirst;
        v[1] = (float) onSecond;
        return v;
    }

    @Test
    public void nameGuessedFromTheFirstWordsGoesToTheRightPerson() {
        VoiceSession s = knowing(axis(0));
        s.add(pieces(mix(0.5, 0.866), 14)); // two people at once: cos 0.5
        assertEquals("{1=An}", s.recognised().toString());
        // sum (7 - 4, 12.1 + 19.6): cos 0.09
        assertEquals(list(1), speakers(s.add(pieces(mix(-0.2, 0.98), 20))));
        assertEquals("{}", s.recognised().toString());
        assertEquals("[1]", s.numbers().toString()); // only the name is gone
        assertEquals(list(2), speakers(s.add(pieces(axis(0), 10))));
        assertEquals("{2=An}", s.recognised().toString());
        s.add(SILENT);
        assertEquals("{2=An}", s.recognised().toString());
    }

    @Test
    public void guessChangesToTheBetterKnownPerson() {
        VoiceSession s = new VoiceSession(Arrays.asList(new KnownVoice("An", axis(0)),
                new KnownVoice("Bình", axis(1))));
        s.add(pieces(mix(0.8, 0.6), 10));
        assertEquals("{1=An}", s.recognised().toString());
        assertEquals(list(1), speakers(s.add(pieces(axis(1), 20)))); // sum (8, 26)
        assertEquals("{1=Bình}", s.recognised().toString());
    }

    @Test
    public void nameGivenByTheUserStaysWhateverTheVoice() {
        VoiceSession s = knowing(axis(0));
        s.add(pieces(mix(0.5, 0.866), 14));
        s.setName(list(1), "An");
        s.add(pieces(mix(-0.2, 0.98), 40));
        assertEquals("{1=An}", s.recognised().toString());
        s.setName(list(1), "Cúc");
        s.add(pieces(axis(0), 10)); // now An herself
        assertEquals("{1=Cúc, 2=An}", s.recognised().toString());
    }

    @Test
    public void personSplitInTwoHasTheNameTwice() {
        VoiceSession s = knowing(at(45)); // cos 0.71 with both, which are unlike each other
        s.add(pieces(at(0), 10));
        s.add(pieces(at(90), 10));
        s.add(pieces(at(0), 4));
        assertEquals("{1=An, 2=An}", s.recognised().toString());
        s.setName(list(1), "");
        s.add(pieces(at(0), 4));
        assertEquals("{2=An}", s.recognised().toString()); // said about 1 only
        s.setName(list(2), "");
        s.add(pieces(at(90), 4));
        assertEquals("{}", s.recognised().toString());
    }

    @Test
    public void ofTwoPeopleToldApartTheMoreSimilarOneGetsTheName() {
        for (int voice : new int[]{5, 55}) { // cos 0.99 with one, 0.57 with the other
            VoiceSession s = knowing(at(voice));
            s.add(pieces(at(0), 10));
            s.add(pieces(at(60), 10));
            s.assign(list(2), 2, true);
            for (int i = 0; i < 3; i++) {
                assertEquals(list(2), speakers(s.add(pieces(at(60), 4))));
                assertEquals(voice == 5 ? "{1=An}" : "{2=An}", s.recognised().toString());
            }
        }
    }

    @Test
    public void namesForNobodyAreIgnored() {
        say(A, 10);
        session.setName(list(1, 7), "An");
        assertEquals("{1=An}", session.recognised().toString());
    }

    @Test
    public void handedOutVoicesAreCopies() {
        say(A, 4);
        session.voiceOf(list(1))[0] = 99f;
        assertEquals(2f, session.voiceOf(list(1, 5))[0], 1e-4f);
        assertNull(session.voiceOf(list(5)));
    }

    @Test(expected = IllegalArgumentException.class)
    public void unusableVoiceIsRefused() {
        new VoiceSession.Piece(new float[]{Float.NaN, 1f}, 0f, 1.5f);
    }
}
