package io.github.samaliyan.voxa;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Offline speech models (whisper.cpp format) that can be downloaded or imported. */
final class Models {
    private Models() {}

    static final class Info {
        final String id, file, name, title, description;
        final int approxMb, minRamGb;
        final boolean recommended;

        Info(String id, String file, String name, String title, String description, int approxMb, int minRamGb, boolean recommended) {
            this.id = id;
            this.file = file;
            this.name = name;
            this.title = title;
            this.description = description;
            this.approxMb = approxMb;
            this.minRamGb = minRamGb;
            this.recommended = recommended;
        }
    }

    // Q8 runs about 3× faster than Q5 on phone processors (measured on ARM: 7.8 s against 24.6 s of
    // encoder work per 30 s of audio): Q8 uses the processor's fast integer instructions, Q5 does not.
    static final Info TURBO_Q8 = new Info("turbo-q8", "ggml-large-v3-turbo-q8_0.bin", "Large v3 Turbo",
            "دقیق و سریع",
            "بهترین انتخاب برای فارسی، انگلیسی و آلمانی؛ حدود ۳ برابر سریع‌تر از نسخهٔ کم‌حجم.", 874, 4, true);
    static final Info TURBO = new Info("turbo-q5", "ggml-large-v3-turbo-q5_0.bin", "Large v3 Turbo · کم‌حجم",
            "حجم کمتر، کندتر",
            "همان دقت با حجم کمتر؛ ولی روی گوشی حدود ۳ برابر کندتر. فقط اگر جای خالی کم دارید.", 574, 4, false);
    static final Info LARGE = new Info("large-q5", "ggml-large-v3-q5_0.bin", "Large v3",
            "بیشترین دقت، خیلی کند",
            "دقیق‌ترین مدل، به‌خصوص برای فارسی؛ ولی چندین برابر کندتر از Turbo. فقط برای فایل‌های کوتاه.", 1080, 6, false);
    static final Info SMALL = new Info("small-q8", "ggml-small-q8_0.bin", "Small",
            "سبک و خیلی سریع",
            "حجم کم و سرعت زیاد؛ برای انگلیسی و آلمانی خوب، برای فارسی دقت کمتر.", 264, 2, false);
    static final Info CUSTOM = new Info("custom", "custom.bin", "مدل واردشده",
            "از فایل",
            "مدلی که خودتان از حافظهٔ گوشی وارد کرده‌اید.", 0, 0, false);

    static final Info[] CATALOG = {TURBO_Q8, SMALL, TURBO, LARGE};

    static final Info RECOMMENDED = TURBO_Q8;

    static Info find(String id) {
        for (Info i : CATALOG) if (i.id.equals(id)) return i;
        return CUSTOM.id.equals(id) ? CUSTOM : null;
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "models");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    static File file(Context c, Info i) {
        return new File(dir(c), i.file);
    }

    static boolean installed(Context c, Info i) {
        File f = file(c, i);
        return f.isFile() && f.length() > 1_000_000;
    }

    /** The model to use: the chosen one if present, otherwise the first one installed. */
    static Info active(Context c) {
        Info chosen = find(new Prefs(c).model());
        if (chosen != null && installed(c, chosen)) return chosen;
        for (Info i : CATALOG) if (installed(c, i)) return i;
        return installed(c, CUSTOM) ? CUSTOM : null;
    }

    /** whisper.cpp model files start with the bytes "lmgg" (0x67676d6c little-endian). */
    static boolean looksLikeModel(File f) {
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[4];
            return in.read(b) == 4 && b[0] == 'l' && b[1] == 'm' && b[2] == 'g' && b[3] == 'g';
        } catch (IOException e) {
            return false;
        }
    }

    static long totalRamBytes(Context c) {
        android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mi);
        return mi.totalMem;
    }
}
