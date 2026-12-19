package com.stastyle.sidekick;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * The Gemini API over plain HTTPS (generateContent): segment analysis, fact checks grounded with Google Search,
 * the meeting summary and a connection test. The key goes in the x-goog-api-key header, to Google only.
 */
final class Gemini {

    static final class ApiException extends Exception {
        /** The HTTP status; 0 = network problem, -1 = an answer that could not be used. */
        final int code;

        ApiException(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    static final class FactResult {
        final ArrayList<Meeting.Check> checks = new ArrayList<>();
        final ArrayList<Meeting.Source> sources = new ArrayList<>();
    }

    private static final String BASE = "https://generativelanguage.googleapis.com/v1beta/models/";

    private static final String ANALYZE_PROMPT = "You are a real-time meeting analyst. You receive consecutive segments of a live meeting transcript made by automatic speech recognition. The text may contain recognition errors, missing punctuation, wrong names or terms, and mixed languages (for example Hebrew with English terms).\n\n"
            + "For the CURRENT SEGMENT return a JSON object with these keys:\n"
            + "- corrected: the segment rewritten faithfully with obvious recognition errors fixed (misheard words, names, technical terms, punctuation, sentence breaks). Keep the spoken language and every statement. Do not summarize and do not add information.\n"
            + "- title: a topic label of 2 to 6 words.\n"
            + "- summary: one or two sentences on what was said.\n"
            + "- insights: up to 4 short, useful observations or key points. Do not repeat the summary.\n"
            + "- actions: action items that were stated or clearly implied, each with text and owner (owner is an empty string when unknown).\n"
            + "- decisions: decisions that were made.\n"
            + "- questions: open questions that were raised and not answered.\n"
            + "- claims: up to 3 factual statements from the segment that can be checked against public knowledge (numbers, dates, prices, technical facts, facts about companies, people, products, laws, science or history), each with claim (the statement as it was said, as one standalone sentence) and note (why it may be inaccurate, or an empty string). Skip opinions, plans and internal or private information that cannot be verified publicly.\n\n"
            + "Use empty arrays when there is nothing relevant and never invent content. Write title, summary, insights, actions, decisions, questions and note in {LANG}. Keep corrected and claim in the language that was spoken.";

    private static final String CHECK_FORMAT = "Return ONLY a JSON array, with no markdown and no other text: one object per claim, in the same order, with the keys claim (the claim), verdict (one of: correct, incorrect, partly, unverified), correction (the accurate fact in one sentence, or an empty string when the verdict is correct) and explanation (one or two sentences with the evidence).\n\n";

    private static final String CHECK_PROMPT_SEARCH = "You are a careful fact checker for a live meeting. Verify each claim below with Google Search. Judge only what the claim says.\n\n"
            + CHECK_FORMAT
            + "Use unverified when reliable sources do not settle it. Write correction and explanation in {LANG}.";

    private static final String CHECK_PROMPT_PLAIN = "You are a careful fact checker for a live meeting. Verify each claim below from your own knowledge. Judge only what the claim says.\n\n"
            + CHECK_FORMAT
            + "Use unverified whenever you are not sure or the fact may have changed recently. Write correction and explanation in {LANG}.";

    private static final String FAST_PROMPT = "You are a live fact checker for a meeting. You receive the end of what was said before (EARLIER, for context only) and the NEW PART. Both come from automatic speech recognition and may contain recognition errors and mixed languages.\n\n"
            + "Find in the NEW PART only factual statements that can be checked against public knowledge (numbers, dates, prices, technical facts, facts about companies, people, products, laws, science or history), at most 3, and verify each one {HOW}. "
            + "Use EARLIER only to understand a sentence that began before the new part; never check a statement that is wholly in EARLIER. Skip a sentence that is cut off at the end of the new part (it comes again with the next part). Skip opinions, plans, questions and private or internal information.\n\n"
            + "Return ONLY a JSON array, with no markdown and no other text: one object per statement, with the keys claim (the statement as one standalone sentence, in the language that was spoken), verdict (one of: correct, incorrect, partly, unverified), correction (the accurate fact in one sentence, or an empty string when the verdict is correct) and explanation (one short sentence with the evidence). "
            + "Return [] when the new part has nothing to check. Use unverified when you cannot settle it. Write correction and explanation in {LANG}.";

    private static final String SUMMARY_PROMPT = "You write the final summary of a meeting from its transcript, which was made by automatic speech recognition and may contain errors. Return a JSON object with these keys:\n"
            + "- title: a short meeting title of at most 8 words.\n"
            + "- summary: one paragraph of 3 to 6 sentences.\n"
            + "- keyPoints: up to 8 key points.\n"
            + "- decisions: decisions that were made.\n"
            + "- actions: action items, each with text and owner (owner is an empty string when unknown).\n"
            + "- openQuestions: questions left open.\n\n"
            + "Be faithful to what was said and never invent content. Use empty arrays when there is nothing relevant. Write everything in {LANG}.";

    private Gemini() {}

    // ---- what the app asks for ----

    /** Worker thread. The parsed analysis of one segment; put it into the segment with applyAnalysis on the main thread. */
    static JSONObject analyze(String key, String model, String language, String context, String segment, long startMs, long endMs)
            throws ApiException {
        String user = "MEETING SO FAR (earlier parts, for continuity only):\n"
                + (context == null || context.isEmpty() ? "(this is the start of the meeting)" : context)
                + "\n\nCURRENT SEGMENT [" + Fmt.clock(startMs) + " - " + Fmt.clock(endMs) + "]:\n" + segment;
        try {
            return generateJson(key, model, ANALYZE_PROMPT.replace("{LANG}", language), user, analysisSchema());
        } catch (JSONException e) {
            throw new ApiException(-1, "Gemini answered in an unexpected format");
        }
    }

    static void applyAnalysis(JSONObject o, Meeting.Seg s) {
        s.corrected = str(o, "corrected");
        s.title = str(o, "title");
        s.summary = str(o, "summary");
        s.insights.clear();
        strings(o.optJSONArray("insights"), s.insights, 5);
        s.decisions.clear();
        strings(o.optJSONArray("decisions"), s.decisions, 6);
        s.questions.clear();
        strings(o.optJSONArray("questions"), s.questions, 6);
        s.actions.clear();
        actions(o.optJSONArray("actions"), s.actions, 8);
        s.claims.clear();
        JSONArray cl = o.optJSONArray("claims");
        for (int i = 0; cl != null && i < cl.length() && s.claims.size() < 3; i++) {
            if (cl.isNull(i)) continue;
            Meeting.Claim c = new Meeting.Claim();
            JSONObject j = cl.optJSONObject(i);
            if (j != null) {
                c.claim = str(j, "claim");
                c.note = str(j, "note");
            } else {
                c.claim = cl.optString(i, "").trim();
            }
            if (!c.claim.isEmpty()) s.claims.add(c);
        }
    }

    /** Worker thread. Checks the claims; with search the answer is grounded in Google Search and comes with sources. */
    static FactResult factCheck(String key, String model, String language, List<String> claims, String topic, boolean search)
            throws ApiException {
        StringBuilder user = new StringBuilder();
        user.append("Today is ").append(new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date())).append(".\n");
        if (topic != null && !topic.isEmpty()) user.append("Meeting topic: ").append(topic).append("\n");
        user.append("Claims:\n");
        for (int i = 0; i < claims.size(); i++) user.append(i + 1).append(". ").append(claims.get(i)).append("\n");
        try {
            String system = (search ? CHECK_PROMPT_SEARCH : CHECK_PROMPT_PLAIN).replace("{LANG}", language);
            // No JSON mode here: with it the search sources are left out of the answer.
            JSONObject response = generate(key, model, body(system, user.toString(), null, search));
            FactResult r = new FactResult();
            parseChecks(text(response), claims, r.checks);
            parseSources(response, r.sources);
            return r;
        } catch (JSONException e) {
            throw new ApiException(-1, "Gemini answered in an unexpected format");
        }
    }

    /**
     * Worker thread. The quick check of a fast segment: finds the checkable statements of the new part and checks
     * them in one request. earlier is the end of what was said before, so a sentence cut in two is read whole.
     * An empty result means there was nothing to check.
     */
    static FactResult fastCheck(String key, String model, String language, String earlier, String segment, boolean search)
            throws ApiException {
        String user = "Today is " + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + ".\n\n"
                + "EARLIER (context only, do not check):\n" + (earlier == null || earlier.isEmpty() ? "(nothing yet)" : earlier)
                + "\n\nNEW PART (check only this):\n" + segment;
        try {
            String system = FAST_PROMPT.replace("{HOW}", search ? "with Google Search" : "from your own knowledge")
                    .replace("{LANG}", language);
            JSONObject response = generate(key, model, body(system, user, null, search));
            FactResult r = new FactResult();
            parseChecks(text(response), new ArrayList<String>(), r.checks);
            parseSources(response, r.sources);
            return r;
        } catch (JSONException e) {
            throw new ApiException(-1, "Gemini answered in an unexpected format");
        }
    }

    /** Worker thread. */
    static Meeting.Summary summarize(String key, String model, String language, String transcript) throws ApiException {
        JSONObject o;
        try {
            o = generateJson(key, model, SUMMARY_PROMPT.replace("{LANG}", language), "MEETING TRANSCRIPT:\n" + transcript, summarySchema());
        } catch (JSONException e) {
            throw new ApiException(-1, "Gemini answered in an unexpected format");
        }
        Meeting.Summary s = new Meeting.Summary();
        s.title = str(o, "title");
        s.text = str(o, "summary");
        strings(o.optJSONArray("keyPoints"), s.keyPoints, 10);
        strings(o.optJSONArray("decisions"), s.decisions, 10);
        strings(o.optJSONArray("openQuestions"), s.questions, 10);
        actions(o.optJSONArray("actions"), s.actions, 12);
        if (s.text.isEmpty() && s.keyPoints.isEmpty()) throw new ApiException(-1, "Gemini returned an empty summary");
        return s;
    }

    /** Worker thread. Null when this key can use the model, otherwise the reason in the API's words. */
    static String probe(String key, String model) {
        try {
            request("GET", BASE + encode(model), key, null, 20000);
            return null;
        } catch (ApiException e) {
            return e.getMessage();
        }
    }

    // ---- parsing (pure, tested) ----

    static void parseChecks(String text, List<String> claims, ArrayList<Meeting.Check> out) throws JSONException {
        JSONArray a = looseArray(text);
        for (int i = 0; i < a.length() && out.size() < 6; i++) {
            JSONObject j = a.optJSONObject(i);
            if (j == null) continue;
            Meeting.Check c = new Meeting.Check();
            c.claim = str(j, "claim");
            if (c.claim.isEmpty() && i < claims.size()) c.claim = claims.get(i);
            c.verdict = verdict(str(j, "verdict"));
            c.correction = str(j, "correction");
            c.explanation = str(j, "explanation");
            if (!c.claim.isEmpty()) out.add(c);
        }
    }

    /** correct, incorrect, partly or unverified, whatever wording the model chose. */
    static String verdict(String value) {
        String s = value == null ? "" : value.toLowerCase(Locale.US).trim();
        if (s.startsWith("part") || s.startsWith("mixed") || s.startsWith("mislead") || s.startsWith("mostly")) return "partly";
        if (s.startsWith("correct") || s.equals("true") || s.startsWith("accurate") || s.startsWith("supported")) return "correct";
        if (s.startsWith("incorrect") || s.equals("false") || s.startsWith("inaccurate") || s.startsWith("wrong") || s.startsWith("refuted")) return "incorrect";
        return "unverified";
    }

    /** The pages Google Search grounding used: https links only, no repeats, at most four. */
    static void parseSources(JSONObject response, ArrayList<Meeting.Source> out) {
        JSONArray cands = response.optJSONArray("candidates");
        JSONObject cand = cands == null ? null : cands.optJSONObject(0);
        JSONObject meta = cand == null ? null : cand.optJSONObject("groundingMetadata");
        JSONArray chunks = meta == null ? null : meta.optJSONArray("groundingChunks");
        for (int i = 0; chunks != null && i < chunks.length() && out.size() < 4; i++) {
            JSONObject chunk = chunks.optJSONObject(i);
            JSONObject web = chunk == null ? null : chunk.optJSONObject("web");
            if (web == null) continue;
            String uri = str(web, "uri");
            if (!uri.startsWith("https://")) continue;
            String title = str(web, "title");
            if (title.isEmpty()) title = uri;
            boolean repeat = false;
            for (Meeting.Source s : out) if (s.title.equals(title) || s.uri.equals(uri)) repeat = true;
            if (repeat) continue;
            Meeting.Source s = new Meeting.Source();
            s.title = title;
            s.uri = uri;
            out.add(s);
        }
    }

    /** The answer's text, without the model's thinking parts. */
    static String text(JSONObject response) throws ApiException {
        JSONArray cands = response.optJSONArray("candidates");
        JSONObject cand = cands == null ? null : cands.optJSONObject(0);
        if (cand == null) {
            JSONObject feedback = response.optJSONObject("promptFeedback");
            throw new ApiException(-1, feedback != null && feedback.has("blockReason")
                    ? "Blocked by Gemini: " + feedback.optString("blockReason") : "Gemini returned no answer");
        }
        StringBuilder b = new StringBuilder();
        JSONObject content = cand.optJSONObject("content");
        JSONArray parts = content == null ? null : content.optJSONArray("parts");
        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i);
            if (p == null || p.optBoolean("thought", false) || p.isNull("text")) continue;
            b.append(p.optString("text", ""));
        }
        if (b.length() == 0) {
            throw new ApiException(-1, "Gemini returned an empty answer"
                    + (cand.has("finishReason") ? " (" + cand.optString("finishReason") + ")" : ""));
        }
        return b.toString();
    }

    /** A JSON object from text that may have words or a markdown fence around it. */
    static JSONObject looseObject(String text) throws JSONException {
        String t = text == null ? "" : text.trim();
        int a = t.indexOf('{'), b = t.lastIndexOf('}');
        if (a < 0 || b <= a) throw new JSONException("no JSON object");
        return new JSONObject(t.substring(a, b + 1));
    }

    /** A JSON array from text that may have words or a fence around it, or an object that wraps the list. */
    static JSONArray looseArray(String text) throws JSONException {
        String t = text == null ? "" : text.trim();
        int a = t.indexOf('['), b = t.lastIndexOf(']'), o = t.indexOf('{');
        if (a >= 0 && b > a && (o < 0 || a < o)) return new JSONArray(t.substring(a, b + 1));
        JSONObject obj = looseObject(t);
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            JSONArray inner = obj.optJSONArray(keys.next());
            if (inner != null) return inner;
        }
        return new JSONArray().put(obj);
    }

    static String str(JSONObject o, String key) {
        return o.isNull(key) ? "" : o.optString(key, "").trim();
    }

    private static void strings(JSONArray a, ArrayList<String> out, int max) {
        for (int i = 0; a != null && i < a.length() && out.size() < max; i++) {
            if (a.isNull(i)) continue;
            JSONObject j = a.optJSONObject(i);
            String s = j != null ? str(j, "text") : a.optString(i, "").trim();
            if (!s.isEmpty()) out.add(s);
        }
    }

    private static void actions(JSONArray a, ArrayList<Meeting.Action> out, int max) {
        for (int i = 0; a != null && i < a.length() && out.size() < max; i++) {
            if (a.isNull(i)) continue;
            Meeting.Action x = new Meeting.Action();
            JSONObject j = a.optJSONObject(i);
            if (j != null) {
                x.text = str(j, "text");
                x.owner = str(j, "owner");
            } else {
                x.text = a.optString(i, "").trim();
            }
            if (!x.text.isEmpty()) out.add(x);
        }
    }

    // ---- requests ----

    private static JSONObject type(String name) throws JSONException {
        return new JSONObject().put("type", name);
    }

    private static JSONObject list(JSONObject items) throws JSONException {
        return type("ARRAY").put("items", items);
    }

    private static JSONObject actionSchema() throws JSONException {
        return type("OBJECT")
                .put("properties", new JSONObject().put("text", type("STRING")).put("owner", type("STRING")))
                .put("required", new JSONArray().put("text").put("owner"));
    }

    static JSONObject analysisSchema() throws JSONException {
        JSONObject claim = type("OBJECT")
                .put("properties", new JSONObject().put("claim", type("STRING")).put("note", type("STRING")))
                .put("required", new JSONArray().put("claim").put("note"));
        JSONObject props = new JSONObject()
                .put("corrected", type("STRING")).put("title", type("STRING")).put("summary", type("STRING"))
                .put("insights", list(type("STRING"))).put("actions", list(actionSchema()))
                .put("decisions", list(type("STRING"))).put("questions", list(type("STRING")))
                .put("claims", list(claim));
        return type("OBJECT").put("properties", props).put("required", new JSONArray().put("corrected").put("title")
                .put("summary").put("insights").put("actions").put("decisions").put("questions").put("claims"));
    }

    static JSONObject summarySchema() throws JSONException {
        JSONObject props = new JSONObject()
                .put("title", type("STRING")).put("summary", type("STRING"))
                .put("keyPoints", list(type("STRING"))).put("decisions", list(type("STRING")))
                .put("actions", list(actionSchema())).put("openQuestions", list(type("STRING")));
        return type("OBJECT").put("properties", props).put("required", new JSONArray().put("title").put("summary")
                .put("keyPoints").put("decisions").put("actions").put("openQuestions"));
    }

    private static JSONObject textContent(String text) throws JSONException {
        return new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    static JSONObject body(String system, String user, JSONObject generationConfig, boolean search) throws JSONException {
        JSONObject b = new JSONObject();
        b.put("systemInstruction", textContent(system));
        b.put("contents", new JSONArray().put(textContent(user).put("role", "user")));
        if (generationConfig != null) b.put("generationConfig", generationConfig);
        if (search) b.put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())));
        return b;
    }

    /** Asks for a JSON object. A model that refuses the schema is asked again in words only. */
    private static JSONObject generateJson(String key, String model, String system, String user, JSONObject schema)
            throws ApiException, JSONException {
        JSONObject config = new JSONObject().put("responseMimeType", "application/json").put("responseSchema", schema);
        JSONObject response;
        try {
            response = generate(key, model, body(system, user, config, false));
        } catch (ApiException e) {
            if (e.code != 400) throw e;
            response = generate(key, model, body(system, user, null, false));
        }
        return looseObject(text(response));
    }

    private static String encode(String model) {
        try {
            return URLEncoder.encode(model, "UTF-8");
        } catch (IOException e) {
            return model;
        }
    }

    /** generateContent, tried again after a short wait when the service is busy or the network hiccups. */
    static JSONObject generate(String key, String model, JSONObject body) throws ApiException {
        String url = BASE + encode(model) + ":generateContent";
        String payload = body.toString();
        for (int attempt = 0; ; attempt++) {
            try {
                return request("POST", url, key, payload, 90000);
            } catch (ApiException e) {
                boolean passing = e.code == 0 || e.code == 429 || e.code == 500 || e.code == 503;
                if (!passing || attempt >= 2) throw e;
                try {
                    Thread.sleep(attempt == 0 ? 1500 : 4000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    static JSONObject request(String method, String url, String key, String body, int readTimeoutMs) throws ApiException {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(15000);
            c.setReadTimeout(readTimeoutMs);
            c.setRequestProperty("x-goog-api-key", key);
            c.setRequestProperty("Accept", "application/json");
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                c.setFixedLengthStreamingMode(bytes.length);
                OutputStream out = c.getOutputStream();
                out.write(bytes);
                out.close();
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : readAll(in);
            if (code >= 400) throw new ApiException(code, errorMessage(text, code));
            return new JSONObject(text);
        } catch (ApiException e) {
            throw e;
        } catch (JSONException e) {
            throw new ApiException(-1, "Unexpected answer from Gemini");
        } catch (IOException e) {
            String m = e.getMessage();
            throw new ApiException(0, e.getClass().getSimpleName() + (m == null ? "" : ": " + m));
        } catch (RuntimeException e) {
            throw new ApiException(0, e.getClass().getSimpleName());
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** The message of a Gemini error body, or the HTTP status when there is none. */
    static String errorMessage(String body, int code) {
        try {
            JSONObject e = new JSONObject(body).optJSONObject("error");
            if (e != null) {
                String m = e.optString("message", "");
                if (!m.isEmpty()) return m;
            }
        } catch (JSONException ignored) {
        }
        return "HTTP " + code;
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }
}
