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
    /** The model chosen in the settings; "" = automatic (the newest Flash model of the key). */
    private final String chosen;
    private static volatile String model;       // automatic choice, found once per app run
    private java.util.function.BooleanSupplier stop = () -> false;

    /** While waiting for Google, this is checked so a cancelled job stops at once. */
    Gemini stopWhen(java.util.function.BooleanSupplier s) {
        stop = s;
        return this;
    }

    Gemini(String key) {
        this(key, "");
    }

    Gemini(String key, String chosenModel) {
        this.key = key;
        this.chosen = chosenModel == null ? "" : chosenModel.trim();
    }

    /** Speech-to-text models (Gemini Transcribe) work through a different API than the chat models. */
    static boolean isTranscribeModel(String name) {
        return name != null && name.contains("transcribe");
    }

    /**
     * @param seconds  length of the audio
     * @param language the job's language code ("fa", "de", "fa+de", "auto" …)
     */
    Result transcribe(File audio, String mime, double seconds, String language) throws IOException {
        if (!chosen.isEmpty()) {
            try {
                return isTranscribeModel(chosen) ? transcribeApi(chosen, audio, mime, seconds, language)
                        : request(chosen, audio, mime, seconds, language);
            } catch (NotFound e) {
                throw new Groq.Fatal("مدل " + chosen + " برای این کلید در دسترس نیست. در تنظیمات مدل دیگری انتخاب کنید.");
            }
        }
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
                if (model == null && chosen.isEmpty()) model = m;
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

    // ------------------------------------------------------------------ model list (settings)

    /** The models of this key that can transcribe, for the settings' model choice. */
    List<String> listModels() throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + "models?pageSize=1000").openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("x-goog-api-key", key);
            int code = c.getResponseCode();
            String body = Groq.readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code != 200) throw error(code, body);
            return usableModels(body);
        } finally {
            c.disconnect();
        }
    }

    /**
     * From a model list: Transcribe models first, then the Gemini models that take audio and write text,
     * newest version first. Live (streaming), image, speech-output and embedding models are left out.
     */
    static List<String> usableModels(String listJson) {
        List<String> out = new ArrayList<>();
        try {
            JSONArray ms = new JSONObject(listJson).optJSONArray("models");
            if (ms == null) return out;
            List<String> names = new ArrayList<>();
            for (int i = 0; i < ms.length(); i++) {
                JSONObject m = ms.getJSONObject(i);
                String name = m.optString("name", "").replaceFirst("^models/", "");
                if (!name.startsWith("gemini-") || names.contains(name)) continue;
                if (name.matches(".*(live|image|tts|embedding|native-audio|robotics|computer-use).*")) continue;
                JSONArray methods = m.optJSONArray("supportedGenerationMethods");
                boolean gen = methods != null && methods.toString().contains("\"generateContent\"");
                if (gen || isTranscribeModel(name)) names.add(name);
            }
            names.sort((a, b) -> {
                boolean ta = isTranscribeModel(a), tb = isTranscribeModel(b);
                if (ta != tb) return ta ? -1 : 1;
                int v = Double.compare(version(b), version(a));
                return v != 0 ? v : a.compareTo(b);
            });
            out.addAll(names);
        } catch (Exception ignored) {
            // not a model list: nothing to offer
        }
        return out;
    }

    private static double version(String name) {
        Matcher v = Pattern.compile("(\\d+(?:\\.\\d+)?)").matcher(name);
        return v.find() ? Double.parseDouble(v.group(1)) : 0;
    }

    // ------------------------------------------------------------------ Gemini Transcribe

    static final String UPLOAD = "https://generativelanguage.googleapis.com/upload/v1beta/files";

    /**
     * Gemini Transcribe: the audio is uploaded with the Files API, then transcribed with the Interactions
     * API, with the time of every word; the words are grouped into short segments.
     */
    private Result transcribeApi(String m, File audio, String mime, double seconds, String language) throws IOException {
        JSONObject file = upload(audio, mime);
        String name = file.optString("name", "");
        try {
            file = waitActive(file);
            String body = interactionBody(m, file.optString("uri", ""), mime, language);
            JSONObject answer = postJson(BASE + "interactions", body, 900000);
            String id = answer.optString("id", "");
            long deadline = System.currentTimeMillis() + 30 * 60_000L;
            while (pending(answer.optString("status", ""))) {
                if (id.isEmpty() || System.currentTimeMillis() > deadline) throw new IOException("Gemini Transcribe did not finish");
                sleep(5000);
                answer = getJson(BASE + "interactions/" + id);
            }
            return parseInteraction(answer.toString(), seconds);
        } finally {
            if (!name.isEmpty()) delete(BASE + name);
        }
    }

    static boolean pending(String status) {
        String s = status.toLowerCase(Locale.ROOT);
        return s.equals("in_progress") || s.equals("queued") || s.equals("pending") || s.equals("running")
                || s.equals("processing") || s.equals("created");
    }

    /** BCP-47 hints for one language; none for mixed or automatic (the model then follows the speech). */
    static JSONArray languageCodes(String code) {
        JSONArray a = new JSONArray();
        if ("fa".equals(code)) a.put("fa-IR");
        else if ("de".equals(code)) a.put("de-DE");
        else if ("en".equals(code)) a.put("en-US");
        return a;
    }

    static String interactionBody(String m, String uri, String mime, String language) {
        try {
            JSONObject tc = new JSONObject().put("mode", new JSONObject()
                    .put("type", "verbatim")
                    .put("timestamp_granularities", new JSONArray().put("word")));
            JSONArray codes = languageCodes(language);
            if (codes.length() > 0) tc.put("language_codes", codes);
            return new JSONObject()
                    .put("model", m)
                    .put("input", new JSONArray().put(new JSONObject()
                            .put("type", "audio").put("uri", uri).put("mime_type", mime)))
                    .put("generation_config", new JSONObject().put("transcription_config", tc))
                    .toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** "1.250s", 1.25 or {"seconds":1,"nanos":250000000} → seconds; NaN when missing. */
    static double offset(Object v) {
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            return o.optDouble("seconds", 0) + o.optDouble("nanos", 0) / 1e9;
        }
        if (v instanceof String) {
            String s = ((String) v).trim();
            if (s.endsWith("s")) s = s.substring(0, s.length() - 1);
            try {
                return Double.parseDouble(s);
            } catch (NumberFormatException e) {
                return Double.NaN;
            }
        }
        return Double.NaN;
    }

    private static final Pattern SENTENCE_END = Pattern.compile(".*[.!?؟…:;؛]$");
    private static final Pattern SENTENCES = Pattern.compile("(?<=[.!?؟…])\\s+");

    /** Reads a Transcribe answer: words with times grouped into segments; text only is spread by length. */
    static Result parseInteraction(String body, double seconds) throws IOException {
        JSONObject o;
        try {
            o = new JSONObject(body);
        } catch (Exception e) {
            throw new IOException("bad answer from Gemini Transcribe");
        }
        String status = o.optString("status", "").toLowerCase(Locale.ROOT);
        if (status.equals("failed") || status.equals("cancelled")) {
            JSONObject err = o.optJSONObject("error");
            throw new IOException("Gemini Transcribe failed" + (err == null ? "" : ": " + err.optString("message", "")));
        }
        StringBuilder text = new StringBuilder();
        List<double[]> times = new ArrayList<>();
        List<String> words = new ArrayList<>();
        JSONArray steps = o.optJSONArray("steps");
        for (int i = 0; steps != null && i < steps.length(); i++) {
            JSONObject st = steps.optJSONObject(i);
            if (st == null) continue;
            String type = st.optString("type", "model_output");
            if (!type.isEmpty() && !type.equals("model_output")) continue;
            JSONArray content = st.optJSONArray("content");
            for (int j = 0; content != null && j < content.length(); j++) {
                JSONObject ct = content.optJSONObject(j);
                if (ct == null) continue;
                if (ct.has("text")) text.append(ct.optString("text", ""));
                JSONArray ann = ct.optJSONArray("annotations");
                for (int k = 0; ann != null && k < ann.length(); k++) {
                    JSONObject a = ann.optJSONObject(k);
                    if (a == null || !"word_info".equals(a.optString("type", ""))) continue;
                    String w = a.optString("text", "").trim();
                    double s = offset(a.opt("start_offset")), e = offset(a.opt("end_offset"));
                    if (w.isEmpty() || Double.isNaN(s)) continue;
                    words.add(w);
                    times.add(new double[]{s, Double.isNaN(e) ? s : e});
                }
            }
        }
        if (text.length() == 0) text.append(o.optString("output_text", ""));
        if (!words.isEmpty()) return groupWords(words, times, seconds);

        Result r = new Result();
        List<String> parts = new ArrayList<>();
        for (String s : SENTENCES.split(text.toString().trim())) if (!s.trim().isEmpty()) parts.add(s.trim());
        spread(parts, Math.round(seconds * 1000), r);
        return r;
    }

    /** Words into segments: a new one at a pause, after a sentence, or at 15 seconds. */
    static Result groupWords(List<String> words, List<double[]> times, double seconds) {
        Result r = new Result();
        long durMs = Math.round(seconds * 1000);
        StringBuilder cur = new StringBuilder();
        double segStart = 0, segEnd = 0, prevEnd = -1;
        for (int i = 0; i < words.size(); i++) {
            double s = Math.max(0, Math.min(seconds, times.get(i)[0]));
            double e = Math.max(s, Math.min(seconds, times.get(i)[1]));
            if (cur.length() > 0 && (s - prevEnd > 1.0 || s - segStart > 15)) {
                add(r, cur, segStart, segEnd, durMs);
            }
            if (cur.length() == 0) segStart = s;
            else cur.append(' ');
            cur.append(words.get(i));
            segEnd = e;
            prevEnd = e;
            if (SENTENCE_END.matcher(words.get(i)).matches() && segEnd - segStart >= 2) add(r, cur, segStart, segEnd, durMs);
        }
        if (cur.length() > 0) add(r, cur, segStart, segEnd, durMs);
        return r;
    }

    private static void add(Result r, StringBuilder cur, double start, double end, long durMs) {
        String t = cur.toString().replaceAll("\\s+([.,!?؟،؛:;…])", "$1").trim();
        cur.setLength(0);
        if (t.isEmpty()) return;
        long a = Math.min(durMs, Math.round(start * 1000));
        long b = Math.min(durMs, Math.max(a + 1, Math.round(end * 1000)));
        r.segments.add(new Segment(a, b, t));
    }

    /** Text without times: spread over the audio by its length. */
    static void spread(List<String> texts, long durMs, Result r) {
        long total = 0;
        for (String t : texts) total += t.length();
        if (total == 0) return;
        long acc = 0;
        for (String t : texts) {
            long a = durMs * acc / total;
            acc += t.length();
            r.segments.add(new Segment(a, durMs * acc / total, t));
        }
    }

    /** Files API, resumable upload in one go. @return the "file" object */
    private JSONObject upload(File audio, String mime) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(UPLOAD).openConnection();
        String url;
        try {
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setDoOutput(true);
            c.setRequestMethod("POST");
            c.setRequestProperty("x-goog-api-key", key);
            c.setRequestProperty("X-Goog-Upload-Protocol", "resumable");
            c.setRequestProperty("X-Goog-Upload-Command", "start");
            c.setRequestProperty("X-Goog-Upload-Header-Content-Length", String.valueOf(audio.length()));
            c.setRequestProperty("X-Goog-Upload-Header-Content-Type", mime);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream o = c.getOutputStream()) {
                o.write("{\"file\":{\"display_name\":\"voxa\"}}".getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            String body = Groq.readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code != 200) throw error(code, body);
            url = c.getHeaderField("X-Goog-Upload-URL");
            if (url == null || url.isEmpty()) throw new IOException("no upload address from Gemini");
        } finally {
            c.disconnect();
        }
        HttpURLConnection u = (HttpURLConnection) new URL(url).openConnection();
        try {
            u.setConnectTimeout(20000);
            u.setReadTimeout(300000);
            u.setDoOutput(true);
            u.setRequestMethod("POST");
            u.setFixedLengthStreamingMode(audio.length());
            u.setRequestProperty("X-Goog-Upload-Offset", "0");
            u.setRequestProperty("X-Goog-Upload-Command", "upload, finalize");
            try (OutputStream o = u.getOutputStream(); InputStream in = new FileInputStream(audio)) {
                Groq.copy(in, o);
            }
            int code = u.getResponseCode();
            String body = Groq.readAll(code >= 400 ? u.getErrorStream() : u.getInputStream());
            if (code != 200) throw error(code, body);
            JSONObject f = json(body).optJSONObject("file");
            if (f == null || f.optString("uri", "").isEmpty()) throw new IOException("bad upload answer from Gemini");
            return f;
        } finally {
            u.disconnect();
        }
    }

    /** An uploaded file can be used once it is ACTIVE. */
    private JSONObject waitActive(JSONObject file) throws IOException {
        long deadline = System.currentTimeMillis() + 5 * 60_000L;
        while ("PROCESSING".equals(file.optString("state", ""))) {
            if (System.currentTimeMillis() > deadline) throw new IOException("Gemini is still processing the audio");
            sleep(2000);
            file = getJson(BASE + file.optString("name"));
        }
        if ("FAILED".equals(file.optString("state", ""))) throw new BadRequest("Gemini could not read the audio file");
        return file;
    }

    private JSONObject postJson(String url, String body, int readTimeout) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(20000);
            c.setReadTimeout(readTimeout);
            c.setDoOutput(true);
            c.setRequestMethod("POST");
            c.setRequestProperty("x-goog-api-key", key);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream o = c.getOutputStream()) {
                o.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            String answer = Groq.readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code == 404) throw new NotFound();
            if (code != 200) throw error(code, answer);
            return json(answer);
        } finally {
            c.disconnect();
        }
    }

    private JSONObject getJson(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setRequestProperty("x-goog-api-key", key);
            int code = c.getResponseCode();
            String answer = Groq.readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code != 200) throw error(code, answer);
            return json(answer);
        } finally {
            c.disconnect();
        }
    }

    /** Best effort: uploaded files are removed by Google after two days anyway. */
    private void delete(String url) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestMethod("DELETE");
            c.setRequestProperty("x-goog-api-key", key);
            c.getResponseCode();
            c.disconnect();
        } catch (Exception ignored) {
            // the file expires by itself
        }
    }

    private static JSONObject json(String s) throws IOException {
        try {
            return new JSONObject(s);
        } catch (Exception e) {
            throw new IOException("bad answer from Gemini");
        }
    }

    /** Waits between status checks; stops early when the job is cancelled. */
    private void sleep(long ms) throws IOException {
        for (long t = 0; t < ms; t += 250) {
            if (stop.getAsBoolean()) throw new java.io.InterruptedIOException("stopped");
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException("stopped");
            }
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
