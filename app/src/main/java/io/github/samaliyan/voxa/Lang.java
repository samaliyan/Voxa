package io.github.samaliyan.voxa;

/** Languages offered in the app. Whisper itself knows about 100; these are the ones asked for. */
final class Lang {
    private Lang() {}

    static final String[] CODES = {"fa", "en", "de", "auto"};
    static final String[] LABELS = {"فارسی", "English", "Deutsch", "تشخیص خودکار"};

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
        switch (code) {
            case "fa": return "سلام، خوبی؟ ممنون، من هم خوبم. خب، شروع کنیم.";
            case "de": return "Hallo, wie geht's? Danke, gut. Also, fangen wir an.";
            case "en": return "Hello, how are you? Fine, thanks. So, let's begin.";
            default: return "";
        }
    }
}
