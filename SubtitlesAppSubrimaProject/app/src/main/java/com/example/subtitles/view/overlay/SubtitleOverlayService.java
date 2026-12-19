package com.example.subtitles.view.overlay;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.Toast;
import java.io.IOException;
import java.util.ArrayList;
import java.util.function.Consumer;
import com.example.subtitles.model.transcript.SpeakerLabels;
import com.example.subtitles.model.transcript.TranscriptRecorder;
import com.example.subtitles.model.transcript.TranscriptStore;
import com.example.subtitles.view.SpeakerLabelSpan;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputFilter;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.example.subtitles.R;
/**
 * Service responsible for displaying live subtitles as a floating overlay.
 * <p>
 * Supports RTL and LTR text, smooth updates with minimum display time,
 * and draggable positioning within screen bounds.
 * <p>
 * Runs as a foreground service with notification to remain active in background.
 */
public class SubtitleOverlayService extends Service {
    // Minimum time a subtitle must stay visible (ms)
    public static final int MINTIMESTAY = 700;

    private static final String TAG = "SubtitleOverlayService";

    // Unicode characters for enforcing text direction
    private static final char RLE = '\u202B'; // Right-to-Left Embedding
    private static final char LRE = '\u202A'; // Left-to-Right Embedding
    private static final char PDF = '\u202C'; // Pop Directional Formatting
    // Foreground notification constants
    private static final int NOTIFICATION_ID = 2002;
    private static final String CHANNEL_ID = "subtitle_overlay_channel";
    // Singleton instance
    private static SubtitleOverlayService instance;
    // Handler for posting tasks to main thread
    private final Handler handler = new Handler(Looper.getMainLooper());
    // WindowManager and overlay views
    private WindowManager windowManager;
    private View overlayView;
    private TextView overlayText;
    private View overlayRoot;
    private View headerRow;
    private Button btnToggle;
    private Button btnClear;
    private Button btnOff;
    private Button btnSave;
    private Button btnEdit;
    private View toolsRow;
    private View nameRow;
    private EditText nameInput;
    private TextView nameTitle;
    private boolean nameRowOpen = false;
    private String nameInitial;
    // Speakers the open name row renames; null when it names the session
    private java.util.Set<Integer> namedSpeakers;
    private int originalFlags;
    private int originalSoftInputMode;
    // Editing the running session's sentences; recognition goes on meanwhile
    private static final float EDITING_HEIGHT = 0.55f;
    private CaptionEditor editor;
    private boolean editing = false;
    private java.util.List<String> editOriginal;
    private String editId;
    private int addedWhileEditing;
    private int shownSession = -1;
    private static final int HISTORY_COLOR = 0xFFE0E0E0;
    private static final int LIVE_COLOR = 0xFF64B5F6;
    private ScrollView historyScroll;
    private TextView historyText;
    private final SubtitleHistory history = new SubtitleHistory();
    private boolean expanded = false;
    private String liveText = "";
    /// Where each sentence starts in the history text, to find the one that is pressed
    private final java.util.List<Integer> rowStarts = new ArrayList<>();
    private float touchX;
    private float touchY;
    private static int suspendCount;
    private int compactY;
    private int basePaddingPx;
    private static final int EXPANDED_BOTTOM_RESERVE_DP = 150;
    private static final int NEAR_BOTTOM_DP = 48;
    private WindowManager.LayoutParams params;
    // Subtitle update state
    private boolean waitingTochange = false;
    private long lastUpdateTime = 0L;
    private String pendingText;
    private final Runnable applyRunnable = this::applyPendingSubtitle;
    private boolean overlayVisible = false;
    // Screen and overlay positioning
    private int screenHeight;
    private int marginPx;
    private int initialOffsetPx;
    private int screenWidth;
    /**
     * Determines if a given text should be displayed RTL.
     *
     * @param text input text
     * @return true if text contains Hebrew/Arabic characters
     */
    private static boolean isRTL(String text) {
        if (text == null || text.isEmpty()) return false;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetter(c)) {
                Character.UnicodeBlock block = Character.UnicodeBlock.of(c);
                return block == Character.UnicodeBlock.HEBREW
                        || block == Character.UnicodeBlock.ARABIC;
            }
        }
        return false;
    }


    /**
     * Public method to update subtitle text.
     * Always posts update to main thread.
     *
     * @param text subtitle string
     */
    public static void updateText(String text) {
        if (instance != null) {
            instance.handler.post(() -> instance.handleTextUpdate(text));
        }
    }
    /**
     * Appends a finalized sentence to the on-screen history (no-op when service is not running).
     * Earlier lines whose speaker changed meanwhile follow with it, see {@link #syncSession}.
     *
     * @param speaker number within the running session, 0 when unknown
     * @param key     line in the saved file, as given by {@link TranscriptRecorder#onSentence}
     */
    public static void appendHistory(String sentence, int speaker, long key) {
        if (sentence == null || sentence.trim().isEmpty()) return;
        final SubtitleOverlayService svc = instance;
        if (svc == null) return;
        // Run in step with the saved file when already on the main thread: editing relies on it
        if (Looper.myLooper() == Looper.getMainLooper()) svc.addHistory(sentence, speaker, key);
        else svc.handler.post(() -> svc.addHistory(sentence, speaker, key));
    }

    private void addHistory(String sentence, int speaker, long key) {
        syncSession();
        history.append(sentence, speaker, key);
        if (editing) {
            addedWhileEditing++;
            if (editId == null) editId = TranscriptRecorder.getInstance(this).currentId();
        }
        refreshHistory();
        renderLive();
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    private boolean isNearBottom() {
        View child = historyScroll.getChildAt(0);
        if (child == null) return true;
        int diff = child.getBottom() - (historyScroll.getScrollY() + historyScroll.getHeight());
        return diff <= dp(NEAR_BOTTOM_DP);
    }

    private void refreshHistory() {
        boolean stick = isNearBottom();
        renderHistory(stick);
    }

    /** Finalized lines in grey, then the in-progress remainder (blue, bold) as the last paragraph. */
    private void renderHistory(boolean stick) {
        historyText.setText(buildCaptions(this::openSpeakerRow));
        if (stick) {
            historyScroll.post(() -> historyScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    /** Main thread. Hides the window while a reading screen is in front; captions are still saved. */
    public static void suspend() {
        suspendCount++;
        if (instance != null) instance.updateAttached();
    }

    /** Main thread. Undoes one {@link #suspend()}. */
    public static void resume() {
        suspendCount = Math.max(0, suspendCount - 1);
        if (instance != null) instance.updateAttached();
    }

    private void updateAttached() {
        boolean attached = overlayVisible && suspendCount == 0;
        if (attached && overlayView.getParent() == null) {
            windowManager.addView(overlayView, params);
            catchUp();
        } else if (!attached && overlayView.getParent() != null) {
            windowManager.removeViewImmediate(overlayView);
        }
    }

    /** True while a reading screen is in front. */
    public static boolean isSuspended() {
        return suspendCount > 0;
    }

    /** Opens the saved files on top of whatever app is in front. */
    public static void openSaved(Context c) {
        Intent i = new Intent(c, com.example.subtitles.view.screens.TranscriptListActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    private void copyAll() {
        syncSession();
        if (history.lines().isEmpty()) {
            Toast.makeText(this, R.string.overlay_nothing_to_copy, Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (SubtitleHistory.Row row : history.rowsToCopy()) {
            if (sb.length() > 0) sb.append("\n\n");
            if (row.label != null) sb.append(row.label.name).append(":\n");
            sb.append(row.text);
        }
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        cm.setPrimaryClip(ClipData.newPlainText("subtitles", sb.toString()));
        Toast.makeText(this, R.string.overlay_copied_all, Toast.LENGTH_SHORT).show();
    }

    /** @param onLabelTap called with the tapped speaker; null makes plain labels */
    private SpannableStringBuilder buildCaptions(Consumer<SpeakerLabels.Label> onLabelTap) {
        syncSession();
        if (onLabelTap != null) rowStarts.clear();
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (SubtitleHistory.Row row : history.rows()) {
            if (sb.length() > 0) sb.append("\n\n");
            if (onLabelTap != null) rowStarts.add(sb.length());
            if (row.label != null) {
                SpeakerLabelSpan.append(sb, row.label, onLabelTap);
            }
            int from = sb.length();
            sb.append(row.text);
            sb.setSpan(new ForegroundColorSpan(HISTORY_COLOR), from, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        String rest = liveText == null ? "" : liveText;
        rest = SubtitleHistory.liveRemainderAgainst(history.recentRaw(), rest).trim();
        if (!rest.isEmpty()) {
            if (sb.length() > 0) sb.append("\n\n");
            int start = sb.length();
            sb.append((isRTL(rest) ? RLE : LRE) + rest + PDF);
            sb.setSpan(new ForegroundColorSpan(LIVE_COLOR), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new StyleSpan(Typeface.BOLD), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }

    // Android hides overlay windows while the phone is locked; MainActivity draws this text itself then
    private static Consumer<CharSequence> lockScreenMirror;

    /** Main thread. Sends every caption change to the given view updater; null stops it. */
    public static void setLockScreenMirror(Consumer<CharSequence> mirror) {
        lockScreenMirror = mirror;
        if (instance != null) instance.updateMirror();
    }

    private void updateMirror() {
        if (lockScreenMirror != null) lockScreenMirror.accept(buildCaptions(null));
    }

    private void renderLive() {
        updateMirror();
        if (expanded && !editing) {
            overlayText.setVisibility(View.GONE);
            refreshHistory(); // the live remainder is the blue last paragraph of the history
            return;
        }
        String shown = liveText == null ? "" : liveText;
        if (editing) shown = SubtitleHistory.liveRemainderAgainst(history.recentRaw(), shown).trim();
        overlayText.setVisibility(View.VISIBLE);
        String wrapped = (isRTL(shown) ? RLE : LRE) + shown + PDF;
        try {
            overlayText.setText(wrapped);
        } catch (IllegalArgumentException e) {
            Log.w(TAG, "Could not set overlay text", e);
        }
    }

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
    }

    private void pushLayout() {
        if (overlayView.getParent() != null) {
            try {
                windowManager.updateViewLayout(overlayView, params);
            } catch (IllegalArgumentException e) {
                Log.w(TAG, "Subtitle view not attached, skipping updateLayout()", e);
            }
        }
    }

    private void applyExpandedGeometry() {
        params.width = WindowManager.LayoutParams.MATCH_PARENT;
        params.height = editing
                ? (int) (screenHeight * EDITING_HEIGHT) // leaves room for the keyboard
                : Math.max(dp(200), screenHeight - dp(EXPANDED_BOTTOM_RESERVE_DP));
        params.y = 0;
    }

    private void setExpanded(boolean value) {
        if (value == expanded) return;
        if (value) {
            compactY = params.y;
            expanded = true;
            applyExpandedGeometry();
            overlayRoot.setPadding(basePaddingPx, basePaddingPx + statusBarHeight(),
                    basePaddingPx, basePaddingPx);
            historyScroll.setVisibility(View.VISIBLE);
            toolsRow.setVisibility(View.VISIBLE);
            btnClear.setVisibility(View.VISIBLE);
            btnToggle.setText(R.string.overlay_collapse);
            overlayText.setTypeface(Typeface.DEFAULT_BOLD);
            overlayText.setMaxLines(Integer.MAX_VALUE);
            refreshHistory();
            historyScroll.post(() -> historyScroll.fullScroll(View.FOCUS_DOWN));
        } else {
            keepTypedName();
            commitEdit();
            endEdit();
            expanded = false;
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            boolean landscape = getResources().getConfiguration().orientation
                    == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            params.width = landscape ? screenWidth / 2 : WindowManager.LayoutParams.MATCH_PARENT;
            params.y = compactY;
            overlayRoot.setPadding(basePaddingPx, basePaddingPx, basePaddingPx, basePaddingPx);
            historyScroll.setVisibility(View.GONE);
            toolsRow.setVisibility(View.GONE);
            btnClear.setVisibility(View.GONE);
            btnToggle.setText(R.string.overlay_expand);
            overlayText.setTypeface(Typeface.DEFAULT);
            overlayText.setMaxLines(4);
        }
        renderLive();
        pushLayout();
    }

    /** Makes an already visible overlay full size (no-op when hidden or already expanded). */
    public static void expand() {
        final SubtitleOverlayService svc = instance;
        if (svc == null) return;
        svc.handler.post(() -> {
            if (svc.overlayVisible && !svc.expanded) svc.setExpanded(true);
        });
    }

    /**
     * Opens the name row. The overlay window is normally not focusable (so touches pass through to
     * the app below), which would keep the keyboard from opening; it is made focusable only while
     * the row is open.
     */
    private void openNameRow() {
        openNameRow(null, null, getString(R.string.overlay_name_hint),
                TranscriptRecorder.getInstance(this).currentName(), TranscriptStore.MAX_NAME_LENGTH);
    }

    /** The same row, renaming the speaker whose label was tapped. */
    private void openSpeakerRow(SpeakerLabels.Label label) {
        syncSession();
        java.util.Map<Integer, String> names = TranscriptRecorder.getInstance(this).speakerNames();
        String custom = names.get(label.speaker);
        openNameRow(SpeakerLabels.sameName(label.speaker, history.sessionSpeakers(), names),
                getString(R.string.speaker_rename_title, label.name),
                getString(R.string.speaker_name_hint),
                custom == null ? "" : custom, TranscriptStore.MAX_SPEAKER_NAME_LENGTH);
    }

    private void openNameRow(java.util.Set<Integer> speakers, String title, String hint,
                             String value, int maxLength) {
        if (editing || !expanded) return;
        nameInitial = value;
        // Already open for something else: keep the focus, whose original state is stored already
        if (!nameRowOpen) takeKeyboardFocus();
        nameRowOpen = true;
        namedSpeakers = speakers;
        nameTitle.setText(title);
        nameTitle.setVisibility(title == null ? View.GONE : View.VISIBLE);
        nameInput.setHint(hint);
        nameInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLength)});
        nameInput.setText(value);
        nameInput.setSelection(nameInput.getText().length());
        nameRow.setVisibility(View.VISIBLE);
        pushLayout();
        nameInput.requestFocus();
        handler.postDelayed(() -> {
            if (!nameRowOpen) return;
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            if (imm != null) imm.showSoftInput(nameInput, InputMethodManager.SHOW_IMPLICIT);
        }, 150);
    }

    /** Hides the keyboard and name row and restores the original, non-focusable window flags. */
    private void closeNameRow() {
        if (!nameRowOpen) return;
        nameRowOpen = false;
        namedSpeakers = null;
        nameTitle.setVisibility(View.GONE);
        nameInput.clearFocus();
        nameRow.setVisibility(View.GONE);
        releaseKeyboardFocus();
        pushLayout();
        // New sentences came in meanwhile: without this the captions would seem to have stopped
        historyScroll.post(() -> historyScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void takeKeyboardFocus() {
        originalFlags = params.flags;
        originalSoftInputMode = params.softInputMode;
        params.flags = (params.flags & ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
    }

    private void releaseKeyboardFocus() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.hideSoftInputFromWindow(overlayView.getWindowToken(), 0);
        params.flags = originalFlags;
        params.softInputMode = originalSoftInputMode;
    }

    /** Another file was started: the window shows only what belongs to the running one. */
    private void syncSession() {
        TranscriptRecorder recorder = TranscriptRecorder.getInstance(this);
        int current = recorder.sessionNumber();
        if (current != shownSession) {
            shownSession = current;
            if (editing) { // the edit belongs to the file that just ended
                commitEdit();
                endEdit();
            }
            history.startSession();
            if (namedSpeakers != null) closeNameRow(); // those numbers mean other people now
        }
        history.setSpeakerNames(recorder.speakerNames());
        history.setSpeakers(recorder.changedSpeakers());
    }

    /** Closing the window must not lose a name that was typed but not confirmed. */
    private void keepTypedName() {
        if (nameRowOpen && !nameInput.getText().toString().trim().equals(nameInitial.trim())) {
            commitName();
        }
        closeNameRow();
    }

    private void openEditor() {
        openEditor(-1);
    }

    private void openEditor(int selected) {
        if (editing || !expanded) return;
        closeNameRow();
        syncSession();
        editing = true;
        addedWhileEditing = 0;
        editOriginal = history.sessionLines();
        editId = TranscriptRecorder.getInstance(this).currentId();
        takeKeyboardFocus();
        applyExpandedGeometry();
        headerRow.setVisibility(View.GONE);
        toolsRow.setVisibility(View.GONE);
        historyScroll.setVisibility(View.GONE);
        overlayText.setLines(2); // fixed height, so the text being edited does not jump
        overlayText.setTextColor(LIVE_COLOR);
        editor.open(editOriginal, selected);
        renderLive();
        pushLayout();
    }

    /** Writes the edit to the saved file and the screen; false when the file could not be written. */
    private boolean commitEdit() {
        if (!editing) return true;
        java.util.List<String> edited = editor.lines();
        if (edited.equals(editOriginal)) return true;
        java.util.List<Long> keys;
        try {
            TranscriptRecorder recorder = TranscriptRecorder.getInstance(this);
            if (editId != null) {
                keys = recorder.store().replaceTail(editId, editOriginal, addedWhileEditing, edited);
            } else {
                keys = recorder.addTyped(edited);
            }
        } catch (IOException e) {
            Log.e(TAG, "Could not save edit", e);
            Toast.makeText(this, getString(R.string.overlay_edit_failed, e.getMessage()),
                    Toast.LENGTH_LONG).show();
            return false;
        }
        history.replaceSession(edited, addedWhileEditing, keys);
        Log.d(TAG, "edit saved: " + editOriginal.size() + " -> " + edited.size()
                + " lines, added meanwhile " + addedWhileEditing);
        Toast.makeText(this, R.string.overlay_edit_saved, Toast.LENGTH_SHORT).show();
        return true;
    }

    /** Leaves editing without saving (call {@link #commitEdit} first to keep the changes). */
    private void endEdit() {
        if (!editing) return;
        editing = false;
        releaseKeyboardFocus();
        editor.close();
        headerRow.setVisibility(View.VISIBLE);
        if (expanded) toolsRow.setVisibility(View.VISIBLE);
        historyScroll.setVisibility(View.VISIBLE);
        overlayText.setTextColor(0xFFFFFFFF);
        overlayText.setMinLines(0);
        overlayText.setMaxLines(Integer.MAX_VALUE);
        applyExpandedGeometry();
        renderLive();
        renderHistory(true);
        pushLayout();
    }

    private void commitSpeakerName() {
        syncSession();
        if (namedSpeakers == null) return; // a new session began meanwhile
        String name = nameInput.getText().toString();
        boolean remembered;
        try {
            remembered = TranscriptRecorder.getInstance(this).setSpeakerNames(namedSpeakers, name);
        } catch (IOException e) {
            Log.e(TAG, "Could not save speaker name", e);
            Toast.makeText(this, getString(R.string.overlay_save_failed, e.getMessage()),
                    Toast.LENGTH_LONG).show();
            return;
        }
        String clean = TranscriptStore.sanitizeSpeakerName(name);
        Toast.makeText(this, clean.isEmpty() ? getString(R.string.speaker_name_reset)
                : getString(remembered ? R.string.speaker_remembered : R.string.speaker_renamed, clean),
                Toast.LENGTH_LONG).show();
        closeNameRow();
        refreshHistory();
        renderLive();
    }

    private void commitName() {
        if (namedSpeakers != null) {
            commitSpeakerName();
            return;
        }
        String name = nameInput.getText().toString();
        try {
            TranscriptRecorder.getInstance(this).setName(name);
        } catch (IOException e) {
            Log.e(TAG, "Could not save name", e);
            Toast.makeText(this, getString(R.string.overlay_save_failed, e.getMessage()),
                    Toast.LENGTH_LONG).show();
            return;
        }
        String clean = TranscriptStore.sanitizeName(name);
        Toast.makeText(this, clean.isEmpty() ? getString(R.string.overlay_saved_by_date)
                : getString(R.string.overlay_saved_named, clean), Toast.LENGTH_SHORT).show();
        closeNameRow();
    }

    /**
     * Shows the overlay programmatically.
     */
    public static void showOverlay() {
        if (instance != null) {
            instance.resetState();
            instance.runOnUi(() -> instance.setOverlayVisible(true));
        }
    }
    /**
     * Hides the overlay programmatically.
     */
    public static void hideOverlay() {
        if (instance != null) {
            instance.runOnUi(() -> instance.setOverlayVisible(false));
        }
    }
    /**
     * Handles incoming subtitle text with minimum display duration enforcement.
     *
     * @param text new subtitle text
     */
    private void handleTextUpdate(String text) {
        if (!overlayVisible) return;

        long delay;
        synchronized (this) {
            pendingText = text;
            if (waitingTochange) return; // already scheduled
            waitingTochange = true;
            delay = Math.max(0, MINTIMESTAY + lastUpdateTime - System.currentTimeMillis());
        }
        handler.postDelayed(applyRunnable, delay);
    }
    /**
     * Applies the pending subtitle text to the overlay.
     * Adds directionality markers based on text content.
     */
    private void applyPendingSubtitle() {
        String text;
        synchronized (this) {
            waitingTochange = false;
            if (pendingText == null) return;
            lastUpdateTime = System.currentTimeMillis();
            text = pendingText;
        }

        liveText = text;
        // renderLive wraps the text with directional markers (RTL/LTR)
        renderLive();
    }

    private final BroadcastReceiver screenOnReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            catchUp();
        }
    };

    /**
     * Screen is back on: show the newest words at once (no minimum display time) and jump to the
     * newest line, since layout may not have run while the screen was off.
     */
    private void catchUp() {
        if (!overlayVisible) return;
        handler.removeCallbacks(applyRunnable);
        applyPendingSubtitle();
        if (expanded && !editing) renderHistory(true);
        Log.d(TAG, "catchUp: history=" + history.lines().size() + ", live=" + !liveText.isEmpty());
    }

    /**
     * Resets pending text state.
     */
    private void resetState() {
        synchronized (this) {
            instance.pendingText = null;
            instance.waitingTochange = false;
        }
    }

    /**
     * Posts a runnable to the main thread.
     *
     * @param r Runnable task
     */
    private void runOnUi(Runnable r) {
        handler.post(r);
    }

    /**
     * Shows or hides the overlay view.
     *
     * @param visible true to show, false to hide
     */
    private void setOverlayVisible(boolean visible) {
        if (visible == overlayVisible) return;
        overlayVisible = visible;
        try {
            if (visible) {
                liveText = "";
                history.forgetOverlap();
                setExpanded(true);
                updateAttached();
            } else {
                setExpanded(false);
                updateAttached();
            }
        } catch (IllegalArgumentException e) {
            Log.w(TAG, "Overlay view state changed unexpectedly", e);
        }
    }

    /**
     * Service lifecycle: called when service is created.
     * Initializes overlay, notification, screen metrics, and drag behavior.
     */
    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        // Create notification channel and start foreground service
        createNotificationChannel();
        startForeground(NOTIFICATION_ID, createNotification());
        // Initialize WindowManager and inflate overlay layout
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        overlayView = LayoutInflater.from(this)
                .inflate(R.layout.overlay_layout, null);
        overlayText = overlayView.findViewById(R.id.overlay_text);
        overlayRoot = overlayView.findViewById(R.id.overlay_root);
        headerRow = overlayView.findViewById(R.id.overlay_header);
        btnToggle = overlayView.findViewById(R.id.overlay_btn_toggle);
        btnClear = overlayView.findViewById(R.id.overlay_btn_clear);
        btnOff = overlayView.findViewById(R.id.overlay_btn_off);
        btnSave = overlayView.findViewById(R.id.overlay_btn_save);
        btnEdit = overlayView.findViewById(R.id.overlay_btn_edit);
        btnEdit.setOnClickListener(v -> openEditor());
        toolsRow = overlayView.findViewById(R.id.overlay_tools);
        editor = new CaptionEditor(overlayView, () -> {
            if (commitEdit()) endEdit();
        }, this::endEdit);
        nameRow = overlayView.findViewById(R.id.overlay_name_row);
        nameInput = overlayView.findViewById(R.id.overlay_name_input);
        nameTitle = overlayView.findViewById(R.id.overlay_name_title);
        historyScroll = overlayView.findViewById(R.id.overlay_history_scroll);
        historyText = overlayView.findViewById(R.id.overlay_history);
        historyText.setMovementMethod(LinkMovementMethod.getInstance()); // tappable speaker names
        historyText.setHighlightColor(Color.TRANSPARENT);
        // The movement method made it focusable: scrolling to the end would then take the keyboard
        // away from the name being typed
        historyText.setFocusable(false);
        basePaddingPx = overlayRoot.getPaddingLeft();
        btnOff.setOnClickListener(v -> {
            keepTypedName();
            FloatingToggleButtonService.turnOff();
        });
        btnSave.setOnClickListener(v -> {
            if (nameRowOpen && namedSpeakers == null) closeNameRow(); else openNameRow();
        });
        overlayView.findViewById(R.id.overlay_name_ok).setOnClickListener(v -> commitName());
        overlayView.findViewById(R.id.overlay_name_cancel).setOnClickListener(v -> closeNameRow());
        nameInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                commitName();
                return true;
            }
            return false;
        });
        btnToggle.setOnClickListener(v -> setExpanded(!expanded));
        btnClear.setOnClickListener(v -> {
            TranscriptRecorder.getInstance(this).startNew();
            refreshHistory();
            renderLive();
        });
        overlayView.findViewById(R.id.overlay_btn_folder).setOnClickListener(v -> openSaved(this));
        overlayView.findViewById(R.id.overlay_btn_copy).setOnClickListener(v -> copyAll());
        historyText.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                touchX = event.getX();
                touchY = event.getY();
            }
            return false;
        });
        historyText.setOnLongClickListener(v -> {
            int offset = historyText.getOffsetForPosition(touchX, touchY);
            java.util.List<String> lines = history.sessionLines();
            if (lines.isEmpty()) return false;
            int index = -1;
            for (int i = 0; i < rowStarts.size(); i++) {
                if (rowStarts.get(i) <= offset) index = i;
                else break;
            }
            if (index >= lines.size()) index = lines.size() - 1;
            if (index < 0) index = 0;
            openEditor(index);
            return true;
        });
        String defaultText = getString(R.string.subtitle);
        overlayText.setText(defaultText);

        // Compute screen dimensions and margins
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int screenW = dm.widthPixels;
        screenWidth = dm.widthPixels;
        screenHeight = dm.heightPixels;

        marginPx = (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 24, dm);
        int marginHorizontal = marginPx;
        int fixedW = screenW - 2 * marginHorizontal;


        // Prepare overlay layout params
        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ?
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY :
                        WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON // only while the overlay is shown
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        int offsetDp = 320; // below the floating on/off toggle so it stays reachable
        initialOffsetPx = (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, offsetDp, dm);
        params.y = initialOffsetPx;
        compactY = initialOffsetPx;
        // Attach vertical drag behavior to the header row only
        makeDraggableVertical(headerRow, params, dm);

        IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_ON);
        screen.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screenOnReceiver, screen);
    }

    /**
     * Allows vertical dragging of the overlay within screen bounds.
     *
     * @param view overlay view
     * @param p layout parameters to update
     * @param dm display metrics
     */
    private void makeDraggableVertical(View view,
                                       WindowManager.LayoutParams p,
                                       DisplayMetrics dm) {
        view.setOnTouchListener((v, event) -> {
            if (expanded) return false;
            if (event.getAction() == MotionEvent.ACTION_MOVE) {
                int h = overlayView.getHeight();
                int newY = (int) (event.getRawY() - h / 2);
                p.y = Math.max(marginPx,
                        Math.min(newY,
                                screenHeight - h - marginPx));
                compactY = p.y;
                pushLayout();
            }
            return true;
        });
    }

    /**
     * Service start command callback.
     * Ensures overlay is visible.
     */
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        setOverlayVisible(true);
        return START_STICKY;
    }
    /**
     * Cleans up overlay and handler callbacks when service is destroyed.
     */
    @Override
    public void onDestroy() {
        super.onDestroy();
        unregisterReceiver(screenOnReceiver);
        keepTypedName();
        commitEdit();
        endEdit();
        handler.removeCallbacksAndMessages(null);
        if (overlayView.getParent() != null) {
            try {
                windowManager.removeViewImmediate(overlayView);
            } catch (IllegalArgumentException e) {
                Log.w(TAG, "Tried to updateViewLayout but view not attached", e);
            }
        }
        if (instance != null) {
            instance.resetState();
        }
        instance = null;
    }
    /**
     * Handles configuration changes, e.g., screen rotation.
     * Adjusts overlay width and vertical position.
     */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenWidth = dm.widthPixels;
        screenHeight = dm.heightPixels;

        if (expanded) {
            applyExpandedGeometry();
            overlayRoot.setPadding(basePaddingPx, basePaddingPx + statusBarHeight(),
                    basePaddingPx, basePaddingPx);
            pushLayout();
            return;
        }

        if (newConfig.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            // Landscape: width = half of screen, vertically clamped at bottom
            params.width = screenWidth / 2;
            overlayView.post(() -> {
                params.y = screenHeight - overlayView.getHeight() - marginPx;
                params.y = Math.max(marginPx,
                        Math.min(params.y,
                                screenHeight - overlayView.getHeight() - marginPx));
                if (overlayView.getParent() != null) {
                    try {
                        windowManager.updateViewLayout(overlayView, params);
                    } catch (IllegalArgumentException e) {
                        Log.w(TAG, "Subtitle view not attached, skipping updateLayout()", e);
                    }
                }
            });
        } else {
            // Portrait: full width and restore initial vertical offset
            params.width = WindowManager.LayoutParams.MATCH_PARENT;
            params.y = initialOffsetPx;
            if (overlayView.getParent() != null) {
                try {
                    windowManager.updateViewLayout(overlayView, params);
                } catch (IllegalArgumentException e) {
                    Log.w(TAG, "Subtitle view not attached, skipping updateLayout()", e);
                }
            }
        }
    }


    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null; // Not a bound service
    }
    /**
     * Creates the foreground service notification.
     *
     * @return Notification instance
     */
    private Notification createNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("subtitles")
                .setContentText("Overlay service running")
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }
    /**
     * Creates a notification channel for Android O+ to support foreground service.
     */
    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Subtitle Overlay", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
    }
}