package com.example.subtitles.view.screens;

import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.subtitles.R;
import com.example.subtitles.model.transcript.SpeakerLabels;
import com.example.subtitles.model.transcript.TranscriptRecorder;
import com.example.subtitles.model.transcript.TranscriptStore;
import com.example.subtitles.model.transcript.TranscriptText;
import com.example.subtitles.view.SpeakerLabelSpan;
import com.example.subtitles.view.overlay.FloatingToggleButtonService;
import com.example.subtitles.view.overlay.SubtitleOverlayService;

import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One saved session: readable text, rename, share, delete. */
public class TranscriptDetailActivity extends AppCompatActivity {

    public static final String EXTRA_ID = "transcript_id";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private TranscriptStore store;
    private String id;
    private TextView title;
    private TextView subtitle;
    private TextView body;
    private View scroll;
    private View speakersButton;
    private LineSpeakerDialogs lineSpeakers;
    private TranscriptStore.Session session;
    private List<TranscriptStore.Line> lines;
    private Map<Integer, String> speakerNames;
    private volatile boolean destroyed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = TranscriptRecorder.getInstance(this).store();
        id = getIntent().getStringExtra(EXTRA_ID);
        setContentView(R.layout.activity_transcript_detail);
        lineSpeakers = new LineSpeakerDialogs(this, id, io, this::load);
        title = findViewById(R.id.tvTitle);
        subtitle = findViewById(R.id.tvSubtitle);
        body = findViewById(R.id.tvBody);
        body.setMovementMethod(new SelectableLinkMovement());
        scroll = findViewById(R.id.scrollText);
        speakersButton = findViewById(R.id.btnSpeakers);
        speakersButton.setOnClickListener(v -> TranscriptDialogs.showSpeakers(this,
                SpeakerLabels.people(TranscriptText.speakersOf(lines), speakerNames), this::renameSpeaker));
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnRename).setOnClickListener(v -> {
            if (session != null) TranscriptDialogs.showRename(this, store, session, this::load);
        });
        findViewById(R.id.btnShare).setOnClickListener(v -> {
            if (session != null) TranscriptShare.show(this, store, session, io);
        });
        findViewById(R.id.btnDelete).setOnClickListener(v -> {
            if (session != null) TranscriptDialogs.showDelete(this, store, session, this::finish);
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        FloatingToggleButtonService.suspend();
        SubtitleOverlayService.suspend();
    }

    @Override
    protected void onStop() {
        FloatingToggleButtonService.resume();
        SubtitleOverlayService.resume();
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        io.shutdownNow();
        super.onDestroy();
    }

    private void load() {
        final String wanted = id;
        io.execute(() -> {
            TranscriptStore.Session s = null;
            List<TranscriptStore.Line> l = null;
            Map<Integer, String> n = null;
            try {
                s = store.get(wanted);
                if (s != null) {
                    l = store.read(wanted);
                    n = store.speakerNames(wanted);
                }
            } catch (IllegalArgumentException e) {
                // invalid id: handled as missing below
            }
            final TranscriptStore.Session fs = s;
            final List<TranscriptStore.Line> fl = l;
            final Map<Integer, String> fn = n;
            runOnUiThread(() -> {
                if (destroyed) return;
                if (fs == null) {
                    Toast.makeText(this, R.string.saved_not_found, Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                session = fs;
                lines = fl;
                speakerNames = fn;
                show();
            });
        });
    }

    private void show() {
        title.setText(session.displayName());
        subtitle.setText(TranscriptText.dateTime(session.startMillis, ZoneId.systemDefault()));
        List<Integer> speakers = TranscriptText.speakersOf(lines);
        speakersButton.setVisibility(
                SpeakerLabels.people(speakers, speakerNames).isEmpty() ? View.GONE : View.VISIBLE);
        if (lines.isEmpty()) {
            body.setText(R.string.saved_empty_session);
            return;
        }
        SpannableStringBuilder sb = new SpannableStringBuilder();
        List<SpeakerLabels.Label> labels = SpeakerLabels.forLines(lines, speakerNames,
                getString(R.string.speaker_unknown));
        for (int i = 0; i < lines.size(); i++) {
            TranscriptStore.Line line = lines.get(i);
            if (sb.length() > 0) sb.append("\n\n");
            SpeakerLabelSpan.append(sb, labels.get(i),
                    label -> lineSpeakers.show(label, lines, speakerNames, this::renameSpeaker));
            int start = sb.length();
            sb.append(TranscriptText.time(line.millis, ZoneId.systemDefault())).append("  ");
            int end = sb.length();
            sb.setSpan(new AbsoluteSizeSpan(16, true), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new ForegroundColorSpan(0xFF9E9E9E), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append(line.text);
        }
        body.setTypeface(Typeface.DEFAULT);
        // New text moves the cursor to the start, and the screen would follow it there
        int y = scroll.getScrollY();
        body.setText(sb);
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    private void renameSpeaker(SpeakerLabels.Label label) {
        TranscriptDialogs.showSpeakerRename(this, id, label, TranscriptText.speakersOf(lines),
                speakerNames, this::load);
    }
}
