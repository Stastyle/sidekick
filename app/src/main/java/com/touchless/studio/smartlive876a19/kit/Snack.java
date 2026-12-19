package com.touchless.studio.smartlive876a19.kit;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.touchless.studio.smartlive876a19.R;

/**
 * A short message at the bottom of the screen, with an optional action such as "Undo". It hides by itself after 4 s.
 * It sits above the screen's bottom navigation (a bar wired with NavBar.bind), never over it.
 */
@SuppressWarnings("deprecation") // getSystemWindowInsetBottom: the bottom bar's height on every supported version
public final class Snack {
    private Snack() {}

    public static void show(Activity a, CharSequence text) {
        show(a, text, null, null);
    }

    public static void show(Activity a, CharSequence text, CharSequence action, Runnable onAction) {
        final ViewGroup root = a.findViewById(android.R.id.content);
        final LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundResource(R.drawable.kit_snack);
        bar.setPaddingRelative(dp(a, 16), dp(a, 4), dp(a, 4), dp(a, 4));
        bar.setMinimumHeight(dp(a, 52));
        bar.setElevation(dp(a, 6));
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextSize(15);
        t.setTextColor(a.getColor(R.color.inverse_on_surface));
        bar.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (action != null) {
            Button b = new Button(a, null, 0, R.style.Button_Text);
            b.setText(action);
            b.setTextColor(a.getColor(R.color.inverse_primary));
            b.setOnClickListener(v -> {
                hide(root, bar);
                if (onAction != null) onAction.run();
            });
            bar.addView(b);
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        int m = dp(a, 12), bottom = root.getRootWindowInsets() == null ? 0 : root.getRootWindowInsets().getSystemWindowInsetBottom();
        View nav = root.findViewWithTag(NavBar.TAG);
        if (nav != null && nav.isShown()) {
            int[] r = new int[2], n = new int[2];
            root.getLocationInWindow(r);
            nav.getLocationInWindow(n);
            bottom = Math.max(0, root.getHeight() - (n[1] - r[1]));
        }
        lp.setMargins(m, m, m, m + bottom);
        root.addView(bar, lp);
        bar.setAlpha(0f);
        bar.setTranslationY(dp(a, 64));
        bar.animate().alpha(1f).translationY(0f).setDuration(250).start();
        bar.postDelayed(() -> hide(root, bar), 4000);
    }

    private static void hide(ViewGroup root, LinearLayout bar) {
        if (bar.getParent() == null) return;
        bar.animate().alpha(0f).translationY(bar.getHeight()).setDuration(200).withEndAction(() -> root.removeView(bar)).start();
    }

    static int dp(Activity a, int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }
}
