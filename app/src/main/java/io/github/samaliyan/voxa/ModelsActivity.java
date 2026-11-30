package io.github.samaliyan.voxa;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;

/** Offline models: download (resumable), import from a file, choose, delete. */
public final class ModelsActivity extends Activity {
    private static final int IMPORT = 1;

    private Ui ui;
    private Prefs p;
    private LinearLayout list;
    private final Runnable onChange = this::render;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this);
        ui.applyWindow(this);
        p = new Prefs(this);

        LinearLayout root = ui.column();
        root.addView(ui.header(this, "مدل‌های آفلاین"));
        LinearLayout c = ui.column();
        c.setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(32));
        TextView intro = ui.text(14, ui.sub, Ui.regular());
        intro.setText("مدل یک بار دانلود می‌شود و بعد، تبدیل کاملاً روی گوشی و بدون اینترنت انجام می‌شود. مدل بزرگ‌تر دقیق‌تر ولی کندتر است.");
        intro.setLineSpacing(0, 1.35f);
        intro.setPadding(ui.dp(4), 0, ui.dp(4), ui.dp(8));
        c.addView(intro);
        list = ui.column();
        c.addView(list);

        c.addView(ui.section("دانلود نمی‌شود؟"));
        LinearLayout help = ui.card();
        TextView h = ui.caption("اگر huggingface.co در شبکهٔ شما باز نمی‌شود، منبع را روی hf-mirror.com بگذارید یا VPN را روشن کنید. دانلود قطع‌شده از همان‌جا ادامه پیدا می‌کند.");
        h.setLineSpacing(0, 1.3f);
        help.addView(h);
        String[] src = {"خودکار", "huggingface.co", "hf-mirror.com"};
        String cur = p.downloadSource();
        help.addView(ui.segmented(src, "hf".equals(cur) ? 1 : "mirror".equals(cur) ? 2 : 0,
                i -> p.setDownloadSource(i == 1 ? "hf" : i == 2 ? "mirror" : "auto")), ui.lpMargins(Ui.MATCH, Ui.WRAP, 10, 10));
        TextView h2 = ui.caption("یا فایل مدل (مثلاً ggml-large-v3-turbo-q8_0.bin) را با کامپیوتر از huggingface.co/ggerganov/whisper.cpp بگیرید، به گوشی بفرستید و اینجا وارد کنید.");
        h2.setLineSpacing(0, 1.3f);
        help.addView(h2);
        TextView imp = ui.button("وارد کردن فایل مدل", Ui.TONAL, R.drawable.ic_folder);
        imp.setOnClickListener(v -> pickFile());
        help.addView(imp, ui.lpMargins(Ui.WRAP, ui.dp(44), 10, 0));
        c.addView(help);

        root.addView(ui.scroll(c), new LinearLayout.LayoutParams(Ui.MATCH, 0, 1f));
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        Downloads.addListener(onChange);
        render();
    }

    @Override protected void onPause() {
        Downloads.removeListener(onChange);
        super.onPause();
    }

    private void render() {
        list.removeAllViews();
        Models.Info active = Models.active(this);
        long ramGb = Math.round(Models.totalRamBytes(this) / 1073741824.0);
        for (Models.Info m : Models.CATALOG) list.addView(card(m, active, ramGb), ui.lpMargins(Ui.MATCH, Ui.WRAP, 6, 6));
        if (Models.installed(this, Models.CUSTOM)) list.addView(card(Models.CUSTOM, active, ramGb), ui.lpMargins(Ui.MATCH, Ui.WRAP, 6, 6));
    }

    private LinearLayout card(Models.Info m, Models.Info active, long ramGb) {
        boolean installed = Models.installed(this, m);
        boolean isActive = active != null && active.id.equals(m.id);
        Downloads.State st = Downloads.state(m.id);
        boolean running = st != null && st.running;

        LinearLayout c = ui.card();
        if (isActive) c.setBackground(ui.outline(ui.surface, ui.accent, 22));
        LinearLayout top = ui.row();
        LinearLayout names = ui.column();
        TextView n = ui.text(16.5f, ui.text, Ui.bold());
        n.setText(m.title);
        names.addView(n);
        TextView sub = ui.caption(m.name + (m.approxMb > 0 ? " · " + Formats.size(m.approxMb * 1024L * 1024) : ""));
        names.addView(sub);
        top.addView(names, ui.lpWeight());
        if (isActive) top.addView(ui.badge("در حال استفاده", ui.accent, ui.accentSoft));
        else if (m.recommended && !installed) top.addView(ui.badge("پیشنهادی", ui.accent, ui.accentSoft));
        c.addView(top);
        TextView d = ui.text(14, ui.text, Ui.regular());
        d.setText(m.description);
        d.setLineSpacing(0, 1.3f);
        c.addView(d, ui.lpMargins(Ui.MATCH, Ui.WRAP, 8, 0));
        if (m.minRamGb > 0 && ramGb > 0 && ramGb < m.minRamGb) {
            TextView w = ui.text(13, ui.warn, Ui.medium());
            w.setText("حافظهٔ این گوشی (" + Formats.fa(String.valueOf(ramGb)) + " گیگابایت) برای این مدل کم است؛ ممکن است بسته شود.");
            c.addView(w, ui.lpMargins(Ui.MATCH, Ui.WRAP, 6, 0));
        }
        float speed = p.speed(m.id, false);
        if (installed && speed > 0) {
            String s = speed < 1 ? "روی این گوشی: هر دقیقه صدا حدود " + Formats.fa(String.valueOf(Math.max(1, Math.round(speed * 60)))) + " ثانیه"
                    : "روی این گوشی: هر دقیقه صدا حدود " + Formats.fa(String.format(java.util.Locale.ROOT, "%.1f", speed)) + " دقیقه";
            c.addView(ui.caption(s), ui.lpMargins(Ui.MATCH, Ui.WRAP, 6, 0));
        }

        if (running) {
            ProgressBar pb = ui.progress();
            if (st.total > 0) pb.setProgress((int) (st.done * 1000 / st.total));
            else pb.setIndeterminate(true);
            c.addView(pb, ui.lpMargins(Ui.MATCH, ui.dp(6), 14, 6));
            LinearLayout r = ui.row();
            String prog = Formats.size(st.done) + (st.total > 0 ? " از " + Formats.size(st.total) : "")
                    + (st.source != null ? " · " + st.source : "");
            r.addView(ui.caption(prog), ui.lpWeight());
            TextView cancel = ui.button("لغو", Ui.PLAIN, 0);
            cancel.setOnClickListener(v -> Downloads.cancel(m.id));
            r.addView(cancel, ui.lp(Ui.WRAP, ui.dp(40)));
            c.addView(r);
            return c;
        }
        if (st != null && st.error != null) {
            TextView e = ui.text(13, ui.danger, Ui.medium());
            e.setText(st.error);
            c.addView(e, ui.lpMargins(Ui.MATCH, Ui.WRAP, 8, 0));
        }
        LinearLayout actions = ui.row();
        if (!installed) {
            File part = new File(Models.file(this, m).getPath() + ".part");
            TextView dl = ui.button(part.isFile() && part.length() > 0 ? "ادامهٔ دانلود" : "دانلود", Ui.PRIMARY, R.drawable.ic_download);
            dl.setOnClickListener(v -> Downloads.start(this, m));
            actions.addView(dl, ui.lp(Ui.WRAP, ui.dp(44)));
        } else {
            if (!isActive) {
                TextView use = ui.button("استفاده از این مدل", Ui.TONAL, R.drawable.ic_check);
                use.setOnClickListener(v -> {
                    p.setModel(m.id);
                    Pipeline.releaseModel();
                    render();
                });
                actions.addView(use, ui.lp(Ui.WRAP, ui.dp(44)));
            }
            TextView del = ui.button("حذف", Ui.PLAIN, R.drawable.ic_delete);
            del.setOnClickListener(v -> confirmDelete(m));
            LinearLayout.LayoutParams dp = ui.lp(Ui.WRAP, ui.dp(44));
            dp.setMarginStart(ui.dp(8));
            actions.addView(del, dp);
        }
        c.addView(actions, ui.lpMargins(Ui.MATCH, Ui.WRAP, 12, 0));
        return c;
    }

    private void confirmDelete(Models.Info m) {
        if (Jobs.hasWork()) {
            ui.toast("تا پایان تبدیل‌های در جریان صبر کنید.");
            return;
        }
        ui.show(ui.dialog().setTitle("حذف مدل؟")
                .setMessage(m.title + " (" + m.name + ") از گوشی پاک می‌شود. برای استفادهٔ دوباره باید دوباره دانلودش کنید.")
                .setPositiveButton("حذف", (d, w) -> {
                    Pipeline.releaseModel();
                    //noinspection ResultOfMethodCallIgnored
                    Models.file(this, m).delete();
                    render();
                })
                .setNegativeButton("انصراف", null));
    }

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try {
            startActivityForResult(i, IMPORT);
        } catch (android.content.ActivityNotFoundException e) {
            ui.toast("برنامهٔ انتخاب فایل در گوشی پیدا نشد.");
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != IMPORT || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        final Downloads.State st = new Downloads.State();
        LinearLayout box = ui.column();
        box.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0);
        ProgressBar pb = ui.progress();
        pb.setIndeterminate(true);
        box.addView(pb);
        TextView t = ui.caption("در حال کپی…");
        box.addView(t, ui.lpMargins(Ui.MATCH, Ui.WRAP, 8, 0));
        AlertDialog dlg = ui.show(ui.dialog().setTitle("وارد کردن مدل").setView(box).setCancelable(false)
                .setNegativeButton("لغو", (d, w) -> st.cancel = true));
        new Thread(() -> {
            String err = null;
            try {
                Pipeline.releaseModel();
                Downloads.importModel(this, uri, st);
            } catch (IOException e) {
                err = String.valueOf(e.getMessage()).contains("not a model")
                        ? "این فایل مدل whisper.cpp نیست. فایلی با پسوند .bin از مخزن ggerganov/whisper.cpp لازم است."
                        : st.cancel ? null : "کپی فایل انجام نشد.";
            }
            final String e2 = err;
            runOnUiThread(() -> {
                if (dlg.isShowing()) dlg.dismiss();
                if (e2 != null) ui.toastLong(e2);
                else if (!st.cancel) ui.toast("مدل وارد شد و انتخاب شد.");
                render();
            });
        }).start();
        // show the copied size while it runs
        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (!dlg.isShowing()) return;
            t.setText("در حال کپی… " + Formats.size(st.done));
            list.postDelayed(tick[0], 500);
        };
        list.postDelayed(tick[0], 500);
    }
}
