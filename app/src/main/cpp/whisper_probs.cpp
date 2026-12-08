#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#include "whisper_min.h"

#define LOG_TAG "whisper-probs"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
void *g_lib = nullptr;
fn_whisper_full_default_params g_default_params = nullptr;
fn_whisper_full g_full = nullptr;
fn_whisper_full_n_segments g_n_segments = nullptr;
fn_whisper_full_n_tokens g_n_tokens = nullptr;
fn_whisper_full_get_segment_text g_segment_text = nullptr;
fn_whisper_full_get_token_text g_token_text = nullptr;
fn_whisper_full_get_token_p g_token_p = nullptr;
fn_whisper_full_get_token_id g_token_id = nullptr;

template <typename T>
bool resolve(T &fn, const char *name) {
    fn = reinterpret_cast<T>(dlsym(g_lib, name));
    if (!fn) {
        LOGE("missing symbol %s", name);
        return false;
    }
    return true;
}

bool loadWhisper() {
    if (g_lib) return true;
    g_lib = dlopen("libwhisper.so", RTLD_NOW | RTLD_GLOBAL | RTLD_NOLOAD);
    if (!g_lib) {
        g_lib = dlopen("libwhisper.so", RTLD_NOW | RTLD_GLOBAL);
    }
    if (!g_lib) {
        LOGE("dlopen libwhisper.so failed: %s", dlerror());
        return false;
    }
    return resolve(g_default_params, "whisper_full_default_params")
        && resolve(g_full, "whisper_full")
        && resolve(g_n_segments, "whisper_full_n_segments")
        && resolve(g_n_tokens, "whisper_full_n_tokens")
        && resolve(g_segment_text, "whisper_full_get_segment_text")
        && resolve(g_token_text, "whisper_full_get_token_text")
        && resolve(g_token_p, "whisper_full_get_token_p")
        && resolve(g_token_id, "whisper_full_get_token_id");
}

std::string jsonEscape(const char *value) {
    if (!value) return {};
    std::string out;
    for (const char *p = value; *p; ++p) {
        const unsigned char c = static_cast<unsigned char>(*p);
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    char buf[7];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out += static_cast<char>(c);
                }
        }
    }
    return out;
}

std::string errorJson(const char *message) {
    return std::string("{\"error\":\"") + jsonEscape(message) + "\"}";
}
} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_nodomain_freeyourgadget_gadgetbridge_service_devices_huami_zeppos_services_WhisperEngine_nativeTranscribeConfidence(
        JNIEnv *env, jobject, jlong handle, jshortArray pcmArray, jstring language, jint threads,
        jint beamSize, jstring initialPrompt) {
    if (!loadWhisper()) {
        return env->NewStringUTF(errorJson("native whisper library unavailable").c_str());
    }
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    if (!ctx) {
        return env->NewStringUTF(errorJson("invalid whisper model handle").c_str());
    }
    if (!pcmArray) {
        return env->NewStringUTF(errorJson("empty PCM").c_str());
    }

    const jsize pcmLength = env->GetArrayLength(pcmArray);
    if (pcmLength <= 0) {
        return env->NewStringUTF(errorJson("empty PCM").c_str());
    }
    jshort *pcm = env->GetShortArrayElements(pcmArray, nullptr);
    if (!pcm) {
        return env->NewStringUTF(errorJson("could not read PCM").c_str());
    }
    std::vector<float> samples(static_cast<size_t>(pcmLength));
    for (jsize i = 0; i < pcmLength; ++i) {
        samples[static_cast<size_t>(i)] = static_cast<float>(pcm[i]) / 32768.0f;
    }
    env->ReleaseShortArrayElements(pcmArray, pcm, JNI_ABORT);

    const char *langChars = env->GetStringUTFChars(language, nullptr);
    const std::string languageString = langChars ? langChars : "es";
    if (langChars) env->ReleaseStringUTFChars(language, langChars);

    const char *promptChars = initialPrompt ? env->GetStringUTFChars(initialPrompt, nullptr) : nullptr;
    const std::string promptString = promptChars ? promptChars : "";
    if (promptChars) env->ReleaseStringUTFChars(initialPrompt, promptChars);

    const int beam = beamSize > 1 ? beamSize : 1;
    const enum whisper_sampling_strategy strategy = beam > 1
            ? WHISPER_SAMPLING_BEAM_SEARCH
            : WHISPER_SAMPLING_GREEDY;
    whisper_full_params params = g_default_params(strategy);
    params.language = (languageString.empty() || languageString == "auto") ? nullptr : languageString.c_str();
    params.initial_prompt = promptString.empty() ? nullptr : promptString.c_str();
    params.translate = false;
    params.n_threads = threads > 0 ? threads : 4;
    params.beam_search.beam_size = beam;
    params.greedy.best_of = beam;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;

    if (g_full(ctx, params, samples.data(), static_cast<int>(samples.size())) != 0) {
        return env->NewStringUTF(errorJson("whisper_full failed").c_str());
    }

    const int segmentCount = g_n_segments(ctx);
    std::string fullText;
    std::string tokens;
    for (int s = 0; s < segmentCount; ++s) {
        const char *segmentText = g_segment_text(ctx, s);
        if (segmentText) fullText += segmentText;
        const int tokenCount = g_n_tokens(ctx, s);
        for (int t = 0; t < tokenCount; ++t) {
            const char *text = g_token_text(ctx, s, t);
            if (!text) continue;
            float probability = g_token_p(ctx, s, t);
            if (!std::isfinite(probability)) probability = 0.0f;
            probability = std::fmax(0.0f, std::fmin(1.0f, probability));
            if (!tokens.empty()) tokens += ",";
            char probabilityBuf[32];
            std::snprintf(probabilityBuf, sizeof(probabilityBuf), "%.4f", probability);
            tokens += "{\"text\":\"";
            tokens += jsonEscape(text);
            tokens += "\",\"p\":";
            tokens += probabilityBuf;
            tokens += ",\"id\":";
            tokens += std::to_string(g_token_id(ctx, s, t));
            tokens += "}";
        }
    }

    std::string out = "{\"text\":\"";
    out += jsonEscape(fullText.c_str());
    out += "\",\"tokens\":[";
    out += tokens;
    out += "]}";
    return env->NewStringUTF(out.c_str());
}
