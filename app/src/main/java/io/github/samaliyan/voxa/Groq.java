package io.github.samaliyan.voxa;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Online engine: Whisper large-v3 on Groq's servers (free key from console.groq.com). */
final class Groq {
    static final String URL_TRANSCRIBE = "https://api.groq.com/openai/v1/audio/transcriptions";
    static final String URL_MODELS = "https://api.groq.com/openai/v1/models";
    static final String MODEL = "whisper-large-v3";

    /** A failure the user has to fix (wrong key, blocked access …); retrying does not help. */
    static final class Fatal extends IOException {
        Fatal(String m) { super(m); }
    }

    /** Groq asks to wait (free plan limits). */
    static final class Wait extends IOException {
        final long seconds;
        final boolean daily;

        Wait(long seconds, boolean daily) {
            super("wait " + seconds);
            this.seconds = seconds;
            this.daily = daily;
        }
    }

    static final class Result {
        final List<Segment> segments = new ArrayList<>();   // times in ms within the uploaded audio
        String language = "";
    }

    private final String key;

    Groq(String key) {
        this.key = key;
    }

    Result transcribe(File audio, String mime, String language, String prompt) throws IOException {
        String boundary = "----voxa" + UUID.randomUUID().toString().replace("-", "");
        HttpURLConnection c = (HttpURLConnection) new URL(URL_TRANSCRIBE).openConnection();
        try {
            c.setConnectTimeout(20000);
            c.setReadTimeout(300000);
            c.setDoOutput(true);
            c.setRequestMethod("POST");
            c.setRequestProperty("Authorization", "Bearer " + key);
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            c.setChunkedStreamingMode(64 * 1024);
            try (DataOutputStream o = new DataOutputStream(c.getOutputStream())) {
                field(o, boundary, "model", MODEL);
                field(o, boundary, "response_format", "verbose_json");
                field(o, boundary, "temperature", "0");
                if (language != null && !language.isEmpty() && !"auto".equals(language)) field(o, boundary, "language", language);
                if (prompt != null && !prompt.isEmpty()) field(o, boundary, "prompt", prompt);
                String name = mime.contains("wav") ? "audio.wav" : "audio.m4a";
                o.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + name
                        + "\"\r\nContent-Type: " + mime + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                try (InputStream in = new FileInputStream(audio)) {
                    copy(in, o);
                }
                o.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            String body = readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code == 200) return parse(body);
            throw error(code, body, c.getHeaderField("retry-after"));
        } finally {
            c.disconnect();
        }
    }

    /** Checks the key with a cheap request. @return null when the key works, else a message. */
    String test() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(URL_MODELS).openConnection();
            try {
                c.setConnectTimeout(15000);
                c.setReadTimeout(20000);
                c.setRequestProperty("Authorization", "Bearer " + key);
                int code = c.getResponseCode();
                if (code == 200) return null;
                IOException e = error(code, readAll(c.getErrorStream()), c.getHeaderField("retry-after"));
                return e instanceof Wait ? null : e.getMessage();
            } finally {
                c.disconnect();
            }
        } catch (IOException e) {
            return "اتصال به Groq برقرار نشد. اینترنت را بررسی کنید.";
        }
    }

    static Result parse(String body) throws IOException {
        try {
            JSONObject o = new JSONObject(body);
            Result r = new Result();
            r.language = normaliseLanguage(o.optString("language", ""));
            JSONArray segs = o.optJSONArray("segments");
            if (segs != null && segs.length() > 0) {
                for (int i = 0; i < segs.length(); i++) {
                    JSONObject s = segs.getJSONObject(i);
                    // Groq's own signs of an invented segment on noise
                    if (s.optDouble("no_speech_prob", 0) > 0.85 && s.optDouble("avg_logprob", 0) < -1.0) continue;
                    r.segments.add(new Segment(Math.round(s.optDouble("start") * 1000), Math.round(s.optDouble("end") * 1000),
                            s.optString("text", "")));
                }
            } else if (!o.optString("text", "").trim().isEmpty()) {
                r.segments.add(new Segment(0, Math.round(o.optDouble("duration", 0) * 1000), o.optString("text")));
            }
            return r;
        } catch (Exception e) {
            throw new IOException("bad answer from Groq");
        }
    }

    /** Groq names the language ("persian", "german"); the app uses codes. */
    static String normaliseLanguage(String l) {
        switch (l.toLowerCase(java.util.Locale.ROOT)) {
            case "persian": case "farsi": case "fa": return "fa";
            case "english": case "en": return "en";
            case "german": case "de": return "de";
            case "arabic": case "ar": return "ar";
            default: return l.length() == 2 ? l : "";
        }
    }

    private static final Pattern TRY_AGAIN = Pattern.compile("try again in (?:(\\d+)h)?(?:(\\d+)m)?(?:([\\d.]+)s)?", Pattern.CASE_INSENSITIVE);

    static IOException error(int code, String body, String retryAfter) {
        String msg = "";
        try {
            msg = new JSONObject(body).getJSONObject("error").optString("message", "");
        } catch (Exception ignored) {
            // not JSON
        }
        if (code == 401) return new Fatal("کلید Groq درست نیست. در تنظیمات کلید را دوباره وارد کنید.");
        if (code == 403) return new Fatal("Groq اجازهٔ دسترسی نداد. ممکن است دسترسی از منطقهٔ شما بسته باشد (VPN را امتحان کنید) یا حساب محدود شده باشد.");
        if (code == 413) return new Fatal("حجم بخش صوتی برای Groq زیاد است.");
        if (code == 429) {
            long wait = 0;
            Matcher m = TRY_AGAIN.matcher(msg);
            if (m.find()) {
                wait = (m.group(1) != null ? Long.parseLong(m.group(1)) * 3600 : 0)
                        + (m.group(2) != null ? Long.parseLong(m.group(2)) * 60 : 0)
                        + (m.group(3) != null ? (long) Math.ceil(Double.parseDouble(m.group(3))) : 0);
            }
            try {
                if (retryAfter != null) wait = Math.max(wait, Long.parseLong(retryAfter.trim()));
            } catch (NumberFormatException ignored) {
                // not a number of seconds
            }
            boolean daily = msg.contains("per day") || msg.contains("(ASD)") || msg.contains("(RPD)");
            return new Wait(Math.max(5, wait), daily);
        }
        if (code >= 500) return new IOException("Groq server error " + code);
        return new Fatal("خطای Groq (" + code + "): " + msg);
    }

    private static void field(DataOutputStream o, String boundary, String name, String value) throws IOException {
        o.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        o.write(value.getBytes(StandardCharsets.UTF_8));
        o.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    static void copy(InputStream in, java.io.OutputStream out) throws IOException {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream x = in) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = x.read(buf)) > 0) b.write(buf, 0, n);
            return b.toString("UTF-8");
        }
    }
}
