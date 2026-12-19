package com.example.subtitles.model.transcription.speaker;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class VoiceMeanTest {

    private static float[] v(float... x) {
        return x;
    }

    private static void assertRefused(String text, int length) {
        try {
            VoiceMean.parse(text, length);
        } catch (IllegalArgumentException expected) {
            return;
        }
        fail("accepted: " + text);
    }

    @Test
    public void readsOneNumberPerLine() {
        assertArrayEquals(v(0.5f, -0.25f, 0.001f), VoiceMean.parse("0.5\n-0.25\r\n1e-3\n", 3), 0f);
    }

    @Test
    public void refusesAnythingElse() {
        assertRefused(null, 2);
        assertRefused("", 2);
        assertRefused("", 0);
        assertRefused("1\n", 2);
        assertRefused("1\n2\n3\n", 2);
        assertRefused("1\nabc\n", 2);
        assertRefused("1\nNaN\n", 2);
        assertRefused("1\nInfinity\n", 2);
        assertRefused("1\n1e99\n", 2); // too large for a float
    }

    @Test
    public void centreNormalisesSubtractsAndNormalisesAgain() {
        // (3,4) -> (0.6,0.8); minus (0.6,0.3) -> (0,0.5) -> (0,1)
        float[] emb = v(3, 4);
        assertArrayEquals(v(0, 1), VoiceMean.centre(emb, v(0.6f, 0.3f)), 1e-6f);
        assertArrayEquals(v(3, 4), emb, 0f);
    }

    @Test
    public void centreOfUnusableInputIsNull() {
        assertNull(VoiceMean.centre(null, v(0, 0)));
        assertNull(VoiceMean.centre(v(0, 0), v(0, 0)));
        assertNull(VoiceMean.centre(v(Float.NaN, 1), v(0, 0)));
        assertNull(VoiceMean.centre(v(1, 0, 0), v(0, 0)));
        assertNull(VoiceMean.centre(v(2, 0), v(1, 0))); // exactly the average voice
    }

    @Test
    public void sharedOffsetNoLongerMakesDifferentVoicesLookAlike() {
        // Unit vectors sharing 0.8 on the last axis: cosine 0.64, although the rest is unrelated
        float[] a = v(0.6f, 0, 0.8f);
        float[] b = v(0, 0.6f, 0.8f);
        VoiceSession raw = new VoiceSession();
        raw.add(Voices.pieces(a, 10));
        raw.add(Voices.pieces(b, 10));
        assertEquals(1, raw.last());

        float[] mean = v(0, 0, 0.8f);
        VoiceSession centred = new VoiceSession();
        centred.add(Voices.pieces(VoiceMean.centre(a, mean), 10));
        assertEquals(1, centred.last());
        centred.add(Voices.pieces(VoiceMean.centre(b, mean), 10)); // (1,0,0) and (0,1,0)
        assertEquals(2, centred.last());
        centred.add(Voices.pieces(VoiceMean.centre(a, mean), 10));
        assertEquals(1, centred.last());
    }

    /** Unit tests run in the app module folder, so the shipped file itself can be checked. */
    @Test
    public void shippedFileIsValid() throws Exception {
        File file = new File("src/main/assets/sherpa_vi/speaker_mean.txt");
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        assertNotNull(VoiceMean.parse(text, 192));
    }
}
