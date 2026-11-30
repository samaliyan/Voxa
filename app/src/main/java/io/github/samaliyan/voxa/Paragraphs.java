package io.github.samaliyan.voxa;

import java.util.ArrayList;
import java.util.List;

/** Groups segments into readable paragraphs: a new one after a pause or when one gets long. */
final class Paragraphs {
    private Paragraphs() {}

    static final class Paragraph {
        final long startMs;
        long endMs;
        final StringBuilder text = new StringBuilder();
        final int firstSegment;
        int lastSegment;

        Paragraph(long startMs, int firstSegment) {
            this.startMs = startMs;
            this.firstSegment = firstSegment;
        }
    }

    static final long PAUSE_MS = 1500;

    static List<Paragraph> build(List<Segment> segs) {
        List<Paragraph> out = new ArrayList<>();
        Paragraph cur = null;
        for (int i = 0; i < segs.size(); i++) {
            Segment s = segs.get(i);
            String t = s.text.trim();
            if (t.isEmpty()) continue;
            boolean start = cur == null
                    || s.startMs - cur.endMs >= PAUSE_MS
                    || (cur.text.length() >= 420 && endsSentence(cur.text))
                    || cur.text.length() >= 900;
            if (start) {
                cur = new Paragraph(s.startMs, i);
                out.add(cur);
            } else {
                cur.text.append(' ');
            }
            cur.text.append(t);
            cur.endMs = s.endMs;
            cur.lastSegment = i;
        }
        return out;
    }

    static boolean endsSentence(CharSequence t) {
        if (t.length() == 0) return false;
        char c = t.charAt(t.length() - 1);
        return c == '.' || c == '!' || c == '?' || c == '؟' || c == '…' || c == '»' || c == '"';
    }
}
