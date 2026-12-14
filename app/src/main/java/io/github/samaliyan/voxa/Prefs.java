package io.github.samaliyan.voxa;

import android.content.Context;
import android.content.SharedPreferences;

/** User settings. */
final class Prefs {
    static final String OFFLINE = "offline", ONLINE = "online", GEMINI = "gemini";
    static final String[] ENGINES = {OFFLINE, ONLINE, GEMINI};
    static final String[] ENGINE_PICKER = {"آفلاین", "Groq", "Gemini"};

    static int engineIndex(String e) {
        for (int i = 0; i < ENGINES.length; i++) if (ENGINES[i].equals(e)) return i;
        return 0;
    }

    /** "آفلاین", "آنلاین · Groq", "آنلاین · Gemini" */
    static String engineLabel(String e) {
        if (ONLINE.equals(e)) return "آنلاین · Groq";
        if (GEMINI.equals(e)) return "آنلاین · Gemini";
        return "آفلاین";
    }

    /** For an online engine without its key: what to tell the user; otherwise null. */
    String missingKey(String e) {
        if (ONLINE.equals(e) && groqKey().isEmpty()) return "اول کلید Groq را در تنظیمات وارد کنید.";
        if (GEMINI.equals(e) && geminiKey().isEmpty()) return "اول کلید Gemini را در تنظیمات وارد کنید.";
        return null;
    }

    private final SharedPreferences p;

    Prefs(Context c) {
        p = c.getApplicationContext().getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    String engine() { return p.getString("engine", OFFLINE); }

    void setEngine(String v) { p.edit().putString("engine", v).apply(); }

    String language() { return p.getString("language", "fa"); }

    void setLanguage(String v) { p.edit().putString("language", v).apply(); }

    String model() { return p.getString("model", ""); }

    void setModel(String v) { p.edit().putString("model", v).apply(); }

    String groqKey() { return p.getString("groq_key", ""); }

    void setGroqKey(String v) { p.edit().putString("groq_key", v == null ? "" : v.trim()).apply(); }

    String geminiKey() { return p.getString("gemini_key", ""); }

    void setGeminiKey(String v) { p.edit().putString("gemini_key", v == null ? "" : v.trim()).apply(); }

    /** Gemini model chosen in the settings; "" = automatic (the newest Flash model). */
    String geminiModel() { return p.getString("gemini_model", ""); }

    void setGeminiModel(String v) { p.edit().putString("gemini_model", v == null ? "" : v.trim()).apply(); }

    /** true = beam search (more accurate, slower) */
    boolean accurate() { return p.getBoolean("accurate", false); }

    void setAccurate(boolean v) { p.edit().putBoolean("accurate", v).apply(); }

    /** 0 = automatic */
    int threads() { return p.getInt("threads", 0); }

    void setThreads(int v) { p.edit().putInt("threads", v).apply(); }

    boolean skipSilence() { return p.getBoolean("skip_silence", true); }

    void setSkipSilence(boolean v) { p.edit().putBoolean("skip_silence", v).apply(); }

    boolean keepAudio() { return p.getBoolean("keep_audio", true); }

    void setKeepAudio(boolean v) { p.edit().putBoolean("keep_audio", v).apply(); }

    /** "auto", "hf" or "mirror" */
    String downloadSource() { return p.getString("dl_source", "auto"); }

    void setDownloadSource(String v) { p.edit().putString("dl_source", v).apply(); }

    long lastUpdateCheck() { return p.getLong("update_check", 0); }

    void setLastUpdateCheck(long v) { p.edit().putLong("update_check", v).apply(); }

    boolean notificationsAsked() { return p.getBoolean("notif_asked", false); }

    void setNotificationsAsked() { p.edit().putBoolean("notif_asked", true).apply(); }

    /** Measured processing speed of a model on this phone: seconds of work per second of speech. */
    float speed(String model, boolean accurate) { return p.getFloat("speed_" + model + (accurate ? "_b" : ""), 0f); }

    void setSpeed(String model, boolean accurate, float v) {
        float old = speed(model, accurate);
        float n = old > 0 ? old * 0.5f + v * 0.5f : v;
        p.edit().putFloat("speed_" + model + (accurate ? "_b" : ""), n).apply();
    }
}
