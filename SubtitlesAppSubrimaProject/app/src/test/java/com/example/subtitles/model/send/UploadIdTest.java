package com.example.subtitles.model.send;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UploadIdTest {

    @Test
    public void isValidForTheComputerAndNewEachTime() {
        String a = UploadId.newFor("2026-12-21_20-44-00");
        String b = UploadId.newFor("2026-12-21_20-44-00");
        assertTrue(a, MacClient.UPLOAD_ID.matcher(a).matches());
        assertEquals(18, a.length());
        assertTrue(a.matches("^s-[0-9a-f]{16}$"));
        assertNotEquals(a, b);
        assertEquals(UploadId.of("x", "y"), UploadId.of("x", "y"));
    }
}
