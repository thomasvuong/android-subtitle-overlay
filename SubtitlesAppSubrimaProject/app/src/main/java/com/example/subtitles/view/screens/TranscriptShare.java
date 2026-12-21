package com.example.subtitles.view.screens;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import com.example.subtitles.R;
import com.example.subtitles.model.transcript.ShareFileName;
import com.example.subtitles.model.transcript.TranscriptStore;
import com.example.subtitles.model.transcript.TranscriptText;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.concurrent.Executor;

/**
 * Sends a saved session to another app: as a .txt file, as plain text, its voice recording, or
 * both.
 */
final class TranscriptShare {

    private static final String TAG = "TranscriptShare";
    // Larger texts risk TransactionTooLargeException in the share intent (~1 MB binder limit).
    private static final int MAX_SHARE_CHARS = 200_000;
    /** Must match res/xml/shared_files.xml. */
    private static final String SHARED_DIR = "shared";
    private static final int COPY_BUFFER_SIZE = 64 * 1024;
    private static final String AUTHORITY_SUFFIX = ".files";

    private static final int KIND_FILE = 0;
    private static final int KIND_TEXT = 1;
    private static final int KIND_AUDIO = 2;
    private static final int KIND_ALL = 3;

    private TranscriptShare() {}

    /** Asks how to send the session; reading and writing happen on {@code io}. */
    static void show(Activity activity, TranscriptStore store, TranscriptStore.Session session,
                     Executor io) {
        boolean hasRecording = store.recording(session.id) != null;
        String[] choices = hasRecording
                ? new String[]{activity.getString(R.string.share_as_file),
                        activity.getString(R.string.share_as_text),
                        activity.getString(R.string.share_audio),
                        activity.getString(R.string.share_all)}
                : new String[]{activity.getString(R.string.share_as_file),
                        activity.getString(R.string.share_as_text)};
        new AlertDialog.Builder(activity)
                .setTitle(R.string.saved_share_chooser)
                .setItems(choices, (d, which) ->
                        io.execute(() -> prepare(activity, store, session.id, which)))
                .setNegativeButton(R.string.saved_cancel, null)
                .show();
    }

    private static void prepare(Activity activity, TranscriptStore store, String id, int kind) {
        try {
            TranscriptStore.Session session = store.get(id); // names may have changed since
            File recording = kind >= KIND_AUDIO ? store.recording(id) : null;
            if (session == null || (kind >= KIND_AUDIO && recording == null)) {
                toast(activity, R.string.saved_not_found);
                return;
            }
            Intent send = kind >= KIND_AUDIO
                    ? withRecording(activity, store, session, recording, kind == KIND_ALL)
                    : withText(activity, store, session, kind == KIND_FILE);
            if (send != null) activity.runOnUiThread(() -> start(activity, send));
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Sharing failed", e);
            toast(activity, R.string.saved_share_failed);
        }
    }

    /** Null when the text is too long to send as text. */
    private static Intent withText(Activity activity, TranscriptStore store,
                                   TranscriptStore.Session session, boolean asFile) throws IOException {
        String title = session.displayName();
        String text = text(store, session);
        if (!asFile && text.length() > MAX_SHARE_CHARS) {
            toast(activity, R.string.share_text_too_long);
            return null;
        }
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, title);
        if (asFile) attach(activity, send, writeFile(sharedDir(activity), title, text));
        else send.putExtra(Intent.EXTRA_TEXT, text);
        return send;
    }

    private static Intent withRecording(Activity activity, TranscriptStore store,
                                        TranscriptStore.Session session, File recording,
                                        boolean withText) throws IOException {
        String title = session.displayName();
        File dir = sharedDir(activity);
        File audio = copyAudio(dir, title, recording);
        if (!withText) {
            Intent send = new Intent(Intent.ACTION_SEND).setType("audio/mp4")
                    .putExtra(Intent.EXTRA_SUBJECT, title);
            attach(activity, send, audio);
            return send;
        }
        Uri textUri = uri(activity, writeFile(dir, title, text(store, session)));
        Uri audioUri = uri(activity, audio);
        ArrayList<Uri> uris = new ArrayList<>();
        uris.add(textUri);
        uris.add(audioUri);
        ClipData clip = ClipData.newRawUri(title, textUri); // carries the read permission
        clip.addItem(new ClipData.Item(audioUri));
        Intent send = new Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
                .putExtra(Intent.EXTRA_SUBJECT, title)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        send.setClipData(clip);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return send;
    }

    private static String text(TranscriptStore store, TranscriptStore.Session session) {
        return TranscriptText.format(session.displayName(), session.startMillis,
                store.read(session.id), store.speakerNames(session.id), ZoneId.systemDefault());
    }

    private static Uri uri(Activity activity, File file) {
        return FileProvider.getUriForFile(activity, activity.getPackageName() + AUTHORITY_SUFFIX, file);
    }

    private static void attach(Activity activity, Intent send, File file) {
        Uri uri = uri(activity, file);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.setClipData(ClipData.newRawUri(file.getName(), uri)); // carries the read permission
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    /** The folder other apps may read; emptied once per share. */
    private static File sharedDir(Activity activity) throws IOException {
        File dir = new File(activity.getCacheDir(), SHARED_DIR);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create " + dir);
        File[] old = dir.listFiles();
        if (old != null) {
            for (File f : old) {
                if (!f.delete()) Log.w(TAG, "Old shared file not deleted");
            }
        }
        return dir;
    }

    private static File writeFile(File dir, String title, String text) throws IOException {
        File file = new File(dir, ShareFileName.of(title));
        try (FileOutputStream out = new FileOutputStream(file)) {
            // The byte order mark makes older Windows programs show Vietnamese correctly
            out.write(("\uFEFF" + text).getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }

    private static File copyAudio(File dir, String title, File source) throws IOException {
        String name = ShareFileName.of(title);
        name = name.endsWith(".txt") ? name.substring(0, name.length() - 4) + ".m4a" : name + ".m4a";
        File copy = new File(dir, name);
        try (FileInputStream in = new FileInputStream(source);
             FileOutputStream out = new FileOutputStream(copy)) {
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        }
        return copy;
    }

    private static void start(Activity activity, Intent send) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        try {
            activity.startActivity(
                    Intent.createChooser(send, activity.getString(R.string.saved_share_chooser)));
        } catch (RuntimeException e) {
            Log.e(TAG, "Share sheet failed", e);
            toast(activity, R.string.saved_share_failed);
        }
    }

    private static void toast(Activity activity, int text) {
        activity.runOnUiThread(() -> Toast.makeText(activity, text, Toast.LENGTH_LONG).show());
    }
}
