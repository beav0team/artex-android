package io.github.beav0team.artexmobile;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.widget.TextView;

/**
 * Small drawing kit for the in-code UI.
 *
 * The app deliberately has no AndroidX and no XML layouts: every screen is
 * built from these helpers, which keeps the build to aapt2 + javac + d8 and
 * the APK under a hundred kilobytes.
 */
final class Ui {

    static final int BG = 0xFF0B0D12;
    static final int SURFACE = 0xFF131822;
    static final int SURFACE_ALT = 0xFF1B2230;
    static final int BORDER = 0xFF2A3446;
    static final int TEXT = 0xFFEDF1F8;
    static final int MUTED = 0xFF8A94A6;
    static final int ACCENT = 0xFF7C4DFF;
    static final int DANGER = 0xFFFF6B81;

    private static final int RIPPLE = 0x33FFFFFF;

    private Ui() {
    }

    static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable rounded(Context c, int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static GradientDrawable roundedStroke(Context c, int color, int stroke, float radiusDp) {
        GradientDrawable d = rounded(c, color, radiusDp);
        d.setStroke(dp(c, 1), stroke);
        return d;
    }

    static RippleDrawable ripple(Context c, GradientDrawable content, float radiusDp) {
        GradientDrawable mask = rounded(c, Color.WHITE, radiusDp);
        return new RippleDrawable(ColorStateList.valueOf(RIPPLE), content, mask);
    }

    static Drawable circleRipple(Context c) {
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        GradientDrawable content = new GradientDrawable();
        content.setShape(GradientDrawable.OVAL);
        content.setColor(Color.TRANSPARENT);
        return new RippleDrawable(ColorStateList.valueOf(RIPPLE), content, mask);
    }

    /** Surface of a text field: quiet border, accent border while focused. */
    static Drawable inputBackground(Context c) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                roundedStroke(c, SURFACE_ALT, ACCENT, 12));
        states.addState(new int[]{},
                roundedStroke(c, SURFACE_ALT, BORDER, 12));
        return states;
    }

    static TextView text(Context c, CharSequence value, float sizeSp, int color, boolean medium) {
        TextView t = new TextView(c);
        t.setText(value);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif",
                Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        return t;
    }

    static TextView button(Context c, CharSequence label, boolean primary) {
        TextView b = text(c, label, 15f, primary ? Color.WHITE : TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 50));
        b.setPadding(dp(c, 18), 0, dp(c, 18), 0);
        if (primary) {
            b.setBackground(ripple(c, rounded(c, ACCENT, 14), 14));
        } else {
            b.setBackground(ripple(c, roundedStroke(c, SURFACE_ALT, BORDER, 14), 14));
        }
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    /** Purple app mark: a rounded gradient tile with the ARTEX "A". */
    static TextView logo(Context c, int sizeDp, float letterSizeSp) {
        TextView v = text(c, "A", letterSizeSp, Color.WHITE, true);
        v.setGravity(Gravity.CENTER);
        v.setLetterSpacing(0.02f);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF9C6BFF, 0xFF5B2ED6});
        bg.setCornerRadius(dp(c, sizeDp * 0.3f));
        v.setBackground(bg);
        v.setElevation(dp(c, 10));
        return v;
    }
}
