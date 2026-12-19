package com.example.subtitles.model.transcription.speaker;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.Map;

public class LineVoicesTest {

    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File file;
    private LineVoices lines;

    @Before
    public void setUp() {
        file = new File(tmp.getRoot(), "t/s.voices");
        lines = new LineVoices(file, 2);
    }

    private static Map<Long, VoiceSum> row(long key, float x, float y, float sec) {
        return Collections.singletonMap(key, VoiceSum.of(new float[]{x, y}, sec));
    }

    @Test
    public void rowsAreAddedUnderOneHeader() throws Exception {
        assertTrue(lines.read().isEmpty());
        lines.append(Collections.emptyMap());
        assertTrue(!file.exists());
        lines.append(row(5, 1, 2, 1.5f));
        lines.append(row(9, 3, 0, 4f));
        assertEquals(3, Files.readAllLines(file.toPath()).size());
        assertEquals("lines-v1\t2", Files.readAllLines(file.toPath()).get(0));
        Map<Long, VoiceSum> read = lines.read();
        assertEquals("[5, 9]", read.keySet().toString());
        assertArrayEquals(new float[]{1, 2}, read.get(5L).sum(), 0f);
        assertEquals(1.5f, read.get(5L).seconds(), 0f);
    }

    @Test
    public void damagedRowsAndOtherFormatsAreIgnored() throws Exception {
        lines.append(row(5, 1, 2, 1f));
        Files.write(file.toPath(), "x\t1\tAAAA\n7\t1\t%%%\n8\t2".getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.APPEND);
        assertEquals("[5]", lines.read().keySet().toString());
        assertTrue(new LineVoices(file, 3).read().isEmpty());
        Files.write(file.toPath(), "voices-v1\t2\n1\t-\tAACAPwAAAAA\n".getBytes(StandardCharsets.UTF_8));
        assertTrue(lines.read().isEmpty());
    }
}
