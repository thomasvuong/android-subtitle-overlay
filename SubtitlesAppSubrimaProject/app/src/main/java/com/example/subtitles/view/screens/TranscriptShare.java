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
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.concurrent.Executor;

/** Sends a saved session to another app, as a .txt file or as plain text. */
final class TranscriptShare {

    private static final String TAG = "TranscriptShare";
    // Larger texts risk TransactionTooLargeException in the share intent (~1 MB binder limit).
    private static final int MAX_SHARE_CHARS = 200_000;
    /** Must match res/xml/shared_files.xml. */
    private static final String SHARED_DIR = "shared";

    private TranscriptShare() {}

    /** Asks how to send the session; reading and writing happen on {@code io}. */
    static void show(Activity activity, TranscriptStore store, TranscriptStore.Session session,
                     Executor io) {
        String[] choices = {activity.getString(R.string.share_as_file),
                activity.getString(R.string.share_as_text)};
        new AlertDialog.Builder(activity)
                .setTitle(R.string.saved_share_chooser)
                .setItems(choices, (d, which) ->
                        io.execute(() -> prepare(activity, store, session.id, which == 0)))
                .setNegativeButton(R.string.saved_cancel, null)
                .show();
    }

    private static void prepare(Activity activity, TranscriptStore store, String id, boolean asFile) {
        try {
            TranscriptStore.Session session = store.get(id); // names may have changed since
            if (session == null) {
                toast(activity, R.string.saved_not_found);
                return;
            }
            String title = session.displayName();
            String text = TranscriptText.format(title, session.startMillis, store.read(id),
                    store.speakerNames(id), ZoneId.systemDefault());
            if (!asFile && text.length() > MAX_SHARE_CHARS) {
                toast(activity, R.string.share_text_too_long);
                return;
            }
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, title);
            if (asFile) attach(activity, send, writeFile(activity, title, text));
            else send.putExtra(Intent.EXTRA_TEXT, text);
            activity.runOnUiThread(() -> start(activity, send));
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Sharing failed", e);
            toast(activity, R.string.saved_share_failed);
        }
    }

    private static void attach(Activity activity, Intent send, File file) {
        Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".files", file);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.setClipData(ClipData.newRawUri(file.getName(), uri)); // carries the read permission
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    private static File writeFile(Activity activity, String title, String text) throws IOException {
        File dir = new File(activity.getCacheDir(), SHARED_DIR);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create " + dir);
        File[] old = dir.listFiles();
        if (old != null) {
            for (File f : old) {
                if (!f.delete()) Log.w(TAG, "Old shared file not deleted");
            }
        }
        File file = new File(dir, ShareFileName.of(title));
        try (FileOutputStream out = new FileOutputStream(file)) {
            // The byte order mark makes older Windows programs show Vietnamese correctly
            out.write(("\uFEFF" + text).getBytes(StandardCharsets.UTF_8));
        }
        return file;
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
