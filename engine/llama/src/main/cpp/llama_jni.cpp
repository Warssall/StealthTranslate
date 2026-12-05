// StealthTranslate llama.cpp JNI bridge (built from llama.cpp @ v1.1.1).
// Single-shot local LLM inference: load GGUF -> format chat prompt ->
// generate translation -> return UTF-8. Cancellation is cooperative: the
// generator checks an atomic flag between tokens.

#include <jni.h>

#include <atomic>
#include <cstdint>
#include <mutex>
#include <string>
#include <unistd.h>
#include <vector>

#include <android/log.h>
#include <sys/stat.h>

#include "common.h"
#include "chat.h"
#include "sampling.h"
#include "llama.h"

#define LOG_TAG "stealth-llama"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr const char *EXC = "com/stealthtranslate/engine/llama/LlamaNativeException";
constexpr int32_t BATCH_SIZE = 512;

struct Owner {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    common_sampler *sampler = nullptr;  // created per generation
    common_chat_templates_ptr templates;
    std::atomic<bool> cancel{false};
    std::atomic<bool> busy{false};
    int32_t n_ctx = 4096;
    int32_t n_threads = 2;

    ~Owner() {
        if (sampler) common_sampler_free(sampler);
        templates.reset();
        if (ctx) llama_free(ctx);
        if (model) llama_model_free(model);
    }
};

std::mutex g_api_mutex;          // serializes load/unload/backend lifecycle
std::atomic<bool> g_backend_up{false};

void throw_code(JNIEnv *env, const char *code) {
    env->ThrowNew(env->FindClass(EXC), code);
}

Owner *as_owner(jlong h) { return reinterpret_cast<Owner *>(h); }

std::string jbytes_to_string(JNIEnv *env, jbyteArray arr) {
    if (!arr) return {};
    jsize n = env->GetArrayLength(arr);
    std::string out(static_cast<size_t>(n), '\0');
    env->GetByteArrayRegion(arr, 0, n, reinterpret_cast<jbyte *>(&out[0]));
    return out;
}

void ensure_backend() {
    std::lock_guard<std::mutex> lock(g_api_mutex);
    if (!g_backend_up.load()) {
        llama_backend_init();
        g_backend_up.store(true);
    }
}

}  // namespace

extern "C" JNIEXPORT void JNICALL
Java_com_stealthtranslate_engine_llama_LlamaNative_nativeInit(JNIEnv *, jclass) {
    ensure_backend();
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_stealthtranslate_engine_llama_LlamaNative_nativeLoad(
    JNIEnv *env, jclass,
    jstring modelPath,
    jint nCtx,
    jint nThreads,
    jint nGpuLayers) {
    ensure_backend();
    const char *path_chars = env->GetStringUTFChars(modelPath, nullptr);
    if (!path_chars) {
        throw_code(env, "invalid_input");
        return 0;
    }
    std::string path(path_chars);
    env->ReleaseStringUTFChars(modelPath, path_chars);

    struct stat st{};
    if (stat(path.c_str(), &st) != 0 || st.st_size <= 0) {
        throw_code(env, "model_missing");
        return 0;
    }

    auto *owner = new Owner();
    owner->n_ctx = nCtx > 0 ? nCtx : 4096;
    owner->n_threads = nThreads > 0 ? nThreads : 2;

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = nGpuLayers;
    owner->model = llama_model_load_from_file(path.c_str(), mparams);
    if (!owner->model) {
        LOGE("llama_model_load_from_file failed for %s", path.c_str());
        delete owner;
        throw_code(env, "load_failed");
        return 0;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(owner->n_ctx);
    cparams.n_batch = BATCH_SIZE;
    cparams.n_ubatch = BATCH_SIZE;
    cparams.n_threads = owner->n_threads;
    cparams.n_threads_batch = owner->n_threads;
    owner->ctx = llama_init_from_model(owner->model, cparams);
    if (!owner->ctx) {
        delete owner;
        throw_code(env, "context_failed");
        return 0;
    }

    owner->templates = common_chat_templates_init(owner->model, "");
    return reinterpret_cast<jlong>(owner);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_stealthtranslate_engine_llama_LlamaNative_nativeTranslate(
    JNIEnv *env, jclass,
    jlong handle,
    jstring systemStr,
    jstring userStr,
    jint maxTokens,
    jdouble temperature) {
    Owner *o = as_owner(handle);
    if (!o || !o->ctx) {
        throw_code(env, "not_loaded");
        return nullptr;
    }
    bool expected = false;
    if (!o->busy.compare_exchange_strong(expected, true)) {
        throw_code(env, "busy");
        return nullptr;
    }
    struct BusyGuard {
        Owner *o;
        ~BusyGuard() { o->busy.store(false); }
    } guard{o};
    o->cancel.store(false);

    const char *sys_chars = env->GetStringUTFChars(systemStr, nullptr);
    const char *usr_chars = env->GetStringUTFChars(userStr, nullptr);
    if (!sys_chars || !usr_chars) {
        if (sys_chars) env->ReleaseStringUTFChars(systemStr, sys_chars);
        if (usr_chars) env->ReleaseStringUTFChars(userStr, usr_chars);
        throw_code(env, "invalid_input");
        return nullptr;
    }
    const std::string system_text(sys_chars);
    const std::string user_text(usr_chars);
    env->ReleaseStringUTFChars(systemStr, sys_chars);
    env->ReleaseStringUTFChars(userStr, usr_chars);

    // --- prompt formatting ------------------------------------------------
    std::string prompt;
    if (o->templates && common_chat_templates_was_explicit(o->templates.get())) {
        common_chat_msg sys_msg;
        sys_msg.role = "system";
        sys_msg.content = system_text;
        common_chat_msg usr_msg;
        usr_msg.role = "user";
        usr_msg.content = user_text;
        std::vector<common_chat_msg> past{sys_msg};
        prompt = common_chat_format_single(o->templates.get(), past, usr_msg, /*add_ass=*/true,
                                           /*use_jinja=*/true);
    } else {
        prompt = "System: " + system_text + "\nUser: " + user_text + "\nAssistant:";
    }

    // --- tokenize (front-trim if the prompt exceeds the context) ---------
    const int32_t reserve = std::max(64, static_cast<int32_t>(maxTokens));
    std::vector<llama_token> tokens =
        common_tokenize(o->ctx, prompt, /*add_bos=*/true, /*special=*/true);
    const int32_t limit = o->n_ctx - reserve - 8;
    if (limit > 0 && static_cast<int32_t>(tokens.size()) > limit) {
        tokens.erase(tokens.begin(), tokens.begin() + (static_cast<int32_t>(tokens.size()) - limit));
    }
    if (tokens.size() < 2) {
        throw_code(env, "invalid_input");
        return nullptr;
    }

    // --- decode the prompt ------------------------------------------------
    common_batch batch(o->ctx);
    batch.clear();
    int32_t pos = 0;
    for (size_t i = 0; i < tokens.size(); ++i) {
        batch.add(tokens[i], pos++, 0, i + 1 == tokens.size());
        if (batch.size() == BATCH_SIZE || i + 1 == tokens.size()) {
            if (llama_process(o->ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
                throw_code(env, "decode_failed");
                return nullptr;
            }
            batch.clear();
        }
    }

    // --- sampler ----------------------------------------------------------
    common_params_sampling sp;
    sp.seed = 42;
    sp.temp = static_cast<float>(temperature);
    sp.top_k = sp.temp > 0.0f ? 40 : 0;
    sp.top_p = 0.95f;
    sp.min_p = 0.0f;
    common_sampler *sampler = common_sampler_init(o->model, sp);
    if (!sampler) {
        throw_code(env, "decode_failed");
        return nullptr;
    }

    // --- generation loop --------------------------------------------------
    const llama_vocab *vocab = llama_model_get_vocab(o->model);
    std::string out;
    const int32_t hard_char_limit = static_cast<int32_t>(maxTokens) * 8 + 256;
    int32_t produced = 0;
    bool failed = false;
    const char *fail_code = "decode_failed";

    while (produced < maxTokens) {
        if (o->cancel.load()) { fail_code = "cancelled"; failed = true; break; }

        const llama_token tok = common_sampler_sample(sampler, o->ctx, -1);
        common_sampler_accept(sampler, tok, true);

        if (llama_vocab_is_eog(vocab, tok)) break;

        out += common_token_to_piece(o->ctx, tok, /*lstrip=*/false, /*rstrip=*/false);
        produced++;

        if (static_cast<int32_t>(out.size()) > hard_char_limit) break;

        // Stop at role markers leaked by imperfect templates.
        for (const char *marker : {"\nUser:", "\nAssistant:", "\nSystem:"}) {
            size_t at = out.find(marker);
            if (at != std::string::npos) {
                out.erase(at);
                produced = maxTokens;  // force exit after cleanup
                break;
            }
        }
        if (produced >= maxTokens) break;

        batch.clear();
        batch.add(tok, pos++, 0, true);
        if (llama_process(o->ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            fail_code = "decode_failed";
            failed = true;
            break;
        }
    }

    common_sampler_free(sampler);

    if (failed) {
        if (o->cancel.load() && std::string(fail_code) == "cancelled") {
            // Clear the context for the next request; report cancellation.
            llama_memory_clear(llama_get_memory(o->ctx), false);
            throw_code(env, "cancelled");
            return nullptr;
        }
        throw_code(env, fail_code);
        return nullptr;
    }

    llama_memory_clear(llama_get_memory(o->ctx), false);
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_stealthtranslate_engine_llama_LlamaNative_nativeCancel(JNIEnv *, jclass, jlong handle) {
    Owner *o = as_owner(handle);
    if (o) o->cancel.store(true);
}

extern "C" JNIEXPORT void JNICALL
Java_com_stealthtranslate_engine_llama_LlamaNative_nativeUnload(JNIEnv *, jclass, jlong handle) {
    Owner *o = as_owner(handle);
    if (!o) return;
    // Wait briefly if a generation is in flight; cancellation was requested.
    for (int i = 0; i < 200 && o->busy.load(); ++i) {
        o->cancel.store(true);
        usleep(10 * 1000);
    }
    delete o;
}

extern "C" JNIEXPORT void JNICALL
Java_com_stealthtranslate_engine_llama_LlamaNative_nativeShutdown(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(g_api_mutex);
    if (g_backend_up.load()) {
        llama_backend_free();
        g_backend_up.store(false);
    }
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    // llama_backend_init is deferred to nativeLoad to keep unload/load cycles
    // cheap; nothing else to do here.
    (void)vm;
    return JNI_VERSION_1_6;
}
