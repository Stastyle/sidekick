package com.touchless.studio.smartlive876a19.kit;

import android.view.ViewGroup;

import com.touchless.studio.smartlive876a19.R;

/** Grouped lists: rows touch with a small gap and only the group's outer corners are round. */
public final class ListGroups {
    private ListGroups() {}

    /** Gives every child of {@code group} its row shape (first, middle, last or single). */
    public static void apply(ViewGroup group) {
        int n = group.getChildCount();
        for (int i = 0; i < n; i++) group.getChildAt(i).setBackgroundResource(backgroundFor(i, n));
    }

    /** The row background for position {@code index} of {@code count} (for adapters). */
    public static int backgroundFor(int index, int count) {
        if (count <= 1) return R.drawable.kit_list_single;
        if (index == 0) return R.drawable.kit_list_first;
        if (index == count - 1) return R.drawable.kit_list_last;
        return R.drawable.kit_list_middle;
    }
}
