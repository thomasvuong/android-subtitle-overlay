package com.example.subtitles.model.transcription.speaker;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class VoiceBookTest {

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private File dir;
    private File file;

    @Before public void setUp() throws IOException {
        dir = tmp.newFolder("data");
        file = new File(dir, "voices.txt");
    }

    @Test public void survives_new_instance_vietnamese_name() throws Exception {
        VoiceBook vb = new VoiceBook(file, 2);
        vb.remember("Bố", "s1", new float[]{1f, 0f});
        VoiceBook vb2 = new VoiceBook(file, 2);
        assertEquals(1, vb2.names().size());
        assertEquals("Bố", vb2.names().get(0));
        assertTrue(vb2.has("Bố", "s1"));
    }

    @Test public void replace_same_session_keeps_place() throws Exception {
        VoiceBook vb = new VoiceBook(file, 2);
        vb.remember("A", "s1", new float[]{1f, 0f});
        vb.remember("B", "s1", new float[]{0f, 1f});
        vb.remember("A", "s1", new float[]{2f, 0f}); // replaces A/s1
        List<String> names = vb.names();
        assertEquals(2, names.size());
        assertEquals("A", names.get(0));
        assertTrue(vb.has("A", "s1"));
    }

    @Test public void sixth_session_drops_oldest() throws Exception {
        VoiceBook vb = new VoiceBook(file, 2);
        for (int i = 1; i <= 6; i++)
            vb.remember("X", "s" + i, new float[]{1f, 0f});
        assertFalse(vb.has("X", "s1")); // oldest dropped
        assertTrue(vb.has("X", "s2"));
        assertTrue(vb.has("X", "s6"));
        VoiceBook vb2 = new VoiceBook(file, 2);
        assertFalse(vb2.has("X", "s1"));
    }

    @Test public void forget_removes_person() throws Exception {
        VoiceBook vb = new VoiceBook(file, 2);
        vb.remember("A", "s1", new float[]{1f, 0f});
        vb.forget("A", "s1");
        assertTrue(vb.names().isEmpty());
        assertFalse(vb.has("A", "s1"));
    }

    @Test public void rename_merges_and_adds_same_session_sums() throws Exception {
        VoiceBook vb = new VoiceBook(file, 2);
        vb.remember("A", "s1", new float[]{1f, 0f});
        vb.remember("B", "s1", new float[]{0f, 1f});
        vb.remember("B", "s2", new float[]{1f, 1f});
        vb.rename("A", "B"); // same session s1: sums added
        List<String> names = vb.names();
        assertEquals(1, names.size());
        assertEquals("B", names.get(0));
        assertTrue(vb.has("B", "s1"));
        assertTrue(vb.has("B", "s2"));
        // verify the sum for s1 is (1,1): (1,0)+(0,1)
        List<KnownVoice> kv = vb.known();
        assertEquals(1, kv.size());
        assertEquals("B", kv.get(0).name);
        float[] v = kv.get(0).voice;
        assertEquals(Math.sqrt(0.5f), v[0], 0.001f);
        assertEquals(Math.sqrt(0.5f), v[1], 0.001f);
    }

    @Test public void blank_and_wrong_length_ignored() throws Exception {
        VoiceBook vb = new VoiceBook(file, 2);
        vb.remember("  ", "s1", new float[]{1f, 0f}); // blank name
        vb.remember("A", "s1", null);                  // null sum
        vb.remember("A", "s1", new float[]{1f});       // wrong length
        vb.remember("A", "s1", new float[]{0f, 0f});   // zero vector
        assertTrue(vb.names().isEmpty());
    }

    @Test public void malformed_line_skipped_others_stay() throws Exception {
        VoiceBook vb = new VoiceBook(file, 2);
        vb.remember("A", "s1", new float[]{1f, 0f});
        // manually append a malformed line (missing base64)
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        lines.add("B\ts2\tnotbase64!!!");
        Files.write(file.toPath(), lines, StandardCharsets.UTF_8);
        VoiceBook vb2 = new VoiceBook(file, 2);
        List<String> names = vb2.names();
        assertTrue(names.contains("A"));
        assertFalse(names.contains("B")); // malformed line skipped
    }

    @Test public void other_dim_treated_as_empty() throws Exception {
        VoiceBook vb = new VoiceBook(file, 3);
        vb.remember("A", "s1", new float[]{1f, 0f, 0f});
        VoiceBook vb2 = new VoiceBook(file, 2); // different dim
        assertTrue(vb2.names().isEmpty());
        assertFalse(vb2.has("A", "s1"));
    }

    @Test public void failed_write_throws_and_leaves_state() throws Exception {
        // parent path is a regular file -> can't create dir or write
        File parentFile = tmp.newFile("blocker");
        File bogus = new File(parentFile, "voices.txt");
        VoiceBook vb = new VoiceBook(bogus, 2);
        try {
            vb.remember("A", "s1", new float[]{1f, 0f});
            fail("expected IOException");
        } catch (IOException e) { /* expected */ }
        // names() unchanged (still empty, loaded state was empty)
        assertTrue(vb.names().isEmpty());
    }

    @Test public void clear_deletes_file() throws Exception {
        VoiceBook vb = new VoiceBook(file, 2);
        vb.remember("A", "s1", new float[]{1f, 0f});
        assertTrue(file.exists());
        vb.clear();
        assertFalse(file.exists());
        assertTrue(vb.names().isEmpty());
    }

    @Test public void known_unit_and_capped_30() throws Exception {
        VoiceBook vb = new VoiceBook(file, 2);
        // samples: (60,0) -> weight min(60,30)=30 ; (0,30) -> weight min(30,30)=30
        vb.remember("X", "s1", new float[]{60f, 0f});
        vb.remember("X", "s2", new float[]{0f, 30f});
        List<KnownVoice> kv = vb.known();
        assertEquals(1, kv.size());
        // normalise( (1,0)*30 + (0,1)*30 ) = normalise(30,30) = (0.7071, 0.7071)
        float expected = (float) (1.0 / Math.sqrt(2));
        assertEquals(expected, kv.get(0).voice[0], 0.001f);
        assertEquals(expected, kv.get(0).voice[1], 0.001f);
        // verify it's a unit vector
        float mag = (float) Math.sqrt(kv.get(0).voice[0] * kv.get(0).voice[0] + kv.get(0).voice[1] * kv.get(0).voice[1]);
        assertEquals(1f, mag, 0.001f);
    }

    @Test public void rename_keeps_place() throws Exception {
        VoiceBook vb = new VoiceBook(file, 2);
        vb.remember("A", "s1", new float[]{1f, 0f});
        vb.remember("B", "s1", new float[]{0f, 1f});
        vb.rename("A", "C");
        assertEquals(java.util.Arrays.asList("C", "B"), vb.names());
    }

    @Test public void voices_of_the_older_kind_are_ignored_and_replaced() throws Exception {
        new VoiceBook(file, 2).remember("A", "s1", new float[]{1f, 0f});
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        assertEquals("voices-v2\t2", lines.get(0));
        lines.set(0, "voices-v1\t2");
        Files.write(file.toPath(), lines, StandardCharsets.UTF_8);
        VoiceBook vb = new VoiceBook(file, 2);
        assertTrue(vb.names().isEmpty());
        vb.remember("B", "s2", new float[]{0f, 1f});
        assertEquals(java.util.Arrays.asList("B"), new VoiceBook(file, 2).names());
    }
}
