package com.example.subtitles.model.transcription.speaker;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

public class VoiceRegroupTest {

    private static final int A = 0, B = 1, C = 2;

    private final Map<Long, VoiceSum> voices = new TreeMap<>();
    private final Collection<Long> all = new java.util.TreeSet<>();

    /** Line of a person, blurred by a sound of its own: cosine 0.8 with the pure voice. */
    private void line(long key, int person, float seconds) {
        float[] v = new float[16];
        v[person] = 0.8f * seconds;
        v[3 + (int) key] = 0.6f * seconds;
        voices.put(key, VoiceSum.of(v, seconds));
        all.add(key);
    }

    private static Collection<Long> keys(Long... k) {
        return Arrays.asList(k);
    }

    /** All lines that are not the target's belong to the person who lost one. */
    private String similar(Collection<Long> target, Collection<Long> pinned) {
        Collection<Long> rest = new java.util.TreeSet<>(all);
        rest.removeAll(target);
        return VoiceRegroup.similar(voices, target, rest, pinned).toString();
    }

    private void twoPeople() {
        line(1, A, 4);
        line(2, B, 3);
        line(3, A, 2);
        line(4, B, 0.5f);
        line(5, A, 3);
        line(6, B, 2);
    }

    @Test
    public void shortLineFindsItsPersonAmongTwoTakenForOne() {
        twoPeople();
        assertEquals("[2, 6]", similar(keys(4L), keys(4L)));
        assertEquals("[3, 5]", similar(keys(1L), keys()));
    }

    @Test
    public void pinnedLinesNeverMove() {
        twoPeople();
        assertEquals("[6]", similar(keys(4L), keys(2L, 4L)));
    }

    @Test
    public void severalLinesOfTheTargetCountAsOne() {
        twoPeople();
        assertEquals("[6]", similar(keys(2L, 4L), keys()));
    }

    @Test
    public void onePersonAndTheForeignLineMoveNothing() {
        for (long k = 1; k <= 5; k++) line(k, A, k);
        line(6, B, 1);
        assertEquals("[]", similar(keys(6L), keys()));
    }

    @Test
    public void linesOfOneVoiceStayTogether() {
        for (long k = 1; k <= 6; k++) line(k, A, 2); // halves: cosine 0.84
        assertEquals("[]", similar(keys(3L), keys()));
    }

    @Test
    public void onlyThePersonOfTheLineMovesAmongThree() {
        for (long k = 1; k <= 9; k++) line(k, (int) (k % 3), 1 + k / 4f);
        assertEquals("[4, 7]", similar(keys(1L), keys())); // B
        assertEquals("[2, 8]", similar(keys(5L), keys())); // C
        assertEquals("[3, 6]", similar(keys(9L), keys())); // A
    }

    @Test
    public void withoutVoicesOrWithTwoLinesNothingMoves() {
        line(1, A, 2);
        line(2, B, 2);
        assertEquals("[]", similar(keys(1L), keys()));
        line(3, A, 2);
        assertEquals("[3]", similar(keys(1L), keys()));
        assertEquals("[]", similar(keys(8L), keys())); // the target was never heard
        assertEquals("[]", VoiceRegroup.similar(Collections.emptyMap(), keys(1L), keys(2L, 3L),
                keys()).toString());
    }

    @Test
    public void linesWithoutVoiceAreLeftOut() {
        twoPeople();
        all.add(7L);
        assertEquals("[2, 6]", similar(keys(4L), keys()));
    }
}
