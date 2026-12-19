package com.stastyle.sidekick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The fast fact check of 5 to 15 second parts: which parts are worth a request, the earlier text that goes with
 * them, one request at a time with the new words merged into the next part, waiting after a refusal (429) with
 * the status pill saying so, the settings that choose it, and a whole meeting with stand-ins for Google.
 */
public class FastCheckTest {
    private static final String[] SCRIPT = {
            "אנחנו מתכננים טיסת מיפוי של האתר ביום ראשון.",
            "זמן הטיסה של ה-Matrice 4E הוא שעתיים רצוף.",
            "טוב, אז נדבר על זה אחר כך.",
            "הבניין הכי גבוה בעולם הוא בורג' ח'ליפה בדובאי.",
            "כן, בסדר גמור, תודה רבה."
    };

    private static void onMain(final Runnable r) throws Exception {
        final CountDownLatch done = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                r.run();
            } finally {
                done.countDown();
            }
        });
        assertTrue(done.await(8, TimeUnit.SECONDS));
    }

    private static boolean await(java.util.concurrent.Callable<Boolean> c, long ms) throws Exception {
        return LiveProtocolTest.await(c, ms);
    }

    interface PartTest {
        boolean test(Meeting.Seg s);
    }

    /** Whether a part of the meeting being recorded passes; looked at on the main thread. */
    private static boolean anyPart(final PartTest t) throws Exception {
        final boolean[] found = new boolean[1];
        onMain(() -> {
            Meeting m = LiveSession.meeting;
            if (m != null) for (Meeting.Seg s : m.segments) if (t.test(s)) found[0] = true;
        });
        return found[0];
    }

    @Test
    public void onlyPartsThatMayHoldAFactAreSent() {
        assertFalse("nothing", FastCheck.worthChecking(""));
        assertFalse("too few words", FastCheck.worthChecking("כן, בדיוק."));
        assertFalse("too few words even with a number", FastCheck.worthChecking("about 5 things"));
        assertFalse("small talk", FastCheck.worthChecking("כן, בסדר גמור, תודה רבה לכולם"));
        assertFalse("small talk", FastCheck.worthChecking("okay so let's talk about that later then"));
        assertTrue("a number", FastCheck.worthChecking("the battery lasts 45 minutes in the air"));
        assertTrue("a number in Hebrew", FastCheck.worthChecking("הסוללה מחזיקה 45 דקות באוויר"));
        assertTrue("a number word", FastCheck.worthChecking("זה עולה בערך שלושה מיליון שקל"));
        assertTrue("a superlative", FastCheck.worthChecking("הבניין הכי גבוה בעולם נמצא בדובאי"));
        assertTrue("a capital city", FastCheck.worthChecking("ירושלים היא בירת ישראל כמובן"));
        assertTrue("an English name among Hebrew words", FastCheck.worthChecking("אנחנו עובדים עם Google על זה"));
        assertTrue("a name inside an English sentence", FastCheck.worthChecking("we met with the people from Siemens yesterday"));
        assertTrue("a month", FastCheck.worthChecking("the law changed in March of last year"));
        assertTrue("fact words", FastCheck.worthChecking("Penicillin was discovered by accident in a lab"));
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < FastCheck.ALWAYS_WORDS; i++) longText.append("מילה ");
        assertTrue("a long part goes to the model", FastCheck.worthChecking(longText.toString()));
    }

    @Test
    public void theEarlierTextStartsAtASentence() {
        assertEquals("short text stays", "Hello there.", FastCheck.tail(" Hello there. ", 300));
        String text = "First sentence that is long. Second sentence here. Third one is the last one.";
        String t = FastCheck.tail(text, 40);
        assertTrue(t, text.endsWith(t));
        assertEquals("Third one is the last one.", t);
        String words = "alpha beta gamma delta epsilon zeta eta theta iota kappa";
        String w = FastCheck.tail(words, 20);
        assertTrue(w, words.endsWith(w));
        assertFalse("starts at a word: " + w, w.startsWith("ta") || w.startsWith("a "));

        Meeting m = new Meeting();
        for (int i = 0; i < 6; i++) {
            Meeting.Seg s = new Meeting.Seg();
            s.index = i;
            s.raw = "part " + i + ".";
            m.segments.add(s);
        }
        assertEquals("", FastCheck.earlier(m, 0));
        assertEquals("part 0.", FastCheck.earlier(m, 1));
        assertEquals("the last four parts", "part 1. part 2. part 3. part 4.", FastCheck.earlier(m, 5));
    }

    @Test
    public void refusalsWaitLongerEachTime() {
        assertEquals(0, FastCheck.backoffMs(0));
        assertEquals(5000, FastCheck.backoffMs(1));
        assertEquals(10000, FastCheck.backoffMs(2));
        assertEquals(20000, FastCheck.backoffMs(3));
        assertEquals(40000, FastCheck.backoffMs(4));
        assertEquals(60000, FastCheck.backoffMs(5));
        assertEquals(60000, FastCheck.backoffMs(40));
    }

    @Test
    public void shortPartsAreFastAndMayBeOneSentence() {
        assertTrue(Segmenter.isFast(5));
        assertTrue(Segmenter.isFast(15));
        assertFalse(Segmenter.isFast(30));
        assertFalse(Segmenter.isFast(60));
        Segmenter s = new Segmenter(5);
        assertTrue(s.isFast());
        s.add(0, 2000, "זה עולה 40 שקל.");
        assertNull("too little text", s.poll(9000, false));
        s.add(2500, 4000, "בערך פי שניים.");
        assertNull("not 5 seconds yet", s.poll(4500, false));
        Meeting.Seg seg = s.poll(5200, false);
        assertNotNull(seg);
        assertTrue(seg.fast);
        assertFalse(new Segmenter(60).isFast());
        Meeting.Seg full = new Segmenter(60, false).poll(0, true);
        assertNull(full);
    }

    @Test
    public void aFastPartWithNothingToCheckIsAnAnswer() throws Exception {
        FactChecker.forget();
        final AtomicInteger calls = new AtomicInteger();
        FactChecker.Outcome o = FactChecker.check(9, true, 1000, true, search -> {
            calls.incrementAndGet();
            return new Gemini.FactResult();
        });
        assertNotNull(o.result);
        assertTrue(o.result.checks.isEmpty());
        assertEquals("one request, with search", 1, calls.get());
        try {
            FactChecker.check(9, true, 2000, false, search -> new Gemini.FactResult());
            fail("a fact check of real claims needs verdicts");
        } catch (Gemini.ApiException expected) {
        }
        // search refused: answered without it, and nothing to check is still an answer
        calls.set(0);
        o = FactChecker.check(9, true, 3000, true, search -> {
            calls.incrementAndGet();
            if (search) throw new Gemini.ApiException(429, "Resource has been exhausted");
            return new Gemini.FactResult();
        });
        assertEquals(FactChecker.NOTE_PLAN, o.note);
        assertEquals(2, calls.get());
        FactChecker.forget();
    }

    @Test
    public void fastCardsShowOnlyWhatWasFound() {
        Meeting.Seg s = new Meeting.Seg();
        s.fast = true;
        assertFalse("not sent", SegmentCards.shows(s));
        s.state = Meeting.RUNNING;
        assertTrue("being checked", SegmentCards.shows(s));
        s.state = Meeting.DONE;
        assertFalse("nothing to check", SegmentCards.shows(s));
        Meeting.Check c = new Meeting.Check();
        c.claim = "x";
        s.checks.add(c);
        assertTrue("a verdict", SegmentCards.shows(s));
        s.checks.clear();
        s.state = Meeting.FAILED;
        assertTrue("failed, with its retry button", SegmentCards.shows(s));
        Meeting.Seg full = new Meeting.Seg();
        full.state = Meeting.DONE;
        assertTrue("a full part always has its card", SegmentCards.shows(full));
    }

    @Test
    public void theFastFlagIsSaved() throws Exception {
        Meeting m = new Meeting();
        m.id = "mfast";
        Meeting.Seg s = new Meeting.Seg();
        s.fast = true;
        s.state = Meeting.DONE;
        m.segments.add(s);
        Meeting back = Meeting.fromJson(new JSONObject(m.toJson().toString()));
        assertTrue(back.segments.get(0).fast);
    }

    @Test
    public void settingsOfferFastPartsWithAWarning() throws Exception {
        final Context app = StudioTest.context().getApplicationContext();
        final int old = Prefs.segmentSeconds(app);
        final Activity a = StudioTest.launch(MainActivity.class);
        try {
            final ViewGroup nav = a.findViewById(R.id.nav);
            StudioTest.click(nav.getChildAt(2));
            final View warning = a.findViewById(R.id.set_seg_warning);
            final RadioButton five = a.findViewById(R.id.set_seg_5), fifteen = a.findViewById(R.id.set_seg_15);
            final RadioButton thirty = a.findViewById(R.id.set_seg_30), minute = a.findViewById(R.id.set_seg_60);
            assertTrue("5 s is offered", five.getVisibility() == View.VISIBLE);

            // a known start: the screen may be one opened earlier with another length checked
            StudioTest.click(thirty);
            assertTrue("30 s chosen", await(() -> Prefs.segmentSeconds(app) == 30, 2000));
            assertTrue("no warning at 30 s", await(() -> warning.getVisibility() == View.GONE, 2000));

            StudioTest.click(five);
            final RadioGroup fastGroup = a.findViewById(R.id.set_segment_fast);
            assertTrue("5 s chosen: seconds " + Prefs.segmentSeconds(app) + ", five checked " + five.isChecked()
                            + ", enabled " + five.isEnabled() + ", group " + fastGroup.getCheckedRadioButtonId() + " vs " + five.getId()
                            + ", parent " + (five.getParent() == fastGroup) + ", thirty " + thirty.isChecked(),
                    await(() -> Prefs.segmentSeconds(app) == 5, 2000));
            assertTrue("the warning shows", await(() -> warning.getVisibility() == View.VISIBLE, 2000));
            assertFalse("one choice only", thirty.isChecked() || minute.isChecked());
            assertTrue(((TextView) warning).getText().toString().contains("AI Studio"));

            StudioTest.click(fifteen);
            assertTrue(await(() -> Prefs.segmentSeconds(app) == 15, 2000));

            StudioTest.click(minute);
            assertTrue("back to a minute", await(() -> Prefs.segmentSeconds(app) == 60, 2000));
            assertTrue("no warning", await(() -> warning.getVisibility() == View.GONE, 2000));
            assertFalse(five.isChecked() || fifteen.isChecked());
        } finally {
            Prefs.put(app, "segment_seconds", old);
            StudioTest.finish(a);
        }
    }

    /**
     * A meeting in 5 second parts. The first quick check is refused with 429: the status pill says the AI is busy
     * and the next check waits. Checks never overlap; the words said meanwhile go with the next part; each check
     * gets the earlier text; nothing of the transcript is lost and no full analysis is asked for.
     */
    @Test
    public void aMeetingInFastPartsChecksOneAtATime() throws Exception {
        final Context app = StudioTest.context().getApplicationContext();
        assertEquals("nothing is being recorded", LiveSession.IDLE, LiveSession.state);
        final int oldSeconds = Prefs.segmentSeconds(app);
        final boolean oldInsights = Prefs.insights(app), oldFacts = Prefs.factCheck(app), oldSummary = Prefs.autoSummary(app),
                oldAudio = Prefs.saveAudio(app);
        final AtomicInteger running = new AtomicInteger(), most = new AtomicInteger(), fastCalls = new AtomicInteger(),
                fullCalls = new AtomicInteger();
        final List<String> earlier = Collections.synchronizedList(new ArrayList<String>());
        final List<String> sent = Collections.synchronizedList(new ArrayList<String>());
        final Analyzer.Backend backend = new Analyzer.Backend() {
            @Override
            public JSONObject analyze(String context, String segment) {
                fullCalls.incrementAndGet();
                return new JSONObject();
            }

            @Override
            public Gemini.FactResult factCheck(List<String> claims) {
                fullCalls.incrementAndGet();
                return new Gemini.FactResult();
            }

            @Override
            public Meeting.Summary summarize(String transcript) {
                Meeting.Summary s = new Meeting.Summary();
                s.title = "טיסת מיפוי";
                s.text = "סיכום.";
                return s;
            }

            @Override
            public Gemini.FactResult fastCheck(String before, String segment) throws Exception {
                int now = running.incrementAndGet();
                most.set(Math.max(most.get(), now));
                try {
                    int n = fastCalls.incrementAndGet();
                    earlier.add(before);
                    sent.add(segment);
                    Thread.sleep(1500); // slower than the parts: the next words must wait for this one
                    if (n == 1) throw new Gemini.ApiException(429, "Resource has been exhausted (e.g. check quota).");
                    Gemini.FactResult r = new Gemini.FactResult();
                    if (segment.contains("Matrice") || segment.contains("ח'ליפה")) {
                        Meeting.Check c = new Meeting.Check();
                        c.claim = segment.contains("Matrice") ? "זמן הטיסה של ה-Matrice 4E הוא שעתיים." : "בורג' ח'ליפה הוא הבניין הגבוה בעולם.";
                        c.verdict = segment.contains("Matrice") ? "incorrect" : "correct";
                        c.explanation = "בדיקה.";
                        r.checks.add(c);
                    }
                    return r;
                } finally {
                    running.decrementAndGet();
                }
            }
        };
        final FakeLive server = new FakeLive();
        Activity launched = null;
        String id = null;
        try {
            server.script = SCRIPT;
            Prefs.put(app, "segment_seconds", 5);
            Prefs.put(app, "insights", true);
            Prefs.put(app, "fact_check", true);
            Prefs.put(app, "auto_summary", true);
            Prefs.put(app, "save_audio", false);
            Analyzer.resetFast();
            Analyzer.testBackend = backend;
            RecordingService.testUrl = server.url();
            launched = StudioTest.launch(MainActivity.class);
            final Activity a = launched;
            final TextView status = a.findViewById(R.id.live_status);

            onMain(() -> RecordingService.send(a, RecordingService.ACTION_START));
            assertTrue("recording", await(() -> LiveSession.state == LiveSession.RECORDING, 8000));
            id = LiveSession.meeting.id;

            assertTrue("the first check is refused", await(() -> anyPart(s -> s.state == Meeting.FAILED), 20000));
            final String busy = a.getString(R.string.status_ai_wait);
            assertTrue("the status pill says so", await(() -> status.getText().toString().contains(busy), 2000));
            assertTrue("checks go on after the wait, and find something",
                    await(() -> anyPart(s -> s.fast && s.state == Meeting.DONE && !s.checks.isEmpty()), 30000));
            assertTrue("the pill is back to normal", await(() -> !status.getText().toString().contains(busy), 3000));

            onMain(() -> RecordingService.send(a, RecordingService.ACTION_STOP));
            assertTrue("ended", await(() -> LiveSession.state == LiveSession.IDLE, 40000));

            assertEquals("never two checks at once", 1, most.get());
            assertEquals("no full analysis for fast parts", 0, fullCalls.get());
            boolean withContext = false;
            for (int i = 1; i < earlier.size(); i++) if (!earlier.get(i).isEmpty()) withContext = true;
            assertTrue("later checks get the earlier text", withContext);
            final String savedId = id;
            final Meeting[] saved = new Meeting[1];
            onMain(() -> saved[0] = Store.get(app, savedId));
            assertNotNull("saved", saved[0]);
            StringBuilder parts = new StringBuilder();
            for (Meeting.Seg s : saved[0].segments) {
                assertTrue("part " + s.index + " is fast", s.fast);
                assertTrue("no key points for fast parts", s.insights.isEmpty() && s.actions.isEmpty() && s.title.isEmpty());
                parts.append(s.raw).append(' ');
            }
            StringBuilder heard = new StringBuilder();
            for (Meeting.Utt u : saved[0].utterances) heard.append(u.text).append(' ');
            assertEquals("every word is in a part", heard.toString().trim(), parts.toString().trim());
            assertTrue("parts merged while a check ran: " + saved[0].segments.size() + " parts, "
                    + saved[0].utterances.size() + " utterances", saved[0].segments.size() < saved[0].utterances.size());
            assertTrue("fewer checks than parts: some had nothing to check",
                    fastCalls.get() <= saved[0].segments.size());
            assertNotNull("the summary at the end still comes", saved[0].summary);
        } finally {
            RecordingService.testUrl = null;
            Analyzer.testBackend = null;
            Analyzer.resetFast();
            final String liveId = LiveSession.meeting == null ? null : LiveSession.meeting.id;
            onMain(() -> app.stopService(new Intent(app, RecordingService.class)));
            server.close();
            Prefs.put(app, "segment_seconds", oldSeconds);
            Prefs.put(app, "insights", oldInsights);
            Prefs.put(app, "fact_check", oldFacts);
            Prefs.put(app, "auto_summary", oldSummary);
            Prefs.put(app, "save_audio", oldAudio);
            Thread.sleep(300);
            final String savedId = id;
            onMain(() -> {
                if (savedId != null) Store.delete(app, savedId);
                if (liveId != null) Store.delete(app, liveId);
            });
            Store.flush();
            if (launched != null) StudioTest.finish(launched);
        }
    }
}
