package com.touchless.studio.smartlive876a19;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;

/** The app's own logic: frames, messages, reading Gemini's answers, saving and sharing. */
public class LogicTest {

    @Test
    public void webSocketFramesFollowTheProtocol() throws Exception {
        byte[] mask = {1, 2, 3, 4};
        byte[] small = Ws.frame(0x1, "hi".getBytes(StandardCharsets.UTF_8), mask);
        assertEquals(8, small.length);
        assertEquals((byte) 0x81, small[0]);
        assertEquals((byte) 0x82, small[1]);
        assertEquals((byte) ('h' ^ 1), small[6]);
        assertEquals((byte) ('i' ^ 2), small[7]);

        byte[] medium = Ws.frame(0x1, new byte[300], mask);
        assertEquals(2 + 2 + 4 + 300, medium.length);
        assertEquals((byte) (0x80 | 126), medium[1]);
        assertEquals(300, ((medium[2] & 0xFF) << 8) | (medium[3] & 0xFF));

        byte[] large = Ws.frame(0x2, new byte[70000], mask);
        assertEquals(2 + 8 + 4 + 70000, large.length);
        assertEquals((byte) (0x80 | 127), large[1]);
        assertEquals(70000, ((large[7] & 0xFF) << 16) | ((large[8] & 0xFF) << 8) | (large[9] & 0xFF));

        // the example of RFC 6455
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", Ws.acceptFor("dGhlIHNhbXBsZSBub25jZQ=="));
        byte[] close = Ws.closePayload(1000, "bye");
        assertEquals(5, close.length);
        assertEquals(1000, ((close[0] & 0xFF) << 8) | (close[1] & 0xFF));
    }

    @Test
    public void liveMessagesHaveTheShapeTheApiExpects() throws Exception {
        JSONObject setup = new JSONObject(LiveTranscriber.buildSetup("gemini-3.5-transcribe-live", new String[0], true, null)).getJSONObject("setup");
        assertEquals("models/gemini-3.5-transcribe-live", setup.getString("model"));
        assertEquals(0, setup.getJSONObject("inputAudioTranscription").getJSONArray("languageCodes").length());
        assertEquals("SMART", setup.getJSONObject("inputAudioTranscription").getString("mode"));
        assertFalse(setup.getJSONObject("inputAudioTranscription").has("customVocabulary"));

        byte[] pcm = new byte[3200];
        for (int i = 0; i < pcm.length; i++) pcm[i] = (byte) (i * 7);
        JSONObject audio = new JSONObject(LiveTranscriber.audioMessage(pcm, 3000)).getJSONObject("realtimeInput").getJSONObject("audio");
        assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"));
        assertTrue(Arrays.equals(Arrays.copyOf(pcm, 3000), Base64.getDecoder().decode(audio.getString("data"))));
    }

    @Test
    public void connectionProblemsAreToldApart() throws Exception {
        assertEquals(LiveTranscriber.ERR_KEY, LiveTranscriber.classify(403, 0, ""));
        assertEquals(LiveTranscriber.ERR_KEY, LiveTranscriber.classify(0, 1007, "API key not valid. Please pass a valid API key."));
        assertEquals(LiveTranscriber.ERR_KEY, LiveTranscriber.classify(400, 0, "API key expired. Please renew the API key."));
        assertEquals(LiveTranscriber.ERR_MODEL, LiveTranscriber.classify(0, 1008, "models/x is not found for API version v1beta"));
        assertEquals(LiveTranscriber.ERR_MODEL, LiveTranscriber.classify(404, 0, ""));
        assertEquals(LiveTranscriber.ERR_NETWORK, LiveTranscriber.classify(0, 0, "UnknownHostException"));
        assertEquals(LiveTranscriber.ERR_NETWORK, LiveTranscriber.classify(0, 1006, "EOFException"));
        assertEquals(LiveTranscriber.ERR_OTHER, LiveTranscriber.classify(0, 1011, "Internal error"));
        assertEquals("Quota exceeded", LiveTranscriber.readable(new JSONObject().put("error", new JSONObject().put("message", "Quota exceeded")).toString()));
        assertEquals("plain words", LiveTranscriber.readable(" plain words "));
    }

    @Test
    public void geminiAnalysisIsReadIntoTheSegment() throws Exception {
        JSONObject part1 = new JSONObject().put("text", "thinking about it").put("thought", true);
        String json = new JSONObject()
                .put("corrected", "We fly the Matrice 4E with RTK.").put("title", "Drone survey").put("summary", "The team plans a survey.")
                .put("insights", new JSONArray().put("RTK gives centimeter accuracy").put(""))
                .put("actions", new JSONArray().put(new JSONObject().put("text", "Book the flight").put("owner", "Dana")).put("Charge batteries"))
                .put("decisions", new JSONArray().put("Fly on Sunday"))
                .put("questions", new JSONArray())
                .put("claims", new JSONArray().put(new JSONObject().put("claim", "The Matrice 4E flies 49 minutes.").put("note", "")).put(JSONObject.NULL))
                .toString();
        JSONObject part2 = new JSONObject().put("text", "```json\n" + json + "\n```");
        JSONObject response = new JSONObject().put("candidates", new JSONArray().put(new JSONObject()
                .put("content", new JSONObject().put("parts", new JSONArray().put(part1).put(part2)))));
        String text = Gemini.text(response);
        assertFalse("the thinking is left out", text.contains("thinking"));

        Meeting.Seg seg = new Meeting.Seg();
        Gemini.applyAnalysis(Gemini.looseObject(text), seg);
        assertEquals("We fly the Matrice 4E with RTK.", seg.corrected);
        assertEquals("Drone survey", seg.title);
        assertEquals(1, seg.insights.size());
        assertEquals(2, seg.actions.size());
        assertEquals("Dana", seg.actions.get(0).owner);
        assertEquals("Charge batteries", seg.actions.get(1).text);
        assertEquals(1, seg.decisions.size());
        assertEquals(1, seg.claims.size());
        assertEquals(4, seg.insightCount());

        String blocked = null;
        try {
            Gemini.text(new JSONObject().put("promptFeedback", new JSONObject().put("blockReason", "SAFETY")));
        } catch (Gemini.ApiException expected) {
            blocked = expected.getMessage();
        }
        assertTrue("an answer without text is an error that says why", blocked != null && blocked.contains("SAFETY"));
        assertEquals("API key not valid.", Gemini.errorMessage(new JSONObject().put("error", new JSONObject().put("message", "API key not valid.")).toString(), 400));
        assertEquals("HTTP 502", Gemini.errorMessage("<html>bad gateway</html>", 502));
    }

    @Test
    public void factChecksAndSourcesAreRead() throws Exception {
        JSONArray array = new JSONArray()
                .put(new JSONObject().put("claim", "A").put("verdict", "Incorrect").put("correction", "It is B.").put("explanation", "Because."))
                .put(new JSONObject().put("verdict", "TRUE"))
                .put(new JSONObject().put("claim", "C").put("verdict", "partly correct"))
                .put(new JSONObject().put("claim", "D").put("verdict", "cannot tell"));
        ArrayList<Meeting.Check> checks = new ArrayList<>();
        Gemini.parseChecks("Here you go:\n```json\n" + array + "\n```", Arrays.asList("A", "B said", "C", "D"), checks);
        assertEquals(4, checks.size());
        assertEquals("incorrect", checks.get(0).verdict);
        assertEquals("It is B.", checks.get(0).correction);
        assertEquals("the claim comes from the question when the answer leaves it out", "B said", checks.get(1).claim);
        assertEquals("correct", checks.get(1).verdict);
        assertEquals("partly", checks.get(2).verdict);
        assertEquals("unverified", checks.get(3).verdict);

        JSONArray chunks = new JSONArray()
                .put(new JSONObject().put("web", new JSONObject().put("uri", "https://example.com/a").put("title", "example.com")))
                .put(new JSONObject().put("web", new JSONObject().put("uri", "https://example.com/b").put("title", "example.com")))
                .put(new JSONObject().put("web", new JSONObject().put("uri", "http://plain.example/x").put("title", "plain")))
                .put(new JSONObject().put("web", new JSONObject().put("uri", "https://other.example/y")));
        JSONObject response = new JSONObject().put("candidates", new JSONArray().put(new JSONObject()
                .put("groundingMetadata", new JSONObject().put("groundingChunks", chunks))));
        ArrayList<Meeting.Source> sources = new ArrayList<>();
        Gemini.parseSources(response, sources);
        assertEquals("no repeats, https only", 2, sources.size());
        assertEquals("example.com", sources.get(0).title);
        assertEquals("https://other.example/y", sources.get(1).title);

        JSONObject body = Gemini.body("sys", "user", null, true);
        assertTrue(body.getJSONArray("tools").getJSONObject(0).has("google_search"));
        assertEquals("user", body.getJSONArray("contents").getJSONObject(0).getString("role"));
        assertEquals("OBJECT", Gemini.analysisSchema().getString("type"));
        assertEquals("ARRAY", Gemini.summarySchema().getJSONObject("properties").getJSONObject("keyPoints").getString("type"));
    }

    /** A small meeting with one processed part, one part that was cut off, and words after them. */
    static Meeting sample() {
        Meeting m = new Meeting();
        m.id = "test-sample";
        m.title = "Site survey planning";
        m.startedAt = 1796000000000L;
        m.durationMs = 125000;
        m.addUtterance(1000, 9000, "We fly the matrix four E with RTK.");
        m.addUtterance(10000, 20000, "It flies forty nine minutes.");
        m.addUtterance(70000, 80000, "See you on Sunday.");
        Meeting.Seg s = new Meeting.Seg();
        s.index = 0;
        s.startMs = 1000;
        s.endMs = 20000;
        s.raw = "We fly the matrix four E with RTK. It flies forty nine minutes.";
        s.corrected = "We fly the Matrice 4E with RTK. It flies 49 minutes.";
        s.title = "Drone survey";
        s.summary = "The team plans a drone survey.";
        s.insights.add("RTK gives centimeter accuracy");
        Meeting.Action a = new Meeting.Action();
        a.text = "Book the flight";
        a.owner = "Dana";
        s.actions.add(a);
        Meeting.Check k = new Meeting.Check();
        k.claim = "It flies 49 minutes.";
        k.verdict = "correct";
        k.explanation = "The maker lists 49 minutes.";
        s.checks.add(k);
        Meeting.Source source = new Meeting.Source();
        source.title = "example.com";
        source.uri = "https://example.com/specs";
        s.sources.add(source);
        s.state = Meeting.DONE;
        s.checkState = Meeting.DONE;
        m.segments.add(s);
        Meeting.Seg running = new Meeting.Seg();
        running.index = 1;
        running.startMs = 30000;
        running.endMs = 40000;
        running.raw = "Cut off in the middle.";
        running.state = Meeting.RUNNING;
        m.segments.add(running);
        m.summary = new Meeting.Summary();
        m.summary.title = m.title;
        m.summary.text = "A short planning meeting.";
        m.summary.keyPoints.add("Survey on Sunday");
        m.summaryState = Meeting.DONE;
        return m;
    }

    @Test
    public void aMeetingSurvivesSavingAndLoading() throws Exception {
        Meeting m = sample();
        Meeting back = Meeting.fromJson(new JSONObject(m.toJson().toString()));
        assertEquals(m.id, back.id);
        assertEquals(m.title, back.title);
        assertEquals(3, back.utterances.size());
        assertEquals(10000, back.utterances.get(1).start);
        assertEquals(2, back.segments.size());
        Meeting.Seg s = back.segments.get(0);
        assertEquals("We fly the Matrice 4E with RTK. It flies 49 minutes.", s.corrected);
        assertEquals("Dana", s.actions.get(0).owner);
        assertEquals("correct", s.checks.get(0).verdict);
        assertEquals("https://example.com/specs", s.sources.get(0).uri);
        assertEquals(Meeting.DONE, s.state);
        assertEquals("a job that was cut off can be run again", Meeting.FAILED, back.segments.get(1).state);
        assertEquals("Survey on Sunday", back.summary.keyPoints.get(0));
        assertEquals(2, back.insightTotal());
        assertEquals(1, back.checkTotal());
    }

    @Test
    public void sharingAndContextTextAreComplete() {
        Meeting m = sample();
        String corrected = Export.transcript(m, false), raw = Export.transcript(m, true);
        assertTrue(corrected.contains("Matrice 4E"));
        assertTrue(raw.contains("matrix four E"));
        assertTrue("words after the last processed part are kept", corrected.contains("See you on Sunday."));
        assertTrue(corrected.startsWith("[00:01] "));

        String forSummary = Analyzer.transcriptFor(m);
        assertTrue(forSummary.contains("Drone survey: We fly the Matrice 4E"));
        assertTrue(forSummary.contains("See you on Sunday."));
        assertEquals("- [Drone survey] The team plans a drone survey.", Analyzer.contextFor(m, 1));
        assertEquals("", Analyzer.contextFor(m, 0));
    }

    @Test
    public void smallHelpers() {
        assertEquals("00:00", Fmt.clock(0));
        assertEquals("01:23", Fmt.clock(83999));
        assertEquals("1:02:03", Fmt.clock(3723000));
        assertEquals("gemini-3.5-flash-lite", Prefs.cleanModel(" models/gemini-3.5-flash-lite ", "x"));
        assertEquals("fallback", Prefs.cleanModel("  ", "fallback"));
        assertEquals(Arrays.asList("Touchless", "RTK", "Dana Levi"), Prefs.vocabularyList("Touchless, RTK;\nDana Levi,, RTK"));
        assertEquals(0, Prefs.languageCodes("auto").length);
        assertEquals("he-IL", Prefs.languageCodes("he")[0]);
        assertEquals(2, Prefs.languageCodes("both").length);
        assertEquals("partly", Gemini.verdict("Mostly correct"));
        assertEquals("incorrect", Gemini.verdict("FALSE"));

        assertTrue("silence", RecordingService.decibels(new byte[3200], 3200) < -80);
        byte[] loud = new byte[3200];
        for (int i = 0; i < loud.length; i += 2) {
            short v = (short) ((i / 2) % 2 == 0 ? 30000 : -30000);
            loud[i] = (byte) v;
            loud[i + 1] = (byte) (v >> 8);
        }
        double db = RecordingService.decibels(loud, loud.length);
        assertTrue("a loud tone is near full scale: " + db, db > -2 && db <= 0);
    }
}
