package com.example.subtitles;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AlertDialog;

import com.example.subtitles.model.audio.AudioCaptureService;
import com.example.subtitles.model.audio.StreamAudioCapturer;
import com.example.subtitles.model.send.SendSettings;
import com.example.subtitles.util.AssetUtils;
import com.example.subtitles.view.overlay.FloatingToggleButtonService;
import com.example.subtitles.view.overlay.SubtitleOverlayService;
import com.example.subtitles.util.AutoStartGate;
import com.example.subtitles.view_model.MainPipeline;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * MainActivity is the central activity of the application.
 *
 * Responsibilities:
 * 1. Handles user interactions to start/stop subtitles.
 * 2. Manages permissions for audio recording, overlay, and screen capture.
 * 3. Initializes and manages the MainPipeline for transcription and translation.
 * 4. Coordinates the overlay services (subtitle display and floating toggle button).
 * 5. Listens to broadcasts from background services to react when ready.
 */
public class MainActivity extends AppCompatActivity {
    private static final String TAG = "MainActivity";

    /// Saved state: recreated by a configuration change while the subtitles were off
    private static final String STATE_KEEP_OFF = "keep_off";

    /// Request codes
    private static final int REQUEST_RECORD_AUDIO = 1001;
    private static final int REQUEST_NOTIFICATIONS = 1002;
    /// Set once the notification permission was asked, so it is never asked again on start
    private static final String PREF_NOTIFICATIONS_ASKED = "pref_notifications_asked";
    private static final int SYSTEM_ALERT_WINDOW_PERMISSION = 5678;

    /// System service for screen capture
    private MediaProjectionManager projectionManager;

    /// Core pipeline for audio capture, transcription, and translation
    private MainPipeline pipeline;

    /// Main UI toggle button to start/stop subtitles
    private ImageButton mainButton;

    /// Tracks whether secondary button/overlay is displayed
    private boolean showSec = false;

    /// Tracks whether transcription pipeline is running
    private boolean running = false;

    /// Store MediaProjection permission result data
    private Intent projectionData = null;
    private int projectionResultCode = -1;

    /// Activity Result Launchers for permissions
    private ActivityResultLauncher<Intent> overlayPermissionLauncher;
    private ActivityResultLauncher<Intent> screenCaptureLauncher;

    /// Indicates if background services are initialized and ready
    private boolean serviceIsReady = false;

    /// Audio source (mic or playback) the capture service was last started with; null = never
    private Boolean serviceMicMode = null;

    /// Decides when opening the app may start the subtitles by itself
    private final AutoStartGate autoStartGate = new AutoStartGate();

    /// Set when the floating switch must be turned on as soon as its service has a listener
    private boolean pendingTurnOn = false;

    /// True once the extra-model download flow has been started in this activity
    private boolean modelFlowStarted = false;

    /// Tracks whether startup was requested before RECORD_AUDIO was granted
    private boolean pendingStartAfterAudioPermission = false;

    /// Synchronization lock for UI and service calls
    private final Object lock = new Object();

    /// Non-cancelable loading dialog while required runtime models are downloaded
    private AlertDialog modelDownloadDialog;

    /**
     * BroadcastReceiver to listen for ACTION_SERVICE_READY
     * This is sent when the background audio capture or overlay service is ready.
     */
    private final BroadcastReceiver serviceReadyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if ("com.example.subtitles.ACTION_SERVICE_READY".equals(intent.getAction())) {
                Log.d(TAG, "Received ACTION_SERVICE_READY broadcast");
                final boolean serviceOk = intent.getBooleanExtra("ok", true);
                serviceIsReady = serviceOk;
                logUiState("serviceReadyReceiver:onReceive");

                runOnUiThread(() -> {
                    if (!serviceOk) {
                        Toast.makeText(MainActivity.this,
                                "Could not start audio capture", Toast.LENGTH_LONG).show();
                    }
                    // If overlay and (screen capture permission or mic mode) are OK and secondary button not shown, start it
                    if (serviceOk && !showSec && hasProjectionPermission() && Settings.canDrawOverlays(MainActivity.this)) {
                        Log.d(TAG, "Service ready and permissions OK, starting transcription");
                        synchronized (lock) {
                            startSecoundryButton(projectionResultCode, projectionData);
                        }
                    } else {
                        // Otherwise, reset the main button UI
                        Log.d(TAG, "Service ready received but UI preconditions were not met, resetting button");
                        resetTranscriptionButton();
                    }
                });
            }
        }
    };

    /**
     * BroadcastReceiver to listen for FloatingToggleButtonService readiness
     * Registers the on/off listener for user interaction with floating button.
     */
    private final BroadcastReceiver toggleServiceReadyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if ("com.example.subtitles.ACTION_TOGGLE_SERVICE_READY".equals(intent.getAction())) {
                Log.d(TAG, "Received ACTION_TOGGLE_SERVICE_READY broadcast");
                // Always (re)register: every new service instance starts without a listener.
                registerToggleListener();
                if (pendingTurnOn) {
                    pendingTurnOn = false;
                    FloatingToggleButtonService.turnOn();
                }
            }
        }
    };


    /** Attaches this activity's on/off handling to the floating switch of the live service. */
    private void registerToggleListener() {
        FloatingToggleButtonService.registerListener(isOn -> {
            Log.d(TAG, "Floating toggle changed: isOn=" + isOn);
            runOnUiThread(() -> {
                synchronized (lock) {
                    if (isOn) startTranscription(projectionResultCode, projectionData);
                    else stopTranscription();
                }
            });
        });
    }

    /** Floating "✕" asked to quit: stop everything started from here and close the task. */
    private final BroadcastReceiver quitReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            Log.d(TAG, "Received ACTION_QUIT_APP, finishing");
            synchronized (lock) {
                stopSecoundryButton();
                stopTranscription();
            }
            finishAndRemoveTask();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Only a config change after "Tắt" stays off; a restore after process death is a normal open.
        autoStartGate.onCreate(savedInstanceState != null && savedInstanceState.getBoolean(STATE_KEEP_OFF));
        setContentView(R.layout.activity_main);
        applyDefaultPrefs();
        // Initialize UI components
        mainButton = findViewById(R.id.toggleMainButton);
        // Initialize MediaProjectionManager for screen capture requests
        projectionManager = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);

        // Register broadcast receivers
        IntentFilter filter = new IntentFilter("com.example.subtitles.ACTION_SERVICE_READY");
        LocalBroadcastManager.getInstance(this).registerReceiver(serviceReadyReceiver, filter);

        LocalBroadcastManager.getInstance(this).registerReceiver(toggleServiceReadyReceiver,
                new IntentFilter("com.example.subtitles.ACTION_TOGGLE_SERVICE_READY"));

        LocalBroadcastManager.getInstance(this).registerReceiver(quitReceiver,
                new IntentFilter(FloatingToggleButtonService.ACTION_QUIT_APP));

        // Request audio recording permission if not granted
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            // Granting continues the automatic start (see onRequestPermissionsResult).
            pendingStartAfterAudioPermission = true;
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.RECORD_AUDIO},
                    REQUEST_RECORD_AUDIO
            );
        } else {
            askForNotificationsOnce();
        }

        // Initialize the MainPipeline in a background thread
        ExecutorService exec = Executors.newSingleThreadExecutor();
        exec.execute(() -> {
            try {
                long t0 = System.currentTimeMillis();
                MainPipeline bgPipeline = new MainPipeline(this);
                long dt = System.currentTimeMillis() - t0;
                Log.d(TAG, "Pipeline init took " + dt + "ms");
                runOnUiThread(() -> {
                    pipeline = bgPipeline;
                    mainButton.setEnabled(true); // Enable button after pipeline is ready
                    autoStartGate.setPipelineReady();
                    tryAutoStart();
                });
            } catch (IOException e) {
                runOnUiThread(() -> {
                    Toast.makeText(this, "Failed to init pipeline: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    finish(); // Close activity if pipeline fails to initialize
                });
            }
        });

        // Register ActivityResultLauncher for overlay permission
        overlayPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    Log.d(TAG, "overlayPermissionLauncher result received, canDrawOverlays="
                            + Settings.canDrawOverlays(this));
                    if (Settings.canDrawOverlays(this)) {
                        continueAfterOverlayPermission();
                    } else {
                        Toast.makeText(this, "Overlay permission denied", Toast.LENGTH_SHORT).show();
                        resetTranscriptionButton();
                    }
                });


        // Register ActivityResultLauncher for screen capture permission
        screenCaptureLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    Log.d(TAG, "ScreenCaptureLauncher result code: " + result.getResultCode() + ", data: " + result.getData());
                    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                        projectionResultCode = result.getResultCode();
                        projectionData = result.getData();
                        Log.d(TAG, "Projection permission granted, saving data");

                        startAudioCaptureService("screenCaptureLauncher");

                    } else {
                        Log.d(TAG, "Projection permission denied or data null");
                        Toast.makeText(this, "Capture permission denied", Toast.LENGTH_SHORT).show();
                        resetTranscriptionButton();
                    }
                });
        // Setup main toggle button click listener
        mainButton.setImageResource(R.drawable.turn_on);
        mainButton.setOnClickListener(v -> {
            logUiState("mainButton:onClick:before");
            mainButton.setEnabled(false); // Disable until action completes
            if (!showSec) {
                beginSubtitleStartupFlow();
            } else if (!running) {
                // Switched off with "Tắt": the floating switch is still there, just turn it on.
                mainButton.setEnabled(true);
                FloatingToggleButtonService.turnOn();
            } else {
                // Stop secondary button & transcription
                synchronized (lock) {
                    stopSecoundryButton();
                }
            }
        });
        // Settings button to open SettingsActivity
        ImageButton settingsButton = findViewById(R.id.settingsButton);
        settingsButton.setOnClickListener(v -> {
            autoStartGate.markChildLaunch();
            Intent intent = new Intent(MainActivity.this, com.example.subtitles.view.screens.SettingsActivity.class);
            startActivity(intent);
        });

        findViewById(R.id.savedButton).setOnClickListener(v -> {
            autoStartGate.markChildLaunch();
            startActivity(new Intent(MainActivity.this,
                    com.example.subtitles.view.screens.TranscriptListActivity.class));
        });

        if (needsExtraModels()) startModelDownloadFlow(); else autoStartGate.setModelsReady();

    }

    /**
     * ---------------------------------------------------------------------
     * Starts runtime model availability workflow.
     * ---------------------------------------------------------------------
     *
     * UI flow:
     * 1. Show non-cancelable loading dialog.
     * 2. Ensure required models exist (download missing ones).
     * 3. Continue app initialization only after success.
     * 4. Show actionable error UI (Retry / Close) on failure.
     */
    private void startModelDownloadFlow() {
        modelFlowStarted = true;
        showModelDownloadDialog();

        AssetUtils.ensureRuntimeModelsDownloaded(this, new AssetUtils.ModelDownloadCallback() {
            @Override
            public void onProgress(String modelName, int percentage) {
                updateModelDownloadMessage("Downloading " + modelName + " (" + percentage + "%)");
            }

            @Override
            public void onSuccess() {
                dismissModelDownloadDialog();
                autoStartGate.setModelsReady();
                tryAutoStart();
            }

            @Override
            public void onError(String errorMessage) {
                dismissModelDownloadDialog();
                Toast.makeText(MainActivity.this, errorMessage, Toast.LENGTH_LONG).show();

                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Model Download Failed")
                        .setMessage(errorMessage)
                        .setCancelable(false)
                        .setPositiveButton("Retry", (dialog, which) -> startModelDownloadFlow())
                        .setNegativeButton("Close", (dialog, which) -> finish())
                        .show();
            }
        });
    }


    /**
     * Creates/shows non-cancelable progress dialog for model preparation.
     */
    private void showModelDownloadDialog() {
        if (modelDownloadDialog != null && modelDownloadDialog.isShowing()) {
            return;
        }
        modelDownloadDialog = new AlertDialog.Builder(this)
                .setTitle("Preparing AI Models")
                .setMessage("Checking model files...")
                .setCancelable(false)
                .create();
        modelDownloadDialog.show();
    }

    /**
     * Updates message text of the model download dialog.
     *
     * @param message UI status text (model name + percentage)
     */
    private void updateModelDownloadMessage(String message) {
        if (modelDownloadDialog != null && modelDownloadDialog.isShowing()) {
            modelDownloadDialog.setMessage(message);
        }
    }

    /**
     * Safely dismisses model progress dialog if currently visible.
     */
    private void dismissModelDownloadDialog() {
        if (modelDownloadDialog != null && modelDownloadDialog.isShowing()) {
            modelDownloadDialog.dismiss();
        }
    }

    /**
     * Resets the main button UI (icon and enabled state)
     */
    private void resetTranscriptionButton() {
        Log.d(TAG, "resetTranscriptionButton()");
        mainButton.setEnabled(true);
        mainButton.setImageResource(R.drawable.turn_on);
        logUiState("resetTranscriptionButton:after");
    }

    /**
     * Logs the relevant UI and permission state for debugging startup transitions.
     */
    private void logUiState(String source) {
        Log.d(TAG, source
                + " | showSec=" + showSec
                + ", running=" + running
                + ", serviceIsReady=" + serviceIsReady
                + ", hasProjectionPermission=" + hasProjectionPermission()
                + ", canDrawOverlays=" + Settings.canDrawOverlays(this)
                + ", mainButtonEnabled=" + (mainButton != null && mainButton.isEnabled())
                + ", pendingStartAfterAudioPermission=" + pendingStartAfterAudioPermission);
    }

    /**
     * Handles the main-button start flow across runtime permissions and service readiness.
     */
    private void beginSubtitleStartupFlow() {
        logUiState("beginSubtitleStartupFlow:entered");
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            Log.d(TAG, "RECORD_AUDIO missing, deferring startup");
            if (!pendingStartAfterAudioPermission) {
                // onCreate already asked once; do not stack a second request.
                pendingStartAfterAudioPermission = true;
                Toast.makeText(this,
                        "Please grant audio permission first",
                        Toast.LENGTH_SHORT).show();
                ActivityCompat.requestPermissions(
                        this,
                        new String[]{Manifest.permission.RECORD_AUDIO},
                        REQUEST_RECORD_AUDIO
                );
            }
            return;
        }

        if (!hasProjectionPermission() || !Settings.canDrawOverlays(this)) {
            Log.d(TAG, "Projection or overlay permission missing, starting permission flow");
            startProjectionRequest();
            return;
        }

        if (!serviceIsReady || serviceMicMode == null
                || serviceMicMode != StreamAudioCapturer.isMicMode(this)) {
            Log.d(TAG, "Permissions are ready but AudioCaptureService is not ready yet, starting service");
            startAudioCaptureService("beginSubtitleStartupFlow");
            return;
        }

        synchronized (lock) {
            startSecoundryButton(projectionResultCode, projectionData);
        }
    }

    /**
     * Starts overlay permission request flow and/or screen capture request
     */
    private void startProjectionRequest() {
        Log.d(TAG, "startProjectionRequest()");
        logUiState("startProjectionRequest:entered");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (!Settings.canDrawOverlays(this)) {
                Log.d(TAG, "Overlay permission missing, launching settings screen");
                Toast.makeText(this, R.string.need_overlay_permission, Toast.LENGTH_LONG).show();
                autoStartGate.markChildLaunch();
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                overlayPermissionLauncher.launch(intent);
                return;
            }

            Log.d(TAG, "Overlay permission already granted, continuing");
            continueAfterOverlayPermission();
        } else {
            Toast.makeText(this, "Requires Android 10+", Toast.LENGTH_SHORT).show();
            resetTranscriptionButton();
        }
    }
    /**
     * Checks if the capture precondition is met: always true in mic mode
     * (no screen-capture consent needed), otherwise a valid MediaProjection grant.
     */
    private boolean hasProjectionPermission() {
        if (StreamAudioCapturer.isMicMode(this)) return true;
        return projectionData != null && projectionResultCode == Activity.RESULT_OK;
    }

    /**
     * Next step once overlay permission is granted: mic mode starts the capture
     * service directly, playback mode asks for screen-capture consent first.
     */
    private void continueAfterOverlayPermission() {
        if (StreamAudioCapturer.isMicMode(this)) {
            startAudioCaptureService("overlayGranted(mic)");
        } else {
            requestScreenCapturePermission();
        }
    }

    /**
     * Writes first-run defaults for the hard-of-hearing Vietnamese use case.
     * Only keys that are still unset are written; existing choices are kept.
     */
    private void applyDefaultPrefs() {
        SharedPreferences prefs = getSharedPreferences("subrima_prefs", MODE_PRIVATE);
        SharedPreferences.Editor ed = prefs.edit();
        if (!prefs.contains(StreamAudioCapturer.PREF_AUDIO_SOURCE))
            ed.putString(StreamAudioCapturer.PREF_AUDIO_SOURCE, StreamAudioCapturer.SOURCE_MIC);
        if (!prefs.contains("pref_source_lang")) ed.putString("pref_source_lang", "vi");
        if (!prefs.contains("pref_subtitle_lang")) ed.putString("pref_subtitle_lang", "vi");
        if (!prefs.contains("pref_smart_correction")) ed.putBoolean("pref_smart_correction", false);
        ed.apply();
    }
    /**
     * Requests screen capture permission via MediaProjectionManager
     */
    private void requestScreenCapturePermission() {
        Log.d(TAG, "requestScreenCapturePermission()");
        Intent captureIntent = projectionManager.createScreenCaptureIntent();
        autoStartGate.markChildLaunch();
        screenCaptureLauncher.launch(captureIntent);
    }

    /**
     * Starts the audio capture foreground service using the stored projection grant.
     */
    private void startAudioCaptureService(String reason) {
        if (!hasProjectionPermission()) {
            Log.w(TAG, "startAudioCaptureService called without valid projection permission, reason=" + reason);
            resetTranscriptionButton();
            return;
        }

        serviceIsReady = false;
        serviceMicMode = StreamAudioCapturer.isMicMode(this);
        Intent serviceIntent = new Intent(this, AudioCaptureService.class);
        serviceIntent.putExtra("PROJECTION_CODE", projectionResultCode);
        serviceIntent.putExtra("PROJECTION_DATA", projectionData);

        Log.d(TAG, "Starting AudioCaptureService, reason=" + reason
                + ", projectionResultCode=" + projectionResultCode
                + ", projectionData=" + projectionData);

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent);
            } else {
                startService(serviceIntent);
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to start AudioCaptureService", e);
            Toast.makeText(this, "Failed to start audio capture service", Toast.LENGTH_SHORT).show();
            resetTranscriptionButton();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_RECORD_AUDIO) {
            Log.d(TAG, "onRequestPermissionsResult for RECORD_AUDIO, grantResultsLength=" + grantResults.length);
            if (grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Log.d(TAG, "RECORD_AUDIO permission granted");
                mainButton.setEnabled(true);
                if (pendingStartAfterAudioPermission) {
                    Log.d(TAG, "Continuing deferred startup after RECORD_AUDIO grant");
                    pendingStartAfterAudioPermission = false;
                    // Pipeline still loading: the auto-start gate continues once it is ready.
                    if (pipeline != null) beginSubtitleStartupFlow();
                } else {
                    logUiState("onRequestPermissionsResult:audioGrantedNoDeferredStart");
                }
            } else {
                pendingStartAfterAudioPermission = false;
                Toast.makeText(this,
                        "Audio capture permission is required for subtitles",
                        Toast.LENGTH_LONG).show();
                resetTranscriptionButton();
            }
            askForNotificationsOnce(); // after the mic question, so the two dialogs never overlap
        }
    }

    /**
     * Sessions are sent to the secretary automatically; when the home computer cannot be reached
     * a notification offers to send by e-mail, which needs this permission on Android 13+.
     * Asked once; a refusal changes nothing else and never holds up the subtitles.
     */
    private void askForNotificationsOnce() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) return;
        SendSettings send = new SendSettings(this);
        if (!send.autoSend() || send.pairing() == null) return;
        SharedPreferences prefs = getSharedPreferences(SendSettings.PREFS, MODE_PRIVATE);
        if (prefs.getBoolean(PREF_NOTIFICATIONS_ASKED, false)) return;
        prefs.edit().putBoolean(PREF_NOTIFICATIONS_ASKED, true).apply();
        ActivityCompat.requestPermissions(this,
                new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
    }

    @Override
    protected void onResume() {
        super.onResume();
        logUiState("onResume:entered");
        autoStartGate.onResume();
        // The user may just have picked another language or smart correction in settings.
        if (!modelFlowStarted && needsExtraModels()) startModelDownloadFlow();
        if(pipeline!=null) {
            pipeline.setParmeters();
        }
        // Stop transcription if overlay permission revoked
        if (!Settings.canDrawOverlays(this)) {
            if (showSec) {
                stopSecoundryButton();
                Toast.makeText(this, "Overlay permission revoked – transcription stopped", Toast.LENGTH_SHORT).show();
            }
            resetTranscriptionButton();
        }
    }


    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean(STATE_KEEP_OFF, isChangingConfigurations() && !running);
    }

    @Override
    protected void onStart() {
        super.onStart();
        autoStartGate.onStart();
        tryAutoStart();
        IntentFilter lock = new IntentFilter(Intent.ACTION_SCREEN_ON);
        lock.addAction(Intent.ACTION_SCREEN_OFF);
        lock.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(lockStateReceiver, lock);
        updateLockCaptions();
    }

    private final BroadcastReceiver lockStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateLockCaptions();
        }
    };

    /** While the phone is locked the overlay window is hidden by Android, so show the captions here. */
    private void updateLockCaptions() {
        ScrollView panel = findViewById(R.id.lockCaptions);
        TextView text = findViewById(R.id.lockCaptionsText);
        boolean show = running && getSystemService(KeyguardManager.class).isKeyguardLocked();
        panel.setVisibility(show ? View.VISIBLE : View.GONE);
        SubtitleOverlayService.setLockScreenMirror(!show ? null : captions -> {
            text.setText(captions);
            panel.post(() -> panel.scrollTo(0, text.getBottom())); // at once, no scroll animation
        });
    }

    @Override
    protected void onStop() {
        // Neither the screen going off nor a look at the saved files is leaving: "Tắt" must stay off.
        if (!getSystemService(PowerManager.class).isInteractive()
                || SubtitleOverlayService.isSuspended()) autoStartGate.markChildLaunch();
        autoStartGate.onStop();
        unregisterReceiver(lockStateReceiver);
        SubtitleOverlayService.setLockScreenMirror(null);
        super.onStop();
    }

    @Override
    protected void onPause() {
        super.onPause();
    }

    /**
     * Vietnamese recognition ships inside the APK. The ~140 MB of extra models (language detection,
     * Whisper, Vosk) only serve other source languages and smart correction.
     */
    private boolean needsExtraModels() {
        SharedPreferences prefs = getSharedPreferences("subrima_prefs", MODE_PRIVATE);
        return !"vi".equals(prefs.getString("pref_source_lang", "vi"))
                || prefs.getBoolean("pref_smart_correction", false);
    }

    /** Runs the start once when the gate says the app was just opened and everything is ready. */
    private void tryAutoStart() {
        if (!autoStartGate.shouldFire()) return;
        Log.d(TAG, "Auto start on open");
        if (showSec && running) {
            SubtitleOverlayService.expand(); // already listening: only make the window full size
        } else if (showSec) {
            FloatingToggleButtonService.turnOn();
        } else {
            beginSubtitleStartupFlow();
        }
    }


    /**
     * Initializes and displays the secondary floating toggle button.
     * Sets up listener for user to start/stop transcription.
     */
    private void startSecoundryButton(int resultCode, Intent data) {
        Log.d(TAG, "startSecoundryButton called with resultCode=" + resultCode + ", data=" + data);
        if (showSec) {
            Log.d(TAG, "startSecoundryButton ignored because showSec is already true");
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "startSecoundryButton aborted: overlay permission missing");
            Toast.makeText(this, "Overlay permission missing", Toast.LENGTH_SHORT).show();
            resetTranscriptionButton();
            return;
        }

        if (!hasProjectionPermission()) {
            Log.w(TAG, "startSecoundryButton aborted: screen capture permission missing");
            Toast.makeText(this, "Screen capture permission missing", Toast.LENGTH_SHORT).show();
            resetTranscriptionButton();
            return;
        }
        Intent overlayIntent = new Intent(this, FloatingToggleButtonService.class);
        try {
            new Handler(Looper.getMainLooper()).post(() -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(overlayIntent);
                } else {
                    startService(overlayIntent);
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "Failed to start FloatingToggleButtonService", e);
            resetTranscriptionButton();
            return;
        }

        showSec = true;
        FloatingToggleButtonService.showOverlay();
        if (FloatingToggleButtonService.isReadyForToggle()) {
            registerToggleListener();
            FloatingToggleButtonService.turnOn();
        } else {
            pendingTurnOn = true; // turned on when the service announces itself
        }
        mainButton.setImageResource(R.drawable.turn_off);
        mainButton.setEnabled(true);
        logUiState("startSecoundryButton:after");
    }

    /**
     * Stops the secondary floating button overlay and transcription
     */
    private void stopSecoundryButton() {
        Log.d(TAG, "stopSecoundryButton()");
        if(!showSec) return;
        showSec = false;
        pendingTurnOn = false;
        FloatingToggleButtonService.hideOverlay();
        stopTranscription();
        mainButton.setImageResource(R.drawable.turn_on);
        mainButton.setEnabled(true);
        logUiState("stopSecoundryButton:after");
    }
    /**
     * Starts the transcription pipeline and sets listener for updates/errors
     */
    @RequiresApi(api = Build.VERSION_CODES.Q)
    private void startTranscription(int resultCode, Intent data) {
        Log.d(TAG, "startTranscription called with resultCode=" + resultCode + ", data=" + data);
        if (running) return;
        running = true;
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Overlay permission missing", Toast.LENGTH_SHORT).show();
            running = false;
            return;
        }

        if (!hasProjectionPermission()) {
            Toast.makeText(this, "Screen capture permission missing", Toast.LENGTH_SHORT).show();
            running = false;
            return;
        }
        if (pipeline == null) {
            Log.e(TAG, "Pipeline not initialized yet");
            running = false;
            return;
        }

        try {
            pipeline.start();
            mainButton.setImageResource(R.drawable.turn_off);
            setShowWhenLocked(true); // captions reappear with the screen, before unlocking
            updateLockCaptions();
            pipeline.setListener(new MainPipeline.Listener() {
                @Override
                public void onLanguageDetected(String lang) {
                }

                @Override
                public void onTranscriptionUpdate(String text) {

                }

                @Override
                public void onTransltionUpdate(String text) {

                }

                @Override
                public void onError(String e) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this,
                            "Transcription error: " + e,
                            Toast.LENGTH_LONG).show());
                    Log.e("MainActivity", "Pipeline error: " + e);
                }
            });

        } catch (Exception e) {
            Toast.makeText(this, "Failed to start transcription", Toast.LENGTH_SHORT).show();
            running = false;
            Log.e("MainActivity", "startTranscription error", e);
        }
    }
    /**
     * Stops the transcription pipeline
     */
    private void stopTranscription() {
        Log.d(TAG, "stopTranscription()");
        if(!running) return;
        running = false;
        setShowWhenLocked(false);
        updateLockCaptions();
        if (pipeline == null) return;
        mainButton.setImageResource(R.drawable.turn_on);
        try {
            pipeline.stop();
        } catch (Exception e) {
            Toast.makeText(this, "Error stopping transcription", Toast.LENGTH_SHORT).show();
            Log.e("MainActivity", "stopTranscription error", e);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        dismissModelDownloadDialog();
        // Stop overlay services
        stopService(new Intent(this, FloatingToggleButtonService.class));
        stopService(new Intent(this, AudioCaptureService.class));
        stopService(new Intent(this, SubtitleOverlayService.class));
        // Unregister broadcast receivers
        LocalBroadcastManager.getInstance(this).unregisterReceiver(serviceReadyReceiver);
        LocalBroadcastManager.getInstance(this).unregisterReceiver(toggleServiceReadyReceiver);
        LocalBroadcastManager.getInstance(this).unregisterReceiver(quitReceiver);
        // Destroy pipeline resources
        if (pipeline != null) pipeline.destroy();
    }
}
