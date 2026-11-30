package io.github.samaliyan.voxa;

/**
 * Streaming sample-rate converter (band-limited, windowed-sinc interpolation).
 * Speech recognition needs 16 kHz; phones record at 8–48 kHz. Before downsampling the signal is
 * low-pass filtered below the new Nyquist frequency, so high sounds do not fold into the speech band.
 * Feed input with {@link #process}, then call {@link #flush} once at the end.
 */
final class Resampler {
    private static final int RES = 512;      // filter table points per input sample
    private static final int ZEROS = 8;      // zero crossings of the sinc on each side

    private final boolean passthrough;
    private final double step;               // input samples per output sample
    private final int half;                  // filter half-width in input samples
    private final float[] table;             // filter value at distance i/RES (input samples)
    private float[] buf;
    private int bufLen;
    private long base;                       // stream index of buf[0] (the stream starts with `half` zeros)
    private long totalIn, totalOut;          // totalOut = index of the next output sample

    Resampler(int inRate, int outRate) {
        if (inRate <= 0 || outRate <= 0) throw new IllegalArgumentException("rate");
        passthrough = inRate == outRate;
        step = (double) inRate / outRate;
        double fc = 0.5 * Math.min(1.0, 1.0 / step) * 0.92;   // cutoff in cycles per input sample
        half = (int) Math.ceil(ZEROS / (2 * fc));
        table = new float[half * RES + 2];
        for (int i = 0; i < table.length; i++) {
            double d = (double) i / RES;
            if (d >= half) { table[i] = 0; continue; }
            double x = 2 * fc * d;
            double sinc = x == 0 ? 1 : Math.sin(Math.PI * x) / (Math.PI * x);
            double w = d / half;                                 // Blackman window
            double win = 0.42 + 0.5 * Math.cos(Math.PI * w) + 0.08 * Math.cos(2 * Math.PI * w);
            table[i] = (float) (2 * fc * sinc * win);
        }
        buf = new float[Math.max(4096, 4 * half)];
        bufLen = half;          // leading silence, so the first output sample sits on the first input sample
    }

    /** Converts the next block; the result may be empty. */
    float[] process(float[] in, int off, int len) {
        if (passthrough) {
            float[] out = new float[len];
            System.arraycopy(in, off, out, 0, len);
            totalIn += len;
            totalOut += len;
            return out;
        }
        append(in, off, len);
        totalIn += len;
        return drain(Long.MAX_VALUE);
    }

    /** Ends the stream: returns the last output samples. */
    float[] flush() {
        if (passthrough) return new float[0];
        long expected = (long) Math.ceil(totalIn / step);
        append(new float[half + 2], 0, half + 2);
        return drain(expected - totalOut);
    }

    private void append(float[] in, int off, int len) {
        if (bufLen + len > buf.length) {
            float[] nb = new float[Math.max(buf.length * 2, bufLen + len)];
            System.arraycopy(buf, 0, nb, 0, bufLen);
            buf = nb;
        }
        System.arraycopy(in, off, buf, bufLen, len);
        bufLen += len;
    }

    /** Position of output sample n in the stream; computed the same way however the input was split. */
    private double at(long n) {
        return half + n * step;
    }

    private float[] drain(long limit) {
        long last = base + bufLen - 1 - half;               // last stream index an output may sit on
        long n0 = totalOut, n = n0;
        while (n - n0 < limit && Math.floor(at(n)) <= last) n++;
        float[] out = new float[(int) (n - n0)];
        for (long o = n0; o < n; o++) out[(int) (o - n0)] = sample(at(o));
        totalOut = n;
        long drop = (long) Math.floor(at(n)) - half - base;
        if (drop > 0) {
            int d = (int) Math.min(drop, bufLen);
            System.arraycopy(buf, d, buf, 0, bufLen - d);
            bufLen -= d;
            base += d;
        }
        return out;
    }

    private float sample(double t) {
        long i0 = (long) Math.floor(t);
        double frac = t - i0;
        double acc = 0;
        long from = Math.max(base, i0 - half + 1), to = Math.min(base + bufLen - 1, i0 + half);
        for (long k = from; k <= to; k++) {
            double d = Math.abs(frac + (i0 - k)) * RES;
            int j = (int) d;
            if (j >= table.length - 1) continue;
            double f = d - j;
            acc += buf[(int) (k - base)] * (table[j] + (table[j + 1] - table[j]) * f);
        }
        return (float) acc;
    }
}
