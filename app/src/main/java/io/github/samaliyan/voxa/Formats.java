package io.github.samaliyan.voxa;

import java.util.List;
import java.util.Locale;

/** Time stamps and export formats (plain text, SRT and WebVTT subtitles). */
final class Formats {
    private Formats() {}

    /** 4:05 / 1:02:03 */
    static String clock(long ms) {
        long s = Math.max(0, ms) / 1000, h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec)
                     : String.format(Locale.ROOT, "%d:%02d", m, sec);
    }

    static String subtitleTime(long ms, char sep) {
        ms = Math.max(0, ms);
        return String.format(Locale.ROOT, "%02d:%02d:%02d%c%03d", ms / 3600000, (ms / 60000) % 60, (ms / 1000) % 60, sep, ms % 1000);
    }

    static String text(List<Paragraphs.Paragraph> paras, boolean times) {
        StringBuilder b = new StringBuilder();
        for (Paragraphs.Paragraph p : paras) {
            if (b.length() > 0) b.append("\n\n");
            if (times) b.append('[').append(clock(p.startMs)).append("] ");
            b.append(p.text);
        }
        return b.toString();
    }

    static String srt(List<Segment> segs) {
        StringBuilder b = new StringBuilder();
        int n = 1;
        for (Segment s : segs) {
            if (s.text.trim().isEmpty()) continue;
            long end = Math.max(s.endMs, s.startMs + 500);
            b.append(n++).append('\n')
             .append(subtitleTime(s.startMs, ',')).append(" --> ").append(subtitleTime(end, ',')).append('\n')
             .append(s.text.trim()).append("\n\n");
        }
        return b.toString();
    }

    static String vtt(List<Segment> segs) {
        StringBuilder b = new StringBuilder("WEBVTT\n\n");
        for (Segment s : segs) {
            if (s.text.trim().isEmpty()) continue;
            long end = Math.max(s.endMs, s.startMs + 500);
            b.append(subtitleTime(s.startMs, '.')).append(" --> ").append(subtitleTime(end, '.')).append('\n')
             .append(s.text.trim()).append("\n\n");
        }
        return b.toString();
    }

    /** Persian digits for display in the Persian interface. */
    static String fa(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            b.append(c >= '0' && c <= '9' ? (char) ('۰' + (c - '0')) : c);
        }
        return b.toString();
    }

    /** "۴۵ دقیقه" / "۱ ساعت و ۵ دقیقه" / "۴۰ ثانیه" */
    static String duration(long ms) {
        long s = Math.round(ms / 1000.0);
        if (s < 60) return fa(String.valueOf(s)) + " ثانیه";
        long m = Math.round(s / 60.0);
        if (m < 60) return fa(String.valueOf(m)) + " دقیقه";
        long h = m / 60, r = m % 60;
        return fa(String.valueOf(h)) + " ساعت" + (r > 0 ? " و " + fa(String.valueOf(r)) + " دقیقه" : "");
    }

    static String size(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) return fa(String.format(Locale.ROOT, "%.1f", bytes / 1073741824.0)) + " گیگابایت";
        if (bytes >= 1024 * 1024) return fa(String.valueOf(Math.round(bytes / 1048576.0))) + " مگابایت";
        return fa(String.valueOf(Math.max(1, bytes / 1024))) + " کیلوبایت";
    }

    /** A file name without characters that file systems refuse. */
    static String fileName(String title, String ext) {
        String t = title == null ? "" : title.replaceAll("\\.[A-Za-z0-9]{1,5}$", "").replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", " ").trim();
        if (t.isEmpty()) t = "transcript";
        if (t.length() > 80) t = t.substring(0, 80).trim();
        return t + "." + ext;
    }
}
