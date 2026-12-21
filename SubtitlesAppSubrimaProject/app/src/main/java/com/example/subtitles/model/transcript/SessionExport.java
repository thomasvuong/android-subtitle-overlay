package com.example.subtitles.model.transcript;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;

/** Writes a saved session as files to hand on: its text, and a copy of its recording. */
public final class SessionExport {

    private static final int COPY_BUFFER_SIZE = 64 * 1024;

    /** What was written; {@code audio} is null when there is none. */
    public static final class Files {
        public final String title;
        public final String text;
        public final File textFile;
        public final File audio;

        Files(String title, String text, File textFile, File audio) {
            this.title = title;
            this.text = text;
            this.textFile = textFile;
            this.audio = audio;
        }
    }

    private SessionExport() {}

    /** The text every share and send uses. */
    public static String text(TranscriptStore store, TranscriptStore.Session session) {
        return TranscriptText.format(session.displayName(), session.startMillis,
                store.read(session.id), store.speakerNames(session.id), ZoneId.systemDefault());
    }

    /**
     * Writes the session into {@code dir} (created if needed).
     *
     * @return null when the session does not exist (any more)
     */
    public static Files write(TranscriptStore store, String id, File dir, boolean withAudio)
            throws IOException {
        TranscriptStore.Session session = store.get(id);
        if (session == null) return null;
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create " + dir);
        String title = session.displayName();
        String text = text(store, session);
        File textFile = writeText(dir, title, text);
        File recording = withAudio ? store.recording(id) : null;
        File audio = recording == null ? null : copyAudio(dir, title, recording);
        return new Files(title, text, textFile, audio);
    }

    public static File writeText(File dir, String title, String text) throws IOException {
        File file = new File(dir, ShareFileName.of(title));
        try (FileOutputStream out = new FileOutputStream(file)) {
            // The byte order mark makes older Windows programs show Vietnamese correctly
            out.write(("\uFEFF" + text).getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }

    public static String audioName(String title) {
        String name = ShareFileName.of(title);
        return name.endsWith(".txt") ? name.substring(0, name.length() - 4) + ".m4a" : name + ".m4a";
    }

    public static File copyAudio(File dir, String title, File source) throws IOException {
        File copy = new File(dir, audioName(title));
        try (FileInputStream in = new FileInputStream(source);
             FileOutputStream out = new FileOutputStream(copy)) {
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        }
        return copy;
    }

    /** Deletes a folder and what is in it; quiet when it is gone already. */
    public static void deleteDir(File dir) {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory()) deleteDir(f);
                else //noinspection ResultOfMethodCallIgnored
                    f.delete();
            }
        }
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
    }
}
