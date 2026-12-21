package com.example.subtitles.model.audio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

public class SessionAudioTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final List<String> errors = new ArrayList<>();
    private final FakeEncoder encoder = new FakeEncoder();
    private final short[] pcm = new short[160];
    private File dir;
    private SessionAudio audio;

    @Before
    public void setUp() throws IOException {
        dir = folder.newFolder("transcripts");
        audio = new SessionAudio(dir, encoder::open, (what, e) -> errors.add(what));
    }

    @Test
    public void savedUnderSessionId() throws IOException {
        audio.start(1);
        audio.accept(pcm, 160);
        audio.accept(pcm, 160);
        audio.end("abc");

        assertEquals("320", read(SessionAudio.fileOf(dir, "abc")));
        assertEquals(1, names().size());
        assertTrue(errors.isEmpty());
        assertFalse(audio.isRecording());
    }

    @Test
    public void droppedWithoutId() {
        audio.start(1);
        audio.accept(pcm, 160);
        audio.end(null);
        assertTrue(names().isEmpty());
    }

    @Test
    public void droppedWithEmptyId() {
        audio.start(1);
        audio.accept(pcm, 160);
        audio.end("");
        assertTrue(names().isEmpty());
    }

    @Test
    public void writeFailureStopsAndLeavesNothing() {
        audio.start(1);
        encoder.failWrite = true;
        audio.accept(pcm, 160);
        assertEquals(1, errors.size());
        assertFalse(audio.isRecording());
        assertTrue(names().isEmpty());

        audio.accept(pcm, 160);
        audio.end("x");
        assertEquals(1, errors.size());
        assertTrue(names().isEmpty());
    }

    @Test
    public void closeFailureLeavesNothing() {
        audio.start(1);
        encoder.failClose = true;
        audio.end("x");
        assertEquals(1, errors.size());
        assertTrue(names().isEmpty());
    }

    @Test
    public void startWhileRecordingDropsTheFirst() {
        audio.start(1);
        audio.accept(pcm, 160);
        audio.start(2);
        audio.accept(pcm, 160);
        audio.end("b");
        assertEquals(List.of("b.m4a"), names());
    }

    @Test
    public void replacesOlderRecording() throws IOException {
        try (FileOutputStream out = new FileOutputStream(SessionAudio.fileOf(dir, "b"))) {
            out.write("old".getBytes(StandardCharsets.UTF_8));
        }
        audio.start(1);
        audio.accept(pcm, 160);
        audio.end("b");
        assertEquals("160", read(SessionAudio.fileOf(dir, "b")));
    }

    @Test
    public void deleteLeftoversKeepsOthers() throws IOException {
        assertTrue(new File(dir, "rec-5.part.m4a").createNewFile());
        assertTrue(new File(dir, "keep.m4a").createNewFile());
        assertTrue(new File(dir, "rec-5.txt").createNewFile());
        SessionAudio.deleteLeftovers(dir);
        assertEquals(List.of("keep.m4a", "rec-5.txt"), names());
    }

    @Test
    public void factoryFailureReported() {
        SessionAudio failing = new SessionAudio(dir, file -> {
            throw new IOException("no encoder");
        }, (what, e) -> errors.add(what));
        failing.start(1);
        failing.accept(pcm, 160);
        assertEquals(1, errors.size());
        assertFalse(failing.isRecording());
        assertTrue(names().isEmpty());
    }

    @Test
    public void acceptWithoutStartDoesNothing() {
        audio.accept(pcm, 160);
        audio.end("x");
        assertTrue(names().isEmpty());
        assertTrue(errors.isEmpty());
    }

    private List<String> names() {
        String[] names = dir.list();
        List<String> sorted = new ArrayList<>(names == null ? List.of() : List.of(names));
        sorted.sort(null);
        return sorted;
    }

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    /** Writes the number of samples it got, so a test can tell which recording a file holds. */
    private static final class FakeEncoder {
        boolean failWrite;
        boolean failClose;

        SessionAudio.Encoder open(File file) throws IOException {
            new FileOutputStream(file).close();
            return new SessionAudio.Encoder() {
                private int samples;

                @Override
                public void write(short[] pcm, int length) throws IOException {
                    if (failWrite) throw new IOException("write");
                    samples += length;
                }

                @Override
                public void close() throws IOException {
                    if (failClose) throw new IOException("close");
                    try (FileWriter w = new FileWriter(file)) {
                        w.write(String.valueOf(samples));
                    }
                }
            };
        }
    }
}
