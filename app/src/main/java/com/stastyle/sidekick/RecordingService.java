package com.stastyle.sidekick;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.util.ArrayList;

/**
 * Records the meeting in the foreground, so it keeps going with the screen off: the microphone feeds the live
 * transcriber, final utterances go into the meeting, ready segments go to analysis, and the audio is kept as m4a.
 * When the meeting ends it waits for the last analysis and the summary, saves, and stops itself.
 */
public class RecordingService extends Service implements LiveTranscriber.Callback {
    static final String ACTION_START = "sidekick.START";
    static final String ACTION_STOP = "sidekick.STOP";
    static final String ACTION_PAUSE = "sidekick.PAUSE";
    static final String ACTION_RESUME = "sidekick.RESUME";

    /**
     * Tests only; null in the app. The address of a stand-in for the Live API: with it the microphone is replaced
     * by a generated tone and no foreground notification is shown, so a whole meeting can run without the
     * microphone permission and without the network.
     */
    static volatile String testUrl;
    /** Tests only: fully analyzed parts of this many seconds, shorter than Settings offers; 0 in the app. */
    static volatile int testFullSeconds;

    private static final String CHANNEL = "recording";
    private static final int NOTIFICATION = 7;
    private static final int SAMPLE_RATE = 16000;
    private static final int CHUNK_BYTES = 3200; // 100 ms of 16-bit mono

    private final Handler main = new Handler(Looper.getMainLooper());
    private Meeting meeting;
    private LiveTranscriber transcriber;
    private Segmenter segmenter;
    private Thread captureThread;
    private PowerManager.WakeLock wakeLock;
    private volatile boolean capturing;
    private volatile boolean paused;
    private volatile boolean audioSaved;
    private boolean finishing, acceptText, foreground;
    private long utteranceStart = -1, lastUtteranceEnd, lastSave, finishDeadline;
    private int finishStep;

    /** Sends a command to the service. Start must come from a visible screen. */
    static void send(Context c, String action) {
        Intent i = new Intent(c, RecordingService.class).setAction(action);
        try {
            if (ACTION_START.equals(action) && testUrl == null) c.startForegroundService(i);
            else c.startService(i);
        } catch (RuntimeException ignored) {
            // the system refused a background start; nothing is running to command
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_START.equals(action)) {
            start();
        } else if (ACTION_STOP.equals(action)) {
            if (meeting == null) quit();
            else finish();
        } else if (ACTION_PAUSE.equals(action)) {
            setPaused(true);
        } else if (ACTION_RESUME.equals(action)) {
            setPaused(false);
        } else if (meeting == null) {
            quit();
        }
        return START_NOT_STICKY;
    }

    // ---- start ----

    private void start() {
        if (meeting != null) return;
        final String test = testUrl;
        boolean mic = test != null || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (test == null) {
            try {
                Notification n = buildNotification(false);
                if (Build.VERSION.SDK_INT >= 30) startForeground(NOTIFICATION, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
                else startForeground(NOTIFICATION, n);
                foreground = true;
            } catch (RuntimeException e) {
                LiveSession.error = getString(R.string.err_mic);
                LiveSession.changed(LiveSession.CH_STATE);
                stopSelf();
                return;
            }
        }
        String key = Prefs.apiKey(this);
        if ((key.isEmpty() && test == null) || !mic || LiveSession.state != LiveSession.IDLE) {
            quit();
            return;
        }
        Meeting m = new Meeting();
        m.startedAt = System.currentTimeMillis();
        m.id = "m" + m.startedAt;
        m.liveModel = Prefs.liveModel(this);
        m.analysisModel = Prefs.analysisModel(this);
        meeting = m;
        finishing = false;
        acceptText = true;
        paused = false;
        audioSaved = false;
        utteranceStart = -1;
        lastUtteranceEnd = 0;
        lastSave = System.currentTimeMillis();
        LiveSession.begin(m);
        int fullSeconds = testFullSeconds;
        segmenter = fullSeconds > 0 ? new Segmenter(fullSeconds, false) : new Segmenter(Prefs.segmentSeconds(this));
        String[] languages = Prefs.languageCodes(Prefs.language(this));
        boolean smart = Prefs.smartMode(this);
        ArrayList<String> vocabulary = Prefs.vocabularyList(Prefs.vocabulary(this));
        transcriber = test != null
                ? new LiveTranscriber(test, LiveTranscriber.buildSetup(m.liveModel, languages, smart, vocabulary), this)
                : new LiveTranscriber(key, m.liveModel, languages, smart, vocabulary, this);
        PowerManager pm = getSystemService(PowerManager.class);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sidekick:recording");
        wakeLock.acquire(8 * 60 * 60 * 1000L);
        transcriber.start();
        capturing = true;
        final String id = m.id;
        final boolean keepAudio = Prefs.saveAudio(this);
        final LiveTranscriber live = transcriber;
        captureThread = new Thread(() -> capture(id, keepAudio, live, test != null), "capture");
        captureThread.start();
        main.postDelayed(tick, 1000);
    }

    private Notification buildNotification(boolean finishingNow) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            nm.createNotificationChannel(channel);
        }
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openIntent = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_mic)
                .setColor(getColor(R.color.primary))
                .setContentTitle(getString(finishingNow ? R.string.notif_finishing : R.string.notif_title))
                .setContentIntent(openIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE);
        if (!finishingNow) {
            b.setContentText(getString(R.string.notif_text));
            b.setUsesChronometer(true).setWhen(System.currentTimeMillis() - LiveSession.recordedMs);
            PendingIntent stopIntent = PendingIntent.getService(this, 1,
                    new Intent(this, RecordingService.class).setAction(ACTION_STOP),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            b.addAction(new Notification.Action.Builder(null, getString(R.string.notif_stop), stopIntent).build());
        }
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    // ---- microphone ----

    private AudioRecord openMic() {
        int min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int size = Math.max(min, CHUNK_BYTES * 10);
        int[] sources = {MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC};
        for (int source : sources) {
            try {
                AudioRecord r = new AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
                if (r.getState() == AudioRecord.STATE_INITIALIZED) return r;
                r.release();
            } catch (RuntimeException ignored) {
            }
        }
        return null;
    }

    /** The level of a chunk in dBFS: about -60 for a quiet room, -20 for speech close by. */
    static double decibels(byte[] pcm, int length) {
        long sum = 0;
        int count = length / 2;
        for (int i = 0; i + 1 < length; i += 2) {
            int v = (short) ((pcm[i] & 0xFF) | (pcm[i + 1] << 8));
            sum += (long) v * v;
        }
        double rms = count == 0 ? 0 : Math.sqrt(sum / (double) count);
        return rms < 1 ? -90 : 20 * Math.log10(rms / 32768.0);
    }

    /** A soft tone that swells and fades, in place of the microphone (tests). Returns the next sample number. */
    static long fillTone(byte[] buf, long sample) {
        for (int i = 0; i + 1 < buf.length; i += 2, sample++) {
            double t = sample / (double) SAMPLE_RATE;
            double envelope = 0.02 + 0.12 * (0.5 + 0.5 * Math.sin(t * 2 * Math.PI * 0.8));
            int v = (int) (Math.sin(t * 2 * Math.PI * 220) * 32767 * envelope);
            buf[i] = (byte) v;
            buf[i + 1] = (byte) (v >> 8);
        }
        return sample;
    }

    private void capture(String id, boolean keepAudio, LiveTranscriber live, boolean generated) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
        AudioRecord rec = generated ? null : openMic();
        if (rec == null && !generated) {
            main.post(() -> fail(getString(R.string.err_mic), false));
            return;
        }
        AacWriter writer = null;
        if (keepAudio) {
            try {
                writer = new AacWriter(Store.audioFile(this, id));
            } catch (Exception e) {
                writer = null;
            }
        }
        byte[] buf = new byte[CHUNK_BYTES];
        long samples = 0, tone = 0;
        boolean broken = false;
        try {
            if (rec != null) {
                rec.startRecording();
                if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException("microphone busy");
            }
            while (capturing) {
                int n = 0;
                if (rec != null) {
                    while (n < buf.length && capturing) {
                        int r = rec.read(buf, n, buf.length - n);
                        if (r < 0) throw new IllegalStateException("AudioRecord " + r);
                        if (r == 0) Thread.sleep(5);
                        n += r;
                    }
                } else {
                    tone = fillTone(buf, tone);
                    n = buf.length;
                    Thread.sleep(100);
                }
                n &= ~1;
                if (n == 0) continue;
                if (paused) {
                    LiveSession.level = 0;
                    continue;
                }
                double db = decibels(buf, n);
                LiveSession.level = (float) Math.max(0, Math.min(1, (db + 60) / 45));
                if (writer != null) writer.write(buf, n);
                samples += n / 2;
                LiveSession.recordedMs = samples * 1000 / SAMPLE_RATE;
                live.sendAudio(buf, n, db < -45);
            }
        } catch (Exception e) {
            broken = capturing;
        } finally {
            if (rec != null) {
                try {
                    rec.stop();
                } catch (RuntimeException ignored) {
                }
                rec.release();
            }
            if (writer != null) audioSaved = writer.close();
            LiveSession.level = 0;
        }
        if (broken) main.post(() -> fail(getString(R.string.err_mic), false));
    }

    // ---- the transcriber's answers (any thread) ----

    @Override
    public void onLiveState(final int state) {
        main.post(() -> {
            if (meeting == null || finishing) return;
            if (paused) LiveSession.setState(LiveSession.PAUSED);
            else if (state == LiveTranscriber.LIVE) LiveSession.setState(LiveSession.RECORDING);
            else if (state == LiveTranscriber.RECONNECTING) LiveSession.setState(LiveSession.RECONNECTING);
        });
    }

    @Override
    public void onLiveError(final int kind, final String message) {
        main.post(() -> {
            if (meeting == null) return;
            String text;
            if (kind == LiveTranscriber.ERR_KEY) text = getString(R.string.err_key);
            else if (kind == LiveTranscriber.ERR_MODEL) text = getString(R.string.err_model, Fmt.clip(message, 200));
            else if (kind == LiveTranscriber.ERR_NETWORK) text = getString(R.string.err_network);
            else text = getString(R.string.err_live, Fmt.clip(message, 200));
            fail(text, kind == LiveTranscriber.ERR_KEY);
        });
    }

    @Override
    public void onInterim(final String text) {
        main.post(() -> {
            if (meeting == null || !acceptText) return;
            if (utteranceStart < 0 && !text.trim().isEmpty()) utteranceStart = Math.max(lastUtteranceEnd, LiveSession.recordedMs - 600);
            LiveSession.interim = text;
            LiveSession.changed(LiveSession.CH_TRANSCRIPT);
        });
    }

    @Override
    public void onFinal(final String text) {
        main.post(() -> addFinal(text));
    }

    // ---- the meeting (main thread) ----

    private void addFinal(String text) {
        if (meeting == null || !acceptText) return;
        String t = text.trim();
        if (t.isEmpty()) return;
        long end = LiveSession.recordedMs;
        long start = utteranceStart >= 0 ? utteranceStart : Math.max(lastUtteranceEnd, end - Math.min(15000, 400 + t.length() * 70L));
        start = Math.max(0, Math.min(start, end));
        utteranceStart = -1;
        lastUtteranceEnd = end;
        meeting.addUtterance(start, end, t);
        meeting.dirty = true;
        segmenter.add(start, end, t);
        LiveSession.interim = "";
        int changes = LiveSession.CH_TRANSCRIPT;
        if (!finishing && cutSegments(false)) changes |= LiveSession.CH_SEGMENTS;
        LiveSession.changed(changes);
    }

    /**
     * Moves the segments that are ready into the meeting and sends them to analysis. Fast segments go one at a
     * time: while a quick check runs (or waits after Gemini refused one), the new words stay in the segmenter
     * and go with the next part.
     */
    private boolean cutSegments(boolean force) {
        boolean any = false;
        Meeting.Seg s;
        while (!(segmenter.isFast() && !force && Analyzer.fastBusy())
                && (s = segmenter.poll(LiveSession.recordedMs, force)) != null) {
            meeting.segments.add(s);
            meeting.dirty = true;
            any = true;
            if (Prefs.insights(this) && s.raw.length() >= 20) Analyzer.analyze(this, meeting, s);
        }
        return any;
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (meeting == null || finishing) return;
            if (cutSegments(false)) LiveSession.changed(LiveSession.CH_SEGMENTS);
            long now = System.currentTimeMillis();
            if (meeting.dirty && now - lastSave > 20000) {
                lastSave = now;
                meeting.durationMs = LiveSession.recordedMs;
                Store.save(RecordingService.this, meeting);
            }
            main.postDelayed(this, 1000);
        }
    };

    private void setPaused(boolean pause) {
        if (meeting == null || finishing || paused == pause) return;
        paused = pause;
        if (pause) {
            transcriber.pause();
            LiveSession.setState(LiveSession.PAUSED);
        } else {
            LiveSession.setState(LiveSession.RECONNECTING);
            transcriber.resume();
        }
    }

    // ---- ending ----

    private void finish() {
        if (meeting == null || finishing) return;
        finishing = true;
        LiveSession.setState(LiveSession.FINISHING);
        if (foreground) {
            try {
                getSystemService(NotificationManager.class).notify(NOTIFICATION, buildNotification(true));
            } catch (RuntimeException ignored) {
            }
        }
        capturing = false;
        final Thread capture = captureThread;
        final LiveTranscriber live = transcriber;
        new Thread(() -> {
            try {
                if (capture != null) capture.join(4000);
            } catch (InterruptedException ignored) {
            }
            live.stop(() -> main.post(this::afterStop));
        }, "finish").start();
    }

    private void afterStop() {
        if (meeting == null) return;
        // words that never got their final form still belong to the meeting
        if (!LiveSession.interim.trim().isEmpty()) addFinal(LiveSession.interim);
        acceptText = false;
        LiveSession.interim = "";
        cutSegments(true);
        meeting.durationMs = LiveSession.recordedMs;
        meeting.hasAudio = audioSaved;
        if (meeting.utterances.isEmpty()) {
            Store.delete(this, meeting.id);
            end(null, LiveSession.error == null ? R.string.no_speech : 0);
            return;
        }
        Store.save(this, meeting);
        LiveSession.changed(LiveSession.CH_ALL);
        finishStep = 0;
        finishDeadline = System.currentTimeMillis() + 120000;
        main.post(finishLoop);
    }

    /** Waits for the last analysis, then for the summary, then saves and ends. */
    private final Runnable finishLoop = new Runnable() {
        @Override
        public void run() {
            if (meeting == null) return;
            boolean late = System.currentTimeMillis() > finishDeadline;
            if (meeting.pendingJobs > 0 && !late) {
                main.postDelayed(this, 300);
                return;
            }
            if (finishStep == 0) {
                finishStep = 1;
                if (!late && Prefs.autoSummary(RecordingService.this) && meeting.rawTranscript().length() >= 80) {
                    Analyzer.summarize(RecordingService.this, meeting);
                    finishDeadline = System.currentTimeMillis() + 90000;
                    main.postDelayed(this, 300);
                    return;
                }
            }
            Store.save(RecordingService.this, meeting);
            end(meeting.id, R.string.meeting_saved);
        }
    };

    /** The recording cannot go on. What was heard so far is kept; an empty meeting is dropped. */
    private void fail(String text, boolean keyProblem) {
        if (meeting == null) return;
        LiveSession.error = text;
        LiveSession.errorIsKey = keyProblem;
        if (finishing) return;
        if (!meeting.utterances.isEmpty() || !LiveSession.interim.trim().isEmpty()) {
            finish();
            return;
        }
        capturing = false;
        final LiveTranscriber live = transcriber;
        final Thread capture = captureThread;
        final String id = meeting.id;
        final Context app = getApplicationContext();
        new Thread(() -> {
            try {
                if (capture != null) capture.join(4000);
            } catch (InterruptedException ignored) {
            }
            live.stop(() -> { });
            Store.audioFile(app, id).delete();
        }, "abort").start();
        Store.delete(this, id);
        end(null, 0);
    }

    private void end(String savedId, int notice) {
        main.removeCallbacks(tick);
        main.removeCallbacks(finishLoop);
        meeting = null;
        finishing = false;
        LiveSession.end(savedId, notice);
        quit();
    }

    private void quit() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
        if (foreground) stopForeground(STOP_FOREGROUND_REMOVE);
        foreground = false;
        stopSelf();
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(tick);
        main.removeCallbacks(finishLoop);
        capturing = false;
        if (meeting != null) {
            // stopped from outside while recording: keep what there is
            if (transcriber != null) transcriber.stop(() -> { });
            meeting.durationMs = LiveSession.recordedMs;
            if (!meeting.utterances.isEmpty()) Store.save(this, meeting);
            meeting = null;
            LiveSession.end(null, 0);
        }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }
}
