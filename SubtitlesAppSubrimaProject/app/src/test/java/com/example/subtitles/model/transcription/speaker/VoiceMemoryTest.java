package com.example.subtitles.model.transcription.speaker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

public class VoiceMemoryTest {

    private static final float[] X = {1f, 0f};
    private static final float[] Y = {0f, 1f};
    private static final Map<Integer, String> NOBODY = Collections.emptyMap();

    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File sessions;

    @Before
    public void setUp() {
        sessions = new File(tmp.getRoot(), "t");
    }

    private VoiceMemory memory(boolean on) {
        return new VoiceMemory(new File(tmp.getRoot(), "voices/people.txt"), sessions, 2, on);
    }

    private static Map<Integer, String> names(Object... pairs) {
        Map<Integer, String> out = new TreeMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put((Integer) pairs[i], (String) pairs[i + 1]);
        return out;
    }

    private static int say(VoiceSession session, float[] voice, int pieces) {
        return session.add(Voices.pieces(voice, pieces)).turns.get(0).speaker;
    }

    /** Line key to turn, or to speaker. */
    private static Map<Long, Integer> turns(Object... pairs) {
        Map<Long, Integer> out = new TreeMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put((Long) pairs[i], (Integer) pairs[i + 1]);
        return out;
    }

    @Test
    public void savedVoiceIsThatOfTheLinesThePersonHasNow() throws IOException {
        VoiceMemory m = memory(true);
        VoiceSession t = m.newSession();
        say(t, X, 10);
        say(t, X, 4);
        say(t, Y, 10);
        m.save("s1", turns(100L, 1, 200L, 2, 300L, 3));
        VoiceMemory later = memory(true);
        // the user gave the second line (2 s) to speaker 2
        Map<Long, Integer> lines = turns(100L, 1, 200L, 2, 300L, 2);
        later.named("s1", lines, Arrays.asList(1), NOBODY, names(1, "An"));
        assertEquals(5f, later.book().sums().get("An")[0], 1e-4f);
        // and then the first one as well: An has nothing left here
        assertTrue(later.corrected("s1", turns(100L, 2, 200L, 2, 300L, 2), 1, 2,
                names(1, "An", 2, "B")));
        assertEquals(Arrays.asList("B"), later.book().names());
        assertEquals(7f, later.book().sums().get("B")[0], 1e-4f);
        assertEquals(5f, later.book().sums().get("B")[1], 1e-4f);
    }

    /** Saves lines of 100, 200, ... that last so many half seconds, all in the voice X. */
    private void saved(int... pieces) throws IOException {
        VoiceMemory m = memory(true);
        VoiceSession t = m.newSession();
        Map<Long, Integer> turnOfLine = new TreeMap<>();
        for (int i = 0; i < pieces.length; i++) {
            turnOfLine.put(100L * (i + 1), t.add(Voices.pieces(X, pieces[i])).turns.get(0).id);
        }
        m.save("s1", turnOfLine);
    }

    @Test
    public void savedVoiceIsRememberedFromThreeSecondsOn() throws IOException {
        saved(5, 1);
        VoiceMemory m = memory(true);
        assertFalse(m.named("s1", turns(100L, 1, 200L, 2), Arrays.asList(1), NOBODY, names(1, "An")));
        assertTrue(m.book().names().isEmpty()); // 2.5 s
        assertTrue(m.named("s1", turns(100L, 1, 200L, 1), Arrays.asList(1), NOBODY, names(1, "An")));
        assertEquals(3f, m.book().sums().get("An")[0], 1e-4f);
    }

    @Test
    public void correctionThatLeavesLittleSpeechKeepsWhatWasRemembered() throws IOException {
        saved(4, 4);
        VoiceMemory m = memory(true);
        assertTrue(m.named("s1", turns(100L, 1, 200L, 1), Arrays.asList(1), NOBODY, names(1, "An")));
        Map<Integer, String> both = names(1, "An", 2, "B");
        // 2 s each now: too little to learn B, and to learn An again
        assertFalse(m.corrected("s1", turns(100L, 1, 200L, 2), 1, 2, both));
        assertEquals(Arrays.asList("An"), m.book().names());
        assertEquals(4f, m.book().sums().get("An")[0], 1e-4f);
        // Nothing of An is left
        assertTrue(m.corrected("s1", turns(100L, 2, 200L, 2), 1, 2, both));
        assertEquals(Arrays.asList("B"), m.book().names());
    }

    @Test
    public void personWithoutLinesIsForgottenAlsoWhenTheOtherIsNotLearned() throws IOException {
        saved(8, 2);
        VoiceMemory m = memory(true);
        assertTrue(m.named("s1", turns(100L, 1, 200L, 3), Arrays.asList(1), NOBODY, names(1, "An")));
        assertFalse(m.corrected("s1", turns(100L, 3, 200L, 2), 1, 2, names(1, "An", 2, "B")));
        assertTrue(m.book().names().isEmpty());
    }

    @Test
    public void runningSessionIsLearnedFromLittleSpeechToo() throws IOException {
        VoiceMemory m = memory(true);
        say(m.newSession(), X, 2);
        assertTrue(m.named("s1", null, Arrays.asList(1), NOBODY, names(1, "An")));
        assertEquals(1f, m.book().sums().get("An")[0], 1e-4f);
    }

    @Test
    public void correctionInTheRunningSessionIsLearned() throws IOException {
        VoiceMemory m = memory(true);
        VoiceSession t = m.newSession();
        say(t, X, 10);
        say(t, X, 4);
        m.assigned(Arrays.asList(2), 2, true);
        assertEquals("[1, 2]", m.numbers().toString());
        assertFalse(m.corrected("s1", null, 1, 2, NOBODY)); // nobody has a name
        assertTrue(m.corrected("s1", null, 1, 2, names(2, "An")));
        assertEquals(2f, m.book().sums().get("An")[0], 1e-4f);
    }

    @Test
    public void namesKeepPeopleApartEvenWhenNothingIsRemembered() throws IOException {
        VoiceMemory m = memory(false);
        VoiceSession t = m.newSession();
        say(t, Voices.at(0), 10);
        say(t, Voices.at(60), 10); // the same person for the sorting
        m.assigned(Arrays.asList(2), 2, true);
        assertFalse(m.named("s1", null, Arrays.asList(2), NOBODY, names(2, "B")));
        assertEquals(2, say(t, Voices.at(60), 4));
        assertEquals(1, say(t, Voices.at(0), 4));
        assertEquals(0, tmp.getRoot().list().length);
    }

    @Test
    public void namedPersonIsRecognisedInTheNextSession() throws IOException {
        VoiceMemory m = memory(true);
        assertEquals(1, say(m.newSession(), X, 10));
        assertTrue(m.named("s1", null, Arrays.asList(1), NOBODY, names(1, "An")));

        VoiceMemory next = memory(true);
        VoiceSession t = next.newSession();
        say(t, Y, 10);
        assertEquals(NOBODY, next.recognised());
        assertEquals(2, say(t, X, 10));
        assertEquals(names(2, "An"), next.recognised());
    }

    @Test
    public void personNamedLaterInASavedSessionIsRemembered() throws IOException {
        VoiceMemory m = memory(true);
        VoiceSession t = m.newSession();
        say(t, X, 10);
        say(t, Y, 10);
        m.save("s1", turns(100L, 1, 200L, 2));

        VoiceMemory later = memory(true);
        assertTrue(later.named("s1", turns(100L, 1, 200L, 2), Arrays.asList(2), NOBODY, names(2, "B")));
        say(later.newSession(), Y, 10);
        assertEquals(names(1, "B"), later.recognised());
    }

    @Test
    public void correctedNameReplacesTheWrongOne() throws IOException {
        VoiceMemory m = memory(true);
        say(m.newSession(), X, 10);
        m.named("s1", null, Arrays.asList(1), NOBODY, names(1, "An"));
        m.named("s1", null, Arrays.asList(1), names(1, "An"), names(1, "B"));
        assertEquals(Arrays.asList("B"), m.book().names());
        m.named("s1", null, Arrays.asList(1), names(1, "B"), NOBODY);
        assertTrue(m.book().names().isEmpty());
    }

    @Test
    public void wrongGuessTakenBackDoesNotReturnButThePersonStaysRemembered() throws IOException {
        VoiceMemory m = memory(true);
        say(m.newSession(), X, 10);
        m.named("s1", null, Arrays.asList(1), NOBODY, names(1, "An"));
        VoiceSession t = m.newSession();
        say(t, X, 10);
        assertFalse(m.named("s2", null, Arrays.asList(1), m.recognised(), NOBODY));
        say(t, X, 10);
        assertEquals(NOBODY, m.recognised());
        assertEquals(Arrays.asList("An"), m.book().names());
    }

    @Test
    public void guessedNameIsNotLearnedUntilTheUserGivesIt() throws IOException {
        VoiceMemory m = memory(true);
        say(m.newSession(), X, 10);
        m.named("s1", null, Arrays.asList(1), NOBODY, names(1, "An"));
        say(m.newSession(), X, 10);
        m.finished("s2", m.recognised());
        assertFalse(m.book().has("An", "s2"));
    }

    @Test
    public void finishedSessionKeepsTheLongerVoice() throws IOException {
        VoiceMemory m = memory(true);
        VoiceSession t = m.newSession();
        say(t, X, 10);
        m.named("s1", null, Arrays.asList(1), NOBODY, names(1, "An"));
        assertEquals(5f, m.book().sums().get("An")[0], 1e-4f);
        say(t, X, 6);
        m.finished("s1", names(1, "An"));
        assertEquals(8f, m.book().sums().get("An")[0], 1e-4f);
    }

    @Test
    public void nothingIsKeptWhenTurnedOff() throws IOException {
        VoiceMemory m = memory(false);
        say(m.newSession(), X, 10);
        m.save("s1", turns(100L, 1));
        assertFalse(m.named("s1", null, Arrays.asList(1), NOBODY, names(1, "An")));
        m.finished("s1", names(1, "An"));
        assertEquals(NOBODY, m.recognised());
        assertEquals(0, tmp.getRoot().list().length);
    }
}
