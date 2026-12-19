package com.example.subtitles.model.transcription.speaker;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The voice of each line of one saved session: {@code key TAB seconds TAB voice}. A line's voice
 * never changes, so rows are only added; whose line it is stands in the text file alone.
 */
final class LineVoices {

    private static final String HEADER_PREFIX = "lines-v1";

    private final File file;
    private final int dim;

    LineVoices(File file, int dim) {
        this.file = file;
        this.dim = dim;
    }

    void append(Map<Long, VoiceSum> voices) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Long, VoiceSum> e : voices.entrySet()) {
            float[] sum = e.getValue().sum();
            if (sum == null || sum.length != dim) continue;
            sb.append(e.getKey()).append('\t').append(e.getValue().seconds()).append('\t')
                    .append(VoiceCodec.encode(sum)).append('\n');
        }
        if (sb.length() == 0) return;
        if (file.length() == 0) sb.insert(0, HEADER_PREFIX + "\t" + dim + "\n");
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null) Files.createDirectories(parent.toPath());
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Empty when nothing was kept, or only in the form of older versions. */
    Map<Long, VoiceSum> read() throws IOException {
        Map<Long, VoiceSum> out = new TreeMap<>();
        if (!file.isFile()) return out;
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        if (lines.isEmpty() || !lines.get(0).equals(HEADER_PREFIX + "\t" + dim)) return out;
        for (String line : lines.subList(1, lines.size())) {
            String[] parts = line.split("\t", 3);
            if (parts.length != 3) continue; // the app was killed while writing
            try {
                float[] sum = VoiceCodec.decode(parts[2], dim);
                if (sum == null) continue;
                out.put(Long.parseLong(parts[0]), VoiceSum.of(sum, Float.parseFloat(parts[1])));
            } catch (IllegalArgumentException e) {
                // One damaged line must not cost the other voices
            }
        }
        return out;
    }
}
