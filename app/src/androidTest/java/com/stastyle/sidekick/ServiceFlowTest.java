package com.stastyle.sidekick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A whole meeting on this phone with stand-ins for Google (no microphone, no internet, no key): start, live
 * transcript, pause and resume, analysis and fact check while it runs, end, summary, the saved meeting with its
 * audio, and the meetings list. Each state stays on screen for a moment; to look at the screens (or take
 * screenshots) raise LOOK_MS to 10000 and run this class alone, because a whole test run is stopped after 90 s.
 */
public class ServiceFlowTest {
    private static final long LOOK_MS = 1500;
    private static final String TITLE = "תכנון מיפוי האתר ברחפן";
    private static final String PART = "תכנון טיסת מיפוי";

    private static final String[] SCRIPT = {
            "אנחנו מתכננים טיסת מיפוי של האתר עם ה-Matrice 4E ביום ראשון בבוקר.",
            "זמן הטיסה שלו הוא שעתיים רצוף, אז סוללה אחת תספיק לכל השטח.",
            "דנה תתאם את אישור הטיסה עד יום חמישי.",
            "צריך להחליט אם ממפים גם את החלק הצפוני של האתר.",
            "את חישובי הכמויות נעשה אחרי שה-orthophoto יהיה מוכן."
    };

    private static final Analyzer.Backend BACKEND = new Analyzer.Backend() {
        @Override
        public JSONObject analyze(String context, String segment) throws Exception {
            return new JSONObject()
                    .put("corrected", segment)
                    .put("title", PART)
                    .put("summary", "הצוות מתכנן טיסת מיפוי ברחפן ביום ראשון ומחלק אחריות לאישורים.")
                    .put("insights", new JSONArray()
                            .put("המיפוי תלוי באישור טיסה שעוד לא התקבל")
                            .put("חישובי הכמויות מחכים ל-orthophoto"))
                    .put("actions", new JSONArray().put(new JSONObject().put("text", "לתאם אישור טיסה עד יום חמישי").put("owner", "דנה")))
                    .put("decisions", new JSONArray().put("הטיסה תתבצע ביום ראשון בבוקר"))
                    .put("questions", new JSONArray().put("האם ממפים גם את החלק הצפוני של האתר?"))
                    .put("claims", new JSONArray().put(new JSONObject()
                            .put("claim", "זמן הטיסה של ה-Matrice 4E הוא שעתיים רצוף.").put("note", "")));
        }

        @Override
        public Gemini.FactResult factCheck(List<String> claims) {
            Gemini.FactResult r = new Gemini.FactResult();
            Meeting.Check c = new Meeting.Check();
            c.claim = claims.get(0);
            c.verdict = "incorrect";
            c.correction = "זמן הטיסה המרבי של ה-Matrice 4E הוא כ-49 דקות.";
            c.explanation = "לפי המפרט של היצרן, סוללה אחת מספיקה לפחות משעה של טיסה.";
            r.checks.add(c);
            Meeting.Source s = new Meeting.Source();
            s.title = "enterprise.dji.com";
            s.uri = "https://enterprise.dji.com/matrice-4-series/specs";
            r.sources.add(s);
            return r;
        }

        @Override
        public Meeting.Summary summarize(String transcript) {
            Meeting.Summary s = new Meeting.Summary();
            s.title = TITLE;
            s.text = "הצוות סיכם לבצע טיסת מיפוי של האתר ביום ראשון בבוקר עם ה-Matrice 4E. דנה אחראית על אישור הטיסה, וחישובי הכמויות ייעשו אחרי הפקת ה-orthophoto.";
            s.keyPoints.add("טיסת המיפוי נקבעה ליום ראשון בבוקר");
            s.keyPoints.add("נדרשות לפחות שתי סוללות לכיסוי כל השטח");
            s.decisions.add("הטיסה תתבצע ביום ראשון בבוקר");
            Meeting.Action a = new Meeting.Action();
            a.text = "לתאם אישור טיסה עד יום חמישי";
            a.owner = "דנה";
            s.actions.add(a);
            s.questions.add("האם ממפים גם את החלק הצפוני?");
            return s;
        }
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

    private static boolean shown(Activity a, int id) {
        View v = a.findViewById(id);
        return v != null && v.getVisibility() == View.VISIBLE;
    }

    private static String textOf(View parent, int id) {
        return String.valueOf(((TextView) parent.findViewById(id)).getText());
    }

    private static boolean await(java.util.concurrent.Callable<Boolean> c, long ms) throws Exception {
        return LiveProtocolTest.await(c, ms);
    }

    @Test
    public void aWholeMeetingFromRecordToSavedSummary() throws Exception {
        final Context app = StudioTest.context().getApplicationContext();
        assertEquals("nothing is being recorded", LiveSession.IDLE, LiveSession.state);
        final int oldSeconds = Prefs.segmentSeconds(app);
        final boolean oldInsights = Prefs.insights(app), oldFacts = Prefs.factCheck(app), oldSearch = Prefs.search(app),
                oldSummary = Prefs.autoSummary(app), oldAudio = Prefs.saveAudio(app);
        final Activity[] opened = new Activity[1];
        final String[] meetingId = new String[1];
        final Application.ActivityLifecycleCallbacks watch = new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity activity, Bundle state) {
                if (activity instanceof MeetingActivity) opened[0] = activity;
            }

            @Override
            public void onActivityStarted(Activity activity) {
            }

            @Override
            public void onActivityResumed(Activity activity) {
            }

            @Override
            public void onActivityPaused(Activity activity) {
            }

            @Override
            public void onActivityStopped(Activity activity) {
            }

            @Override
            public void onActivitySaveInstanceState(Activity activity, Bundle out) {
            }

            @Override
            public void onActivityDestroyed(Activity activity) {
            }
        };
        final FakeLive server = new FakeLive();
        Activity launched = null;
        try {
            server.script = SCRIPT;
            Prefs.put(app, "segment_seconds", 60);
            RecordingService.testFullSeconds = 10;
            Prefs.put(app, "insights", true);
            Prefs.put(app, "fact_check", true);
            Prefs.put(app, "search", true);
            Prefs.put(app, "auto_summary", true);
            Prefs.put(app, "save_audio", true);
            Analyzer.testBackend = BACKEND;
            RecordingService.testUrl = server.url();
            ((Application) app).registerActivityLifecycleCallbacks(watch);
            launched = StudioTest.launch(MainActivity.class);
            final Activity a = launched;
            final View root = a.findViewById(R.id.root);

            // start
            onMain(() -> RecordingService.send(a, RecordingService.ACTION_START));
            assertTrue("recording", await(() -> LiveSession.state == LiveSession.RECORDING, 8000));
            meetingId[0] = LiveSession.meeting.id;
            assertTrue(await(() -> a.getString(R.string.status_recording).equals(textOf(root, R.id.live_status)), 2000));
            assertEquals(a.getString(R.string.action_stop), textOf(root, R.id.live_action_text));
            assertTrue("pause is offered", shown(a, R.id.live_pause));

            // the first words: interim, then final, drawn on the screen
            assertTrue("words while speaking", await(() -> !LiveSession.interim.isEmpty(), 5000));
            assertTrue("a final utterance", await(() -> LiveSession.meeting != null && !LiveSession.meeting.utterances.isEmpty(), 5000));
            final LinearLayout transcript = a.findViewById(R.id.live_transcript);
            assertTrue("the transcript is drawn", await(() -> transcript.getChildCount() >= 2 && shown(a, R.id.live_transcript_scroll), 3000));
            assertTrue("the clock runs", !a.getString(R.string.timer_zero).equals(textOf(root, R.id.live_timer)));

            // pause and resume
            onMain(() -> RecordingService.send(a, RecordingService.ACTION_PAUSE));
            assertTrue("paused", await(() -> LiveSession.state == LiveSession.PAUSED, 3000));
            Thread.sleep(400);
            final long pausedAt = LiveSession.recordedMs;
            Thread.sleep(900);
            assertTrue("the clock stands still while paused", LiveSession.recordedMs - pausedAt < 150);
            assertEquals(a.getString(R.string.status_paused), textOf(root, R.id.live_status));
            onMain(() -> RecordingService.send(a, RecordingService.ACTION_RESUME));
            assertTrue("recording again", await(() -> LiveSession.state == LiveSession.RECORDING, 8000));

            // the first part is analyzed and fact checked while the meeting goes on
            assertTrue("the first part is analyzed and checked", await(() -> {
                Meeting m = LiveSession.meeting;
                return m != null && !m.segments.isEmpty() && m.segments.get(0).state == Meeting.DONE
                        && m.segments.get(0).checkState == Meeting.DONE;
            }, 25000));
            assertEquals("incorrect", LiveSession.meeting.segments.get(0).checks.get(0).verdict);
            assertEquals(1, LiveSession.meeting.segments.get(0).sources.size());
            Thread.sleep(LOOK_MS); // the live transcript

            View tab = a.findViewById(R.id.live_tab_insights);
            if (tab != null) StudioTest.click(tab);
            final LinearLayout cards = a.findViewById(R.id.live_insights);
            assertTrue("the insight card is drawn", await(() -> cards.getChildCount() >= 1 && shown(a, R.id.live_insights_pane)
                    && PART.equals(textOf(cards.getChildAt(cards.getChildCount() - 1), R.id.seg_title)), 4000));
            Thread.sleep(LOOK_MS); // the live insights

            // end the meeting
            onMain(() -> RecordingService.send(a, RecordingService.ACTION_STOP));
            assertTrue("ended", await(() -> LiveSession.state == LiveSession.IDLE, 40000));
            assertTrue("the saved meeting opens by itself", await(
                    () -> opened[0] != null && opened[0].findViewById(R.id.insights_list) != null, 8000));
            final Activity d = opened[0];
            final Meeting[] holder = new Meeting[1];
            onMain(() -> holder[0] = Store.get(app, meetingId[0]));
            final Meeting saved = holder[0];
            assertNotNull("saved", saved);
            assertTrue("utterances: " + saved.utterances.size(), saved.utterances.size() >= 5);
            assertTrue("parts: " + saved.segments.size(), saved.segments.size() >= 1);
            for (Meeting.Seg s : saved.segments) {
                assertTrue("part " + s.index + " is analyzed", s.state == Meeting.DONE || s.raw.length() < 20);
            }
            assertNotNull("a summary was written", saved.summary);
            assertEquals("the summary names the meeting", TITLE, saved.title);
            assertTrue("duration " + saved.durationMs, saved.durationMs > 8000 && saved.durationMs < 90000);
            assertTrue("the audio was kept", saved.hasAudio);
            assertTrue("audio file of " + Store.audioFile(app, saved.id).length() + " bytes", Store.audioFile(app, saved.id).length() > 5000);
            assertTrue("the audio can be played", await(() -> shown(d, R.id.meeting_player), 8000));
            assertEquals(TITLE, textOf(d.findViewById(R.id.root), R.id.meeting_title));
            assertTrue("the summary is shown", shown(d, R.id.summary_body));
            Store.flush();
            assertTrue("on disk", Store.file(app, saved.id).length() > 500);
            Thread.sleep(LOOK_MS); // the saved meeting: summary

            StudioTest.click(d.findViewById(R.id.meeting_tab_insights));
            assertTrue(await(() -> shown(d, R.id.pane_insights), 3000));
            Thread.sleep(LOOK_MS); // the saved meeting: insights

            // back to the list
            StudioTest.finish(d);
            opened[0] = null;
            final ViewGroup nav = a.findViewById(R.id.nav);
            StudioTest.click(nav.getChildAt(1));
            final LinearLayout list = a.findViewById(R.id.meetings_list);
            assertTrue("the meeting is in the list", await(() -> shown(a, R.id.meetings_list) && list.getChildCount() >= 1, 6000));
            Thread.sleep(LOOK_MS * 6 / 10); // the list
        } finally {
            RecordingService.testUrl = null;
            RecordingService.testFullSeconds = 0;
            Analyzer.testBackend = null;
            ((Application) app).unregisterActivityLifecycleCallbacks(watch);
            final String liveId = LiveSession.meeting == null ? null : LiveSession.meeting.id;
            onMain(() -> app.stopService(new Intent(app, RecordingService.class)));
            server.close();
            Prefs.put(app, "segment_seconds", oldSeconds);
            Prefs.put(app, "insights", oldInsights);
            Prefs.put(app, "fact_check", oldFacts);
            Prefs.put(app, "search", oldSearch);
            Prefs.put(app, "auto_summary", oldSummary);
            Prefs.put(app, "save_audio", oldAudio);
            Thread.sleep(300);
            onMain(() -> {
                if (meetingId[0] != null) Store.delete(app, meetingId[0]);
                if (liveId != null) Store.delete(app, liveId);
            });
            Store.flush();
            if (opened[0] != null) StudioTest.finish(opened[0]);
            if (launched != null) StudioTest.finish(launched);
        }
    }
}
