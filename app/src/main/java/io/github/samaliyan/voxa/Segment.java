package io.github.samaliyan.voxa;

/** One piece of recognised speech with its place in the recording (milliseconds). */
final class Segment {
    final long startMs;
    final long endMs;
    final String text;

    Segment(long startMs, long endMs, String text) {
        this.startMs = startMs;
        this.endMs = Math.max(startMs, endMs);
        this.text = text;
    }

    Segment withText(String t) {
        return new Segment(startMs, endMs, t);
    }

    @Override public String toString() {
        return startMs + "-" + endMs + ": " + text;
    }
}
