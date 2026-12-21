package com.example.subtitles.model.send;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Sends one caption session (text, maybe its recording) to the owner's computer. The computer's
 * address changes when its tunnel restarts, so it is read from a pointer and read again whenever
 * the remembered one stops answering.
 */
public final class MacClient {

    /** One HTTP exchange; throws IOException when no answer came (network, DNS, timeout). */
    public interface Http {
        /**
         * @param bodyFile streamed as the body; or
         * @param body     sent as the body; both null: no body
         */
        Response request(String method, String url, Map<String, String> headers, File bodyFile,
                         byte[] body) throws IOException;
    }

    public static final class Response {
        public final int code;
        public final String body;

        public Response(int code, String body) {
            this.code = code;
            this.body = body == null ? "" : body;
        }
    }

    /** Remembers the last address that worked, between runs. */
    public interface UrlCache {
        String get();

        void put(String url);
    }

    public static final class Result {
        public enum Kind { SENT, RETRY, PERMANENT }

        public final Kind kind;
        public final String reason;
        /** The recording was too large and only the text was sent. */
        public final boolean textOnly;
        /** The computer had this item already. */
        public final boolean duplicate;

        private Result(Kind kind, String reason, boolean textOnly, boolean duplicate) {
            this.kind = kind;
            this.reason = reason;
            this.textOnly = textOnly;
            this.duplicate = duplicate;
        }

        static Result sent(boolean textOnly, boolean duplicate) {
            return new Result(Kind.SENT, "", textOnly, duplicate);
        }

        static Result retry(String reason) {
            return new Result(Kind.RETRY, reason, false, false);
        }

        static Result permanent(String reason) {
            return new Result(Kind.PERMANENT, reason, false, false);
        }

        @Override
        public String toString() {
            return kind + (reason.isEmpty() ? "" : "(" + reason + ")")
                    + (textOnly ? " text only" : "") + (duplicate ? " duplicate" : "");
        }
    }

    public static final Pattern UPLOAD_ID = Pattern.compile("^[A-Za-z0-9-]{8,64}$");
    public static final long MAX_TEXT_BYTES = 2L * 1024 * 1024;
    public static final long MAX_AUDIO_BYTES = 60L * 1024 * 1024;
    static final String POINTER_FILE = "phude.json";

    /** The computer is not reachable at this address: read the pointer again. */
    private static final class Unreachable extends Exception {
        Unreachable(String why) {
            super(why);
        }
    }

    private final Pairing pairing;
    private final Http http;
    private final UrlCache cache;

    public MacClient(Pairing pairing, Http http, UrlCache cache) {
        this.pairing = pairing;
        this.http = http;
        this.cache = cache;
    }

    /**
     * @param refresh read the pointer even when an address is remembered
     * @return the computer's base address, without a trailing slash
     */
    public String resolveUrl(boolean refresh) throws IOException {
        String cached = cache.get();
        if (!refresh && cached != null && !cached.isEmpty()) return cached;
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/vnd.github+json"); // the token is for the computer only
        Response r = http.request("GET", pairing.pointerUrl, headers, null, null);
        if (r.code != 200) throw new IOException("pointer answered " + r.code);
        String url = parsePointer(r.body);
        if (url == null) throw new IOException("pointer has no address");
        cache.put(url);
        return url;
    }

    /** The address in a gist API answer, or null. */
    static String parsePointer(String gistJson) {
        try {
            JsonObject files = JsonParser.parseString(gistJson).getAsJsonObject()
                    .getAsJsonObject("files");
            JsonObject file = files.getAsJsonObject(POINTER_FILE);
            JsonObject inner = JsonParser.parseString(file.get("content").getAsString())
                    .getAsJsonObject();
            String url = inner.get("url").getAsString().trim();
            while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
            return Pairing.isHttpsUrl(url) ? url : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Whether the computer answers at all; throws with the reason when it does not. */
    public void checkHealth() throws IOException {
        String url = resolveUrl(false);
        try {
            health(url);
        } catch (IOException e) {
            String fresh = resolveUrl(true);
            health(fresh);
        }
    }

    private void health(String base) throws IOException {
        Response r = http.request("GET", base + "/v1/health", Collections.emptyMap(), null, null);
        if (r.code != 200 || !isOk(r.body)) throw new IOException("health answered " + r.code);
    }

    /**
     * Uploads the files and commits them as one item. Safe to call again with the same
     * {@code uploadId}: the computer then answers with the same receipt.
     *
     * @param audio null: text only
     */
    public Result sendSession(String uploadId, String sessionName, File text, File audio) {
        if (uploadId == null || !UPLOAD_ID.matcher(uploadId).matches()) {
            return Result.permanent("bad upload id");
        }
        if (text == null || !text.isFile()) return Result.permanent("no text file");
        if (text.length() > MAX_TEXT_BYTES) return Result.permanent("too_large");
        boolean textOnly = false;
        if (audio != null && (!audio.isFile() || audio.length() > MAX_AUDIO_BYTES)) {
            textOnly = audio.isFile(); // a missing recording is not worth mentioning
            audio = null;
        }
        String cached = cache.get();
        boolean wasCached = cached != null && !cached.isEmpty();
        String base;
        try {
            base = resolveUrl(false);
        } catch (IOException e) {
            return Result.retry("pointer: " + e.getMessage());
        }
        try {
            return send(base, uploadId, sessionName, text, audio, textOnly);
        } catch (Unreachable first) {
            if (!wasCached) return Result.retry(first.getMessage());
            try {
                base = resolveUrl(true);
                return send(base, uploadId, sessionName, text, audio, textOnly);
            } catch (IOException e) {
                return Result.retry("pointer: " + e.getMessage());
            } catch (Unreachable again) {
                return Result.retry(again.getMessage());
            }
        }
    }

    private Result send(String base, String uploadId, String sessionName, File text, File audio,
                        boolean textOnly) throws Unreachable {
        List<File> files = new ArrayList<>();
        files.add(text);
        if (audio != null) files.add(audio);
        for (int i = 0; i < files.size(); i++) {
            File f = files.get(i);
            Response r = put(base, uploadId, f);
            if (r.code == 413 && f == audio) { // too big for the computer: the text still goes
                files.remove(i--);
                textOnly = true;
                continue;
            }
            Result failed = failure(r, "upload");
            if (failed != null) return failed;
        }
        boolean reput = false;
        while (true) {
            Response r = commit(base, uploadId, sessionName, files);
            if (r.code == 200 && isOk(r.body)) return Result.sent(textOnly, isDuplicate(r.body));
            if (r.code == 400 && !reput) { // a file went missing on the computer: once more
                reput = true;
                for (File f : files) {
                    Result failed = failure(put(base, uploadId, f), "upload");
                    if (failed != null) return failed;
                }
                continue;
            }
            Result failed = failure(r, "commit");
            return failed != null ? failed : Result.retry("commit answered " + r.code);
        }
    }

    /** @return null when the answer is a success */
    private static Result failure(Response r, String step) throws Unreachable {
        if (r.code == 200) return null;
        String code = errorCode(r.body);
        String why = step + " " + r.code + (code.isEmpty() ? "" : " " + code);
        if (r.code == 404 || r.code >= 500) throw new Unreachable(why);
        if (r.code == 401 || r.code == 403) return Result.permanent("unauthorized");
        if (r.code == 429 || r.code == 408) return Result.retry(why);
        return Result.permanent(why);
    }

    private Response put(String base, String uploadId, File f) throws Unreachable {
        Map<String, String> headers = auth();
        headers.put("Content-Type", f.getName().endsWith(".m4a")
                ? "audio/mp4" : "text/plain; charset=utf-8");
        String url = base + "/v1/items/" + uploadId + "/files/" + encode(f.getName());
        return call("PUT", url, headers, f, null);
    }

    private Response commit(String base, String uploadId, String sessionName, List<File> files)
            throws Unreachable {
        JsonObject body = new JsonObject();
        body.addProperty("session", sessionName == null ? "" : sessionName);
        com.google.gson.JsonArray names = new com.google.gson.JsonArray();
        for (File f : files) names.add(f.getName());
        body.add("files", names);
        Map<String, String> headers = auth();
        headers.put("Content-Type", "application/json; charset=utf-8");
        return call("POST", base + "/v1/items/" + uploadId + "/commit", headers, null,
                body.toString().getBytes(StandardCharsets.UTF_8));
    }

    private Response call(String method, String url, Map<String, String> headers, File file,
                          byte[] body) throws Unreachable {
        try {
            return http.request(method, url, headers, file, body);
        } catch (IOException e) {
            throw new Unreachable("network: " + e.getClass().getSimpleName());
        }
    }

    private Map<String, String> auth() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer " + pairing.token);
        return headers;
    }

    /** One path segment: spaces as %20, not +. */
    static String encode(String name) {
        try {
            return URLEncoder.encode(name, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonObject json(String body) {
        try {
            JsonElement e = JsonParser.parseString(body);
            return e.isJsonObject() ? e.getAsJsonObject() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean isOk(String body) {
        JsonObject o = json(body);
        return o != null && o.has("ok") && o.get("ok").isJsonPrimitive() && o.get("ok").getAsBoolean();
    }

    private static boolean isDuplicate(String body) {
        JsonObject o = json(body);
        return o != null && o.has("duplicate") && o.get("duplicate").isJsonPrimitive()
                && o.get("duplicate").getAsBoolean();
    }

    private static String errorCode(String body) {
        JsonObject o = json(body);
        if (o == null || !o.has("error") || !o.get("error").isJsonPrimitive()) return "";
        return o.get("error").getAsString();
    }
}
