package com.example.subtitles.view.screens;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.example.subtitles.R;
import com.example.subtitles.model.send.SendSessionWorker;
import com.example.subtitles.model.send.SendSettings;
import com.example.subtitles.model.transcript.SessionExport;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;

/**
 * Opened from the "not sent" notification: fills in an e-mail with the session (recipient,
 * subject, text, files) and lets the user pick the mail app. Shows nothing itself.
 */
public class SendFallbackActivity extends Activity {

    private static final String TAG = "SendFallback";
    public static final String EXTRA_NOTIFICATION = "notification";
    /** Long texts risk TransactionTooLargeException; the whole text is attached anyway. */
    static final int MAX_TEXT_CHARS = 100 * 1024;
    private static final String AUTHORITY_SUFFIX = ".files";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String sessionId = getIntent().getStringExtra(SendSessionWorker.KEY_SESSION);
        String uploadId = getIntent().getStringExtra(SendSessionWorker.KEY_UPLOAD);
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.cancel(getIntent().getIntExtra(EXTRA_NOTIFICATION, 0));
        }
        if (sessionId != null && uploadId != null) open(sessionId, uploadId);
        finish();
    }

    private void open(String sessionId, String uploadId) {
        try {
            SendSettings settings = new SendSettings(this);
            File dir = SendSessionWorker.folder(this, uploadId);
            SessionExport.deleteDir(dir); // written afresh: names may have changed
            SessionExport.Files files = SessionExport.write(SendSessionWorker.store(this),
                    sessionId, dir, settings.sendAudio());
            if (files == null) {
                Toast.makeText(this, R.string.saved_not_found, Toast.LENGTH_LONG).show();
                return;
            }
            startActivity(Intent.createChooser(mail(settings.fallbackMail(), files),
                    getString(R.string.send_mail_chooser)));
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Cannot prepare the e-mail", e);
            Toast.makeText(this, R.string.saved_share_failed, Toast.LENGTH_LONG).show();
        }
    }

    private Intent mail(String to, SessionExport.Files files) {
        ArrayList<Uri> uris = new ArrayList<>();
        uris.add(uri(files.textFile));
        if (files.audio != null) uris.add(uri(files.audio));
        Intent send = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE)
                .setType("message/rfc822")
                .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.send_mail_subject, files.title))
                .putExtra(Intent.EXTRA_TEXT, truncate(files.text));
        if (!to.isEmpty()) send.putExtra(Intent.EXTRA_EMAIL, new String[]{to});
        if (uris.size() == 1) send.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        ClipData clip = ClipData.newRawUri(files.title, uris.get(0)); // carries the read permission
        for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
        send.setClipData(clip);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return send;
    }

    static String truncate(String text) {
        if (text.length() <= MAX_TEXT_CHARS) return text;
        int cut = Character.isHighSurrogate(text.charAt(MAX_TEXT_CHARS - 1))
                ? MAX_TEXT_CHARS - 1 : MAX_TEXT_CHARS;
        return text.substring(0, cut) + "\n…";
    }

    private Uri uri(File file) {
        return FileProvider.getUriForFile(this, getPackageName() + AUTHORITY_SUFFIX, file);
    }
}
