package com.example.subtitles.model.transcript;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZoneId;

public class SessionExportTest {

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void writesTextWithBomAndCopiesRecording() throws Exception {
        TranscriptStore store = new TranscriptStore(new File(tmp.getRoot(), "t"),
                ZoneId.of("Asia/Ho_Chi_Minh"));
        String id = store.create(1_766_324_640_000L);
        store.append(id, 1_766_324_641_000L, "Xin chào");
        File rec = new File(new File(tmp.getRoot(), "t"), id + ".m4a");
        try (FileOutputStream out = new FileOutputStream(rec)) {
            out.write(new byte[]{1, 2, 3});
        }
        File dir = new File(tmp.getRoot(), "send/s-1");
        SessionExport.Files f = SessionExport.write(store, id, dir, true);
        assertTrue(f.textFile.getName().endsWith(".txt"));
        String text = new String(Files.readAllBytes(f.textFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(text.startsWith("\uFEFF"));
        assertTrue(text.contains("Xin chào"));
        assertEquals(f.text, text.substring(1));
        assertEquals(f.textFile.getName().replace(".txt", ".m4a"), f.audio.getName());
        assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(f.audio.toPath()));

        File dir2 = new File(tmp.getRoot(), "send/s-2");
        assertNull(SessionExport.write(store, id, dir2, false).audio);
        assertNull(SessionExport.write(store, "2020-01-01_00-00-00", dir2, true));

        SessionExport.deleteDir(dir);
        assertFalse(dir.exists());
    }
}
