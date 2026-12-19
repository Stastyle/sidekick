package com.touchless.studio.smartlive876a19.kit;

import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/** Press feedback for a tappable view: it sinks a little while touched; {@link #tick} adds a light vibration. */
public final class Press {
    private Press() {}

    public static void apply(View v) {
        v.setOnTouchListener((view, e) -> {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
            else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
                view.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
            return false;
        });
    }

    public static void tick(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
    }
}
