package com.example.subtitles.view.screens;

import android.app.Activity;
import android.text.InputFilter;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.example.subtitles.R;
import com.example.subtitles.model.transcript.SpeakerLabels;
import com.example.subtitles.model.transcript.TranscriptRecorder;
import com.example.subtitles.model.transcript.TranscriptStore;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Rename and delete dialogs shared by the list and detail screens. */
final class TranscriptDialogs {

    private TranscriptDialogs() {}

    /// Typing is all these dialogs are for, so the keyboard comes up by itself
    static final int KEYBOARD_VISIBLE =
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE;

    /** Rename dialog prefilled with the current custom name; a blank name restores the date name. */
    static void showRename(Activity activity, TranscriptStore store,
                           TranscriptStore.Session session, Runnable onDone) {
        EditText input = nameInput(activity, R.string.saved_rename_hint, session.customName);
        new AlertDialog.Builder(activity)
                .setTitle(R.string.saved_rename_title)
                .setView(padded(activity, input))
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
                .show().getWindow().setSoftInputMode(KEYBOARD_VISIBLE);
    }

    static EditText nameInput(Activity activity, int hint, String value) {
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setTextSize(22);
        input.setHint(hint);
        if (value != null) {
            input.setText(value);
            input.setSelection(input.getText().length());
        }
        input.requestFocus();
        return input;
    }

    static FrameLayout padded(Activity activity, EditText input) {
        FrameLayout box = new FrameLayout(activity);
        int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        return box;
    }

    /** Renames one person in every sentence of the session; a blank name restores the default. */
    static void showSpeakerRename(Activity activity, String id, SpeakerLabels.Label label,
                                  List<Integer> speakers, Map<Integer, String> names,
                                  Runnable onDone) {
        askSpeakerName(activity, activity.getString(R.string.speaker_rename_title, label.name),
                activity.getString(R.string.speaker_name_hint), names.get(label.speaker), name -> {
                    try {
                        boolean remembered = TranscriptRecorder.getInstance(activity).setSpeakerNames(id,
                                SpeakerLabels.sameName(label.speaker, speakers, names), name);
                        String clean = TranscriptStore.sanitizeSpeakerName(name);
                        Toast.makeText(activity, clean.isEmpty()
                                ? activity.getString(R.string.speaker_name_reset)
                                : activity.getString(remembered ? R.string.speaker_remembered
                                        : R.string.speaker_renamed, clean),
                                Toast.LENGTH_LONG).show();
                        onDone.run();
                    } catch (IOException e) {
                        toastError(activity, e);
                    }
                });
    }

    /** Asks for the name of a person; {@code onName} also gets a blank one. */
    static void askSpeakerName(Activity activity, String title, String hint, String value,
                               Consumer<String> onName) {
        EditText input = nameInput(activity, R.string.speaker_name_hint, value);
        input.setHint(hint);
        input.setFilters(new InputFilter[]{
                new InputFilter.LengthFilter(TranscriptStore.MAX_SPEAKER_NAME_LENGTH)});
        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(padded(activity, input))
                .setPositiveButton(R.string.saved_rename_ok,
                        (d, w) -> onName.accept(input.getText().toString()))
                .setNegativeButton(R.string.saved_cancel, null)
                .show().getWindow().setSoftInputMode(KEYBOARD_VISIBLE);
    }

    /** Lists who spoke, for people who do not guess that the names in the text can be tapped. */
    static void showSpeakers(Activity activity, List<SpeakerLabels.Person> people,
                             Consumer<SpeakerLabels.Label> onPick) {
        String[] rows = new String[people.size()];
        for (int i = 0; i < rows.length; i++) {
            SpeakerLabels.Person p = people.get(i);
            rows[i] = activity.getString(R.string.speaker_list_row, p.label.name, p.sentences);
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.speaker_list_title)
                .setItems(rows, (d, which) -> onPick.accept(people.get(which).label))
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
