package com.example.subtitles.util;

/**
 * Decides when MainActivity may start the subtitles by itself. Pure Java so it can be unit tested.
 *
 * <p>A request is made on every onStart (cold start or return from the background). It fires at
 * most once, and only while the activity is started and both the pipeline and the models are
 * ready. Returning from a screen MainActivity itself launched (settings, saved list, permission or
 * consent screens) never makes a request, so "Tắt" and a denied permission are respected.
 */
public final class AutoStartGate {

    private boolean started;
    private boolean pipelineReady;
    private boolean modelsReady;
    private boolean pending;
    private boolean skipNextStart;
    private boolean stoppedSinceChildLaunch;

    /** A configuration change must not restart what the user turned off. */
    public void onCreate(boolean keepOff) {
        skipNextStart = keepOff;
    }

    public void onStart() {
        started = true;
        if (skipNextStart) {
            skipNextStart = false;
            pending = false;
        } else {
            pending = true;
        }
    }

    public void onStop() {
        started = false;
        pending = false;
        if (skipNextStart) stoppedSinceChildLaunch = true;
    }

    /** A child that never stopped us (e.g. a system dialog) must not swallow the next real start. */
    public void onResume() {
        if (skipNextStart && !stoppedSinceChildLaunch) skipNextStart = false;
    }

    /** Call right before launching any other screen from MainActivity. */
    public void markChildLaunch() {
        skipNextStart = true;
        stoppedSinceChildLaunch = false;
    }

    public void setPipelineReady() {
        pipelineReady = true;
    }

    public void setModelsReady() {
        modelsReady = true;
    }

    /** True exactly once per request, when everything needed is in place. */
    public boolean shouldFire() {
        if (pending && started && pipelineReady && modelsReady) {
            pending = false;
            return true;
        }
        return false;
    }
}
