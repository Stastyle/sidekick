package com.stastyle.sidekick;

/**
 * Cuts the stream of finalized utterances into segments for analysis: after the chosen time, earlier at a
 * natural pause, at once when a lot of text piled up, and whatever is left when the meeting ends.
 * Segments shorter than FAST_BELOW seconds are fast ones: they only get a quick fact check.
 */
final class Segmenter {
    static final int MIN_CHARS = 60;
    /** A fast segment can be this short: a single checkable sentence. */
    static final int MIN_CHARS_FAST = 20;
    static final int MAX_CHARS = 2400;
    static final long PAUSE_MS = 8000;
    static final int FAST_BELOW = 30;

    private final long targetMs;
    private final boolean fast;
    private final int minChars;
    private final StringBuilder text = new StringBuilder();
    private long firstStart = -1, lastEnd = -1;
    private int nextIndex;

    Segmenter(int targetSeconds) {
        this(targetSeconds, isFast(targetSeconds));
    }

    /** fast: the parts get only a quick fact check. */
    Segmenter(int targetSeconds, boolean fast) {
        targetMs = Math.max(5, targetSeconds) * 1000L;
        this.fast = fast;
        minChars = fast ? MIN_CHARS_FAST : MIN_CHARS;
    }

    /** Segments of this length get only a quick fact check, no key points or action items. */
    static boolean isFast(int targetSeconds) {
        return targetSeconds < FAST_BELOW;
    }

    /** A final utterance that was spoken from startMs to endMs of the recording. */
    void add(long startMs, long endMs, String utterance) {
        String t = utterance == null ? "" : utterance.trim();
        if (t.isEmpty()) return;
        if (text.length() == 0) firstStart = startMs;
        else text.append(' ');
        text.append(t);
        lastEnd = Math.max(endMs, startMs);
    }

    boolean isFast() {
        return fast;
    }

    boolean isEmpty() {
        return text.length() == 0;
    }

    /** The segment that is ready at nowMs, or null. force: the meeting is ending, take what there is. */
    Meeting.Seg poll(long nowMs, boolean force) {
        int n = text.length();
        if (n == 0) return null;
        long age = nowMs - firstStart;
        boolean paused = nowMs - lastEnd >= PAUSE_MS;
        boolean ready = force
                || n >= MAX_CHARS
                || (n >= minChars && (age >= targetMs || (paused && age >= targetMs / 2)));
        if (!ready) return null;
        Meeting.Seg s = new Meeting.Seg();
        s.index = nextIndex++;
        s.fast = fast;
        s.startMs = Math.max(0, firstStart);
        s.endMs = Math.max(s.startMs, lastEnd);
        s.raw = text.toString();
        text.setLength(0);
        firstStart = -1;
        lastEnd = -1;
        return s;
    }
}
