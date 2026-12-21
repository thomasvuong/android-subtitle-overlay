package com.example.subtitles.view.screens;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.example.subtitles.R;
import com.example.subtitles.model.send.SendSettings;
import com.example.subtitles.model.transcript.TranscriptRecorder;
import com.example.subtitles.model.transcript.TranscriptStore;
import com.example.subtitles.view.overlay.FloatingToggleButtonService;
import com.example.subtitles.view.overlay.SubtitleOverlayService;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Saved sessions, newest first, grouped under day headers. */
public class TranscriptListActivity extends AppCompatActivity {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private TranscriptStore store;
    private ListView listView;
    private View emptyView;
    private RowAdapter adapter;
    private volatile boolean destroyed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_transcript_list);
        store = TranscriptRecorder.getInstance(this).store();
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnVoices).setOnClickListener(v -> VoiceDialogs.show(this));
        listView = findViewById(R.id.listSessions);
        emptyView = findViewById(R.id.tvEmpty);
        adapter = new RowAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((p, v, pos, id) -> {
            Item item = adapter.getItem(pos);
            if (item.session == null) return;
            startActivity(new Intent(this, TranscriptDetailActivity.class)
                    .putExtra(TranscriptDetailActivity.EXTRA_ID, item.session.id));
        });
        listView.setOnItemLongClickListener((p, v, pos, id) -> {
            Item item = adapter.getItem(pos);
            if (item.session == null) return false;
            showActions(item.session);
            return true;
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
        reload();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        io.shutdownNow();
        super.onDestroy();
    }

    private void reload() {
        io.execute(() -> {
            List<TranscriptStore.Session> sessions = store.list();
            List<Item> items = buildItems(sessions, System.currentTimeMillis());
            Set<String> sent = new SendSettings(this).sentSessions();
            runOnUiThread(() -> {
                if (destroyed) return;
                adapter.setItems(items, sent);
                emptyView.setVisibility(sessions.isEmpty() ? View.VISIBLE : View.GONE);
            });
        });
    }

    private static List<Item> buildItems(List<TranscriptStore.Session> sessions, long now) {
        List<Item> items = new ArrayList<>();
        String lastDay = null;
        for (TranscriptStore.Session s : sessions) {
            String day = TranscriptStore.dayLabel(s.startMillis, now);
            if (!day.equals(lastDay)) {
                items.add(new Item(day, null));
                lastDay = day;
            }
            items.add(new Item(null, s));
        }
        return items;
    }

    private void showActions(TranscriptStore.Session s) {
        String[] labels = {getString(R.string.saved_rename), getString(R.string.saved_share),
                getString(R.string.saved_delete)};
        new AlertDialog.Builder(this)
                .setTitle(s.displayName())
                .setItems(labels, (d, which) -> {
                    if (which == 0) TranscriptDialogs.showRename(this, store, s, this::reload);
                    else if (which == 1) TranscriptShare.show(this, store, s, io);
                    else TranscriptDialogs.showDelete(this, store, s, this::reload);
                })
                .show();
    }

    private static final class Item {
        final String header;
        final TranscriptStore.Session session;

        Item(String header, TranscriptStore.Session session) {
            this.header = header;
            this.session = session;
        }
    }

    private final class RowAdapter extends BaseAdapter {
        private List<Item> items = new ArrayList<>();
        private Set<String> sent = new HashSet<>();

        void setItems(List<Item> next, Set<String> sentIds) {
            items = next;
            sent = sentIds;
            notifyDataSetChanged();
        }

        @Override public int getCount() { return items.size(); }
        @Override public Item getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return items.get(i).header != null ? 0 : 1; }
        @Override public boolean isEnabled(int i) { return items.get(i).header == null; }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            Item item = items.get(i);
            LayoutInflater inf = LayoutInflater.from(TranscriptListActivity.this);
            if (item.header != null) {
                TextView tv = convert != null ? (TextView) convert
                        : (TextView) inf.inflate(R.layout.item_transcript_header, parent, false);
                tv.setText(item.header);
                return tv;
            }
            View row = convert != null ? convert
                    : inf.inflate(R.layout.item_transcript_row, parent, false);
            TranscriptStore.Session s = item.session;
            ((TextView) row.findViewById(R.id.tvName)).setText(s.displayName());
            String time = TIME.format(Instant.ofEpochMilli(s.startMillis).atZone(ZoneId.systemDefault()));
            // "đã gửi" before the preview, which is cut off at the end of the line
            String preview = (sent.contains(s.id) ? getString(R.string.saved_sent_suffix) : "")
                    + (s.preview.isEmpty() ? "" : " · " + s.preview);
            ((TextView) row.findViewById(R.id.tvMeta)).setText(
                    getString(R.string.saved_row_meta, time, s.lineCount, preview));
            return row;
        }
    }
}
