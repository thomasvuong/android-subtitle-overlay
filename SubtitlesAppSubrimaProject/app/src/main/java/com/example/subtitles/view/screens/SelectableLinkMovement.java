package com.example.subtitles.view.screens;

import android.text.Layout;
import android.text.Spannable;
import android.text.method.ArrowKeyMovementMethod;
import android.text.style.ClickableSpan;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.TextView;

/**
 * Lets tappable spans work in selectable text. LinkMovementMethod would switch selection off, so
 * this keeps the movement method of selectable text and only adds short taps.
 */
final class SelectableLinkMovement extends ArrowKeyMovementMethod {

    private float downX;
    private float downY;

    @Override
    public boolean onTouchEvent(TextView view, Spannable text, MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
        } else if (event.getActionMasked() == MotionEvent.ACTION_UP && isTap(view, event)) {
            ClickableSpan span = spanAt(view, text, event);
            if (span != null) {
                span.onClick(view);
                return true;
            }
        }
        return super.onTouchEvent(view, text, event);
    }

    private boolean isTap(TextView view, MotionEvent event) {
        int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        return Math.abs(event.getX() - downX) <= slop && Math.abs(event.getY() - downY) <= slop
                && event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout();
    }

    /** A name stands alone on its line, so the whole line counts: easier to hit. */
    private static ClickableSpan spanAt(TextView view, Spannable text, MotionEvent event) {
        Layout layout = view.getLayout();
        if (layout == null) return null;
        int y = (int) event.getY() - view.getTotalPaddingTop() + view.getScrollY();
        if (y < 0 || y >= layout.getHeight()) return null;
        int line = layout.getLineForVertical(y);
        ClickableSpan[] spans = text.getSpans(layout.getLineStart(line),
                layout.getLineVisibleEnd(line), ClickableSpan.class);
        return spans.length == 0 ? null : spans[0];
    }
}
