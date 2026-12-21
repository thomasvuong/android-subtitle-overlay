package com.example.subtitles.model.send;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * The pairing code the owner's computer shows: where to find it (a pointer url), the key to use
 * and, optionally, an e-mail address for when the computer cannot be reached.
 * Format: {@code phude1:<base64url of {"p": "...", "t": "...", "m": "..."}>}.
 */
public final class Pairing {

    public static final String PREFIX = "phude1:";
    private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_-]{32,512}$");
    private static final Pattern MAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]{2,}$");
    private static final int MAX_CODE_LENGTH = 8192;

    public final String pointerUrl;
    public final String token;
    /** Empty when the code names no address. */
    public final String fallbackMail;

    private Pairing(String pointerUrl, String token, String fallbackMail) {
        this.pointerUrl = pointerUrl;
        this.token = token;
        this.fallbackMail = fallbackMail;
    }

    /** @return null when {@code raw} is not a valid pairing code */
    public static Pairing parse(String raw) {
        if (raw == null) return null;
        String code = raw.replaceAll("\\s+", ""); // pasted codes may be wrapped
        if (code.length() > MAX_CODE_LENGTH || !code.startsWith(PREFIX)) return null;
        try {
            byte[] json = Base64.getUrlDecoder().decode(code.substring(PREFIX.length()));
            JsonElement root = JsonParser.parseString(new String(json, StandardCharsets.UTF_8));
            if (!root.isJsonObject()) return null;
            JsonObject o = root.getAsJsonObject();
            String p = string(o, "p");
            String t = string(o, "t");
            String m = string(o, "m").trim();
            if (!isHttpsUrl(p) || !TOKEN.matcher(t).matches()) return null;
            if (!m.isEmpty() && !isMail(m)) return null;
            return new Pairing(p, t, m);
        } catch (RuntimeException e) { // bad base64, bad JSON, wrong types
            return null;
        }
    }

    private static String string(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull()) return "";
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(key + " is not a string");
        }
        return e.getAsString();
    }

    /** True for an absolute https url with a host. */
    public static boolean isHttpsUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            URI uri = new URI(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && !uri.getHost().isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isMail(String mail) {
        return mail != null && MAIL.matcher(mail).matches();
    }

    /** Shows enough of an address to recognise it: {@code pk***@mail…}. */
    public static String maskMail(String mail) {
        if (!isMail(mail)) return "";
        int at = mail.indexOf('@');
        String local = mail.substring(0, Math.min(2, at));
        String domain = mail.substring(at + 1);
        String start = domain.substring(0, Math.min(4, domain.length()));
        return local + "***@" + start + (domain.length() > start.length() ? "…" : "");
    }

    @Override
    public String toString() {
        return "Pairing{pointer=" + pointerUrl + ", token=***, mail=" + maskMail(fallbackMail) + "}";
    }
}
