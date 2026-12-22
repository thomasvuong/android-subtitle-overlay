package com.example.subtitles.model.send;

import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** In-memory SharedPreferences for unit tests (no Android runtime needed). */
final class MemoryPrefs implements SharedPreferences {

    private final Map<String, Object> values = new HashMap<>();

    @Override public Map<String, ?> getAll() { return new HashMap<>(values); }
    @Override public String getString(String k, String d) { return values.containsKey(k) ? (String) values.get(k) : d; }
    @SuppressWarnings("unchecked")
    @Override public Set<String> getStringSet(String k, Set<String> d) {
        return values.containsKey(k) ? new HashSet<>((Set<String>) values.get(k)) : d;
    }
    @Override public int getInt(String k, int d) { return values.containsKey(k) ? (Integer) values.get(k) : d; }
    @Override public long getLong(String k, long d) { return values.containsKey(k) ? (Long) values.get(k) : d; }
    @Override public float getFloat(String k, float d) { return values.containsKey(k) ? (Float) values.get(k) : d; }
    @Override public boolean getBoolean(String k, boolean d) { return values.containsKey(k) ? (Boolean) values.get(k) : d; }
    @Override public boolean contains(String k) { return values.containsKey(k); }
    @Override public Editor edit() { return new MemoryEditor(); }
    @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
    @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}

    private final class MemoryEditor implements Editor {
        private final Map<String, Object> puts = new HashMap<>();
        private final Set<String> removes = new HashSet<>();
        private boolean clear;

        @Override public Editor putString(String k, String v) { puts.put(k, v); return this; }
        @Override public Editor putStringSet(String k, Set<String> v) { puts.put(k, new HashSet<>(v)); return this; }
        @Override public Editor putInt(String k, int v) { puts.put(k, v); return this; }
        @Override public Editor putLong(String k, long v) { puts.put(k, v); return this; }
        @Override public Editor putFloat(String k, float v) { puts.put(k, v); return this; }
        @Override public Editor putBoolean(String k, boolean v) { puts.put(k, v); return this; }
        @Override public Editor remove(String k) { removes.add(k); return this; }
        @Override public Editor clear() { clear = true; return this; }
        @Override public boolean commit() { apply(); return true; }
        @Override public void apply() {
            if (clear) values.clear();
            for (String k : removes) values.remove(k);
            values.putAll(puts);
        }
    }
}
