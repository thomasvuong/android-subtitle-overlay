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
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Plain-file storage of subtitle sessions: {@code <id>.txt} holds one line per sentence
 * ({@code epochMillis TAB text}, then {@code TAB speaker} when the speaker is known, with a
 * {@code !} when the user said so). The time is different in every line and serves as its key.
 * {@code <id>.name} optionally holds a user-chosen name and {@code <id>.speakers} the names given
 * to speakers ({@code number TAB name}).
 * Each append opens and closes the file so a killed app loses nothing already written.
 */
public final class TranscriptStore {

    public static final int MAX_NAME_LENGTH = 80;
    public static final int MAX_SPEAKER_NAME_LENGTH = 40;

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
        /** 1, 2, ... within the session; 0 when unknown (also in files of older versions). */
        public final int speaker;
        /** The user said who it is: the app must not change it. */
        public final boolean pinned;

        Line(long millis, String text, int speaker) {
            this(millis, text, speaker, false);
        }

        Line(long millis, String text, int speaker, boolean pinned) {
            this.millis = millis;
            this.text = text;
            this.speaker = speaker;
            this.pinned = pinned;
        }
    }

    private final File dir;
    private final ZoneId zone;
    /// Highest key of the session written last, so that appending need not read the file
    private String lastKeyId;
    private long lastKey;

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

    public synchronized long append(String id, long millis, String text) throws IOException {
        return append(id, millis, text, 0);
    }

    /** @return the time really stored: later than that of every line before, so it is unique */
    public synchronized long append(String id, long millis, String text, int speaker)
            throws IOException {
        checkId(id);
        ensureDir();
        if (!id.equals(lastKeyId)) {
            lastKey = Long.MIN_VALUE;
            for (Line l : readLinesOrThrow(txt(id))) lastKey = Math.max(lastKey, l.millis);
            lastKeyId = id;
        }
        long key = lastKey == Long.MIN_VALUE ? millis : Math.max(millis, lastKey + 1);
        try (FileOutputStream out = new FileOutputStream(txt(id), true)) {
            out.write(format(new Line(key, sanitizeText(text), speaker))
                    .getBytes(StandardCharsets.UTF_8));
        }
        lastKey = key;
        return key;
    }

    /**
     * Gives lines another speaker; unknown keys and lines the user assigned by hand are left out.
     *
     * @return what was really changed
     */
    public synchronized Map<Long, Integer> setSpeakers(String id, Map<Long, Integer> speakers)
            throws IOException {
        return changeSpeakers(id, speakers, false);
    }

    /** The user said who spoke this line; {@link #setSpeakers} will not change it any more. */
    public synchronized void pinSpeaker(String id, long key, int speaker) throws IOException {
        if (changeSpeakers(id, Collections.singletonMap(key, speaker), true).isEmpty()) {
            throw new IOException("No such line");
        }
    }

    private Map<Long, Integer> changeSpeakers(String id, Map<Long, Integer> speakers,
                                              boolean byHand) throws IOException {
        checkId(id);
        if (!txt(id).isFile()) throw new FileNotFoundException("No such session: " + id);
        Map<Long, Integer> changed = new TreeMap<>();
        List<Line> out = new ArrayList<>();
        for (Line l : readLinesOrThrow(txt(id))) {
            Integer speaker = speakers.get(l.millis);
            boolean change = speaker != null
                    && (byHand || (!l.pinned && l.speaker != speaker));
            if (change && speaker <= 0) throw new IllegalArgumentException("Bad speaker number");
            out.add(change ? new Line(l.millis, l.text, speaker, byHand) : l);
            if (change) changed.put(l.millis, speaker);
        }
        if (!changed.isEmpty()) writeLines(id, out);
        return changed;
    }

    private void writeLines(String id, List<Line> lines) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (Line l : lines) sb.append(format(l));
        replaceFile(txt(id), new File(dir, id + ".tmp"), sb.toString());
    }

    /**
     * Replaces the sentences {@code original} with {@code edited}. {@code original} must sit right
     * before the newest {@code added} lines of the file; anything else means the caller is out of
     * step with the file, and nothing is written.
     *
     * @return the keys of the edited sentences
     */
    public synchronized List<Long> replaceTail(String id, List<String> original, int added,
                                               List<String> edited) throws IOException {
        checkId(id);
        if (!txt(id).isFile()) throw new FileNotFoundException("No such session: " + id);
        List<Line> lines = readLinesOrThrow(txt(id));
        int end = lines.size() - added;
        int start = end - original.size();
        if (start < 0) throw new IOException("Session changed while editing");
        for (int i = 0; i < original.size(); i++) {
            if (!sanitizeText(original.get(i)).trim().equals(lines.get(start + i).text.trim())) {
                throw new IOException("Session changed while editing");
            }
        }
        List<Line> replaced = withTimes(lines, start, end, edited, parseStart(id));
        List<Line> out = new ArrayList<>(lines.subList(0, start));
        out.addAll(replaced);
        out.addAll(lines.subList(end, lines.size()));
        writeLines(id, out);
        lastKeyId = null; // a sentence added at the end may have a higher key
        List<Long> keys = new ArrayList<>();
        for (Line l : replaced) keys.add(l.millis);
        return keys;
    }

    /** Writes a temporary file first, so a killed app leaves either the old or the new content. */
    private static void replaceFile(File target, File tmp, String content) throws IOException {
        try (FileOutputStream os = new FileOutputStream(tmp, false)) {
            os.write(content.getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(target)) throw new IOException("Cannot replace " + target.getName());
    }

    private static String format(Line l) {
        return l.millis + "\t" + l.text + (l.speaker > 0 ? "\t" + l.speaker : "")
                + (l.speaker > 0 && l.pinned ? "!" : "") + "\n";
    }

    /**
     * The edited form of lines {@code start} to {@code end}. Untouched sentences keep time and
     * speaker; changed ones take those of the line they replace. When several stem from one line,
     * only one can keep its time; the others get the next free ones.
     */
    private static List<Line> withTimes(List<Line> all, int start, int end, List<String> edited,
                                        long fallback) {
        List<Line> old = all.subList(start, end);
        List<String> oldTexts = new ArrayList<>();
        for (Line l : old) oldTexts.add(l.text.trim());
        int[] sources = EditMapping.sources(oldTexts, edited);
        int[] heirs = EditMapping.heirs(sources, oldTexts, edited);
        Set<Long> used = new HashSet<>();
        for (Line l : all) used.add(l.millis);
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < edited.size(); i++) {
            String text = sanitizeText(edited.get(i));
            Line from = sources[i] < 0 ? null : old.get(sources[i]);
            long millis = from == null ? fallback : from.millis;
            if (from == null || heirs[sources[i]] != i) millis = firstFree(millis, used);
            out.add(from == null ? new Line(millis, text, 0)
                    : new Line(millis, text, from.speaker, from.pinned));
        }
        return out;
    }

    private static long firstFree(long millis, Set<Long> used) {
        long free = millis;
        while (!used.add(free)) free++;
        return free;
    }

    /** Names given to speakers of the session; speakers without one are not in the map. */
    public synchronized Map<Integer, String> speakerNames(String id) {
        checkId(id);
        try {
            return readSpeakerNames(id);
        } catch (IOException e) {
            return new TreeMap<>(); // the text stays readable with default names
        }
    }

    /** Names one speaker; a blank name brings the default back. */
    public synchronized void setSpeakerName(String id, int number, String name) throws IOException {
        setSpeakerNames(id, Collections.singleton(number), name);
    }

    /** Gives several speakers the same name in one write. */
    public synchronized void setSpeakerNames(String id, Collection<Integer> numbers, String name)
            throws IOException {
        checkId(id);
        if (!txt(id).isFile()) throw new FileNotFoundException("No such session: " + id);
        // Read strictly: after a failed read, writing would wipe the other names
        Map<Integer, String> names = withSpeakerNames(readSpeakerNames(id), numbers, name);
        File sidecar = speakersFile(id);
        if (names.isEmpty()) {
            if (sidecar.exists() && !sidecar.delete()) throw new IOException("Cannot clear names");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, String> e : names.entrySet()) {
            sb.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        }
        replaceFile(sidecar, new File(dir, id + ".speakers.tmp"), sb.toString());
    }

    /** Copy of {@code names} with the given speakers renamed (blank = default name again). */
    static Map<Integer, String> withSpeakerNames(Map<Integer, String> names,
                                                 Collection<Integer> numbers, String name) {
        String clean = sanitizeSpeakerName(name);
        Map<Integer, String> out = new TreeMap<>(names);
        for (int number : numbers) {
            if (number <= 0) throw new IllegalArgumentException("Bad speaker number");
            if (clean.isEmpty()) out.remove(number);
            else out.put(number, clean);
        }
        return out;
    }

    private Map<Integer, String> readSpeakerNames(String id) throws IOException {
        Map<Integer, String> out = new TreeMap<>();
        File f = speakersFile(id);
        if (!f.isFile()) return out;
        try (BufferedReader r = reader(f)) {
            String raw;
            while ((raw = r.readLine()) != null) {
                int tab = raw.indexOf('\t');
                int number = tab < 0 ? -1 : parseSpeaker(raw.substring(0, tab));
                String name = sanitizeSpeakerName(raw.substring(tab + 1));
                if (number > 0 && !name.isEmpty()) out.put(number, name);
            }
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
        File speakers = speakersFile(id);
        if (speakers.exists() && !speakers.delete()) throw new IOException("Cannot delete names");
        File voices = new File(dir, id + ".voices");
        if (voices.exists() && !voices.delete()) throw new IOException("Cannot delete voices");
        File recording = recordingFile(id);
        if (recording.exists() && !recording.delete()) throw new IOException("Cannot delete recording");
        if (id.equals(lastKeyId)) lastKeyId = null;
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
        return sanitize(name, MAX_NAME_LENGTH);
    }

    public static String sanitizeSpeakerName(String name) {
        return sanitize(name, MAX_SPEAKER_NAME_LENGTH);
    }

    private static String sanitize(String name, int max) {
        if (name == null) return "";
        String s = name.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (s.length() > max) {
            int cut = max;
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
        try {
            readLines(f, out);
        } catch (IOException e) {
            // Return what was read so far; a half-readable file must not hide the session.
        }
        return out;
    }

    /** For writing back: a half-read file would lose its other half. */
    private static List<Line> readLinesOrThrow(File f) throws IOException {
        List<Line> out = new ArrayList<>();
        readLines(f, out);
        return out;
    }

    private static void readLines(File f, List<Line> out) throws IOException {
        if (!f.isFile()) return;
        Set<Long> used = new HashSet<>();
        try (BufferedReader r = reader(f)) {
            String raw;
            while ((raw = r.readLine()) != null) {
                Line line = parseLine(raw);
                if (line == null) continue;
                // Older versions could give several lines the same time
                long key = firstFree(line.millis, used);
                out.add(key == line.millis ? line
                        : new Line(key, line.text, line.speaker, line.pinned));
            }
        }
    }

    private static Line parseLine(String raw) {
        int tab = raw.indexOf('\t');
        if (tab <= 0) return null;
        try {
            long millis = Long.parseLong(raw.substring(0, tab));
            String text = raw.substring(tab + 1);
            int speaker = 0;
            boolean pinned = false;
            // Texts are stored without tabs, so a second tab can only start the speaker column
            int second = text.lastIndexOf('\t');
            if (second >= 0) {
                String column = text.substring(second + 1);
                boolean marked = column.endsWith("!");
                int number = parseSpeaker(marked ? column.substring(0, column.length() - 1) : column);
                if (number >= 0) {
                    speaker = number;
                    pinned = marked;
                    text = text.substring(0, second);
                }
            }
            return text.trim().isEmpty() ? null : new Line(millis, text, speaker, pinned);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** -1 when {@code s} is not a speaker number. */
    private static int parseSpeaker(String s) {
        return s.matches("[0-9]{1,4}") ? Integer.parseInt(s) : -1;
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

    /** The voice recording of a session, null when there is none. */
    public synchronized File recording(String id) {
        checkId(id);
        File f = recordingFile(id);
        return f.isFile() ? f : null;
    }

    private File recordingFile(String id) {
        return new File(dir, id + ".m4a");
    }

    private File nameFile(String id) {
        return new File(dir, id + ".name");
    }

    private File speakersFile(String id) {
        return new File(dir, id + ".speakers");
    }
}
