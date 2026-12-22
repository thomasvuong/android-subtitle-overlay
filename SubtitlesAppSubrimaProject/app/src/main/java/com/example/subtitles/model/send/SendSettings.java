package com.example.subtitles.model.send;

import android.content.Context;
import android.content.SharedPreferences;

import com.example.subtitles.BuildConfig;

import java.util.HashSet;
import java.util.Set;

/** What the user chose about sending sessions to the owner's computer, and what was sent. */
public final class SendSettings implements MacClient.UrlCache {

    public static final String PREFS = "subrima_prefs";
    /**
     * On by default. A new key: the old {@code pref_auto_send} may hold a false left over from
     * when sending needed a pasted code, and is ignored.
     */
    public static final String PREF_AUTO_SEND = "pref_auto_send2";
    public static final String PREF_PAIRING = "pref_pairing";
    public static final String PREF_FALLBACK_MAIL = "pref_fallback_mail";
    public static final String PREF_SEND_AUDIO = "pref_send_audio";
    static final String PREF_MAC_URL = "pref_mac_url";
    static final String PREF_SENT = "pref_sent_sessions";
    /** Older entries are dropped; a sent mark only matters for recent sessions. */
    private static final int MAX_SENT = 500;

    private final SharedPreferences prefs;
    /** Pairing code built into the app; "" when the build has none. */
    private final String defaultPairing;

    public SendSettings(Context context) {
        this(context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE),
                BuildConfig.DEFAULT_PAIRING);
    }

    SendSettings(SharedPreferences prefs, String defaultPairing) {
        this.prefs = prefs;
        this.defaultPairing = defaultPairing == null ? "" : defaultPairing;
    }

    public boolean autoSend() {
        return prefs.getBoolean(PREF_AUTO_SEND, true);
    }

    public void setAutoSend(boolean on) {
        prefs.edit().putBoolean(PREF_AUTO_SEND, on).apply();
    }

    public boolean sendAudio() {
        return prefs.getBoolean(PREF_SEND_AUDIO, true);
    }

    public void setSendAudio(boolean on) {
        prefs.edit().putBoolean(PREF_SEND_AUDIO, on).apply();
    }

    /**
     * The code the user pasted when it is valid, else the one built into the app.
     * Null when neither is valid.
     */
    public Pairing pairing() {
        Pairing pasted = Pairing.parse(prefs.getString(PREF_PAIRING, null));
        return pasted != null ? pasted : Pairing.parse(defaultPairing);
    }

    /** True when sending uses the code built into the app (nothing valid was pasted). */
    public boolean isDefaultPairing() {
        return Pairing.parse(prefs.getString(PREF_PAIRING, null)) == null
                && Pairing.parse(defaultPairing) != null;
    }

    /** Saves a valid code; a new computer means a new address and the code's own e-mail. */
    public void savePairing(String code) {
        prefs.edit().putString(PREF_PAIRING, code.replaceAll("\\s+", ""))
                .remove(PREF_MAC_URL)
                .remove(PREF_FALLBACK_MAIL)
                .apply();
    }

    /** Empty when there is none. */
    public String fallbackMail() {
        String mail = prefs.getString(PREF_FALLBACK_MAIL, "");
        if (mail != null && !mail.isEmpty()) return mail;
        Pairing p = pairing();
        return p == null ? "" : p.fallbackMail;
    }

    @Override
    public String get() {
        return prefs.getString(PREF_MAC_URL, null);
    }

    @Override
    public void put(String url) {
        prefs.edit().putString(PREF_MAC_URL, url).apply();
    }

    public synchronized void markSent(String sessionId) {
        Set<String> sent = new HashSet<>(prefs.getStringSet(PREF_SENT, new HashSet<>()));
        if (sent.size() >= MAX_SENT) sent.clear();
        sent.add(sessionId);
        prefs.edit().putStringSet(PREF_SENT, sent).apply();
    }

    public Set<String> sentSessions() {
        return new HashSet<>(prefs.getStringSet(PREF_SENT, new HashSet<>()));
    }
}
