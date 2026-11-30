package io.github.samaliyan.voxa;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.icu.text.SimpleDateFormat;
import android.icu.util.ULocale;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Home: running work, the list of transcripts, and the button for a new recording. */
public final class MainActivity extends Activity {
    private static final int PICK = 1, NOTIF = 2;

    private Ui ui;
    private LinearLayout jobsBox, listBox, setupBox;
    private EditText search;
    private View emptyState, listHeader;
    private final Handler main = new Handler(Looper.getMainLooper());
    private List<Transcript.Summary> summaries = new ArrayList<>();
    private String shownKey = "";
    private boolean loading;
    private Updater updater;
    private final Runnable onChange = this::onChange;
    private long lastListLoad;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this);
        ui.applyWindow(this);
        updater = new Updater(this, ui);
        build();
        if (b == null) handleIntent(getIntent());     // not again after rotation
        if (System.currentTimeMillis() - new Prefs(this).lastUpdateCheck() > 24L * 3600 * 1000) updater.check(true);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override protected void onResume() {
        super.onResume();
        Jobs.addListener(onChange);
        renderJobs();
        renderSetup();
        loadList(true);
    }

    @Override protected void onPause() {
        Jobs.removeListener(onChange);
        super.onPause();
    }

    @Override protected void onDestroy() {
        updater.destroy();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ layout

    private void build() {
        FrameLayout root = new FrameLayout(this);
        LinearLayout col = ui.column();
        root.addView(col, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));

        LinearLayout top = ui.row();
        top.setPadding(ui.dp(20), ui.dp(18), ui.dp(8), ui.dp(6));
        LinearLayout titles = ui.column();
        TextView t = ui.text(26, ui.text, Ui.bold());
        t.setText("Voxa");
        titles.addView(t);
        titles.addView(ui.caption("صدای ضبط‌شده را به متن تبدیل کنید"));
        top.addView(titles, ui.lpWeight());
        ImageView settings = ui.iconButton(R.drawable.ic_tune, ui.text, "تنظیمات");
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        top.addView(settings);
        col.addView(top);

        LinearLayout content = ui.column();
        content.setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(110));

        setupBox = ui.column();
        content.addView(setupBox);
        jobsBox = ui.column();
        content.addView(jobsBox);

        listHeader = buildSearch();
        content.addView(listHeader);
        listBox = ui.column();
        content.addView(listBox);
        emptyState = buildEmpty();
        content.addView(emptyState);

        ScrollView sv = ui.scroll(content);
        col.addView(sv, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1f));

        TextView fab = ui.button("فایل صوتی جدید", Ui.PRIMARY, R.drawable.ic_add);
        fab.setTextSize(16);
        fab.setElevation(ui.dp(6));
        fab.setPadding(ui.dp(22), 0, ui.dp(24), 0);
        fab.setOnClickListener(v -> pick());
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(Ui.WRAP, ui.dp(56), Gravity.BOTTOM | Gravity.END);
        fp.setMargins(ui.dp(20), 0, ui.dp(20), ui.dp(24));
        root.addView(fab, fp);
        setContentView(root);
    }

    private View buildSearch() {
        LinearLayout box = ui.column();
        LinearLayout r = ui.row();
        r.setBackground(ui.round(ui.surface, 24));
        r.setPadding(ui.dp(14), 0, ui.dp(8), 0);
        ImageView ic = new ImageView(this);
        ic.setImageDrawable(ui.icon(R.drawable.ic_search, ui.sub));
        r.addView(ic, ui.lp(ui.dp(22), ui.dp(22)));
        search = new EditText(this);
        search.setHint("جستجو در متن‌ها");
        search.setHintTextColor(ui.sub);
        search.setTextColor(ui.text);
        search.setTypeface(Ui.regular());
        search.setTextSize(15);
        search.setBackground(null);
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setPadding(ui.dp(10), ui.dp(12), ui.dp(10), ui.dp(12));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }

            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }

            @Override public void afterTextChanged(Editable s) {
                renderList();
            }
        });
        r.addView(search, ui.lpWeight());
        box.addView(r, ui.lpMargins(Ui.MATCH, Ui.WRAP, 10, 4));
        return box;
    }

    private View buildEmpty() {
        LinearLayout e = ui.column();
        e.setGravity(Gravity.CENTER_HORIZONTAL);
        e.setPadding(ui.dp(24), ui.dp(48), ui.dp(24), ui.dp(24));
        e.addView(ui.iconCircle(R.drawable.ic_mic, 96, ui.accent, ui.accentSoft));
        TextView h = ui.text(19, ui.text, Ui.bold());
        h.setText("هنوز متنی نساخته‌اید");
        h.setGravity(Gravity.CENTER);
        e.addView(h, ui.lpMargins(Ui.WRAP, Ui.WRAP, 20, 6));
        TextView p = ui.text(14.5f, ui.sub, Ui.regular());
        p.setText("فایلی را که با ضبط صدای گوشی گرفته‌اید انتخاب کنید، یا در برنامهٔ ضبط صدا روی «اشتراک‌گذاری» بزنید و Voxa را انتخاب کنید.");
        p.setGravity(Gravity.CENTER);
        p.setLineSpacing(0, 1.35f);
        e.addView(p);
        TextView b = ui.button("انتخاب فایل صوتی", Ui.TONAL, R.drawable.ic_folder);
        b.setOnClickListener(v -> pick());
        e.addView(b, ui.lpMargins(Ui.WRAP, ui.dp(48), 20, 0));
        return e;
    }

    // ------------------------------------------------------------------ setup hint

    private void renderSetup() {
        setupBox.removeAllViews();
        Prefs p = new Prefs(this);
        boolean model = Models.active(this) != null, key = !p.groqKey().isEmpty() || !p.geminiKey().isEmpty();
        boolean downloading = Downloads.anyRunning();
        if (model || key) return;
        LinearLayout c = ui.card();
        c.setBackground(ui.round(ui.accentSoft, 22));
        TextView h = ui.text(16, ui.text, Ui.bold());
        h.setText(downloading ? "در حال دانلود مدل آفلاین" : "یک قدم تا شروع");
        c.addView(h);
        TextView d = ui.text(14, ui.text, Ui.regular());
        d.setLineSpacing(0, 1.3f);
        d.setText(downloading ? Downloads.runningSummary() + "\nدانلود در پس‌زمینه ادامه دارد."
                : "برای تبدیل بدون اینترنت، یک بار مدل Whisper را دانلود کنید. یا با کلید رایگان Groq یا Gemini، آنلاین تبدیل کنید.");
        c.addView(d, ui.lpMargins(Ui.MATCH, Ui.WRAP, 4, 12));
        LinearLayout r = ui.row();
        TextView m = ui.button(downloading ? "مشاهده" : "دانلود مدل", Ui.PRIMARY, R.drawable.ic_download);
        m.setOnClickListener(v -> startActivity(new Intent(this, ModelsActivity.class)));
        r.addView(m, ui.lp(Ui.WRAP, ui.dp(44)));
        if (!downloading) {
            TextView k = ui.button("کلید آنلاین", Ui.PLAIN, R.drawable.ic_key);
            k.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
            LinearLayout.LayoutParams kp = ui.lp(Ui.WRAP, ui.dp(44));
            kp.setMarginStart(ui.dp(8));
            r.addView(k, kp);
        }
        c.addView(r);
        setupBox.addView(c, ui.lpMargins(Ui.MATCH, Ui.WRAP, 6, 6));
    }

    // ------------------------------------------------------------------ jobs

    private void onChange() {
        renderJobs();
        long now = System.currentTimeMillis();
        if (now - lastListLoad > 1500) loadList(false);
        else main.postDelayed(() -> loadList(false), 1600);
    }

    private void renderJobs() {
        jobsBox.removeAllViews();
        for (Job j : Jobs.all()) jobsBox.addView(jobCard(j), ui.lpMargins(Ui.MATCH, Ui.WRAP, 6, 6));
    }

    private View jobCard(Job j) {
        LinearLayout c = ui.card();
        GradientDrawable bg = ui.outline(ui.surface, ui.accent, 22);
        c.setBackground(ui.ripple(bg, 22));
        c.setOnClickListener(v -> openTranscript(j.id));
        LinearLayout r = ui.row();
        r.addView(ui.iconCircle(j.stage == Job.QUEUED ? R.drawable.ic_clock : R.drawable.ic_audio, 42, ui.accent, ui.accentSoft));
        LinearLayout t = ui.column();
        t.setPadding(ui.dp(12), 0, ui.dp(4), 0);
        TextView n = ui.text(15.5f, ui.text, Ui.medium());
        n.setText(j.title);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        n.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        t.addView(n);
        t.addView(ui.caption(j.statusLine()));
        r.addView(t, ui.lpWeight());
        ImageView stop = ui.iconButton(R.drawable.ic_close, ui.sub, "توقف");
        stop.setOnClickListener(v -> confirmCancel(j));
        r.addView(stop);
        c.addView(r);
        if (j.stage != Job.QUEUED) {
            ProgressBar p = ui.progress();
            p.setProgress(Math.round(j.progress * 1000));
            c.addView(p, ui.lpMargins(Ui.MATCH, ui.dp(6), 12, 0));
        }
        if (j.lastText != null && !j.lastText.isEmpty()) {
            TextView live = ui.text(13.5f, ui.sub, Ui.regular());
            live.setText("«" + j.lastText + "»");
            live.setMaxLines(2);
            live.setEllipsize(TextUtils.TruncateAt.END);
            live.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
            c.addView(live, ui.lpMargins(Ui.MATCH, Ui.WRAP, 10, 0));
        }
        return c;
    }

    private void confirmCancel(Job j) {
        boolean running = j == Jobs.current();
        ui.show(ui.dialog()
                .setTitle(running ? "توقف تبدیل؟" : "حذف از صف؟")
                .setMessage(running ? "متنی که تا اینجا آماده شده نگه داشته می‌شود و بعداً می‌توانید ادامه دهید." : j.title)
                .setPositiveButton(running ? "توقف" : "حذف از صف", (d, w) -> Jobs.cancel(j.id))
                .setNegativeButton("ادامه بده", null));
    }

    // ------------------------------------------------------------------ list

    private void loadList(boolean force) {
        if (loading && !force) return;
        loading = true;
        lastListLoad = System.currentTimeMillis();
        new Thread(() -> {
            List<Transcript.Summary> l = Store.list(this);
            main.post(() -> {
                loading = false;
                if (isFinishing()) return;
                summaries = l;
                renderList();
            });
        }, "list").start();
    }

    private void renderList() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        StringBuilder key = new StringBuilder(q);
        List<Transcript.Summary> shown = new ArrayList<>();
        for (Transcript.Summary s : summaries) {
            if (Jobs.find(s.id) != null) continue;      // shown as a job card at the top
            if (!q.isEmpty() && !s.title.toLowerCase(Locale.ROOT).contains(q) && !s.preview.toLowerCase(Locale.ROOT).contains(q)) continue;
            shown.add(s);
            key.append('|').append(s.id).append(s.status).append(s.title).append(s.preview.length());
        }
        boolean any = !summaries.isEmpty();
        listHeader.setVisibility(any ? View.VISIBLE : View.GONE);
        emptyState.setVisibility(any || !Jobs.all().isEmpty() ? View.GONE : View.VISIBLE);
        if (key.toString().equals(shownKey)) return;
        shownKey = key.toString();
        listBox.removeAllViews();
        if (any && shown.isEmpty() && !q.isEmpty()) {
            TextView none = ui.caption("چیزی پیدا نشد.");
            none.setPadding(ui.dp(8), ui.dp(16), ui.dp(8), 0);
            listBox.addView(none);
        }
        for (Transcript.Summary s : shown) listBox.addView(row(s), ui.lpMargins(Ui.MATCH, Ui.WRAP, 6, 6));
    }

    private static final SimpleDateFormat DATE = new SimpleDateFormat("d MMMM y · HH:mm", new ULocale("fa_IR@calendar=persian"));

    static String date(long t) {
        synchronized (DATE) {
            return DATE.format(new Date(t));
        }
    }

    private View row(Transcript.Summary s) {
        LinearLayout c = ui.card();
        c.setBackground(ui.ripple(ui.round(ui.surface, 22), 22));
        c.setOnClickListener(v -> openTranscript(s.id));
        c.setOnLongClickListener(v -> {
            options(s);
            return true;
        });
        LinearLayout r = ui.row();
        TextView n = ui.text(16, ui.text, Ui.bold());
        n.setText(s.title);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        n.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        r.addView(n, ui.lpWeight());
        TextView badge = statusBadge(s);
        if (badge != null) {
            LinearLayout.LayoutParams bp = ui.lp(Ui.WRAP, Ui.WRAP);
            bp.setMarginStart(ui.dp(8));
            r.addView(badge, bp);
        }
        c.addView(r);
        List<String> meta = new ArrayList<>();
        meta.add(date(s.created));
        if (s.durationMs > 0) meta.add(Formats.duration(s.durationMs));
        if (!s.language.isEmpty() && !"auto".equals(s.language)) meta.add(Lang.label(s.language));
        meta.add(Prefs.OFFLINE.equals(s.engine) ? "آفلاین" : Prefs.GEMINI.equals(s.engine) ? "Gemini" : "آنلاین");
        TextView m = ui.caption(TextUtils.join(" · ", meta));
        c.addView(m, ui.lpMargins(Ui.MATCH, Ui.WRAP, 2, 0));
        if (!s.preview.isEmpty()) {
            TextView p = ui.text(14.5f, ui.sub, Ui.regular());
            p.setText(s.preview);
            p.setMaxLines(2);
            p.setEllipsize(TextUtils.TruncateAt.END);
            p.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
            p.setLineSpacing(0, 1.3f);
            c.addView(p, ui.lpMargins(Ui.MATCH, Ui.WRAP, 8, 0));
        }
        return c;
    }

    private TextView statusBadge(Transcript.Summary s) {
        Job j = Jobs.find(s.id);
        if (j != null) return ui.badge(j == Jobs.current() ? "در حال تبدیل" : "در صف", ui.accent, ui.accentSoft);
        switch (s.status) {
            case Transcript.FAILED: return ui.badge("ناموفق", ui.danger, ui.dangerSoft);
            case Transcript.CANCELLED: return ui.badge("لغو شد", ui.sub, ui.surface2);
            case Transcript.INTERRUPTED:
            case Transcript.RUNNING: return ui.badge("نیمه‌کاره", ui.warn, ui.warnSoft);
            default: return null;
        }
    }

    private void options(Transcript.Summary s) {
        String[] items = {"باز کردن", "تغییر نام", "حذف"};
        ui.show(ui.dialog().setTitle(s.title).setItems(items, (d, w) -> {
            if (w == 0) openTranscript(s.id);
            else if (w == 1) rename(this, ui, s.id, s.title, this::reload);
            else confirmDelete(this, ui, s.id, s.title, this::reload);
        }));
    }

    private void reload() {
        loadList(true);
    }

    static void rename(Activity a, Ui ui, long id, String current, Runnable done) {
        EditText e = new EditText(a);
        e.setText(current);
        e.setSelectAllOnFocus(true);
        e.setTypeface(Ui.regular());
        e.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        FrameLayout f = new FrameLayout(a);
        f.setPadding(ui.dp(22), ui.dp(8), ui.dp(22), 0);
        f.addView(e);
        ui.show(ui.dialog().setTitle("تغییر نام").setView(f)
                .setPositiveButton("ذخیره", (d, w) -> {
                    String n = e.getText().toString().trim();
                    if (n.isEmpty()) return;
                    new Thread(() -> {
                        Transcript t = Store.load(a, id);
                        if (t != null) {
                            t.title = n;
                            Store.save(a, t);
                        }
                        a.runOnUiThread(done);
                    }).start();
                })
                .setNegativeButton("انصراف", null));
    }

    static void confirmDelete(Activity a, Ui ui, long id, String title, Runnable done) {
        ui.show(ui.dialog().setTitle("حذف متن؟")
                .setMessage("«" + title + "» و فایل صوتی آن از گوشی پاک می‌شود.")
                .setPositiveButton("حذف", (d, w) -> {
                    Jobs.cancel(id);
                    new Thread(() -> {
                        Store.delete(a, id);
                        a.runOnUiThread(done);
                    }).start();
                })
                .setNegativeButton("انصراف", null));
    }

    private void openTranscript(long id) {
        startActivity(new Intent(this, TranscriptActivity.class).putExtra(TranscriptActivity.EXTRA_ID, id));
    }

    // ------------------------------------------------------------------ new files

    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*", "application/ogg"});
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, PICK);
        } catch (android.content.ActivityNotFoundException e) {
            ui.toast("برنامهٔ انتخاب فایل در گوشی پیدا نشد.");
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK || res != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        if (!uris.isEmpty()) new NewJobSheet(this, uris).show();
    }

    @SuppressWarnings("deprecation")
    private void handleIntent(Intent i) {
        if (i == null) return;
        List<Uri> uris = new ArrayList<>();
        String action = i.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            Uri u = Build.VERSION.SDK_INT >= 33 ? i.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class) : i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> l = Build.VERSION.SDK_INT >= 33 ? i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri.class)
                    : i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) uris.addAll(l);
        } else if (Intent.ACTION_VIEW.equals(action) && i.getData() != null) {
            uris.add(i.getData());
        }
        if (uris.isEmpty() && i.getClipData() != null) {
            for (int k = 0; k < i.getClipData().getItemCount(); k++) {
                Uri u = i.getClipData().getItemAt(k).getUri();
                if (u != null) uris.add(u);
            }
        }
        if (uris.isEmpty()) return;
        setIntent(new Intent(this, MainActivity.class));     // not again after rotation
        new NewJobSheet(this, uris).show();
    }

    /** Android 13+: asks once, so the "text is ready" notification can be shown. */
    void askNotifications() {
        Prefs p = new Prefs(this);
        if (Build.VERSION.SDK_INT < 33 || p.notificationsAsked()) return;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return;
        p.setNotificationsAsked();
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIF);
    }
}
