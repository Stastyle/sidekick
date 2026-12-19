package com.touchless.studio.smartlive876a19;

import static org.junit.Assert.assertEquals;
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
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.Assume;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** The screens, opened for real on this phone. */
public class UiTest {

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

    @Test
    public void liveScreenStartsReadyAndTheThreePagesOpen() throws Exception {
        final Activity a = StudioTest.launch(MainActivity.class);
        try {
            assertTrue(a.findViewById(R.id.live_action).isEnabled());
            assertEquals(a.getString(R.string.action_start), textOf(a.findViewById(R.id.root), R.id.live_action_text));
            assertEquals(a.getString(R.string.status_ready), textOf(a.findViewById(R.id.root), R.id.live_status));
            assertTrue("empty state", shown(a, R.id.live_empty));
            assertEquals(View.GONE, a.findViewById(R.id.live_pause).getVisibility());

            final ViewGroup nav = a.findViewById(R.id.nav);
            assertEquals(3, nav.getChildCount());
            StudioTest.click(nav.getChildAt(1));
            assertTrue("meetings page", LiveProtocolTest.await(() -> shown(a, R.id.page_meetings) && !shown(a, R.id.page_live), 3000));
            assertTrue("the list or its empty state appears", LiveProtocolTest.await(
                    () -> shown(a, R.id.meetings_empty) || shown(a, R.id.meetings_list), 5000));

            StudioTest.click(nav.getChildAt(2));
            assertTrue("settings page", LiveProtocolTest.await(() -> shown(a, R.id.page_settings), 3000));
            assertEquals(Prefs.liveModel(a), ((EditText) a.findViewById(R.id.set_live_model)).getText().toString());
            assertEquals(Prefs.analysisModel(a), ((EditText) a.findViewById(R.id.set_analysis_model)).getText().toString());
            // The version this build was given, in the form 1.xx.yy.
            String version = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName;
            assertTrue("version " + version, version.length() == 7 && version.startsWith("1.") && version.charAt(4) == '.');
            assertTrue(textOf(a.findViewById(R.id.root), R.id.set_version).contains(version));

            StudioTest.click(nav.getChildAt(0));
            assertTrue("back to live", LiveProtocolTest.await(() -> shown(a, R.id.page_live), 3000));
        } finally {
            StudioTest.finish(a);
        }
    }

    @Test
    public void startWithoutAKeyLeadsToTheKeyField() throws Exception {
        Assume.assumeTrue("only on a phone without a saved key", Prefs.apiKey(StudioTest.context()).isEmpty());
        final Activity a = StudioTest.launch(MainActivity.class);
        try {
            assertTrue("the banner asks for a key", shown(a, R.id.live_banner));
            assertEquals(a.getString(R.string.banner_key_title), textOf(a.findViewById(R.id.root), R.id.live_banner_title));
            StudioTest.click(a.findViewById(R.id.live_action));
            assertTrue("settings open", LiveProtocolTest.await(() -> shown(a, R.id.page_settings), 3000));
            assertTrue("the key field has the focus", LiveProtocolTest.await(() -> a.findViewById(R.id.set_key).hasFocus(), 3000));
            assertEquals("nothing started recording", LiveSession.IDLE, LiveSession.state);
        } finally {
            StudioTest.finish(a);
        }
    }

    @Test
    public void aSavedMeetingOpensWithSummaryInsightsAndTranscript() throws Exception {
        final Context app = StudioTest.context().getApplicationContext();
        final Meeting m = LogicTest.sample();
        m.id = "test-" + System.currentTimeMillis();
        onMain(() -> Store.save(app, m));
        Store.flush();
        assertTrue("written to disk", Store.file(app, m.id).length() > 100);

        final Activity[] opened = new Activity[1];
        Application.ActivityLifecycleCallbacks watch = new Application.ActivityLifecycleCallbacks() {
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
        ((Application) app).registerActivityLifecycleCallbacks(watch);
        final Activity main = StudioTest.launch(MainActivity.class);
        try {
            onMain(() -> main.startActivity(new Intent(main, MeetingActivity.class).putExtra(MeetingActivity.EXTRA_ID, m.id)));
            assertTrue("the meeting screen opened", LiveProtocolTest.await(
                    () -> opened[0] != null && opened[0].findViewById(R.id.insights_list) != null, 6000));
            final Activity d = opened[0];
            final View root = d.findViewById(R.id.root);
            assertTrue(LiveProtocolTest.await(() -> "Site survey planning".equals(textOf(root, R.id.meeting_title)), 3000));
            assertTrue("the summary is shown first", shown(d, R.id.summary_body) && !shown(d, R.id.summary_state));
            assertTrue(textOf(root, R.id.meeting_stat_time).equals("02:05"));

            StudioTest.click(d.findViewById(R.id.meeting_tab_insights));
            assertTrue(LiveProtocolTest.await(() -> shown(d, R.id.pane_insights) && !shown(d, R.id.pane_summary), 3000));
            final LinearLayout cards = d.findViewById(R.id.insights_list);
            assertEquals(2, cards.getChildCount());
            assertEquals("Drone survey", textOf(cards.getChildAt(0), R.id.seg_title));
            assertEquals("00:01 – 00:20", textOf(cards.getChildAt(0), R.id.seg_time));
            LinearLayout body = cards.getChildAt(0).findViewById(R.id.seg_body);
            assertTrue("insights, actions and the fact check are drawn: " + body.getChildCount(), body.getChildCount() >= 7);

            StudioTest.click(d.findViewById(R.id.meeting_tab_transcript));
            assertTrue(LiveProtocolTest.await(() -> shown(d, R.id.pane_transcript), 3000));
            final LinearLayout blocks = d.findViewById(R.id.transcript_list);
            assertEquals("two parts and the words after them", 3, blocks.getChildCount());
            assertTrue(textOf(blocks.getChildAt(0), R.id.para_text).contains("Matrice 4E"));
            StudioTest.click(d.findViewById(R.id.chip_raw));
            assertTrue("the text as it was heard", LiveProtocolTest.await(
                    () -> textOf(blocks.getChildAt(0), R.id.para_text).contains("matrix four E"), 3000));
        } finally {
            ((Application) app).unregisterActivityLifecycleCallbacks(watch);
            onMain(() -> Store.delete(app, m.id));
            Store.flush();
            if (opened[0] != null) StudioTest.finish(opened[0]);
            StudioTest.finish(main);
        }
    }
}
