package io.github.samaliyan.voxa;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Turns any recording the phone can play (m4a, mp3, amr, ogg, opus, wav, flac, 3gp, the sound of a
 * video …) into 16 kHz mono 16-bit samples in a file, using the phone's own decoders.
 */
final class AudioDecoder {
    private AudioDecoder() {}

    interface Progress {
        /** @return false to stop */
        boolean update(float fraction);
    }

    static final class Result {
        long samples;          // at 16 kHz
        long durationMs;
    }

    static final class BadFile extends IOException {
        BadFile(String m) { super(m); }
    }

    static Result decode(File in, File out, EnergyVad vad, Progress progress) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        Result r = new Result();
        try {
            try {
                ex.setDataSource(in.getPath());
            } catch (IOException | RuntimeException e) {
                throw new BadFile("unreadable");
            }
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    fmt = f;
                    break;
                }
            }
            if (track < 0) throw new BadFile("no audio track");
            ex.selectTrack(track);
            long durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : 0;
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            try {
                dec = MediaCodec.createDecoderByType(mime);
                dec.configure(fmt, null, null, 0);
                dec.start();
            } catch (IOException | RuntimeException e) {
                throw new BadFile("no decoder for " + mime);
            }

            int rate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 0;
            int channels = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
            int encoding = fmt.containsKey(MediaFormat.KEY_PCM_ENCODING) ? fmt.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
            Resampler rs = null;
            int rsRate = 0;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            int idle = 0;
            float[] mono = new float[0];
            try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out), 1 << 16)) {
                while (true) {
                    boolean worked = false;
                    if (!inputDone) {
                        int ii = dec.dequeueInputBuffer(5000);
                        if (ii >= 0) {
                            ByteBuffer b = dec.getInputBuffer(ii);
                            int n = b == null ? -1 : ex.readSampleData(b, 0);
                            if (n < 0) {
                                dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                dec.queueInputBuffer(ii, 0, n, Math.max(0, ex.getSampleTime()), 0);
                                ex.advance();
                            }
                            worked = true;
                        }
                    }
                    int oi = dec.dequeueOutputBuffer(info, 5000);
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat of = dec.getOutputFormat();
                        if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                        if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = of.getInteger(MediaFormat.KEY_PCM_ENCODING);
                        worked = true;
                    } else if (oi >= 0) {
                        worked = true;
                        ByteBuffer b = dec.getOutputBuffer(oi);
                        if (b != null && info.size > 0) {
                            if (rate <= 0) throw new BadFile("unknown sample rate");
                            if (rs == null || rsRate != rate) {
                                if (rs != null) r.samples += write(os, rs.flush(), vad);
                                rs = new Resampler(rate, 16000);
                                rsRate = rate;
                            }
                            b.position(info.offset);
                            b.limit(info.offset + info.size);
                            b.order(ByteOrder.nativeOrder());
                            int ch = Math.max(1, channels);
                            int bytesPer = bytesPer(encoding);
                            if (bytesPer == 0) throw new BadFile("pcm encoding " + encoding);
                            int frames = info.size / (bytesPer * ch);
                            if (mono.length < frames) mono = new float[frames];
                            for (int f = 0; f < frames; f++) {
                                float sum = 0;
                                for (int c = 0; c < ch; c++) {
                                    sum += read(b, encoding);
                                }
                                mono[f] = sum / ch;
                            }
                            r.samples += write(os, rs.process(mono, 0, frames), vad);
                            if (durUs > 0 && progress != null && !progress.update(Math.min(1f, info.presentationTimeUs / (float) durUs))) {
                                throw new Cancelled();
                            }
                        }
                        dec.releaseOutputBuffer(oi, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                    }
                    if (progress != null && !progress.update(-1)) throw new Cancelled();
                    if (worked) {
                        idle = 0;
                    } else if (++idle > 2000) {      // ~20 s without any progress
                        throw new BadFile("decoder stalled");
                    }
                }
                if (rs != null) r.samples += write(os, rs.flush(), vad);
            }
            if (r.samples == 0) throw new BadFile("no audio decoded");
            r.durationMs = r.samples * 1000 / 16000;
            return r;
        } finally {
            if (dec != null) {
                try { dec.stop(); } catch (RuntimeException ignored) { /* already stopped */ }
                dec.release();
            }
            ex.release();
        }
    }

    /** Bytes per sample of an Android PCM encoding, 0 when unknown. */
    static int bytesPer(int enc) {
        switch (enc) {
            case AudioFormat.ENCODING_PCM_8BIT: return 1;
            case AudioFormat.ENCODING_PCM_16BIT: return 2;
            case AudioFormat.ENCODING_PCM_24BIT_PACKED: return 3;
            case AudioFormat.ENCODING_PCM_32BIT:
            case AudioFormat.ENCODING_PCM_FLOAT: return 4;
            default: return 0;
        }
    }

    private static float read(ByteBuffer b, int enc) {
        switch (enc) {
            case AudioFormat.ENCODING_PCM_8BIT: return ((b.get() & 0xFF) - 128) / 128f;
            case AudioFormat.ENCODING_PCM_24BIT_PACKED: {
                int lo = b.get() & 0xFF, mid = b.get() & 0xFF, hi = b.get();      // little-endian, signed top byte
                return ((hi << 16) | (mid << 8) | lo) / 8388608f;
            }
            case AudioFormat.ENCODING_PCM_32BIT: return b.getInt() / 2147483648f;
            case AudioFormat.ENCODING_PCM_FLOAT: return b.getFloat();
            default: return b.getShort() / 32768f;
        }
    }

    static final class Cancelled extends IOException {
        Cancelled() { super("cancelled"); }
    }

    private static final ThreadLocal<byte[]> BUF = new ThreadLocal<>();

    private static int write(OutputStream os, float[] s, EnergyVad vad) throws IOException {
        if (s.length == 0) return 0;
        byte[] b = BUF.get();
        if (b == null || b.length < s.length * 2) {
            b = new byte[s.length * 2];
            BUF.set(b);
        }
        for (int i = 0; i < s.length; i++) {
            float v = Math.max(-1f, Math.min(1f, s[i]));
            int x = Math.round(v * 32767f);
            b[2 * i] = (byte) x;
            b[2 * i + 1] = (byte) (x >> 8);
        }
        os.write(b, 0, s.length * 2);
        if (vad != null) vad.feed(s, 0, s.length);
        return s.length;
    }
}
