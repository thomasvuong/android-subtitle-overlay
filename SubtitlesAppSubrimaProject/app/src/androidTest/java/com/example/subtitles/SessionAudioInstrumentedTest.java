package com.example.subtitles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.subtitles.model.audio.AacFileEncoder;
import com.example.subtitles.model.audio.SessionAudio;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Records a 16 kHz talk (pushed as recording-test.wav into the app's external files folder) the
 * way the app does, in 100 ms pieces, and checks the file the phone's own encoder made.
 */
@RunWith(AndroidJUnit4.class)
public class SessionAudioInstrumentedTest {

    private static final int RATE = 16000;
    private static final int CHUNK = RATE / 10;

    @Test
    public void recordsTheWholeTalkAsAac() throws Exception {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File folder = ctx.getExternalFilesDir(null);
        short[] pcm = readWav(new File(folder, "recording-test.wav"));
        File dir = new File(folder, "recording-test");
        List<String> errors = new ArrayList<>();
        SessionAudio audio = new SessionAudio(dir, f -> new AacFileEncoder(f, RATE),
                (what, e) -> errors.add(what + ": " + e));

        long started = System.nanoTime();
        audio.start(1);
        for (int at = 0; at < pcm.length; at += CHUNK) {
            short[] piece = new short[CHUNK];
            int n = Math.min(CHUNK, pcm.length - at);
            System.arraycopy(pcm, at, piece, 0, n);
            audio.accept(piece, n);
        }
        audio.end("talk");
        double seconds = (System.nanoTime() - started) / 1e9;

        assertTrue(errors.toString(), errors.isEmpty());
        File file = SessionAudio.fileOf(dir, "talk");
        assertTrue(file.isFile());
        MediaExtractor extractor = new MediaExtractor();
        extractor.setDataSource(file.getPath());
        assertEquals(1, extractor.getTrackCount());
        MediaFormat format = extractor.getTrackFormat(0);
        assertEquals(MediaFormat.MIMETYPE_AUDIO_AAC, format.getString(MediaFormat.KEY_MIME));
        double expected = pcm.length / (double) RATE;
        double got = format.getLong(MediaFormat.KEY_DURATION) / 1e6;
        extractor.release();
        assertEquals(expected, got, 0.3);
        double kbitPerSecond = file.length() * 8 / 1000.0 / expected;
        assertTrue("bit rate " + kbitPerSecond, kbitPerSecond > 20 && kbitPerSecond < 45);
        // Encoding must keep up with the microphone with plenty to spare.
        assertTrue("took " + seconds + " s for " + expected + " s", seconds < expected / 4);
        android.util.Log.i("SessionAudioTest", "duration " + got + " s, " + kbitPerSecond
                + " kbit/s, encoded in " + seconds + " s");
    }

    /** Samples of a 16-bit mono WAV file, whatever chunks come before its data. */
    private static short[] readWav(File wav) throws Exception {
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(wav.toPath())).order(ByteOrder.LITTLE_ENDIAN);
        b.position(12);
        while (b.remaining() >= 8) {
            byte[] id = new byte[4];
            b.get(id);
            int size = b.getInt();
            if ("data".equals(new String(id, "US-ASCII"))) {
                short[] out = new short[size / 2];
                b.asShortBuffer().get(out);
                return out;
            }
            b.position(b.position() + size + (size & 1));
        }
        throw new IllegalArgumentException("no data in " + wav);
    }
}
