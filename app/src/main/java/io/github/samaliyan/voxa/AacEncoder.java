package io.github.samaliyan.voxa;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/**
 * Small upload files for the online engine: 16 kHz mono AAC (m4a, 32 kbit/s, about 2.4 MB per
 * 10 minutes). If the phone's encoder fails, a WAV file is written instead.
 */
final class AacEncoder {
    private AacEncoder() {}

    /** @return the MIME type of the file written */
    static String encode(float[] s, File out) throws IOException {
        try {
            aac(s, out);
            return "audio/mp4";
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            wav(s, out);
            return "audio/wav";
        }
    }

    private static void aac(float[] s, File out) throws IOException {
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 16000, 1);
        f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        f.setInteger(MediaFormat.KEY_BIT_RATE, 32000);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        MediaCodec enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        MediaMuxer mux = null;
        boolean muxStarted = false;
        try {
            enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();
            mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int trackIdx = -1;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int pos = 0;
            boolean inDone = false;
            int idle = 0;
            while (true) {
                boolean worked = false;
                if (!inDone) {
                    int ii = enc.dequeueInputBuffer(5000);
                    if (ii >= 0) {
                        ByteBuffer b = enc.getInputBuffer(ii);
                        if (b == null) throw new IOException("no input buffer");
                        b.clear();
                        int n = Math.min(s.length - pos, b.remaining() / 2);
                        long ptsUs = pos * 1_000_000L / 16000;
                        if (n <= 0) {
                            enc.queueInputBuffer(ii, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            for (int i = 0; i < n; i++) {
                                int x = Math.round(Math.max(-1f, Math.min(1f, s[pos + i])) * 32767f);
                                b.put((byte) x);
                                b.put((byte) (x >> 8));
                            }
                            enc.queueInputBuffer(ii, 0, n * 2, ptsUs, 0);
                            pos += n;
                        }
                        worked = true;
                    }
                }
                int oi = enc.dequeueOutputBuffer(info, 5000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    trackIdx = mux.addTrack(enc.getOutputFormat());
                    mux.start();
                    muxStarted = true;
                    worked = true;
                } else if (oi >= 0) {
                    worked = true;
                    ByteBuffer b = enc.getOutputBuffer(oi);
                    boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    if (b != null && info.size > 0 && !config) {
                        if (!muxStarted) throw new IOException("muxer not started");
                        b.position(info.offset);
                        b.limit(info.offset + info.size);
                        mux.writeSampleData(trackIdx, b, info);
                    }
                    enc.releaseOutputBuffer(oi, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
                if (worked) idle = 0;
                else if (++idle > 2000) throw new IOException("encoder stalled");
            }
            if (!muxStarted) throw new IOException("no output");
        } finally {
            try { enc.stop(); } catch (RuntimeException ignored) { /* not started */ }
            enc.release();
            if (mux != null) {
                try {
                    if (muxStarted) mux.stop();
                } finally {
                    mux.release();
                }
            }
        }
    }

    static void wav(float[] s, File out) throws IOException {
        int dataLen = s.length * 2;
        byte[] h = new byte[44];
        put(h, 0, "RIFF");
        le32(h, 4, 36 + dataLen);
        put(h, 8, "WAVE");
        put(h, 12, "fmt ");
        le32(h, 16, 16);
        h[20] = 1;              // PCM
        h[22] = 1;              // mono
        le32(h, 24, 16000);
        le32(h, 28, 32000);     // byte rate
        h[32] = 2;              // block align
        h[34] = 16;             // bits
        put(h, 36, "data");
        le32(h, 40, dataLen);
        try (OutputStream o = new FileOutputStream(out)) {
            o.write(h);
            byte[] b = new byte[8192];
            int k = 0;
            for (float v : s) {
                int x = Math.round(Math.max(-1f, Math.min(1f, v)) * 32767f);
                b[k++] = (byte) x;
                b[k++] = (byte) (x >> 8);
                if (k == b.length) {
                    o.write(b);
                    k = 0;
                }
            }
            o.write(b, 0, k);
        }
    }

    private static void put(byte[] b, int at, String s) {
        for (int i = 0; i < 4; i++) b[at + i] = (byte) s.charAt(i);
    }

    private static void le32(byte[] b, int at, int v) {
        b[at] = (byte) v;
        b[at + 1] = (byte) (v >> 8);
        b[at + 2] = (byte) (v >> 16);
        b[at + 3] = (byte) (v >> 24);
    }
}
