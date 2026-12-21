package com.example.subtitles.model.send;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.example.subtitles.R;
import com.example.subtitles.model.transcript.SessionExport;
import com.example.subtitles.model.transcript.TranscriptStore;
import com.example.subtitles.view.screens.SendFallbackActivity;

import java.io.File;
import java.io.IOException;

/**
 * Sends one saved session to the owner's computer. When that keeps failing, or can never work,
 * a notification offers to send it by e-mail instead.
 */
public final class SendSessionWorker extends Worker {

    private static final String TAG = "SendSessionWorker";
    public static final String KEY_SESSION = "session";
    public static final String KEY_UPLOAD = "upload";
    /** Retries with a 1 minute exponential backoff (1, 2, 4 ... 128 min): about four hours. */
    static final int MAX_RETRIES = 8;
    public static final String CHANNEL_ID = "send_to_secretary";
    /** Must match res/xml/shared_files.xml. */
    public static final String SEND_DIR = "send";

    public SendSessionWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    public static File folder(Context context, String uploadId) {
        return new File(new File(context.getCacheDir(), SEND_DIR), uploadId);
    }

    public static TranscriptStore store(Context context) {
        return new TranscriptStore(new File(context.getFilesDir(), "transcripts"));
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        String sessionId = getInputData().getString(KEY_SESSION);
        String uploadId = getInputData().getString(KEY_UPLOAD);
        if (sessionId == null || uploadId == null) return Result.failure();
        SendSettings settings = new SendSettings(context);
        File dir = folder(context, uploadId);
        try {
            SessionExport.Files files = SessionExport.write(store(context), sessionId, dir,
                    settings.sendAudio());
            if (files == null) { // deleted meanwhile: nothing left to send
                SessionExport.deleteDir(dir);
                return Result.success();
            }
            Pairing pairing = settings.pairing();
            if (pairing == null) return fallback(context, sessionId, uploadId, "not paired");
            MacClient.Result r = new MacClient(pairing, new UrlConnectionHttp(), settings)
                    .sendSession(uploadId, files.title, files.textFile, files.audio);
            Log.i(TAG, "Send result: " + r);
            switch (r.kind) {
                case SENT:
                    settings.markSent(sessionId);
                    SessionExport.deleteDir(dir);
                    return Result.success();
                case RETRY:
                    return retryOrFallback(context, sessionId, uploadId, r.reason);
                default:
                    return fallback(context, sessionId, uploadId, r.reason);
            }
        } catch (IOException e) {
            Log.w(TAG, "Preparing the files failed", e);
            return retryOrFallback(context, sessionId, uploadId, "files");
        } catch (RuntimeException e) {
            Log.e(TAG, "Sending failed", e);
            return fallback(context, sessionId, uploadId, "error");
        }
    }

    private Result retryOrFallback(Context context, String sessionId, String uploadId, String why) {
        if (getRunAttemptCount() < MAX_RETRIES) return Result.retry();
        return fallback(context, sessionId, uploadId, why);
    }

    private static Result fallback(Context context, String sessionId, String uploadId, String why) {
        Log.w(TAG, "Not sent to the computer (" + why + "), offering e-mail");
        notifyFallback(context, sessionId, uploadId);
        return Result.failure();
    }

    /** One tap opens the e-mail app with everything filled in. */
    static void notifyFallback(Context context, String sessionId, String uploadId) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Notifications are not allowed; cannot offer e-mail");
            return;
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.createNotificationChannel(new NotificationChannel(CHANNEL_ID,
                    context.getString(R.string.send_channel), NotificationManager.IMPORTANCE_DEFAULT));
        }
        int id = notificationId(sessionId);
        Intent open = new Intent(context, SendFallbackActivity.class)
                .putExtra(KEY_SESSION, sessionId)
                .putExtra(KEY_UPLOAD, uploadId)
                .putExtra(SendFallbackActivity.EXTRA_NOTIFICATION, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent tap = PendingIntent.getActivity(context, id, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String text = context.getString(R.string.send_fallback_text);
        NotificationCompat.Builder n = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(context.getString(R.string.send_fallback_title))
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(tap)
                .setAutoCancel(true);
        try {
            NotificationManagerCompat.from(context).notify(id, n.build());
        } catch (SecurityException e) {
            Log.w(TAG, "Notification refused", e);
        }
    }

    public static int notificationId(String sessionId) {
        return 0x5e0000 + (sessionId.hashCode() & 0xffff);
    }
}
