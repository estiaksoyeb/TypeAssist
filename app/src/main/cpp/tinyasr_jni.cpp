#include <jni.h>
#include <android/log.h>
#include <sched.h>
#include <algorithm>
#include <cctype>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <string>

#include "tinyasr.h"

#define TAG "TinyAsrJni"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

double monotonic_ms() {
    struct timespec ts {};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<double>(ts.tv_sec) * 1000.0 + static_cast<double>(ts.tv_nsec) / 1e6;
}

double monotonic_s() {
    struct timespec ts {};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<double>(ts.tv_sec) + static_cast<double>(ts.tv_nsec) / 1e9;
}

struct SessionHandle {
    tinyasr_models* models = nullptr;
    tinyasr_session* session = nullptr;
};

void throw_runtime(JNIEnv* env, const std::string& msg) {
    LOGE("%s", msg.c_str());
    jclass cls = env->FindClass("java/lang/RuntimeException");
    if (cls) {
        env->ThrowNew(cls, msg.c_str());
    }
}

int pin_to_big_cores() {
    int cap[CPU_SETSIZE];
    int n = 0;
    int max_cap = 0;
    int big = 0;
    for (; n < CPU_SETSIZE; ++n) {
        char path[96];
        std::snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE* f = std::fopen(path, "r");
        if (!f) break;
        if (std::fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        std::fclose(f);
        if (cap[n] > max_cap) max_cap = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; ++i) {
        if (max_cap > 0 && cap[i] * 10 >= max_cap * 9) {
            CPU_SET(i, &set);
            big++;
        }
    }
    if (big > 0) {
        sched_setaffinity(0, sizeof(set), &set);
    }
    return big;
}

bool configure_models(
        tinyasr_models* models,
        jint requested_threads,
        const char* para_path,
        std::string& out_err) {
    if (requested_threads <= 0) {
        int big = pin_to_big_cores();
        tinyasr_set_threads(models, static_cast<uint32_t>(big > 0 ? big : 1));
    } else {
        if (requested_threads > 1) {
            pin_to_big_cores();
        }
        tinyasr_set_threads(models, static_cast<uint32_t>(requested_threads));
    }
    if (para_path && para_path[0] != '\0') {
        char err[512] = {0};
        if (tinyasr_set_para_file(models, para_path, err, sizeof(err)) != 1) {
            out_err = err[0] ? std::string("tinyasr_set_para_file failed: ") + err
                             : "tinyasr_set_para_file failed";
            return false;
        }
    }
    return true;
}

void append_utf8(std::string& out, uint32_t cp) {
    if (cp <= 0x7F) {
        out.push_back(static_cast<char>(cp));
    } else if (cp <= 0x7FF) {
        out.push_back(static_cast<char>(0xC0 | ((cp >> 6) & 0x1F)));
        out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else if (cp <= 0xFFFF) {
        out.push_back(static_cast<char>(0xE0 | ((cp >> 12) & 0x0F)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
        out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else if (cp <= 0x10FFFF) {
        out.push_back(static_cast<char>(0xF0 | ((cp >> 18) & 0x07)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
        out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
        out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    }
}

bool parse_hex4(const char*& p, uint32_t& out) {
    uint32_t val = 0;
    for (int i = 0; i < 4; ++i) {
        unsigned char c = static_cast<unsigned char>(*p);
        if (!c) return false;
        val <<= 4;
        if (c >= '0' && c <= '9') val |= (c - '0');
        else if (c >= 'a' && c <= 'f') val |= (c - 'a' + 10);
        else if (c >= 'A' && c <= 'F') val |= (c - 'A' + 10);
        else return false;
        ++p;
    }
    out = val;
    return true;
}

void skip_ws(const char*& p) {
    while (*p && (*p == ' ' || *p == '\t' || *p == '\n' || *p == '\r')) {
        ++p;
    }
}

bool parse_json_string(const char*& p, std::string& out) {
    skip_ws(p);
    if (*p != '"') return false;
    ++p;
    out.clear();
    while (*p && *p != '"') {
        if (*p == '\\') {
            ++p;
            if (!*p) return false;
            switch (*p) {
                case '"': out.push_back('"'); ++p; break;
                case '\\': out.push_back('\\'); ++p; break;
                case '/': out.push_back('/'); ++p; break;
                case 'b': out.push_back('\b'); ++p; break;
                case 'f': out.push_back('\f'); ++p; break;
                case 'n': out.push_back('\n'); ++p; break;
                case 'r': out.push_back('\r'); ++p; break;
                case 't': out.push_back('\t'); ++p; break;
                case 'u': {
                    ++p;
                    uint32_t cp = 0;
                    if (!parse_hex4(p, cp)) return false;
                    if (cp >= 0xD800 && cp <= 0xDBFF && p[0] == '\\' && p[1] == 'u') {
                        const char* saved = p;
                        p += 2;
                        uint32_t low = 0;
                        if (parse_hex4(p, low) && low >= 0xDC00 && low <= 0xDFFF) {
                            cp = 0x10000 + (((cp - 0xD800) << 10) | (low - 0xDC00));
                        } else {
                            p = saved;
                        }
                    }
                    append_utf8(out, cp);
                    break;
                }
                default:
                    out.push_back(*p);
                    ++p;
                    break;
            }
        } else {
            out.push_back(*p);
            ++p;
        }
    }
    if (*p != '"') return false;
    ++p;
    return true;
}

bool skip_json_value(const char*& p);

bool skip_json_compound(const char*& p, char open, char close) {
    if (*p != open) return false;
    ++p;
    skip_ws(p);
    if (*p == close) {
        ++p;
        return true;
    }
    while (*p) {
        if (open == '{') {
            std::string dummy;
            if (!parse_json_string(p, dummy)) return false;
            skip_ws(p);
            if (*p != ':') return false;
            ++p;
        }
        if (!skip_json_value(p)) return false;
        skip_ws(p);
        if (*p == ',') {
            ++p;
            skip_ws(p);
            continue;
        }
        if (*p == close) {
            ++p;
            return true;
        }
        return false;
    }
    return false;
}

bool skip_json_value(const char*& p) {
    skip_ws(p);
    if (!*p) return false;
    if (*p == '"') {
        std::string dummy;
        return parse_json_string(p, dummy);
    }
    if (*p == '{') return skip_json_compound(p, '{', '}');
    if (*p == '[') return skip_json_compound(p, '[', ']');
    while (*p && *p != ',' && *p != '}' && *p != ']' &&
           *p != ' ' && *p != '\t' && *p != '\n' && *p != '\r') {
        ++p;
    }
    return true;
}

// Parse a JSON array of {"text": ..., "start": ..., "end": ..., ["join": true]}
// emitted by tinyasr_file_next() and append words to `transcript` per tinyasr.h:
// words with "join": true are written without a leading space; others get a space
// when `transcript` is non-empty.
void append_words_from_json(const char* json, std::string& transcript) {
    if (!json) return;
    const char* p = json;
    skip_ws(p);
    if (*p != '[') return;
    ++p;
    skip_ws(p);
    if (*p == ']') return;

    while (*p) {
        skip_ws(p);
        if (*p != '{') break;
        ++p;
        skip_ws(p);

        std::string word_text;
        bool has_text = false;
        bool join = false;

        if (*p != '}') {
            while (*p) {
                std::string key;
                if (!parse_json_string(p, key)) return;
                skip_ws(p);
                if (*p != ':') return;
                ++p;
                skip_ws(p);

                if (key == "text") {
                    if (!parse_json_string(p, word_text)) return;
                    has_text = true;
                } else if (key == "join") {
                    if (std::strncmp(p, "true", 4) == 0) {
                        join = true;
                        p += 4;
                    } else if (std::strncmp(p, "false", 5) == 0) {
                        join = false;
                        p += 5;
                    } else if (!skip_json_value(p)) {
                        return;
                    }
                } else {
                    if (!skip_json_value(p)) return;
                }

                skip_ws(p);
                if (*p == ',') {
                    ++p;
                    skip_ws(p);
                    continue;
                }
                break;
            }
        }
        if (*p != '}') return;
        ++p;

        if (has_text && !word_text.empty()) {
            if (!transcript.empty() && !join) {
                transcript.push_back(' ');
            }
            transcript.append(word_text);
        }

        skip_ws(p);
        if (*p == ',') {
            ++p;
            continue;
        }
        break;
    }
}

std::string json_escape(const std::string& s) {
    std::string out;
    out.reserve(s.size() + 8);
    out.push_back('"');
    for (unsigned char c : s) {
        switch (c) {
            case '"': out.append("\\\""); break;
            case '\\': out.append("\\\\"); break;
            case '\b': out.append("\\b"); break;
            case '\f': out.append("\\f"); break;
            case '\n': out.append("\\n"); break;
            case '\r': out.append("\\r"); break;
            case '\t': out.append("\\t"); break;
            default:
                if (c < 0x20) {
                    char buf[7];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out.append(buf);
                } else {
                    out.push_back(static_cast<char>(c));
                }
                break;
        }
    }
    out.push_back('"');
    return out;
}

jstring make_error(JNIEnv* env, const std::string& msg) {
    LOGE("%s", msg.c_str());
    std::string json = std::string("{\"ok\":false,\"error\":") + json_escape(msg) + "}";
    return env->NewStringUTF(json.c_str());
}

} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_typeassist_app_voice_TinyAsrNative_getModelLanguages(
        JNIEnv* env,
        jobject /* thiz */,
        jstring model_path_j,
        jstring vad_path_j) {
    if (!model_path_j || !vad_path_j) {
        return make_error(env, "Invalid arguments: modelPath and vadPath must be non-null");
    }
    const char* model_path = env->GetStringUTFChars(model_path_j, nullptr);
    const char* vad_path = env->GetStringUTFChars(vad_path_j, nullptr);
    if (!model_path || !vad_path) {
        if (vad_path) env->ReleaseStringUTFChars(vad_path_j, vad_path);
        if (model_path) env->ReleaseStringUTFChars(model_path_j, model_path);
        return make_error(env, "Failed to access JNI string memory");
    }

    char err[512] = {0};
    tinyasr_models* models = tinyasr_load_file(model_path, vad_path, err, sizeof(err));
    env->ReleaseStringUTFChars(vad_path_j, vad_path);
    env->ReleaseStringUTFChars(model_path_j, model_path);

    if (!models) {
        std::string msg = err[0] ? std::string("tinyasr_load_file failed: ") + err
                                 : "tinyasr_load_file failed with an unknown error";
        return make_error(env, msg);
    }

    uint32_t count = tinyasr_lang_count(models);
    std::string langs_json = "[";
    for (uint32_t i = 0; i < count; ++i) {
        const char* code = tinyasr_lang(models, i);
        if (!code || !code[0]) continue;
        if (langs_json.size() > 1) langs_json.push_back(',');
        langs_json.append(json_escape(code));
    }
    langs_json.push_back(']');
    tinyasr_free(models);

    std::string result = std::string("{\"ok\":true,\"languages\":") + langs_json + "}";
    return env->NewStringUTF(result.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_typeassist_app_voice_TinyAsrNative_transcribe(
        JNIEnv* env,
        jobject /* thiz */,
        jstring model_path_j,
        jstring vad_path_j,
        jstring para_path_j,
        jstring lang_j,
        jint threads_j,
        jfloatArray pcm_j) {
    if (!model_path_j || !vad_path_j || !lang_j || !pcm_j) {
        return make_error(env, "Invalid arguments: modelPath, vadPath, lang, and pcm must be non-null");
    }

    const jsize pcm_len = env->GetArrayLength(pcm_j);
    if (pcm_len <= 0) {
        return make_error(env, "Audio buffer is empty");
    }

    const char* model_path = env->GetStringUTFChars(model_path_j, nullptr);
    const char* vad_path = env->GetStringUTFChars(vad_path_j, nullptr);
    const char* lang = env->GetStringUTFChars(lang_j, nullptr);
    const char* para_path = para_path_j ? env->GetStringUTFChars(para_path_j, nullptr) : nullptr;
    jfloat* pcm_ptr = env->GetFloatArrayElements(pcm_j, nullptr);

    if (!model_path || !vad_path || !lang || !pcm_ptr || (para_path_j && !para_path)) {
        if (pcm_ptr) env->ReleaseFloatArrayElements(pcm_j, pcm_ptr, JNI_ABORT);
        if (para_path) env->ReleaseStringUTFChars(para_path_j, para_path);
        if (lang) env->ReleaseStringUTFChars(lang_j, lang);
        if (vad_path) env->ReleaseStringUTFChars(vad_path_j, vad_path);
        if (model_path) env->ReleaseStringUTFChars(model_path_j, model_path);
        return make_error(env, "Failed to access JNI string or PCM array memory");
    }

    if (!lang[0]) {
        env->ReleaseFloatArrayElements(pcm_j, pcm_ptr, JNI_ABORT);
        if (para_path) env->ReleaseStringUTFChars(para_path_j, para_path);
        env->ReleaseStringUTFChars(lang_j, lang);
        env->ReleaseStringUTFChars(vad_path_j, vad_path);
        env->ReleaseStringUTFChars(model_path_j, model_path);
        return make_error(env, "Language code must not be empty");
    }

    char err[512] = {0};
    const double load_t0 = monotonic_ms();
    tinyasr_models* models = tinyasr_load_file(model_path, vad_path, err, sizeof(err));
    const double load_ms = monotonic_ms() - load_t0;

    if (!models) {
        std::string msg = err[0] ? std::string("tinyasr_load_file failed: ") + err
                                 : "tinyasr_load_file failed with an unknown error";
        env->ReleaseFloatArrayElements(pcm_j, pcm_ptr, JNI_ABORT);
        if (para_path) env->ReleaseStringUTFChars(para_path_j, para_path);
        env->ReleaseStringUTFChars(lang_j, lang);
        env->ReleaseStringUTFChars(vad_path_j, vad_path);
        env->ReleaseStringUTFChars(model_path_j, model_path);
        return make_error(env, msg);
    }

    std::string cfg_err;
    if (!configure_models(models, threads_j, para_path, cfg_err)) {
        tinyasr_free(models);
        env->ReleaseFloatArrayElements(pcm_j, pcm_ptr, JNI_ABORT);
        if (para_path) env->ReleaseStringUTFChars(para_path_j, para_path);
        env->ReleaseStringUTFChars(lang_j, lang);
        env->ReleaseStringUTFChars(vad_path_j, vad_path);
        env->ReleaseStringUTFChars(model_path_j, model_path);
        return make_error(env, cfg_err);
    }

    const double decode_t0 = monotonic_ms();
    std::memset(err, 0, sizeof(err));
    tinyasr_file* file = tinyasr_file_new(models, lang, 0, err, sizeof(err));
    if (!file) {
        std::string msg = err[0] ? std::string("tinyasr_file_new failed: ") + err
                                 : "tinyasr_file_new failed with an unknown error";
        tinyasr_free(models);
        env->ReleaseFloatArrayElements(pcm_j, pcm_ptr, JNI_ABORT);
        if (para_path) env->ReleaseStringUTFChars(para_path_j, para_path);
        env->ReleaseStringUTFChars(lang_j, lang);
        env->ReleaseStringUTFChars(vad_path_j, vad_path);
        env->ReleaseStringUTFChars(model_path_j, model_path);
        return make_error(env, msg);
    }

    constexpr jsize kChunkSamples = 80000;
    std::string transcript;
    for (jsize off = 0; off < pcm_len; off += kChunkSamples) {
        const jsize n = std::min(kChunkSamples, pcm_len - off);
        tinyasr_file_push(file, pcm_ptr + off, static_cast<size_t>(n));
        while (const char* chunk_json = tinyasr_file_next(file)) {
            append_words_from_json(chunk_json, transcript);
        }
    }
    tinyasr_file_finish(file);
    while (const char* chunk_json = tinyasr_file_next(file)) {
        append_words_from_json(chunk_json, transcript);
    }
    const double decode_ms = monotonic_ms() - decode_t0;

    tinyasr_file_free(file);
    tinyasr_free(models);
    env->ReleaseFloatArrayElements(pcm_j, pcm_ptr, JNI_ABORT);
    if (para_path) env->ReleaseStringUTFChars(para_path_j, para_path);
    env->ReleaseStringUTFChars(lang_j, lang);
    env->ReleaseStringUTFChars(vad_path_j, vad_path);
    env->ReleaseStringUTFChars(model_path_j, model_path);

    char timing_buf[128];
    std::snprintf(timing_buf, sizeof(timing_buf), "\"loadMs\":%.2f,\"decodeMs\":%.2f", load_ms, decode_ms);
    std::string result = std::string("{\"ok\":true,") + timing_buf +
                         ",\"transcript\":" + json_escape(transcript) + "}";
    return env->NewStringUTF(result.c_str());
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_typeassist_app_voice_TinyAsrNative_sessionCreate(
        JNIEnv* env,
        jobject /* thiz */,
        jstring model_path_j,
        jstring vad_path_j,
        jstring para_path_j,
        jstring lang_j,
        jint threads_j) {
    if (!model_path_j || !vad_path_j || !lang_j) {
        throw_runtime(env, "Invalid arguments: modelPath, vadPath, and lang must be non-null");
        return 0;
    }

    const char* model_path = env->GetStringUTFChars(model_path_j, nullptr);
    const char* vad_path = env->GetStringUTFChars(vad_path_j, nullptr);
    const char* lang = env->GetStringUTFChars(lang_j, nullptr);
    const char* para_path = para_path_j ? env->GetStringUTFChars(para_path_j, nullptr) : nullptr;
    if (!model_path || !vad_path || !lang || (para_path_j && !para_path)) {
        if (para_path) env->ReleaseStringUTFChars(para_path_j, para_path);
        if (lang) env->ReleaseStringUTFChars(lang_j, lang);
        if (vad_path) env->ReleaseStringUTFChars(vad_path_j, vad_path);
        if (model_path) env->ReleaseStringUTFChars(model_path_j, model_path);
        throw_runtime(env, "Failed to access JNI string memory");
        return 0;
    }

    if (!lang[0]) {
        if (para_path) env->ReleaseStringUTFChars(para_path_j, para_path);
        env->ReleaseStringUTFChars(lang_j, lang);
        env->ReleaseStringUTFChars(vad_path_j, vad_path);
        env->ReleaseStringUTFChars(model_path_j, model_path);
        throw_runtime(env, "Language code must not be empty");
        return 0;
    }

    char err[512] = {0};
    tinyasr_models* models = tinyasr_load_file(model_path, vad_path, err, sizeof(err));
    env->ReleaseStringUTFChars(vad_path_j, vad_path);
    env->ReleaseStringUTFChars(model_path_j, model_path);

    if (!models) {
        std::string msg = err[0] ? std::string("tinyasr_load_file failed: ") + err
                                 : "tinyasr_load_file failed with an unknown error";
        if (para_path) env->ReleaseStringUTFChars(para_path_j, para_path);
        env->ReleaseStringUTFChars(lang_j, lang);
        throw_runtime(env, msg);
        return 0;
    }

    std::string cfg_err;
    if (!configure_models(models, threads_j, para_path, cfg_err)) {
        tinyasr_free(models);
        if (para_path) env->ReleaseStringUTFChars(para_path_j, para_path);
        env->ReleaseStringUTFChars(lang_j, lang);
        throw_runtime(env, cfg_err);
        return 0;
    }
    if (para_path) env->ReleaseStringUTFChars(para_path_j, para_path);

    std::memset(err, 0, sizeof(err));
    tinyasr_session* session = tinyasr_session_new(models, lang, monotonic_s, 0, 0, err, sizeof(err));
    env->ReleaseStringUTFChars(lang_j, lang);
    if (!session) {
        std::string msg = err[0] ? std::string("tinyasr_session_new failed: ") + err
                                 : "tinyasr_session_new failed with an unknown error";
        tinyasr_free(models);
        throw_runtime(env, msg);
        return 0;
    }

    auto* handle = new SessionHandle{models, session};
    return reinterpret_cast<jlong>(handle);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_typeassist_app_voice_TinyAsrNative_sessionPush(
        JNIEnv* env,
        jobject /* thiz */,
        jlong handle_ptr,
        jfloatArray pcm_j) {
    if (handle_ptr == 0 || !pcm_j) {
        throw_runtime(env, "Invalid session handle or null PCM buffer");
        return nullptr;
    }
    auto* handle = reinterpret_cast<SessionHandle*>(handle_ptr);
    if (!handle->session) {
        throw_runtime(env, "TinyASR session is not initialized");
        return nullptr;
    }

    const jsize n = env->GetArrayLength(pcm_j);
    if (n <= 0) {
        return env->NewStringUTF("[]");
    }

    jfloat* pcm_ptr = env->GetFloatArrayElements(pcm_j, nullptr);
    if (!pcm_ptr) {
        throw_runtime(env, "Failed to access PCM float array");
        return nullptr;
    }

    const char* events = tinyasr_session_push(handle->session, pcm_ptr, static_cast<size_t>(n));
    env->ReleaseFloatArrayElements(pcm_j, pcm_ptr, JNI_ABORT);
    return env->NewStringUTF(events ? events : "[]");
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_typeassist_app_voice_TinyAsrNative_sessionFinish(
        JNIEnv* env,
        jobject /* thiz */,
        jlong handle_ptr) {
    if (handle_ptr == 0) {
        return env->NewStringUTF("[]");
    }
    auto* handle = reinterpret_cast<SessionHandle*>(handle_ptr);
    const char* events = handle->session ? tinyasr_session_finish(handle->session) : nullptr;
    return env->NewStringUTF(events ? events : "[]");
}

extern "C" JNIEXPORT void JNICALL
Java_com_typeassist_app_voice_TinyAsrNative_sessionFree(
        JNIEnv* /* env */,
        jobject /* thiz */,
        jlong handle_ptr) {
    if (handle_ptr == 0) {
        return;
    }
    auto* handle = reinterpret_cast<SessionHandle*>(handle_ptr);
    if (handle->session) {
        tinyasr_session_free(handle->session);
        handle->session = nullptr;
    }
    if (handle->models) {
        tinyasr_free(handle->models);
        handle->models = nullptr;
    }
    delete handle;
}
