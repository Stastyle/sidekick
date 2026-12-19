package com.touchless.studio.smartlive876a19.kit;

import android.view.View;
import android.view.ViewGroup;

/** Bottom navigation (style NavBar): each child is a destination (NavItem); the selected one shows its indicator. */
public final class NavBar {
    private NavBar() {}

    /** The bar's tag once bound: Snack finds it to sit above it. */
    public static final String TAG = "kit_nav_bar";

    public interface Listener {
        void onSelect(int index);
    }

    public static void bind(ViewGroup bar, int selected, Listener listener) {
        bar.setTag(TAG);
        for (int i = 0; i < bar.getChildCount(); i++) {
            final int index = i;
            View item = bar.getChildAt(i);
            item.setOnClickListener(v -> {
                select(bar, index);
                if (listener != null) listener.onSelect(index);
            });
        }
        select(bar, selected);
    }

    public static void select(ViewGroup bar, int index) {
        for (int i = 0; i < bar.getChildCount(); i++) bar.getChildAt(i).setSelected(i == index);
    }
}
