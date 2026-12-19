package com.example.subtitles.model.transcript;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Plain-file storage of subtitle sessions: {@code <id>.txt} holds one line per sentence
 * ({@code epochMillis TAB text}), {@code <id>.name} optionally holds a user-chosen name.
 * Each append opens and closes the file so a killed app loses nothing already written.
 */
public final class TranscriptStore {

    public static final int MAX_NAME_LENGTH = 80;

    private static final Pattern ID_PATTERN =
            Pattern.compile("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}(-\\d+)?");
    private static final DateTimeFormatter ID_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.ROOT);
    private static final DateTimeFormatter DISPLAY_FORMAT =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.ROOT);
    private static final DateTimeFormatter DAY_FORMAT =
            DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT);
    // Index = DayOfWeek.getValue() - 1 (Monday first).
    private static final String[] WEEKDAYS = {
            "Thứ Hai", "Thứ Ba", "Thứ Tư", "Thứ Năm", "Thứ Sáu", "Thứ Bảy", "Chủ Nhật"};

    /** One saved session. */
    public static final class Session {
        public final String id;
        public final long startMillis;
        /** User-chosen name, or null when the date/time name is used. */
        public final String customName;
        public final int lineCount;
        /** First sentence, empty when the session has none. */
        public final String preview;
        private final String dateName;

        Session(String id, long startMillis, String customName, int lineCount,
                String preview, String dateName) {
            this.id = id;
            this.startMillis = startMillis;
            this.customName = customName;
            this.lineCount = lineCount;
            this.preview = preview;
            this.dateName = dateName;
        }

        public String displayName() {
            return customName != null ? customName : dateName;
        }
    }

    /** One finalized sentence. */
    public static final class Line {
        public final long millis;
        public final String text;

        Line(long millis, String text) {
            this.millis = millis;
            this.text = text;
        }
    }

    private final File dir;
    private final ZoneId zone;

    public TranscriptStore(File dir) {
        this(dir, ZoneId.systemDefault());
    }

    public TranscriptStore(File dir, ZoneId zone) {
        this.dir = dir;
        this.zone = zone;
    }

    /** Reserves a new id for a session starting at startMillis and creates its empty file. */
    public synchronized String create(long startMillis) throws IOException {
        ensureDir();
        String base = ID_FORMAT.format(Instant.ofEpochMilli(startMillis).atZone(zone));
        String id = base;
        for (int n = 2; !new File(dir, id + ".txt").createNewFile(); n++) {
            id = base + "-" + n;
        }
        return id;
    }

    public synchronized void append(String id, long millis, String text) throws IOException {
        checkId(id);
        ensureDir();
        String line = millis + "\t" + sanitizeText(text) + "\n";
        try (FileOutputStream out = new FileOutputStream(txt(id), true)) {
            out.write(line.getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * Replaces the sentences {@code original} with {@code edited}. {@code original} must sit right
     * before the newest {@code added} lines of the file; anything else means the caller is out of
     * step with the file, and nothing is written.
     */
    public synchronized void replaceTail(String id, List<String> original, int added,
                                         List<String> edited) throws IOException {
        checkId(id);
        if (!txt(id).isFile()) throw new FileNotFoundException("No such session: " + id);
        List<Line> lines = readLines(txt(id));
        int end = lines.size() - added;
        int start = end - original.size();
        if (start < 0) throw new IOException("Session changed while editing");
        for (int i = 0; i < original.size(); i++) {
            if (!sanitizeText(original.get(i)).trim().equals(lines.get(start + i).text.trim())) {
                throw new IOException("Session changed while editing");
            }
        }
        List<Line> out = new ArrayList<>(lines.subList(0, start));
        out.addAll(withTimes(lines.subList(start, end), edited, parseStart(id)));
        out.addAll(lines.subList(end, lines.size()));

        StringBuilder sb = new StringBuilder();
        for (Line l : out) sb.append(l.millis).append('\t').append(l.text).append('\n');
        File tmp = new File(dir, id + ".tmp");
        try (FileOutputStream os = new FileOutputStream(tmp, false)) {
            os.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(txt(id))) throw new IOException("Cannot replace session");
    }

    /** Untouched sentences keep their time; changed ones take the time of the line they replace. */
    private static List<Line> withTimes(List<Line> old, List<String> edited, long fallback) {
        int limit = Math.min(old.size(), edited.size());
        int head = 0;
        while (head < limit && old.get(head).text.trim().equals(edited.get(head))) head++;
        int tail = 0;
        while (tail < limit - head && old.get(old.size() - 1 - tail).text.trim()
                .equals(edited.get(edited.size() - 1 - tail))) tail++;
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < edited.size(); i++) {
            int from = i >= edited.size() - tail ? old.size() - (edited.size() - i)
                    : Math.min(i, old.size() - tail - 1);
            long time = from >= 0 ? old.get(from).millis
                    : old.isEmpty() ? fallback : old.get(0).millis;
            out.add(new Line(time, sanitizeText(edited.get(i))));
        }
        return out;
    }

    /** Sets the custom name; a blank name removes it so the date name is used again. */
    public synchronized void rename(String id, String name) throws IOException {
        checkId(id);
        if (!txt(id).exists()) throw new FileNotFoundException("No such session: " + id);
        String clean = sanitizeName(name);
        File sidecar = nameFile(id);
        if (clean.isEmpty()) {
            if (sidecar.exists() && !sidecar.delete()) throw new IOException("Cannot clear name");
            return;
        }
        try (FileOutputStream out = new FileOutputStream(sidecar, false)) {
            out.write(clean.getBytes(StandardCharsets.UTF_8));
        }
    }

    public synchronized void delete(String id) throws IOException {
        checkId(id);
        File sidecar = nameFile(id);
        if (sidecar.exists() && !sidecar.delete()) throw new IOException("Cannot delete name");
        File file = txt(id);
        if (file.exists() && !file.delete()) throw new IOException("Cannot delete session");
    }

    /** All sessions, newest first. */
    public synchronized List<Session> list() {
        List<Session> result = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files == null) return result;
        for (File f : files) {
            String n = f.getName();
            if (!n.endsWith(".txt")) continue;
            String id = n.substring(0, n.length() - 4);
            if (!ID_PATTERN.matcher(id).matches()) continue;
            Session s = get(id);
            if (s != null) result.add(s);
        }
        Collections.sort(result, (a, b) -> {
            int c = Long.compare(b.startMillis, a.startMillis);
            return c != 0 ? c : b.id.compareTo(a.id);
        });
        return result;
    }

    /** Returns null when the session does not exist. */
    public synchronized Session get(String id) {
        checkId(id);
        if (!txt(id).isFile()) return null;
        List<Line> lines = readLines(txt(id));
        long start = parseStart(id);
        String preview = lines.isEmpty() ? "" : lines.get(0).text;
        return new Session(id, start, readName(id), lines.size(), preview,
                DISPLAY_FORMAT.format(Instant.ofEpochMilli(start).atZone(zone)));
    }

    public synchronized List<Line> read(String id) {
        checkId(id);
        return readLines(txt(id));
    }

    /** Calendar-day label: "Hôm nay", "Hôm qua", else "Thứ Bảy, 19/12/2026". */
    public static String dayLabel(long startMillis, long nowMillis) {
        return dayLabel(startMillis, nowMillis, ZoneId.systemDefault());
    }

    public static String dayLabel(long startMillis, long nowMillis, ZoneId zone) {
        LocalDate day = Instant.ofEpochMilli(startMillis).atZone(zone).toLocalDate();
        LocalDate today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate();
        if (day.equals(today)) return "Hôm nay";
        if (day.equals(today.minusDays(1))) return "Hôm qua";
        return WEEKDAYS[day.getDayOfWeek().getValue() - 1] + ", " + DAY_FORMAT.format(day);
    }

    public static String sanitizeName(String name) {
        if (name == null) return "";
        String s = name.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (s.length() > MAX_NAME_LENGTH) {
            int cut = MAX_NAME_LENGTH;
            if (Character.isHighSurrogate(s.charAt(cut - 1))) cut--;
            s = s.substring(0, cut).trim();
        }
        return s;
    }

    private static String sanitizeText(String text) {
        return text == null ? "" : text.replaceAll("[\\r\\n\\t]", " ");
    }

    private static void checkId(String id) {
        if (id == null || !ID_PATTERN.matcher(id).matches()) {
            throw new IllegalArgumentException("Bad session id");
        }
    }

    private long parseStart(String id) {
        String base = id.substring(0, 19);
        return LocalDateTime.parse(base, ID_FORMAT).atZone(zone).toInstant().toEpochMilli();
    }

    private String readName(String id) {
        File f = nameFile(id);
        if (!f.isFile()) return null;
        try (BufferedReader r = reader(f)) {
            String line = r.readLine();
            String clean = sanitizeName(line);
            return clean.isEmpty() ? null : clean;
        } catch (IOException e) {
            return null;
        }
    }

    private static List<Line> readLines(File f) {
        List<Line> out = new ArrayList<>();
        if (!f.isFile()) return out;
        try (BufferedReader r = reader(f)) {
            String raw;
            while ((raw = r.readLine()) != null) {
                Line line = parseLine(raw);
                if (line != null) out.add(line);
            }
        } catch (IOException e) {
            // Return what was read so far; a half-readable file must not hide the session.
        }
        return out;
    }

    private static Line parseLine(String raw) {
        int tab = raw.indexOf('\t');
        if (tab <= 0) return null;
        try {
            long millis = Long.parseLong(raw.substring(0, tab));
            String text = raw.substring(tab + 1);
            return text.trim().isEmpty() ? null : new Line(millis, text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BufferedReader reader(File f) throws IOException {
        return new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8));
    }

    private void ensureDir() throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("Cannot create " + dir);
        }
    }

    private File txt(String id) {
        return new File(dir, id + ".txt");
    }

    private File nameFile(String id) {
        return new File(dir, id + ".name");
    }
}
