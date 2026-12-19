package com.example.subtitles.model.transcription.speaker;

import static com.example.subtitles.model.transcription.speaker.Voices.at;
import static com.example.subtitles.model.transcription.speaker.Voices.axis;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class VoiceClustersTest {

    private final List<float[]> voices = new ArrayList<>();
    private final List<Integer> sentences = new ArrayList<>();
    private int sentence;

    private void say(float[] voice, int pieces) {
        sentence++;
        for (int i = 0; i < pieces; i++) add(voice);
    }

    private void add(float[] voice) {
        voices.add(voice);
        sentences.add(sentence);
    }

    private int[] label() {
        float[] sec = new float[voices.size()];
        Arrays.fill(sec, 0.5f);
        return VoiceClusters.label(voices, sec,
                sentences.stream().mapToInt(Integer::intValue).toArray());
    }

    private static int[] ints(int... x) {
        return x;
    }

    @Test
    public void nothingGivesNothing() {
        assertEquals(0, label().length);
    }

    @Test
    public void littleSpeechIsOnePersonWhateverItSoundsLike() {
        say(axis(0), 2);
        say(axis(1), 1);
        assertArrayEquals(ints(0, 0, 0), label());
    }

    @Test
    public void secondPersonNeedsFourAndAHalfSeconds() {
        say(axis(0), 10);
        say(axis(1), 8); // 4.0 s
        assertEquals(0, label()[17]);
        add(axis(1)); // 4.5 s
        int[] l = label();
        assertEquals(0, l[9]);
        for (int i = 10; i < 19; i++) assertEquals(1, l[i]);
    }

    @Test
    public void numberedByFirstAppearanceNotBySize() {
        say(axis(5), 9);
        say(axis(2), 30);
        int[] l = label();
        assertEquals(0, l[0]);
        assertEquals(1, l[20]);
    }

    @Test
    public void groupsJoinFromTheMeasuredSimilarityOn() {
        say(at(0), 10);
        say(at(81.4), 10); // cos 0.1495
        assertEquals(0, label()[19]);
        voices.clear();
        sentences.clear();
        say(at(0), 10);
        say(at(82.6), 10); // cos 0.1288
        assertEquals(1, label()[19]);
    }

    @Test
    public void doubtfulPieceInsideASentenceStaysButAloneItChanges() {
        float[] nearerToB = VoiceMean.normalise(new float[]{0.66f, 0.75f, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
        say(axis(0), 10);
        say(axis(1), 10);
        say(axis(0), 1);
        add(nearerToB);
        add(axis(0));
        say(nearerToB, 1);
        int[] l = label();
        assertArrayEquals(ints(0, 0, 0, 1), Arrays.copyOfRange(l, 20, 24));
    }

    @Test
    public void clearChangeInsideASentenceIsFound() {
        say(axis(0), 5);
        for (int i = 0; i < 9; i++) add(axis(1));
        for (int i = 0; i < 4; i++) add(axis(0));
        assertArrayEquals(ints(0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0), label());
    }

    @Test
    public void neverMoreThanEightPeople() {
        for (int p = 0; p < 10; p++) say(axis(p), 20 - p);
        assertEquals(7, Arrays.stream(label()).max().getAsInt());
    }

    @Test
    public void inputsStayAsTheyAre() {
        say(at(0), 10);
        say(at(90), 10);
        List<float[]> before = new ArrayList<>();
        for (float[] v : voices) before.add(v.clone());
        label();
        for (int i = 0; i < before.size(); i++) assertArrayEquals(before.get(i), voices.get(i), 0f);
    }

    @Test(timeout = 5000)
    public void fiveMinutesOfSixPeopleAreSortedFast() {
        java.util.Random random = new java.util.Random(7);
        for (int s = 0; s < 60; s++) {
            sentence++;
            for (int i = 0; i < 10; i++) {
                float[] v = new float[192];
                for (int d = 0; d < v.length; d++) v[d] = 0.03f * (float) random.nextGaussian();
                v[s % 6] += 1f;
                add(VoiceMean.normalise(v));
            }
        }
        int[] l = label();
        for (int i = 0; i < 600; i++) assertEquals(i / 10 % 6, l[i]);
        assertTrue(l.length == 600);
    }
}
