package com.example.subtitles.view.screens;

import static org.junit.Assert.assertEquals;

import com.example.subtitles.R;

import org.junit.Test;

import java.io.IOException;
import java.net.UnknownHostException;

public class SendCheckReasonTest {

    @Test
    public void mapsEachFailureToAPlainReason() {
        assertEquals(R.string.send_why_no_address, SendCheckReason.of(new IOException("pointer answered 404")));
        assertEquals(R.string.send_why_no_address, SendCheckReason.of(new IOException("pointer has no address")));
        assertEquals(R.string.send_why_not_answering, SendCheckReason.of(new IOException("health answered 502")));
        assertEquals(R.string.send_why_network, SendCheckReason.of(new UnknownHostException()));
        assertEquals(R.string.send_why_unknown, SendCheckReason.of(new IllegalStateException()));
    }
}
