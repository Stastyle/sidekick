package com.touchless.studio.smartlive876a19;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Locale;

/** The owner's settings. */
final class Prefs {
    static final String DEFAULT_LIVE_MODEL = "gemini-3.5-transcribe-live";
    static final String DEFAULT_ANALYSIS_MODEL = "gemini-3.5-flash-lite";

    private Prefs() {}

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static String apiKey(Context c) {
        return KeyVault.get(c);
    }

    static void setApiKey(Context c, String key) {
        KeyVault.save(c, key);
    }

    /** A model id as the API wants it: without the models/ prefix, never empty. */
    static String cleanModel(String value, String fallback) {
        String v = value == null ? "" : value.trim();
        if (v.startsWith("models/")) v = v.substring(7);
        return v.isEmpty() ? fallback : v;
    }

    static String liveModel(Context c) {
        return cleanModel(p(c).getString("live_model", ""), DEFAULT_LIVE_MODEL);
    }

    static String analysisModel(Context c) {
        return cleanModel(p(c).getString("analysis_model", ""), DEFAULT_ANALYSIS_MODEL);
    }

    /** auto, he, en or both. */
    static String language(Context c) {
        return p(c).getString("language", "auto");
    }

    /** The language hints for the transcription; none means automatic detection. */
    static String[] languageCodes(String language) {
        if ("he".equals(language)) return new String[] {"he-IL"};
        if ("en".equals(language)) return new String[] {"en-US"};
        if ("both".equals(language)) return new String[] {"he-IL", "en-US"};
        return new String[0];
    }

    static boolean smartMode(Context c) {
        return p(c).getBoolean("smart_mode", false);
    }

    static String vocabulary(Context c) {
        return p(c).getString("vocabulary", "");
    }

    /** Names and terms, one per comma, semicolon or line. */
    static ArrayList<String> vocabularyList(String raw) {
        ArrayList<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String part : raw.split("[,;\n]+")) {
            String t = part.trim();
            if (!t.isEmpty() && !out.contains(t) && out.size() < 300) out.add(t);
        }
        return out;
    }

    static int segmentSeconds(Context c) {
        return p(c).getInt("segment_seconds", 60);
    }

    static boolean insights(Context c) {
        return p(c).getBoolean("insights", true);
    }

    static boolean factCheck(Context c) {
        return p(c).getBoolean("fact_check", true);
    }

    static boolean search(Context c) {
        return p(c).getBoolean("search", true);
    }

    static boolean autoSummary(Context c) {
        return p(c).getBoolean("auto_summary", true);
    }

    static boolean saveAudio(Context c) {
        return p(c).getBoolean("save_audio", true);
    }

    static boolean keepScreenOn(Context c) {
        return p(c).getBoolean("keep_screen_on", true);
    }

    /** he, en or auto (the language that was spoken). A Hebrew phone starts with Hebrew. */
    static String outputLanguage(Context c) {
        String v = p(c).getString("output_language", "");
        if (!v.isEmpty()) return v;
        String l = Locale.getDefault().getLanguage();
        return ("iw".equals(l) || "he".equals(l)) ? "he" : "auto";
    }

    /** The output language in words, for a prompt. */
    static String outputLanguageName(Context c) {
        String v = outputLanguage(c);
        return "he".equals(v) ? "Hebrew" : "en".equals(v) ? "English" : "the main language spoken in the meeting";
    }

    static void put(Context c, String key, String value) {
        p(c).edit().putString(key, value).apply();
    }

    static void put(Context c, String key, boolean value) {
        p(c).edit().putBoolean(key, value).apply();
    }

    static void put(Context c, String key, int value) {
        p(c).edit().putInt(key, value).apply();
    }

    static String raw(Context c, String key) {
        return p(c).getString(key, "");
    }
}
