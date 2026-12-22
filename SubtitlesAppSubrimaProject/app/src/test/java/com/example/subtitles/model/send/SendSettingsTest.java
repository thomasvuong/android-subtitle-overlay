package com.example.subtitles.model.send;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SendSettingsTest {

    private static final String TOKEN = PairingTest.TOKEN;

    private static String pairing(String pointer, String mail) {
        return PairingTest.code("{\"p\":\"" + pointer + "\",\"t\":\"" + TOKEN + "\""
                + (mail == null ? "" : ",\"m\":\"" + mail + "\"") + "}");
    }

    private static final String BUILT_IN = pairing("https://built-in.example.test/p", "home@example.test");
    private static final String PASTED = pairing("https://pasted.example.test/p", null);

    @Test
    public void usesTheBuiltInPairingWhenNothingWasPasted() {
        SendSettings s = new SendSettings(new MemoryPrefs(), BUILT_IN);
        Pairing p = s.pairing();
        assertNotNull(p);
        assertEquals("https://built-in.example.test/p", p.pointerUrl);
        assertTrue(s.isDefaultPairing());
        assertEquals("home@example.test", s.fallbackMail());
    }

    @Test
    public void aPastedValidPairingWins() {
        SendSettings s = new SendSettings(new MemoryPrefs(), BUILT_IN);
        s.savePairing(PASTED);
        assertEquals("https://pasted.example.test/p", s.pairing().pointerUrl);
        assertFalse(s.isDefaultPairing());
    }

    @Test
    public void aPastedInvalidPairingFallsBackToTheBuiltInOne() {
        MemoryPrefs prefs = new MemoryPrefs();
        prefs.edit().putString(SendSettings.PREF_PAIRING, "phude1:not-valid").apply();
        SendSettings s = new SendSettings(prefs, BUILT_IN);
        assertEquals("https://built-in.example.test/p", s.pairing().pointerUrl);
        assertTrue(s.isDefaultPairing());
    }

    @Test
    public void anInvalidOrEmptyBuiltInPairingMeansNotPaired() {
        assertNull(new SendSettings(new MemoryPrefs(), "phude1:garbage").pairing());
        assertNull(new SendSettings(new MemoryPrefs(), "").pairing());
        assertNull(new SendSettings(new MemoryPrefs(), null).pairing());
        assertFalse(new SendSettings(new MemoryPrefs(), "").isDefaultPairing());
        assertEquals("", new SendSettings(new MemoryPrefs(), "").fallbackMail());
    }

    @Test
    public void autoSendIsOnByDefaultEvenIfTheOldKeySaysOff() {
        MemoryPrefs prefs = new MemoryPrefs();
        prefs.edit().putBoolean("pref_auto_send", false).apply();
        SendSettings s = new SendSettings(prefs, "");
        assertTrue(s.autoSend());
        s.setAutoSend(false);
        assertFalse(s.autoSend());
        assertFalse(prefs.getBoolean("pref_auto_send2", true));
    }

    @Test
    public void sendAudioIsOnByDefault() {
        assertTrue(new SendSettings(new MemoryPrefs(), "").sendAudio());
    }
}
