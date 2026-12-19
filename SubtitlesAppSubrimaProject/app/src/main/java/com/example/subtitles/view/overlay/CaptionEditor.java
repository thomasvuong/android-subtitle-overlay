package com.example.subtitles.view.overlay;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.text.Editable;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;

import com.example.subtitles.R;

import java.util.ArrayList;
import java.util.List;

/**
 * The editing area of the subtitle window: one paragraph per sentence, with large buttons for
 * select all, copy, paste and delete.
 */
final class CaptionEditor {

    private final View panel;
    private final EditText input;

    CaptionEditor(View root, Runnable onDone, Runnable onCancel) {
        panel = root.findViewById(R.id.overlay_editor);
        input = root.findViewById(R.id.overlay_edit_input);
        root.findViewById(R.id.overlay_edit_done).setOnClickListener(v -> onDone.run());
        root.findViewById(R.id.overlay_edit_cancel).setOnClickListener(v -> onCancel.run());
        root.findViewById(R.id.overlay_edit_all).setOnClickListener(v -> {
            input.requestFocus();
            input.selectAll();
        });
        root.findViewById(R.id.overlay_edit_copy).setOnClickListener(v -> copy());
        root.findViewById(R.id.overlay_edit_paste).setOnClickListener(v -> paste());
        root.findViewById(R.id.overlay_edit_delete).setOnClickListener(v -> delete());
    }

    void open(List<String> lines) {
        open(lines, -1);
    }

    void open(List<String> lines, int selected) {
        input.setText(String.join("\n\n", lines));
        if (selected < 0) {
            input.setSelection(input.getText().length());
        } else {
            int offset = 0;
            for (int i = 0; i < selected; i++) offset += lines.get(i).length() + 2;
            int end = offset + lines.get(selected).length();
            input.setSelection(offset, Math.min(end, input.getText().length()));
        }
        panel.setVisibility(View.VISIBLE);
        input.requestFocus();
    }

    void close() {
        input.clearFocus();
        panel.setVisibility(View.GONE);
        input.setText("");
    }

    EditText view() {
        return input;
    }

    List<String> lines() {
        return splitLines(input.getText().toString());
    }

    /** Copies the selection, or everything when nothing is selected. */
    private void copy() {
        int from = Math.min(input.getSelectionStart(), input.getSelectionEnd());
        int to = Math.max(input.getSelectionStart(), input.getSelectionEnd());
        boolean all = from < 0 || from == to;
        CharSequence text = all ? input.getText().toString()
                : input.getText().subSequence(from, to).toString();
        if (text.length() == 0) return;
        clipboard().setPrimaryClip(ClipData.newPlainText("subtitles", text));
        toast(all ? R.string.overlay_copied_all : R.string.overlay_copied);
    }

    private void paste() {
        ClipData clip = clipboard().getPrimaryClip();
        CharSequence text = clip == null || clip.getItemCount() == 0 ? null
                : clip.getItemAt(0).coerceToText(input.getContext());
        if (text == null || text.length() == 0) {
            toast(R.string.overlay_paste_empty);
            return;
        }
        Editable e = input.getText();
        int a = Math.max(0, input.getSelectionStart());
        int b = Math.max(0, input.getSelectionEnd());
        e.replace(Math.min(a, b), Math.max(a, b), text.toString());
    }

    /** Deletes the selection, or the sentence the cursor is in when nothing is selected. */
    private void delete() {
        Editable e = input.getText();
        int a = Math.max(0, input.getSelectionStart());
        int b = Math.max(0, input.getSelectionEnd());
        if (a != b) {
            e.delete(Math.min(a, b), Math.max(a, b));
            return;
        }
        int[] range = sentenceRange(e.toString(), a);
        e.delete(range[0], range[1]);
    }

    private ClipboardManager clipboard() {
        return input.getContext().getSystemService(ClipboardManager.class);
    }

    private void toast(int text) {
        Context c = input.getContext();
        Toast.makeText(c, text, Toast.LENGTH_SHORT).show();
    }

    /** One sentence per non-blank line. */
    static List<String> splitLines(String text) {
        List<String> out = new ArrayList<>();
        for (String raw : text.split("\\R")) {
            String s = raw.trim();
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    /** Start and end of the paragraph at {@code pos}, including the blank lines separating it. */
    static int[] sentenceRange(String text, int pos) {
        int start = pos == 0 ? 0 : text.lastIndexOf('\n', pos - 1) + 1;
        int end = text.indexOf('\n', pos);
        if (end < 0) end = text.length();
        while (end < text.length() && text.charAt(end) == '\n') end++;
        if (end == text.length()) {
            while (start > 0 && text.charAt(start - 1) == '\n') start--;
        }
        return new int[]{start, end};
    }
}
