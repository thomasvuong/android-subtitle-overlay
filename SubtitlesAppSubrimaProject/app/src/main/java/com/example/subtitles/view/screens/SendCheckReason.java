package com.example.subtitles.view.screens;

import com.example.subtitles.R;

/** Turns a failed "can it send?" check into a short reason a non-technical reader understands. */
final class SendCheckReason {

    private SendCheckReason() {}

    /** @return a string resource id for the reason */
    static int of(Throwable e) {
        String msg = e.getMessage() == null ? "" : e.getMessage();
        if (msg.startsWith("pointer")) return R.string.send_why_no_address;
        if (msg.startsWith("health answered")) return R.string.send_why_not_answering;
        if (e instanceof java.io.IOException) return R.string.send_why_network;
        return R.string.send_why_unknown;
    }
}
