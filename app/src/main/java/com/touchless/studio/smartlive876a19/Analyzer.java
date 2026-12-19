package com.touchless.studio.smartlive876a19;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * Runs the Gemini jobs of a meeting in the background, in order: segment analysis, fact checks and the summary.
 * Call it from the main thread; results are put into the meeting on the main thread and listeners are told.
 */
final class Analyzer {
    private static final String TAG = "SmartLive";

    interface Listener {
        void onMeetingChanged(Meeting m);
    }

    /** Stands in for the Gemini calls, so a whole meeting can be tested without the network. */
    interface Backend {
        JSONObject analyze(String context, String segment) throws Exception;

        Gemini.FactResult factCheck(List<String> claims) throws Exception;

        Meeting.Summary summarize(String transcript) throws Exception;
    }

    /** Tests only; null in the app. */
    static volatile Backend testBackend;

    private static final ExecutorService ANALYZE = Executors.newSingleThreadExecutor();
    private static final ExecutorService CHECK = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ArrayList<Listener> LISTENERS = new ArrayList<>();

    private Analyzer() {}

    static void add(Listener l) {
        if (!LISTENERS.contains(l)) LISTENERS.add(l);
    }

    static void remove(Listener l) {
        LISTENERS.remove(l);
    }

    private static String reason(Exception e) {
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    /**
     * Analyzes one segment, then checks its claims when fact checking is on. When the analysis is already
     * done and only its fact check failed, just the fact check runs again.
     */
    static void analyze(Context context, final Meeting m, final Meeting.Seg seg) {
        final Context app = context.getApplicationContext();
        final String key = Prefs.apiKey(app), model = Prefs.analysisModel(app), language = Prefs.outputLanguageName(app);
        final boolean facts = Prefs.factCheck(app), search = Prefs.search(app);
        if (seg.state == Meeting.RUNNING || seg.checkState == Meeting.RUNNING) return;
        if (seg.state == Meeting.DONE && seg.checkState == Meeting.FAILED && !seg.claims.isEmpty()) {
            check(app, m, seg, key, model, language, search);
            changed(app, m);
            return;
        }
        final String raw = seg.raw;
        final long start = seg.startMs, end = seg.endMs;
        final int index = seg.index;
        seg.state = Meeting.RUNNING;
        seg.error = "";
        seg.rev++;
        m.pendingJobs++;
        changed(app, m);
        ANALYZE.execute(() -> {
            String before = onMain(() -> contextFor(m, index));
            JSONObject result = null;
            String error = null;
            try {
                Backend fake = testBackend;
                result = fake != null ? fake.analyze(before, raw) : Gemini.analyze(key, model, language, before, raw, start, end);
            } catch (Exception e) {
                error = reason(e);
                Log.w(TAG, "analysis of part " + index + " failed: " + error);
            }
            final JSONObject r = result;
            final String err = error;
            MAIN.post(() -> {
                if (r != null) {
                    Gemini.applyAnalysis(r, seg);
                    seg.state = Meeting.DONE;
                } else {
                    seg.state = Meeting.FAILED;
                    seg.error = err == null ? "" : err;
                }
                seg.rev++;
                m.pendingJobs--;
                if (r != null && facts && !seg.claims.isEmpty()) check(app, m, seg, key, model, language, search);
                changed(app, m);
            });
        });
    }

    /** Checks the claims of a segment. A check that fails keeps its reason, and the card offers to run it again. */
    private static void check(final Context app, final Meeting m, final Meeting.Seg seg, final String key, final String model,
                              final String language, final boolean search) {
        final ArrayList<String> claims = new ArrayList<>();
        for (Meeting.Claim c : seg.claims) claims.add(c.claim);
        final String topic = seg.title;
        final int index = seg.index;
        seg.checkState = Meeting.RUNNING;
        seg.checkError = "";
        seg.rev++;
        m.pendingJobs++;
        CHECK.execute(() -> {
            FactChecker.Outcome outcome = null;
            String error = null;
            try {
                Backend fake = testBackend;
                if (fake != null) {
                    outcome = new FactChecker.Outcome();
                    outcome.result = fake.factCheck(claims);
                } else {
                    outcome = FactChecker.check(key, model, language, claims, topic, search);
                }
            } catch (Exception e) {
                outcome = null;
                error = reason(e);
                Log.w(TAG, "fact check of part " + index + " failed: " + error);
            }
            final FactChecker.Outcome o = outcome;
            final String err = error;
            MAIN.post(() -> {
                seg.checks.clear();
                seg.sources.clear();
                if (o != null && o.result != null) {
                    seg.checks.addAll(o.result.checks);
                    seg.sources.addAll(o.result.sources);
                    seg.checkState = Meeting.DONE;
                    seg.checkError = "";
                    seg.checkNote = o.note;
                } else {
                    seg.checkState = Meeting.FAILED;
                    seg.checkError = err == null ? "" : err;
                    seg.checkNote = "";
                }
                seg.rev++;
                m.pendingJobs--;
                changed(app, m);
            });
        });
    }

    /** Writes the summary of the whole meeting (and gives an untitled meeting its title). */
    static void summarize(Context context, final Meeting m) {
        final Context app = context.getApplicationContext();
        final String key = Prefs.apiKey(app), model = Prefs.analysisModel(app), language = Prefs.outputLanguageName(app);
        final String transcript = transcriptFor(m);
        m.summaryState = Meeting.RUNNING;
        m.summaryError = "";
        m.pendingJobs++;
        changed(app, m);
        ANALYZE.execute(() -> {
            Meeting.Summary result = null;
            String error = null;
            try {
                Backend fake = testBackend;
                result = fake != null ? fake.summarize(transcript) : Gemini.summarize(key, model, language, transcript);
            } catch (Exception e) {
                error = reason(e);
                Log.w(TAG, "summary failed: " + error);
            }
            final Meeting.Summary r = result;
            final String err = error;
            MAIN.post(() -> {
                if (r != null) {
                    m.summary = r;
                    m.summaryState = Meeting.DONE;
                    if (m.title.isEmpty() && !r.title.isEmpty()) m.title = r.title;
                } else {
                    m.summaryState = Meeting.FAILED;
                    m.summaryError = err == null ? "" : err;
                }
                m.pendingJobs--;
                changed(app, m);
            });
        });
    }

    /** The last three parts before this one, in a line each, so the model keeps the thread. */
    static String contextFor(Meeting m, int index) {
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, index - 3); i < index && i < m.segments.size(); i++) {
            Meeting.Seg s = m.segments.get(i);
            b.append("- ");
            if (!s.title.isEmpty()) b.append('[').append(s.title).append("] ");
            b.append(s.summary.isEmpty() ? Fmt.clip(s.raw, 300) : s.summary).append('\n');
        }
        return b.toString().trim();
    }

    /** The meeting as text for the summary: the processed parts, then anything heard after them. */
    static String transcriptFor(Meeting m) {
        StringBuilder b = new StringBuilder();
        long covered = -1;
        for (Meeting.Seg s : m.segments) {
            b.append('[').append(Fmt.clock(s.startMs)).append("] ");
            if (!s.title.isEmpty()) b.append(s.title).append(": ");
            b.append(s.bestText()).append("\n\n");
            covered = Math.max(covered, s.endMs);
        }
        for (Meeting.Utt u : m.utterances) if (u.end > covered) b.append(u.text).append(' ');
        return b.toString().trim();
    }

    private static void changed(Context app, Meeting m) {
        m.dirty = true;
        if (LiveSession.meeting == m) LiveSession.changed(LiveSession.CH_SEGMENTS);
        else Store.save(app, m);
        for (Listener l : new ArrayList<>(LISTENERS)) l.onMeetingChanged(m);
    }

    private static <T> T onMain(Callable<T> c) {
        FutureTask<T> f = new FutureTask<>(c);
        MAIN.post(f);
        try {
            return f.get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            return null;
        }
    }
}
