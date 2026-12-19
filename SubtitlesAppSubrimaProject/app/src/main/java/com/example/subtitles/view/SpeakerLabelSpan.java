package com.example.subtitles.view;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.View;

import com.example.subtitles.model.transcript.SpeakerLabels;

import java.util.function.Consumer;

/** A tappable speaker name in the text. */
public final class SpeakerLabelSpan extends ClickableSpan {

    private static final float SIZE = 0.6f;

    private final SpeakerLabels.Label label;
    private final Consumer<SpeakerLabels.Label> onTap;

    private SpeakerLabelSpan(SpeakerLabels.Label label, Consumer<SpeakerLabels.Label> onTap) {
        this.label = label;
        this.onTap = onTap;
    }

    /** Writes the name on its own line; not tappable when {@code onTap} is null. */
    public static void append(SpannableStringBuilder sb, SpeakerLabels.Label label,
                              Consumer<SpeakerLabels.Label> onTap) {
        int start = sb.length();
        sb.append(label.name);
        int end = sb.length();
        int flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
        sb.setSpan(new RelativeSizeSpan(SIZE), start, end, flags);
        sb.setSpan(new StyleSpan(Typeface.BOLD), start, end, flags);
        sb.setSpan(new ForegroundColorSpan(label.color), start, end, flags);
        if (onTap != null) sb.setSpan(new SpeakerLabelSpan(label, onTap), start, end, flags);
        sb.append('\n');
    }

    @Override
    public void onClick(View widget) {
        onTap.accept(label);
    }

    /** Keeps the speaker's colour: no link colour, no underline. */
    @Override
    public void updateDrawState(TextPaint paint) {
        paint.setColor(label.color);
        paint.setUnderlineText(false);
    }
}
