package io.github.samaliyan.voxa;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * One transcription from start to end: decode the recording → find speech → recognise window by
 * window → clean the text → save after every window (so nothing is lost and it can be continued).
 */
final class Pipeline {
    private Pipeline() {}

    /** Share of the progress bar for each step. */
    private static final float P_DECODE = 0.12f, P_VAD = 0.06f;

    private static volatile Whisper running;
    private static Whisper cached;
    private static String cachedPath;
    private static int inUse;           // engines holding the cached model; it is never freed under them

    static final class Cancelled extends IOException {
        Cancelled() { super("cancelled"); }
    }

    static void abortRunning() {
        Whisper w = running;
        if (w != null) w.abort();
    }

    /** Frees the loaded model unless a transcription is using it (then it is replaced on its next use). */
    static synchronized void releaseModel() {
        if (cached != null && inUse == 0) {
            cached.close();
            cached = null;
            cachedPath = null;
        }
    }

    private static synchronized Whisper acquireModel(String path) throws IOException {
        File f = new File(path);
        String key = path + "|" + f.length() + "|" + f.lastModified();     // a replaced file is loaded again
        if (cached == null || !key.equals(cachedPath)) {
            if (cached != null) cached.close();      // inUse is 0 here: one transcription runs at a time
            cached = null;
            cachedPath = null;
            Whisper w = Whisper.open(path);
            if (w == null) throw new Groq.Fatal("فایل مدل آفلاین قابل استفاده نیست. آن را در «مدل‌های آفلاین» حذف و دوباره دانلود کنید.");
            cached = w;
            cachedPath = key;
        }
        inUse++;
        return cached;
    }

    private static synchronized void releaseUse() {
        if (inUse > 0) inUse--;
    }

    static boolean loadEngine(Context c) {
        return Whisper.load(c.getApplicationInfo().nativeLibraryDir);
    }

    static void markCancelledInQueue(Job j) {
        Context c = App.get();
        if (c == null) return;
        Transcript t = Store.load(c, j.id);
        if (t != null && Transcript.RUNNING.equals(t.status)) {
            t.status = t.segments.isEmpty() ? Transcript.CANCELLED : Transcript.INTERRUPTED;
            Store.save(c, t);
        }
    }

    static int autoThreads() {
        int n = Runtime.getRuntime().availableProcessors();
        return Math.max(1, Math.min(4, n - 2 > 0 ? n - 2 : n));
    }

    // ------------------------------------------------------------------ run

    static Transcript run(Context c, Job job) {
        Prefs prefs = new Prefs(c);
        Transcript t = Store.load(c, job.id);
        if (t == null) {
            t = new Transcript();
            t.id = job.id;
            t.title = job.title;
            t.created = System.currentTimeMillis();
            t.audio = job.audio.getName();
        }
        if (!job.resume) {
            t.segments.clear();
            t.resumeFromMs = 0;
            t.edited = null;
            t.detected = "";
            t.processingMs = 0;
        }
        t.language = job.language;
        t.engine = job.engine;
        t.status = Transcript.RUNNING;
        t.error = "";
        final long resumeFrom = job.resume ? t.resumeFromMs : 0;
        final long prior = t.processingMs;
        final long started = System.currentTimeMillis();
        Store.save(c, t);

        File pcm = new File(c.getCacheDir(), "pcm-" + job.id + ".raw");
        Engine engine = null;
        try {
            if (!job.audio.isFile()) throw new AudioDecoder.BadFile("audio missing");
            // 1. decode
            job.stage = Job.PREPARING;
            Jobs.notifyChanged();
            EnergyVad energy = new EnergyVad();
            AudioDecoder.Result dec = AudioDecoder.decode(job.audio, pcm, energy, f -> {
                if (job.cancel) return false;
                if (f >= 0) {
                    job.progress = P_DECODE * f;
                    Jobs.notifyChanged();
                }
                return true;
            });
            t.durationMs = dec.durationMs;
            double totalSec = dec.samples / 16000.0;

            // 2. speech parts
            job.stage = Job.DETECTING;
            job.progress = P_DECODE;
            Jobs.notifyChanged();
            List<double[]> speech;
            if (prefs.skipSilence()) {
                speech = findSpeech(c, pcm, dec.samples, energy, job);
            } else {
                speech = new ArrayList<>();
                speech.add(new double[]{0, totalSec});
            }
            boolean offline = Prefs.OFFLINE.equals(job.engine);
            List<SpeechWindows.Window> windows = SpeechWindows.build(speech, totalSec, 0.3, 1.0, offline ? 150 : 600);
            if (windows.isEmpty()) {
                t.status = Transcript.DONE;
                t.error = "در این فایل صحبتی پیدا نشد.";
                return t;
            }

            // 3. recognise
            job.stage = Job.TRANSCRIBING;
            job.progress = P_DECODE + P_VAD;
            Jobs.notifyChanged();
            engine = offline ? new Offline(c, prefs) : new Online(c, prefs.groqKey());
            t.model = engine.name();
            double work = 0;
            for (SpeechWindows.Window w : windows) if (endMs(w) > resumeFrom) work += w.length / 16000.0;
            double done = 0;
            long recogStart = System.currentTimeMillis();
            String prompt = t.segments.isEmpty() ? Lang.stylePrompt(job.language) : tail(t.segments);
            for (SpeechWindows.Window w : windows) {
                if (endMs(w) <= resumeFrom) continue;     // finished before the interruption
                if (job.cancel) throw new Cancelled();
                float[] samples;
                try (PcmFile pf = new PcmFile(pcm)) {
                    samples = pf.window(w);
                }
                final double base = done, len = w.length / 16000.0, total = work;
                List<Segment> segs = engine.run(samples, w, job.language, prompt, job, frac -> {
                    double d = base + len * Math.max(0, Math.min(1, frac));
                    job.progress = (float) (P_DECODE + P_VAD + (1 - P_DECODE - P_VAD) * d / total);
                    long el = System.currentTimeMillis() - recogStart;
                    if (d > 0 && el > 15000) job.etaMs = (long) (el / d * (total - d));
                    Jobs.notifyChanged();
                });
                if ("auto".equals(job.language) && t.detected.isEmpty()) t.detected = engine.detected();
                List<Segment> clean = TextFilter.filter(segs, t.effectiveLanguage());
                long lastEnd = t.segments.isEmpty() ? -1 : t.segments.get(t.segments.size() - 1).endMs;
                for (Segment s : clean) if (s.endMs > lastEnd) t.segments.add(s);
                done += len;
                t.resumeFromMs = endMs(w);
                t.processingMs = prior + System.currentTimeMillis() - started;
                persist(c, t);
                if (!t.segments.isEmpty()) prompt = tail(t.segments);
            }
            if (offline && work > 30) {
                prefs.setSpeed(engine.name(), prefs.accurate(), (float) ((System.currentTimeMillis() - recogStart) / 1000.0 / work));
            }
            t.status = Transcript.DONE;
            t.resumeFromMs = 0;
            if (t.segments.isEmpty()) t.error = "در این فایل صحبتی پیدا نشد.";
        } catch (Cancelled | AudioDecoder.Cancelled e) {
            t.status = t.segments.isEmpty() ? Transcript.CANCELLED : Transcript.INTERRUPTED;
        } catch (Groq.Fatal e) {
            t.status = t.segments.isEmpty() ? Transcript.FAILED : Transcript.INTERRUPTED;
            t.error = e.getMessage();
        } catch (AudioDecoder.BadFile e) {
            t.status = Transcript.FAILED;
            t.error = "این فایل صوتی خوانده نشد؛ شاید خراب باشد یا گوشی فرمت آن را نشناسد.";
        } catch (OutOfMemoryError e) {
            releaseModel();
            t.status = t.segments.isEmpty() ? Transcript.FAILED : Transcript.INTERRUPTED;
            t.error = "حافظهٔ گوشی برای این کار کافی نیست. مدل سبک‌تری انتخاب کنید.";
        } catch (Exception e) {
            android.util.Log.e("Voxa", "transcription failed", e);
            t.status = t.segments.isEmpty() ? Transcript.FAILED : Transcript.INTERRUPTED;
            t.error = "کار با خطا متوقف شد: " + e.getMessage();
        } finally {
            running = null;
            if (engine != null) engine.close();
            //noinspection ResultOfMethodCallIgnored
            pcm.delete();
            t.processingMs = prior + System.currentTimeMillis() - started;
            if (Transcript.DONE.equals(t.status) && !t.segments.isEmpty() && !prefs.keepAudio()) {
                //noinspection ResultOfMethodCallIgnored
                job.audio.delete();
                t.audio = "";
            }
            persist(c, t);
        }
        return t;
    }

    /**
     * Saves the worker's copy, keeping what the user changed meanwhile (the title) and never bringing
     * back a transcript the user deleted.
     */
    private static void persist(Context c, Transcript t) {
        if (Store.isDeleted(t.id)) return;
        Transcript disk = Store.load(c, t.id);
        if (disk != null) t.title = disk.title;
        Store.save(c, t);
    }

    private static long endMs(SpeechWindows.Window w) {
        SpeechWindows.Piece p = w.pieces.get(w.pieces.size() - 1);
        return (p.src + p.len) * 1000 / 16000;
    }

    /** The end of the text so far, given to the next window as context. */
    static String tail(List<Segment> segs) {
        StringBuilder b = new StringBuilder();
        for (int i = segs.size() - 1; i >= 0 && b.length() < 200; i--) b.insert(0, segs.get(i).text + " ");
        String s = b.toString().trim();
        return s.length() > 200 ? s.substring(s.length() - 200) : s;
    }

    // ------------------------------------------------------------------ speech detection

    private static List<double[]> findSpeech(Context c, File pcm, long samples, EnergyVad energy, Job job) throws IOException {
        List<double[]> byEnergy = energy.finish();
        List<double[]> silero = sileroSpeech(c, pcm, samples, job);
        if (silero == null) return byEnergy;
        // the model can miss very quiet or distant speech: then the loudness method is safer
        double a = total(silero), b = total(byEnergy);
        return a < 0.2 * b ? byEnergy : silero;
    }

    private static double total(List<double[]> l) {
        double s = 0;
        for (double[] x : l) s += x[1] - x[0];
        return s;
    }

    private static List<double[]> sileroSpeech(Context c, File pcm, long samples, Job job) throws IOException {
        if (!loadEngine(c)) return null;
        File model = vadModel(c);
        if (model == null) return null;
        try (Whisper.Vad vad = Whisper.Vad.open(model.getPath(), 2); PcmFile pf = new PcmFile(pcm)) {
            if (vad == null) return null;
            List<double[]> out = new ArrayList<>();
            int block = 300 * 16000;
            float[] buf = new float[block];
            for (long start = 0; start < samples; start += block) {
                if (job.cancel) throw new Cancelled();
                int n = (int) Math.min(block, samples - start);
                pf.read(start, buf, 0, n);
                float[] r = vad.detect(buf, n, 0.35f, 200, 400, 150);
                if (r == null) return null;
                double off = start / 16000.0;
                for (int i = 0; i + 1 < r.length; i += 2) out.add(new double[]{off + r[i], off + r[i + 1]});
                job.progress = P_DECODE + P_VAD * (start + n) / (float) samples;
                Jobs.notifyChanged();
            }
            return out;
        }
    }

    /** The bundled Silero model, copied out of the APK once (the engine reads it from a file). */
    private static synchronized File vadModel(Context c) {
        File f = new File(c.getFilesDir(), "silero-vad.bin");
        try (InputStream in = c.getAssets().open("vad/silero.bin")) {
            int size = in.available();
            if (f.isFile() && f.length() == size && size > 0) return f;
            File tmp = new File(f.getPath() + ".tmp");
            try (OutputStream out = new FileOutputStream(tmp)) {
                Store.copy(in, out);
            }
            if (!tmp.renameTo(f)) return null;
            return f;
        } catch (IOException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ engines

    interface Fraction {
        void update(double f);
    }

    interface Engine {
        String name();

        List<Segment> run(float[] samples, SpeechWindows.Window w, String lang, String prompt, Job job, Fraction p) throws IOException;

        String detected();

        void close();
    }

    static final class Offline implements Engine {
        private final Whisper w;
        private final Models.Info info;
        private final int threads, beam;
        private String detected = "";

        Offline(Context c, Prefs prefs) throws IOException {
            if (!loadEngine(c)) throw new Groq.Fatal("موتور آفلاین روی این گوشی اجرا نشد (" + Whisper.loadError() + ").");
            info = Models.active(c);
            if (info == null) throw new Groq.Fatal("هنوز مدل آفلاینی دانلود نشده است. از «مدل‌های آفلاین» یک مدل بگیرید یا حالت آنلاین را انتخاب کنید.");
            w = acquireModel(Models.file(c, info).getPath());
            threads = prefs.threads() > 0 ? prefs.threads() : autoThreads();
            beam = prefs.accurate() ? 5 : 1;
        }

        @Override public String name() {
            return info.id;
        }

        @Override public List<Segment> run(float[] samples, SpeechWindows.Window win, String lang, String prompt, Job job, Fraction p)
                throws IOException {
            final List<Segment> out = new ArrayList<>();
            w.resetAbort();
            running = w;
            int rc;
            try {
                if (job.cancel) throw new Cancelled();      // stopped before the engine started
                rc = w.transcribe(samples, samples.length, lang, threads, beam, prompt, new Whisper.Listener() {
                    @Override public void onSegment(long t0, long t1, float noSpeech, byte[] text) {
                        String s = Whisper.utf8(text);
                        if (noSpeech > 0.9f && s.trim().length() < 30) return;   // likely invented on noise
                        out.add(new Segment(win.toSourceMs(t0 / 1000.0), win.toSourceMs(t1 / 1000.0), s));
                        job.lastText = s.trim();
                        Jobs.notifyChanged();
                    }

                    @Override public void onProgress(int percent) {
                        p.update(percent / 100.0);
                    }
                });
            } finally {
                running = null;
            }
            if (rc == 1 || job.cancel) throw new Cancelled();
            if (rc != 0) throw new IOException("speech engine error " + rc);
            if ("auto".equals(lang) && detected.isEmpty()) detected = w.detectedLanguage();
            p.update(1);
            return out;
        }

        @Override public String detected() {
            return detected;
        }

        @Override public void close() {
            // the model stays loaded for the next recording; WorkService frees it when idle
            releaseUse();
        }
    }

    static final class Online implements Engine {
        private final Groq groq;
        private final File upload;
        private String detected = "";

        Online(Context c, String key) throws IOException {
            if (key == null || key.trim().isEmpty()) throw new Groq.Fatal("برای حالت آنلاین، کلید رایگان Groq را در تنظیمات وارد کنید.");
            groq = new Groq(key.trim());
            upload = new File(c.getCacheDir(), "upload.m4a");
        }

        @Override public String name() {
            return "groq";
        }

        @Override public List<Segment> run(float[] samples, SpeechWindows.Window win, String lang, String prompt, Job job, Fraction p)
                throws IOException {
            String mime = AacEncoder.encode(samples, upload);
            try {
                int failures = 0;
                while (true) {
                    if (job.cancel) throw new Cancelled();
                    try {
                        Groq.Result r = groq.transcribe(upload, mime, lang, prompt);
                        if (detected.isEmpty()) detected = r.language;
                        List<Segment> out = new ArrayList<>();
                        for (Segment s : r.segments) {
                            out.add(new Segment(win.toSourceMs(s.startMs / 1000.0), win.toSourceMs(s.endMs / 1000.0), s.text));
                        }
                        p.update(1);
                        return out;
                    } catch (Groq.Wait w) {
                        if (w.daily && w.seconds > 1800) {
                            throw new Groq.Fatal("سهمیهٔ رایگان امروز Groq تمام شده است. فردا ادامه دهید یا حالت آفلاین را انتخاب کنید.");
                        }
                        waitFor(job, Math.min(w.seconds, 3600));
                    } catch (Groq.Fatal f) {
                        throw f;
                    } catch (IOException e) {
                        if (job.cancel) throw new Cancelled();
                        if (++failures > 4) {
                            throw new Groq.Fatal("اتصال به Groq برقرار نشد. اینترنت را بررسی کنید؛ اگر Groq در منطقهٔ شما بسته است، VPN یا حالت آفلاین را امتحان کنید.");
                        }
                        waitFor(job, 5L * failures * failures);
                    }
                }
            } finally {
                //noinspection ResultOfMethodCallIgnored
                upload.delete();
            }
        }

        private static void waitFor(Job job, long seconds) throws Cancelled {
            int before = job.stage;
            job.stage = Job.WAITING;
            try {
                for (long s = seconds; s > 0; s--) {
                    if (job.cancel) throw new Cancelled();
                    job.detail = Formats.fa(String.valueOf(s)) + " ثانیه (محدودیت سرعت)";
                    Jobs.notifyChanged();
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new Cancelled();
                    }
                }
            } finally {
                job.detail = "";
                job.stage = before;
                Jobs.notifyChanged();
            }
        }

        @Override public String detected() {
            return detected;
        }

        @Override public void close() {
            //noinspection ResultOfMethodCallIgnored
            upload.delete();
        }
    }
}
