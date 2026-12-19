package com.example.subtitles.view.screens;

import android.app.Activity;
import android.text.InputFilter;
import android.widget.EditText;

import androidx.appcompat.app.AlertDialog;

import com.example.subtitles.R;
import com.example.subtitles.model.transcript.TranscriptStore;
import com.example.subtitles.model.transcription.speaker.VoiceMemory;

import java.io.IOException;
import java.util.List;

/** Shows whose voices the app remembers; every one can be renamed or forgotten. */
final class VoiceDialogs {

    private VoiceDialogs() {}

    private interface Change {
        void run() throws IOException;
    }

    static void show(Activity activity) {
        VoiceMemory memory = VoiceMemory.getInstance(activity);
        boolean on = memory.isEnabled();
        List<String> names = memory.book().names();
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity)
                .setTitle(on ? R.string.voices_title : R.string.voices_title_off)
                .setPositiveButton(R.string.voices_close, null)
                .setNegativeButton(on ? R.string.voices_turn_off : R.string.voices_turn_on, (d, w) -> {
                    memory.saveEnabled(activity, !on);
                    show(activity);
                });
        if (names.isEmpty()) {
            dialog.setMessage(R.string.voices_empty);
        } else {
            dialog.setItems(names.toArray(new String[0]),
                    (d, which) -> showPerson(activity, memory, names.get(which)));
            dialog.setNeutralButton(R.string.voices_forget_all, (d, w) -> confirm(activity,
                    activity.getString(R.string.voices_forget_all_message),
                    () -> memory.book().clear()));
        }
        dialog.show();
    }

    private static void showPerson(Activity activity, VoiceMemory memory, String name) {
        String[] actions = {activity.getString(R.string.saved_rename),
                activity.getString(R.string.voices_forget)};
        new AlertDialog.Builder(activity)
                .setTitle(name)
                .setItems(actions, (d, which) -> {
                    if (which == 0) showRename(activity, memory, name);
                    else confirm(activity, activity.getString(R.string.voices_forget_message, name),
                            () -> memory.book().delete(name));
                })
                .setNegativeButton(R.string.saved_cancel, (d, w) -> show(activity))
                .show();
    }

    private static void showRename(Activity activity, VoiceMemory memory, String name) {
        EditText input = TranscriptDialogs.nameInput(activity, R.string.voices_name_hint, name);
        input.setFilters(new InputFilter[]{
                new InputFilter.LengthFilter(TranscriptStore.MAX_SPEAKER_NAME_LENGTH)});
        new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.speaker_rename_title, name))
                .setView(TranscriptDialogs.padded(activity, input))
                .setPositiveButton(R.string.saved_rename_ok, (d, w) -> apply(activity,
                        () -> memory.book().rename(name,
                                TranscriptStore.sanitizeSpeakerName(input.getText().toString()))))
                .setNegativeButton(R.string.saved_cancel, null)
                .show().getWindow().setSoftInputMode(TranscriptDialogs.KEYBOARD_VISIBLE);
    }

    private static void confirm(Activity activity, String message, Change change) {
        new AlertDialog.Builder(activity)
                .setMessage(message)
                .setPositiveButton(R.string.voices_forget, (d, w) -> apply(activity, change))
                .setNegativeButton(R.string.saved_cancel, null)
                .show();
    }

    private static void apply(Activity activity, Change change) {
        try {
            change.run();
        } catch (IOException e) {
            TranscriptDialogs.toastError(activity, e);
        }
        show(activity);
    }
}
