package com.example.subtitles.view.overlay;

import android.content.Context;
import android.util.AttributeSet;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.PopupMenu;

/**
 * Lets text be selected by dragging handles inside an overlay window. Android shows the handles
 * only when a selection action mode starts, and only activity windows can start one; here the mode
 * has no toolbar of its own because the panel already has copy, paste and delete buttons.
 */
public final class EditorPanel extends LinearLayout {

    public EditorPanel(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public ActionMode startActionModeForChild(View child, ActionMode.Callback callback, int type) {
        SilentActionMode mode = new SilentActionMode(getContext(), this, callback);
        return mode.start() ? mode : null;
    }

    private static final class SilentActionMode extends ActionMode {
        private final Context context;
        private final Callback callback;
        private final Menu menu;
        private boolean finished;

        SilentActionMode(Context context, View anchor, Callback callback) {
            this.context = context;
            this.callback = callback;
            this.menu = new PopupMenu(context, anchor).getMenu(); // never shown
        }

        boolean start() {
            if (!callback.onCreateActionMode(this, menu)) return false;
            callback.onPrepareActionMode(this, menu);
            return true;
        }

        @Override
        public void finish() {
            if (finished) return;
            finished = true;
            callback.onDestroyActionMode(this);
        }

        @Override public void invalidate() { }
        @Override public void setTitle(CharSequence title) { }
        @Override public void setTitle(int resId) { }
        @Override public void setSubtitle(CharSequence subtitle) { }
        @Override public void setSubtitle(int resId) { }
        @Override public void setCustomView(View view) { }
        @Override public Menu getMenu() { return menu; }
        @Override public CharSequence getTitle() { return null; }
        @Override public CharSequence getSubtitle() { return null; }
        @Override public View getCustomView() { return null; }
        @Override public MenuInflater getMenuInflater() { return new MenuInflater(context); }
    }
}
