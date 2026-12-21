package com.example.subtitles.model.send;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** {@link MacClient.Http} over {@link HttpURLConnection}; file bodies are streamed. */
public final class UrlConnectionHttp implements MacClient.Http {

    static final int CONNECT_TIMEOUT_MS = 15_000;
    static final int READ_TIMEOUT_MS = 60_000;
    private static final int MAX_ANSWER_BYTES = 1024 * 1024;
    private static final int BUFFER = 64 * 1024;

    @Override
    public MacClient.Response request(String method, String url, Map<String, String> headers,
                                      File bodyFile, byte[] body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(CONNECT_TIMEOUT_MS);
            c.setReadTimeout(READ_TIMEOUT_MS);
            c.setInstanceFollowRedirects(false); // never carry the key to another host
            c.setUseCaches(false);
            c.setRequestMethod(method);
            c.setRequestProperty("User-Agent", "phude-android");
            for (Map.Entry<String, String> h : headers.entrySet()) {
                c.setRequestProperty(h.getKey(), h.getValue());
            }
            if (bodyFile != null) {
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(bodyFile.length());
                try (InputStream in = new FileInputStream(bodyFile);
                     OutputStream out = c.getOutputStream()) {
                    byte[] buffer = new byte[BUFFER];
                    for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                }
            } else if (body != null) {
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(body.length);
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body);
                }
            }
            int code = c.getResponseCode();
            InputStream answer = code >= 400 ? c.getErrorStream() : c.getInputStream();
            return new MacClient.Response(code, read(answer));
        } finally {
            c.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = s.read(buffer)) > 0; ) {
                if (out.size() + n > MAX_ANSWER_BYTES) break;
                out.write(buffer, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }
}
