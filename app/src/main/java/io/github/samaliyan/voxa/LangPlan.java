package io.github.samaliyan.voxa;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Recordings that mix two languages, such as a German class taught in Persian. Whisper writes a whole
 * window in one language (speech in the other one comes out translated or spelled in the wrong
 * script), so the speech is cut into short units, the language of each unit is found, and units of the
 * same language are joined into work windows that are each recognised in their own language.
 */
final class LangPlan {
    private LangPlan() {}

    static final double UNIT_MAX = 10;      // seconds; longer speech is cut evenly
    static final double UNIT_MIN = 0.8;     // shorter units are not measured: they take a neighbour's language
    static final double PAD = 0.15, MERGE = 0.3;

    /** Speech cut into units of at most {@link #UNIT_MAX} seconds, each a window with one piece. */
    static List<SpeechWindows.Window> units(List<double[]> speech, double totalSec) {
        return units(speech, totalSec, UNIT_MAX);
    }

    static List<SpeechWindows.Window> units(List<double[]> speech, double totalSec, double maxSec) {
        List<double[]> parts = new ArrayList<>();
        for (double[] s : speech) {
            double a = Math.max(0, s[0] - PAD), b = Math.min(totalSec, s[1] + PAD);
            if (b - a > 0.05) parts.add(new double[]{a, b});
        }
        parts.sort(Comparator.comparingDouble(p -> p[0]));
        List<double[]> merged = new ArrayList<>();
        for (double[] p : parts) {
            double[] last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && p[0] - last[1] < MERGE) last[1] = Math.max(last[1], p[1]);
            else merged.add(new double[]{p[0], p[1]});
        }
        List<SpeechWindows.Window> out = new ArrayList<>();
        for (double[] m : merged) {
            int n = (int) Math.ceil((m[1] - m[0]) / maxSec - 1e-9);
            n = Math.max(1, n);
            double step = (m[1] - m[0]) / n;
            for (int i = 0; i < n; i++) {
                long src = Math.round((m[0] + i * step) * SpeechWindows.RATE);
                long end = i == n - 1 ? Math.round(m[1] * SpeechWindows.RATE) : Math.round((m[0] + (i + 1) * step) * SpeechWindows.RATE);
                int len = (int) (end - src);
                if (len <= 0) continue;
                SpeechWindows.Window w = new SpeechWindows.Window();
                w.pieces.add(new SpeechWindows.Piece(src, len, 0));
                w.length = len;
                out.add(w);
            }
        }
        return out;
    }

    /**
     * The language of a unit from the engine's probabilities.
     * @return index into codes of the most likely one
     */
    static int best(float[] probs) {
        int b = 0;
        for (int i = 1; i < probs.length; i++) if (probs[i] > probs[b]) b = i;
        return b;
    }

    /** Share of the most likely language among the ones asked for (0.5 = a coin toss between two). */
    static float confidence(float[] probs) {
        float sum = 0;
        for (float p : probs) sum += Math.max(0, p);
        return sum <= 0 ? 0 : Math.max(0, probs[best(probs)]) / sum;
    }

    /**
     * Final language of every unit. Units that were not measured (null) or are short and doubtful take
     * the language of the speech around them; a single doubtful unit between two of the other language
     * follows its neighbours.
     * @param langs    measured language per unit, or null
     * @param conf     confidence per unit (see {@link #confidence})
     * @param seconds  length per unit
     * @param fallback language when nothing was measured at all
     */
    static String[] decide(String[] langs, float[] conf, double[] seconds, String fallback) {
        int n = langs.length;
        String[] a = new String[n];
        for (int i = 0; i < n; i++) {
            a[i] = langs[i];
            if (a[i] != null && conf[i] < 0.6f && seconds[i] < 2.5) a[i] = null;
        }
        String[] b = a.clone();
        for (int i = 1; i + 1 < n; i++) {
            if (a[i] != null && conf[i] < 0.8f && a[i - 1] != null && a[i - 1].equals(a[i + 1]) && !a[i].equals(a[i - 1])) {
                b[i] = a[i - 1];
            }
        }
        String first = null;
        for (String s : b) if (s != null) { first = s; break; }
        if (first == null) first = fallback;
        String prev = first;
        for (int i = 0; i < n; i++) {
            if (b[i] == null) b[i] = prev; else prev = b[i];
        }
        return b;
    }

    static final class Group {
        final SpeechWindows.Window window;
        final String lang;

        Group(SpeechWindows.Window window, String lang) {
            this.window = window;
            this.lang = lang;
        }
    }

    /** Joins following units of the same language into windows of at most maxSec seconds. */
    static List<Group> group(List<SpeechWindows.Window> units, String[] langs, double maxSec) {
        List<Group> out = new ArrayList<>();
        int gap = (int) Math.round(SpeechWindows.GAP * SpeechWindows.RATE), max = (int) Math.round(maxSec * SpeechWindows.RATE);
        SpeechWindows.Window cur = null;
        String curLang = null;
        for (int i = 0; i < units.size(); i++) {
            SpeechWindows.Window u = units.get(i);
            for (SpeechWindows.Piece p : u.pieces) {
                if (cur == null || !langs[i].equals(curLang) || cur.length + gap + p.len > max) {
                    cur = new SpeechWindows.Window();
                    curLang = langs[i];
                    out.add(new Group(cur, curLang));
                }
                int dst = cur.pieces.isEmpty() ? 0 : cur.length + gap;
                cur.pieces.add(new SpeechWindows.Piece(p.src, p.len, dst));
                cur.length = dst + p.len;
            }
        }
        return out;
    }

    /**
     * For an online result whose language was found by the service: the language to use among the
     * asked ones. When the service names another language (Persian is sometimes taken for Arabic or
     * Urdu), the script of the text decides.
     */
    static String pick(String found, String text, String[] codes) {
        for (String c : codes) if (c.equals(found)) return c;
        boolean arabicScript = TextFilter.containsPersian(text == null ? "" : text);
        for (String c : codes) {
            boolean rtl = "fa".equals(c) || "ar".equals(c);
            if (rtl == arabicScript) return c;
        }
        return codes[0];
    }
}
