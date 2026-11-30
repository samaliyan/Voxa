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

        // Groq
        Groq.Result g = Groq.parse("{\"language\":\"German\",\"segments\":[{\"start\":0,\"end\":1.5,\"text\":\" Hallo\"}]}");
        eq(g.language, "de", "Groq language name to code");
        eq(g.segments.get(0).endMs, 1500L, "Groq segment end");

        System.out.println(checks + " online checks, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }
}
