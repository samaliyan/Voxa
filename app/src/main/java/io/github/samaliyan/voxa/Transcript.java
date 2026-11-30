package io.github.samaliyan.voxa;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** One transcribed recording, as stored on the phone. */
final class Transcript {
    static final String RUNNING = "running", DONE = "done", FAILED = "failed", CANCELLED = "cancelled", INTERRUPTED = "interrupted";

    long id;
    String title = "";
    long created;
    long durationMs;
    String language = "fa";      // asked for
    String detected = "";        // found by Whisper when "auto"
    String engine = Prefs.OFFLINE;
    String model = "";
    String status = RUNNING;
    String error = "";
    String audio = "";           // file name in files/audio, empty when not kept
    long processingMs;
    long resumeFromMs;           // windows starting before this were finished
    String edited;               // text edited by the user, or null
    final List<Segment> segments = new ArrayList<>();

    String effectiveLanguage() {
        return "auto".equals(language) && !detected.isEmpty() ? detected : language;
    }

    String preview(int max) {
        String t;
        if (edited != null) {
            t = edited;
        } else {
            StringBuilder b = new StringBuilder();
            for (Segment s : segments) {
                if (b.length() > max) break;
                if (b.length() > 0) b.append(' ');
                b.append(s.text);
            }
            t = b.toString();
        }
        t = t.replace('\n', ' ').trim();
        return t.length() > max ? t.substring(0, max).trim() + "…" : t;
    }

    JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("v", 1);
        o.put("id", id);
        o.put("title", title);
        o.put("created", created);
        o.put("durationMs", durationMs);
        o.put("language", language);
        o.put("detected", detected);
        o.put("engine", engine);
        o.put("model", model);
        o.put("status", status);
        o.put("error", error);
        o.put("audio", audio);
        o.put("processingMs", processingMs);
        o.put("resumeFromMs", resumeFromMs);
        if (edited != null) o.put("edited", edited);
        JSONArray a = new JSONArray();
        for (Segment s : segments) {
            JSONArray x = new JSONArray();
            x.put(s.startMs);
            x.put(s.endMs);
            x.put(s.text);
            a.put(x);
        }
        o.put("segments", a);
        return o;
    }

    static Transcript fromJson(JSONObject o) throws JSONException {
        Transcript t = new Transcript();
        t.id = o.getLong("id");
        t.title = o.optString("title", "");
        t.created = o.optLong("created");
        t.durationMs = o.optLong("durationMs");
        t.language = o.optString("language", "fa");
        t.detected = o.optString("detected", "");
        t.engine = o.optString("engine", Prefs.OFFLINE);
        t.model = o.optString("model", "");
        t.status = o.optString("status", DONE);
        t.error = o.optString("error", "");
        t.audio = o.optString("audio", "");
        t.processingMs = o.optLong("processingMs");
        t.resumeFromMs = o.optLong("resumeFromMs");
        t.edited = o.has("edited") ? o.getString("edited") : null;
        JSONArray a = o.optJSONArray("segments");
        if (a != null) {
            for (int i = 0; i < a.length(); i++) {
                JSONArray x = a.getJSONArray(i);
                t.segments.add(new Segment(x.getLong(0), x.getLong(1), x.getString(2)));
            }
        }
        return t;
    }

    /** What the list screen needs, kept in a small index so the list opens fast. */
    static final class Summary {
        long id, created, durationMs;
        String title, language, engine, status, preview;
        boolean hasAudio;

        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("created", created);
            o.put("durationMs", durationMs);
            o.put("title", title);
            o.put("language", language);
            o.put("engine", engine);
            o.put("status", status);
            o.put("preview", preview);
            o.put("hasAudio", hasAudio);
            return o;
        }

        static Summary fromJson(JSONObject o) {
            Summary s = new Summary();
            s.id = o.optLong("id");
            s.created = o.optLong("created");
            s.durationMs = o.optLong("durationMs");
            s.title = o.optString("title", "");
            s.language = o.optString("language", "");
            s.engine = o.optString("engine", "");
            s.status = o.optString("status", DONE);
            s.preview = o.optString("preview", "");
            s.hasAudio = o.optBoolean("hasAudio");
            return s;
        }
    }

    Summary summary() {
        Summary s = new Summary();
        s.id = id;
        s.created = created;
        s.durationMs = durationMs;
        s.title = title;
        s.language = effectiveLanguage();
        s.engine = engine;
        s.status = status;
        s.preview = preview(220);
        s.hasAudio = !audio.isEmpty();
        return s;
    }
}
