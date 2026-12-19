package com.example.subtitles.view.overlay;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;

public class CaptionEditorTest {

    private static String deleteAt(String text, int pos) {
        int[] r = CaptionEditor.sentenceRange(text, pos);
        return text.substring(0, r[0]) + text.substring(r[1]);
    }

    @Test
    public void splitsOnBlankLines() {
        assertEquals(Arrays.asList("một", "hai ba"),
                CaptionEditor.splitLines("\n một \n\n\nhai ba\r\n  \n"));
        assertEquals(0, CaptionEditor.splitLines("").size());
    }

    @Test
    public void deletesTheSentenceAtTheCursor() {
        String t = "một\n\nhai\n\nba";
        assertEquals("hai\n\nba", deleteAt(t, 0));
        assertEquals("hai\n\nba", deleteAt(t, 3));
        assertEquals("một\n\nba", deleteAt(t, 6));
        assertEquals("một\n\nhai", deleteAt(t, t.length()));
        assertEquals("", deleteAt("một", 1));
        assertEquals("", deleteAt("", 0));
    }
}
