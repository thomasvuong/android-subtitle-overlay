package com.example.subtitles.model.send;

import android.content.Context;
import android.util.Log;

import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;

import java.util.concurrent.TimeUnit;

/** Queues the sending of a session; WorkManager waits for a network and retries. */
public final class SendScheduler {

    private static final String TAG = "SendScheduler";
    static final long BACKOFF_MINUTES = 1;

    private SendScheduler() {}

    public static String workName(String sessionId) {
        return "send-" + sessionId;
    }

    /** Called when a session ends: sends it only when the user turned that on and is paired. */
    public static void maybeEnqueue(Context context, String sessionId) {
        SendSettings settings = new SendSettings(context);
        if (!settings.autoSend() || settings.pairing() == null) return;
        enqueue(context, sessionId, ExistingWorkPolicy.KEEP);
    }

    /** The user asked to send it now: replaces a send of the same session that still waits. */
    public static void enqueueNow(Context context, String sessionId) {
        enqueue(context, sessionId, ExistingWorkPolicy.REPLACE);
    }

    private static void enqueue(Context context, String sessionId, ExistingWorkPolicy policy) {
        Data input = new Data.Builder()
                .putString(SendSessionWorker.KEY_SESSION, sessionId)
                .putString(SendSessionWorker.KEY_UPLOAD, UploadId.newFor(sessionId))
                .build();
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(SendSessionWorker.class)
                .setInputData(input)
                .setConstraints(new Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
                .build();
        WorkManager.getInstance(context.getApplicationContext())
                .enqueueUniqueWork(workName(sessionId), policy, request);
        Log.i(TAG, "Queued sending of a session");
    }
}
