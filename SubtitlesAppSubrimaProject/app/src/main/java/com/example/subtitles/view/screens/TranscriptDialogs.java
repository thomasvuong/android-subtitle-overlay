package com.example.subtitles.view.screens;

import android.app.Activity;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.example.subtitles.R;
import com.example.subtitles.model.transcript.TranscriptRecorder;
import com.example.subtitles.model.transcript.TranscriptStore;

import java.io.IOException;

/** Rename and delete dialogs shared by the list and detail screens. */
final class TranscriptDialogs {

    private TranscriptDialogs() {}

    /** Rename dialog prefilled with the current custom name; a blank name restores the date name. */
    static void showRename(Activity activity, TranscriptStore store,
                           TranscriptStore.Session session, Runnable onDone) {
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setTextSize(22);
        input.setHint(R.string.saved_rename_hint);
        if (session.customName != null) {
            input.setText(session.customName);
            input.setSelection(input.getText().length());
        }
        FrameLayout box = new FrameLayout(activity);
        int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        new AlertDialog.Builder(activity)
                .setTitle(R.string.saved_rename_title)
                .setView(box)
                .setPositiveButton(R.string.saved_rename_ok, (d, w) -> {
                    try {
                        store.rename(session.id, input.getText().toString());
                        Toast.makeText(activity, R.string.saved_renamed, Toast.LENGTH_SHORT).show();
                        onDone.run();
                    } catch (IOException e) {
                        toastError(activity, e);
                    }
                })
                .setNegativeButton(R.string.saved_cancel, null)
                .show();
    }

    /** Asks for confirmation, then deletes the session and tells the recorder. */
    static void showDelete(Activity activity, TranscriptStore store,
                           TranscriptStore.Session session, Runnable onDone) {
        new AlertDialog.Builder(activity)
                .setTitle(R.string.saved_delete_title)
                .setMessage(activity.getString(R.string.saved_delete_message, session.displayName()))
                .setPositiveButton(R.string.saved_delete, (d, w) -> {
                    try {
                        store.delete(session.id);
                        TranscriptRecorder.getInstance(activity).onDeleted(session.id);
                        Toast.makeText(activity, R.string.saved_deleted, Toast.LENGTH_SHORT).show();
                        onDone.run();
                    } catch (IOException e) {
                        toastError(activity, e);
                    }
                })
                .setNegativeButton(R.string.saved_cancel, null)
                .show();
    }

    static void toastError(Activity activity, Exception e) {
        Toast.makeText(activity, activity.getString(R.string.saved_error, e.getMessage()),
                Toast.LENGTH_LONG).show();
    }
}
