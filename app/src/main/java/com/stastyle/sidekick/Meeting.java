package com.stastyle.sidekick;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;

/** One meeting: what was heard, the processed segments and the summary. Changed on the main thread only. */
public final class Meeting {
    public static final int NEW = 0, RUNNING = 1, DONE = 2, FAILED = 3;

    /** One finalized utterance; start and end are milliseconds from the start of the recording. */
    public static final class Utt {
        public long start, end;
        public String text = "";
    }

    public static final class Action {
        public String text = "", owner = "";
    }

    public static final class Claim {
        public String claim = "", note = "";
    }

    public static final class Check {
        public String claim = "", verdict = "unverified", correction = "", explanation = "";
    }

    public static final class Source {
        public String title = "", uri = "";
    }

    /** A part of the meeting that is processed as one piece. */
    public static final class Seg {
        public int index;
        public long startMs, endMs;
        public String raw = "", corrected = "", title = "", summary = "", error = "";
        /** Why the fact check failed; empty when it did not. */
        public String checkError = "";
        /** Why the fact check ran without Google Search (a FactChecker note); empty when it ran as asked. */
        public String checkNote = "";
        public final ArrayList<String> insights = new ArrayList<>();
        public final ArrayList<String> decisions = new ArrayList<>();
        public final ArrayList<String> questions = new ArrayList<>();
        public final ArrayList<Action> actions = new ArrayList<>();
        public final ArrayList<Claim> claims = new ArrayList<>();
        public final ArrayList<Check> checks = new ArrayList<>();
        public final ArrayList<Source> sources = new ArrayList<>();
        public int state = NEW, checkState = NEW;
        /** A short segment that only gets a quick fact check (see Segmenter.isFast). */
        public boolean fast;
        /** Goes up on every change, so a screen knows when to draw the card again. Not saved. */
        public int rev;

        public String bestText() {
            return corrected.isEmpty() ? raw : corrected;
        }

        public int insightCount() {
            return insights.size() + actions.size() + decisions.size() + questions.size();
        }
    }

    public static final class Summary {
        public String title = "", text = "";
        public final ArrayList<String> keyPoints = new ArrayList<>();
        public final ArrayList<String> decisions = new ArrayList<>();
        public final ArrayList<String> questions = new ArrayList<>();
        public final ArrayList<Action> actions = new ArrayList<>();
    }

    public String id = "", title = "", liveModel = "", analysisModel = "", summaryError = "";
    public long startedAt, durationMs;
    public boolean hasAudio;
    public final ArrayList<Utt> utterances = new ArrayList<>();
    public final ArrayList<Seg> segments = new ArrayList<>();
    public Summary summary;
    public int summaryState = NEW;
    /** Analysis, fact check or summary jobs still running for this meeting. Not saved. */
    public int pendingJobs;
    /** Changed since it was last written to disk. Not saved. */
    public boolean dirty;

    public Utt addUtterance(long start, long end, String text) {
        Utt u = new Utt();
        u.start = start;
        u.end = Math.max(start, end);
        u.text = text;
        utterances.add(u);
        return u;
    }

    public int insightTotal() {
        int n = 0;
        for (Seg s : segments) n += s.insightCount();
        return n;
    }

    public int checkTotal() {
        int n = 0;
        for (Seg s : segments) n += s.checks.size();
        return n;
    }

    /** Everything that was heard, as plain text. */
    public String rawTranscript() {
        StringBuilder b = new StringBuilder();
        for (Utt u : utterances) {
            if (b.length() > 0) b.append(' ');
            b.append(u.text);
        }
        return b.toString();
    }

    // ---- JSON ----

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("v", 1).put("id", id).put("title", title).put("startedAt", startedAt).put("durationMs", durationMs)
                .put("hasAudio", hasAudio).put("liveModel", liveModel).put("analysisModel", analysisModel);
        JSONArray us = new JSONArray();
        for (Utt u : utterances) us.put(new JSONObject().put("s", u.start).put("e", u.end).put("x", u.text));
        o.put("utterances", us);
        JSONArray ss = new JSONArray();
        for (Seg s : segments) {
            JSONObject j = new JSONObject();
            j.put("i", s.index).put("s", s.startMs).put("e", s.endMs).put("raw", s.raw).put("corrected", s.corrected)
                    .put("title", s.title).put("summary", s.summary).put("error", s.error)
                    .put("state", s.state).put("checkState", s.checkState).put("fast", s.fast)
                    .put("checkError", s.checkError).put("checkNote", s.checkNote)
                    .put("insights", new JSONArray(s.insights)).put("decisions", new JSONArray(s.decisions))
                    .put("questions", new JSONArray(s.questions)).put("actions", actionsJson(s.actions));
            JSONArray cl = new JSONArray();
            for (Claim c : s.claims) cl.put(new JSONObject().put("claim", c.claim).put("note", c.note));
            j.put("claims", cl);
            JSONArray ch = new JSONArray();
            for (Check c : s.checks) {
                ch.put(new JSONObject().put("claim", c.claim).put("verdict", c.verdict)
                        .put("correction", c.correction).put("explanation", c.explanation));
            }
            j.put("checks", ch);
            JSONArray so = new JSONArray();
            for (Source x : s.sources) so.put(new JSONObject().put("title", x.title).put("uri", x.uri));
            j.put("sources", so);
            ss.put(j);
        }
        o.put("segments", ss);
        o.put("summaryState", summaryState).put("summaryError", summaryError);
        if (summary != null) {
            o.put("summary", new JSONObject().put("title", summary.title).put("text", summary.text)
                    .put("keyPoints", new JSONArray(summary.keyPoints)).put("decisions", new JSONArray(summary.decisions))
                    .put("questions", new JSONArray(summary.questions)).put("actions", actionsJson(summary.actions)));
        }
        return o;
    }

    public static Meeting fromJson(JSONObject o) {
        Meeting m = new Meeting();
        m.id = o.optString("id", "");
        m.title = o.optString("title", "");
        m.startedAt = o.optLong("startedAt");
        m.durationMs = o.optLong("durationMs");
        m.hasAudio = o.optBoolean("hasAudio");
        m.liveModel = o.optString("liveModel", "");
        m.analysisModel = o.optString("analysisModel", "");
        JSONArray us = o.optJSONArray("utterances");
        for (int i = 0; us != null && i < us.length(); i++) {
            JSONObject j = us.optJSONObject(i);
            if (j != null) m.addUtterance(j.optLong("s"), j.optLong("e"), j.optString("x", ""));
        }
        JSONArray ss = o.optJSONArray("segments");
        for (int i = 0; ss != null && i < ss.length(); i++) {
            JSONObject j = ss.optJSONObject(i);
            if (j == null) continue;
            Seg s = new Seg();
            s.index = j.optInt("i", i);
            s.startMs = j.optLong("s");
            s.endMs = j.optLong("e");
            s.raw = j.optString("raw", "");
            s.corrected = j.optString("corrected", "");
            s.title = j.optString("title", "");
            s.summary = j.optString("summary", "");
            s.error = j.optString("error", "");
            s.state = j.optInt("state", NEW);
            s.checkState = j.optInt("checkState", NEW);
            s.fast = j.optBoolean("fast", false);
            s.checkError = j.optString("checkError", "");
            s.checkNote = j.optString("checkNote", "");
            // A job that was cut off (the app was closed) can be run again from the card.
            if (s.state == RUNNING) s.state = FAILED;
            if (s.checkState == RUNNING) s.checkState = FAILED;
            strings(j.optJSONArray("insights"), s.insights);
            strings(j.optJSONArray("decisions"), s.decisions);
            strings(j.optJSONArray("questions"), s.questions);
            actions(j.optJSONArray("actions"), s.actions);
            JSONArray cl = j.optJSONArray("claims");
            for (int k = 0; cl != null && k < cl.length(); k++) {
                JSONObject c = cl.optJSONObject(k);
                if (c == null) continue;
                Claim x = new Claim();
                x.claim = c.optString("claim", "");
                x.note = c.optString("note", "");
                s.claims.add(x);
            }
            JSONArray ch = j.optJSONArray("checks");
            for (int k = 0; ch != null && k < ch.length(); k++) {
                JSONObject c = ch.optJSONObject(k);
                if (c == null) continue;
                Check x = new Check();
                x.claim = c.optString("claim", "");
                x.verdict = c.optString("verdict", "unverified");
                x.correction = c.optString("correction", "");
                x.explanation = c.optString("explanation", "");
                s.checks.add(x);
            }
            JSONArray so = j.optJSONArray("sources");
            for (int k = 0; so != null && k < so.length(); k++) {
                JSONObject c = so.optJSONObject(k);
                if (c == null) continue;
                Source x = new Source();
                x.title = c.optString("title", "");
                x.uri = c.optString("uri", "");
                s.sources.add(x);
            }
            m.segments.add(s);
        }
        m.summaryState = o.optInt("summaryState", NEW);
        if (m.summaryState == RUNNING) m.summaryState = FAILED;
        m.summaryError = o.optString("summaryError", "");
        JSONObject su = o.optJSONObject("summary");
        if (su != null) {
            Summary y = new Summary();
            y.title = su.optString("title", "");
            y.text = su.optString("text", "");
            strings(su.optJSONArray("keyPoints"), y.keyPoints);
            strings(su.optJSONArray("decisions"), y.decisions);
            strings(su.optJSONArray("questions"), y.questions);
            actions(su.optJSONArray("actions"), y.actions);
            m.summary = y;
        }
        return m;
    }

    private static JSONArray actionsJson(ArrayList<Action> list) throws JSONException {
        JSONArray a = new JSONArray();
        for (Action x : list) a.put(new JSONObject().put("text", x.text).put("owner", x.owner));
        return a;
    }

    private static void strings(JSONArray a, ArrayList<String> out) {
        for (int i = 0; a != null && i < a.length(); i++) {
            String s = a.optString(i, "");
            if (!s.isEmpty()) out.add(s);
        }
    }

    private static void actions(JSONArray a, ArrayList<Action> out) {
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject j = a.optJSONObject(i);
            if (j == null) continue;
            Action x = new Action();
            x.text = j.optString("text", "");
            x.owner = j.optString("owner", "");
            if (!x.text.isEmpty()) out.add(x);
        }
    }
}
