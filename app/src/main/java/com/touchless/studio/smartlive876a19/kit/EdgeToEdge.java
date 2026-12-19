package com.touchless.studio.smartlive876a19.kit;

import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

/** Content goes edge to edge; this keeps it clear of the status bar, the navigation bar and the camera cutout. */
@SuppressWarnings("deprecation") // the inset getters it uses on older Android work on every supported version
public final class EdgeToEdge {
    private EdgeToEdge() {}

    public static void apply(View root) {
        final int l = root.getPaddingLeft(), t = root.getPaddingTop(), r = root.getPaddingRight(), b = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottom, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                top = i.top; bottom = i.bottom; left = i.left; right = i.right;
            } else {
                top = insets.getSystemWindowInsetTop(); bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft(); right = insets.getSystemWindowInsetRight();
            }
            v.setPadding(l + left, t + top, r + right, b + bottom);
            return insets;
        });
        root.requestApplyInsets();
    }
}
