package io.github.samaliyan.voxa;

import java.io.Closeable;
import java.nio.charset.StandardCharsets;

/**
 * The on-device speech recognition engine (whisper.cpp through JNI).
 * Plain Java on purpose: tests/native runs the same class on a desktop JVM.
 * One instance holds one loaded model; it is not thread-safe, but {@link #abort} may be called
 * from any thread.
 */
final class Whisper implements Closeable {

    /** Called on the thread that runs {@link #transcribe}. Times are milliseconds within the given samples. */
    interface Listener {
        void onSegment(long t0Ms, long t1Ms, float noSpeechProb, byte[] utf8Text);

        void onProgress(int percent);
    }

    private static boolean loaded;
    private static String loadError;

    /**
     * Loads the native libraries and the best CPU backend for this processor.
     * @param libDir folder of the app's native libraries (Android: ApplicationInfo.nativeLibraryDir)
     */
    static synchronized boolean load(String libDir) {
        if (loaded) return true;
        try {
            String explicit = System.getProperty("voxa.lib");    // desktop tests
            if (explicit != null) System.load(explicit);
            else System.loadLibrary("voxa");
            if (!nativeLoadBackends(libDir)) {
                loadError = "no CPU backend in " + libDir;
                return false;
            }
            loaded = true;
            return true;
        } catch (Throwable t) {
            loadError = t.toString();
            return false;
        }
    }

    static String loadError() {
        return loadError;
    }

    static String systemInfo() {
        return loaded ? utf8(nativeSystemInfo()) : "not loaded: " + loadError;
    }

    private volatile long handle;

    private Whisper(long h) {
        handle = h;
    }

    /** @return null when the file is not a usable model */
    static Whisper open(String modelPath) {
        if (!loaded) throw new IllegalStateException("engine not loaded");
        long h = nativeInit(modelPath);
        return h == 0 ? null : new Whisper(h);
    }

    boolean multilingual() {
        return nativeIsMultilingual(handle);
    }

    /**
     * Recognises speech in 16 kHz mono samples.
     * @param language "fa", "en", "de" … or "auto"
     * @param beam     1 = greedy (fast), 5 = beam search (more accurate, about 2× slower)
     * @return 0 done, 1 stopped by {@link #abort}, negative on error
     */
    int transcribe(float[] samples, int count, String language, int threads, int beam, String prompt, Listener l) {
        if (handle == 0) throw new IllegalStateException("closed");
        return nativeTranscribe(handle, samples, count, bytes(language), threads, beam,
                prompt == null || prompt.isEmpty() ? null : bytes(prompt), l);
    }

    /**
     * How likely each language is in a short piece of speech.
     * @param codes    languages to compare, e.g. {"fa", "de"}
     * @param audioCtx encoder frames to use (50 per second of audio); 0 = the full 30 s window
     * @return one probability per code, in the same order, or null on error
     */
    float[] langProbs(float[] samples, int count, int threads, int audioCtx, String[] codes) {
        if (handle == 0) throw new IllegalStateException("closed");
        return nativeLangProbs(handle, samples, count, threads, audioCtx, bytes(String.join(",", codes)));
    }

    /** Encoder frames for a piece of this many samples, with a margin, rounded up to 64 (at most 1500). */
    static int audioCtxFor(int samples) {
        int frames = (int) Math.ceil(samples / 16000.0 * 50) + 32;
        frames = (frames + 63) / 64 * 64;
        return Math.min(1500, Math.max(128, frames));
    }

    String detectedLanguage() {
        return handle == 0 ? "" : utf8(nativeDetectedLanguage(handle));
    }

    synchronized void abort() {
        if (handle != 0) nativeAbort(handle);
    }

    /** Clears an earlier stop request; called before a run, so a stop that comes later is never lost. */
    synchronized void resetAbort() {
        if (handle != 0) nativeResetAbort(handle);
    }

    @Override public synchronized void close() {
        if (handle != 0) {
            nativeFree(handle);
            handle = 0;
        }
    }

    // ------------------------------------------------------------------ voice activity detection

    /** Silero speech detector (a small model bundled with the app). */
    static final class Vad implements Closeable {
        private long handle;

        private Vad(long h) {
            handle = h;
        }

        static Vad open(String modelPath, int threads) {
            if (!loaded) throw new IllegalStateException("engine not loaded");
            long h = nativeVadInit(modelPath, threads);
            return h == 0 ? null : new Vad(h);
        }

        /** Speech parts as [start, end, start, end …] in seconds, or null on error. */
        float[] detect(float[] samples, int count, float threshold, int minSpeechMs, int minSilenceMs, int padMs) {
            if (handle == 0) throw new IllegalStateException("closed");
            return nativeVad(handle, samples, count, threshold, minSpeechMs, minSilenceMs, padMs);
        }

        @Override public synchronized void close() {
            if (handle != 0) {
                nativeVadFree(handle);
                handle = 0;
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** Lenient UTF-8: a cut multi-byte character becomes U+FFFD, removed later by TextFilter. */
    static String utf8(byte[] b) {
        return b == null ? "" : new String(b, StandardCharsets.UTF_8);
    }

    private static native boolean nativeLoadBackends(String dir);

    private static native byte[] nativeSystemInfo();

    private static native long nativeInit(String path);

    private static native void nativeFree(long h);

    private static native void nativeAbort(long h);

    private static native void nativeResetAbort(long h);

    private static native boolean nativeIsMultilingual(long h);

    private static native int nativeTranscribe(long h, float[] samples, int count, byte[] lang, int threads, int beam,
                                               byte[] prompt, Listener l);

    private static native byte[] nativeDetectedLanguage(long h);

    private static native float[] nativeLangProbs(long h, float[] samples, int count, int threads, int audioCtx, byte[] langs);

    private static native long nativeVadInit(String path, int threads);

    private static native void nativeVadFree(long h);

    private static native float[] nativeVad(long h, float[] samples, int count, float threshold, int minSpeechMs,
                                            int minSilenceMs, int padMs);
}
