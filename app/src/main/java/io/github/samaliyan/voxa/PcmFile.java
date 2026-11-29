package io.github.samaliyan.voxa;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/** Reads parts of the 16 kHz 16-bit mono file written by AudioDecoder. */
final class PcmFile implements AutoCloseable {
    private final RandomAccessFile f;
    final long samples;
    private byte[] buf = new byte[0];

    PcmFile(File file) throws IOException {
        f = new RandomAccessFile(file, "r");
        samples = f.length() / 2;
    }

    /** Reads n samples from position start into dst[off…]; past the end is silence. */
    void read(long start, float[] dst, int off, int n) throws IOException {
        int have = (int) Math.max(0, Math.min(n, samples - start));
        if (buf.length < have * 2) buf = new byte[have * 2];
        f.seek(start * 2);
        f.readFully(buf, 0, have * 2);
        for (int i = 0; i < have; i++) dst[off + i] = (short) ((buf[2 * i] & 0xFF) | (buf[2 * i + 1] << 8)) / 32768f;
        for (int i = have; i < n; i++) dst[off + i] = 0;
    }

    /** The audio of a window: its pieces one after the other, with silence between them. */
    float[] window(SpeechWindows.Window w) throws IOException {
        float[] out = new float[w.length];
        for (SpeechWindows.Piece p : w.pieces) read(p.src, out, p.dst, p.len);
        return out;
    }

    @Override public void close() throws IOException {
        f.close();
    }
}
