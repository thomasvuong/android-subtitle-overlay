package com.example.subtitles.view.overlay;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LiveFollowerTest {
    private static final int NEAR = 100;

    @Test
    public void atEndKeepsFollowing() {
        assertTrue(LiveFollower.stillFollowing(true, 500, 500, 0, NEAR));
    }

    @Test
    public void scrolledUpBeyondNearStops() {
        assertFalse(LiveFollower.stillFollowing(true, 500, 300, 400, NEAR));
    }

    @Test
    public void scrolledUpWithinNearStillFollows() {
        assertTrue(LiveFollower.stillFollowing(true, 500, 450, 50, NEAR));
    }

    @Test
    public void scrollingDownButNotAtEndStaysNotFollowing() {
        assertFalse(LiveFollower.stillFollowing(false, 300, 350, 400, NEAR));
    }

    @Test
    public void reachingEndResumes() {
        assertTrue(LiveFollower.stillFollowing(false, 300, 650, 0, NEAR));
    }

    @Test
    public void contentGrowthKeepsFollowing() {
        assertTrue(LiveFollower.stillFollowing(true, 500, 500, 400, NEAR));
    }

    @Test
    public void contentGrowthDoesNotResumeWhenReadingBack() {
        assertFalse(LiveFollower.stillFollowing(false, 300, 300, 400, NEAR));
    }
}
