package com.example.subtitles.model.transcript;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A saved session as plain text for sharing. */
public final class TranscriptText {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter FULL =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.ROOT);

    private TranscriptText() {}

    public static String time(long millis, ZoneId zone) {
        return TIME.format(Instant.ofEpochMilli(millis).atZone(zone));
    }

    public static String dateTime(long millis, ZoneId zone) {
        return FULL.format(Instant.ofEpochMilli(millis).atZone(zone));
    }

    public static List<Integer> speakersOf(List<TranscriptStore.Line> lines) {
        List<Integer> out = new ArrayList<>();
        for (TranscriptStore.Line line : lines) out.add(line.speaker);
        return out;
    }

    public static String format(String title, long startMillis, List<TranscriptStore.Line> lines,
                                Map<Integer, String> names, ZoneId zone) {
        StringBuilder sb = new StringBuilder(title).append('\n')
                .append(dateTime(startMillis, zone)).append("\n\n");
        List<SpeakerLabels.Label> labels = SpeakerLabels.whereChanged(speakersOf(lines), names);
        for (int i = 0; i < lines.size(); i++) {
            SpeakerLabels.Label label = labels.get(i);
            if (label != null) {
                if (i > 0) sb.append('\n');
                sb.append(label.name).append(":\n");
            }
            sb.append(time(lines.get(i).millis, zone)).append("  ")
                    .append(lines.get(i).text).append('\n');
        }
        return sb.toString();
    }
}
