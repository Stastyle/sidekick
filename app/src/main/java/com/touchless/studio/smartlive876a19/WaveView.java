package com.touchless.studio.smartlive876a19;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import com.touchless.studio.smartlive876a19.kit.Brand;

import java.util.Arrays;

/** The microphone level as moving bars in the brand gradient. Time runs left to right in every language. */
public class WaveView extends View {
    private static final int BARS = 28;

    private final float[] levels = new float[BARS];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private int head;
    private boolean active;

    public WaveView(Context context) {
        this(context, null);
    }

    public WaveView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        paint.setColor(context.getColor(R.color.primary));
    }

    /** A new level, 0 to 1; the bars move one step to the left. */
    public void push(float level) {
        float previous = levels[(head + BARS - 1) % BARS];
        // rise at once, fall softly
        levels[head] = Math.max(0f, Math.min(1f, level > previous ? level : previous * 0.6f + level * 0.4f));
        head = (head + 1) % BARS;
        invalidate();
    }

    public void setActive(boolean on) {
        if (active == on) return;
        active = on;
        if (!on) Arrays.fill(levels, 0f);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        if (w > 0) paint.setShader(new LinearGradient(0, 0, w, 0, Brand.colors(getContext()), null, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float slot = w / BARS;
        float bar = Math.min(slot * 0.56f, 6 * density);
        float min = 4 * density;
        paint.setAlpha(active ? 255 : 80);
        for (int i = 0; i < BARS; i++) {
            float v = levels[(head + i) % BARS];
            float height = Math.max(min, v * h);
            float cx = slot * (i + 0.5f);
            rect.set(cx - bar / 2, (h - height) / 2, cx + bar / 2, (h + height) / 2);
            canvas.drawRoundRect(rect, bar / 2, bar / 2, paint);
        }
    }
}
