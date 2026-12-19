package com.touchless.studio.smartlive876a19;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import org.junit.Assume;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The other two shapes of the screen: turned on its side, and wide (an unfolded phone or a tablet).
 * The wide layout is chosen by telling the screen's resources it is 720dp wide before it is built, so
 * this checks that the wide layout builds and works, not how it looks at its real size.
 */
public class WideLayoutTest {
    private static final long LOOK_MS = 8000;

    /** Remembers the main screen that was built last and the one in front. */
    private static class Watch implements Application.ActivityLifecycleCallbacks {
        volatile Activity last, front;

        @Override
        public void onActivityCreated(Activity a, Bundle state) {
            if (a instanceof MainActivity) last = a;
        }

        @Override
        public void onActivityStarted(Activity a) {
        }

        @Override
        public void onActivityResumed(Activity a) {
            if (a instanceof MainActivity) front = a;
        }

        @Override
        public void onActivityPaused(Activity a) {
        }

        @Override
        public void onActivityStopped(Activity a) {
        }

        @Override
        public void onActivitySaveInstanceState(Activity a, Bundle out) {
        }

        @Override
        public void onActivityDestroyed(Activity a) {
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

    private static boolean shown(Activity a, int id) {
        View v = a.findViewById(id);
        return v != null && v.getVisibility() == View.VISIBLE;
    }

    /** The live screen is ready and the three pages open one after the other. */
    private static void pagesOpen(final Activity a) throws Exception {
        assertTrue(a.findViewById(R.id.live_action).isEnabled());
        assertTrue("the clock", shown(a, R.id.live_timer));
        assertTrue("the transcript pane", shown(a, R.id.live_transcript_pane));
        final ViewGroup nav = a.findViewById(R.id.nav);
        assertEquals(3, nav.getChildCount());
        StudioTest.click(nav.getChildAt(1));
        assertTrue("meetings page", LiveProtocolTest.await(() -> shown(a, R.id.page_meetings) && !shown(a, R.id.page_live), 3000));
        assertTrue("the list or its empty state appears", LiveProtocolTest.await(
                () -> shown(a, R.id.meetings_empty) || shown(a, R.id.meetings_list), 5000));
        StudioTest.click(nav.getChildAt(2));
        assertTrue("settings page", LiveProtocolTest.await(() -> shown(a, R.id.page_settings), 3000));
        assertNotNull(a.findViewById(R.id.set_key));
        StudioTest.click(nav.getChildAt(0));
        assertTrue("back to live", LiveProtocolTest.await(() -> shown(a, R.id.page_live), 3000));
    }

    @Test
    public void turnedOnItsSideTheScreensStillOpen() throws Exception {
        final Application app = (Application) StudioTest.context().getApplicationContext();
        final Watch watch = new Watch();
        app.registerActivityLifecycleCallbacks(watch);
        final Activity first = StudioTest.launch(MainActivity.class);
        try {
            onMain(() -> first.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            boolean turned = LiveProtocolTest.await(() -> {
                Activity a = watch.front;
                return a != null && a != first && !a.isDestroyed()
                        && a.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
            }, 6000);
            Assume.assumeTrue("this screen does not turn on its side", turned);
            final Activity a = watch.front;
            Thread.sleep(500);
            View root = a.findViewById(R.id.root);
            assertTrue("wider than tall: " + root.getWidth() + "x" + root.getHeight(), root.getWidth() > root.getHeight());
            pagesOpen(a);
            Thread.sleep(LOOK_MS); // the live screen on its side
        } finally {
            app.unregisterActivityLifecycleCallbacks(watch);
            Activity now = watch.last;
            if (now != null && !now.isDestroyed()) StudioTest.finish(now);
            if (first != now && !first.isDestroyed()) StudioTest.finish(first);
        }
    }

    @Test
    public void onAWideScreenBothPanesShowAndThereAreNoTabs() throws Exception {
        final Context ctx = StudioTest.context().getApplicationContext();
        final Application app = (Application) ctx;
        final Resources[] changed = new Resources[1];
        final Configuration[] before = new Configuration[1];
        final Watch watch = new Watch() {
            @Override
            public void onActivityPreCreated(Activity a, Bundle state) {
                if (!(a instanceof MainActivity) || changed[0] != null) return;
                Resources r = a.getResources();
                before[0] = new Configuration(r.getConfiguration());
                Configuration wide = new Configuration(before[0]);
                wide.smallestScreenWidthDp = 720;
                wide.screenWidthDp = 720;
                r.updateConfiguration(wide, r.getDisplayMetrics());
                changed[0] = r;
            }
        };
        final Meeting m = LogicTest.sample();
        m.id = "test-wide-" + System.currentTimeMillis();
        onMain(() -> Store.save(ctx, m));
        Store.flush();
        app.registerActivityLifecycleCallbacks(watch);
        Activity launched = null;
        try {
            launched = StudioTest.launch(MainActivity.class);
            final Activity a = launched;
            assertNotNull("the wide layout was asked for", changed[0]);
            assertEquals("two columns of meetings", 2, a.getResources().getInteger(R.integer.meeting_columns));
            assertNull("no tabs on a wide screen", a.findViewById(R.id.live_tabs));
            assertNotNull("the insight counter", a.findViewById(R.id.live_count_insights));
            assertTrue("transcript and insights side by side",
                    shown(a, R.id.live_transcript_pane) && shown(a, R.id.live_insights_pane));
            pagesOpen(a);

            final ViewGroup nav = a.findViewById(R.id.nav);
            StudioTest.click(nav.getChildAt(1));
            final LinearLayout list = a.findViewById(R.id.meetings_list);
            assertTrue("the meetings are laid out in rows of two", LiveProtocolTest.await(() -> shown(a, R.id.meetings_list)
                    && list.getChildCount() >= 1 && list.getChildAt(0) instanceof LinearLayout
                    && ((ViewGroup) list.getChildAt(0)).getChildCount() == 2, 6000));
        } finally {
            app.unregisterActivityLifecycleCallbacks(watch);
            if (launched != null) StudioTest.finish(launched);
            if (changed[0] != null) {
                onMain(() -> changed[0].updateConfiguration(before[0], changed[0].getDisplayMetrics()));
            }
            onMain(() -> Store.delete(ctx, m.id));
            Store.flush();
        }
    }
}
