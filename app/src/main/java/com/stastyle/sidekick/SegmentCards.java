package com.stastyle.sidekick;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Draws one processed part of a meeting as a card: topic, summary, insights, actions, decisions, questions and fact checks. */
final class SegmentCards {

    interface Host {
        /** Runs what failed in this part again: its analysis, or only its fact check when the analysis is done. */
        void onRetry(Meeting.Seg seg);
    }

    private SegmentCards() {}

    static View create(LayoutInflater inflater, LinearLayout parent) {
        return inflater.inflate(R.layout.item_segment, parent, false);
    }

    static void bind(View card, final Meeting.Seg s, final Host host) {
        Context c = card.getContext();
        LayoutInflater inflater = LayoutInflater.from(c);
        TextView title = card.findViewById(R.id.seg_title);
        TextView time = card.findViewById(R.id.seg_time);
        TextView summary = card.findViewById(R.id.seg_summary);
        LinearLayout body = card.findViewById(R.id.seg_body);

        card.setVisibility(shows(s) ? View.VISIBLE : View.GONE);
        boolean failed = s.state == Meeting.FAILED;
        time.setText(Fmt.clock(s.startMs) + " – " + Fmt.clock(s.endMs));
        int pending = failed ? R.string.seg_failed : s.fast && s.state == Meeting.DONE ? R.string.seg_fast_title
                : s.fast ? R.string.seg_checking : R.string.seg_processing;
        title.setText(!s.title.isEmpty() ? s.title : c.getString(pending));
        card.findViewById(R.id.seg_progress).setVisibility(
                s.state == Meeting.RUNNING || s.checkState == Meeting.RUNNING ? View.VISIBLE : View.GONE);
        summary.setText(s.summary.isEmpty() ? Fmt.clip(s.raw, 160) : s.summary);
        summary.setTextColor(c.getColor(s.summary.isEmpty() ? R.color.on_surface_variant : R.color.on_surface));

        body.removeAllViews();
        if (s.state == Meeting.DONE) {
            group(inflater, body, R.drawable.ic_bulb, R.color.item_violet, R.string.label_insights, s.insights);
            group(inflater, body, R.drawable.ic_check_circle, R.color.item_green, R.string.label_actions, actionLines(c, s.actions));
            group(inflater, body, R.drawable.ic_flag, R.color.item_blue, R.string.label_decisions, s.decisions);
            group(inflater, body, R.drawable.ic_help, R.color.item_amber, R.string.label_questions, s.questions);
            boolean checking = s.checkState == Meeting.RUNNING;
            boolean checkFailed = s.checkState == Meeting.FAILED && s.checks.isEmpty();
            if (!s.checks.isEmpty() || checking || checkFailed) {
                header(inflater, body, R.drawable.ic_search, R.color.item_sky, R.string.label_facts);
                if (checking) point(inflater, body, c.getString(R.string.seg_checking), R.color.item_sky);
                if (checkFailed) body.addView(checkFailedView(inflater, body, s, host));
                for (Meeting.Check k : s.checks) body.addView(checkView(inflater, body, k));
                if (!s.checks.isEmpty() && !s.checkNote.isEmpty()) body.addView(noteView(inflater, body, s.checkNote));
                for (Meeting.Source source : s.sources) body.addView(sourceView(inflater, body, source));
            }
        }

        View error = card.findViewById(R.id.seg_error);
        error.setVisibility(failed ? View.VISIBLE : View.GONE);
        if (failed) {
            ((TextView) card.findViewById(R.id.seg_error_text)).setText(s.error.isEmpty() ? c.getString(R.string.err_generic) : Fmt.clip(s.error, 180));
            card.findViewById(R.id.seg_retry).setOnClickListener(v -> host.onRetry(s));
        }
    }

    /** Whether a part has a card: once it was sent, except a quick check that found nothing to check. */
    static boolean shows(Meeting.Seg s) {
        if (s.state == Meeting.NEW) return false;
        return !(s.fast && s.state == Meeting.DONE && s.checks.isEmpty());
    }

    /** Action items as lines: the task, and who owns it when that is known. */
    static ArrayList<String> actionLines(Context c, List<Meeting.Action> actions) {
        ArrayList<String> out = new ArrayList<>();
        for (Meeting.Action a : actions) out.add(a.owner.isEmpty() ? a.text : c.getString(R.string.owner_fmt, a.text, a.owner));
        return out;
    }

    /** A labelled list of points; nothing at all when the list is empty. */
    static void group(LayoutInflater inflater, LinearLayout body, int icon, int color, int label, List<String> lines) {
        if (lines.isEmpty()) return;
        header(inflater, body, icon, color, label);
        for (String line : lines) point(inflater, body, line, color);
    }

    static void header(LayoutInflater inflater, LinearLayout body, int icon, int color, int label) {
        Context c = body.getContext();
        View h = inflater.inflate(R.layout.item_group, body, false);
        ImageView image = h.findViewById(R.id.group_icon);
        image.setImageResource(icon);
        image.setBackgroundTintList(ColorStateList.valueOf(c.getColor(color)));
        image.setImageTintList(ColorStateList.valueOf(c.getColor(R.color.on_item)));
        ((TextView) h.findViewById(R.id.group_label)).setText(label);
        body.addView(h);
    }

    static void point(LayoutInflater inflater, LinearLayout body, String text, int color) {
        View p = inflater.inflate(R.layout.item_point, body, false);
        p.findViewById(R.id.point_dot).setBackgroundTintList(ColorStateList.valueOf(body.getContext().getColor(color)));
        ((TextView) p.findViewById(R.id.point_text)).setText(text);
        body.addView(p);
    }

    /** The label of a verdict, also used when a meeting is shared as text. */
    static int verdictLabel(String verdict) {
        if ("correct".equals(verdict)) return R.string.verdict_correct;
        if ("incorrect".equals(verdict)) return R.string.verdict_incorrect;
        if ("partly".equals(verdict)) return R.string.verdict_partly;
        return R.string.verdict_unverified;
    }

    /** A fact check that did not finish: the reason in the service's words, and a button that runs it again. */
    private static View checkFailedView(LayoutInflater inflater, LinearLayout body, final Meeting.Seg s, final Host host) {
        Context c = body.getContext();
        View v = inflater.inflate(R.layout.item_check_failed, body, false);
        String text = c.getString(R.string.check_failed);
        if (!s.checkError.isEmpty()) text += "\n" + Fmt.clip(s.checkError, 180);
        ((TextView) v.findViewById(R.id.check_failed_text)).setText(text);
        v.findViewById(R.id.check_again).setOnClickListener(o -> host.onRetry(s));
        return v;
    }

    /** Says that the verdicts above come from the model alone, and why Google Search was not used. */
    private static View noteView(LayoutInflater inflater, LinearLayout body, String note) {
        TextView t = (TextView) inflater.inflate(R.layout.item_check_note, body, false);
        t.setText(FactChecker.NOTE_PLAN.equals(note) ? R.string.check_no_search_plan : R.string.check_no_search_failed);
        return t;
    }

    private static View checkView(LayoutInflater inflater, LinearLayout body, Meeting.Check k) {
        Context c = body.getContext();
        View v = inflater.inflate(R.layout.item_check, body, false);
        int icon, color;
        if ("correct".equals(k.verdict)) {
            icon = R.drawable.ic_check_circle;
            color = R.color.item_green;
        } else if ("incorrect".equals(k.verdict)) {
            icon = R.drawable.ic_warning;
            color = R.color.item_red;
        } else if ("partly".equals(k.verdict)) {
            icon = R.drawable.ic_warning;
            color = R.color.item_amber;
        } else {
            icon = R.drawable.ic_help;
            color = R.color.item_violet;
        }
        ImageView image = v.findViewById(R.id.check_icon);
        image.setImageResource(icon);
        image.setBackgroundTintList(ColorStateList.valueOf(c.getColor(color)));
        image.setImageTintList(ColorStateList.valueOf(c.getColor(R.color.on_item)));
        TextView verdict = v.findViewById(R.id.check_verdict);
        verdict.setText(verdictLabel(k.verdict));
        verdict.setTextColor(c.getColor(color));
        ((TextView) v.findViewById(R.id.check_claim)).setText("“" + k.claim + "”");
        TextView correction = v.findViewById(R.id.check_correction);
        boolean corrected = !k.correction.isEmpty() && !"correct".equals(k.verdict);
        correction.setVisibility(corrected ? View.VISIBLE : View.GONE);
        if (corrected) correction.setText(c.getString(R.string.correction_fmt, k.correction));
        TextView explanation = v.findViewById(R.id.check_explanation);
        explanation.setVisibility(k.explanation.isEmpty() ? View.GONE : View.VISIBLE);
        explanation.setText(k.explanation);
        return v;
    }

    private static View sourceView(LayoutInflater inflater, LinearLayout body, final Meeting.Source source) {
        final Context c = body.getContext();
        TextView t = (TextView) inflater.inflate(R.layout.item_source, body, false);
        t.setText(source.title);
        t.setOnClickListener(v -> openLink(c, source.uri));
        return t;
    }

    /** Opens an https page in the browser. */
    static void openLink(Context c, String uri) {
        if (uri == null || !uri.startsWith("https://")) return;
        try {
            c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException ignored) {
            // no browser on this phone
        }
    }
}
