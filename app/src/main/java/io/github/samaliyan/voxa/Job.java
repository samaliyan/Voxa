package io.github.samaliyan.voxa;

import java.io.File;

/** A recording waiting for, or in, transcription. The transcript with the same id holds the result. */
final class Job {
    static final int QUEUED = 0, PREPARING = 1, DETECTING = 2, TRANSCRIBING = 3, WAITING = 4, LANGUAGES = 5;

    final long id;
    final String title;
    final File audio;           // copy inside the app
    final String language;
    final String engine;
    final boolean resume;       // continue a transcript that was interrupted

    volatile int stage = QUEUED;
    volatile float progress;    // 0…1 of the whole job
    volatile long etaMs = -1;
    volatile String detail = "";
    volatile String lastText = "";
    volatile boolean cancel;

    Job(long id, String title, File audio, String language, String engine, boolean resume) {
        this.id = id;
        this.title = title;
        this.audio = audio;
        this.language = language;
        this.engine = engine;
        this.resume = resume;
    }

    String stageText() {
        switch (stage) {
            case QUEUED: return "در صف";
            case PREPARING: return "آماده‌سازی صدا";
            case DETECTING: return "پیدا کردن بخش‌های گفتار";
            case TRANSCRIBING: return "تبدیل به متن";
            case WAITING: return "در انتظار";
            case LANGUAGES: return "تشخیص زبان هر بخش";
            default: return "";
        }
    }

    /** "تبدیل به متن · ۴۵٪ · حدود ۸ دقیقه مانده" */
    String statusLine() {
        StringBuilder b = new StringBuilder(stageText());
        if (stage != QUEUED) b.append(" · ").append(Formats.fa(String.valueOf(Math.round(progress * 100)))).append("٪");
        if (etaMs > 0 && stage == TRANSCRIBING) {
            long min = Math.max(1, Math.round(etaMs / 60000.0));
            b.append(" · حدود ").append(Formats.fa(String.valueOf(min))).append(" دقیقه مانده");
        }
        if (detail != null && !detail.isEmpty()) b.append(" · ").append(detail);
        return b.toString();
    }
}
