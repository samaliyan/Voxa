package io.github.samaliyan.voxa;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Colours, type and small view factories shared by all screens (the UI is built in code).
 * The interface is Persian, so every window is right-to-left whatever the phone's language.
 */
final class Ui {
    final Context ctx;
    final boolean dark;
    final int bg, surface, surface2, text, sub, line, accent, accentSoft, onAccent, danger, dangerSoft, warn, warnSoft, good, goodSoft;

    private static Typeface regular, medium, bold;

    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    Ui(Context c) {
        ctx = c;
        dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            bg = 0xFF0D1312; surface = 0xFF151D1C; surface2 = 0xFF1C2725; text = 0xFFE8F0EE; sub = 0xFF9DB0AC;
            line = 0xFF26322F; accent = 0xFF5CCFC2; accentSoft = 0xFF16332F; onAccent = 0xFF032421;
            danger = 0xFFF2907F; dangerSoft = 0xFF3A211C; warn = 0xFFF0C46C; warnSoft = 0xFF332915;
            good = 0xFF6FD49B; goodSoft = 0xFF15301F;
        } else {
            bg = 0xFFF4F7F6; surface = 0xFFFFFFFF; surface2 = 0xFFEBF1EF; text = 0xFF13201D; sub = 0xFF5B6B67;
            line = 0xFFDDE5E3; accent = 0xFF0E7C74; accentSoft = 0xFFDAF0EC; onAccent = 0xFFFFFFFF;
            danger = 0xFFC2412D; dangerSoft = 0xFFFBE9E6; warn = 0xFF9A6A12; warnSoft = 0xFFFFF3DA;
            good = 0xFF1C7F45; goodSoft = 0xFFE2F4E8;
        }
        loadFonts(c);
    }

    private static synchronized void loadFonts(Context c) {
        if (regular != null) return;
        try {
            regular = Typeface.createFromAsset(c.getAssets(), "fonts/Vazirmatn-Regular.ttf");
            medium = Typeface.createFromAsset(c.getAssets(), "fonts/Vazirmatn-Medium.ttf");
            bold = Typeface.createFromAsset(c.getAssets(), "fonts/Vazirmatn-Bold.ttf");
        } catch (RuntimeException e) {
            regular = Typeface.DEFAULT;
            medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            bold = Typeface.DEFAULT_BOLD;
        }
    }

    static Typeface regular() { return regular; }

    static Typeface medium() { return medium; }

    static Typeface bold() { return bold; }

    int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }

    // ------------------------------------------------------------------ window

    @SuppressWarnings("deprecation")
    void applyWindow(Activity a) {
        Window w = a.getWindow();
        w.getDecorView().setBackgroundColor(bg);
        w.getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        w.setStatusBarColor(bg);
        w.setNavigationBarColor(bg);
        int f = w.getDecorView().getSystemUiVisibility();
        if (dark) f &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        else f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        w.getDecorView().setSystemUiVisibility(f);
    }

    int dialogTheme() {
        return dark ? R.style.Dialog_Dark : R.style.Dialog_Light;
    }

    AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(ctx, dialogTheme());
    }

    /** Shows a dialog right-to-left, with the app's font on its buttons and text. */
    AlertDialog show(AlertDialog.Builder b) {
        AlertDialog d = b.create();
        d.setOnShowListener(x -> {
            Window w = d.getWindow();
            if (w != null) w.getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            styleDialog(d);
        });
        d.show();
        return d;
    }

    private void styleDialog(AlertDialog d) {
        int[] buttons = {AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL};
        for (int id : buttons) {
            TextView b = d.getButton(id);
            if (b != null) {
                b.setTypeface(medium);
                b.setAllCaps(false);
                b.setTextColor(accent);
            }
        }
        TextView msg = d.findViewById(android.R.id.message);
        if (msg != null) {
            msg.setTypeface(regular);
            msg.setLineSpacing(0, 1.25f);
        }
        int titleId = ctx.getResources().getIdentifier("alertTitle", "id", "android");
        if (titleId != 0) {
            TextView t = d.findViewById(titleId);
            if (t != null) t.setTypeface(bold);
        }
    }

    void toast(String s) {
        Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show();
    }

    void toastLong(String s) {
        Toast.makeText(ctx, s, Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------------ drawables

    GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    GradientDrawable outline(int fill, int stroke, float radiusDp) {
        GradientDrawable g = round(fill, radiusDp);
        g.setStroke(dp(1), stroke);
        return g;
    }

    Drawable ripple(Drawable content, float radiusDp) {
        int r = dark ? 0x33FFFFFF : 0x1F000000;
        return new RippleDrawable(ColorStateList.valueOf(r), content, round(Color.WHITE, radiusDp));
    }

    Drawable icon(int res, int color) {
        Drawable d = ctx.getDrawable(res);
        if (d == null) return null;
        d = d.mutate();
        d.setTintList(ColorStateList.valueOf(color));
        return d;
    }

    // ------------------------------------------------------------------ views

    TextView text(float sp, int color, Typeface tf) {
        TextView t = new TextView(ctx);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(tf);
        t.setLineSpacing(0, 1.2f);
        t.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        return t;
    }

    TextView title(String s) {
        TextView t = text(17, text, bold);
        t.setText(s);
        return t;
    }

    TextView body(String s) {
        TextView t = text(14.5f, text, regular);
        t.setText(s);
        return t;
    }

    TextView caption(String s) {
        TextView t = text(13, sub, regular);
        t.setText(s);
        return t;
    }

    TextView section(String s) {
        TextView t = text(13, accent, medium);
        t.setText(s);
        t.setPadding(dp(4), dp(18), dp(4), dp(8));
        return t;
    }

    static final int PRIMARY = 0, TONAL = 1, OUTLINE = 2, PLAIN = 3, DANGER = 4;

    TextView button(String label, int style, int iconRes) {
        TextView b = text(15, accent, medium);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(48));
        b.setPadding(dp(18), dp(8), dp(18), dp(8));
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        int fill, fg;
        Drawable bgd;
        switch (style) {
            case PRIMARY: fill = accent; fg = onAccent; bgd = round(fill, 24); break;
            case TONAL: fill = accentSoft; fg = accent; bgd = round(fill, 24); break;
            case OUTLINE: fill = Color.TRANSPARENT; fg = accent; bgd = outline(fill, line, 24); break;
            case DANGER: fill = dangerSoft; fg = danger; bgd = round(fill, 24); break;
            default: fill = Color.TRANSPARENT; fg = accent; bgd = round(fill, 24); break;
        }
        b.setTextColor(fg);
        b.setBackground(ripple(bgd, 24));
        if (iconRes != 0) {
            Drawable ic = icon(iconRes, fg);
            if (ic != null) {
                ic.setBounds(0, 0, dp(20), dp(20));
                b.setCompoundDrawablesRelative(ic, null, null, null);
                b.setCompoundDrawablePadding(dp(8));
            }
        }
        b.setFocusable(true);
        b.setClickable(true);
        return b;
    }

    void setEnabled(View v, boolean on) {
        v.setEnabled(on);
        v.setAlpha(on ? 1f : 0.45f);
    }

    ImageView iconButton(int res, int color, String description) {
        ImageView v = new ImageView(ctx);
        v.setImageDrawable(icon(res, color));
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setBackground(ripple(round(Color.TRANSPARENT, 24), 24));
        v.setContentDescription(description);
        v.setFocusable(true);
        v.setClickable(true);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        return v;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout card() {
        LinearLayout c = column();
        c.setBackground(round(surface, 22));
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        return c;
    }

    LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    LinearLayout.LayoutParams lpWeight() {
        return new LinearLayout.LayoutParams(0, WRAP, 1f);
    }

    LinearLayout.LayoutParams lpMargins(int w, int h, int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(top);
        p.bottomMargin = dp(bottom);
        return p;
    }

    View space(int dpH) {
        View v = new View(ctx);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(dpH)));
        return v;
    }

    View divider() {
        View v = new View(ctx);
        v.setBackgroundColor(line);
        v.setLayoutParams(new LinearLayout.LayoutParams(MATCH, Math.max(1, dp(1) / 2 + 1)));
        return v;
    }

    /** Small rounded label. */
    TextView badge(String s, int fg, int fill) {
        TextView t = text(12, fg, medium);
        t.setText(s);
        t.setPadding(dp(10), dp(2), dp(10), dp(3));
        t.setBackground(round(fill, 12));
        t.setSingleLine(true);
        return t;
    }

    /** Selectable pill (language, speed …). */
    TextView chip(String s) {
        TextView t = text(14, text, medium);
        t.setText(s);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(40));
        t.setPadding(dp(16), dp(6), dp(16), dp(6));
        t.setFocusable(true);
        t.setClickable(true);
        setChip(t, false);
        return t;
    }

    void setChip(TextView t, boolean on) {
        t.setSelected(on);
        t.setTextColor(on ? onAccent : text);
        t.setBackground(ripple(on ? round(accent, 20) : outline(Color.TRANSPARENT, line, 20), 20));
    }

    ProgressBar progress() {
        ProgressBar p = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(1000);
        GradientDrawable track = round(accentSoft, 4);
        ClipDrawable fill = new ClipDrawable(round(accent, 4), Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable ld = new LayerDrawable(new Drawable[]{track, fill});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        p.setProgressDrawable(ld);
        p.setIndeterminateTintList(ColorStateList.valueOf(accent));
        p.setLayoutParams(new LinearLayout.LayoutParams(MATCH, dp(6)));
        return p;
    }

    Switch toggle() {
        Switch s = new Switch(ctx);
        int[][] states = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(states, new int[]{accent, dark ? 0xFFB9C4C1 : 0xFFFFFFFF}));
        s.setTrackTintList(new ColorStateList(states, new int[]{accent, dark ? 0xFF3A4744 : 0xFFB9C6C3}));
        return s;
    }

    /** A settings row: title and explanation, with a control at the end. */
    LinearLayout settingRow(String title, String explanation, View control) {
        LinearLayout r = row();
        r.setPadding(dp(4), dp(10), dp(4), dp(10));
        LinearLayout texts = column();
        TextView t = text(15.5f, text, medium);
        t.setText(title);
        texts.addView(t);
        if (explanation != null) {
            TextView e = caption(explanation);
            e.setPadding(0, dp(2), 0, 0);
            texts.addView(e);
        }
        r.addView(texts, lpWeight());
        if (control != null) {
            LinearLayout.LayoutParams p = lp(WRAP, WRAP);
            p.setMarginStart(dp(12));
            r.addView(control, p);
        }
        return r;
    }

    /** A row of chips where exactly one is selected. */
    interface Choice {
        void chosen(int index);
    }

    LinearLayout segmented(String[] labels, int selected, Choice c) {
        LinearLayout r = row();
        r.setBackground(round(surface2, 24));
        r.setPadding(dp(4), dp(4), dp(4), dp(4));
        final TextView[] items = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            TextView t = text(14, sub, medium);
            t.setText(labels[i]);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(40));
            t.setPadding(dp(8), dp(4), dp(8), dp(4));
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setFocusable(true);
            t.setClickable(true);
            items[i] = t;
            final int idx = i;
            t.setOnClickListener(v -> {
                for (int k = 0; k < items.length; k++) paintSegment(items[k], k == idx);
                c.chosen(idx);
            });
            paintSegment(t, i == selected);
            r.addView(t, lpWeight());
        }
        return r;
    }

    /** Like {@link #segmented}, in rows of perRow items that share one selection. */
    LinearLayout segmentedRows(String[] labels, int perRow, int selected, Choice c) {
        LinearLayout box = column();
        box.setBackground(round(surface2, 24));
        box.setPadding(dp(4), dp(4), dp(4), dp(4));
        final TextView[] items = new TextView[labels.length];
        LinearLayout r = null;
        for (int i = 0; i < labels.length; i++) {
            if (i % perRow == 0) {
                r = row();
                box.addView(r, lp(MATCH, WRAP));
            }
            TextView t = text(13.5f, sub, medium);
            t.setText(labels[i]);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(40));
            t.setPadding(dp(4), dp(4), dp(4), dp(4));
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setFocusable(true);
            t.setClickable(true);
            items[i] = t;
            final int idx = i;
            t.setOnClickListener(v -> {
                for (int k = 0; k < items.length; k++) paintSegment(items[k], k == idx);
                c.chosen(idx);
            });
            paintSegment(t, i == selected);
            r.addView(t, lpWeight());
        }
        return box;
    }

    private void paintSegment(TextView t, boolean on) {
        t.setSelected(on);
        t.setTextColor(on ? accent : sub);
        t.setBackground(ripple(round(on ? surface : Color.TRANSPARENT, 20), 20));
        if (on) t.setElevation(dp(1)); else t.setElevation(0);
    }

    /** Header with back button and title, as the first row of a screen. */
    LinearLayout header(Activity a, String titleText) {
        LinearLayout h = row();
        h.setPadding(dp(4), dp(8), dp(8), dp(4));
        ImageView back = iconButton(R.drawable.ic_back, text, "بازگشت");
        back.setOnClickListener(v -> a.finish());
        h.addView(back);
        TextView t = text(19, text, bold);
        t.setText(titleText);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(dp(4), 0, dp(4), 0);
        h.addView(t, lpWeight());
        return h;
    }

    ScrollView scroll(View content) {
        ScrollView s = new ScrollView(ctx);
        s.setFillViewport(true);
        s.setClipToPadding(false);
        s.addView(content, new FrameLayout.LayoutParams(MATCH, WRAP));
        return s;
    }

    /** A dialog that slides up from the bottom of the screen. */
    Dialog sheet(View content) {
        Dialog d = new Dialog(ctx, R.style.Sheet);
        FrameLayout box = new FrameLayout(ctx);
        box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(surface);
        float r = dp(28);
        g.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        box.setBackground(g);
        box.addView(scroll(content), new FrameLayout.LayoutParams(MATCH, WRAP));
        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(true);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        return d;
    }

    /** The small handle at the top of a bottom sheet. */
    View sheetHandle() {
        FrameLayout f = new FrameLayout(ctx);
        View bar = new View(ctx);
        bar.setBackground(round(line, 3));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(36), dp(5), Gravity.CENTER);
        f.addView(bar, p);
        f.setLayoutParams(new LinearLayout.LayoutParams(MATCH, dp(20)));
        return f;
    }

    /** Circle with an icon in it (empty states, file rows). */
    View iconCircle(int res, int size, int fg, int fill) {
        ImageView v = new ImageView(ctx);
        v.setImageDrawable(icon(res, fg));
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = size / 4;
        v.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(fill);
        v.setBackground(g);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return v;
    }
}
