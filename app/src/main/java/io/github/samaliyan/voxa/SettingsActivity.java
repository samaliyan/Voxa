package io.github.samaliyan.voxa;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;

/** Settings: engine, accuracy, Groq key, storage, about. */
public final class SettingsActivity extends Activity {
    private Ui ui;
    private Prefs p;
    private TextView modelValue, storageValue, geminiModelValue;
    private boolean loadingModels;
    private Updater updater;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this);
        ui.applyWindow(this);
        p = new Prefs(this);
        updater = new Updater(this, ui);

        LinearLayout root = ui.column();
        root.addView(ui.header(this, "تنظیمات"));
        LinearLayout c = ui.column();
        c.setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(32));

        // engine
        c.addView(ui.section("روش پیش‌فرض تبدیل"));
        LinearLayout engineCard = ui.card();
        engineCard.addView(ui.segmented(Prefs.ENGINE_PICKER, Prefs.engineIndex(p.engine()), i -> p.setEngine(Prefs.ENGINES[i])));
        TextView ex = ui.caption("آفلاین: بدون اینترنت و کاملاً خصوصی، سرعت به قدرت گوشی بستگی دارد.\n"
                + "Groq: خیلی سریع، با کلید رایگان؛ هر جمله را به یک زبان می‌نویسد.\n"
                + "Gemini: برای کلاس‌های دو زبانه؛ کلمه‌های هر زبان را به همان زبان می‌نویسد. صدا برای سرویس فرستاده می‌شود.");
        ex.setLineSpacing(0, 1.3f);
        engineCard.addView(ex, ui.lpMargins(Ui.MATCH, Ui.WRAP, 10, 0));
        c.addView(engineCard);

        // offline
        c.addView(ui.section("تبدیل آفلاین"));
        LinearLayout off = ui.card();
        modelValue = ui.text(14, ui.accent, Ui.medium());
        LinearLayout modelRow = ui.settingRow("مدل‌های آفلاین", "دانلود، وارد کردن و انتخاب مدل", modelValue);
        modelRow.setBackground(ui.ripple(ui.round(0, 12), 12));
        modelRow.setOnClickListener(v -> startActivity(new Intent(this, ModelsActivity.class)));
        off.addView(modelRow);
        off.addView(ui.divider());
        TextView ql = ui.text(15.5f, ui.text, Ui.medium());
        ql.setText("دقت");
        ql.setPadding(ui.dp(4), ui.dp(12), 0, ui.dp(8));
        off.addView(ql);
        off.addView(ui.segmented(new String[]{"متعادل", "دقیق (کندتر)"}, p.accurate() ? 1 : 0, i -> p.setAccurate(i == 1)));
        TextView qe = ui.caption("حالت دقیق چند حدس را با هم مقایسه می‌کند (beam search)؛ کمی دقیق‌تر و حدود دو برابر کندتر است.");
        qe.setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(10));
        off.addView(qe);
        off.addView(ui.divider());
        TextView tl = ui.text(15.5f, ui.text, Ui.medium());
        tl.setText("تعداد هسته‌های پردازنده");
        tl.setPadding(ui.dp(4), ui.dp(12), 0, ui.dp(8));
        off.addView(tl);
        final int[] threadValues = {0, 2, 4, 6, 8};
        int ti = 0;
        for (int i = 0; i < threadValues.length; i++) if (threadValues[i] == p.threads()) ti = i;
        off.addView(ui.segmented(new String[]{"خودکار", "۲", "۴", "۶", "۸"}, ti, i -> p.setThreads(threadValues[i])));
        TextView te = ui.caption("«خودکار» برای بیشتر گوشی‌ها بهترین است (" + Formats.fa(String.valueOf(Pipeline.autoThreads()))
                + " هسته روی این گوشی). هستهٔ بیشتر همیشه سریع‌تر نیست و گوشی را گرم‌تر می‌کند.");
        te.setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(4));
        off.addView(te);
        c.addView(off);

        // online
        c.addView(ui.section("تبدیل آنلاین با Gemini (کلاس‌های دو زبانه)"));
        LinearLayout geminiCard = keyCard(p.geminiKey(), "Gemini API key", p::setGeminiKey, k -> new Gemini(k).test(),
                "Gemini گوگل کلمه‌های آلمانی یا انگلیسی وسط جملهٔ فارسی را به همان زبان می‌نویسد؛ برای کلاس زبان بهترین است.\n"
                        + "کلید رایگان: در aistudio.google.com/apikey با حساب گوگل وارد شوید، «Create API key» را بزنید و کلید را اینجا بچسبانید. "
                        + "پلن رایگان در روز تعداد محدودی درخواست دارد (هر درخواست تا ۱۵ دقیقه صدا؛ یک کلاس یک‌ساعته حدود ۴ درخواست). در ایران VPN لازم است.",
                "باز کردن aistudio.google.com", "https://aistudio.google.com/apikey");
        geminiCard.addView(ui.divider());
        geminiModelValue = ui.text(14, ui.accent, Ui.medium());
        geminiModelValue.setTextDirection(View.TEXT_DIRECTION_LTR);
        LinearLayout gm = ui.settingRow("مدل Gemini",
                "«خودکار» جدیدترین مدل Flash را انتخاب می‌کند. مدل‌های Transcribe مخصوص تبدیل گفتار به متن هستند.", geminiModelValue);
        gm.setBackground(ui.ripple(ui.round(0, 12), 12));
        gm.setOnClickListener(v -> chooseGeminiModel());
        geminiCard.addView(gm);
        c.addView(geminiCard);

        c.addView(ui.section("تبدیل آنلاین با Groq"));
        c.addView(keyCard(p.groqKey(), "gsk_…", p::setGroqKey, k -> new Groq(k).test(),
                "Whisper روی Groq؛ خیلی سریع (یک ساعت صدا در یکی دو دقیقه).\n"
                        + "کلید رایگان: در console.groq.com/keys با حساب گوگل وارد شوید، «Create API Key» را بزنید و کلیدی را که با gsk_ شروع می‌شود اینجا بچسبانید. پلن رایگان روزانه چند ساعت صدا را تبدیل می‌کند.",
                "باز کردن console.groq.com", "https://console.groq.com/keys"));

        // general
        c.addView(ui.section("عمومی"));
        LinearLayout gen = ui.card();
        Switch silence = ui.toggle();
        silence.setChecked(p.skipSilence());
        silence.setOnCheckedChangeListener((x, on2) -> p.setSkipSilence(on2));
        gen.addView(ui.settingRow("رد کردن سکوت‌ها", "بخش‌های بی‌صدا تبدیل نمی‌شوند: سریع‌تر، و جلوی متن‌های ساختگی Whisper در سکوت گرفته می‌شود.", silence));
        gen.addView(ui.divider());
        Switch keep = ui.toggle();
        keep.setChecked(p.keepAudio());
        keep.setOnCheckedChangeListener((x, on2) -> p.setKeepAudio(on2));
        gen.addView(ui.settingRow("نگه‌داشتن فایل صوتی", "برای گوش دادن هم‌زمان با متن و تبدیل دوباره. خاموش: فایل پس از تبدیل پاک می‌شود.", keep));
        gen.addView(ui.divider());
        storageValue = ui.text(14, ui.sub, Ui.medium());
        LinearLayout st = ui.settingRow("فضای فایل‌های صوتی", "فایل‌های صوتی همهٔ متن‌ها؛ متن‌ها پاک نمی‌شوند.", storageValue);
        st.setBackground(ui.ripple(ui.round(0, 12), 12));
        st.setOnClickListener(v -> clearAudio());
        gen.addView(st);
        c.addView(gen);

        // about
        c.addView(ui.section("دربارهٔ برنامه"));
        LinearLayout ab = ui.card();
        TextView ver = ui.text(15.5f, ui.text, Ui.medium());
        ver.setText("Voxa " + Formats.fa(updater.versionName()));
        ab.addView(ver);
        TextView credits = ui.caption("تبدیل گفتار با Whisper (OpenAI) و whisper.cpp؛ تشخیص گفتار با Silero VAD؛ قلم وزیرمتن. همه متن‌باز.");
        credits.setLineSpacing(0, 1.3f);
        ab.addView(credits, ui.lpMargins(Ui.MATCH, Ui.WRAP, 4, 10));
        LinearLayout ar = ui.row();
        TextView upd = ui.button("بررسی به‌روزرسانی", Ui.TONAL, R.drawable.ic_refresh);
        upd.setOnClickListener(v -> updater.check(false));
        ar.addView(upd, ui.lp(Ui.WRAP, ui.dp(44)));
        TextView gh = ui.button("GitHub", Ui.PLAIN, 0);
        gh.setOnClickListener(v -> openUrl(Updater.REPO_URL));
        LinearLayout.LayoutParams gp = ui.lp(Ui.WRAP, ui.dp(44));
        gp.setMarginStart(ui.dp(8));
        ar.addView(gh, gp);
        ab.addView(ar);
        TextView sys = ui.caption("");
        sys.setTextSize(11);
        sys.setTextDirection(View.TEXT_DIRECTION_LTR);
        ab.addView(sys, ui.lpMargins(Ui.MATCH, Ui.WRAP, 12, 0));
        c.addView(ab);
        new Thread(() -> {
            String info = Pipeline.loadEngine(this) ? Whisper.systemInfo() : "engine: " + Whisper.loadError();
            runOnUiThread(() -> sys.setText(info.trim()));
        }).start();

        root.addView(ui.scroll(c), new LinearLayout.LayoutParams(Ui.MATCH, 0, 1f));
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        refreshValues();
    }

    private void refreshValues() {
        Models.Info m = Models.active(this);
        modelValue.setText(m != null ? m.name : "دانلود نشده");
        modelValue.setTextColor(m != null ? ui.accent : ui.warn);
        String gmodel = p.geminiModel();
        geminiModelValue.setText(gmodel.isEmpty() ? "خودکار" : gmodel);
        new Thread(() -> {
            long n = Store.folderSize(Store.audioDir(this));
            runOnUiThread(() -> storageValue.setText(Formats.size(n)));
        }).start();
    }

    @Override protected void onDestroy() {
        updater.destroy();
        super.onDestroy();
    }

    private void clearAudio() {
        ui.show(ui.dialog().setTitle("پاک کردن فایل‌های صوتی؟")
                .setMessage("فایل‌های صوتی متن‌های تمام‌شده پاک می‌شوند. متن‌ها می‌مانند، ولی پخش هم‌زمان و تبدیل دوباره ممکن نخواهد بود.")
                .setPositiveButton("پاک کردن", (d, w) -> new Thread(() -> {
                    for (Transcript.Summary s : Store.list(this)) {
                        if (Jobs.find(s.id) != null) continue;
                        Transcript t = Store.load(this, s.id);
                        if (t == null || t.audio.isEmpty() || !Transcript.DONE.equals(t.status)) continue;
                        File a = Store.audioFile(this, t);
                        //noinspection ResultOfMethodCallIgnored
                        if (a != null) a.delete();
                        t.audio = "";
                        Store.save(this, t);
                    }
                    runOnUiThread(this::refreshValues);
                }).start())
                .setNegativeButton("انصراف", null));
    }

    /** Lists the models of the saved key and lets one be chosen ("automatic" first). */
    private void chooseGeminiModel() {
        String key = p.geminiKey();
        if (key.isEmpty()) {
            ui.toast("اول کلید Gemini را وارد و ذخیره کنید.");
            return;
        }
        if (loadingModels) return;
        loadingModels = true;
        geminiModelValue.setText("در حال دریافت…");
        new Thread(() -> {
            java.util.List<String> models = null;
            String err = null;
            try {
                models = new Gemini(key).listModels();
                if (models.isEmpty()) err = "این کلید به مدل مناسبی از Gemini دسترسی ندارد.";
            } catch (Groq.Fatal f) {
                err = f.getMessage();
            } catch (Groq.Wait w) {
                err = "محدودیت سرعت Gemini؛ کمی بعد دوباره امتحان کنید.";
            } catch (java.io.IOException e) {
                err = "اتصال به Gemini برقرار نشد. اینترنت و VPN را بررسی کنید.";
            }
            final java.util.List<String> list = models;
            final String error = err;
            runOnUiThread(() -> {
                loadingModels = false;
                if (isFinishing() || isDestroyed()) return;
                refreshValues();
                if (error != null) {
                    ui.toastLong(error);
                    return;
                }
                String[] items = new String[list.size() + 1];
                items[0] = "خودکار (جدیدترین Flash)";
                int sel = 0;
                for (int i = 0; i < list.size(); i++) {
                    items[i + 1] = list.get(i);
                    if (list.get(i).equals(p.geminiModel())) sel = i + 1;
                }
                if (sel == 0 && !p.geminiModel().isEmpty()) {
                    ui.toastLong("مدل قبلی (" + p.geminiModel() + ") دیگر در فهرست این کلید نیست.");
                }
                ui.show(ui.dialog().setTitle("مدل Gemini").setSingleChoiceItems(items, sel, (d, w) -> {
                    p.setGeminiModel(w == 0 ? "" : items[w]);
                    refreshValues();
                    d.dismiss();
                }).setNegativeButton("انصراف", null));
            });
        }).start();
    }

    private void openUrl(String u) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
        } catch (android.content.ActivityNotFoundException e) {
            ui.toast(u);
        }
    }

    interface KeyTest {
        /** @return null when the key works, else a message */
        String test(String key);
    }

    /** A key field with show, save-and-test, help text and a link to where the key is made. */
    private LinearLayout keyCard(String value, String hint, java.util.function.Consumer<String> save, KeyTest tester,
                                 String helpText, String linkText, String url) {
        LinearLayout on = ui.card();
        TextView kl = ui.text(15.5f, ui.text, Ui.medium());
        kl.setText("کلید API");
        on.addView(kl);
        LinearLayout kr = ui.row();
        kr.setBackground(ui.round(ui.surface2, 14));
        kr.setPadding(ui.dp(12), 0, ui.dp(4), 0);
        EditText key = new EditText(this);
        key.setText(value);
        key.setHint(hint);
        key.setHintTextColor(ui.sub);
        key.setTextColor(ui.text);
        key.setTextSize(14);
        key.setSingleLine(true);
        key.setBackground(null);
        key.setTextDirection(View.TEXT_DIRECTION_LTR);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setPadding(0, ui.dp(12), 0, ui.dp(12));
        kr.addView(key, ui.lpWeight());
        ImageView eye = ui.iconButton(R.drawable.ic_eye, ui.sub, "نمایش کلید");
        eye.setOnClickListener(v -> {
            boolean hidden = (key.getInputType() & InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0;
            key.setInputType(InputType.TYPE_CLASS_TEXT | (hidden ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            key.setSelection(key.getText().length());
        });
        kr.addView(eye);
        on.addView(kr, ui.lpMargins(Ui.MATCH, Ui.WRAP, 8, 8));
        LinearLayout kb = ui.row();
        TextView saveKey = ui.button("ذخیره و آزمایش", Ui.PRIMARY, R.drawable.ic_check);
        final TextView keyStatus = ui.caption("");
        saveKey.setOnClickListener(v -> {
            String k = key.getText().toString().trim();
            save.accept(k);
            if (k.isEmpty()) {
                keyStatus.setText("کلید پاک شد.");
                return;
            }
            keyStatus.setTextColor(ui.sub);
            keyStatus.setText("در حال آزمایش…");
            new Thread(() -> {
                String err = tester.test(k);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    keyStatus.setTextColor(err == null ? ui.good : ui.danger);
                    keyStatus.setText(err == null ? "کلید درست است و ذخیره شد." : err);
                });
            }).start();
        });
        kb.addView(saveKey, ui.lp(Ui.WRAP, ui.dp(44)));
        on.addView(kb);
        on.addView(keyStatus, ui.lpMargins(Ui.MATCH, Ui.WRAP, 8, 0));
        TextView help = ui.caption(helpText);
        help.setLineSpacing(0, 1.3f);
        on.addView(help, ui.lpMargins(Ui.MATCH, Ui.WRAP, 8, 8));
        TextView open = ui.button(linkText, Ui.PLAIN, 0);
        open.setOnClickListener(v -> openUrl(url));
        on.addView(open, ui.lp(Ui.WRAP, ui.dp(40)));
        return on;
    }
}
