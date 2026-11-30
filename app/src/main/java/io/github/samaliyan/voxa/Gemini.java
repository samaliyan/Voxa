package io.github.samaliyan.voxa;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Online engine for mixed-language speech: Google Gemini (free key from aistudio.google.com).
 * Whisper writes a sentence in one language only, so German words in a Persian sentence come out in
 * Persian letters; Gemini writes every word in the language it was spoken in.
 */
final class Gemini {
    static final String BASE = "https://generativelanguage.googleapis.com/v1beta/";
    /** Tried first; if Google has retired it, the newest Flash model of the key's list is used. */
    static final String PREFERRED = "gemini-flash-latest";

    static final class Result {
        final List<Segment> segments = new ArrayList<>();   // ms within the uploaded audio
    }

    /** The service refused the audio itself (format); the caller may try another format. */
    static final class BadRequest extends IOException {
        BadRequest(String m) { super(m); }
    }

    private final String key;
    private static volatile String model;       // found once per app run

    Gemini(String key) {
        this.key = key;
    }

    /**
     * @param seconds  length of the audio
     * @param language the job's language code ("fa", "de", "fa+de", "auto" …)
     */
    Result transcribe(File audio, String mime, double seconds, String language) throws IOException {
        String m = model != null ? model : PREFERRED;
        try {
            return request(m, audio, mime, seconds, language);
        } catch (NotFound e) {
            String other = findModel();
            if (other == null || other.equals(m)) throw new Groq.Fatal("مدل Gemini پیدا نشد. بعداً دوباره امتحان کنید.");
            model = other;
            return request(other, audio, mime, seconds, language);
        }
    }

    private static final class NotFound extends IOException {
        NotFound() { super("model not found"); }
    }

    private Result request(String m, File audio, String mime, double seconds, String language) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + "models/" + m + ":generateContent").openConnection();
        try {
            c.setConnectTimeout(20000);
            c.setReadTimeout(600000);
            c.setDoOutput(true);
            c.setRequestMethod("POST");
            c.setRequestProperty("x-goog-api-key", key);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setChunkedStreamingMode(64 * 1024);
            try (OutputStream o = c.getOutputStream()) {
                o.write("{\"contents\":[{\"parts\":[{\"inline_data\":{\"mime_type\":".getBytes(StandardCharsets.UTF_8));
                o.write((JSONObject.quote(mime) + ",\"data\":\"").getBytes(StandardCharsets.UTF_8));
                // the audio goes in as base64, encoded on the way (no copy of it in memory)
                OutputStream b64 = Base64.getEncoder().wrap(new NonClosing(o));
                try (InputStream in = new FileInputStream(audio)) {
                    Groq.copy(in, b64);
                }
                b64.close();
                o.write("\"}},{\"text\":".getBytes(StandardCharsets.UTF_8));
                o.write(JSONObject.quote(prompt(seconds, language)).getBytes(StandardCharsets.UTF_8));
                o.write("}]}],\"generationConfig\":".getBytes(StandardCharsets.UTF_8));
                o.write(generationConfig().getBytes(StandardCharsets.UTF_8));
                o.write("}".getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            String body = Groq.readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code == 200) {
                if (model == null) model = m;
                return parse(body, seconds);
            }
            if (code == 404) throw new NotFound();
            throw error(code, body);
        } finally {
            c.disconnect();
        }
    }

    static String languageNames(String code) {
        switch (code == null ? "" : code) {
            case "fa": return "mainly Persian (Farsi); words or sentences in German or English may appear too";
            case "de": return "mainly German; words or sentences in Persian (Farsi) or English may appear too";
            case "en": return "mainly English; words or sentences in Persian (Farsi) or German may appear too";
            case "fa+de": return "Persian (Farsi) and German, often switching between them, even inside one sentence (for example a German class taught in Persian)";
            case "fa+en": return "Persian (Farsi) and English, often switching between them, even inside one sentence (for example an English class taught in Persian)";
            default: return "Persian (Farsi), German and/or English, possibly mixed";
        }
    }

    static String prompt(double seconds, String language) {
        return "Transcribe this audio recording verbatim. It is " + Math.round(seconds) + " seconds long.\n"
                + "Language: " + languageNames(language) + ".\n"
                + "Rules:\n"
                + "- Write every word in the language it was actually spoken in, in that language's own script and spelling: "
                + "Persian in Persian script; German and English in Latin script with correct spelling (German nouns capitalised, umlauts and ß).\n"
                + "- Never translate. Never write German or English words with Persian letters, and never write Persian words with Latin letters.\n"
                + "- Keep what was said, including words the teacher repeats or spells out; leave out filler sounds like \"uh\" and \"eh\".\n"
                + "- Use the normal punctuation of each language.\n"
                + "- Split the text into segments of one sentence or short phrase (at most about 15 seconds each), in the order spoken, "
                + "with start and end times in seconds from the beginning of this audio (between 0 and " + Math.round(seconds) + ").\n"
                + "- Do not add speaker names, notes or descriptions of sounds. If there is no speech, return an empty list.";
    }

    static String generationConfig() {
        try {
            JSONObject seg = new JSONObject()
                    .put("type", "OBJECT")
                    .put("properties", new JSONObject()
                            .put("start", new JSONObject().put("type", "NUMBER"))
                            .put("end", new JSONObject().put("type", "NUMBER"))
                            .put("text", new JSONObject().put("type", "STRING")))
                    .put("required", new JSONArray().put("start").put("end").put("text"));
            JSONObject schema = new JSONObject()
                    .put("type", "OBJECT")
                    .put("properties", new JSONObject().put("segments", new JSONObject().put("type", "ARRAY").put("items", seg)))
                    .put("required", new JSONArray().put("segments"));
            return new JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("responseSchema", schema)
                    .toString();            // no output limit: the model's own maximum (long windows)
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Reads the answer; times are checked and repaired (kept in order, inside the audio). */
    static Result parse(String body, double seconds) throws IOException {
        JSONObject o;
        try {
            o = new JSONObject(body);
        } catch (Exception e) {
            throw new IOException("bad answer from Gemini");
        }
        JSONArray cands = o.optJSONArray("candidates");
        if (cands == null || cands.length() == 0) {
            JSONObject fb = o.optJSONObject("promptFeedback");
            if (fb != null && fb.has("blockReason")) throw new Groq.Fatal("Gemini این بخش را رد کرد (" + fb.optString("blockReason") + ").");
            throw new IOException("empty answer from Gemini");
        }
        JSONObject cand = cands.optJSONObject(0);
        StringBuilder text = new StringBuilder();
        JSONObject content = cand == null ? null : cand.optJSONObject("content");
        JSONArray parts = content == null ? null : content.optJSONArray("parts");
        if (parts != null) {
            for (int i = 0; i < parts.length(); i++) {
                JSONObject p = parts.optJSONObject(i);
                if (p != null && !p.optBoolean("thought", false)) text.append(p.optString("text", ""));
            }
        }
        String finish = cand == null ? "" : cand.optString("finishReason", "");
        return parseSegments(text.toString(), seconds, finish);
    }

    static Result parseSegments(String json, double seconds, String finish) throws IOException {
        Result r = new Result();
        String s = json.trim();
        if (s.startsWith("```")) s = s.replaceAll("^```[a-zA-Z]*\\s*", "").replaceAll("\\s*```$", "");
        JSONArray arr;
        try {
            Object v = s.startsWith("[") ? new JSONArray(s) : new JSONObject(s).optJSONArray("segments");
            arr = v instanceof JSONArray ? (JSONArray) v : new JSONArray();
        } catch (Exception e) {
            // a cut-off answer (too long) is asked again; anything else is a passing fault
            throw new IOException("MAX_TOKENS".equals(finish) ? "answer from Gemini too long" : "unreadable answer from Gemini");
        }
        long durMs = Math.round(seconds * 1000);
        List<double[]> times = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject x = arr.optJSONObject(i);
            if (x == null) continue;
            String t = x.optString("text", "").trim();
            if (t.isEmpty()) continue;
            times.add(new double[]{x.optDouble("start", Double.NaN), x.optDouble("end", Double.NaN)});
            texts.add(t);
        }
        if (texts.isEmpty()) return r;
        // times are usable when they are numbers, inside the audio and mostly in order
        boolean usable = true;
        double prevStart = -1;
        for (double[] t : times) {
            if (Double.isNaN(t[0]) || t[0] < 0 || t[0] > seconds + 2 || t[0] + 0.001 < prevStart) {
                usable = false;
                break;
            }
            prevStart = t[0];
        }
        if (!usable) {
            // spread the text over the audio by its length
            long total = 0;
            for (String t : texts) total += t.length();
            long acc = 0;
            for (String t : texts) {
                long a = durMs * acc / total;
                acc += t.length();
                r.segments.add(new Segment(a, durMs * acc / total, t));
            }
            return r;
        }
        for (int i = 0; i < texts.size(); i++) {
            long a = Math.min(durMs, Math.round(times.get(i)[0] * 1000));
            double e = times.get(i)[1];
            long next = i + 1 < texts.size() ? Math.min(durMs, Math.round(times.get(i + 1)[0] * 1000)) : durMs;
            long b = Double.isNaN(e) ? next : Math.min(durMs, Math.round(e * 1000));
            if (b <= a) b = Math.max(a + 1, next);
            r.segments.add(new Segment(a, Math.min(durMs, Math.max(a + 1, b)), texts.get(i)));
        }
        return r;
    }

    private static final Pattern RETRY = Pattern.compile("\"retryDelay\"\\s*:\\s*\"([\\d.]+)s\"");

    static IOException error(int code, String body) {
        String msg = "", status = "";
        try {
            JSONObject e = new JSONObject(body).getJSONObject("error");
            msg = e.optString("message", "");
            status = e.optString("status", "");
        } catch (Exception ignored) {
            // not JSON
        }
        String low = msg.toLowerCase(Locale.ROOT);
        if (low.contains("api key not valid") || low.contains("api_key_invalid") || code == 401) {
            return new Groq.Fatal("کلید Gemini درست نیست. در تنظیمات کلید را دوباره وارد کنید.");
        }
        if (low.contains("location is not supported") || "FAILED_PRECONDITION".equals(status)) {
            return new Groq.Fatal("Gemini از منطقهٔ شما در دسترس نیست. VPN را روشن کنید و دوباره امتحان کنید.");
        }
        if (code == 403) return new Groq.Fatal("Gemini اجازهٔ دسترسی نداد (" + msg + "). کلید را بررسی کنید یا VPN را امتحان کنید.");
        if (code == 429) {
            long wait = 30;
            Matcher m = RETRY.matcher(body);
            if (m.find()) wait = (long) Math.ceil(Double.parseDouble(m.group(1)));
            boolean daily = body.contains("PerDay");
            return new Groq.Wait(Math.max(5, daily ? Math.max(wait, 3600) : wait), daily);
        }
        if (code >= 500) return new IOException("Gemini server error " + code);
        if (code == 400) return new BadRequest("Gemini: " + msg);
        return new Groq.Fatal("خطای Gemini (" + code + "): " + msg);
    }

    /** The newest Flash model this key can use, or null. */
    String findModel() throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + "models?pageSize=1000").openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("x-goog-api-key", key);
            int code = c.getResponseCode();
            String body = Groq.readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code != 200) throw error(code, body);
            return pickModel(body);
        } finally {
            c.disconnect();
        }
    }

    /** From a model list: a Flash model that can generate content; stable before preview, then newest. */
    static String pickModel(String listJson) {
        try {
            JSONArray ms = new JSONObject(listJson).optJSONArray("models");
            if (ms == null) return null;
            String best = null;
            double bestScore = -1;
            for (int i = 0; i < ms.length(); i++) {
                JSONObject m = ms.getJSONObject(i);
                String name = m.optString("name", "").replaceFirst("^models/", "");
                JSONArray methods = m.optJSONArray("supportedGenerationMethods");
                boolean gen = methods != null && methods.toString().contains("\"generateContent\"");
                if (!gen || !name.startsWith("gemini-") || !name.contains("flash")) continue;
                if (name.matches(".*(lite|image|tts|live|audio|embedding|thinking|exp).*")) continue;
                Matcher v = Pattern.compile("gemini-(\\d+(?:\\.\\d+)?)").matcher(name);
                double ver = v.find() ? Double.parseDouble(v.group(1)) : 0;
                // a stable model before any preview (previews change and close), then the newest version
                double score = (name.contains("preview") ? 0 : 1000) + ver * 10 + (name.endsWith("latest") ? 1 : 0);
                if (score > bestScore) {
                    bestScore = score;
                    best = name;
                }
            }
            return best;
        } catch (Exception e) {
            return null;
        }
    }

    /** Checks the key. @return null when it works, else a message. */
    String test() {
        try {
            String m = findModel();
            return m == null ? "این کلید به مدل مناسبی از Gemini دسترسی ندارد." : null;
        } catch (Groq.Wait w) {
            return null;
        } catch (Groq.Fatal f) {
            return f.getMessage();
        } catch (IOException e) {
            return "اتصال به Gemini برقرار نشد. اینترنت و VPN را بررسی کنید.";
        }
    }

    /** Lets the base64 stream be closed (to write its last bytes) without closing the connection. */
    private static final class NonClosing extends java.io.FilterOutputStream {
        NonClosing(OutputStream o) { super(o); }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
        }

        @Override public void close() throws IOException {
            flush();
        }
    }
}
