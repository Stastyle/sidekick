package com.touchless.studio.smartlive876a19;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Draws the live transcript as paragraphs with their time: a new paragraph after a silence or when one grows long,
 * and the words being spoken right now, dimmer, at the end. Only new utterances are added on each update.
 */
final class TranscriptPane {
    private static final long GAP_MS = 6000;
    private static final int MAX_CHARS = 480;

    private final LinearLayout box;
    private final LayoutInflater inflater;
    private final TextView interimView;
    private TextView tail;
    private int tailChars, rendered;
    private long lastEnd = -1;

    TranscriptPane(LinearLayout box) {
        this.box = box;
        inflater = LayoutInflater.from(box.getContext());
        interimView = new TextView(box.getContext(), null, 0, R.style.Text_Body);
        reset();
    }

    void reset() {
        box.removeAllViews();
        interimView.setText("");
        interimView.setVisibility(View.GONE);
        box.addView(interimView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        tail = null;
        tailChars = 0;
        rendered = 0;
        lastEnd = -1;
    }

    /** Adds what is new. True when the text on screen changed. */
    boolean sync(Meeting m, String interim) {
        boolean changed = false;
        while (rendered < m.utterances.size()) {
            append(m.utterances.get(rendered++));
            changed = true;
        }
        String now = interim == null ? "" : interim.trim();
        if (!now.contentEquals(interimView.getText())) {
            interimView.setText(now);
            interimView.setVisibility(now.isEmpty() ? View.GONE : View.VISIBLE);
            changed = true;
        }
        return changed;
    }

    private void append(Meeting.Utt u) {
        if (tail == null || u.start - lastEnd > GAP_MS || tailChars > MAX_CHARS) {
            View block = inflater.inflate(R.layout.item_paragraph, box, false);
            ((TextView) block.findViewById(R.id.para_time)).setText(Fmt.clock(u.start));
            tail = block.findViewById(R.id.para_text);
            tail.setText(u.text);
            tailChars = u.text.length();
            box.addView(block, box.getChildCount() - 1);
        } else {
            tail.append(" " + u.text);
            tailChars += u.text.length() + 1;
        }
        lastEnd = u.end;
    }
}
