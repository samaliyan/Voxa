package io.github.samaliyan.voxa;

/** Languages offered in the app. Whisper itself knows about 100; these are the ones asked for. */
final class Lang {
    private Lang() {}

    static final String[] CODES = {"fa", "en", "de", "fa+de", "fa+en", "auto"};
    static final String[] LABELS = {"فارسی", "English", "Deutsch", "فارسی + آلمانی", "فارسی + انگلیسی", "تشخیص خودکار"};
    /** Short labels for the language picker, in the order of CODES. */
    static final String[] PICKER = {"فارسی", "English", "Deutsch", "فارسی + آلمانی", "فارسی + انگلیسی", "خودکار"};

    /** Two languages spoken in turn in the same recording, e.g. "fa+de" (a German class taught in Persian). */
    static boolean isMixed(String code) {
        return code != null && code.indexOf('+') > 0;
    }

    static String[] parts(String code) {
        return code.split("\\+");
    }

    static String label(String code) {
        if (code == null || code.isEmpty()) return "";
        for (int i = 0; i < CODES.length; i++) if (CODES[i].equals(code)) return LABELS[i];
        switch (code) {
            case "ar": return "عربی";
            case "tr": return "ترکی";
            case "fr": return "فرانسوی";
            case "es": return "اسپانیایی";
            case "ru": return "روسی";
            default: return code;
        }
    }

    static int index(String code) {
        for (int i = 0; i < CODES.length; i++) if (CODES[i].equals(code)) return i;
        return 0;
    }

    /** A short punctuated sentence given to Whisper first, so it writes punctuation in that style. */
    static String stylePrompt(String code) {
        switch (code == null ? "" : code) {
            case "fa": return "سلام، خوبی؟ ممنون، من هم خوبم. خب، شروع کنیم.";
            case "de": return "Hallo, wie geht's? Danke, gut. Also, fangen wir an.";
            case "en": return "Hello, how are you? Fine, thanks. So, let's begin.";
            default: return "";
        }
    }
}
