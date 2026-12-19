package com.touchless.studio.smartlive876a19.kit;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.TextView;

import com.touchless.studio.smartlive876a19.R;

/** Brand touches: gradient text and a breathing pulse. */
public final class Brand {
    private Brand() {}

    /** The kit's brand colors, start to end. */
    public static int[] colors(Context c) {
        int mid = c.getResources().getIdentifier("hero_mid", "color", c.getPackageName());
        return mid != 0 ? new int[] {c.getColor(R.color.hero_start), c.getColor(mid), c.getColor(R.color.hero_end)}
                : new int[] {c.getColor(R.color.hero_start), c.getColor(R.color.hero_end)};
    }

    /** Paints {@code t}'s text with the brand gradient, across the text's own width. */
    public static void gradientText(TextView t) {
        int[] colors = colors(t.getContext());
        t.addOnLayoutChangeListener((v, l, top, r, b, ol, ot, or, ob) -> {
            float w = Math.max(1f, t.getPaint().measureText(t.getText().toString()));
            t.getPaint().setShader(new LinearGradient(0, 0, w, 0, colors, null, Shader.TileMode.CLAMP));
            t.invalidate();
        });
        t.requestLayout();
    }

    /** A slow breathing pulse (scale 0.94 to 1.06, 1.8 s each way) for the one key control; cancel the result to stop it. */
    public static ValueAnimator pulse(View v) {
        ObjectAnimator a = ObjectAnimator.ofPropertyValuesHolder(v,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 0.94f, 1.06f), PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.94f, 1.06f));
        a.setDuration(1800);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.setRepeatMode(ValueAnimator.REVERSE);
        a.setInterpolator(new AccelerateDecelerateInterpolator());
        a.start();
        return a;
    }
}
