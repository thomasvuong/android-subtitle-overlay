package com.example.subtitles.model.send;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

public class PairingTest {

    static final String TOKEN = "abcdefghijklmnopqrstuvwxyz0123456789_-AB";

    static String code(String json) {
        return Pairing.PREFIX + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    static String valid() {
        return code("{\"p\":\"https://api.example.test/gists/1\",\"t\":\"" + TOKEN
                + "\",\"m\":\"someone@example.test\"}");
    }

    @Test
    public void parsesAValidCode() {
        Pairing p = Pairing.parse(valid());
        assertNotNull(p);
        assertEquals("https://api.example.test/gists/1", p.pointerUrl);
        assertEquals(TOKEN, p.token);
        assertEquals("someone@example.test", p.fallbackMail);
    }

    @Test
    public void mailIsOptionalAndWhitespaceIsIgnored() {
        String c = code("{\"p\":\"https://api.example.test/g\",\"t\":\"" + TOKEN + "\"}");
        Pairing p = Pairing.parse("  " + c.substring(0, 20) + "\n" + c.substring(20) + " ");
        assertNotNull(p);
        assertEquals("", p.fallbackMail);
    }

    @Test
    public void rejectsBadCodes() {
        assertNull(Pairing.parse(null));
        assertNull(Pairing.parse(""));
        assertNull(Pairing.parse(valid().substring(Pairing.PREFIX.length())));
        assertNull(Pairing.parse("phude2:" + valid().substring(Pairing.PREFIX.length())));
        assertNull(Pairing.parse(Pairing.PREFIX + "!!!not base64!!!"));
        assertNull(Pairing.parse(code("not json")));
        assertNull(Pairing.parse(code("[1,2]")));
        // http pointer
        assertNull(Pairing.parse(code("{\"p\":\"http://x.test/g\",\"t\":\"" + TOKEN + "\"}")));
        // short token, bad characters
        assertNull(Pairing.parse(code("{\"p\":\"https://x.test/g\",\"t\":\"short\"}")));
        assertNull(Pairing.parse(code("{\"p\":\"https://x.test/g\",\"t\":\"" + TOKEN + "+/\"}")));
        // bad mail, wrong type
        assertNull(Pairing.parse(code("{\"p\":\"https://x.test/g\",\"t\":\"" + TOKEN
                + "\",\"m\":\"not-a-mail\"}")));
        assertNull(Pairing.parse(code("{\"p\":\"https://x.test/g\",\"t\":12}")));
    }

    @Test
    public void toStringHidesTheToken() {
        String s = Pairing.parse(valid()).toString();
        assertFalse(s.contains(TOKEN));
        assertTrue(s.contains("***"));
    }

    @Test
    public void masksMail() {
        assertEquals("so***@exam…", Pairing.maskMail("someone@example.test"));
        assertEquals("a***@b.co", Pairing.maskMail("a@b.co"));
        assertEquals("", Pairing.maskMail("nope"));
    }
}
