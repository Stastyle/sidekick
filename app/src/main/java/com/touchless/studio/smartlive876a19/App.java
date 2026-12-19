package com.touchless.studio.smartlive876a19;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;

/**
 * App-wide setup.
 *
 * Segmented controls: the rounded outer corners are drawn by shape drawables, which do not
 * mirror by themselves. In a right-to-left language the first segment sits on the right, so
 * the two outer backgrounds are swapped here, once per screen, for every segmented control.
 */
public class App extends Application implements Application.ActivityLifecycleCallbacks {

    private static final int[] SEGMENTED = {
            R.id.live_tabs, R.id.set_mode, R.id.set_segment, R.id.set_out_lang, R.id.meeting_tabs
    };

    @Override
    public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(this);
    }

    /** Swaps the outer segment backgrounds of one control when the layout is right-to-left. */
    static void mirrorSegments(View group, boolean rtl) {
        if (!rtl || !(group instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) group;
        int n = g.getChildCount();
        if (n < 2) return;
        g.getChildAt(0).setBackgroundResource(R.drawable.kit_segment_end);
        g.getChildAt(n - 1).setBackgroundResource(R.drawable.kit_segment_start);
    }

    @Override
    public void onActivityStarted(Activity a) {
        boolean rtl = a.getResources().getConfiguration().getLayoutDirection()
                == View.LAYOUT_DIRECTION_RTL;
        if (!rtl) return;
        for (int id : SEGMENTED) mirrorSegments(a.findViewById(id), true);
    }

    @Override public void onActivityCreated(Activity a, Bundle state) { }
    @Override public void onActivityResumed(Activity a) { }
    @Override public void onActivityPaused(Activity a) { }
    @Override public void onActivityStopped(Activity a) { }
    @Override public void onActivitySaveInstanceState(Activity a, Bundle out) { }
    @Override public void onActivityDestroyed(Activity a) { }
}
