package io.github.samaliyan.voxa;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Transcripts on the phone: files/transcripts/<id>.json plus index.json (summaries for the list).
 * Every write goes to a temporary file first and is then renamed, so a crash never leaves half a file.
 */
final class Store {
    private Store() {}

    private static final Object LOCK = new Object();
    private static final java.util.Set<Long> deleted = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    static boolean isDeleted(long id) {
        return deleted.contains(id);
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "transcripts");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    static File audioDir(Context c) {
        File d = new File(c.getFilesDir(), "audio");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    static File audioFile(Context c, Transcript t) {
        return t.audio.isEmpty() ? null : new File(audioDir(c), t.audio);
    }

    static void save(Context c, Transcript t) {
        if (deleted.contains(t.id)) return;
        synchronized (LOCK) {
            try {
                writeAtomic(new File(dir(c), t.id + ".json"), t.toJson().toString());
                List<Transcript.Summary> idx = readIndex(c);
                boolean found = false;
                for (int i = 0; i < idx.size(); i++) {
                    if (idx.get(i).id == t.id) {
                        idx.set(i, t.summary());
                        found = true;
                    }
                }
                if (!found) idx.add(t.summary());
                writeIndex(c, idx);
            } catch (Exception e) {
                android.util.Log.e("Voxa", "save failed", e);
            }
        }
        Jobs.notifyChanged();
    }

    static Transcript load(Context c, long id) {
        synchronized (LOCK) {
            try {
                return Transcript.fromJson(new JSONObject(read(new File(dir(c), id + ".json"))));
            } catch (Exception e) {
                return null;
            }
        }
    }

    static void delete(Context c, long id) {
        deleted.add(id);
        synchronized (LOCK) {
            Transcript t = load(c, id);
            if (t != null) {
                File a = audioFile(c, t);
                //noinspection ResultOfMethodCallIgnored
                if (a != null) a.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            new File(dir(c), id + ".json").delete();
            List<Transcript.Summary> idx = readIndex(c);
            idx.removeIf(s -> s.id == id);
            try {
                writeIndex(c, idx);
            } catch (IOException ignored) {
                // the list is rebuilt from the files next time
            }
        }
        Jobs.notifyChanged();
    }

    /** All transcripts, newest first. */
    static List<Transcript.Summary> list(Context c) {
        synchronized (LOCK) {
            List<Transcript.Summary> l = readIndex(c);
            l.sort(Comparator.comparingLong((Transcript.Summary s) -> s.created).reversed());
            return l;
        }
    }

    private static List<Transcript.Summary> readIndex(Context c) {
        File f = new File(dir(c), "index.json");
        List<Transcript.Summary> out = new ArrayList<>();
        if (f.isFile()) {
            try {
                JSONArray a = new JSONArray(read(f));
                for (int i = 0; i < a.length(); i++) out.add(Transcript.Summary.fromJson(a.getJSONObject(i)));
                return out;
            } catch (Exception ignored) {
                out.clear();     // damaged: rebuilt below
            }
        }
        File[] files = dir(c).listFiles((d, n) -> n.endsWith(".json") && !n.equals("index.json"));
        if (files != null) {
            for (File x : files) {
                try {
                    out.add(Transcript.fromJson(new JSONObject(read(x))).summary());
                } catch (Exception ignored) {
                    // unreadable file: skipped
                }
            }
        }
        try {
            writeIndex(c, out);
        } catch (IOException ignored) {
            // tried again next time
        }
        return out;
    }

    private static void writeIndex(Context c, List<Transcript.Summary> l) throws IOException {
        JSONArray a = new JSONArray();
        try {
            for (Transcript.Summary s : l) a.put(s.toJson());
        } catch (Exception e) {
            throw new IOException(e);
        }
        writeAtomic(new File(dir(c), "index.json"), a.toString());
    }

    /** Running transcripts left behind by a closed app become "interrupted" (they can be continued). */
    static void markInterrupted(Context c) {
        for (Transcript.Summary s : list(c)) {
            if (Transcript.RUNNING.equals(s.status) && Jobs.find(s.id) == null) {
                Transcript t = load(c, s.id);
                if (t != null && Jobs.find(s.id) == null) {
                    t.status = Transcript.INTERRUPTED;
                    save(c, t);
                }
            }
        }
    }

    static String read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            return new String(b, 0, off, StandardCharsets.UTF_8);
        }
    }

    static void writeAtomic(File f, String s) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(s.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        if (!tmp.renameTo(f)) throw new IOException("rename " + f);
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[256 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    static long folderSize(File d) {
        long n = 0;
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) n += f.isDirectory() ? folderSize(f) : f.length();
        return n;
    }
}
