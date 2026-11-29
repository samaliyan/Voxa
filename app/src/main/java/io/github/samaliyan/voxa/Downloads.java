package io.github.samaliyan.voxa;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Downloads (resumable, from Hugging Face or its mirror) and imports of offline models.
 * Runs on its own thread; WorkService keeps the app alive while a download runs.
 */
final class Downloads {
    private Downloads() {}

    static final String HF = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/";
    static final String MIRROR = "https://hf-mirror.com/ggerganov/whisper.cpp/resolve/main/";

    static final class State {
        volatile long done, total;
        volatile boolean running;
        volatile boolean cancel;
        volatile String error;
        volatile String source;
    }

    private static final Map<String, State> states = new HashMap<>();
    private static final List<Runnable> listeners = new ArrayList<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static long lastNotify;

    static synchronized State state(String id) {
        return states.get(id);
    }

    static synchronized boolean anyRunning() {
        for (State s : states.values()) if (s.running) return true;
        return false;
    }

    static synchronized String runningSummary() {
        for (Map.Entry<String, State> e : states.entrySet()) {
            State s = e.getValue();
            if (!s.running) continue;
            Models.Info i = Models.find(e.getKey());
            int pct = s.total > 0 ? (int) (s.done * 100 / s.total) : 0;
            return (i != null ? i.name : e.getKey()) + " · " + Formats.fa(String.valueOf(pct)) + "٪";
        }
        return null;
    }

    static void addListener(Runnable r) {
        synchronized (listeners) { listeners.add(r); }
    }

    static void removeListener(Runnable r) {
        synchronized (listeners) { listeners.remove(r); }
    }

    private static void changed(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotify < 250) return;
        lastNotify = now;
        main.post(() -> {
            List<Runnable> copy;
            synchronized (listeners) { copy = new ArrayList<>(listeners); }
            for (Runnable r : copy) r.run();
        });
    }

    static void cancel(String id) {
        State s = state(id);
        if (s != null) s.cancel = true;
    }

    static void start(Context ctx, Models.Info info) {
        final Context app = ctx.getApplicationContext();
        final State s;
        synchronized (Downloads.class) {
            State old = states.get(info.id);
            if (old != null && old.running) return;
            s = new State();
            s.running = true;
            states.put(info.id, s);
        }
        changed(true);
        WorkService.ensure(app);
        new Thread(() -> {
            try {
                download(app, info, s);
            } catch (Exception e) {
                s.error = s.cancel ? null : message(e);
            } finally {
                s.running = false;
                changed(true);
                WorkService.ensure(app);
            }
        }, "model-download").start();
    }

    private static List<String> sources(Context c) {
        List<String> l = new ArrayList<>();
        String pref = new Prefs(c).downloadSource();
        if (!"mirror".equals(pref)) l.add(HF);
        if (!"hf".equals(pref)) l.add(MIRROR);
        return l;
    }

    private static void download(Context c, Models.Info info, State s) throws IOException {
        File target = Models.file(c, info);
        File part = new File(target.getPath() + ".part");
        IOException last = null;
        for (String src : sources(c)) {
            if (s.cancel) throw new IOException("cancelled");
            s.source = src.startsWith(MIRROR) ? "hf-mirror.com" : "huggingface.co";
            try {
                fetch(src + info.file, part, s);
                if (!Models.looksLikeModel(part)) {
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                    throw new IOException("not a model file");
                }
                if (target.exists() && !target.delete()) throw new IOException("cannot replace");
                if (!part.renameTo(target)) throw new IOException("rename failed");
                s.error = null;
                if (Models.active(c) == null || new Prefs(c).model().isEmpty()) new Prefs(c).setModel(info.id);
                return;
            } catch (IOException e) {
                if (s.cancel) throw e;
                last = e;
            }
        }
        throw last != null ? last : new IOException("no source");
    }

    private static void fetch(String url, File part, State s) throws IOException {
        long have = part.isFile() ? part.length() : 0;
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", "Voxa");
        if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        try {
            int code = c.getResponseCode();
            boolean append;
            if (code == 206) {
                append = true;
                s.total = have + c.getContentLengthLong();
            } else if (code == 200) {
                append = false;
                have = 0;
                s.total = c.getContentLengthLong();
            } else if (code == 416 && have > 0) {
                s.total = s.done = have;          // already complete
                return;
            } else {
                throw new IOException("HTTP " + code);
            }
            File dir = part.getParentFile();
            long need = s.total > 0 ? s.total - have : 0;
            if (dir != null && need > 0 && dir.getUsableSpace() < need + 50L * 1024 * 1024) throw new NoSpace();
            s.done = have;
            changed(true);
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part, append)) {
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (s.cancel) throw new IOException("cancelled");
                    out.write(buf, 0, n);
                    s.done += n;
                    changed(false);
                }
            }
            if (s.total > 0 && part.length() != s.total) throw new IOException("incomplete");
        } finally {
            c.disconnect();
        }
    }

    static final class NoSpace extends IOException {
        NoSpace() { super("no space"); }
    }

    static String message(Exception e) {
        if (e instanceof NoSpace) return "فضای خالی گوشی کافی نیست.";
        String m = String.valueOf(e.getMessage());
        if (m.contains("not a model")) return "فایل دریافت‌شده مدل معتبری نبود.";
        if (m.startsWith("HTTP 4")) return "سرور فایل را نداد (" + m + ").";
        return "دانلود انجام نشد. اینترنت را بررسی کنید؛ دانلود از همان‌جا ادامه پیدا می‌کند.";
    }

    /** Copies a model file chosen by the user. Runs on the caller's (background) thread. */
    static void importModel(Context c, Uri uri, State s) throws IOException {
        File target = Models.file(c, Models.CUSTOM);
        File part = new File(target.getPath() + ".part");
        try (InputStream in = c.getContentResolver().openInputStream(uri); OutputStream out = new FileOutputStream(part)) {
            if (in == null) throw new IOException("cannot open");
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (s.cancel) throw new IOException("cancelled");
                out.write(buf, 0, n);
                s.done += n;
            }
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw e;
        }
        if (!Models.looksLikeModel(part)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("not a model file");
        }
        if (target.exists() && !target.delete()) throw new IOException("cannot replace");
        if (!part.renameTo(target)) throw new IOException("rename failed");
        new Prefs(c).setModel(Models.CUSTOM.id);
    }
}
