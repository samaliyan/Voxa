package io.github.samaliyan.voxa;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Cleans Whisper's output: Persian letters, spacing, and the typical mistakes of the model on
 * silence or noise (credits of the subtitles it was trained on, endless repetitions).
 */
final class TextFilter {
    private TextFilter() {}

    /** Lines Whisper invents from subtitle credits; a segment that contains one is dropped. */
    private static final String[] CREDITS = {
            "amara.org", "untertitel im auftrag", "untertitelung im auftrag", "untertitel der amara",
            "untertitel von stephanie geiges", "untertitelung des zdf", "untertitel: zdf", "copyright wdr",
            "subtitles by the amara", "subtitles by", "transcribed by", "captioning by",
            "زیرنویس فارسی", "زیرنویس توسط", "ترجمه و زیرنویس", "زیرنویس از", "سابسکرایب", "کانال ما را"
    };
    /** Phrases that are dropped only when they are the whole segment. */
    private static final String[] ALONE = {
            "thank you for watching", "thanks for watching", "please subscribe",
            "vielen dank fürs zuschauen", "danke fürs zuschauen",
            "ممنون که تماشا کردید", "ممنون از تماشای شما", "با تشکر از تماشای شما"
    };

    static String clean(String text, String lang) {
        if (text == null) return "";
        String t = text.replace("�", "");
        t = Normalizer.normalize(t, Normalizer.Form.NFC);
        if ("fa".equals(lang) || containsPersian(t)) {
            t = t.replace('ي', 'ی')     // Arabic yeh → Persian yeh
                 .replace('ى', 'ی')     // alef maksura → Persian yeh
                 .replace('ك', 'ک');    // Arabic kaf → Persian kaf
            t = persianPunctuation(t);
        }
        t = t.replaceAll("[ \\t\\u00A0]+", " ").trim();
        // no space before punctuation
        t = t.replaceAll(" +([.,!?:;،؛؟])", "$1");
        return collapseRepeats(t);
    }

    /**
     * ? ; , after Persian words become ؟ ؛ ، (spaces before them are removed). After a Latin word
     * (German or English inside a Persian text) they stay as they are; a comma between digits (1,000) stays.
     */
    static String persianPunctuation(String t) {
        StringBuilder b = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (ch == '?' || ch == ';' || ch == ',') {
                int j = b.length() - 1;
                while (j >= 0 && b.charAt(j) == ' ') j--;
                char prev = j >= 0 ? b.charAt(j) : ' ';
                char next = i + 1 < t.length() ? t.charAt(i + 1) : ' ';
                boolean latin = Character.isLetter(prev) && prev < '\u0600';
                boolean number = ch == ',' && Character.isDigit(prev) && Character.isDigit(next);
                if (!latin && !number) {
                    b.setLength(j + 1);
                    b.append(ch == '?' ? '؟' : ch == ';' ? '؛' : '،');
                    continue;
                }
            }
            b.append(ch);
        }
        return b.toString();
    }

    static boolean containsPersian(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '؀' && c <= 'ۿ') return true;
        }
        return false;
    }

    static boolean isNoise(String cleaned) {
        String t = cleaned.toLowerCase(Locale.ROOT).trim();
        if (t.isEmpty()) return true;
        boolean letters = false;
        for (int i = 0; i < t.length() && !letters; i++) letters = Character.isLetterOrDigit(t.charAt(i));
        if (!letters) return true;                         // only symbols ("...", "♪")
        for (String c : CREDITS) if (t.contains(c)) return true;
        String bare = t.replaceAll("[\\s.!؟?،,]+$", "");
        for (String a : ALONE) if (bare.equals(a.replaceAll("[.]+$", ""))) return true;
        return t.matches("^[\\[(（].*[\\])）]$");      // [Music], (applause)
    }

    /**
     * A word or short phrase repeated many times in a row (a known Whisper failure) is kept once.
     * Natural repetition (two or three times) is left as spoken.
     */
    static String collapseRepeats(String t) {
        String[] w = t.split(" ");
        if (w.length < 8) return t;
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < w.length) {
            boolean collapsed = false;
            for (int n = 1; n <= 6 && i + n * 4 <= w.length; n++) {
                int reps = 1;
                while (i + (reps + 1) * n <= w.length && same(w, i, i + reps * n, n)) reps++;
                if (reps >= 4) {
                    for (int k = 0; k < n; k++) out.add(w[i + k]);
                    i += reps * n;
                    collapsed = true;
                    break;
                }
            }
            if (!collapsed) out.add(w[i++]);
        }
        return String.join(" ", out);
    }

    private static boolean same(String[] w, int a, int b, int n) {
        for (int k = 0; k < n; k++) if (!w[a + k].equals(w[b + k])) return false;
        return true;
    }

    /**
     * Cleans a list of segments in order: drops invented lines and a segment that repeats the one
     * before it word for word more than once.
     */
    static List<Segment> filter(List<Segment> in, String lang) {
        List<Segment> out = new ArrayList<>();
        String prev = null;
        int run = 0;
        for (Segment s : in) {
            String c = clean(s.text, lang);
            if (isNoise(c)) continue;
            if (c.equals(prev)) {
                if (++run >= 2) continue;
            } else {
                run = 0;
            }
            prev = c;
            out.add(s.withText(c));
        }
        return out;
    }
}
