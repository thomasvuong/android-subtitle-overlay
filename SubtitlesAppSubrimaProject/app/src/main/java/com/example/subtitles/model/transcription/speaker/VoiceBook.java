package com.example.subtitles.model.transcription.speaker;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Voices of named people, kept in one text file. Each person has one sample per session, so a name
 * that turns out wrong can be taken back without losing what was learned elsewhere.
 */
public final class VoiceBook {

    /** Newest sessions kept per person. */
    private static final int MAX_SAMPLES = 5;
    private static final int MAX_PEOPLE = 30;
    /** One very long conversation must not outweigh the others. */
    private static final float MAX_SAMPLE_WEIGHT = 30f;
    private static final String HEADER_PREFIX = "voices-v1";

    private final File file;
    private final int dim;
    private boolean loaded;
    private List<Person> people; // immutable when loaded successfully

    public VoiceBook(File file, int dim) {
        if (file == null) throw new IllegalArgumentException("file");
        if (dim <= 0) throw new IllegalArgumentException("dim");
        this.file = file;
        this.dim = dim;
        this.people = Collections.emptyList();
    }

    // --- query ---

    public synchronized List<String> names() {
        if (!tryLoad()) return Collections.emptyList();
        List<String> out = new ArrayList<>(people.size());
        for (Person p : people) out.add(p.name);
        return Collections.unmodifiableList(out);
    }

    public synchronized boolean has(String name, String session) {
        if (!tryLoad()) return false;
        String cn = clean(name), cs = clean(session);
        int i = findPerson(people, cn);
        return i >= 0 && findSample(people.get(i).samples, cs) >= 0;
    }

    public synchronized List<KnownVoice> known() {
        if (!tryLoad()) return Collections.emptyList();
        List<KnownVoice> out = new ArrayList<>();
        for (Person p : people) {
            float[] acc = zeroVec();
            for (Sample s : p.samples) {
                float[] u = VoiceMean.normalise(s.sum);
                if (u == null) continue;
                float w = Math.min(vecLength(s.sum), MAX_SAMPLE_WEIGHT);
                for (int i = 0; i < dim; i++) acc[i] += u[i] * w;
            }
            float[] unit = VoiceMean.normalise(acc);
            if (unit != null) out.add(new KnownVoice(p.name, unit));
        }
        return Collections.unmodifiableList(out);
    }

    /** Per name, everything heard of this person (not unit length). */
    public synchronized Map<String, float[]> sums() throws IOException {
        ensureLoaded();
        Map<String, float[]> out = new TreeMap<>();
        for (Person p : people) {
            float[] acc = zeroVec();
            for (Sample s : p.samples) {
                for (int i = 0; i < dim; i++) acc[i] += s.sum[i];
            }
            out.put(p.name, acc);
        }
        return out;
    }

    // --- mutations ---

    /** Keeps this voice for {@code name}; replaces what the same session gave before. */
    public synchronized void remember(String name, String session, float[] sum) throws IOException {
        rememberAll(Collections.singletonMap(name, sum), session);
    }

    /** Same for several people in one write; unusable entries are skipped. */
    public synchronized void rememberAll(Map<String, float[]> voices, String session)
            throws IOException {
        ensureLoaded();
        List<Person> next = new ArrayList<>(people);
        boolean changed = false;
        for (Map.Entry<String, float[]> e : voices.entrySet()) {
            String name = clean(e.getKey());
            float[] sum = e.getValue();
            if (name.isEmpty() || VoiceMean.normalise(sum) == null || sum.length != dim) continue;
            addSample(next, name, clean(session), sum.clone());
            changed = true;
        }
        if (changed) persist(Collections.unmodifiableList(next));
    }

    public synchronized void forget(String name, String session) throws IOException {
        ensureLoaded();
        String cn = clean(name), cs = clean(session);
        List<Person> next = new ArrayList<>(people);
        int idx = findPerson(next, cn);
        if (idx < 0) return; // nothing changed
        Person p = next.get(idx);
        List<Sample> ss = new ArrayList<>(p.samples);
        int si = findSample(ss, cs);
        if (si < 0) return; // nothing changed
        ss.remove(si);
        if (ss.isEmpty()) next.remove(idx);
        else next.set(idx, new Person(p.name, Collections.unmodifiableList(ss)));
        persist(Collections.unmodifiableList(next));
    }

    /** Takes the person's name everywhere; an existing person of that name is merged in. */
    public synchronized void rename(String from, String to) throws IOException {
        ensureLoaded();
        String cf = clean(from), ct = clean(to);
        if (ct.isEmpty() || cf.equals(ct)) return;
        int fi = findPerson(people, cf);
        if (fi < 0) return;
        List<Person> next = new ArrayList<>(people);
        Person fp = next.remove(fi);
        int ti = findPerson(next, ct);
        if (ti >= 0) {
            Person tp = next.remove(ti);
            // merge: to's samples first (older), then from's (newer)
            List<Sample> merged = new ArrayList<>();
            for (Sample ts : tp.samples) {
                int j = findSample(merged, ts.session);
                if (j < 0) merged.add(ts); else merged.set(j, addSum(merged.get(j), ts));
            }
            for (Sample fs : fp.samples) {
                int j = findSample(merged, fs.session);
                if (j < 0) merged.add(fs); else merged.set(j, addSum(merged.get(j), fs));
            }
            // keep newest MAX_SAMPLES (last ones)
            while (merged.size() > MAX_SAMPLES) merged.remove(0);
            next.add(ti, new Person(ct, Collections.unmodifiableList(merged)));
        } else {
            next.add(fi, new Person(ct, fp.samples));
        }
        persist(Collections.unmodifiableList(next));
    }

    public synchronized void delete(String name) throws IOException {
        ensureLoaded();
        String cn = clean(name);
        List<Person> next = new ArrayList<>(people);
        int idx = findPerson(next, cn);
        if (idx < 0) return;
        next.remove(idx);
        persist(Collections.unmodifiableList(next));
    }

    public synchronized void clear() throws IOException {
        ensureLoaded();
        persist(Collections.emptyList());
    }

    // --- loading ---

    private boolean tryLoad() {
        if (loaded) return true;
        try {
            load();
            return true;
        } catch (IOException e) {
            return false; // captions go on with numbers; writing reports the problem
        }
    }

    private void ensureLoaded() throws IOException {
        if (!loaded) load();
    }

    private void load() throws IOException {
        people = Collections.emptyList();
        if (!file.exists()) {
            loaded = true;
            return;
        }
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        // Voices of another speaker model cannot be compared with those of this one
        if (lines.isEmpty() || !lines.get(0).equals(HEADER_PREFIX + "\t" + dim)) {
            loaded = true;
            return;
        }
        List<Person> list = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            String[] parts = lines.get(i).split("\\t", 3);
            if (parts.length != 3) continue; // malformed
            try {
                float[] v = decode(parts[2]);
                if (VoiceMean.normalise(v) != null) addSample(list, parts[0], parts[1], v);
            } catch (IllegalArgumentException e) {
                // One damaged line must not cost the other voices
            }
        }
        people = Collections.unmodifiableList(list);
        loaded = true;
    }

    // --- writing ---

    private void persist(List<Person> state) throws IOException {
        if (state.isEmpty()) {
            Files.deleteIfExists(file.toPath());
            this.people = Collections.emptyList();
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(HEADER_PREFIX).append('\t').append(dim).append('\n');
        for (Person p : state) {
            for (Sample s : p.samples) {
                sb.append(p.name).append('\t').append(s.session).append('\t')
                        .append(encode(s.sum)).append('\n');
            }
        }
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null) Files.createDirectories(parent.toPath());
        File tmp = new File(file.getAbsolutePath() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            fos.flush();
            fos.getFD().sync();
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        this.people = state;
    }

    // --- helpers ---

    private float[] decode(String b64) {
        byte[] raw = Base64.getDecoder().decode(b64);
        if (raw.length != dim * 4) return null;
        float[] v = new float[dim];
        ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < dim; i++) v[i] = bb.getFloat();
        return v;
    }

    private String encode(float[] v) {
        ByteBuffer bb = ByteBuffer.allocate(dim * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float x : v) bb.putFloat(x);
        return Base64.getEncoder().withoutPadding().encodeToString(bb.array());
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\r\\n\\t]+", " ").trim();
    }

    private static int findPerson(List<Person> list, String name) {
        for (int i = 0; i < list.size(); i++) if (list.get(i).name.equals(name)) return i;
        return -1;
    }

    private static int findSample(List<Sample> list, String session) {
        for (int i = 0; i < list.size(); i++) if (list.get(i).session.equals(session)) return i;
        return -1;
    }

    private static void addSample(List<Person> list, String name, String session, float[] v) {
        int idx = findPerson(list, name);
        if (idx < 0) {
            if (list.size() >= MAX_PEOPLE) list.remove(0);
            list.add(new Person(name, Collections.singletonList(new Sample(session, v))));
        } else {
            Person p = list.get(idx);
            List<Sample> ss = new ArrayList<>(p.samples);
            int si = findSample(ss, session);
            if (si >= 0) ss.set(si, new Sample(session, v));
            else ss.add(new Sample(session, v));
            if (ss.size() > MAX_SAMPLES) ss.remove(0);
            list.set(idx, new Person(name, Collections.unmodifiableList(ss)));
        }
    }

    private static Sample addSum(Sample a, Sample b) {
        float[] r = new float[a.sum.length];
        for (int i = 0; i < r.length; i++) r[i] = a.sum[i] + b.sum[i];
        return new Sample(a.session, r);
    }

    private static float vecLength(float[] v) {
        double sq = 0;
        for (float x : v) sq += (double) x * x;
        return (float) Math.sqrt(sq);
    }

    private float[] zeroVec() { return new float[dim]; }

    // --- immutable value types ---

    private static final class Sample {
        final String session;
        final float[] sum;

        Sample(String session, float[] sum) {
            this.session = session;
            this.sum = sum;
        }
    }

    private static final class Person {
        final String name;
        final List<Sample> samples;

        Person(String name, List<Sample> samples) {
            this.name = name;
            this.samples = samples;
        }
    }
}
