package com.touchless.studio.smartlive876a19;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** The live transcriber against a stand-in for the Gemini Live API running on this phone (no internet needed). */
public class LiveProtocolTest {

    static final class Events implements LiveTranscriber.Callback {
        final List<String> log = Collections.synchronizedList(new ArrayList<String>());

        @Override
        public void onLiveState(int state) {
            log.add("state:" + state);
        }

        @Override
        public void onLiveError(int kind, String message) {
            log.add("error:" + kind + ":" + message);
        }

        @Override
        public void onInterim(String text) {
            log.add("interim:" + text);
        }

        @Override
        public void onFinal(String text) {
            log.add("final:" + text);
        }

        boolean has(String event) {
            return log.contains(event);
        }

        int count(String event) {
            synchronized (log) {
                return Collections.frequency(log, event);
            }
        }

        boolean hasPrefix(String prefix) {
            synchronized (log) {
                for (String e : log) if (e.startsWith(prefix)) return true;
            }
            return false;
        }
    }

    static boolean await(Callable<Boolean> condition, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (condition.call()) return true;
            Thread.sleep(25);
        }
        return condition.call();
    }

    private static final String LIVE = "state:" + LiveTranscriber.LIVE;
    private static final String RECONNECTING = "state:" + LiveTranscriber.RECONNECTING;
    private static final byte[] PCM = new byte[3200];

    private static LiveTranscriber transcriber(FakeLive server, Events events) {
        String setup = LiveTranscriber.buildSetup("gemini-3.5-transcribe-live", new String[] {"he-IL"}, false, Arrays.asList("Touchless", "RTK"));
        return new LiveTranscriber(server.url(), setup, events);
    }

    private static void stop(LiveTranscriber t) throws Exception {
        final CountDownLatch done = new CountDownLatch(1);
        t.stop(done::countDown);
        assertTrue("stop finished", done.await(6, TimeUnit.SECONDS));
    }

    @Test
    public void interimThenFinalThenTheLastWordsOnStop() throws Exception {
        try (FakeLive server = new FakeLive()) {
            final Events ev = new Events();
            LiveTranscriber t = transcriber(server, ev);
            t.start();
            assertTrue("went live: " + ev.log, await(() -> ev.has(LIVE), 5000));
            for (int i = 0; i < 5; i++) t.sendAudio(PCM, PCM.length, false);
            assertTrue("interim: " + ev.log, await(() -> ev.has("interim:shalom"), 3000));
            assertTrue("final: " + ev.log, await(() -> ev.has("final:shalom olam 1"), 3000));
            stop(t);
            assertTrue("last words: " + ev.log, ev.has("final:tail 1"));
            assertEquals(5, server.audio.get());
            assertEquals(1, server.streamEnds.get());

            JSONObject setup = new JSONObject(server.setups.get(0)).getJSONObject("setup");
            assertEquals("models/gemini-3.5-transcribe-live", setup.getString("model"));
            assertEquals("TEXT", setup.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0));
            JSONObject transcription = setup.getJSONObject("inputAudioTranscription");
            assertEquals("he-IL", transcription.getJSONArray("languageCodes").getString(0));
            assertEquals("VERBATIM", transcription.getString("mode"));
            assertEquals("RTK", transcription.getJSONArray("customVocabulary").getString(1));
        }
    }

    @Test
    public void audioFromBeforeTheConnectionIsKeptAndSent() throws Exception {
        try (FakeLive server = new FakeLive()) {
            final Events ev = new Events();
            LiveTranscriber t = transcriber(server, ev);
            t.start();
            for (int i = 0; i < 4; i++) t.sendAudio(PCM, PCM.length, false); // most likely before the handshake is done
            assertTrue(await(() -> ev.has(LIVE), 5000));
            t.sendAudio(PCM, PCM.length, false);
            assertTrue("all five chunks arrived", await(() -> server.audio.get() == 5, 3000));
            assertTrue(await(() -> ev.has("final:shalom olam 1"), 3000));
            stop(t);
        }
    }

    @Test
    public void movesToANewSessionBeforeTheTimeLimitWithoutAGap() throws Exception {
        try (final FakeLive server = new FakeLive()) {
            final Events ev = new Events();
            LiveTranscriber t = transcriber(server, ev);
            t.rotateAfterMs = 500;
            t.start();
            assertTrue(await(() -> ev.has(LIVE), 5000));
            long end = System.currentTimeMillis() + 8000;
            int sent = 0;
            while (System.currentTimeMillis() < end && !(server.connections.get() >= 2 && ev.has("final:tail 1"))) {
                t.sendAudio(PCM, PCM.length, true);
                sent++;
                Thread.sleep(40);
            }
            assertTrue("a second session was opened", server.connections.get() >= 2);
            assertTrue("the old session gave its last words: " + ev.log, ev.has("final:tail 1"));
            assertFalse("never reported a lost connection: " + ev.log, ev.has(RECONNECTING));
            final int total = sent;
            assertTrue("no chunk was lost in the move", await(() -> server.audio.get() == total, 3000));
            stop(t);
        }
    }

    @Test
    public void reconnectsAfterALostConnectionAndSendsWhatWasHeardMeanwhile() throws Exception {
        try (final FakeLive server = new FakeLive()) {
            server.dropAfterAudio = 3;
            final Events ev = new Events();
            LiveTranscriber t = transcriber(server, ev);
            t.start();
            assertTrue(await(() -> ev.has(LIVE), 5000));
            for (int i = 0; i < 3; i++) t.sendAudio(PCM, PCM.length, false);
            assertTrue("noticed the loss: " + ev.log, await(() -> ev.has(RECONNECTING), 5000));
            for (int i = 0; i < 4; i++) {
                t.sendAudio(PCM, PCM.length, false);
                Thread.sleep(30);
            }
            assertTrue("live again: " + ev.log, await(() -> ev.count(LIVE) >= 2, 8000));
            assertTrue("the audio from the gap arrived: " + server.audio.get(), await(() -> server.audio.get() >= 7, 4000));
            assertTrue(await(() -> ev.has("final:shalom olam 2"), 3000));
            stop(t);
        }
    }

    @Test
    public void pauseClosesTheSessionAndResumeOpensANewOne() throws Exception {
        try (final FakeLive server = new FakeLive()) {
            final Events ev = new Events();
            LiveTranscriber t = transcriber(server, ev);
            t.start();
            assertTrue(await(() -> ev.has(LIVE), 5000));
            t.sendAudio(PCM, PCM.length, false);
            t.pause();
            assertTrue("the words before the pause: " + ev.log, await(() -> ev.has("final:tail 1"), 3000));
            t.sendAudio(PCM, PCM.length, false); // ignored while paused
            t.resume();
            assertTrue("live again: " + ev.log, await(() -> ev.count(LIVE) >= 2, 6000));
            assertEquals(2, server.connections.get());
            assertEquals(1, server.audio.get());
            stop(t);
        }
    }

    @Test
    public void aRejectedKeyStopsWithAKeyError() throws Exception {
        try (FakeLive server = new FakeLive()) {
            server.rejectReason = "API key not valid. Please pass a valid API key.";
            final Events ev = new Events();
            LiveTranscriber t = transcriber(server, ev);
            t.start();
            assertTrue(ev.log.toString(), await(() -> ev.has("error:" + LiveTranscriber.ERR_KEY + ":API key not valid. Please pass a valid API key."), 5000));
            assertFalse(ev.has(LIVE));
            assertEquals("no pointless retries", 1, server.connections.get());
        }
    }

    @Test
    public void anUnknownModelStopsWithAModelError() throws Exception {
        try (FakeLive server = new FakeLive()) {
            server.rejectReason = "models/nope is not found for API version v1beta, or is not supported for bidiGenerateContent.";
            final Events ev = new Events();
            LiveTranscriber t = transcriber(server, ev);
            t.start();
            assertTrue(ev.log.toString(), await(() -> ev.hasPrefix("error:" + LiveTranscriber.ERR_MODEL + ":models/nope"), 5000));
        }
    }

    @Test
    public void aRefusedHandshakeShowsTheServersMessage() throws Exception {
        try (FakeLive server = new FakeLive()) {
            server.httpStatus = 403;
            final Events ev = new Events();
            LiveTranscriber t = transcriber(server, ev);
            t.start();
            assertTrue(ev.log.toString(), await(() -> ev.has("error:" + LiveTranscriber.ERR_KEY + ":Permission denied"), 5000));
        }
    }

    @Test
    public void noServerAtAllEndsAsANetworkError() throws Exception {
        FakeLive server = new FakeLive();
        String url = server.url();
        server.close(); // nothing listens there any more
        final Events ev = new Events();
        LiveTranscriber t = new LiveTranscriber(url, LiveTranscriber.buildSetup("x", null, false, null), ev);
        t.start();
        assertTrue(ev.log.toString(), await(() -> ev.hasPrefix("error:" + LiveTranscriber.ERR_NETWORK + ":"), 20000));
    }
}
