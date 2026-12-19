package com.example.subtitles.view.screens;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.subtitles.R;
import com.example.subtitles.model.transcript.TranscriptRecorder;
import com.example.subtitles.model.transcript.TranscriptStore;
import com.example.subtitles.view.overlay.FloatingToggleButtonService;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One saved session: readable text, rename, share, delete. */
public class TranscriptDetailActivity extends AppCompatActivity {

    public static final String EXTRA_ID = "transcript_id";
    // Larger texts risk TransactionTooLargeException in the share intent (~1 MB binder limit).
    private static final int MAX_SHARE_CHARS = 200_000;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter FULL =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.ROOT);

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private TranscriptStore store;
    private String id;
    private TextView title;
    private TextView subtitle;
    private TextView body;
    private TranscriptStore.Session session;
    private List<TranscriptStore.Line> lines;
    private volatile boolean destroyed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = TranscriptRecorder.getInstance(this).store();
        id = getIntent().getStringExtra(EXTRA_ID);
        setContentView(R.layout.activity_transcript_detail);
        title = findViewById(R.id.tvTitle);
        subtitle = findViewById(R.id.tvSubtitle);
        body = findViewById(R.id.tvBody);
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnRename).setOnClickListener(v -> {
            if (session != null) TranscriptDialogs.showRename(this, store, session, this::load);
        });
        findViewById(R.id.btnShare).setOnClickListener(v -> share());
        findViewById(R.id.btnDelete).setOnClickListener(v -> {
            if (session != null) TranscriptDialogs.showDelete(this, store, session, this::finish);
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        FloatingToggleButtonService.suspend();
    }

    @Override
    protected void onStop() {
        FloatingToggleButtonService.resume();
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
            try {
                s = store.get(wanted);
                if (s != null) l = store.read(wanted);
            } catch (IllegalArgumentException e) {
                // invalid id: handled as missing below
            }
            final TranscriptStore.Session fs = s;
            final List<TranscriptStore.Line> fl = l;
            runOnUiThread(() -> {
                if (destroyed) return;
                if (fs == null) {
                    Toast.makeText(this, R.string.saved_not_found, Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                session = fs;
                lines = fl;
                show();
            });
        });
    }

    private void show() {
        title.setText(session.displayName());
        subtitle.setText(FULL.format(Instant.ofEpochMilli(session.startMillis).atZone(ZoneId.systemDefault())));
        if (lines.isEmpty()) {
            body.setText(R.string.saved_empty_session);
            return;
        }
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (TranscriptStore.Line line : lines) {
            if (sb.length() > 0) sb.append("\n\n");
            int start = sb.length();
            sb.append(TIME.format(Instant.ofEpochMilli(line.millis).atZone(ZoneId.systemDefault()))).append("  ");
            int end = sb.length();
            sb.setSpan(new AbsoluteSizeSpan(16, true), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new ForegroundColorSpan(0xFF9E9E9E), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append(line.text);
        }
        body.setTypeface(Typeface.DEFAULT);
        body.setText(sb);
    }

    private void share() {
        if (session == null || lines == null) return;
        StringBuilder text = new StringBuilder(session.displayName()).append('\n')
                .append(subtitle.getText()).append("\n\n");
        for (TranscriptStore.Line line : lines) {
            text.append(TIME.format(Instant.ofEpochMilli(line.millis).atZone(ZoneId.systemDefault())))
                    .append("  ").append(line.text).append('\n');
        }
        if (text.length() > MAX_SHARE_CHARS) {
            Toast.makeText(this, R.string.saved_share_failed, Toast.LENGTH_LONG).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, session.displayName())
                .putExtra(Intent.EXTRA_TEXT, text.toString());
        try {
            startActivity(Intent.createChooser(send, getString(R.string.saved_share_chooser)));
        } catch (RuntimeException e) {
            Toast.makeText(this, R.string.saved_share_failed, Toast.LENGTH_LONG).show();
        }
    }
}
