package com.stastyle.sidekick;

import android.content.Context;

import java.util.List;

/** A meeting as plain text, for sharing and copying. */
final class Export {
    private Export() {}

    static String title(Context c, Meeting m) {
        return m.title.isEmpty() ? c.getString(R.string.meeting_untitled, Fmt.dateTime(c, m.startedAt)) : m.title;
    }

    /** The transcript only: the corrected text of each part when there is one (unless raw is asked for). */
    static String transcript(Meeting m, boolean raw) {
        StringBuilder b = new StringBuilder();
        long covered = -1;
        for (Meeting.Seg s : m.segments) {
            b.append('[').append(Fmt.clock(s.startMs)).append("] ").append(raw ? s.raw : s.bestText()).append("\n\n");
            covered = Math.max(covered, s.endMs);
        }
        StringBuilder rest = new StringBuilder();
        long restStart = -1;
        for (Meeting.Utt u : m.utterances) {
            if (u.end <= covered) continue;
            if (restStart < 0) restStart = u.start;
            rest.append(u.text).append(' ');
        }
        if (rest.length() > 0) b.append('[').append(Fmt.clock(restStart)).append("] ").append(rest.toString().trim());
        return b.toString().trim();
    }

    /** Everything: summary, insights with fact checks, transcript. */
    static String text(Context c, Meeting m) {
        StringBuilder b = new StringBuilder();
        b.append(title(c, m)).append('\n');
        b.append(Fmt.dateTime(c, m.startedAt)).append(" · ").append(Fmt.clock(m.durationMs)).append("\n");

        if (m.summary != null) {
            section(b, c.getString(R.string.tab_summary));
            if (!m.summary.text.isEmpty()) b.append(m.summary.text).append("\n");
            list(b, c.getString(R.string.label_key_points), m.summary.keyPoints);
            list(b, c.getString(R.string.label_decisions), m.summary.decisions);
            list(b, c.getString(R.string.label_actions), SegmentCards.actionLines(c, m.summary.actions));
            list(b, c.getString(R.string.label_questions), m.summary.questions);
        }

        boolean any = false;
        for (Meeting.Seg s : m.segments) {
            if (s.state != Meeting.DONE || (s.fast && s.checks.isEmpty())) continue;
            if (!any) {
                section(b, c.getString(R.string.tab_insights));
                any = true;
            }
            String name = s.title.isEmpty() && s.fast ? c.getString(R.string.seg_fast_title) : s.title;
            b.append("\n[").append(Fmt.clock(s.startMs)).append(" - ").append(Fmt.clock(s.endMs)).append("] ").append(name).append('\n');
            if (!s.summary.isEmpty()) b.append(s.summary).append('\n');
            list(b, c.getString(R.string.label_insights), s.insights);
            list(b, c.getString(R.string.label_actions), SegmentCards.actionLines(c, s.actions));
            list(b, c.getString(R.string.label_decisions), s.decisions);
            list(b, c.getString(R.string.label_questions), s.questions);
            if (!s.checks.isEmpty()) {
                b.append(c.getString(R.string.label_facts)).append(":\n");
                for (Meeting.Check k : s.checks) {
                    b.append("- ").append(c.getString(SegmentCards.verdictLabel(k.verdict))).append(": ").append(k.claim).append('\n');
                    if (!k.correction.isEmpty() && !"correct".equals(k.verdict)) {
                        b.append("  ").append(c.getString(R.string.correction_fmt, k.correction)).append('\n');
                    }
                    if (!k.explanation.isEmpty()) b.append("  ").append(k.explanation).append('\n');
                }
                for (Meeting.Source source : s.sources) b.append("  ").append(source.title).append(": ").append(source.uri).append('\n');
            }
        }

        String transcript = transcript(m, false);
        if (!transcript.isEmpty()) {
            section(b, c.getString(R.string.tab_transcript));
            b.append(transcript).append('\n');
        }
        String out = b.toString().trim();
        return out.length() > 400000 ? out.substring(0, 400000) : out;
    }

    private static void section(StringBuilder b, String name) {
        b.append("\n—— ").append(name).append(" ——\n");
    }

    private static void list(StringBuilder b, String label, List<String> lines) {
        if (lines.isEmpty()) return;
        b.append(label).append(":\n");
        for (String line : lines) b.append("- ").append(line).append('\n');
    }
}
