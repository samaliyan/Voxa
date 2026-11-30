package io.github.samaliyan.voxa;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Arrays;
import java.util.Locale;

/**
 * Runs the real speech engine (whisper.cpp built for the desktop, through the same JNI code as the
 * app) on whisper.cpp's sample recording. Run by tests/run_native.sh.
 * Arguments: library dir, model file, VAD model file, sample wav.
 */
public final class NativeTest {
    private static int failures;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] a) throws Exception {
        String libDir = a[0], model = a[1], vadModel = a[2], wav = a[3];
        check(Whisper.load(libDir), "engine loads (" + Whisper.loadError() + ")");
        System.out.println(Whisper.systemInfo());
        check(Whisper.open(new File(wav).getPath()) == null, "a file that is not a model is refused");

        float[] pcm = readWav16k(wav);
        // the app's own resampler on the way: 16 kHz → 44.1 kHz → 16 kHz must still be understood
        float[] up = all(new Resampler(16000, 44100), pcm);
        float[] samples = all(new Resampler(44100, 16000), up);
        check(Math.abs(samples.length - pcm.length) <= 1, "round trip keeps the length");

        try (Whisper.Vad vad = Whisper.Vad.open(vadModel, 2)) {
            check(vad != null, "VAD model loads");
            if (vad != null) {
                float[] sp = vad.detect(samples, samples.length, 0.5f, 250, 300, 100);
                check(sp != null && sp.length >= 2, "VAD finds speech");
                if (sp != null) {
                    List<double[]> parts = new ArrayList<>();
                    for (int i = 0; i + 1 < sp.length; i += 2) parts.add(new double[]{sp[i], sp[i + 1]});
                    System.out.println("speech parts: " + parts.size() + ", first " + sp[0] + "–" + sp[1]);
                    check(sp[0] < 1.0 && sp[sp.length - 1] > 9.0, "speech covers the 11 s sample");
                    float[] silent = new float[16000 * 5];
                    float[] none = vad.detect(silent, silent.length, 0.5f, 250, 300, 100);
                    check(none != null && none.length == 0, "no speech in silence");
                }
            }
        }

        try (Whisper w = Whisper.open(model)) {
            check(w != null, "model loads");
            if (w == null) System.exit(1);
            check(w.multilingual(), "model is multilingual");
            final StringBuilder text = new StringBuilder();
            final int[] lastPct = {-1};
            final List<long[]> times = new ArrayList<>();
            Whisper.Listener l = new Whisper.Listener() {
                @Override public void onSegment(long t0, long t1, float ns, byte[] b) {
                    text.append(Whisper.utf8(b));
                    times.add(new long[]{t0, t1});
                }

                @Override public void onProgress(int p) {
                    lastPct[0] = p;
                }
            };
            long t = System.currentTimeMillis();
            int rc = w.transcribe(samples, samples.length, "en", 4, 1, null, l);
            System.out.println("text: " + text + "  (" + (System.currentTimeMillis() - t) + " ms)");
            check(rc == 0, "transcribe returns 0 (" + rc + ")");
            String norm = text.toString().toLowerCase(Locale.ROOT);
            check(norm.contains("ask not what your country can do for you"), "recognised the sentence");
            check(!times.isEmpty() && times.get(times.size() - 1)[1] > 9000 && times.get(times.size() - 1)[1] <= 11100,
                    "segment times in milliseconds");
            check(lastPct[0] >= 0, "progress reported");

            // auto language detection
            text.setLength(0);
            check(w.transcribe(samples, samples.length, "auto", 4, 1, null, l) == 0, "auto language runs");
            check("en".equals(w.detectedLanguage()), "detects English (" + w.detectedLanguage() + ")");

            // language of a piece among the asked ones (recordings in two languages)
            String[] codes = {"de", "en", "fa"};
            float[] full = w.langProbs(samples, samples.length, 4, 0, codes);
            System.out.println("language (full encoder): " + Arrays.toString(full));
            check(full != null && full[1] > full[0] && full[1] > full[2], "English most likely, full encoder");
            long t0 = System.nanoTime();
            float[] quick = w.langProbs(samples, samples.length, 4, Whisper.audioCtxFor(samples.length), codes);
            long quickMs = (System.nanoTime() - t0) / 1000000;
            System.out.println("language (short encoder, " + quickMs + " ms): " + Arrays.toString(quick));
            check(quick != null && quick[1] > quick[0] && quick[1] > quick[2], "English most likely, short encoder");
            float[] tiny = new float[16000];
            System.arraycopy(samples, 16000, tiny, 0, tiny.length);
            check(w.langProbs(tiny, tiny.length, 4, Whisper.audioCtxFor(tiny.length), codes) != null, "a 1 s piece is measured");
            // the next transcription must use the full encoder again
            text.setLength(0);
            check(w.transcribe(samples, samples.length, "en", 4, 1, null, l) == 0
                    && text.toString().toLowerCase(Locale.ROOT).contains("ask not"), "transcription after a language check is unchanged");
            if (a.length > 4) {
                // German speech made with espeak-ng: German must win over Persian and English
                float[] de = readWavAny(a[4]);
                float[] dp = w.langProbs(de, de.length, 4, Whisper.audioCtxFor(de.length), codes);
                System.out.println("language of the German sample: " + Arrays.toString(dp));
                check(dp != null && dp[0] > dp[2], "German sample: German more likely than Persian");
            }

            // beam search
            text.setLength(0);
            check(w.transcribe(samples, samples.length, "en", 4, 5, "Kennedy speech.", l) == 0, "beam search runs");
            check(text.toString().toLowerCase(Locale.ROOT).contains("your country"), "beam search result");

            // stopping from another thread
            float[] longer = new float[samples.length * 6];
            for (int i = 0; i < 6; i++) System.arraycopy(samples, 0, longer, i * samples.length, samples.length);
            w.resetAbort();
            new Thread(() -> {
                try { Thread.sleep(300); } catch (InterruptedException ignored) { }
                w.abort();
            }).start();
            t = System.currentTimeMillis();
            int stopped = w.transcribe(longer, longer.length, "en", 4, 1, null, l);
            check(stopped == 1, "abort stops the run (" + stopped + ", " + (System.currentTimeMillis() - t) + " ms)");

            // a stop asked for before the run is kept (cleared only by resetAbort)
            w.abort();
            check(w.transcribe(samples, samples.length, "en", 4, 1, null, l) == 1, "stop before the run is not lost");
            w.resetAbort();

            // a Java exception in the listener stops the run and reaches the caller
            boolean thrown = false;
            try {
                w.transcribe(samples, samples.length, "en", 4, 1, null, new Whisper.Listener() {
                    @Override public void onSegment(long t0, long t1, float ns, byte[] b) {
                        throw new IllegalStateException("from listener");
                    }

                    @Override public void onProgress(int p) { }
                });
            } catch (IllegalStateException e) {
                thrown = true;
            }
            check(thrown, "listener exception is passed on");
            w.resetAbort();
            text.setLength(0);
            check(w.transcribe(samples, samples.length, "en", 4, 1, null, l) == 0 && text.length() > 20, "usable after an exception");
        }
        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILED");
        if (failures > 0) System.exit(1);
    }

    private static float[] all(Resampler r, float[] in) {
        float[] a = r.process(in, 0, in.length), b = r.flush();
        float[] o = new float[a.length + b.length];
        System.arraycopy(a, 0, o, 0, a.length);
        System.arraycopy(b, 0, o, a.length, b.length);
        return o;
    }

    /** 16-bit mono WAV of any rate, resampled to 16 kHz. */
    private static float[] readWavAny(String path) throws Exception {
        int rate;
        try (RandomAccessFile f = new RandomAccessFile(path, "r")) {
            byte[] h = new byte[28];
            f.readFully(h);
            rate = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).getInt(24);
        }
        float[] s = readWav16k(path);
        return rate == 16000 ? s : all(new Resampler(rate, 16000), s);
    }

    /** 16-bit mono 16 kHz WAV (whisper.cpp's samples/jfk.wav). */
    private static float[] readWav16k(String path) throws Exception {
        try (RandomAccessFile f = new RandomAccessFile(path, "r")) {
            byte[] all = new byte[(int) f.length()];
            f.readFully(all);
            ByteBuffer b = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
            int p = 12;
            while (p + 8 <= all.length) {
                int id = b.getInt(p), len = b.getInt(p + 4);
                if (id == 0x61746164) {      // "data"
                    int n = len / 2;
                    float[] s = new float[n];
                    for (int i = 0; i < n; i++) s[i] = b.getShort(p + 8 + 2 * i) / 32768f;
                    return s;
                }
                p += 8 + len + (len & 1);
            }
        }
        throw new IllegalArgumentException("no data chunk");
    }
}
