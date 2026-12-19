package com.touchless.studio.smartlive876a19;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Live speech to text with the Gemini Live API (model gemini-3.5-transcribe-live) over a WebSocket.
 * Audio goes up as 16 kHz 16-bit mono PCM in 100 ms chunks; the server answers with interim text while someone
 * speaks and the final text of each utterance. A session lasts at most 10 minutes, so a second connection is
 * opened before that and the audio moves to it at a quiet moment. A lost connection is opened again and the
 * last minute of audio is kept and sent when it is back.
 */
final class LiveTranscriber {
    static final int CONNECTING = 1, LIVE = 2, RECONNECTING = 3;
    static final int ERR_KEY = 1, ERR_MODEL = 2, ERR_NETWORK = 3, ERR_OTHER = 4;

    interface Callback {
        void onLiveState(int state);

        /** It stopped for good: a rejected key or model, or no way to connect. */
        void onLiveError(int kind, String message);

        /** The words of the utterance being spoken, so far; each call replaces the one before. */
        void onInterim(String text);

        /** The final text of one utterance. */
        void onFinal(String text);
    }

    static final String ENDPOINT = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";
    private static final int BACKLOG_CHUNKS = 600;      // one minute of audio
    private static final long STALL_BYTES = 6_000_000L; // the socket takes nothing any more
    private static final long SWAP_WAIT_MS = 25_000L;

    /** When the next session is prepared; sessions end at 10 minutes. */
    long rotateAfterMs = 8 * 60_000L + 30_000L;

    private final String url, setup, audioEnd;
    private final Callback cb;
    private final Object lock = new Object();
    private final ScheduledExecutorService timer;
    private final ArrayDeque<String> backlog = new ArrayDeque<>();
    private Conn active, standby;
    private boolean running, paused, everLive;
    private int failures, quickDrops, quietChunks;
    private long swapDeadline;
    private ScheduledFuture<?> rotateTask;

    LiveTranscriber(String apiKey, String model, String[] languageCodes, boolean smart, List<String> vocabulary, Callback cb) {
        this(ENDPOINT + "?key=" + encode(apiKey), buildSetup(model, languageCodes, smart, vocabulary), cb);
    }

    /** Any WebSocket address and setup message (tests). */
    LiveTranscriber(String url, String setup, Callback cb) {
        this.url = url;
        this.setup = setup;
        this.cb = cb;
        this.audioEnd = realtime("audioStreamEnd", Boolean.TRUE);
        this.timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "live-timer");
            t.setDaemon(true);
            return t;
        });
    }

    // ---- messages (pure, tested) ----

    static String buildSetup(String model, String[] languageCodes, boolean smart, List<String> vocabulary) {
        try {
            JSONObject transcription = new JSONObject();
            JSONArray languages = new JSONArray();
            if (languageCodes != null) for (String code : languageCodes) languages.put(code);
            transcription.put("languageCodes", languages);
            transcription.put("mode", smart ? "SMART" : "VERBATIM");
            if (vocabulary != null && !vocabulary.isEmpty()) transcription.put("customVocabulary", new JSONArray(vocabulary));
            JSONObject s = new JSONObject();
            s.put("model", "models/" + model);
            s.put("generationConfig", new JSONObject().put("responseModalities", new JSONArray().put("TEXT")));
            s.put("inputAudioTranscription", transcription);
            return new JSONObject().put("setup", s).toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static String audioMessage(byte[] pcm, int length) {
        String data = Base64.getEncoder().encodeToString(length == pcm.length ? pcm : Arrays.copyOf(pcm, length));
        try {
            return realtime("audio", new JSONObject().put("data", data).put("mimeType", "audio/pcm;rate=16000"));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String realtime(String field, Object value) {
        try {
            return new JSONObject().put("realtimeInput", new JSONObject().put(field, value)).toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (Exception e) {
            return value;
        }
    }

    /** Which kind of failure this is, from the handshake's HTTP status or the close frame. */
    static int classify(int httpStatus, int closeCode, String reason) {
        String r = reason == null ? "" : reason.toLowerCase(Locale.US);
        if (httpStatus == 401 || httpStatus == 403 || r.contains("api key") || r.contains("api_key")
                || r.contains("unauthenticated") || r.contains("permission")) return ERR_KEY;
        if (httpStatus == 404 || r.contains("not found") || r.contains("not supported") || r.contains("unsupported")
                || r.contains("is not available")) return ERR_MODEL;
        if (httpStatus == 0 && (closeCode == 0 || closeCode == 1006)) return ERR_NETWORK;
        return ERR_OTHER;
    }

    /** The message inside a JSON error body, or the text as it is. */
    static String readable(String reason) {
        String r = reason == null ? "" : reason.trim();
        if (r.startsWith("{")) {
            try {
                JSONObject e = new JSONObject(r).optJSONObject("error");
                if (e != null && !e.optString("message", "").isEmpty()) return e.optString("message", "");
            } catch (JSONException ignored) {
            }
        }
        return r;
    }

    // ---- control ----

    void start() {
        Conn c;
        synchronized (lock) {
            if (running) return;
            running = true;
            paused = false;
            failures = 0;
            quickDrops = 0;
            c = active = new Conn();
        }
        cb.onLiveState(CONNECTING);
        c.ws.connect();
    }

    /** 100 ms of PCM. quiet: nobody is speaking right now (a good moment to change sessions). */
    void sendAudio(byte[] pcm, int length, boolean quiet) {
        String message = audioMessage(pcm, length);
        Conn stalled = null;
        synchronized (lock) {
            if (!running || paused) return;
            quietChunks = quiet ? quietChunks + 1 : 0;
            if (standby != null && standby.ready && (quietChunks >= 3 || System.currentTimeMillis() >= swapDeadline)) swapLocked();
            if (active != null && active.ready) {
                if (active.ws.queuedBytes() > STALL_BYTES) {
                    stalled = active;
                } else {
                    flushLocked();
                    if (backlog.isEmpty() && active.ws.sendText(message)) return;
                }
            }
            backlog.add(message);
            while (backlog.size() > BACKLOG_CHUNKS) backlog.poll();
        }
        if (stalled != null) stalled.ws.cancel();
    }

    /** Stops sending and closes the session; resume opens a new one. */
    void pause() {
        final Conn a;
        Conn s;
        synchronized (lock) {
            if (!running || paused) return;
            paused = true;
            a = active;
            s = standby;
            active = null;
            standby = null;
            backlog.clear();
            if (rotateTask != null) rotateTask.cancel(false);
            if (a != null) a.retired = true;
            if (s != null) s.retired = true;
        }
        if (s != null) s.ws.cancel();
        if (a != null) {
            if (a.ready && a.ws.sendText(audioEnd)) later(() -> a.ws.close(1000, "paused"), 3000);
            else a.ws.cancel();
        }
    }

    void resume() {
        Conn c;
        synchronized (lock) {
            if (!running || !paused) return;
            paused = false;
            failures = 0;
            quickDrops = 0;
            c = active = new Conn();
        }
        cb.onLiveState(RECONNECTING);
        c.ws.connect();
    }

    /** Ends the audio, waits a moment for the last words, closes, then calls done (from a background thread). */
    void stop(final Runnable done) {
        final Conn a;
        Conn s;
        synchronized (lock) {
            running = false;
            a = active;
            s = standby;
            active = null;
            standby = null;
            backlog.clear();
            if (rotateTask != null) rotateTask.cancel(false);
            if (a != null) a.retired = true;
            if (s != null) s.retired = true;
        }
        if (s != null) s.ws.cancel();
        if (a != null && a.ready && a.ws.sendText(audioEnd)) {
            later(() -> {
                a.ws.close(1000, "done");
                done.run();
                timer.shutdown();
            }, 2500);
        } else {
            if (a != null) a.ws.cancel();
            done.run();
            timer.shutdown();
        }
    }

    // ---- sessions ----

    private void later(Runnable r, long delayMs) {
        try {
            timer.schedule(r, delayMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException stopped) {
            r.run();
        }
    }

    private void flushLocked() {
        while (!backlog.isEmpty()) {
            if (!active.ws.sendText(backlog.peek())) return;
            backlog.poll();
        }
    }

    private void scheduleRotateLocked() {
        if (rotateTask != null) rotateTask.cancel(false);
        try {
            rotateTask = timer.schedule(this::openStandby, rotateAfterMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
        }
    }

    /** Prepares the next session beside the running one. */
    private void openStandby() {
        Conn c;
        synchronized (lock) {
            if (!running || paused || standby != null || active == null || !active.ready) return;
            c = standby = new Conn();
        }
        c.ws.connect();
    }

    /** Moves the audio to the prepared session; the old one gets a few seconds to send its last words. */
    private void swapLocked() {
        final Conn old = active;
        active = standby;
        standby = null;
        quietChunks = 0;
        if (old != null) {
            old.retired = true;
            old.ws.sendText(audioEnd);
            later(() -> old.ws.close(1000, "rotated"), 4000);
        }
        scheduleRotateLocked();
    }

    private void reopen() {
        Conn c;
        synchronized (lock) {
            if (!running || paused || active != null) return;
            c = active = new Conn();
        }
        c.ws.connect();
    }

    private void connReady(Conn c) {
        boolean live = false;
        synchronized (lock) {
            if (!running || paused || (c != active && c != standby)) {
                c.retired = true;
                c.ws.cancel();
                return;
            }
            c.readyAt = System.currentTimeMillis();
            c.ready = true;
            if (c == active) {
                failures = 0;
                everLive = true;
                flushLocked();
                scheduleRotateLocked();
                live = true;
            } else {
                swapDeadline = c.readyAt + SWAP_WAIT_MS;
                quietChunks = 0;
            }
        }
        if (live) cb.onLiveState(LIVE);
    }

    private void connDown(Conn c, int httpStatus, int closeCode, String rawReason) {
        String reason = readable(rawReason);
        int fatal = 0;
        long retryIn;
        boolean wasLive;
        synchronized (lock) {
            if (c.retired) return;
            if (c == standby) {
                standby = null;
                if (running && !paused) later(this::openStandby, 10_000);
                return;
            }
            if (c != active) return;
            active = null;
            if (!running || paused) return;
            boolean wasReady = c.ready;
            long now = System.currentTimeMillis();
            if (wasReady) quickDrops = now - c.readyAt < 5000 ? quickDrops + 1 : 0;
            failures++;
            int kind = classify(httpStatus, closeCode, reason);
            boolean refused = !wasReady && (httpStatus >= 400 || (closeCode != 0 && closeCode != 1006));
            if (kind == ERR_KEY || kind == ERR_MODEL || refused) fatal = kind;
            else if (!everLive && failures >= 4) fatal = kind;
            else if (quickDrops >= 3) fatal = ERR_OTHER;
            if (fatal != 0) {
                running = false;
                backlog.clear();
                if (rotateTask != null) rotateTask.cancel(false);
                if (standby != null) {
                    standby.retired = true;
                    standby.ws.cancel();
                    standby = null;
                }
            }
            retryIn = failures <= 1 ? 400 : failures == 2 ? 1500 : failures == 3 ? 3000 : failures == 4 ? 6000 : 10_000;
            wasLive = everLive;
        }
        if (fatal != 0) {
            cb.onLiveError(fatal, reason);
            return;
        }
        cb.onLiveState(wasLive ? RECONNECTING : CONNECTING);
        later(this::reopen, retryIn);
    }

    /** One WebSocket session. */
    private final class Conn implements Ws.Listener {
        final Ws ws = new Ws(url, this);
        volatile boolean ready;
        volatile boolean retired;
        volatile long readyAt;

        @Override
        public void onOpen() {
            ws.sendText(setup);
        }

        @Override
        public void onText(String text) {
            JSONObject root;
            try {
                root = new JSONObject(text);
            } catch (JSONException e) {
                return;
            }
            if (root.has("setupComplete")) {
                connReady(this);
                return;
            }
            JSONObject content = root.optJSONObject("serverContent");
            if (content != null) {
                JSONObject fin = content.optJSONObject("inputTranscription");
                if (fin != null && !fin.isNull("text")) {
                    String t = fin.optString("text", "");
                    if (!t.trim().isEmpty()) cb.onFinal(t);
                }
                JSONObject interim = content.optJSONObject("interimInputTranscription");
                if (interim != null && !retired && !interim.isNull("text")) cb.onInterim(interim.optString("text", ""));
            }
            if (root.has("goAway")) later(LiveTranscriber.this::openStandby, 0);
        }

        @Override
        public void onClosed(int code, String reason) {
            connDown(this, 0, code, reason);
        }

        @Override
        public void onFailure(int httpStatus, String message) {
            connDown(this, httpStatus, 0, message);
        }
    }
}
