package com.touchless.studio.smartlive876a19;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** The fact check when Google Search is refused, fails or is off, and what the card shows then. */
public class FactCheckTest {
    private static final String QUOTA = "You exceeded your current quota";

    private static Gemini.FactResult answer(boolean withSource) {
        Gemini.FactResult r = new Gemini.FactResult();
        Meeting.Check c = new Meeting.Check();
        c.claim = "The Earth is flat.";
        c.verdict = "incorrect";
        c.correction = "The Earth is round.";
        c.explanation = "It has been measured for centuries.";
        r.checks.add(c);
        if (withSource) {
            Meeting.Source s = new Meeting.Source();
            s.title = "nasa.gov";
            s.uri = "https://science.nasa.gov/earth/facts/";
            r.sources.add(s);
        }
        return r;
    }

    /** Counts the requests. Search gives a grounded answer unless it is told to fail or to come back empty. */
    private static final class Calls implements FactChecker.Call {
        int searched, plain;
        Gemini.ApiException searchError, plainError;
        boolean searchEmpty;

        @Override
        public Gemini.FactResult run(boolean search) throws Gemini.ApiException {
            if (search) {
                searched++;
                if (searchError != null) throw searchError;
                return searchEmpty ? new Gemini.FactResult() : answer(true);
            }
            plain++;
            if (plainError != null) throw plainError;
            return answer(false);
        }
    }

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

    @Test
    public void aRefusedSearchIsAnsweredFromTheModelAndNotAskedAgainForAWhile() throws Exception {
        FactChecker.forget();
        Calls calls = new Calls();
        calls.searchError = new Gemini.ApiException(429, QUOTA);
        FactChecker.Outcome o = FactChecker.check(7, true, 1000, calls);
        assertEquals(FactChecker.NOTE_PLAN, o.note);
        assertEquals("incorrect", o.result.checks.get(0).verdict);
        assertTrue(o.result.sources.isEmpty());
        assertEquals(1, calls.searched);
        assertEquals(1, calls.plain);

        o = FactChecker.check(7, true, 61000, calls); // the next part of the meeting
        assertEquals(FactChecker.NOTE_PLAN, o.note);
        assertEquals("search is left alone", 1, calls.searched);
        assertEquals(2, calls.plain);

        calls.searchError = null; // later the key allows search
        o = FactChecker.check(7, true, 1000 + FactChecker.PAUSE_MS + 1, calls);
        assertEquals("", o.note);
        assertEquals(2, calls.searched);
        assertEquals(1, o.result.sources.size());
        FactChecker.forget();
    }

    @Test
    public void aGroundedAnswerIsKeptAndSearchOffAsksOnlyTheModel() throws Exception {
        FactChecker.forget();
        Calls calls = new Calls();
        FactChecker.Outcome o = FactChecker.check(7, true, 1000, calls);
        assertEquals("", o.note);
        assertEquals(1, o.result.sources.size());
        assertEquals(1, calls.searched);
        assertEquals(0, calls.plain);

        o = FactChecker.check(7, false, 2000, calls);
        assertEquals("", o.note);
        assertEquals(1, calls.searched);
        assertEquals(1, calls.plain);
    }

    @Test
    public void anUnusableSearchAnswerFallsBackWithoutGivingUpOnSearch() throws Exception {
        FactChecker.forget();
        Calls calls = new Calls();
        calls.searchError = new Gemini.ApiException(-1, "Gemini answered in an unexpected format");
        FactChecker.Outcome o = FactChecker.check(7, true, 1000, calls);
        assertEquals(FactChecker.NOTE_FAILED, o.note);
        assertEquals(1, o.result.checks.size());

        calls.searchError = null;
        calls.searchEmpty = true;
        o = FactChecker.check(7, true, 2000, calls);
        assertEquals(FactChecker.NOTE_FAILED, o.note);
        assertEquals("search was tried again", 2, calls.searched);
        assertEquals(2, calls.plain);
    }

    @Test
    public void withoutAConnectionOrAWorkingKeyTheReasonComesBack() throws Exception {
        FactChecker.forget();
        Calls calls = new Calls();
        calls.searchError = new Gemini.ApiException(0, "UnknownHostException");
        try {
            FactChecker.check(7, true, 1000, calls);
            fail("no connection");
        } catch (Gemini.ApiException e) {
            assertEquals(0, e.code);
        }
        assertEquals("not asked a second time", 0, calls.plain);

        calls.searchError = new Gemini.ApiException(400, "API key not valid. Please pass a valid API key.");
        calls.plainError = calls.searchError;
        try {
            FactChecker.check(7, true, 2000, calls);
            fail("a key that does not work");
        } catch (Gemini.ApiException e) {
            assertEquals("API key not valid. Please pass a valid API key.", e.getMessage());
        }

        calls.searchError = null;
        calls.plainError = null;
        FactChecker.Outcome o = FactChecker.check(7, true, 3000, calls);
        assertEquals("a key that failed altogether does not pause search", "", o.note);
    }

    @Test
    public void aFailedCheckKeepsItsReasonIsSavedAndRunsAgainAlone() throws Exception {
        final Context app = StudioTest.context().getApplicationContext();
        final boolean oldFacts = Prefs.factCheck(app);
        final int[] analyzed = {0}, checked = {0};
        final Meeting m = new Meeting();
        m.id = "test-check-" + System.currentTimeMillis();
        final Meeting.Seg seg = new Meeting.Seg();
        seg.raw = "I heard that the Earth is flat, is that right?";
        seg.endMs = 20000;
        m.segments.add(seg);
        try {
            Prefs.put(app, "fact_check", true);
            Analyzer.testBackend = new Analyzer.Backend() {
                @Override
                public JSONObject analyze(String context, String segment) throws Exception {
                    analyzed[0]++;
                    return new JSONObject().put("corrected", segment).put("title", "Shape of the Earth")
                            .put("summary", "Someone asks whether the Earth is flat.")
                            .put("claims", new JSONArray().put(new JSONObject().put("claim", "The Earth is flat.").put("note", "")));
                }

                @Override
                public Gemini.FactResult factCheck(List<String> claims) throws Exception {
                    if (checked[0]++ == 0) throw new Gemini.ApiException(429, QUOTA);
                    return answer(false);
                }

                @Override
                public Meeting.Summary summarize(String transcript) {
                    return new Meeting.Summary();
                }
            };
            onMain(() -> Analyzer.analyze(app, m, seg));
            assertTrue("analyzed, and the check failed", LiveProtocolTest.await(
                    () -> seg.state == Meeting.DONE && seg.checkState == Meeting.FAILED, 5000));
            assertEquals(QUOTA, seg.checkError);
            assertEquals(1, analyzed[0]);

            Meeting copy = Meeting.fromJson(new JSONObject(m.toJson().toString()));
            assertEquals(Meeting.FAILED, copy.segments.get(0).checkState);
            assertEquals(QUOTA, copy.segments.get(0).checkError);

            onMain(() -> Analyzer.analyze(app, m, seg)); // the button on the card
            assertTrue("checked again", LiveProtocolTest.await(() -> seg.checkState == Meeting.DONE, 5000));
            assertEquals("the analysis did not run again", 1, analyzed[0]);
            assertEquals(2, checked[0]);
            assertEquals("", seg.checkError);
            assertEquals("incorrect", seg.checks.get(0).verdict);
            assertTrue(LiveProtocolTest.await(() -> m.pendingJobs == 0, 3000));
        } finally {
            Analyzer.testBackend = null;
            Prefs.put(app, "fact_check", oldFacts);
            onMain(() -> Store.delete(app, m.id));
            Store.flush();
        }
    }

    @Test
    public void theCardSaysWhyTheCheckFailedAndOffersToRunItAgain() throws Exception {
        final Activity a = StudioTest.launch(MainActivity.class);
        try {
            final Meeting.Seg seg = new Meeting.Seg();
            seg.state = Meeting.DONE;
            seg.title = "Shape of the Earth";
            seg.summary = "Someone asks whether the Earth is flat.";
            seg.endMs = 20000;
            Meeting.Claim claim = new Meeting.Claim();
            claim.claim = "The Earth is flat.";
            seg.claims.add(claim);
            seg.checkState = Meeting.FAILED;
            seg.checkError = QUOTA;
            final View[] card = new View[1];
            final int[] retried = {0};
            final SegmentCards.Host host = s -> retried[0]++;
            onMain(() -> {
                LinearLayout parent = new LinearLayout(a);
                card[0] = SegmentCards.create(a.getLayoutInflater(), parent);
                SegmentCards.bind(card[0], seg, host);
            });
            TextView why = card[0].findViewById(R.id.check_failed_text);
            assertNotNull("the failed check is shown", why);
            assertTrue(String.valueOf(why.getText()).contains(QUOTA));
            onMain(() -> card[0].findViewById(R.id.check_again).performClick());
            assertEquals(1, retried[0]);

            // checked without search: the verdict, and a line that says so
            seg.checkState = Meeting.DONE;
            seg.checkError = "";
            seg.checkNote = FactChecker.NOTE_PLAN;
            seg.checks.addAll(answer(false).checks);
            onMain(() -> SegmentCards.bind(card[0], seg, host));
            assertNull(card[0].findViewById(R.id.check_failed_text));
            TextView note = card[0].findViewById(R.id.check_note);
            assertNotNull("the line about search", note);
            assertEquals(a.getString(R.string.check_no_search_plan), String.valueOf(note.getText()));

            seg.checkNote = "";
            onMain(() -> SegmentCards.bind(card[0], seg, host));
            assertNull("no such line for a check that ran as asked", card[0].findViewById(R.id.check_note));
        } finally {
            StudioTest.finish(a);
        }
    }
}
