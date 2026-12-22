package com.example.subtitles.view.screens;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.example.subtitles.R;
import com.example.subtitles.model.send.MacClient;
import com.example.subtitles.model.send.Pairing;
import com.example.subtitles.model.send.SendSettings;
import com.example.subtitles.model.send.UrlConnectionHttp;

import java.io.IOException;

/** The settings rows for sending sessions to the secretary through the owner's computer. */
final class SendSettingsSection {

    static final int REQUEST_NOTIFICATIONS = 4711;

    private final AppCompatActivity activity;
    private final SendSettings settings;
    private Switch autoSend;
    private TextView pairingState;
    private TextView pairingResult;
    private TextView testResult;
    private TextView advanced;
    private View advancedBody;

    SendSettingsSection(AppCompatActivity activity) {
        this.activity = activity;
        this.settings = new SendSettings(activity);
    }

    void setup() {
        autoSend = toggle(R.id.autoSendRow, R.string.send_auto);
        // On by default: with a built-in pairing the app sends without any setup.
        autoSend.setChecked(settings.autoSend() && settings.pairing() != null);
        autoSend.setOnCheckedChangeListener((btn, checked) -> onAutoSend(checked));

        Switch audio = toggle(R.id.sendAudioRow, R.string.send_audio);
        audio.setChecked(settings.sendAudio());
        audio.setOnCheckedChangeListener((btn, checked) -> settings.setSendAudio(checked));

        pairingState = activity.findViewById(R.id.tvPairingState);
        pairingResult = activity.findViewById(R.id.tvPairingResult);
        testResult = activity.findViewById(R.id.tvTestResult);
        activity.findViewById(R.id.btnPastePairing).setOnClickListener(v -> pastePairing());
        activity.findViewById(R.id.btnTestConnection).setOnClickListener(v -> testConnection());
        advanced = activity.findViewById(R.id.tvSendAdvanced);
        advancedBody = activity.findViewById(R.id.sendAdvancedBody);
        advanced.setOnClickListener(v -> toggleAdvanced());
        showPairing();
    }

    private Switch toggle(int rowId, int label) {
        View row = activity.findViewById(rowId);
        TextView tv = row.findViewById(R.id.tvLabel);
        tv.setText(label);
        // The label is long: it takes what the switch leaves and wraps, so the switch stays on screen.
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.findViewById(R.id.btnHelp).setVisibility(View.GONE);
        return row.findViewById(R.id.switchValue);
    }

    private void toggleAdvanced() {
        boolean open = advancedBody.getVisibility() != View.VISIBLE;
        advancedBody.setVisibility(open ? View.VISIBLE : View.GONE);
        advanced.setText(open ? R.string.send_advanced_open : R.string.send_advanced_closed);
    }

    private void onAutoSend(boolean checked) {
        if (checked && settings.pairing() == null) {
            show(testResult, activity.getString(R.string.send_need_pairing));
            autoSend.setChecked(false); // calls this again with false
            return;
        }
        settings.setAutoSend(checked);
        if (checked) askForNotifications();
    }

    /** The e-mail fallback is offered by a notification. */
    private void askForNotifications() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) return;
        ActivityCompat.requestPermissions(activity,
                new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
    }

    void onNotificationsAnswer(boolean granted) {
        if (!granted) show(testResult, activity.getString(R.string.send_notifications_off));
    }

    private void pastePairing() {
        String clip = clipboardText();
        if (Pairing.parse(clip) != null) {
            save(clip);
            return;
        }
        EditText input = new EditText(activity);
        input.setHint(R.string.send_paste_hint);
        input.setSingleLine(false);
        input.setMinLines(2);
        new AlertDialog.Builder(activity)
                .setTitle(R.string.send_paste_title)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String code = input.getText().toString();
                    if (Pairing.parse(code) != null) save(code);
                    else show(pairingResult, activity.getString(R.string.send_pairing_bad));
                })
                .setNegativeButton(R.string.saved_cancel, null)
                .show();
    }

    private String clipboardText() {
        ClipboardManager cm = activity.getSystemService(ClipboardManager.class);
        if (cm == null || !cm.hasPrimaryClip()) return null;
        ClipData data = cm.getPrimaryClip();
        if (data == null || data.getItemCount() == 0) return null;
        CharSequence text = data.getItemAt(0).coerceToText(activity);
        return text == null ? null : text.toString();
    }

    private void save(String code) {
        settings.savePairing(code);
        show(pairingResult, activity.getString(R.string.send_pairing_saved));
        showPairing();
        autoSend.setChecked(settings.autoSend()); // was held off while there was no pairing
    }

    /** Built-in or pasted, the reader only needs to know whether the home computer is set up. */
    private void showPairing() {
        pairingState.setText(settings.pairing() == null
                ? R.string.send_not_paired : R.string.send_paired);
    }

    private void testConnection() {
        Pairing p = settings.pairing();
        if (p == null) {
            show(testResult, activity.getString(R.string.send_need_pairing));
            return;
        }
        show(testResult, activity.getString(R.string.send_testing));
        new Thread(() -> {
            String result;
            try {
                new MacClient(p, new UrlConnectionHttp(), settings).checkHealth();
                result = activity.getString(R.string.send_test_ok);
            } catch (IOException | RuntimeException e) {
                String why = activity.getString(SendCheckReason.of(e));
                result = activity.getString(R.string.send_test_failed, why);
            }
            String shown = result;
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) show(testResult, shown);
            });
        }, "send-test").start();
    }

    private static void show(TextView view, String text) {
        view.setText(text);
        view.setVisibility(View.VISIBLE);
    }
}
