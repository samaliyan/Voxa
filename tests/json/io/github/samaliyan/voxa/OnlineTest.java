package io.github.samaliyan.voxa;

import java.io.IOException;

/** Tests of the online engines' answer parsing (needs org.json; run by tests/run_core.sh). */
public final class OnlineTest {
    private static int failures, checks;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    private static void eq(Object got, Object want, String what) {
        check(want == null ? got == null : want.equals(got), what + "\n   want: " + want + "\n   got:  " + got);
    }

    private static String answer(String json, String finish) {
        return "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":" + org.json.JSONObject.quote(json) + "}]},\"finishReason\":\""
                + finish + "\"}]}";
    }

    public static void main(String[] args) throws Exception {
        // a normal answer: mixed Persian and German kept as written
        String seg = "{\"segments\":[{\"start\":0.5,\"end\":3.2,\"text\":\"کلمهٔ Fenster یعنی پنجره\"},"
                + "{\"start\":3.4,\"end\":6,\"text\":\"Wie heißt du?\"}]}";
        Gemini.Result r = Gemini.parse(answer(seg, "STOP"), 10);
        eq(r.segments.size(), 2, "two segments");
        eq(r.segments.get(0).text, "کلمهٔ Fenster یعنی پنجره", "mixed text unchanged");
        eq(r.segments.get(0).startMs, 500L, "start in ms");
        eq(r.segments.get(1).endMs, 6000L, "end in ms");

        // thoughts are skipped, a code fence is removed
        String withThought = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"thinking…\",\"thought\":true},{\"text\":"
                + org.json.JSONObject.quote("```json\n" + seg + "\n```") + "}]},\"finishReason\":\"STOP\"}]}";
        eq(Gemini.parse(withThought, 10).segments.size(), 2, "thought parts skipped, code fence removed");

        // times out of the audio or out of order: text spread over the audio by length
        String bad = "{\"segments\":[{\"start\":50,\"end\":60,\"text\":\"aaaa\"},{\"start\":1,\"end\":2,\"text\":\"bbbb\"}]}";
        r = Gemini.parse(answer(bad, "STOP"), 10);
        eq(r.segments.get(0).startMs, 0L, "bad times: first starts at 0");
        eq(r.segments.get(1).endMs, 10000L, "bad times: last ends at the end");

        // end before start, end beyond the audio
        String odd = "{\"segments\":[{\"start\":2,\"end\":1,\"text\":\"x\"},{\"start\":4,\"end\":99,\"text\":\"y\"}]}";
        r = Gemini.parse(answer(odd, "STOP"), 8);
        eq(r.segments.get(0).endMs, 4000L, "end before start: up to the next segment");
        eq(r.segments.get(1).endMs, 8000L, "end clamped to the audio");

        // empty list, empty answer, cut-off answer
        eq(Gemini.parse(answer("{\"segments\":[]}", "STOP"), 5).segments.size(), 0, "no speech");
        boolean thrown = false;
        try {
            Gemini.parse(answer("{\"segments\":[{\"start\":0,\"end\":1,\"te", "MAX_TOKENS"), 5);
        } catch (IOException e) {
            thrown = e.getMessage().contains("too long");
        }
        check(thrown, "a cut-off answer is an error");
        thrown = false;
        try {
            Gemini.parse("{\"promptFeedback\":{\"blockReason\":\"OTHER\"}}", 5);
        } catch (Groq.Fatal e) {
            thrown = true;
        }
        check(thrown, "a blocked request is fatal");

        // errors
        check(Gemini.error(400, "{\"error\":{\"code\":400,\"message\":\"API key not valid. Please pass a valid API key.\",\"status\":\"INVALID_ARGUMENT\"}}")
                instanceof Groq.Fatal, "bad key is fatal");
        check(Gemini.error(400, "{\"error\":{\"code\":400,\"message\":\"User location is not supported for the API use.\",\"status\":\"FAILED_PRECONDITION\"}}")
                .getMessage().contains("VPN"), "blocked region asks for a VPN");
        IOException w = Gemini.error(429, "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\",\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.QuotaFailure\","
                + "\"violations\":[{\"quotaId\":\"GenerateRequestsPerMinutePerProjectPerModel-FreeTier\"}]},{\"@type\":\"type.googleapis.com/google.rpc.RetryInfo\",\"retryDelay\":\"34s\"}]}}");
        check(w instanceof Groq.Wait && ((Groq.Wait) w).seconds == 34 && !((Groq.Wait) w).daily, "per-minute limit: wait 34 s");
        w = Gemini.error(429, "{\"error\":{\"code\":429,\"details\":[{\"violations\":[{\"quotaId\":\"GenerateRequestsPerDayPerProjectPerModel-FreeTier\"}]}]}}");
        check(w instanceof Groq.Wait && ((Groq.Wait) w).daily, "daily limit recognised");
        check(Gemini.error(400, "{\"error\":{\"message\":\"Unsupported MIME type\"}}") instanceof Gemini.BadRequest, "other 400: bad request");
        check(!(Gemini.error(503, "") instanceof Groq.Fatal), "server error is retried");

        // model choice
        String list = "{\"models\":["
                + "{\"name\":\"models/gemini-2.0-flash\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/gemini-2.5-flash\",\"supportedGenerationMethods\":[\"generateContent\",\"countTokens\"]},"
                + "{\"name\":\"models/gemini-2.5-flash-lite\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/gemini-3-flash-preview\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/gemini-2.5-flash-preview-tts\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/text-embedding-004\",\"supportedGenerationMethods\":[\"embedContent\"]}]}";
        eq(Gemini.pickModel(list), "gemini-2.5-flash", "newest stable Flash model chosen");
        eq(Gemini.pickModel(list.replace("gemini-3-flash-preview", "gemini-3-flash")), "gemini-3-flash", "a newer stable one wins");
        eq(Gemini.pickModel("{\"models\":[{\"name\":\"models/gemini-3-flash-preview\",\"supportedGenerationMethods\":[\"generateContent\"]}]}"),
                "gemini-3-flash-preview", "only a preview: it is used");
        eq(Gemini.pickModel("{\"models\":[]}"), null, "no model");
        check(Gemini.generationConfig().contains("\"responseSchema\""), "answer schema sent");
        check(Gemini.prompt(180, "fa+de").contains("German"), "prompt names the languages");


        // model choice: Transcribe first, then newest; live, image, speech-output and embedding left out
        String all = "{\"models\":["
                + "{\"name\":\"models/gemini-2.5-flash\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/gemini-3.8-flash\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/gemini-transcribe-1\",\"supportedGenerationMethods\":[\"createInteraction\"]},"
                + "{\"name\":\"models/gemini-transcribe-live-1\",\"supportedGenerationMethods\":[\"bidiGenerateContent\"]},"
                + "{\"name\":\"models/gemini-2.5-flash-image\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/gemini-2.5-flash-preview-tts\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/gemini-embedding-001\",\"supportedGenerationMethods\":[\"embedContent\"]}]}";
        eq(Gemini.usableModels(all).toString(), "[gemini-transcribe-1, gemini-3.8-flash, gemini-2.5-flash]", "model list for the settings");
        eq(Gemini.usableModels("not json").size(), 0, "bad model list: nothing");
        check(Gemini.isTranscribeModel("gemini-transcribe-1") && !Gemini.isTranscribeModel("gemini-3.8-flash"), "transcribe model detected");

        // Transcribe request
        org.json.JSONObject req = new org.json.JSONObject(Gemini.interactionBody("gemini-transcribe-1", "https://x/files/a", "audio/mp4", "fa"));
        eq(req.getString("model"), "gemini-transcribe-1", "request model");
        eq(req.getJSONArray("input").getJSONObject(0).getString("type"), "audio", "audio input");
        eq(req.getJSONArray("input").getJSONObject(0).getString("uri"), "https://x/files/a", "file uri");
        org.json.JSONObject tc = req.getJSONObject("generation_config").getJSONObject("transcription_config");
        eq(tc.getJSONArray("language_codes").getString(0), "fa-IR", "Persian hint");
        eq(tc.getJSONObject("mode").getJSONArray("timestamp_granularities").getString(0), "word", "word times asked");
        check(!new org.json.JSONObject(Gemini.interactionBody("m", "u", "audio/mp4", "fa+de"))
                .getJSONObject("generation_config").getJSONObject("transcription_config").has("language_codes"), "mixed: no language hint");

        // offsets
        eq(Gemini.offset("1.250s"), 1.25, "offset string");
        eq(Gemini.offset(2), 2.0, "offset number");
        eq(Gemini.offset(new org.json.JSONObject("{\"seconds\":3,\"nanos\":500000000}")), 3.5, "offset object");
        check(Double.isNaN(Gemini.offset(null)), "missing offset");

        // Transcribe answer: words grouped at a pause and after a sentence; punctuation joined
        String words = "{\"id\":\"i1\",\"status\":\"completed\",\"steps\":[{\"type\":\"model_output\",\"content\":[{\"type\":\"text\","
                + "\"text\":\"سلام. Wie geht's?\",\"annotations\":["
                + "{\"type\":\"word_info\",\"text\":\"سلام\",\"start_offset\":\"0.100s\",\"end_offset\":\"0.600s\"},"
                + "{\"type\":\"word_info\",\"text\":\"دوستان\",\"start_offset\":\"0.700s\",\"end_offset\":\"1.200s\"},"
                + "{\"type\":\"word_info\",\"text\":\"خوبید.\",\"start_offset\":\"1.300s\",\"end_offset\":\"2.400s\"},"
                + "{\"type\":\"word_info\",\"text\":\"Wie\",\"start_offset\":\"4.000s\",\"end_offset\":\"4.300s\"},"
                + "{\"type\":\"word_info\",\"text\":\"geht's\",\"start_offset\":\"4.300s\",\"end_offset\":\"4.800s\"},"
                + "{\"type\":\"word_info\",\"text\":\"?\",\"start_offset\":\"4.800s\",\"end_offset\":\"4.900s\"}]}]}]}";
        r = Gemini.parseInteraction(words, 10);
        eq(r.segments.size(), 2, "transcribe: two segments");
        eq(r.segments.get(0).text, "سلام دوستان خوبید.", "transcribe: first sentence");
        eq(r.segments.get(0).startMs, 100L, "transcribe: start of first");
        eq(r.segments.get(0).endMs, 2400L, "transcribe: end of first");
        eq(r.segments.get(1).text, "Wie geht's?", "transcribe: punctuation joined");
        eq(r.segments.get(1).startMs, 4000L, "transcribe: start after the pause");

        // long speech without pauses is cut at 15 seconds
        StringBuilder lw = new StringBuilder("{\"status\":\"completed\",\"steps\":[{\"content\":[{\"type\":\"text\",\"annotations\":[");
        for (int i = 0; i < 40; i++) {
            if (i > 0) lw.append(',');
            lw.append("{\"type\":\"word_info\",\"text\":\"w").append(i).append("\",\"start_offset\":\"").append(i * 0.8)
                    .append("s\",\"end_offset\":\"").append(i * 0.8 + 0.7).append("s\"}");
        }
        lw.append("]}]}]}");
        r = Gemini.parseInteraction(lw.toString(), 40);
        check(r.segments.size() >= 2, "transcribe: long speech split");
        for (Segment x : r.segments) check(x.endMs - x.startMs <= 16000, "transcribe: segment at most about 15 s");

        // text only (no word times): sentences spread over the audio
        r = Gemini.parseInteraction("{\"status\":\"completed\",\"output_text\":\"Eins. Zwei drei.\"}", 9);
        eq(r.segments.size(), 2, "transcribe text only: two sentences");
        eq(r.segments.get(1).endMs, 9000L, "transcribe text only: ends at the end");

        // failed job, unfinished status, bad answer
        thrown = false;
        try {
            Gemini.parseInteraction("{\"status\":\"failed\",\"error\":{\"message\":\"x\"}}", 5);
        } catch (IOException e) {
            thrown = e.getMessage().contains("failed");
        }
        check(thrown, "transcribe: failed job reported");
        check(Gemini.pending("in_progress") && !Gemini.pending("completed"), "transcribe: status waiting");
        eq(Gemini.parseInteraction("{\"status\":\"completed\",\"steps\":[]}", 5).segments.size(), 0, "transcribe: no speech");

        // Groq
        Groq.Result g = Groq.parse("{\"language\":\"German\",\"segments\":[{\"start\":0,\"end\":1.5,\"text\":\" Hallo\"}]}");
        eq(g.language, "de", "Groq language name to code");
        eq(g.segments.get(0).endMs, 1500L, "Groq segment end");

        System.out.println(checks + " online checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }
}
