package com.touchless.studio.smartlive876a19.kit;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.touchless.studio.smartlive876a19.R;

/** A confirmation dialog in the kit's style: an icon, a centred title, a message, Cancel and the action (red when it destroys something). */
public final class Dialogs {
    private Dialogs() {}

    public static AlertDialog confirm(Activity a, int iconRes, CharSequence title, CharSequence message,
                                      CharSequence action, boolean destructive, Runnable onConfirm) {
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setGravity(Gravity.CENTER_HORIZONTAL);
        int p = Snack.dp(a, 24);
        head.setPadding(p, p, p, 0);
        if (iconRes != 0) {
            ImageView icon = new ImageView(a);
            icon.setImageResource(iconRes);
            icon.setColorFilter(a.getColor(destructive ? R.color.error : R.color.primary_text));
            head.addView(icon, new LinearLayout.LayoutParams(Snack.dp(a, 28), Snack.dp(a, 28)));
        }
        TextView t = new TextView(a, null, 0, R.style.Text_Subtitle);
        t.setText(title);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, iconRes != 0 ? Snack.dp(a, 16) : 0, 0, 0);
        head.addView(t);
        AlertDialog d = new AlertDialog.Builder(a)
                .setCustomTitle(head)
                .setMessage(message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(action, (dialog, which) -> { if (onConfirm != null) onConfirm.run(); })
                .create();
        d.show();
        if (destructive) d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(a.getColor(R.color.error));
        return d;
    }
}
