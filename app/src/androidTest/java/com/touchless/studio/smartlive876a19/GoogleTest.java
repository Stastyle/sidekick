package com.touchless.studio.smartlive876a19;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Locale;

/**
 * The real Google endpoints, with a key that does not exist: the phone reaches them over TLS and the app reads
 * their refusal correctly. Needs the internet. A real key is never used by the tests.
 */
public class GoogleTest {
    private static final String NOT_A_KEY = "smart-live-test-not-a-real-key";

    @Test
    public void geminiApiRefusesAnInventedKeyInWords() {
        String reason = Gemini.probe(NOT_A_KEY, Prefs.DEFAULT_ANALYSIS_MODEL);
        assertNotNull("an invented key must not pass", reason);
        assertTrue("the reason names the key: " + reason, reason.toLowerCase(Locale.US).contains("api key"));
    }

    @Test
    public void liveApiRefusesAnInventedKeyAsAKeyProblem() throws Exception {
        final LiveProtocolTest.Events ev = new LiveProtocolTest.Events();
        LiveTranscriber t = new LiveTranscriber(NOT_A_KEY, Prefs.DEFAULT_LIVE_MODEL, new String[0], false, null, ev);
        t.start();
        assertTrue("an answer came: " + ev.log, LiveProtocolTest.await(() -> ev.hasPrefix("error:"), 30000));
        assertTrue("it is a key problem: " + ev.log, ev.hasPrefix("error:" + LiveTranscriber.ERR_KEY + ":"));
        t.stop(() -> { });
    }
}
