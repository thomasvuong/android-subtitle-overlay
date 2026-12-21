package com.example.subtitles.model.send;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

public class MacClientTest {

    private static final String POINTER = "https://api.example.test/gists/1";
    private static final String OLD = "https://old.example.test";
    private static final String NEW = "https://new.example.test";
    private static final String UPLOAD = "s-0123456789abcdef";

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    /** Answers are queued per call; an exception in the queue is thrown. */
    private static final class FakeHttp implements MacClient.Http {
        final Deque<Object> answers = new ArrayDeque<>();
        final List<String> calls = new ArrayList<>();
        final List<Map<String, String>> headers = new ArrayList<>();
        final List<String> bodies = new ArrayList<>();

        FakeHttp then(int code, String body) {
            answers.add(new MacClient.Response(code, body));
            return this;
        }

        FakeHttp fail(IOException e) {
            answers.add(e);
            return this;
        }

        @Override
        public MacClient.Response request(String method, String url, Map<String, String> h,
                                          File bodyFile, byte[] body) throws IOException {
            calls.add(method + " " + url);
            headers.add(h);
            bodies.add(body == null ? null : new String(body, StandardCharsets.UTF_8));
            Object a = answers.poll();
            if (a == null) throw new AssertionError("unexpected call " + method + " " + url);
            if (a instanceof IOException) throw (IOException) a;
            return (MacClient.Response) a;
        }
    }

    private static final class MemoryCache implements MacClient.UrlCache {
        String url;

        @Override public String get() { return url; }
        @Override public void put(String u) { url = u; }
    }

    private FakeHttp http;
    private MemoryCache cache;
    private MacClient client;
    private File txt;
    private File m4a;

    private static String gist(String url) {
        String inner = "{\"url\":\"" + url + "\",\"updated\":\"2026-12-21\"}";
        return "{\"files\":{\"phude.json\":{\"content\":" + com.google.gson.JsonParser
                .parseString("\"" + inner.replace("\"", "\\\"") + "\"").toString() + "}}}";
    }

    private File file(String name, int size) throws IOException {
        File f = new File(tmp.getRoot(), name);
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(new byte[size]);
        }
        return f;
    }

    @Before
    public void setUp() throws IOException {
        http = new FakeHttp();
        cache = new MemoryCache();
        client = new MacClient(Pairing.parse(PairingTest.valid()), http, cache);
        txt = file("21-12-2026 20-44.txt", 10);
        m4a = file("21-12-2026 20-44.m4a", 20);
    }

    private static final String OK_PUT = "{\"ok\":true,\"name\":\"x\",\"size\":1}";
    private static final String OK_COMMIT = "{\"ok\":true,\"itemId\":\"i1\",\"duplicate\":false,\"files\":[]}";

    @Test
    public void happyPathSendsTextAndAudioThenCommits() {
        http.then(200, gist(NEW)).then(200, OK_PUT).then(200, OK_PUT).then(200, OK_COMMIT);
        MacClient.Result r = client.sendSession(UPLOAD, "Buổi sáng", txt, m4a);
        assertEquals(MacClient.Result.Kind.SENT, r.kind);
        assertFalse(r.textOnly);
        assertEquals("GET " + POINTER, http.calls.get(0));
        assertEquals("PUT " + NEW + "/v1/items/" + UPLOAD + "/files/21-12-2026%2020-44.txt",
                http.calls.get(1));
        assertEquals("PUT " + NEW + "/v1/items/" + UPLOAD + "/files/21-12-2026%2020-44.m4a",
                http.calls.get(2));
        assertEquals("POST " + NEW + "/v1/items/" + UPLOAD + "/commit", http.calls.get(3));
        assertEquals("text/plain; charset=utf-8", http.headers.get(1).get("Content-Type"));
        assertEquals("audio/mp4", http.headers.get(2).get("Content-Type"));
        assertEquals("Bearer " + PairingTest.TOKEN, http.headers.get(1).get("Authorization"));
        assertFalse("the key never goes to the pointer",
                http.headers.get(0).containsKey("Authorization"));
        String commit = http.bodies.get(3);
        assertTrue(commit, commit.contains("\"session\":\"Buổi sáng\""));
        assertTrue(commit, commit.contains("\"files\":[\"21-12-2026 20-44.txt\",\"21-12-2026 20-44.m4a\"]"));
        assertEquals(NEW, cache.url);
    }

    @Test
    public void rereadsPointerWhenCachedUrlFails() {
        cache.url = OLD;
        http.fail(new UnknownHostException("old")).then(200, gist(NEW))
                .then(200, OK_PUT).then(200, OK_COMMIT);
        MacClient.Result r = client.sendSession(UPLOAD, "a", txt, null);
        assertEquals(MacClient.Result.Kind.SENT, r.kind);
        assertTrue(http.calls.get(0).startsWith("PUT " + OLD));
        assertEquals("GET " + POINTER, http.calls.get(1));
        assertTrue(http.calls.get(2).startsWith("PUT " + NEW));
        assertEquals(NEW, cache.url);
    }

    @Test
    public void rereadsPointerOn5xxAnd404OfCachedUrl() {
        cache.url = OLD;
        http.then(530, "").then(200, gist(NEW)).then(200, OK_PUT).then(200, OK_COMMIT);
        assertEquals(MacClient.Result.Kind.SENT, client.sendSession(UPLOAD, "a", txt, null).kind);
        cache.url = OLD;
        http.then(404, "").then(200, gist(NEW)).then(200, OK_PUT).then(200, OK_COMMIT);
        assertEquals(MacClient.Result.Kind.SENT, client.sendSession(UPLOAD, "a", txt, null).kind);
    }

    @Test
    public void unauthorizedIsPermanent() {
        cache.url = NEW;
        http.then(401, "{\"ok\":false,\"error\":\"unauthorized\"}");
        MacClient.Result r = client.sendSession(UPLOAD, "a", txt, m4a);
        assertEquals(MacClient.Result.Kind.PERMANENT, r.kind);
        assertEquals("unauthorized", r.reason);
        assertEquals(1, http.calls.size());
    }

    @Test
    public void rateLimitIsRetry() {
        cache.url = NEW;
        http.then(429, "{\"ok\":false,\"error\":\"rate_limited\"}");
        assertEquals(MacClient.Result.Kind.RETRY, client.sendSession(UPLOAD, "a", txt, null).kind);
    }

    @Test
    public void serverErrorTwiceIsRetry() {
        cache.url = OLD;
        http.then(502, "").then(200, gist(NEW)).then(503, "");
        assertEquals(MacClient.Result.Kind.RETRY, client.sendSession(UPLOAD, "a", txt, null).kind);
        assertEquals(3, http.calls.size());
    }

    @Test
    public void unreachablePointerIsRetry() {
        http.fail(new UnknownHostException("gist"));
        assertEquals(MacClient.Result.Kind.RETRY, client.sendSession(UPLOAD, "a", txt, null).kind);
    }

    @Test
    public void networkErrorOnFreshUrlIsRetryWithoutSecondPointerRead() {
        http.then(200, gist(NEW)).fail(new IOException("reset"));
        assertEquals(MacClient.Result.Kind.RETRY, client.sendSession(UPLOAD, "a", txt, null).kind);
        assertEquals(2, http.calls.size());
    }

    @Test
    public void tooLargeAudioSendsTextOnly() {
        cache.url = NEW;
        http.then(200, OK_PUT).then(413, "{\"ok\":false,\"error\":\"too_large\"}")
                .then(200, OK_COMMIT);
        MacClient.Result r = client.sendSession(UPLOAD, "a", txt, m4a);
        assertEquals(MacClient.Result.Kind.SENT, r.kind);
        assertTrue(r.textOnly);
        assertTrue(http.bodies.get(2), http.bodies.get(2).contains("\"files\":[\"21-12-2026 20-44.txt\"]"));
    }

    @Test
    public void duplicateCommitCountsAsSent() {
        cache.url = NEW;
        http.then(200, OK_PUT).then(200, "{\"ok\":true,\"itemId\":\"i1\",\"duplicate\":true}");
        MacClient.Result r = client.sendSession(UPLOAD, "a", txt, null);
        assertEquals(MacClient.Result.Kind.SENT, r.kind);
        assertTrue(r.duplicate);
    }

    @Test
    public void missingFileReuploadsOnceThenCommits() {
        cache.url = NEW;
        http.then(200, OK_PUT).then(200, OK_PUT)
                .then(400, "{\"ok\":false,\"error\":\"missing_file\"}")
                .then(200, OK_PUT).then(200, OK_PUT).then(200, OK_COMMIT);
        assertEquals(MacClient.Result.Kind.SENT, client.sendSession(UPLOAD, "a", txt, m4a).kind);
        assertEquals(6, http.calls.size());
        assertTrue(http.calls.get(3).startsWith("PUT "));
        assertTrue(http.calls.get(5).startsWith("POST "));
    }

    @Test
    public void secondBadRequestIsPermanent() {
        cache.url = NEW;
        http.then(200, OK_PUT).then(400, "{\"ok\":false,\"error\":\"missing_file\"}")
                .then(200, OK_PUT).then(400, "{\"ok\":false,\"error\":\"bad_request\"}");
        MacClient.Result r = client.sendSession(UPLOAD, "a", txt, null);
        assertEquals(MacClient.Result.Kind.PERMANENT, r.kind);
        assertTrue(r.reason, r.reason.contains("bad_request"));
    }

    @Test
    public void badUploadIdIsPermanentWithoutCalls() {
        assertEquals(MacClient.Result.Kind.PERMANENT, client.sendSession("short", "a", txt, null).kind);
        assertEquals(MacClient.Result.Kind.PERMANENT, client.sendSession("bad/id/12345", "a", txt, null).kind);
        assertTrue(http.calls.isEmpty());
    }

    @Test
    public void healthRereadsPointerAfterFailure() throws IOException {
        cache.url = OLD;
        http.fail(new UnknownHostException("old")).then(200, gist(NEW)).then(200, "{\"ok\":true}");
        client.checkHealth();
        assertEquals("GET " + NEW + "/v1/health", http.calls.get(2));
        assertFalse(http.headers.get(2).containsKey("Authorization"));
    }

    @Test
    public void pointerParsing() {
        assertEquals(NEW, MacClient.parsePointer(gist(NEW + "/")));
        assertEquals(null, MacClient.parsePointer(gist("http://plain.example.test")));
        assertEquals(null, MacClient.parsePointer("{\"files\":{}}"));
        assertEquals(null, MacClient.parsePointer("garbage"));
    }
}
