package com.example.subtitles.view.overlay;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

public class SubtitleHistoryTest {
    @Test
    public void remainderDropsOverlap() {
        assertEquals("anh ơi",
                SubtitleHistory.liveRemainder("Hôm nay trời đẹp quá", "trời đẹp quá anh ơi"));
    }

    @Test
    public void remainderEmptyWhenFullyOverlapping() {
        assertEquals("", SubtitleHistory.liveRemainder("Hôm nay trời đẹp quá", "trời đẹp quá"));
    }

    @Test
    public void remainderUnchangedWhenNoOverlap() {
        assertEquals("xin chào", SubtitleHistory.liveRemainder("Hôm nay trời đẹp quá", "xin chào"));
    }

    @Test
    public void remainderEmptyHistoryReturnsLive() {
        assertEquals("xin chào", SubtitleHistory.liveRemainder("", "xin chào"));
    }

    @Test
    public void capKeepsNewest300() {
        SubtitleHistory h = new SubtitleHistory();
        for (int i = 1; i <= 305; i++) h.append("câu " + i);
        assertEquals(300, h.lines().size());
        assertEquals("câu 6", h.lines().get(0));
        assertEquals("câu 305", h.lines().get(299));
    }

    @Test
    public void blankIgnored() {
        SubtitleHistory h = new SubtitleHistory();
        h.append(null);
        h.append("   ");
        h.append("");
        assertTrue(h.lines().isEmpty());
        h.append("a");
        h.append("b");
        assertEquals("a\nb", h.joined());
    }

    @Test
    public void overlapSpansTwoLines() {
        assertEquals("f", SubtitleHistory.liveRemainderAgainst(
                Arrays.asList("a b c", "d e"), "c d e f"));
    }

    @Test
    public void overlapFullGivesEmpty() {
        assertEquals("", SubtitleHistory.liveRemainderAgainst(
                Arrays.asList("a b c", "d e"), "b c, d e."));
    }

    @Test
    public void overlapNoneUnchanged() {
        assertEquals("x y", SubtitleHistory.liveRemainderAgainst(
                Arrays.asList("a b c", "d e"), "x y"));
    }

    @Test
    public void overlapEmptyHistoryReturnsLive() {
        assertEquals("x y", SubtitleHistory.liveRemainderAgainst(Collections.<String>emptyList(), "x y"));
    }

    @Test
    public void overlapIgnoresCaseAndPunctuation() {
        assertEquals("anh", SubtitleHistory.liveRemainderAgainst(
                Arrays.asList("Hôm nay trời đẹp."), "TRỜI ĐẸP anh"));
    }

    @Test
    public void startSessionEmptiesWindow() {
        SubtitleHistory h = new SubtitleHistory();
        h.append("cũ", 5);
        h.setSpeakerNames(Collections.singletonMap(5, "Old"));
        h.startSession();
        assertTrue(h.lines().isEmpty());
        assertTrue(h.sessionSpeakers().isEmpty());
        h.append("a");
        h.append("b");
        assertEquals(Arrays.asList("a", "b"), h.sessionLines());
    }

    @Test
    public void replaceSessionWithinOneSession() {
        SubtitleHistory h = new SubtitleHistory();
        h.append("a");
        h.append("b");
        h.append("mới");
        h.replaceSession(Arrays.asList("A"), 1);
        assertEquals(Arrays.asList("A", "mới"), h.sessionLines());
        assertEquals(Arrays.asList("A", "mới"), h.lines());
    }

    @Test
    public void editingDoesNotBringRecognizedWordsBackAsLiveText() {
        SubtitleHistory h = new SubtitleHistory();
        h.append("hôm nay trời đẹp");
        h.replaceSession(Arrays.asList("Hôm nay mưa"), 0);
        assertEquals("quá", SubtitleHistory.liveRemainderAgainst(h.recentRaw(), "trời đẹp quá"));
    }

    @Test
    public void sessionNeverExceedsTheCap() {
        SubtitleHistory h = new SubtitleHistory();
        for (int i = 0; i < SubtitleHistory.MAX_LINES + 5; i++) h.append("c" + i);
        assertEquals(SubtitleHistory.MAX_LINES, h.sessionLines().size());
    }

    /** "label:text" per row. */
    private static java.util.List<String> rows(SubtitleHistory h) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (SubtitleHistory.Row r : h.rows()) {
            out.add(r.label == null ? r.text : r.label.name + ":" + r.text);
        }
        return out;
    }

    @Test
    public void labelsAppearWithTheSecondSpeaker() {
        SubtitleHistory h = new SubtitleHistory();
        h.append("a", 1);
        h.append("b", 1);
        assertEquals(Arrays.asList("a", "b"), rows(h));
        h.append("c", 2);
        assertEquals(Arrays.asList("Người 1:a", "b", "Người 2:c"), rows(h));
        assertEquals("a\nb\nc", h.joined());
        h.setSpeakerNames(Collections.singletonMap(2, "An"));
        assertEquals(Arrays.asList("Người 1:a", "b", "An:c"), rows(h));
    }

    @Test
    public void editingKeepsSpeakers() {
        SubtitleHistory h = new SubtitleHistory();
        h.append("a", 1);
        h.append("b", 2);
        h.append("c", 1);
        h.append("mới", 2);
        h.replaceSession(Arrays.asList("a", "B", "c"), 1);
        assertEquals(Arrays.asList("Người 1:a", "Người 2:B", "Người 1:c", "Người 2:mới"), rows(h));
        h.replaceSession(Arrays.asList("a", "c"), 2);
        assertEquals(Arrays.asList("Người 1:a", "Người 2:c", "Người 1:c", "Người 2:mới"), rows(h));
        h.replaceSession(Collections.<String>emptyList(), 1);
        assertEquals(Arrays.asList("mới"), rows(h));
    }

    @Test
    public void speakerScrolledPastTheCapStillCounts() {
        SubtitleHistory h = new SubtitleHistory();
        h.append("a", 1);
        for (int i = 0; i < SubtitleHistory.MAX_LINES; i++) h.append("c" + i, 2);
        assertEquals("Người 2:c0", rows(h).get(0));
        assertEquals("c1", rows(h).get(1));
    }

    @Test
    public void anotherFileKeepsOverlap() {
        SubtitleHistory h = new SubtitleHistory();
        h.append("một hai");
        h.startSession();
        assertTrue(h.recentRaw().contains("một hai"));
    }

    @Test
    public void forgetOverlapEmptiesIt() {
        SubtitleHistory h = new SubtitleHistory();
        h.append("xin chào");
        assertTrue(h.recentRaw().contains("xin chào"));
        h.forgetOverlap();
        assertTrue(h.recentRaw().isEmpty());
    }
}
