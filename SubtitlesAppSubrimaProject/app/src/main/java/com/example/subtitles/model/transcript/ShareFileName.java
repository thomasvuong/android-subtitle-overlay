package com.example.subtitles.model.transcript;

/** Turns a session name into a file name every phone, computer and chat app accepts. */
public final class ShareFileName {

    // With 3-byte Vietnamese letters this stays below the 255-byte limit of file systems
    static final int MAX_LENGTH = 80;
    private static final String FALLBACK = "Phu de";

    private ShareFileName() {}

    public static String of(String sessionName) {
        String s = sessionName == null ? "" : sessionName;
        s = s.replaceAll("[/\\\\:]", "-") // keeps dates readable: 19-12-2026 08-05
                // also invisible direction marks, which can disguise a file name
                .replaceAll("[*?\"<>|\\p{Cc}\\u2028\\u2029\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]", " ")
                .replaceAll("\\s+", " ")
                .replaceAll("^[. ]+", "");
        if (s.length() > MAX_LENGTH) {
            int cut = Character.isHighSurrogate(s.charAt(MAX_LENGTH - 1)) ? MAX_LENGTH - 1 : MAX_LENGTH;
            s = s.substring(0, cut);
        }
        s = s.replaceAll("[. ]+$", "");
        return (s.isEmpty() ? FALLBACK : s) + ".txt";
    }
}
