package io.github.samaliyan.voxa;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Locale;

/**
 * New recordings: reads their name, size and length, and copies them into the app before they are
 * queued. The copy matters: access to a file shared by another app ends when the screen closes,
 * while a long recording may wait in the queue or be played back later.
 */
final class Intake {
    private Intake() {}

    static final class Item {
        final Uri uri;
        String name = "فایل صوتی";
        long size = -1;
        long durationMs = -1;
        String mime;

        Item(Uri uri) {
            this.uri = uri;
        }
    }

    /** Reads name, size and length. Runs on a background thread. */
    static Item describe(Context c, Uri uri) {
        Item it = new Item(uri);
        ContentResolver cr = c.getContentResolver();
        it.mime = cr.getType(uri);
        try (Cursor cur = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                int ni = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME), si = cur.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0 && !cur.isNull(ni)) {
                    String n = cur.getString(ni);
                    if (n != null && !n.trim().isEmpty()) it.name = n.trim();
                }
                if (si >= 0 && !cur.isNull(si)) it.size = cur.getLong(si);
            }
        } catch (RuntimeException ignored) {
            // some providers do not answer queries; the name stays generic
        }
        if ("file".equals(uri.getScheme()) && uri.getLastPathSegment() != null) it.name = uri.getLastPathSegment();
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(c, uri);
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) it.durationMs = Long.parseLong(d);
        } catch (RuntimeException ignored) {
            // the decoder finds out later whether the file is usable
        } finally {
            try {
                r.release();
            } catch (IOException | RuntimeException ignored) {
                // nothing to free
            }
        }
        return it;
    }

    static String extension(Item it) {
        String n = it.name == null ? "" : it.name;
        int dot = n.lastIndexOf('.');
        if (dot > 0 && n.length() - dot <= 6) return n.substring(dot + 1).toLowerCase(Locale.ROOT);
        String e = it.mime == null ? null : MimeTypeMap.getSingleton().getExtensionFromMimeType(it.mime);
        return e != null ? e : "audio";
    }

    private static long lastId;

    static synchronized long newId() {
        long id = System.currentTimeMillis();
        if (id <= lastId) id = lastId + 1;
        lastId = id;
        return id;
    }

    interface CopyProgress {
        void update(long bytes);
    }

    /** Copies the recordings and queues them. Runs on a background thread. */
    static void enqueue(Context c, List<Item> items, String language, String engine, CopyProgress p) throws IOException {
        try {
            enqueueAll(c, items, language, engine, p);
        } finally {
            WorkService.ensure(c);          // the files copied before a failure still start
        }
    }

    private static void enqueueAll(Context c, List<Item> items, String language, String engine, CopyProgress p) throws IOException {
        for (Item it : items) {
            long id = newId();
            File dst = new File(Store.audioDir(c), id + "." + extension(it));
            long copied = 0;
            try (InputStream in = c.getContentResolver().openInputStream(it.uri); OutputStream out = new FileOutputStream(dst)) {
                if (in == null) throw new IOException("cannot open " + it.uri);
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    copied += n;
                    if (p != null) p.update(copied);
                }
            } catch (IOException | RuntimeException e) {
                //noinspection ResultOfMethodCallIgnored
                dst.delete();
                throw e instanceof IOException ? (IOException) e : new IOException(e);
            }
            Transcript t = new Transcript();
            t.id = id;
            t.title = title(it.name);
            t.created = System.currentTimeMillis();
            t.durationMs = Math.max(0, it.durationMs);
            t.language = language;
            t.engine = engine;
            t.status = Transcript.RUNNING;
            t.audio = dst.getName();
            Store.save(c, t);
            Jobs.add(new Job(id, t.title, dst, language, engine, false));
        }
    }

    /** Runs a stored transcript again (continue = keep what is done and do the rest). */
    static boolean rerun(Context c, Transcript t, String language, String engine, boolean resume) {
        File a = Store.audioFile(c, t);
        if (a == null || !a.isFile()) return false;
        if (Jobs.find(t.id) != null) return true;
        t.status = Transcript.RUNNING;
        t.error = "";
        if (!resume) {
            t.language = language;
            t.engine = engine;
        }
        Store.save(c, t);
        Jobs.add(new Job(t.id, t.title, a, resume ? t.language : language, resume ? t.engine : engine, resume));
        WorkService.ensure(c);
        return true;
    }

    /** "Voice 012.m4a" → "Voice 012" */
    static String title(String name) {
        if (name == null || name.trim().isEmpty()) return "فایل صوتی";
        String t = name.replaceAll("\\.[A-Za-z0-9]{1,5}$", "").replace('_', ' ').trim();
        return t.isEmpty() ? name : t;
    }
}
