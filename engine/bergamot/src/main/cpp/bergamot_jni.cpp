// StealthTranslate Bergamot JNI bridge.
//
// API surface and native model-loading recipe adapted from
// Ngoroth/offline-translator-android (Apache-2.0): parseOptionsFromFilePath ->
// getMemoryBundleFromConfig -> validateBinaryModel -> TranslationModel ->
// BlockingService::translateMultiple. Simplified for this project: exceptions
// are thrown on demand (no pre-allocated throwables), loads are incremental
// and gemm-precision comes from the generated YAML config (int8 models use
// int8shiftAll, alphas models int8shiftAlphaAll).
#include <jni.h>

#include <cerrno>
#include <map>
#include <memory>
#include <mutex>
#include <shared_mutex>
#include <string>
#include <system_error>
#include <vector>

#include <sys/stat.h>

#include "bergamot_contract.h"
#include "translator/byte_array_util.h"
#include "translator/service.h"

namespace mt = marian::bergamot;

namespace {

struct Owner {
    std::map<std::string, std::shared_ptr<mt::TranslationModel>> models;
    std::unique_ptr<mt::BlockingService> service;
    bool closed = false;

    void dispose() noexcept {
        service.reset();
        models.clear();
    }
    ~Owner() { dispose(); }
};

std::mutex g_mutex;

Owner& owner(jlong handle) {
    if (!handle) throw mozilla::Failure("closed");
    auto& value = *reinterpret_cast<Owner*>(handle);
    if (value.closed) throw mozilla::Failure("closed");
    return value;
}

void throwJava(JNIEnv* env, const char* code) {
    if (env->ExceptionCheck()) env->ExceptionClear();
    jclass cls = env->FindClass("com/stealthtranslate/engine/bergamot/BergamotNativeException");
    if (cls) {
        env->ThrowNew(cls, code);
        env->DeleteLocalRef(cls);
    } else {
        env->ExceptionClear();
    }
}

const char* failureCode() noexcept {
    try {
        throw;
    } catch (const mozilla::Failure& e) {
        return e.what();
    } catch (const std::bad_alloc&) {
        return "memory";
    } catch (const std::system_error& e) {
        return e.code() == std::errc::not_enough_memory ? "memory" : "runtime_load";
    } catch (const YAML::Exception&) {
        return "artifact_corrupt";
    } catch (...) {
        return "runtime_load";
    }
}

std::string bytesToString(JNIEnv* env, jbyteArray input, size_t maximum = 16384) {
    if (!input) throw mozilla::Failure("invalid_encoding");
    jsize size = env->GetArrayLength(input);
    if (static_cast<size_t>(size) > maximum) throw mozilla::Failure("input_limit");
    std::string result(static_cast<size_t>(size), '\0');
    env->GetByteArrayRegion(input, 0, size, reinterpret_cast<jbyte*>(result.data()));
    if (env->ExceptionCheck()) throw mozilla::Failure("memory");
    return result;
}

std::string element(JNIEnv* env, jobjectArray values, jsize index) {
    auto value = static_cast<jbyteArray>(env->GetObjectArrayElement(values, index));
    if (env->ExceptionCheck()) throw mozilla::Failure("memory");
    if (!value) throw mozilla::Failure("runtime_load");
    jsize size = env->GetArrayLength(value);
    std::string result(static_cast<size_t>(size), '\0');
    env->GetByteArrayRegion(value, 0, size, reinterpret_cast<jbyte*>(result.data()));
    env->DeleteLocalRef(value);
    if (env->ExceptionCheck()) throw mozilla::Failure("memory");
    mozilla::validateUtf8(result, "invalid_encoding", false);
    return result;
}

bool validRoute(std::string_view route) {
    // "<src>-<tgt>" with 2-3 letter lowercase codes, e.g. "en-es", "fil-en".
    auto dash = route.find('-');
    if (dash == std::string_view::npos || dash < 2 || dash > 3) return false;
    if (route.size() - dash - 1 < 2 || route.size() - dash - 1 > 3) return false;
    for (size_t i = 0; i < route.size(); ++i) {
        if (i == dash) continue;
        if (route[i] < 'a' || route[i] > 'z') return false;
    }
    return true;
}

void requireFile(const std::string& path, bool allowEmpty = false) {
    if (path.empty() || path[0] != '/') throw mozilla::Failure("artifact_corrupt");
    struct stat info{};
    if (stat(path.c_str(), &info)) {
        if (errno == ENOENT || errno == ENOTDIR) throw mozilla::Failure("model_missing");
        if (errno == ENOMEM) throw std::bad_alloc();
        throw mozilla::Failure("runtime_load");
    }
    if (!S_ISREG(info.st_mode) || (!allowEmpty && info.st_size <= 0)) {
        throw mozilla::Failure("artifact_corrupt");
    }
}

std::shared_ptr<mt::TranslationModel> loadModel(const std::string& path) {
    requireFile(path);
    auto options = mt::parseOptionsFromFilePath(path, false);
    auto models = options->get<std::vector<std::string>>("models");
    auto vocabs = options->get<std::vector<std::string>>("vocabs");
    auto shortlist = options->get<std::vector<std::string>>("shortlist");
    if (models.size() != 1 || vocabs.size() != 2 || shortlist.empty()) {
        throw mozilla::Failure("artifact_corrupt");
    }
    for (auto& file : models) requireFile(file);
    for (auto& file : vocabs) requireFile(file);
    requireFile(shortlist.front());
    requireFile(options->get<std::string>("ssplit-prefix-file", ""), true);
    // Fixed decoding policy; gemm-precision is taken from the generated YAML.
    options->set("beam-size", 1);
    options->set("normalize", 1.0f);
    options->set("word-penalty", 0.0f);
    options->set("max-length-factor", 2.0f);
    options->set("max-length-break", 128);
    options->set("mini-batch-words", 1024);
    options->set("workspace", 128);
    options->set("skip-cost", true);
    options->set("check-bytearray", true);
    auto memory = mt::getMemoryBundleFromConfig(options);
    for (auto& model : memory.models) {
        if (!mt::validateBinaryModel(model, model.size())) {
            throw mozilla::Failure("artifact_corrupt");
        }
    }
    auto model = std::make_shared<mt::TranslationModel>(options, std::move(memory), 1);
    model->initializeBackends();
    return model;
}

jbyteArray toBytes(JNIEnv* env, const std::string& value) {
    auto result = env->NewByteArray(static_cast<jsize>(value.size()));
    if (!result) throw std::bad_alloc();
    env->SetByteArrayRegion(result, 0, static_cast<jsize>(value.size()),
                            reinterpret_cast<const jbyte*>(value.data()));
    if (env->ExceptionCheck()) throw std::bad_alloc();
    return result;
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    // Must precede every fallible Marian operation, including logger creation.
    marian::setThrowExceptionOnAbort(true);
    return JNI_VERSION_1_6;
}

#define BERGAMOT_METHOD(name) \
    Java_com_stealthtranslate_engine_bergamot_BergamotNative_##name

extern "C" JNIEXPORT jlong JNICALL BERGAMOT_METHOD(nativeCreate)(JNIEnv* env, jobject) {
    try {
        return reinterpret_cast<jlong>(new Owner());
    } catch (...) {
        throwJava(env, failureCode());
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL BERGAMOT_METHOD(nativeLoad)(
    JNIEnv* env, jobject, jlong handle, jobjectArray routes, jobjectArray paths) {
    std::lock_guard<std::mutex> lock(g_mutex);
    Owner* state = nullptr;
    try {
        state = &owner(handle);
        if (!routes || !paths) throw mozilla::Failure("runtime_load");
        jsize count = env->GetArrayLength(routes);
        if (count < 1 || count > 64 || env->GetArrayLength(paths) != count) {
            throw mozilla::Failure("runtime_load");
        }
        if (!state->service) {
            mt::BlockingService::Config config;
            config.cacheSize = 0;
            state->service = std::make_unique<mt::BlockingService>(config);
        }
        for (jsize i = 0; i < count; ++i) {
            auto route = element(env, routes, i);
            if (!validRoute(route)) throw mozilla::Failure("runtime_load");
            if (state->models.count(route)) continue;  // idempotent
            auto model = loadModel(element(env, paths, i));
            state->models.emplace(std::move(route), std::move(model));
        }
    } catch (...) {
        const char* code = failureCode();
        if (state) state->dispose();
        throwJava(env, code);
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL BERGAMOT_METHOD(nativeTranslate)(
    JNIEnv* env, jobject, jlong handle, jbyteArray route, jbyteArray text) {
    std::lock_guard<std::mutex> lock(g_mutex);
    Owner* state = nullptr;
    try {
        state = &owner(handle);
        auto key = bytesToString(env, route, 32);
        auto model = state->models.find(key);
        if (!state->service || model == state->models.end()) {
            throw mozilla::Failure("model_missing");
        }
        auto input = bytesToString(env, text);
        mozilla::validateUtf8(input, "input_limit");
        std::vector<std::string> sources;
        sources.emplace_back(std::move(input));
        auto responses = state->service->translateMultiple(
            model->second, std::move(sources), {mt::ResponseOptions()});
        if (responses.size() != 1) throw mozilla::Failure("runtime_load");
        auto& response = responses.front();
        if (response.sentenceEos.empty() ||
            response.sentenceEos.size() != response.source.numSentences()) {
            throw mozilla::Failure("token_limit");
        }
        for (bool eos : response.sentenceEos) mozilla::requireEos(eos);
        mozilla::validateUtf8(response.target.text, "output_limit");
        return toBytes(env, response.target.text);
    } catch (...) {
        const char* code = failureCode();
        if (state) state->dispose();
        throwJava(env, code);
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL BERGAMOT_METHOD(nativeClose)(JNIEnv* env, jobject, jlong handle) {
    try {
        std::lock_guard<std::mutex> lock(g_mutex);
        auto* state = reinterpret_cast<Owner*>(handle);
        if (!state) return;
        state->closed = true;
        delete state;
    } catch (...) {
        throwJava(env, failureCode());
    }
}
