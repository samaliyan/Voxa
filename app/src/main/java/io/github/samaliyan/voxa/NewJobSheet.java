package io.github.samaliyan.voxa;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Bottom sheet for new recordings: language, engine, then start. */
final class NewJobSheet {
    private final Activity act;
    private final Ui ui;
    private final Prefs prefs;
    private final List<Intake.Item> items = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Dialog dialog;
    private LinearLayout files, info;
    private TextView start;
    private String language, engine;
    private boolean copying;

    NewJobSheet(Activity a, List<Uri> uris) {
        act = a;
        ui = new Ui(a);
        prefs = new Prefs(a);
        language = prefs.language();
        engine = prefs.engine();
        for (Uri u : uris) items.add(new Intake.Item(u));
    }

    void show() {
        LinearLayout c = ui.column();
        c.setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(20));
        c.addView(ui.sheetHandle());

        TextView title = ui.text(20, ui.text, Ui.bold());
        title.setText(items.size() == 1 ? "تبدیل فایل به متن" : Formats.fa(String.valueOf(items.size())) + " فایل برای تبدیل");
        c.addView(title, ui.lpMargins(Ui.MATCH, Ui.WRAP, 4, 12));

        files = ui.column();
        c.addView(files);
        renderFiles();

        c.addView(label("زبان صحبت‌ها"));
        c.addView(ui.segmentedRows(Lang.PICKER, 3, Lang.index(language), i -> {
            language = Lang.CODES[i];
            prefs.setLanguage(language);
            renderInfo();
        }));

        c.addView(label("روش تبدیل"));
        c.addView(ui.segmented(new String[]{"آفلاین", "Groq", "Gemini"}, Prefs.engineIndex(engine), i -> {
            engine = Prefs.ENGINES[i];
            prefs.setEngine(engine);
            renderInfo();
        }));

        info = ui.column();
        c.addView(info, ui.lpMargins(Ui.MATCH, Ui.WRAP, 12, 0));

        start = ui.button("شروع تبدیل", Ui.PRIMARY, R.drawable.ic_check);
        start.setOnClickListener(v -> startJobs());
        c.addView(start, ui.lpMargins(Ui.MATCH, ui.dp(52), 20, 0));

        dialog = ui.sheet(c);
        dialog.setOnDismissListener(d -> Downloads.removeListener(refresh));
        Downloads.addListener(refresh);
        renderInfo();
        dialog.show();

        new Thread(() -> {
            for (int i = 0; i < items.size(); i++) {
                Intake.Item d = Intake.describe(act, items.get(i).uri);
                items.set(i, d);
            }
            main.post(() -> {
                if (act.isFinishing() || act.isDestroyed() || !dialog.isShowing()) return;
                renderFiles();
                renderInfo();
            });
        }, "describe").start();
    }

    private final Runnable refresh = this::renderInfo;

    private TextView label(String s) {
        TextView t = ui.text(13.5f, ui.sub, Ui.medium());
        t.setText(s);
        t.setPadding(ui.dp(4), ui.dp(16), ui.dp(4), ui.dp(8));
        return t;
    }

    private void renderFiles() {
        files.removeAllViews();
        int shown = 0;
        for (Intake.Item it : items) {
            if (shown++ == 4) {
                files.addView(ui.caption("و " + Formats.fa(String.valueOf(items.size() - 4)) + " فایل دیگر"));
                break;
            }
            LinearLayout r = ui.row();
            r.setBackground(ui.round(ui.surface2, 18));
            r.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
            r.addView(ui.iconCircle(R.drawable.ic_audio, 40, ui.accent, ui.accentSoft));
            LinearLayout t = ui.column();
            t.setPadding(ui.dp(12), 0, 0, 0);
            TextView n = ui.text(15, ui.text, Ui.medium());
            n.setText(it.name);
            n.setSingleLine(true);
            n.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            n.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
            t.addView(n);
            List<String> meta = new ArrayList<>();
            if (it.durationMs > 0) meta.add(Formats.duration(it.durationMs));
            if (it.size > 0) meta.add(Formats.size(it.size));
            t.addView(ui.caption(meta.isEmpty() ? "…" : TextUtils.join(" · ", meta)));
            r.addView(t, ui.lpWeight());
            files.addView(r, ui.lpMargins(Ui.MATCH, Ui.WRAP, 0, 8));
        }
    }

    private long totalDuration() {
        long d = 0;
        for (Intake.Item it : items) if (it.durationMs > 0) d += it.durationMs;
        return d;
    }

    private void renderInfo() {
        if (info == null) return;
        info.removeAllViews();
        LinearLayout box = ui.row();
        box.setGravity(Gravity.TOP);
        box.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        LinearLayout texts = ui.column();
        boolean ready;
        View action = null;
        int iconRes, fg, fill;
        if (Prefs.OFFLINE.equals(engine)) {
            Models.Info m = Models.active(act);
            Downloads.State ds = null;
            for (Models.Info x : Models.CATALOG) {
                Downloads.State st = Downloads.state(x.id);
                if (st != null && st.running) ds = st;
            }
            if (m != null) {
                ready = true;
                iconRes = R.drawable.ic_phone; fg = ui.accent; fill = ui.accentSoft;
                texts.addView(strong("مدل " + m.name + (prefs.accurate() ? " · حالت دقیق" : "")));
                String est = estimate(m);
                texts.addView(ui.caption("بدون اینترنت؛ صدا از گوشی خارج نمی‌شود." + (est != null ? "\n" + est : "")));
                if (m == Models.TURBO || m == Models.LARGE) {
                    // these run several times slower on phones than the recommended model
                    texts.addView(ui.caption("برای سرعت تا ۳ برابر بیشتر، مدل «" + Models.RECOMMENDED.name + "» را از «مدل‌های آفلاین» بگیرید."));
                    TextView b = ui.button("مدل سریع‌تر", Ui.TONAL, R.drawable.ic_download);
                    b.setOnClickListener(v -> act.startActivity(new Intent(act, ModelsActivity.class)));
                    action = b;
                }
            } else {
                ready = false;
                iconRes = R.drawable.ic_download; fg = ui.warn; fill = ui.warnSoft;
                if (ds != null && ds.running) {
                    int pct = ds.total > 0 ? (int) (ds.done * 100 / ds.total) : 0;
                    texts.addView(strong("در حال دانلود مدل · " + Formats.fa(String.valueOf(pct)) + "٪"));
                    texts.addView(ui.caption("پس از پایان دانلود می‌توانید شروع کنید."));
                } else {
                    texts.addView(strong("هنوز مدل آفلاین ندارید"));
                    texts.addView(ui.caption("یک بار مدل را دانلود کنید (حدود " + Formats.size(Models.RECOMMENDED.approxMb * 1024L * 1024) + ")؛ بعد بدون اینترنت کار می‌کند."));
                    TextView b = ui.button("دانلود مدل", Ui.TONAL, R.drawable.ic_download);
                    b.setOnClickListener(v -> act.startActivity(new Intent(act, ModelsActivity.class)));
                    action = b;
                }
            }
        } else if (Prefs.GEMINI.equals(engine)) {
            boolean key = !prefs.geminiKey().isEmpty();
            ready = key;
            iconRes = key ? R.drawable.ic_cloud : R.drawable.ic_key;
            fg = key ? ui.accent : ui.warn;
            fill = key ? ui.accentSoft : ui.warnSoft;
            if (key) {
                texts.addView(strong("Gemini گوگل"));
                texts.addView(ui.caption("بهترین برای کلاس زبان: کلمه‌های آلمانی وسط جملهٔ فارسی را به همان آلمانی می‌نویسد. صدا برای گوگل فرستاده می‌شود؛ اینترنت (و در ایران VPN) لازم است."));
            } else {
                texts.addView(strong("کلید Gemini لازم است"));
                texts.addView(ui.caption("کلید رایگان را از aistudio.google.com بگیرید و در تنظیمات وارد کنید."));
                TextView b = ui.button("وارد کردن کلید", Ui.TONAL, R.drawable.ic_key);
                b.setOnClickListener(v -> act.startActivity(new Intent(act, SettingsActivity.class)));
                action = b;
            }
        } else {
            boolean key = !prefs.groqKey().isEmpty();
            ready = key;
            iconRes = key ? R.drawable.ic_cloud : R.drawable.ic_key;
            fg = key ? ui.accent : ui.warn;
            fill = key ? ui.accentSoft : ui.warnSoft;
            if (key) {
                texts.addView(strong("Whisper large-v3 روی Groq"));
                texts.addView(ui.caption("سریع و دقیق؛ صدا برای Groq فرستاده می‌شود. اینترنت لازم است."));
            } else {
                texts.addView(strong("کلید Groq لازم است"));
                texts.addView(ui.caption("کلید رایگان را از console.groq.com بگیرید و در تنظیمات وارد کنید."));
                TextView b = ui.button("وارد کردن کلید", Ui.TONAL, R.drawable.ic_key);
                b.setOnClickListener(v -> act.startActivity(new Intent(act, SettingsActivity.class)));
                action = b;
            }
        }
        if (Lang.isMixed(language) && ready && !Prefs.GEMINI.equals(engine)) {
            texts.addView(ui.caption("دو زبان: زبانِ هر جمله جدا تشخیص داده می‌شود و هر بخش به زبان خودش نوشته می‌شود. کلمه‌های تکِ آلمانی وسط جملهٔ فارسی را Whisper خوب نمی‌نویسد؛ برای آن‌ها Gemini بهتر است."));
        }
        box.setBackground(ui.round(fill, 18));
        android.widget.ImageView ic = new android.widget.ImageView(act);
        ic.setImageDrawable(ui.icon(iconRes, fg));
        LinearLayout.LayoutParams ip = ui.lp(ui.dp(22), ui.dp(22));
        ip.topMargin = ui.dp(2);
        ip.setMarginEnd(ui.dp(12));
        box.addView(ic, ip);
        box.addView(texts, ui.lpWeight());
        info.addView(box);
        if (action != null) info.addView(action, ui.lpMargins(Ui.MATCH, ui.dp(48), 10, 0));
        ui.setEnabled(start, ready && !copying);
    }

    private TextView strong(String s) {
        TextView t = ui.text(15, ui.text, Ui.medium());
        t.setText(s);
        return t;
    }

    /** "زمان تقریبی: حدود ۱۲ دقیقه" once the phone's speed with this model is known. */
    private String estimate(Models.Info m) {
        float speed = prefs.speed(m.id, prefs.accurate());
        long d = totalDuration();
        if (speed <= 0 || d <= 0) return null;
        long min = Math.max(1, Math.round(d / 1000.0 * 0.85 * speed / 60.0));
        return "زمان تقریبی روی این گوشی: حدود " + Formats.fa(String.valueOf(min)) + " دقیقه";
    }

    private void startJobs() {
        if (copying) return;
        copying = true;
        ui.setEnabled(start, false);
        start.setText("در حال آماده‌سازی فایل…");
        final List<Intake.Item> copy = new ArrayList<>(items);
        final String lang = language, eng = engine;
        new Thread(() -> {
            String error = null;
            try {
                Intake.enqueue(act, copy, lang, eng, null);
            } catch (IOException e) {
                error = "فایل خوانده نشد. اگر از برنامهٔ دیگری فرستاده‌اید، یک بار دیگر از داخل Voxa انتخابش کنید.";
            }
            final String err = error;
            main.post(() -> {
                copying = false;
                if (act.isFinishing() || act.isDestroyed() || !dialog.isShowing()) {
                    if (err == null) ui.toast("تبدیل شروع شد");
                    return;
                }
                if (err != null) {
                    start.setText("شروع تبدیل");
                    renderInfo();
                    ui.toastLong(err);
                } else {
                    dialog.dismiss();
                    if (act instanceof MainActivity) ((MainActivity) act).askNotifications();
                }
            });
        }, "enqueue").start();
    }
}
