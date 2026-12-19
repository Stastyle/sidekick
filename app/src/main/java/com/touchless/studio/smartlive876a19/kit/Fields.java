package com.touchless.studio.smartlive876a19.kit;

import android.widget.EditText;
import android.widget.TextView;

import com.touchless.studio.smartlive876a19.R;

/** A field's error state: a red outline and the message under it; clearing puts the help text back. */
public final class Fields {
    private Fields() {}

    public static void setError(EditText field, TextView help, CharSequence message) {
        field.setBackgroundResource(R.drawable.kit_field_error);
        if (help == null) return;
        if (help.getTag() == null) help.setTag(help.getText());
        help.setText(message);
        help.setTextColor(help.getContext().getColor(R.color.error));
    }

    public static void clearError(EditText field, TextView help) {
        field.setBackgroundResource(R.drawable.kit_field);
        if (help == null || help.getTag() == null) return;
        help.setText((CharSequence) help.getTag());
        help.setTextColor(help.getContext().getColor(R.color.on_surface_variant));
    }
}
