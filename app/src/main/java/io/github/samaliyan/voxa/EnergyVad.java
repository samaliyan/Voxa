package io.github.samaliyan.voxa;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Simple speech finder by loudness, used when the Silero model cannot be loaded.
 * It adapts to the recording: the quietest part is taken as background noise, and frames clearly
 * louder than that count as speech. It errs on the side of keeping audio.
 */
final class EnergyVad {
    static final int FRAME = 480;              // 30 ms at 16 kHz
    private float[] db = new float[1024];
    private int frames;
    private final float[] pending = new float[FRAME];
    private int pendingLen;

    void feed(float[] s, int off, int len) {
        for (int i = 0; i < len; i++) {
            pending[pendingLen++] = s[off + i];
            if (pendingLen == FRAME) {
                addFrame();
                pendingLen = 0;
            }
        }
    }

    private void addFrame() {
        double e = 0;
        for (int i = 0; i < FRAME; i++) e += pending[i] * pending[i];
        float v = (float) (10 * Math.log10(e / FRAME + 1e-12));
        if (frames == db.length) db = Arrays.copyOf(db, frames * 2);
        db[frames++] = v;
    }

    /** Speech parts as [start, end] pairs in seconds. */
    List<double[]> finish() {
        List<double[]> out = new ArrayList<>();
        if (frames == 0) return out;
        float[] sorted = Arrays.copyOf(db, frames);
        Arrays.sort(sorted);
        float floor = sorted[(int) (frames * 0.15)];
        float thr = Math.max(-60f, Math.min(-35f, floor + 10f));
        double fs = FRAME / 16000.0;
        int start = -1;
        for (int i = 0; i <= frames; i++) {
            boolean speech = i < frames && db[i] > thr;
            if (speech && start < 0) start = i;
            if (!speech && start >= 0) {
                out.add(new double[]{start * fs, i * fs});
                start = -1;
            }
        }
        return out;
    }
}
