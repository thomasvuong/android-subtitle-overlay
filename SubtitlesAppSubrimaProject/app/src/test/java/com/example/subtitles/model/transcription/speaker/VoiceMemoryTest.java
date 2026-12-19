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

    @Test
    public void namedPersonIsRecognisedInTheNextSession() throws IOException {
        VoiceMemory m = memory(true);
        assertEquals(1, m.newTracker().assign(X, 2f));
        assertTrue(m.named("s1", true, Arrays.asList(1), NOBODY, names(1, "An")));

        VoiceMemory next = memory(true);
        SpeakerTracker t = next.newTracker();
        t.assign(Y, 2f);
        assertEquals(NOBODY, next.recognised());
        assertEquals(2, t.assign(X, 2f));
        assertEquals(names(2, "An"), next.recognised());
    }

    @Test
    public void personNamedLaterInASavedSessionIsRemembered() throws IOException {
        VoiceMemory m = memory(true);
        SpeakerTracker t = m.newTracker();
        t.assign(X, 2f);
        t.assign(Y, 2f);
        m.save("s1");

        VoiceMemory later = memory(true);
        assertTrue(later.named("s1", false, Arrays.asList(2), NOBODY, names(2, "B")));
        later.newTracker().assign(Y, 2f);
        assertEquals(names(1, "B"), later.recognised());
    }

    @Test
    public void correctedNameReplacesTheWrongOne() throws IOException {
        VoiceMemory m = memory(true);
        m.newTracker().assign(X, 2f);
        m.named("s1", true, Arrays.asList(1), NOBODY, names(1, "An"));
        m.named("s1", true, Arrays.asList(1), names(1, "An"), names(1, "B"));
        assertEquals(Arrays.asList("B"), m.book().names());
        m.named("s1", true, Arrays.asList(1), names(1, "B"), NOBODY);
        assertTrue(m.book().names().isEmpty());
    }

    @Test
    public void wrongGuessTakenBackDoesNotReturnButThePersonStaysRemembered() throws IOException {
        VoiceMemory m = memory(true);
        m.newTracker().assign(X, 2f);
        m.named("s1", true, Arrays.asList(1), NOBODY, names(1, "An"));
        SpeakerTracker t = m.newTracker();
        t.assign(X, 2f);
        assertFalse(m.named("s2", true, Arrays.asList(1), m.recognised(), NOBODY));
        t.assign(X, 2f);
        assertEquals(NOBODY, m.recognised());
        assertEquals(Arrays.asList("An"), m.book().names());
    }

    @Test
    public void guessedNameIsNotLearnedUntilTheUserGivesIt() throws IOException {
        VoiceMemory m = memory(true);
        m.newTracker().assign(X, 2f);
        m.named("s1", true, Arrays.asList(1), NOBODY, names(1, "An"));
        m.newTracker().assign(X, 2f);
        m.finished("s2", m.recognised());
        assertFalse(m.book().has("An", "s2"));
    }

    @Test
    public void finishedSessionKeepsTheLongerVoice() throws IOException {
        VoiceMemory m = memory(true);
        SpeakerTracker t = m.newTracker();
        t.assign(X, 2f);
        m.named("s1", true, Arrays.asList(1), NOBODY, names(1, "An"));
        assertEquals(2f, m.book().sums().get("An")[0], 1e-4f);
        t.assign(X, 3f);
        m.finished("s1", names(1, "An"));
        assertEquals(5f, m.book().sums().get("An")[0], 1e-4f);
    }

    @Test
    public void nothingIsKeptWhenTurnedOff() throws IOException {
        VoiceMemory m = memory(false);
        m.newTracker().assign(X, 2f);
        m.save("s1");
        assertFalse(m.named("s1", true, Arrays.asList(1), NOBODY, names(1, "An")));
        m.finished("s1", names(1, "An"));
        assertEquals(NOBODY, m.recognised());
        assertEquals(0, tmp.getRoot().list().length);
    }
}
