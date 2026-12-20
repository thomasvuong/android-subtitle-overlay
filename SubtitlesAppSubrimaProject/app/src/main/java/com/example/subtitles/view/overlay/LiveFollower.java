package com.example.subtitles.view.overlay;

import android.util.TypedValue;
import android.view.View;
import android.widget.ScrollView;

/** Keeps a caption ScrollView at its end until the reader scrolls up; shows a button to jump back. */
final class LiveFollower {
    private static final int NEAR_DP = 48;

    private final ScrollView scroll;
    private final View button;
    private final int near;
    private boolean following = true;

    LiveFollower(ScrollView scroll, View button) {
        this.scroll = scroll;
        this.button = button;
        this.near = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, NEAR_DP,
                scroll.getResources().getDisplayMetrics());
        scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) ->
                setFollowing(stillFollowing(following, oldY, y, toEnd(), near)));
        View.OnLayoutChangeListener onLayout = (v, l, t, r, b, ol, ot, or, ob) -> {
            if (following) scrollToEnd();
            else if (toEnd() <= near) setFollowing(true);
        };
        scroll.addOnLayoutChangeListener(onLayout);
        if (scroll.getChildCount() > 0) scroll.getChildAt(0).addOnLayoutChangeListener(onLayout);
        button.setOnClickListener(v -> follow());
        setFollowing(true);
    }

    /**
     * Whether the view still follows the end. The app only ever scrolls down to the end, so an
     * upward move away from the end is the reader's; reaching the end resumes following.
     */
    static boolean stillFollowing(boolean following, int oldY, int newY, int toEnd, int near) {
        if (toEnd <= near) return true;
        if (newY < oldY) return false;
        return following;
    }

    /** Jumps to the end at once and follows again. */
    void follow() {
        scroll.fling(0);
        setFollowing(true);
        scrollToEnd();
    }

    private void setFollowing(boolean value) {
        following = value;
        button.setVisibility(value ? View.GONE : View.VISIBLE);
    }

    private int toEnd() {
        View child = scroll.getChildAt(0);
        if (child == null) return 0;
        return child.getBottom() + scroll.getPaddingBottom() - (scroll.getScrollY() + scroll.getHeight());
    }

    /** Posted so it runs after the layout pass; scrollTo leaves focus alone, unlike fullScroll. */
    private void scrollToEnd() {
        scroll.post(() -> scroll.scrollTo(0, Math.max(0, scroll.getScrollY() + toEnd())));
    }
}
