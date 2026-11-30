package io.github.samaliyan.voxa;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Turns the speech parts of a recording into work windows. Long silences are left out (they cost
 * time and make Whisper invent text); the remaining parts are packed into windows of limited length,
 * with a short pause between parts. Each window remembers where its audio came from, so recognised
 * times can be mapped back to the original recording.
 */
final class SpeechWindows {
    static final int RATE = 16000;
    static final double GAP = 0.4;          // silence put between two parts in a window (seconds)

    /** Part of the original recording placed in a window. All values are sample counts. */
    static final class Piece {
        final long src;
        final int len;
        final int dst;

        Piece(long src, int len, int dst) {
            this.src = src;
            this.len = len;
            this.dst = dst;
        }
    }

    static final class Window {
        final List<Piece> pieces = new ArrayList<>();
        int length;          // samples, including the pauses between pieces

        long sourceStart() {
            return pieces.get(0).src;
        }

        /** Time in the window (s) to time in the recording (ms). */
        long toSourceMs(double t) {
            long s = Math.round(t * RATE);
            Piece hit = pieces.get(0);
            for (Piece p : pieces) {
                if (p.dst <= s) hit = p; else break;
            }
            long off = Math.max(0, Math.min(hit.len, s - hit.dst));
            return (hit.src + off) * 1000 / RATE;
        }
    }

    /**
     * @param speech     speech parts [start, end] in seconds (any order, may overlap)
     * @param totalSec   length of the recording
     * @param pad        seconds added before and after each part
     * @param mergeGap   parts closer than this are joined
     * @param maxWindow  longest window in seconds
     */
    static List<Window> build(List<double[]> speech, double totalSec, double pad, double mergeGap, double maxWindow) {
        List<double[]> parts = new ArrayList<>();
        for (double[] s : speech) {
            double a = Math.max(0, s[0] - pad), b = Math.min(totalSec, s[1] + pad);
            if (b - a > 0.05) parts.add(new double[]{a, b});
        }
        parts.sort(Comparator.comparingDouble(p -> p[0]));
        List<double[]> merged = new ArrayList<>();
        for (double[] p : parts) {
            double[] last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && p[0] - last[1] < mergeGap) last[1] = Math.max(last[1], p[1]);
            else merged.add(new double[]{p[0], p[1]});
        }
        // very long continuous speech is cut into window-sized pieces
        List<double[]> pieces = new ArrayList<>();
        for (double[] m : merged) {
            double a = m[0];
            while (m[1] - a > maxWindow) {
                pieces.add(new double[]{a, a + maxWindow});
                a += maxWindow;
            }
            pieces.add(new double[]{a, m[1]});
        }
        List<Window> out = new ArrayList<>();
        Window w = null;
        int gap = (int) Math.round(GAP * RATE), max = (int) Math.round(maxWindow * RATE);
        for (double[] p : pieces) {
            long src = Math.round(p[0] * RATE);
            int len = (int) (Math.round(p[1] * RATE) - src);
            if (len <= 0) continue;
            if (w == null || w.length + gap + len > max) {
                w = new Window();
                out.add(w);
            }
            int dst = w.pieces.isEmpty() ? 0 : w.length + gap;
            w.pieces.add(new Piece(src, len, dst));
            w.length = dst + len;
        }
        return out;
    }

    /** Seconds of audio in all windows. */
    static double seconds(List<Window> ws) {
        long n = 0;
        for (Window w : ws) n += w.length;
        return n / (double) RATE;
    }
}
