package io.github.samaliyan.voxa;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Tests of the plain-Java parts of the app (run by tests/run_core.sh, no Android needed). */
public final class CoreTest {
    private static int failures, checks;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    private static void eq(Object got, Object want, String what) {
        check(want.equals(got), what + "\n   want: " + want + "\n   got:  " + got);
    }

    public static void main(String[] args) {
        resampler();
        energyVad();
        windows();
        textFilter();
        paragraphs();
        formats();
        langPlan();
        System.out.println(checks + " checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    // ------------------------------------------------------------------ resampler

    private static float[] sine(int rate, double hz, double sec, double amp) {
        float[] s = new float[(int) (rate * sec)];
        for (int i = 0; i < s.length; i++) s[i] = (float) (amp * Math.sin(2 * Math.PI * hz * i / rate));
        return s;
    }

    private static float[] run(Resampler r, float[] in, int[] chunks) {
        float[] out = new float[0];
        int off = 0, c = 0;
        while (off < in.length) {
            int n = Math.min(chunks[c++ % chunks.length], in.length - off);
            out = concat(out, r.process(in, off, n));
            off += n;
        }
        return concat(out, r.flush());
    }

    private static float[] concat(float[] a, float[] b) {
        float[] o = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, o, a.length, b.length);
        return o;
    }

    private static double rms(float[] s, int from, int to) {
        double e = 0;
        for (int i = from; i < to; i++) e += s[i] * s[i];
        return Math.sqrt(e / (to - from));
    }

    private static void resampler() {
        for (int rate : new int[]{8000, 11025, 22050, 32000, 44100, 48000}) {
            float[] in = sine(rate, 440, 3.0, 0.5);
            float[] out = run(new Resampler(rate, 16000), in, new int[]{1024});
            long want = (long) Math.ceil(in.length * 16000.0 / rate);
            eq((long) out.length, want, "resampled length " + rate);
            double r = rms(out, 1000, out.length - 1000);
            check(Math.abs(r - 0.5 / Math.sqrt(2)) < 0.01, "440 Hz keeps its level from " + rate + " (rms " + r + ")");
            // compare with the exact 440 Hz sine at 16 kHz (phase aligned: sample 0 = input sample 0)
            float[] ideal = sine(16000, 440, out.length / 16000.0 + 1, 0.5);
            double err = 0;
            for (int i = 1000; i < out.length - 1000; i++) err = Math.max(err, Math.abs(out[i] - ideal[i]));
            check(err < 0.01, "waveform accurate from " + rate + " (max error " + err + ")");
        }
        // chunking must not change the result
        float[] in = sine(44100, 1000, 2.0, 0.3);
        float[] a = run(new Resampler(44100, 16000), in, new int[]{in.length});
        Random rnd = new Random(1);
        int[] sizes = new int[50];
        for (int i = 0; i < sizes.length; i++) sizes[i] = 1 + rnd.nextInt(3000);
        float[] b = run(new Resampler(44100, 16000), in, sizes);
        check(Arrays.equals(a, b), "same output for any block size");
        // a 12 kHz tone cannot exist at 16 kHz: it must be filtered, not folded to 4 kHz
        float[] hi = run(new Resampler(48000, 16000), sine(48000, 12000, 2.0, 0.5), new int[]{4096});
        double lvl = rms(hi, 1000, hi.length - 1000);
        check(lvl < 0.005, "12 kHz removed when downsampling (rms " + lvl + ")");
        float[] same = run(new Resampler(16000, 16000), in, new int[]{777});
        check(Arrays.equals(same, in), "16 kHz passes through unchanged");
    }

    // ------------------------------------------------------------------ VAD

    private static void energyVad() {
        Random rnd = new Random(2);
        float[] s = new float[16000 * 10];
        for (int i = 0; i < s.length; i++) s[i] = (float) (rnd.nextGaussian() * 0.002);       // noise floor
        for (int i = 16000 * 2; i < 16000 * 4; i++) s[i] += (float) (0.3 * Math.sin(i * 0.1)); // speech 2–4 s
        for (int i = 16000 * 7; i < 16000 * 8; i++) s[i] += (float) (0.1 * Math.sin(i * 0.2)); // quieter 7–8 s
        EnergyVad v = new EnergyVad();
        for (int off = 0; off < s.length; off += 1000) v.feed(s, off, Math.min(1000, s.length - off));
        List<double[]> r = v.finish();
        eq(r.size(), 2, "two speech parts found");
        if (r.size() == 2) {
            check(Math.abs(r.get(0)[0] - 2) < 0.05 && Math.abs(r.get(0)[1] - 4) < 0.05, "first part 2–4 s");
            check(Math.abs(r.get(1)[0] - 7) < 0.05 && Math.abs(r.get(1)[1] - 8) < 0.05, "second part 7–8 s");
        }
        eq(new EnergyVad().finish().size(), 0, "empty input");
    }

    // ------------------------------------------------------------------ windows

    private static void windows() {
        List<double[]> sp = new ArrayList<>();
        sp.add(new double[]{10, 20});
        sp.add(new double[]{20.5, 30});      // merged with the part before (gap < 1 s)
        sp.add(new double[]{100, 110});
        sp.add(new double[]{500, 900});      // longer than a window: cut
        List<SpeechWindows.Window> ws = SpeechWindows.build(sp, 1000, 0.25, 1.0, 120);
        // parts: 9.75–30.25, 99.75–110.25, 499.75–619.75, 619.75–739.75, 739.75–859.75, 859.75–900.25
        int pieces = 0;
        for (SpeechWindows.Window w : ws) {
            pieces += w.pieces.size();
            check(w.length <= 120 * 16000, "window not longer than 120 s");
        }
        eq(pieces, 6, "pieces after merge and cut");
        SpeechWindows.Window first = ws.get(0);
        eq(first.pieces.size(), 2, "first window holds the first two parts");
        eq(first.toSourceMs(0), 9750L, "window start maps to 9.75 s");
        eq(first.toSourceMs(5), 14750L, "5 s into window = 14.75 s");
        double secondStart = first.pieces.get(1).dst / 16000.0;
        eq(Math.round(secondStart * 100) / 100.0, 20.5 + SpeechWindows.GAP, "second piece after a pause");
        eq(first.toSourceMs(secondStart + 1), 100750L, "time in second piece maps to 100.75 s");
        eq(first.toSourceMs(20.6), 30250L, "time in the pause maps to the end of the piece before");
        double total = SpeechWindows.seconds(ws);
        check(total < 440 && total > 425, "silence left out (" + total + " s of 1000)");
        eq(SpeechWindows.build(new ArrayList<>(), 100, 0.25, 1, 120).size(), 0, "no speech → no windows");
        List<double[]> edge = new ArrayList<>();
        edge.add(new double[]{-1, 0.5});
        edge.add(new double[]{99.9, 120});
        List<SpeechWindows.Window> we = SpeechWindows.build(edge, 100, 0.25, 1, 120);
        eq(we.get(we.size() - 1).pieces.get(we.get(we.size() - 1).pieces.size() - 1).src
                + we.get(we.size() - 1).pieces.get(we.get(we.size() - 1).pieces.size() - 1).len, 1600000L, "clamped to the recording end");
    }

    // ------------------------------------------------------------------ text

    private static void textFilter() {
        eq(TextFilter.clean(" سلام  علي كجا ميري ? ", "fa"), "سلام علی کجا میری؟", "Persian letters and question mark");
        eq(TextFilter.clean("قیمت 1,000 تومان , خوب", "fa"), "قیمت 1,000 تومان، خوب", "comma between digits kept");
        eq(TextFilter.clean("استاد پرسید Wie heißt du? یعنی اسمت چیه ?", ""), "استاد پرسید Wie heißt du? یعنی اسمت چیه؟",
                "mixed text: German question mark kept, Persian one converted");
        eq(TextFilter.clean("Ja, genau. خب, بریم", "fa"), "Ja, genau. خب، بریم", "comma after a German word kept");
        eq(TextFilter.clean("Hello , world !", "en"), "Hello, world!", "space before punctuation");
        eq(TextFilter.clean("Hello? Yes", "en"), "Hello? Yes", "English question mark stays");
        check(TextFilter.isNoise("Untertitel im Auftrag des ZDF, 2020"), "ZDF credit");
        check(TextFilter.isNoise("زیرنویس توسط امیر"), "Persian credit");
        check(TextFilter.isNoise("[Music]"), "bracketed sound");
        check(TextFilter.isNoise("..."), "only dots");
        check(TextFilter.isNoise("Thanks for watching!"), "thanks for watching");
        check(!TextFilter.isNoise("Thank you."), "a real thank you stays");
        check(!TextFilter.isNoise("قرار شد فردا جلسه داشته باشیم"), "normal Persian stays");
        eq(TextFilter.collapseRepeats("a b c d e f g h"), "a b c d e f g h", "no repeat");
        eq(TextFilter.collapseRepeats("و بعد و بعد و بعد و بعد و بعد و بعد رفتیم خانه"), "و بعد رفتیم خانه", "phrase loop");
        eq(TextFilter.collapseRepeats("نه نه نه گفتم که این کار را نکن"), "نه نه نه گفتم که این کار را نکن", "natural repetition kept");
        List<Segment> in = new ArrayList<>();
        in.add(new Segment(0, 1000, " سلام"));
        in.add(new Segment(1000, 2000, "سلام"));
        in.add(new Segment(2000, 3000, "سلام"));
        in.add(new Segment(3000, 4000, "سلام"));
        in.add(new Segment(4000, 5000, "زیرنویس فارسی"));
        in.add(new Segment(5000, 6000, "خوبی؟"));
        List<Segment> out = TextFilter.filter(in, "fa");
        eq(out.size(), 3, "repeated and credit segments removed");
        eq(out.get(out.size() - 1).text, "خوبی؟", "last kept");
    }

    private static void paragraphs() {
        List<Segment> s = new ArrayList<>();
        s.add(new Segment(0, 2000, "سلام."));
        s.add(new Segment(2100, 4000, "حالت چطوره؟"));
        s.add(new Segment(7000, 9000, "این پاراگراف دوم است."));
        s.add(new Segment(9000, 9500, " "));
        List<Paragraphs.Paragraph> p = Paragraphs.build(s);
        eq(p.size(), 2, "pause starts a paragraph");
        eq(p.get(0).text.toString(), "سلام. حالت چطوره؟", "joined with a space");
        eq(p.get(1).startMs, 7000L, "second paragraph start");
        eq(p.get(1).firstSegment, 2, "segment index kept");
        StringBuilder longText = new StringBuilder();
        List<Segment> l = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            l.add(new Segment(i * 1000L, i * 1000L + 900, "این یک جملهٔ نسبتاً طولانی برای آزمایش است."));
            longText.append("x");
        }
        check(Paragraphs.build(l).size() >= 3, "long speech is split into paragraphs");
    }

    private static void formats() {
        eq(Formats.clock(65_000), "1:05", "clock m:ss");
        eq(Formats.clock(3_723_000), "1:02:03", "clock h:mm:ss");
        eq(Formats.subtitleTime(3_723_045, ','), "01:02:03,045", "srt time");
        List<Segment> s = new ArrayList<>();
        s.add(new Segment(0, 1500, "Hallo"));
        s.add(new Segment(2000, 2000, "Welt"));
        eq(Formats.srt(s), "1\n00:00:00,000 --> 00:00:01,500\nHallo\n\n2\n00:00:02,000 --> 00:00:02,500\nWelt\n\n", "srt");
        check(Formats.vtt(s).startsWith("WEBVTT\n\n00:00:00.000 --> 00:00:01.500\nHallo"), "vtt");
        eq(Formats.fa("12:05"), "۱۲:۰۵", "Persian digits");
        eq(Formats.duration(45_000), "۴۵ ثانیه", "duration seconds");
        eq(Formats.duration(3_900_000), "۱ ساعت و ۵ دقیقه", "duration hours");
        eq(Formats.fileName("جلسه/فردا?.m4a", "txt"), "جلسه فردا.txt", "file name");
        eq(Formats.fileName("", "srt"), "transcript.srt", "empty file name");
        List<Paragraphs.Paragraph> p = Paragraphs.build(s);
        eq(Formats.text(p, true), "[0:00] Hallo Welt", "text with times");
    }

    // ------------------------------------------------------------------ two languages in one recording

    private static void langPlan() {
        check(Lang.isMixed("fa+de") && !Lang.isMixed("fa") && !Lang.isMixed("auto"), "mixed codes recognised");
        eq(Arrays.toString(Lang.parts("fa+de")), "[fa, de]", "mixed code parts");
        eq(Lang.CODES.length, Lang.PICKER.length, "a picker label for every language");
        eq(Lang.label("fa+de"), "فارسی + آلمانی", "mixed label");
        eq(Lang.stylePrompt("fa+de"), "", "no style prompt for two languages");

        // units: 25 s of speech is cut into three ~8.3 s units; separate sentences stay separate
        List<double[]> speech = new ArrayList<>();
        speech.add(new double[]{1, 26});
        speech.add(new double[]{30, 32});
        speech.add(new double[]{32.2, 33});     // a short pause: joined to the one before
        List<SpeechWindows.Window> u = LangPlan.units(speech, 60);
        eq(u.size(), 4, "units: long speech cut, close parts joined");
        boolean ok = true;
        for (SpeechWindows.Window w : u) ok &= w.length <= LangPlan.UNIT_MAX * 16000 + 1 && w.pieces.size() == 1;
        check(ok, "units are at most 10 s, one piece each");
        eq(u.get(0).sourceStart(), Math.round(0.85 * 16000), "first unit starts with the padding");
        long cover = 0;
        for (int i = 0; i < 3; i++) cover += u.get(i).length;
        eq(cover, Math.round(26.15 * 16000) - Math.round(0.85 * 16000), "the cut units cover the long speech without gaps");
        check(LangPlan.units(new ArrayList<>(), 10).isEmpty(), "no speech, no units");

        // probabilities
        eq(LangPlan.best(new float[]{0.2f, 0.7f}), 1, "most likely language");
        check(Math.abs(LangPlan.confidence(new float[]{0.3f, 0.1f}) - 0.75f) < 1e-6, "confidence is the share among the asked languages");
        eq(LangPlan.confidence(new float[]{0f, 0f}), 0f, "no confidence without probabilities");

        // decisions
        String[] d = LangPlan.decide(new String[]{"fa", "fa", "de", "fa", "fa"}, new float[]{.9f, .9f, .7f, .9f, .9f},
                new double[]{5, 5, 5, 5, 5}, "fa");
        eq(String.join(",", d), "fa,fa,fa,fa,fa", "a single doubtful unit follows its neighbours");
        d = LangPlan.decide(new String[]{"fa", "fa", "de", "fa"}, new float[]{.9f, .9f, .95f, .9f}, new double[]{5, 5, 5, 5}, "fa");
        eq(String.join(",", d), "fa,fa,de,fa", "a sure German sentence inside Persian stays German");
        d = LangPlan.decide(new String[]{null, "de", "de", null, "fa"}, new float[]{0, .9f, .55f, 0, .9f}, new double[]{0.5, 5, 2, 0.5, 5}, "fa");
        eq(String.join(",", d), "de,de,de,de,fa", "unmeasured and short doubtful units take the language before them");
        d = LangPlan.decide(new String[]{null, null}, new float[]{0, 0}, new double[]{1, 1}, "fa");
        eq(String.join(",", d), "fa,fa", "nothing measured: the first language");

        // groups: following units of one language become one window, mapped back to the recording
        List<double[]> sp = new ArrayList<>();
        for (int i = 0; i < 6; i++) sp.add(new double[]{i * 5, i * 5 + 3});
        List<SpeechWindows.Window> units = LangPlan.units(sp, 40);
        eq(units.size(), 6, "six sentences, six units");
        List<LangPlan.Group> g = LangPlan.group(units, new String[]{"fa", "fa", "de", "de", "de", "fa"}, 150);
        eq(g.size(), 3, "three runs of one language");
        eq(g.get(0).lang + g.get(1).lang + g.get(2).lang, "fadefa", "group languages in order");
        eq(g.get(1).window.pieces.size(), 3, "German run holds three sentences");
        eq(g.get(1).window.toSourceMs(0), 9850L, "group time maps to the recording");
        SpeechWindows.Window gw = g.get(1).window;
        double second = (gw.pieces.get(1).dst + 16000) / 16000.0;    // 1 s into the second sentence
        eq(gw.toSourceMs(second), 15850L, "time inside a later sentence maps to the recording");
        g = LangPlan.group(units, new String[]{"de", "de", "de", "de", "de", "de"}, 10);
        check(g.size() >= 2, "groups respect the longest window");
        for (LangPlan.Group x : g) check(x.window.length <= 10 * 16000, "group not longer than allowed");

        // online: the service's language among the asked ones
        String[] fd = {"fa", "de"};
        eq(LangPlan.pick("de", "Guten Morgen", fd), "de", "named language kept");
        eq(LangPlan.pick("ar", "سلام بچه‌ها", fd), "fa", "Persian taken for Arabic: the script decides");
        eq(LangPlan.pick("en", "Good morning", fd), "de", "Latin script, not asked for: the Latin-script language");
        eq(LangPlan.pick("", "", fd), "de", "nothing known: decided by the (empty, Latin) text");

        // paragraphs split where the language changes
        List<Segment> segs = new ArrayList<>();
        segs.add(new Segment(0, 1000, "امروز درس جدید داریم."));
        segs.add(new Segment(1100, 2000, "Ich heiße Anna."));
        segs.add(new Segment(2100, 3000, "Wie heißt du?"));
        segs.add(new Segment(3100, 4000, "یعنی اسم تو چیست؟"));
        List<Paragraphs.Paragraph> ps = Paragraphs.build(segs);
        eq(ps.size(), 3, "a new paragraph at each change of language");
        eq(ps.get(1).text.toString(), "Ich heiße Anna. Wie heißt du?", "German sentences together");
    }
}
