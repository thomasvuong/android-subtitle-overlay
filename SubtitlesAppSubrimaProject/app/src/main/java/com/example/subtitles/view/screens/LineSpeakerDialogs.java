package com.example.subtitles.view.screens;

import android.app.Activity;
import android.util.Log;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.example.subtitles.R;
import com.example.subtitles.model.transcript.SpeakerLabels;
import com.example.subtitles.model.transcript.TranscriptRecorder;
import com.example.subtitles.model.transcript.TranscriptStore;
import com.example.subtitles.model.transcript.TranscriptText;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Says who spoke one line of a saved session, then offers the lines that sound the same. */
final class LineSpeakerDialogs {

    private static final String TAG = "LineSpeakerDialogs";

    private final Activity activity;
    private final String id;
    private final Executor io;
    private final TranscriptRecorder recorder;
    private final Runnable onChanged;

    /** @param onChanged called on the main thread after every change of the session */
    LineSpeakerDialogs(Activity activity, String id, Executor io, Runnable onChanged) {
        this.activity = activity;
        this.id = id;
        this.io = io;
        this.recorder = TranscriptRecorder.getInstance(activity);
        this.onChanged = onChanged;
    }

    private static final class Choice {
        final String text;
        final Runnable action;

        Choice(String text, Runnable action) {
            this.text = text;
            this.action = action;
        }
    }

    /** Asks whose line this is; its person can also be renamed everywhere with {@code rename}. */
    void show(SpeakerLabels.Label label, List<TranscriptStore.Line> lines,
              Map<Integer, String> names, Consumer<SpeakerLabels.Label> rename) {
        List<Choice> choices = new ArrayList<>();
        List<Choice> others = new ArrayList<>();
        for (SpeakerLabels.Person p : SpeakerLabels.people(TranscriptText.speakersOf(lines), names)) {
            if (label.speaker > 0 && p.label.name.equals(label.name)) {
                choices.add(new Choice(activity.getString(R.string.speaker_line_rename, label.name,
                        p.sentences), () -> rename.accept(label)));
            } else {
                others.add(new Choice(activity.getString(R.string.speaker_line_is, p.label.name),
                        () -> io.execute(() -> correct(label, p.label.speaker, ""))));
            }
        }
        choices.addAll(others);
        choices.add(new Choice(activity.getString(R.string.speaker_line_is_new),
                () -> askNewPerson(label)));
        String[] rows = new String[choices.size()];
        for (int i = 0; i < rows.length; i++) rows[i] = choices.get(i).text;
        new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.speaker_line_title, label.name))
                .setItems(rows, (d, which) -> choices.get(which).action.run())
                .setNegativeButton(R.string.saved_cancel, null)
                .show();
    }

    private void askNewPerson(SpeakerLabels.Label label) {
        int number = recorder.freeSpeaker(id);
        if (number == 0) {
            toast(activity.getString(R.string.speaker_too_many));
            return;
        }
        String name = SpeakerLabels.displayName(number, Collections.emptyMap());
        TranscriptDialogs.askSpeakerName(activity, activity.getString(R.string.speaker_new_title),
                activity.getString(R.string.speaker_new_hint, name), null,
                typed -> io.execute(() -> correct(label, number, typed)));
    }

    /** Runs on {@link #io}, like everything below that reads or writes. */
    private void correct(SpeakerLabels.Label label, int speaker, String newName) {
        try {
            recorder.correctSpeaker(id, label.line, speaker);
            if (!TranscriptStore.sanitizeSpeakerName(newName).isEmpty()) {
                recorder.setSpeakerNames(id, Collections.singleton(speaker), newName);
            }
        } catch (IOException e) {
            onScreen(() -> {
                TranscriptDialogs.toastError(activity, e);
                onChanged.run(); // the line may be gone, or changed without its new name
            });
            return;
        }
        Set<Long> similar = similarLines(label.speaker, speaker);
        String name = SpeakerLabels.displayName(speaker, recorder.store().speakerNames(id));
        if (similar.isEmpty()) {
            finish(label.speaker, speaker, activity.getString(R.string.speaker_line_saved, name));
            return;
        }
        onScreen(() -> {
            onChanged.run();
            offer(label.speaker, speaker, name, similar);
        });
    }

    private Set<Long> similarLines(int from, int to) {
        try {
            return recorder.similarLines(id, from, to);
        } catch (IOException e) {
            Log.w(TAG, "Voices not readable, only this line is changed", e);
            return Collections.emptySet();
        }
    }

    private void offer(int from, int to, String name, Set<Long> similar) {
        Runnable onlyThis = () -> io.execute(() ->
                finish(from, to, activity.getString(R.string.speaker_line_saved, name)));
        new AlertDialog.Builder(activity)
                .setMessage(activity.getString(R.string.speaker_similar, similar.size(), name))
                .setPositiveButton(activity.getString(R.string.speaker_similar_move, similar.size()),
                        (d, w) -> io.execute(() -> move(from, to, name, similar)))
                .setNegativeButton(R.string.speaker_similar_only, (d, w) -> onlyThis.run())
                .setOnCancelListener(d -> onlyThis.run())
                .show();
    }

    private void move(int from, int to, String name, Set<Long> similar) {
        try {
            int moved = recorder.moveLines(id, similar, to);
            finish(from, to, activity.getString(R.string.speaker_lines_moved, moved, name));
        } catch (IOException e) {
            onScreen(() -> TranscriptDialogs.toastError(activity, e));
        }
    }

    private void finish(int from, int to, String message) {
        boolean remembered = recorder.learnCorrected(id, from, to);
        onScreen(() -> {
            toast(remembered ? message + ". " + activity.getString(R.string.speaker_next_time)
                    : message);
            onChanged.run();
        });
    }

    private void onScreen(Runnable r) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) r.run();
        });
    }

    private void toast(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }
}
