package com.example.subtitles.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

public class AutoStartGateTest {

    private AutoStartGate gate;

    @Before
    public void setUp() {
        gate = new AutoStartGate();
        gate.onCreate(false);
    }

    private void ready() {
        gate.setPipelineReady();
        gate.setModelsReady();
    }

    @Test
    public void coldStartWaitsForPipelineThenFiresOnce() {
        gate.onStart();
        assertFalse(gate.shouldFire());
        gate.setModelsReady();
        assertFalse(gate.shouldFire());
        gate.setPipelineReady();
        assertTrue(gate.shouldFire());
        assertFalse(gate.shouldFire());
        gate.onResume();
        assertFalse(gate.shouldFire());
    }

    @Test
    public void returnFromBackgroundFiresAgain() {
        ready();
        gate.onStart();
        assertTrue(gate.shouldFire());
        gate.onStop();
        gate.onStart();
        assertTrue(gate.shouldFire());
    }

    @Test
    public void returnFromChildScreenDoesNotFire() {
        ready();
        gate.onStart();
        assertTrue(gate.shouldFire());
        gate.markChildLaunch();
        gate.onStop();
        gate.onStart();
        gate.onResume();
        assertFalse(gate.shouldFire());
        gate.onStop();
        gate.onStart();
        assertTrue(gate.shouldFire());
    }

    @Test
    public void childThatNeverStoppedUsDoesNotSwallowNextStart() {
        ready();
        gate.onStart();
        assertTrue(gate.shouldFire());
        gate.markChildLaunch();
        gate.onResume(); // system dialog closed, no stop in between
        gate.onStop();
        gate.onStart();
        assertTrue(gate.shouldFire());
    }

    @Test
    public void userTurnedOffWhileInFrontDoesNotFire() {
        ready();
        gate.onStart();
        assertTrue(gate.shouldFire());
        // user presses "Tắt": nothing in the gate changes, no new start happens
        gate.onResume();
        assertFalse(gate.shouldFire());
    }

    @Test
    public void recreationDoesNotFire() {
        gate = new AutoStartGate();
        gate.onCreate(true);
        ready();
        gate.onStart();
        assertFalse(gate.shouldFire());
        gate.onStop();
        gate.onStart();
        assertTrue(gate.shouldFire());
    }

    @Test
    public void leavingBeforeReadyDropsTheRequest() {
        gate.onStart();
        gate.onStop();
        ready();
        assertFalse(gate.shouldFire());
    }

    @Test
    public void notStartedNeverFires() {
        ready();
        assertFalse(gate.shouldFire());
    }
}
