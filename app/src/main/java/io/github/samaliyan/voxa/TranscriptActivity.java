package io.github.samaliyan.voxa;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.view.Gravity;
import android.view.Menu;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** One transcript: the text in paragraphs, the recording to listen along, search and export. */
public final class TranscriptActivity extends Activity {
    static final String EXTRA_ID = "id";
    private static final int EXPORT_TXT = 11, EXPORT_SRT = 12, EXPORT_VTT = 13, EDIT = 14;
    private static final float[] SPEEDS = {1f, 1.25f, 1.5f, 2f, 0.75f};

    private Ui ui;
    private long id;
    private Transcript t;
    private final Handler main = new Handler(Looper.getMainLooper());

    private TextView titleView;
    private LinearLayout metaRow, banner, paragraphsBox, searchBar;
    private ScrollView scroll;
    private EditText searchField;
    private TextView searchCount;
    private final List<TextView> paraViews = new ArrayList<>();
    private List<Paragraphs.Paragraph> paras = new ArrayList<>();
    private int shownSegments = -1;
    private String shownEdited;
    private boolean showTimes = true;
    private float textSize;

    // player
    private LinearLayout playerBar;
    private MediaPlayer player;
    private boolean prepared;
    private ImageView playButton;
    private SeekBar seek;
    private TextView timeView, speedView;
    private int speedIdx;
    private int highlighted = -1;
    private boolean userSeeking;

    private final Runnable onChange = this::onJobsChanged;
    private long lastReload;
    private boolean reloadQueued;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updatePlayer();
            main.postDelayed(this, 250);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this);
        ui.applyWindow(this);
        id = getIntent().getLongExtra(EXTRA_ID, -1);
        textSize = getSharedPreferences("view", MODE_PRIVATE).getFloat("text_size", 17f);
        showTimes = getSharedPreferences("view", MODE_PRIVATE).getBoolean("times", true);
        build();
        reload();
    }

    @Override protected void onResume() {
        super.onResume();
        Jobs.addListener(onChange);
        reload();
    }

    @Override protected void onPause() {
        Jobs.removeListener(onChange);
        if (player != null && player.isPlaying()) {
            player.pause();
            updatePlayButton();
        }
        super.onPause();
    }

    @Override protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------ layout

    private void build() {
        LinearLayout root = ui.column();

        LinearLayout header = ui.row();
        header.setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(4));
        ImageView back = ui.iconButton(R.drawable.ic_back, ui.text, "بازگشت");
        back.setOnClickListener(v -> finish());
        header.addView(back);
        titleView = ui.text(18, ui.text, Ui.bold());
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        titleView.setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8));
        titleView.setOnClickListener(v -> {
            if (t != null) MainActivity.rename(this, ui, id, t.title, this::reload);
        });
        header.addView(titleView, ui.lpWeight());
        ImageView searchBtn = ui.iconButton(R.drawable.ic_search, ui.text, "جستجو");
        searchBtn.setOnClickListener(v -> toggleSearch());
        header.addView(searchBtn);
        ImageView copy = ui.iconButton(R.drawable.ic_copy, ui.text, "کپی متن");
        copy.setOnClickListener(v -> copyAll());
        header.addView(copy);
        ImageView more = ui.iconButton(R.drawable.ic_more, ui.text, "گزینه‌های بیشتر");
        more.setOnClickListener(this::menu);
        header.addView(more);
        root.addView(header);

        searchBar = ui.row();
        searchBar.setVisibility(View.GONE);
        searchBar.setBackground(ui.round(ui.surface, 24));
        searchBar.setPadding(ui.dp(14), 0, ui.dp(4), 0);
        searchField = new EditText(this);
        searchField.setHint("جستجو در این متن");
        searchField.setHintTextColor(ui.sub);
        searchField.setTextColor(ui.text);
        searchField.setTypeface(Ui.regular());
        searchField.setTextSize(15);
        searchField.setBackground(null);
        searchField.setSingleLine(true);
        searchField.setInputType(InputType.TYPE_CLASS_TEXT);
        searchField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }

            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }

            @Override public void afterTextChanged(Editable s) {
                applySearch();
            }
        });
        searchBar.addView(searchField, ui.lpWeight());
        searchCount = ui.caption("");
        searchBar.addView(searchCount);
        ImageView close = ui.iconButton(R.drawable.ic_close, ui.sub, "بستن جستجو");
        close.setOnClickListener(v -> toggleSearch());
        searchBar.addView(close);
        LinearLayout.LayoutParams sp = ui.lpMargins(Ui.MATCH, Ui.WRAP, 0, 6);
        sp.setMarginStart(ui.dp(16));
        sp.setMarginEnd(ui.dp(16));
        root.addView(searchBar, sp);

        LinearLayout content = ui.column();
        content.setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(32));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        metaRow = ui.row();
        hs.addView(metaRow);
        content.addView(hs);
        banner = ui.column();
        content.addView(banner, ui.lpMargins(Ui.MATCH, Ui.WRAP, 8, 0));
        paragraphsBox = ui.column();
        content.addView(paragraphsBox, ui.lpMargins(Ui.MATCH, Ui.WRAP, 8, 0));
        scroll = ui.scroll(content);
        root.addView(scroll, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1f));

        playerBar = buildPlayer();
        playerBar.setVisibility(View.GONE);
        root.addView(playerBar);
        setContentView(root);
    }

    private LinearLayout buildPlayer() {
        LinearLayout bar = ui.column();
        bar.setBackground(ui.round(ui.surface, 0));
        bar.setElevation(ui.dp(8));
        bar.setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(10));
        seek = new SeekBar(this);
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(ui.accent));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(ui.accent));
        seek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(ui.line));
        seek.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);       // time runs left to right
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser) timeView.setText(Formats.fa(Formats.clock(p) + " / " + Formats.clock(s.getMax())));
            }

            @Override public void onStartTrackingTouch(SeekBar s) {
                userSeeking = true;
            }

            @Override public void onStopTrackingTouch(SeekBar s) {
                userSeeking = false;
                seekTo(s.getProgress(), false);
            }
        });
        bar.addView(seek);
        LinearLayout r = ui.row();
        r.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        timeView = ui.caption("");
        timeView.setTextDirection(View.TEXT_DIRECTION_LTR);
        r.addView(timeView, ui.lpWeight());
        ImageView rew = ui.iconButton(R.drawable.ic_rewind, ui.text, "۵ ثانیه عقب");
        rew.setOnClickListener(v -> skip(-5000));
        r.addView(rew);
        playButton = new ImageView(this);
        playButton.setScaleType(ImageView.ScaleType.CENTER);
        playButton.setBackground(ui.ripple(ui.round(ui.accent, 28), 28));
        playButton.setContentDescription("پخش");
        playButton.setOnClickListener(v -> togglePlay());
        LinearLayout.LayoutParams pp = ui.lp(ui.dp(56), ui.dp(56));
        pp.setMargins(ui.dp(8), 0, ui.dp(8), 0);
        r.addView(playButton, pp);
        ImageView fwd = ui.iconButton(R.drawable.ic_forward, ui.text, "۵ ثانیه جلو");
        fwd.setOnClickListener(v -> skip(5000));
        r.addView(fwd);
        LinearLayout right = ui.row();
        right.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        speedView = ui.chip("۱×");
        speedView.setMinHeight(ui.dp(34));
        speedView.setOnClickListener(v -> cycleSpeed());
        right.addView(speedView);
        r.addView(right, ui.lpWeight());
        bar.addView(r);
        updatePlayButton();
        return bar;
    }

    // ------------------------------------------------------------------ data

    /** Progress is shown at once; the text is read again from storage at most every 1.5 s. */
    private void onJobsChanged() {
        if (t != null) renderBanner();
        long wait = 1500 - (System.currentTimeMillis() - lastReload);
        if (wait <= 0) {
            reload();
        } else if (!reloadQueued) {
            reloadQueued = true;
            main.postDelayed(() -> {
                reloadQueued = false;
                reload();
            }, wait);
        }
    }

    private void reload() {
        lastReload = System.currentTimeMillis();
        new Thread(() -> {
            Transcript x = Store.load(this, id);
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (x == null) {
                    if (t == null) {
                        ui.toast("این متن پیدا نشد.");
                        finish();
                    }
                    return;
                }
                t = x;
                render();
            });
        }, "load").start();
    }

    private void render() {
        titleView.setText(t.title);
        renderMeta();
        renderBanner();
        int n = t.segments.size();
        if (n != shownSegments || !TextUtils.equals(t.edited, shownEdited)) {
            shownSegments = n;
            shownEdited = t.edited;
            renderParagraphs();
        }
        setupPlayer();
    }

    private void renderMeta() {
        metaRow.removeAllViews();
        List<String> items = new ArrayList<>();
        items.add(MainActivity.date(t.created));
        if (t.durationMs > 0) items.add(Formats.duration(t.durationMs));
        String lang = t.effectiveLanguage();
        if (!lang.isEmpty() && !"auto".equals(lang)) items.add(Lang.label(lang));
        if (Prefs.ONLINE.equals(t.engine)) items.add("آنلاین · Groq");
        else {
            Models.Info m = Models.find(t.model);
            items.add("آفلاین" + (m != null ? " · " + m.name : ""));
        }
        if (t.processingMs > 0 && Transcript.DONE.equals(t.status)) items.add("پردازش در " + Formats.duration(t.processingMs));
        for (String s : items) {
            TextView c = ui.badge(s, ui.sub, ui.surface2);
            c.setTextSize(12.5f);
            LinearLayout.LayoutParams p = ui.lp(Ui.WRAP, Ui.WRAP);
            p.setMarginEnd(ui.dp(6));
            metaRow.addView(c, p);
        }
    }

    private void renderBanner() {
        banner.removeAllViews();
        Job j = Jobs.find(id);
        if (j != null) {
            LinearLayout c = ui.card();
            c.setBackground(ui.round(ui.accentSoft, 18));
            LinearLayout r = ui.row();
            TextView s = ui.text(14, ui.text, Ui.medium());
            s.setText(j == Jobs.current() ? j.statusLine() : "در صف تبدیل");
            r.addView(s, ui.lpWeight());
            TextView stop = ui.button(j == Jobs.current() ? "توقف" : "حذف از صف", Ui.PLAIN, 0);
            stop.setOnClickListener(v -> Jobs.cancel(id));
            r.addView(stop, ui.lp(Ui.WRAP, ui.dp(40)));
            c.addView(r);
            if (j == Jobs.current()) {
                ProgressBar p = ui.progress();
                p.setProgress(Math.round(j.progress * 1000));
                c.addView(p, ui.lpMargins(Ui.MATCH, ui.dp(6), 8, 0));
            }
            banner.addView(c);
            return;
        }
        boolean partial = Transcript.INTERRUPTED.equals(t.status) || Transcript.RUNNING.equals(t.status);
        boolean failed = Transcript.FAILED.equals(t.status) || Transcript.CANCELLED.equals(t.status);
        if (!partial && !failed && t.error.isEmpty() && t.edited == null) return;
        LinearLayout c = ui.card();
        int fg = failed ? ui.danger : partial ? ui.warn : ui.sub;
        c.setBackground(ui.round(failed ? ui.dangerSoft : partial ? ui.warnSoft : ui.surface2, 18));
        TextView m = ui.text(14, fg, Ui.medium());
        String msg;
        if (t.edited != null && !partial && !failed) msg = "متن ویرایش‌شدهٔ شما نمایش داده می‌شود.";
        else if (partial) msg = "تبدیل کامل نشد" + (t.segments.isEmpty() ? "." : "؛ بخشی که آماده شده در زیر است.") + (t.error.isEmpty() ? "" : "\n" + t.error);
        else if (Transcript.CANCELLED.equals(t.status)) msg = "تبدیل لغو شد.";
        else msg = t.error.isEmpty() ? "تبدیل انجام نشد." : t.error;
        m.setText(msg);
        m.setLineSpacing(0, 1.3f);
        c.addView(m);
        File audio = Store.audioFile(this, t);
        boolean hasAudio = audio != null && audio.isFile();
        LinearLayout r = ui.row();
        if (hasAudio && partial && t.resumeFromMs > 0) {
            TextView go = ui.button("ادامهٔ تبدیل", Ui.PRIMARY, R.drawable.ic_play);
            go.setOnClickListener(v -> {
                Intake.rerun(this, t, t.language, t.engine, true);
                reload();
            });
            r.addView(go, ui.lp(Ui.WRAP, ui.dp(42)));
        }
        if (hasAudio && (partial || failed)) {
            TextView again = ui.button("تبدیل دوباره", Ui.TONAL, R.drawable.ic_refresh);
            again.setOnClickListener(v -> rerunDialog());
            LinearLayout.LayoutParams ap = ui.lp(Ui.WRAP, ui.dp(42));
            ap.setMarginStart(ui.dp(8));
            r.addView(again, ap);
        }
        if (t.edited != null && !partial && !failed) {
            TextView orig = ui.button("بازگرداندن متن اصلی", Ui.PLAIN, 0);
            orig.setOnClickListener(v -> confirmRestore());
            r.addView(orig, ui.lp(Ui.WRAP, ui.dp(40)));
        }
        if (r.getChildCount() > 0) c.addView(r, ui.lpMargins(Ui.WRAP, Ui.WRAP, 10, 0));
        banner.addView(c);
    }

    private void renderParagraphs() {
        paragraphsBox.removeAllViews();
        paraViews.clear();
        highlighted = -1;
        if (t.edited != null) {
            paras = new ArrayList<>();
            for (String block : t.edited.split("\\n\\s*\\n")) {
                if (block.trim().isEmpty()) continue;
                Paragraphs.Paragraph p = new Paragraphs.Paragraph(-1, -1);
                p.text.append(block.trim());
                paras.add(p);
            }
        } else {
            paras = Paragraphs.build(t.segments);
        }
        if (paras.isEmpty() && Jobs.find(id) == null) {
            TextView e = ui.caption(t.error.isEmpty() ? "متنی وجود ندارد." : "");
            paragraphsBox.addView(e);
        }
        for (int i = 0; i < paras.size(); i++) {
            Paragraphs.Paragraph p = paras.get(i);
            LinearLayout block = ui.column();
            block.setPadding(0, ui.dp(10), 0, ui.dp(6));
            if (showTimes && p.startMs >= 0) {
                TextView time = ui.text(12.5f, ui.accent, Ui.medium());
                time.setText(Formats.fa(Formats.clock(p.startMs)));
                time.setTextDirection(View.TEXT_DIRECTION_LTR);
                time.setPadding(0, 0, 0, ui.dp(2));
                time.setOnClickListener(v -> seekTo(p.startMs, true));
                block.addView(time, ui.lp(Ui.WRAP, Ui.WRAP));
            }
            TextView tv = ui.text(textSize, ui.text, Ui.regular());
            tv.setText(p.text.toString());
            tv.setLineSpacing(0, 1.55f);
            tv.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
            tv.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
            tv.setGravity(Gravity.START);
            tv.setTextIsSelectable(true);
            tv.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
            block.addView(tv);
            paraViews.add(tv);
            paragraphsBox.addView(block);
        }
        applySearch();
    }

    // ------------------------------------------------------------------ player

    private void setupPlayer() {
        File audio = Store.audioFile(this, t);
        boolean show = audio != null && audio.isFile();
        playerBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show || player != null) return;
        player = new MediaPlayer();
        try {
            player.setDataSource(audio.getPath());
            player.setOnPreparedListener(mp -> {
                prepared = true;
                seek.setMax(mp.getDuration());
                updatePlayer();
            });
            player.setOnCompletionListener(mp -> updatePlayButton());
            player.setOnErrorListener((mp, what, extra) -> {
                playerBar.setVisibility(View.GONE);
                return true;
            });
            player.prepareAsync();
        } catch (IOException | RuntimeException e) {
            playerBar.setVisibility(View.GONE);
        }
    }

    private void togglePlay() {
        if (player == null || !prepared) return;
        if (player.isPlaying()) {
            player.pause();
            main.removeCallbacks(tick);
        } else {
            player.start();
            applySpeed();
            main.removeCallbacks(tick);
            main.post(tick);
        }
        updatePlayButton();
    }

    private void seekTo(long ms, boolean play) {
        if (player == null || !prepared) return;
        player.seekTo((int) Math.max(0, Math.min(ms, player.getDuration())));
        if (play && !player.isPlaying()) togglePlay();
        updatePlayer();
    }

    private void skip(int delta) {
        if (player == null || !prepared) return;
        seekTo(player.getCurrentPosition() + delta, false);
    }

    private void cycleSpeed() {
        speedIdx = (speedIdx + 1) % SPEEDS.length;
        String s = SPEEDS[speedIdx] == (int) SPEEDS[speedIdx] ? String.valueOf((int) SPEEDS[speedIdx])
                : String.format(Locale.ROOT, "%s", SPEEDS[speedIdx]);
        speedView.setText(Formats.fa(s) + "×");
        applySpeed();
    }

    private void applySpeed() {
        if (player == null || !prepared || !player.isPlaying()) return;
        try {
            PlaybackParams pp = player.getPlaybackParams();
            pp.setSpeed(SPEEDS[speedIdx]);
            player.setPlaybackParams(pp);
        } catch (RuntimeException ignored) {
            // some phones cannot change speed for some formats
        }
    }

    private void updatePlayButton() {
        boolean playing = player != null && player.isPlaying();
        playButton.setImageDrawable(ui.icon(playing ? R.drawable.ic_pause : R.drawable.ic_play, ui.onAccent));
        playButton.setContentDescription(playing ? "توقف پخش" : "پخش");
    }

    private void updatePlayer() {
        if (player == null || !prepared) return;
        int pos = player.getCurrentPosition();
        if (!userSeeking) {
            seek.setProgress(pos);
            timeView.setText(Formats.fa(Formats.clock(pos) + " / " + Formats.clock(player.getDuration())));
        }
        updatePlayButton();
        highlight(pos);
    }

    /** Marks the paragraph being played, and keeps it on screen. */
    private void highlight(long pos) {
        int idx = -1;
        for (int i = 0; i < paras.size(); i++) {
            Paragraphs.Paragraph p = paras.get(i);
            if (p.startMs < 0) break;
            if (p.startMs <= pos + 150) idx = i;
            else break;
        }
        if (idx == highlighted || idx >= paraViews.size()) return;
        if (highlighted >= 0 && highlighted < paraViews.size()) paraViews.get(highlighted).setBackground(null);
        highlighted = idx;
        if (idx < 0) return;
        TextView v = paraViews.get(idx);
        v.setBackground(ui.round(ui.accentSoft, 12));
        if (player != null && player.isPlaying()) {
            View block = (View) v.getParent();
            int top = block.getTop(), bottom = block.getBottom();
            int y = scroll.getScrollY(), h = scroll.getHeight();
            if (top < y || bottom > y + h) scroll.smoothScrollTo(0, Math.max(0, top - ui.dp(24)));
        }
    }

    // ------------------------------------------------------------------ search

    private void toggleSearch() {
        boolean show = searchBar.getVisibility() != View.VISIBLE;
        searchBar.setVisibility(show ? View.VISIBLE : View.GONE);
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (show) {
            searchField.requestFocus();
            if (imm != null) imm.showSoftInput(searchField, 0);
        } else {
            searchField.setText("");
            if (imm != null) imm.hideSoftInputFromWindow(searchField.getWindowToken(), 0);
        }
    }

    private void applySearch() {
        String q = searchField == null ? "" : searchField.getText().toString().trim();
        int count = 0;
        View first = null;
        String ql = q.toLowerCase(Locale.ROOT);
        for (TextView tv : paraViews) {
            String s = tv.getText().toString();
            SpannableString sp = new SpannableString(s);
            if (!q.isEmpty()) {
                String sl = s.toLowerCase(Locale.ROOT);
                int at = sl.indexOf(ql);
                while (at >= 0) {
                    sp.setSpan(new BackgroundColorSpan(ui.dark ? 0x66F0C46C : 0x88FFD54F), at, at + q.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    count++;
                    if (first == null) first = (View) tv.getParent();
                    at = sl.indexOf(ql, at + q.length());
                }
            }
            tv.setText(sp);
        }
        if (searchCount != null) searchCount.setText(q.isEmpty() ? "" : Formats.fa(String.valueOf(count)) + " مورد");
        if (first != null) {
            final View f = first;
            scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, f.getTop() - ui.dp(16))));
        }
    }

    // ------------------------------------------------------------------ actions

    private String plainText(boolean times) {
        if (t.edited != null) return t.edited.trim();
        return Formats.text(Paragraphs.build(t.segments), times);
    }

    private void copyAll() {
        if (t == null) return;
        String s = plainText(false);
        if (s.isEmpty()) {
            ui.toast("متنی برای کپی نیست.");
            return;
        }
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(t.title, s));
        ui.toast("متن کپی شد");
    }

    private void menu(View anchor) {
        if (t == null) return;
        PopupMenu pm = new PopupMenu(this, anchor);
        Menu m = pm.getMenu();
        m.add(0, 1, 0, "اشتراک‌گذاری متن");
        m.add(0, 2, 0, "ذخیره به‌صورت فایل متنی (TXT)");
        if (t.edited == null) {
            m.add(0, 3, 0, "ذخیره به‌صورت زیرنویس (SRT)");
            m.add(0, 4, 0, "ذخیره به‌صورت زیرنویس (VTT)");
        }
        m.add(0, 5, 0, showTimes ? "پنهان کردن زمان‌ها" : "نمایش زمان‌ها");
        m.add(0, 6, 0, "اندازهٔ متن");
        m.add(0, 7, 0, "ویرایش متن");
        m.add(0, 8, 0, "تغییر نام");
        File audio = Store.audioFile(this, t);
        if (audio != null && audio.isFile() && Jobs.find(id) == null) m.add(0, 9, 0, "تبدیل دوباره…");
        m.add(0, 10, 0, "حذف");
        pm.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: share(); break;
                case 2: export(EXPORT_TXT, "text/plain", "txt"); break;
                case 3: export(EXPORT_SRT, "application/x-subrip", "srt"); break;
                case 4: export(EXPORT_VTT, "text/vtt", "vtt"); break;
                case 5:
                    showTimes = !showTimes;
                    getSharedPreferences("view", MODE_PRIVATE).edit().putBoolean("times", showTimes).apply();
                    renderParagraphs();
                    break;
                case 6: textSizeDialog(); break;
                case 7: edit(); break;
                case 8: MainActivity.rename(this, ui, id, t.title, this::reload); break;
                case 9: rerunDialog(); break;
                case 10: MainActivity.confirmDelete(this, ui, id, t.title, this::finish); break;
                default: return false;
            }
            return true;
        });
        pm.show();
    }

    private void share() {
        String s = plainText(showTimes);
        if (s.isEmpty()) return;
        if (s.length() > 400_000) s = s.substring(0, 400_000);      // the system refuses very large shares
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s).putExtra(Intent.EXTRA_SUBJECT, t.title);
        startActivity(Intent.createChooser(i, "اشتراک‌گذاری متن"));
    }

    private void export(int code, String mime, String ext) {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime)
                .putExtra(Intent.EXTRA_TITLE, Formats.fileName(t.title, ext));
        try {
            startActivityForResult(i, code);
        } catch (android.content.ActivityNotFoundException e) {
            ui.toast("برنامهٔ ذخیرهٔ فایل در گوشی پیدا نشد.");
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == EDIT) {
            reload();
            return;
        }
        if (res != RESULT_OK || data == null || data.getData() == null || t == null) return;
        String body;
        if (req == EXPORT_TXT) body = plainText(showTimes);
        else if (req == EXPORT_SRT) body = Formats.srt(t.segments);
        else if (req == EXPORT_VTT) body = Formats.vtt(t.segments);
        else return;
        Uri u = data.getData();
        final String text = body;
        new Thread(() -> {
            boolean ok;
            try (OutputStream o = getContentResolver().openOutputStream(u, "wt")) {
                if (o == null) throw new IOException("no stream");
                o.write(text.getBytes(StandardCharsets.UTF_8));
                ok = true;
            } catch (IOException | RuntimeException e) {
                ok = false;
            }
            final boolean done = ok;
            main.post(() -> ui.toast(done ? "فایل ذخیره شد" : "ذخیرهٔ فایل انجام نشد."));
        }).start();
    }

    private void textSizeDialog() {
        final float[] sizes = {15f, 17f, 19f, 22f};
        String[] labels = {"کوچک", "معمولی", "بزرگ", "خیلی بزرگ"};
        int cur = 1;
        for (int i = 0; i < sizes.length; i++) if (Math.abs(sizes[i] - textSize) < 0.1f) cur = i;
        ui.show(ui.dialog().setTitle("اندازهٔ متن").setSingleChoiceItems(labels, cur, (d, w) -> {
            textSize = sizes[w];
            getSharedPreferences("view", MODE_PRIVATE).edit().putFloat("text_size", textSize).apply();
            renderParagraphs();
            d.dismiss();
        }));
    }

    private void edit() {
        if (Jobs.find(id) != null) {
            ui.toast("پس از پایان تبدیل می‌توانید متن را ویرایش کنید.");
            return;
        }
        startActivityForResult(new Intent(this, EditActivity.class).putExtra(EXTRA_ID, id), EDIT);
    }

    private void confirmRestore() {
        ui.show(ui.dialog().setTitle("بازگرداندن متن اصلی؟")
                .setMessage("ویرایش‌های شما کنار گذاشته می‌شود و متن تبدیل‌شده با زمان‌ها نمایش داده می‌شود.")
                .setPositiveButton("بازگرداندن", (d, w) -> new Thread(() -> {
                    Transcript x = Store.load(this, id);
                    if (x != null) {
                        x.edited = null;
                        Store.save(this, x);
                    }
                    main.post(this::reload);
                }).start())
                .setNegativeButton("انصراف", null));
    }

    private void rerunDialog() {
        Prefs p = new Prefs(this);
        final String[] lang = {t.language};
        final String[] eng = {t.engine};
        LinearLayout c = ui.column();
        c.setPadding(ui.dp(22), ui.dp(8), ui.dp(22), 0);
        c.addView(ui.caption("متن فعلی با نتیجهٔ جدید جایگزین می‌شود."));
        TextView l1 = ui.caption("زبان");
        l1.setPadding(0, ui.dp(12), 0, ui.dp(6));
        c.addView(l1);
        c.addView(ui.segmented(new String[]{"فارسی", "English", "Deutsch", "خودکار"}, Lang.index(t.language), i -> lang[0] = Lang.CODES[i]));
        TextView l2 = ui.caption("روش");
        l2.setPadding(0, ui.dp(12), 0, ui.dp(6));
        c.addView(l2);
        c.addView(ui.segmented(new String[]{"آفلاین", "آنلاین"}, Prefs.ONLINE.equals(t.engine) ? 1 : 0,
                i -> eng[0] = i == 1 ? Prefs.ONLINE : Prefs.OFFLINE));
        ui.show(ui.dialog().setTitle("تبدیل دوباره").setView(c)
                .setPositiveButton("شروع", (d, w) -> {
                    if (Prefs.OFFLINE.equals(eng[0]) && Models.active(this) == null) {
                        ui.toastLong("اول یک مدل آفلاین دانلود کنید.");
                        startActivity(new Intent(this, ModelsActivity.class));
                        return;
                    }
                    if (Prefs.ONLINE.equals(eng[0]) && p.groqKey().isEmpty()) {
                        ui.toastLong("اول کلید Groq را در تنظیمات وارد کنید.");
                        startActivity(new Intent(this, SettingsActivity.class));
                        return;
                    }
                    if (!Intake.rerun(this, t, lang[0], eng[0], false)) ui.toast("فایل صوتی این متن دیگر روی گوشی نیست.");
                    shownSegments = -1;
                    reload();
                })
                .setNegativeButton("انصراف", null));
    }
}
