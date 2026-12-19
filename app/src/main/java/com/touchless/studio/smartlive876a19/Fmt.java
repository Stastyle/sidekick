package com.touchless.studio.smartlive876a19;

import android.content.Context;
import android.text.format.DateUtils;

import java.util.Locale;

/** Small formatting helpers: clock times and dates. */
final class Fmt {
    private Fmt() {}

    /** 83000 gives 01:23; above an hour 1:02:03. */
    static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, sec) : String.format(Locale.US, "%02d:%02d", m, sec);
    }

    static String dateTime(Context c, long millis) {
        return DateUtils.formatDateTime(c, millis,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_MONTH);
    }

    static String clip(String text, int max) {
        String t = text == null ? "" : text.trim();
        return t.length() <= max ? t : t.substring(0, max).trim() + "…";
    }
}
