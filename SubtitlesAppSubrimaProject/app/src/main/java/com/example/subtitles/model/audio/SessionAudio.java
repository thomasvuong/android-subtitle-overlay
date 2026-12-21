package com.example.subtitles.model.audio;

import java.io.File;
import java.io.IOException;

/**
 * Keeps the voice recording of one transcript session. The audio goes into a partial file while
 * the session runs and gets the session's id as its name when the session ends.
 * Pure Java so it is unit-testable without Android framework classes.
 */
public final class SessionAudio {

    /** Writes compressed audio to one file. */
    public interface Encoder {
        /** Appends {@code length} samples from {@code pcm}. */
        void write(short[] pcm, int length) throws IOException;

        /** Finishes the file; it is complete and playable after this. */
        void close() throws IOException;
    }

    /** Opens an {@link Encoder} that writes into {@code file}. */
    public interface EncoderFactory {
        Encoder open(File file) throws IOException;
    }

    /** Receives problems that stop or spoil a recording. */
    public interface Errors {
        void onError(String what, Exception e);
    }

    public static final String EXTENSION = ".m4a";

    private static final String PARTIAL_PREFIX = "rec-";
    private static final String PARTIAL_SUFFIX = ".part.m4a";

    private final File dir;
    private final EncoderFactory factory;
    private final Errors errors;

    private File partialFile;
    private Encoder encoder;

    public SessionAudio(File dir, EncoderFactory factory, Errors errors) {
        this.dir = dir;
        this.factory = factory;
        this.errors = errors;
    }

    /** Begins a new recording; a running one is dropped first, as by {@code end(null)}. */
    public synchronized void start(long startMillis) {
        end(null);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            errors.onError("cannot create the folder", new IOException(dir.toString()));
            return;
        }
        File file = new File(dir, PARTIAL_PREFIX + startMillis + PARTIAL_SUFFIX);
        try {
            encoder = factory.open(file);
            partialFile = file;
        } catch (IOException | RuntimeException e) {
            errors.onError("cannot start recording", e);
            deleteQuietly(file);
        }
    }

    /**
     * Adds samples to the running recording; nothing happens when none runs. A failed write is
     * reported once and ends the recording without a file.
     */
    public synchronized void accept(short[] pcm, int length) {
        if (encoder == null) return;
        try {
            encoder.write(pcm, length);
        } catch (IOException | RuntimeException e) {
            errors.onError("recording stopped", e);
            Encoder failed = encoder;
            File file = partialFile;
            encoder = null;
            partialFile = null;
            closeQuietly(failed);
            deleteQuietly(file);
        }
    }

    /**
     * Ends the running recording. With an id the file becomes {@code id + ".m4a"}, replacing an
     * older one; without one it is deleted. Never throws.
     */
    public synchronized void end(String id) {
        if (encoder == null) return;
        Encoder done = encoder;
        File file = partialFile;
        encoder = null;
        partialFile = null;
        try {
            done.close();
        } catch (IOException | RuntimeException e) {
            errors.onError("cannot finish the recording", e);
            deleteQuietly(file);
            return;
        }
        if (id == null || id.isEmpty()) {
            deleteQuietly(file);
            return;
        }
        File target = fileOf(dir, id);
        if (target.exists() && !target.delete()) {
            errors.onError("cannot replace the recording", new IOException(target.toString()));
        }
        if (!file.renameTo(target)) {
            errors.onError("cannot name the recording", new IOException(file + " -> " + target));
            deleteQuietly(file);
        }
    }

    public synchronized boolean isRecording() {
        return encoder != null;
    }

    /** The recording of a saved session. */
    public static File fileOf(File dir, String id) {
        return new File(dir, id + EXTENSION);
    }

    /** Deletes partial files left by a crash; call at app start, before any recording. */
    public static void deleteLeftovers(File dir) {
        String[] names = dir == null ? null : dir.list();
        if (names == null) return;
        for (String name : names) {
            if (name.startsWith(PARTIAL_PREFIX) && name.endsWith(PARTIAL_SUFFIX)) {
                deleteQuietly(new File(dir, name));
            }
        }
    }

    private static void closeQuietly(Encoder e) {
        try {
            e.close();
        } catch (IOException | RuntimeException ignored) {
            // already reported by the caller
        }
    }

    private static void deleteQuietly(File f) {
        if (f != null && f.exists() && !f.delete()) f.deleteOnExit();
    }
}
