package com.example.subtitles.model.transcript;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

public class TranscriptStoreTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File dir;
    private TranscriptStore store;

    @Before
    public void setUp() {
        dir = new File(tmp.getRoot(), "transcripts");
        store = new TranscriptStore(dir, ZONE);
    }

    private static long at(int y, int mo, int d, int h, int mi, int s) {
        return ZonedDateTime.of(y, mo, d, h, mi, s, 0, ZONE).toInstant().toEpochMilli();
    }

    @Test
    public void roundTripKeepsVietnameseText() throws Exception {
        long start = at(2026, 12, 19, 8, 5, 9);
        String id = store.create(start);
        assertEquals("2026-12-19_08-05-09", id);
        store.append(id, start + 1000, "Xin chào, tôi là Nguyễn Văn An");
        store.append(id, start + 5000, "Hôm nay trời đẹp quá");

        List<TranscriptStore.Line> lines = store.read(id);
        assertEquals(2, lines.size());
        assertEquals(start + 1000, lines.get(0).millis);
        assertEquals("Xin chào, tôi là Nguyễn Văn An", lines.get(0).text);
        assertEquals("Hôm nay trời đẹp quá", lines.get(1).text);

        TranscriptStore.Session s = store.get(id);
        assertEquals(2, s.lineCount);
        assertEquals("Xin chào, tôi là Nguyễn Văn An", s.preview);
        assertEquals(start, s.startMillis);
        assertNull(s.customName);
        assertEquals("19/12/2026 08:05", s.displayName());
    }

    @Test
    public void sameSecondGetsNumberedSuffix() throws Exception {
        long start = at(2026, 12, 19, 8, 5, 9);
        assertEquals("2026-12-19_08-05-09", store.create(start));
        assertEquals("2026-12-19_08-05-09-2", store.create(start));
        assertEquals("2026-12-19_08-05-09-3", store.create(start));
        assertEquals(start, store.get("2026-12-19_08-05-09-3").startMillis);
    }

    @Test
    public void newlinesAndTabsInTextBecomeSpaces() throws Exception {
        String id = store.create(at(2026, 12, 19, 8, 0, 0));
        store.append(id, 42L, "một\nhai\tba\r\nbốn");
        String raw = new String(Files.readAllBytes(new File(dir, id + ".txt").toPath()),
                StandardCharsets.UTF_8);
        assertEquals("42\tmột hai ba  bốn\n", raw);
        assertEquals(1, store.read(id).size());
    }

    @Test
    public void renameTrimsAndBlankRestoresDateName() throws Exception {
        String id = store.create(at(2026, 12, 19, 8, 5, 9));
        store.rename(id, "  Gọi với An\nlúc sáng ");
        assertEquals("Gọi với An lúc sáng", store.get(id).customName);
        assertEquals("Gọi với An lúc sáng", store.get(id).displayName());

        store.rename(id, "   ");
        assertNull(store.get(id).customName);
        assertEquals("19/12/2026 08:05", store.get(id).displayName());
        assertFalse(new File(dir, id + ".name").exists());
    }

    @Test
    public void renameIsLimitedTo80Characters() throws Exception {
        String id = store.create(at(2026, 12, 19, 8, 5, 9));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 100; i++) sb.append('ế');
        store.rename(id, sb.toString());
        assertEquals(80, store.get(id).customName.length());
    }

    @Test
    public void deleteRemovesBothFiles() throws Exception {
        String id = store.create(at(2026, 12, 19, 8, 5, 9));
        store.append(id, 1L, "a");
        store.rename(id, "Tên");
        store.delete(id);
        assertFalse(new File(dir, id + ".txt").exists());
        assertFalse(new File(dir, id + ".name").exists());
        assertNull(store.get(id));
        assertTrue(store.list().isEmpty());
    }

    @Test
    public void listIsNewestFirst() throws Exception {
        String a = store.create(at(2026, 12, 17, 10, 0, 0));
        String c = store.create(at(2026, 12, 19, 7, 0, 0));
        String b = store.create(at(2026, 12, 18, 23, 59, 59));
        List<TranscriptStore.Session> list = store.list();
        assertEquals(3, list.size());
        assertEquals(c, list.get(0).id);
        assertEquals(b, list.get(1).id);
        assertEquals(a, list.get(2).id);
    }

    @Test
    public void malformedLinesAreSkipped() throws Exception {
        String id = store.create(at(2026, 12, 19, 8, 5, 9));
        String raw = "garbage\nabc\tnotanumber\n123\t\n\t77\n5\tgood\n\n9\tfine too\n";
        Files.write(new File(dir, id + ".txt").toPath(), raw.getBytes(StandardCharsets.UTF_8));
        List<TranscriptStore.Line> lines = store.read(id);
        assertEquals(2, lines.size());
        assertEquals("good", lines.get(0).text);
        assertEquals(9L, lines.get(1).millis);
        assertEquals(2, store.get(id).lineCount);
    }

    @Test
    public void badIdsAreRejected() throws Exception {
        String[] bad = {"../evil", "", "2026-12-19_08-05-09/../../x", "2026-12-19_08-05-09.txt",
                "abc", "2026-12-19_08-05-09-"};
        for (String id : bad) {
            try {
                store.read(id);
                fail("accepted: " + id);
            } catch (IllegalArgumentException expected) {
                // ok
            }
            try {
                store.append(id, 1L, "x");
                fail("accepted: " + id);
            } catch (IllegalArgumentException expected) {
                // ok
            }
        }
        try {
            store.delete(null);
            fail();
        } catch (IllegalArgumentException expected) {
            // ok
        }
        assertNotNull(store.create(at(2026, 12, 19, 8, 5, 9)));
    }

    @Test
    public void dayLabelUsesCalendarDays() {
        long now = at(2026, 12, 19, 0, 1, 0);
        assertEquals("Hôm nay", TranscriptStore.dayLabel(at(2026, 12, 19, 0, 0, 30), now, ZONE));
        assertEquals("Hôm qua", TranscriptStore.dayLabel(at(2026, 12, 18, 23, 59, 0), now, ZONE));
        assertEquals("Hôm qua", TranscriptStore.dayLabel(at(2026, 12, 18, 0, 0, 1),
                at(2026, 12, 19, 23, 59, 0), ZONE));
        assertEquals("Thứ Năm, 17/12/2026", TranscriptStore.dayLabel(at(2026, 12, 17, 10, 0, 0), now, ZONE));
        assertEquals("Thứ Hai, 14/12/2026", TranscriptStore.dayLabel(at(2026, 12, 14, 10, 0, 0), now, ZONE));
        assertEquals("Chủ Nhật, 20/12/2026",
                TranscriptStore.dayLabel(at(2026, 12, 20, 9, 0, 0), at(2026, 12, 25, 9, 0, 0), ZONE));
        assertEquals("Thứ Bảy, 19/12/2026",
                TranscriptStore.dayLabel(at(2026, 12, 19, 9, 0, 0), at(2026, 12, 25, 9, 0, 0), ZONE));
    }

    private static List<String> texts(List<TranscriptStore.Line> lines) {
        List<String> out = new java.util.ArrayList<>();
        for (TranscriptStore.Line l : lines) out.add(l.text);
        return out;
    }

    private String fiveLines(long t) throws Exception {
        String id = store.create(t);
        for (int i = 0; i < 5; i++) store.append(id, t + i, "câu " + i);
        return id;
    }

    @Test
    public void replaceTailKeepsOlderAndNewerLinesAndTimes() throws Exception {
        long t = at(2026, 12, 19, 8, 0, 0);
        String id = fiveLines(t);
        // the screen shows lines 1..3, line 4 arrived while editing, line 0 was cleared earlier
        store.replaceTail(id, java.util.Arrays.asList("câu 1", "câu 2", "câu 3"), 1,
                java.util.Arrays.asList("câu 1", "đã sửa", "câu 3"));
        List<TranscriptStore.Line> lines = store.read(id);
        assertEquals(java.util.Arrays.asList("câu 0", "câu 1", "đã sửa", "câu 3", "câu 4"), texts(lines));
        for (int i = 0; i < 5; i++) assertEquals(t + i, lines.get(i).millis);
    }

    @Test
    public void replaceTailCanDeleteAndAddLines() throws Exception {
        long t = at(2026, 12, 19, 8, 0, 0);
        String id = fiveLines(t);
        store.replaceTail(id, java.util.Arrays.asList("câu 3", "câu 4"), 0,
                java.util.Arrays.asList("câu 4"));
        List<TranscriptStore.Line> lines = store.read(id);
        assertEquals(java.util.Arrays.asList("câu 0", "câu 1", "câu 2", "câu 4"), texts(lines));
        assertEquals(t + 4, lines.get(3).millis);
        store.replaceTail(id, java.util.Arrays.asList("câu 4"), 0,
                java.util.Arrays.asList("câu 4", "thêm\ttab"));
        assertEquals(java.util.Arrays.asList("câu 0", "câu 1", "câu 2", "câu 4", "thêm tab"),
                texts(store.read(id)));
        store.replaceTail(id, java.util.Arrays.asList("câu 4", "thêm tab"), 0,
                java.util.Collections.<String>emptyList());
        assertEquals(3, store.read(id).size());
        assertEquals(1, store.list().size());
    }

    @Test
    public void replaceTailRefusesWhenFileDiffers() throws Exception {
        String id = fiveLines(at(2026, 12, 19, 8, 0, 0));
        try {
            store.replaceTail(id, java.util.Arrays.asList("khác"), 0, java.util.Arrays.asList("x"));
            fail("expected IOException");
        } catch (java.io.IOException expected) {
            assertEquals(5, store.read(id).size());
            assertEquals("câu 4", store.read(id).get(4).text);
        }
    }

}
