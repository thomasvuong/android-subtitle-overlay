package com.example.subtitles.model.transcription.speaker;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class TurnSplitterTest {

    private static final String TEXT = "Xin chào tôi là an";
    private static final String[] TOKENS = {"▁XIN", "▁CH", "ÀO", "▁TÔI", "▁LÀ", "▁AN"};
    private static final float[] TIMES = {0.6f, 0.9f, 1.0f, 2.0f, 2.2f, 2.5f};

    private static VoiceSession.Turn turn(int id, int speaker, float seconds, float start) {
        return new VoiceSession.Turn(id, speaker, seconds, start, 0, 0);
    }

    /** "speaker:text" of every part. */
    private static String split(String[] tokens, float[] times, VoiceSession.Turn... turns) {
        List<String> out = new ArrayList<>();
        StringBuilder words = new StringBuilder();
        for (TurnSplitter.Part p : TurnSplitter.split(TEXT, tokens, times, Arrays.asList(turns))) {
            out.add(p.speaker + ":" + p.text);
            words.append(words.length() == 0 ? "" : " ").append(p.text);
        }
        assertEquals(TEXT.toLowerCase(), words.toString().toLowerCase()); // nothing lost or doubled
        return String.join("|", out);
    }

    @Test
    public void splitsAtTheLongestGapNearTheBoundary() {
        // 1.8 is closer to "tôi" and "là"; before "tôi" there is 1.0 s, before "là" 0.2 s
        assertEquals("1:Xin chào|2:Tôi là an",
                split(TOKENS, TIMES, turn(1, 1, 2, 0), turn(2, 2, 2, 2.15f)));
    }

    @Test
    public void startAndIdsOfTheParts() {
        List<TurnSplitter.Part> parts = TurnSplitter.split(TEXT, TOKENS, TIMES,
                Arrays.asList(turn(4, 1, 2, 0), turn(5, 2, 2, 1.8f)));
        assertEquals(0f, parts.get(0).startSec, 0f);
        assertEquals(2.0f, parts.get(1).startSec, 1e-6f);
        assertEquals("[4] [5]", parts.get(0).turnIds + " " + parts.get(1).turnIds);
    }

    @Test
    public void withoutAWordCloseByTheNearestOneIsTaken() {
        float[] times = {0.5f, 0.8f, 0.9f, 3.0f, 3.2f, 3.4f};
        assertEquals("1:Xin chào|2:Tôi là an", // 2.2 is 0.8 from "tôi", 1.4 from "chào"
                split(TOKENS, times, turn(1, 1, 2, 0), turn(2, 2, 2, 2.2f)));
    }

    @Test
    public void spacesStartWordsToo() {
        String[] tokens = {" xin", " ch", "ào", " ", "tôi", " là an"};
        assertEquals("2:Xin chào tôi là an", // five words against four: do not guess
                split(tokens, TIMES, turn(1, 1, 1, 0), turn(2, 2, 2, 1.8f)));
        String[] five = {" xin", " chào", " ", "tôi", " là", " an"};
        assertEquals("1:Xin chào|2:Tôi là an",
                split(five, TIMES, turn(1, 1, 1, 0), turn(2, 2, 2, 1.8f)));
    }

    @Test
    public void sideWithoutWordsJoinsAndTheLongerOneSpeaks() {
        assertEquals("1:Xin chào tôi là an", split(TOKENS, TIMES, turn(1, 1, 3, 0), turn(2, 2, 1, 5f)));
        assertEquals("2:Xin chào tôi là an", split(TOKENS, TIMES, turn(1, 1, 1, 0), turn(2, 2, 2, 0.1f)));
    }

    @Test
    public void wordlessTurnInTheMiddleDisappears() {
        // both boundaries lead to "tôi"; the middle turn joins the last one, which is longer
        assertEquals("1:Xin chào tôi là an", split(TOKENS, TIMES,
                turn(1, 1, 2, 0), turn(2, 2, 0.5f, 1.7f), turn(3, 1, 2, 2.0f)));
    }

    @Test
    public void threePeople() {
        float[] times = {0.5f, 2.0f, 2.1f, 2.4f, 4.0f, 4.3f};
        assertEquals("1:Xin|2:Chào tôi|3:Là an", split(TOKENS, times,
                turn(1, 1, 1, 0), turn(2, 2, 1, 1.6f), turn(3, 3, 1, 3.6f)));
    }

    @Test
    public void withoutUsableTokensNothingIsSplit() {
        VoiceSession.Turn a = turn(1, 1, 1, 0), b = turn(2, 2, 3, 1.8f);
        assertEquals("2:" + TEXT, split(null, TIMES, a, b));
        assertEquals("2:" + TEXT, split(TOKENS, null, a, b));
        assertEquals("2:" + TEXT, split(TOKENS, new float[]{1f}, a, b));
        assertEquals("2:" + TEXT, split(new String[0], new float[0], a, b));
    }
}
