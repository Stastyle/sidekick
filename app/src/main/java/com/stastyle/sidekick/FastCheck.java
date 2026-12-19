package com.stastyle.sidekick;

import java.util.Locale;

/**
 * The cheap local part of the quick fact check of fast segments: whether a part is worth a request at all,
 * the end of the earlier text that goes with it, and how long to wait after Gemini refused one.
 */
final class FastCheck {
    /** Fewer words than this are never a checkable statement. */
    static final int MIN_WORDS = 4;
    /** A part this long is sent even without a sign of a fact; the model may answer with nothing. */
    static final int ALWAYS_WORDS = 20;
    /** About the last two or three sentences said before the part. */
    static final int EARLIER_CHARS = 300;
    static final long FIRST_BACKOFF_MS = 5000;
    static final long MAX_BACKOFF_MS = 60000;

    private static final String[] CUES_EN = {
            "hundred", "thousand", "million", "billion", "trillion", "percent", "half", "twice", "double", "dozen",
            "first", "largest", "biggest", "smallest", "highest", "lowest", "fastest", "oldest", "newest", "most ", "least ",
            "founded", "invented", "discovered", "born", "died", "built", "launched", "released", "capital", "population",
            "according", "since", "century", "record", "costs", "price", " is the ", " was the ", " are the ", " were the ",
            "january", "february", "march", "april", " may ", "june", "july", "august", "september", "october", "november", "december",
    };

    private static final String[] CUES_HE = {
            "מאה", "מאות", "אלף", "אלפים", "מיליון", "מיליארד", "טריליון", "אחוז", "חצי", "פעמיים", "כפול", "עשרות",
            "שתיים", "שלוש", "ארבע", "חמש", "שמונה", "תשע", "עשר", "עשרים", "שלושים", "ארבעים", "חמישים",
            "ראשון", "ראשונה", "הגדול", "הקטן", "הגבוה", "הנמוך", "המהיר", "הוותיק", "הכי", "ביותר",
            "נוסד", "הוקם", "הומצא", "המציא", "גילה", "התגלה", "נולד", "נפטר", "נבנה", "הושק", "יצא ב",
            "בירת", "אוכלוסי", "לפי ", "מאז", "שנת", "שיא", "עולה ", "עלות", "מחיר",
            " הוא ה", " היא ה", " הם ה", " הן ה", " זה ה",
            "ינואר", "פברואר", "מרץ", "אפריל", "מאי", "יוני", "יולי", "אוגוסט", "ספטמבר", "אוקטובר", "נובמבר", "דצמבר",
    };

    private FastCheck() {}

    /**
     * Whether a part may hold a statement that can be checked: a number, a date, a name, or the words of a fact.
     * False means it is skipped without a request.
     */
    static boolean worthChecking(String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) return false;
        String[] words = t.split("\\s+");
        if (words.length < MIN_WORDS) return false;
        if (words.length >= ALWAYS_WORDS) return true;
        boolean hebrew = false;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (Character.isDigit(ch)) return true;
            if (ch >= 'א' && ch <= 'ת') hebrew = true;
        }
        String lower = " " + t.toLowerCase(Locale.ROOT).replaceAll("[\\p{Punct}״׳]+", " ") + " ";
        for (String cue : CUES_EN) if (lower.contains(cue)) return true;
        for (String cue : CUES_HE) if (lower.contains(cue)) return true;
        for (int i = 0; i < words.length; i++) {
            String w = words[i].replaceAll("[^\\p{L}]", "");
            if (w.length() < 2 || !isLatin(w.charAt(0))) continue;
            // a Latin word among Hebrew ones is a name or a term (Google, iPhone, NATO)
            if (hebrew) return true;
            // a capital letter inside an English sentence is a name
            boolean sentenceStart = i == 0 || words[i - 1].matches(".*[.!?]$");
            if (!sentenceStart && Character.isUpperCase(w.charAt(0)) && !w.equals("I")) return true;
        }
        return false;
    }

    private static boolean isLatin(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z');
    }

    /** The end of what was said before part index, starting at a sentence or at least a word. Main thread. */
    static String earlier(Meeting m, int index) {
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, index - 4); i < index && i < m.segments.size(); i++) {
            if (b.length() > 0) b.append(' ');
            b.append(m.segments.get(i).raw.trim());
        }
        return tail(b.toString(), EARLIER_CHARS);
    }

    /** The last max characters of text, cut at the start of a sentence when there is one, otherwise of a word. */
    static String tail(String text, int max) {
        String t = text == null ? "" : text.trim();
        if (t.length() <= max) return t;
        String cut = t.substring(t.length() - max);
        for (int i = 0; i < cut.length() / 2; i++) {
            char ch = cut.charAt(i);
            if ((ch == '.' || ch == '?' || ch == '!') && i + 1 < cut.length() && cut.charAt(i + 1) == ' ') {
                return cut.substring(i + 2).trim();
            }
        }
        int space = cut.indexOf(' ');
        return space >= 0 ? cut.substring(space + 1).trim() : cut;
    }

    /** How long to wait after failures in a row: 5, 10, 20, 40 and then 60 seconds. */
    static long backoffMs(int failures) {
        if (failures <= 0) return 0;
        long ms = FIRST_BACKOFF_MS << Math.min(failures - 1, 10);
        return Math.min(ms, MAX_BACKOFF_MS);
    }
}
