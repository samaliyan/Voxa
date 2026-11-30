// JNI bridge between Whisper.java and whisper.cpp.
// Strings cross the boundary as UTF-8 byte arrays: whisper can end a segment inside a multi-byte
// character, and JNI's NewStringUTF aborts on invalid UTF-8; Java decodes the bytes leniently.

#include <jni.h>
#include <atomic>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#include "whisper.h"
#include "ggml-backend.h"

#ifdef __ANDROID__
#include <android/log.h>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "Voxa", __VA_ARGS__)
#else
#define LOGI(...) do { fprintf(stderr, __VA_ARGS__); fputc('\n', stderr); } while (0)
#endif

#define JNI_FN(name) extern "C" JNIEXPORT auto JNICALL Java_io_github_samaliyan_voxa_Whisper_##name

namespace {

struct Engine {
    whisper_context * ctx = nullptr;
    std::atomic<bool> abort{false};
};

struct CallbackData {
    JNIEnv * env;
    jobject listener;
    jmethodID onSegment;
    jmethodID onProgress;
    Engine * engine;
    int lastProgress;
};

std::string bytesToString(JNIEnv * env, jbyteArray a) {
    if (a == nullptr) return {};
    jsize n = env->GetArrayLength(a);
    std::string s(static_cast<size_t>(n), '\0');
    if (n > 0) env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

jbyteArray toBytes(JNIEnv * env, const char * s) {
    jsize n = s ? static_cast<jsize>(strlen(s)) : 0;
    jbyteArray a = env->NewByteArray(n);
    if (a != nullptr && n > 0) env->SetByteArrayRegion(a, 0, n, reinterpret_cast<const jbyte *>(s));
    return a;
}

// A Java exception inside a callback stops the run instead of crashing it.
bool failed(CallbackData * cb) {
    if (cb->env->ExceptionCheck()) {
        cb->engine->abort.store(true);
        return true;
    }
    return false;
}

void onNewSegments(whisper_context * ctx, whisper_state * /*state*/, int n_new, void * user) {
    auto * cb = static_cast<CallbackData *>(user);
    if (cb->env->ExceptionCheck()) return;
    const int n = whisper_full_n_segments(ctx);
    for (int i = n - n_new; i < n; i++) {
        if (i < 0) continue;
        const char * text = whisper_full_get_segment_text(ctx, i);
        // whisper times are in units of 10 ms
        jlong t0 = static_cast<jlong>(whisper_full_get_segment_t0(ctx, i)) * 10;
        jlong t1 = static_cast<jlong>(whisper_full_get_segment_t1(ctx, i)) * 10;
        jfloat noSpeech = whisper_full_get_segment_no_speech_prob(ctx, i);
        jbyteArray bytes = toBytes(cb->env, text);
        if (bytes == nullptr) { failed(cb); return; }
        cb->env->CallVoidMethod(cb->listener, cb->onSegment, t0, t1, noSpeech, bytes);
        cb->env->DeleteLocalRef(bytes);
        if (failed(cb)) return;
    }
}

void onProgress(whisper_context * /*ctx*/, whisper_state * /*state*/, int progress, void * user) {
    auto * cb = static_cast<CallbackData *>(user);
    if (progress == cb->lastProgress || cb->env->ExceptionCheck()) return;
    cb->lastProgress = progress;
    cb->env->CallVoidMethod(cb->listener, cb->onProgress, static_cast<jint>(progress));
    failed(cb);
}

bool shouldAbort(void * user) {
    return static_cast<Engine *>(user)->abort.load();
}

bool encoderBegin(whisper_context * /*ctx*/, whisper_state * /*state*/, void * user) {
    return !static_cast<Engine *>(user)->abort.load();
}

void logToSystem(ggml_log_level level, const char * text, void * /*user*/) {
    if (level >= GGML_LOG_LEVEL_WARN && text != nullptr) LOGI("%s", text);
}

// Stops whisper_full after it has made the spectrogram and set the encoder size, before any real work.
bool stopBeforeEncoder(whisper_context * /*ctx*/, whisper_state * /*state*/, void * /*user*/) {
    return false;
}

} // namespace

JNI_FN(nativeLoadBackends)(JNIEnv * env, jclass, jstring dir) -> jboolean {
    whisper_log_set(logToSystem, nullptr);
    const char * d = dir ? env->GetStringUTFChars(dir, nullptr) : nullptr;
    ggml_backend_load_all_from_path(d);
    if (d) env->ReleaseStringUTFChars(dir, d);
    return ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU) != nullptr ? JNI_TRUE : JNI_FALSE;
}

JNI_FN(nativeSystemInfo)(JNIEnv * env, jclass) -> jbyteArray {
    std::string info = whisper_print_system_info();
    ggml_backend_dev_t cpu = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);
    if (cpu != nullptr) {
        ggml_backend_reg_t reg = ggml_backend_dev_backend_reg(cpu);
        if (reg != nullptr) info = std::string("backend: ") + ggml_backend_reg_name(reg) + "\n" + info;
    }
    return toBytes(env, info.c_str());
}

JNI_FN(nativeInit)(JNIEnv * env, jclass, jstring path) -> jlong {
    const char * p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    whisper_context * ctx = whisper_init_from_file_with_params(p, cp);
    env->ReleaseStringUTFChars(path, p);
    if (ctx == nullptr) return 0;
    auto * e = new Engine();
    e->ctx = ctx;
    return reinterpret_cast<jlong>(e);
}

JNI_FN(nativeFree)(JNIEnv *, jclass, jlong handle) -> void {
    auto * e = reinterpret_cast<Engine *>(handle);
    if (e == nullptr) return;
    whisper_free(e->ctx);
    delete e;
}

JNI_FN(nativeAbort)(JNIEnv *, jclass, jlong handle) -> void {
    auto * e = reinterpret_cast<Engine *>(handle);
    if (e != nullptr) e->abort.store(true);
}

JNI_FN(nativeResetAbort)(JNIEnv *, jclass, jlong handle) -> void {
    auto * e = reinterpret_cast<Engine *>(handle);
    if (e != nullptr) e->abort.store(false);
}

JNI_FN(nativeIsMultilingual)(JNIEnv *, jclass, jlong handle) -> jboolean {
    auto * e = reinterpret_cast<Engine *>(handle);
    return e != nullptr && whisper_is_multilingual(e->ctx) ? JNI_TRUE : JNI_FALSE;
}

// Returns 0 on success, 1 when stopped by nativeAbort, < 0 on error.
JNI_FN(nativeTranscribe)(JNIEnv * env, jclass, jlong handle, jfloatArray samples, jint count,
                         jbyteArray lang, jint threads, jint beam, jbyteArray prompt, jobject listener) -> jint {
    auto * e = reinterpret_cast<Engine *>(handle);
    if (e == nullptr || samples == nullptr || listener == nullptr) return -1;
    if (count <= 0 || count > env->GetArrayLength(samples)) return -2;
    // the stop flag is cleared by nativeResetAbort before the run, never here: a stop asked for
    // between the two calls must not be lost

    std::string language = bytesToString(env, lang);
    std::string initialPrompt = bytesToString(env, prompt);

    jclass cls = env->FindClass("io/github/samaliyan/voxa/Whisper$Listener");
    if (cls == nullptr) return -3;
    CallbackData cb{};
    cb.env = env;
    cb.listener = listener;
    cb.onSegment = env->GetMethodID(cls, "onSegment", "(JJF[B)V");
    cb.onProgress = env->GetMethodID(cls, "onProgress", "(I)V");
    env->DeleteLocalRef(cls);
    if (cb.onSegment == nullptr || cb.onProgress == nullptr) return -3;
    cb.engine = e;
    cb.lastProgress = -1;

    whisper_full_params p = whisper_full_default_params(beam > 1 ? WHISPER_SAMPLING_BEAM_SEARCH : WHISPER_SAMPLING_GREEDY);
    p.n_threads = threads > 0 ? threads : 4;
    p.language = language.empty() ? "auto" : language.c_str();
    p.detect_language = false;
    p.translate = false;
    p.no_context = true;
    p.single_segment = false;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_special = false;
    p.print_timestamps = false;
    p.suppress_blank = true;
    p.suppress_nst = true;
    if (beam > 1) p.beam_search.beam_size = beam;
    p.initial_prompt = initialPrompt.empty() ? nullptr : initialPrompt.c_str();
    p.new_segment_callback = onNewSegments;
    p.new_segment_callback_user_data = &cb;
    p.progress_callback = onProgress;
    p.progress_callback_user_data = &cb;
    p.abort_callback = shouldAbort;
    p.abort_callback_user_data = e;
    p.encoder_begin_callback = encoderBegin;
    p.encoder_begin_callback_user_data = e;

    jfloat * data = env->GetFloatArrayElements(samples, nullptr);
    if (data == nullptr) return -4;
    int rc = whisper_full(e->ctx, p, data, count);
    env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);

    if (env->ExceptionCheck()) return -5;   // the Java exception is rethrown when this call returns
    if (e->abort.load()) return 1;
    return rc == 0 ? 0 : -10 + (rc < 0 ? rc : -rc);
}

// How likely each of the given languages is in a short piece of speech (codes separated by commas, e.g.
// "fa,de"), in that order; null on error. audioCtx > 0 encodes only that many encoder frames (50 per
// second) instead of the full 30 s window: much faster for short pieces, and good enough to tell
// languages apart.
JNI_FN(nativeLangProbs)(JNIEnv * env, jclass, jlong handle, jfloatArray samples, jint count, jint threads,
                        jint audioCtx, jbyteArray langs) -> jfloatArray {
    auto * e = reinterpret_cast<Engine *>(handle);
    if (e == nullptr || samples == nullptr || count <= 0 || count > env->GetArrayLength(samples)) return nullptr;
    if (!whisper_is_multilingual(e->ctx)) return nullptr;
    std::vector<std::string> codes;
    {
        std::string all = bytesToString(env, langs), cur;
        for (char ch : all) {
            if (ch == ',') { if (!cur.empty()) codes.push_back(cur); cur.clear(); }
            else cur += ch;
        }
        if (!cur.empty()) codes.push_back(cur);
    }
    if (codes.empty()) return nullptr;

    int maxCtx = whisper_model_n_audio_ctx(e->ctx);
    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.n_threads = threads > 0 ? threads : 4;
    p.language = "en";                  // a fixed language, so whisper_full does not detect on its own
    p.audio_ctx = audioCtx > 0 && audioCtx < maxCtx ? audioCtx : 0;
    p.no_context = true;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_special = false;
    p.print_timestamps = false;
    p.encoder_begin_callback = stopBeforeEncoder;

    jfloat * data = env->GetFloatArrayElements(samples, nullptr);
    if (data == nullptr) return nullptr;
    // makes the spectrogram of these samples and sets the encoder size, then stops (returns an error by design)
    whisper_full(e->ctx, p, data, count);
    env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);

    std::vector<float> probs(static_cast<size_t>(whisper_lang_max_id() + 1), 0.0f);
    int id = whisper_lang_auto_detect(e->ctx, 0, p.n_threads, probs.data());
    if (id < 0) return nullptr;

    jfloatArray out = env->NewFloatArray(static_cast<jsize>(codes.size()));
    if (out == nullptr) return nullptr;
    std::vector<jfloat> v(codes.size(), 0.0f);
    for (size_t i = 0; i < codes.size(); i++) {
        int lid = whisper_lang_id(codes[i].c_str());
        if (lid >= 0 && lid < static_cast<int>(probs.size())) v[i] = probs[static_cast<size_t>(lid)];
    }
    env->SetFloatArrayRegion(out, 0, static_cast<jsize>(v.size()), v.data());
    return out;
}

JNI_FN(nativeDetectedLanguage)(JNIEnv * env, jclass, jlong handle) -> jbyteArray {
    auto * e = reinterpret_cast<Engine *>(handle);
    if (e == nullptr) return nullptr;
    int id = whisper_full_lang_id(e->ctx);
    return toBytes(env, id >= 0 ? whisper_lang_str(id) : "");
}

JNI_FN(nativeVadInit)(JNIEnv * env, jclass, jstring path, jint threads) -> jlong {
    const char * p = env->GetStringUTFChars(path, nullptr);
    whisper_vad_context_params cp = whisper_vad_default_context_params();
    cp.n_threads = threads > 0 ? threads : 2;
    cp.use_gpu = false;
    whisper_vad_context * v = whisper_vad_init_from_file_with_params(p, cp);
    env->ReleaseStringUTFChars(path, p);
    return reinterpret_cast<jlong>(v);
}

JNI_FN(nativeVadFree)(JNIEnv *, jclass, jlong handle) -> void {
    auto * v = reinterpret_cast<whisper_vad_context *>(handle);
    if (v != nullptr) whisper_vad_free(v);
}

// Speech parts of the samples as [start0, end0, start1, end1, …] in seconds, or null on error.
JNI_FN(nativeVad)(JNIEnv * env, jclass, jlong handle, jfloatArray samples, jint count, jfloat threshold,
                  jint minSpeechMs, jint minSilenceMs, jint padMs) -> jfloatArray {
    auto * v = reinterpret_cast<whisper_vad_context *>(handle);
    if (v == nullptr || samples == nullptr || count <= 0 || count > env->GetArrayLength(samples)) return nullptr;
    whisper_vad_params vp = whisper_vad_default_params();
    vp.threshold = threshold;
    vp.min_speech_duration_ms = minSpeechMs;
    vp.min_silence_duration_ms = minSilenceMs;
    vp.speech_pad_ms = padMs;
    vp.samples_overlap = 0.0f;

    jfloat * data = env->GetFloatArrayElements(samples, nullptr);
    if (data == nullptr) return nullptr;
    whisper_vad_segments * segs = whisper_vad_segments_from_samples(v, vp, data, count);
    env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);
    if (segs == nullptr) return nullptr;

    const int n = whisper_vad_segments_n_segments(segs);
    std::vector<jfloat> out(static_cast<size_t>(n) * 2);
    for (int i = 0; i < n; i++) {
        // segment times are in units of 10 ms
        out[2 * i] = whisper_vad_segments_get_segment_t0(segs, i) / 100.0f;
        out[2 * i + 1] = whisper_vad_segments_get_segment_t1(segs, i) / 100.0f;
    }
    whisper_vad_free_segments(segs);
    jfloatArray result = env->NewFloatArray(static_cast<jsize>(out.size()));
    if (result != nullptr && !out.empty()) env->SetFloatArrayRegion(result, 0, static_cast<jsize>(out.size()), out.data());
    return result;
}
