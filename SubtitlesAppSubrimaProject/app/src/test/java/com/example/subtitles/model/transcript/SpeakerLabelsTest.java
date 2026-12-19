package com.example.subtitles.model.transcript;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public class SpeakerLabelsTest {

    private static final Map<Integer, String> NONE = Collections.emptyMap();

    private static Map<Integer, String> names(Object... pairs) {
        Map<Integer, String> out = new TreeMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put((Integer) pairs[i], (String) pairs[i + 1]);
        return out;
    }

    /** Labels in shared text. */
    private static List<String> shown(Map<Integer, String> names, Integer... speakers) {
        List<String> out = new ArrayList<>();
        for (SpeakerLabels.Label l : SpeakerLabels.whereChanged(Arrays.asList(speakers), names)) {
            out.add(l == null ? "-" : l.name);
        }
        return out;
    }

    @Test
    public void onePersonHasNoLabels() {
        assertEquals(Arrays.asList("-", "-"), shown(NONE, 1, 1));
        assertEquals(Arrays.asList("-", "-"), shown(NONE, 0, 1)); // unknown is not a second person
        assertEquals(Collections.emptyList(), shown(NONE));
    }

    @Test
    public void onePersonWithANameIsLabelledOnce() {
        assertEquals(Arrays.asList("An", "-"), shown(names(1, "An"), 1, 1));
    }

    @Test
    public void labelOnlyWhereTheSpeakerChanges() {
        assertEquals(Arrays.asList("Người 1", "-", "Người 2", "Người 1"), shown(NONE, 1, 1, 2, 1));
    }

    @Test
    public void unknownSpeakerHasNoLabelAndTheNextOneIsLabelledAgain() {
        assertEquals(Arrays.asList("-", "Người 1", "-", "Người 1", "Người 2"),
                shown(NONE, 0, 1, 0, 1, 2));
    }

    @Test
    public void sameNameMergesLinesAndColour() {
        Map<Integer, String> names = names(1, "An", 3, "An");
        assertEquals(Arrays.asList("An", "-", "Người 2", "An"), shown(names, 1, 3, 2, 3));
        assertEquals(SpeakerLabels.of(1, names).color, SpeakerLabels.of(3, names).color);
        assertNotEquals(SpeakerLabels.of(3, NONE).color, SpeakerLabels.of(3, names).color);
    }

    @Test
    public void mergedPeopleAreRenamedTogether() {
        Map<Integer, String> names = names(1, "An", 3, "An", 4, "Bình");
        assertEquals(new HashSet<>(Arrays.asList(1, 3)),
                SpeakerLabels.sameName(3, Arrays.asList(1, 2, 3, 4), names));
        assertEquals(Collections.singleton(2),
                SpeakerLabels.sameName(2, Arrays.asList(0, 1, 2, 3), names));
    }

    @Test
    public void eightSpeakersHaveEightColoursNoneTheLiveBlue() {
        Set<Integer> colors = new HashSet<>();
        for (int i = 1; i <= 8; i++) colors.add(SpeakerLabels.of(i, NONE).color);
        assertEquals(8, colors.size());
        assertFalse(colors.contains(0xFF64B5F6));
        assertNull(SpeakerLabels.of(0, NONE));
    }

    @Test
    public void peopleAreListedWithTheirSentences() {
        List<SpeakerLabels.Person> people = SpeakerLabels.people(
                Arrays.asList(0, 2, 1, 2, 3, 2), names(1, "An", 3, "An"));
        assertEquals(2, people.size());
        assertEquals("An", people.get(0).label.name);
        assertEquals(2, people.get(0).sentences);
        assertEquals("Người 2", people.get(1).label.name);
        assertEquals(3, people.get(1).sentences);
        assertTrue(SpeakerLabels.people(Arrays.asList(0, 0), NONE).isEmpty());
    }

    @Test
    public void everySavedLineIsLabelledAlsoForOnePerson() {
        List<String> out = new ArrayList<>();
        for (SpeakerLabels.Label l : SpeakerLabels.forLines(Arrays.asList(line(1, "a", 1),
                line(2, "b", 1), line(3, "c", 0), line(4, "d", 2)), names(2, "An"), "Chưa rõ ai")) {
            out.add(l.line / 60_000 + ":" + l.speaker + ":" + l.name);
        }
        assertEquals(Arrays.asList("1:1:Người 1", "2:1:Người 1", "3:0:Chưa rõ ai", "4:2:An"), out);
    }

    private static final ZoneId UTC = ZoneId.of("UTC");

    private static TranscriptStore.Line line(int minute, String text, int speaker) {
        return new TranscriptStore.Line(minute * 60_000L, text, speaker);
    }

    @Test
    public void sharedTextWithOnePersonLooksAsBefore() {
        assertEquals("Tên\n01/01/1970 00:00\n\n00:01  a\n00:02  b\n", TranscriptText.format("Tên", 0,
                Arrays.asList(line(1, "a", 1), line(2, "b", 1)), NONE, UTC));
    }

    @Test
    public void sharedTextNamesTheSpeakers() {
        assertEquals("Tên\n01/01/1970 00:00\n\nAn:\n00:01  a\n00:02  b\n\nNgười 2:\n00:03  c\n",
                TranscriptText.format("Tên", 0, Arrays.asList(line(1, "a", 1), line(2, "b", 1),
                        line(3, "c", 2)), names(1, "An"), UTC));
    }

    @Test
    public void fileNameIsSafeAndKeepsVietnamese() {
        assertEquals("19-12-2026 08-05.txt", ShareFileName.of("19/12/2026 08:05"));
        assertEquals("Gọi với Ấn Độ.txt", ShareFileName.of("Gọi với Ấn Độ"));
        assertEquals("a-b c d.txt", ShareFileName.of("a\\b*c?\"<>|\t\u0007d"));
        assertEquals("etc-passwd.txt", ShareFileName.of("..etc/passwd"));
        assertEquals("ten.txt", ShareFileName.of(" . ten. . "));
        assertEquals("atxt.exe.txt", ShareFileName.of("a\u202Etxt.exe").replace(" ", ""));
    }

    @Test
    public void fileNameIsNeverBlankOrTooLong() {
        assertEquals("Phu de.txt", ShareFileName.of(null));
        assertEquals("Phu de.txt", ShareFileName.of("  ...  "));
        assertEquals("Phu de.txt", ShareFileName.of("???"));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 100; i++) sb.append('ế');
        assertEquals(84, ShareFileName.of(sb.toString()).length()); // 80 + ".txt"
        // 79 letters, then an emoji of two chars that would be cut in half
        assertEquals(sb.substring(0, 79) + ".txt", ShareFileName.of(sb.substring(0, 79) + "😀x"));
    }
}
