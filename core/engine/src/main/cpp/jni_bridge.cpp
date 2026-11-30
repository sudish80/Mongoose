#include "engine.h"

#include <jni.h>

#include <cstdint>
#include <cstdio>
#include <string>
#include <vector>

#include <sys/stat.h>

namespace {

constexpr const char* kClass = "dev/ollamobile/core/engine/NativeBridge";
constexpr const char* kExceptionClass = "dev/ollamobile/core/engine/NativeBridgeException";

void throw_native(JNIEnv* env, int32_t code, const char* msg) {
    jclass cls = env->FindClass(kExceptionClass);
    if (!cls) return;
    jmethodID ctor = env->GetMethodID(cls, "<init>", "(ILjava/lang/String;)V");
    if (!ctor) return;
    jstring jmsg = env->NewStringUTF(msg ? msg : "native error");
    jobject ex = env->NewObject(cls, ctor, static_cast<jint>(code), jmsg);
    if (ex) env->Throw(static_cast<jthrowable>(ex));
}

inline ollamobile::Engine* as_engine(jlong h) {
    return reinterpret_cast<ollamobile::Engine*>(static_cast<uintptr_t>(h));
}

inline ollamobile::Session* as_session(jlong h) {
    return reinterpret_cast<ollamobile::Session*>(static_cast<uintptr_t>(h));
}

long long file_size_of(const char* path) {
    struct stat st{};
    if (stat(path, &st) == 0) return static_cast<long long>(st.st_size);
    return -1;
}

std::string build_info_json(const ollamobile::Engine& e) {
    const ollamobile::EngineInfo& i = e.info();
    std::string out = "{";
    out += "\"name\":\"" + ollamobile::json_escape(i.name) + "\",";
    out += "\"architecture\":\"" + ollamobile::json_escape(i.architecture) + "\",";
    out += "\"quantization\":\"" + ollamobile::json_escape(i.quantization) + "\",";
    out += "\"fileSize\":" + std::to_string(i.file_size) + ",";
    out += "\"tensorSize\":" + std::to_string(i.tensor_size) + ",";
    out += "\"nCtxTrain\":" + std::to_string(i.n_ctx_train) + ",";
    out += "\"nLayer\":" + std::to_string(i.n_layer) + ",";
    out += "\"nEmbd\":" + std::to_string(i.n_embd) + ",";
    out += "\"nHead\":" + std::to_string(i.n_head) + ",";
    out += "\"actualCtx\":" + std::to_string(i.actual_ctx) + ",";
    out += "\"nParams\":" + std::to_string(i.n_params) + ",";
    out += "\"hasTemplate\":" + std::string(i.has_template ? "true" : "false") + ",";
    out += "\"mmap\":" + std::string(i.mmap ? "true" : "false") + ",";
    out += "\"backend\":\"" + ollamobile::json_escape(i.backend) + "\"";
    out += "}";
    return out;
}

// --- nativeCreate -----------------------------------------------------------

jlong JNICALL nativeCreate(JNIEnv* env, jclass, jstring jpath,
                           jlong nCtx, jint nBatch, jint nUbatch,
                           jint nThreads, jint nThreadsBatch,
                           jboolean useMmap, jboolean flashAttn) {
    if (!jpath) {
        throw_native(env, static_cast<int32_t>(ollamobile::ErrCode::INVALID_PATH), "path is null");
        return 0;
    }
    const char* path = env->GetStringUTFChars(jpath, nullptr);
    if (!path) return 0;

    ollamobile::EngineParams p;
    p.n_ctx = nCtx > 0 ? nCtx : 2048;
    p.n_batch = nBatch > 0 ? nBatch : 512;
    p.n_ubatch = nUbatch > 0 ? nUbatch : p.n_batch;
    p.n_threads = nThreads > 0 ? nThreads : 4;
    p.n_threads_batch = nThreadsBatch > 0 ? nThreadsBatch : p.n_threads;
    p.use_mmap = useMmap == JNI_TRUE;
    p.flash_attn = flashAttn == JNI_TRUE;

    auto* engine = new ollamobile::Engine(path, p);
    env->ReleaseStringUTFChars(jpath, path);

    std::string err;
    ollamobile::ErrCode code = ollamobile::ErrCode::OK;
    if (!engine->load(err, &code)) {
        delete engine;
        throw_native(env, static_cast<int32_t>(code), err.c_str());
        return 0;
    }
    return static_cast<jlong>(reinterpret_cast<uintptr_t>(engine));
}

// --- nativeFree ------------------------------------------------------------

void JNICALL nativeFree(JNIEnv*, jclass, jlong handle) {
    delete as_engine(handle);
}

// --- nativeInfoJson --------------------------------------------------------

jstring JNICALL nativeInfoJson(JNIEnv* env, jclass, jlong handle) {
    ollamobile::Engine* e = as_engine(handle);
    if (!e) {
        throw_native(env, static_cast<int32_t>(ollamobile::ErrCode::INTERNAL), "engine not loaded");
        return nullptr;
    }
    return env->NewStringUTF(build_info_json(*e).c_str());
}

// --- nativeTokenize --------------------------------------------------------

jintArray JNICALL nativeTokenize(JNIEnv* env, jclass, jlong handle,
                                 jstring jtext, jboolean addSpecial) {
    ollamobile::Engine* e = as_engine(handle);
    if (!e) {
        throw_native(env, static_cast<int32_t>(ollamobile::ErrCode::INTERNAL), "engine not loaded");
        return nullptr;
    }
    const char* text = env->GetStringUTFChars(jtext, nullptr);
    if (!text) return nullptr;
    std::vector<int32_t> toks = e->tokenize(text, addSpecial == JNI_TRUE);
    env->ReleaseStringUTFChars(jtext, text);

    jintArray out = env->NewIntArray(static_cast<jsize>(toks.size()));
    if (!out) return nullptr;
    env->SetIntArrayRegion(out, 0, static_cast<jsize>(toks.size()),
                           reinterpret_cast<const jint*>(toks.data()));
    return out;
}

// --- nativeDetokenize ------------------------------------------------------

jstring JNICALL nativeDetokenize(JNIEnv* env, jclass, jlong handle,
                                 jintArray jtokens, jboolean lstrip) {
    ollamobile::Engine* e = as_engine(handle);
    if (!e) {
        throw_native(env, static_cast<int32_t>(ollamobile::ErrCode::INTERNAL), "engine not loaded");
        return nullptr;
    }
    jsize n = env->GetArrayLength(jtokens);
    std::vector<int32_t> toks(static_cast<size_t>(n));
    env->GetIntArrayRegion(jtokens, 0, n, reinterpret_cast<jint*>(toks.data()));
    return env->NewStringUTF(e->detokenize(toks, lstrip == JNI_TRUE).c_str());
}

// --- nativeApplyChatTemplate ------------------------------------------------

jstring JNICALL nativeApplyChatTemplate(JNIEnv* env, jclass, jlong handle,
                                        jobjectArray jroles, jobjectArray jcontents,
                                        jboolean addAssistant) {
    ollamobile::Engine* e = as_engine(handle);
    if (!e) {
        throw_native(env, static_cast<int32_t>(ollamobile::ErrCode::INTERNAL), "engine not loaded");
        return nullptr;
    }
    jsize n = env->GetArrayLength(jroles);
    jsize n2 = env->GetArrayLength(jcontents);
    if (n != n2 || n < 0) {
        throw_native(env, static_cast<int32_t>(ollamobile::ErrCode::INVALID_BATCH), "message arrays differ in length");
        return nullptr;
    }
    std::vector<std::pair<std::string, std::string>> chat;
    chat.reserve(static_cast<size_t>(n));
    for (jsize i = 0; i < n; i++) {
        jstring r = static_cast<jstring>(env->GetObjectArrayElement(jroles, i));
        jstring c = static_cast<jstring>(env->GetObjectArrayElement(jcontents, i));
        const char* rs = r ? env->GetStringUTFChars(r, nullptr) : "";
        const char* cs = c ? env->GetStringUTFChars(c, nullptr) : "";
        chat.emplace_back(rs ? rs : "", cs ? cs : "");
        if (r) env->ReleaseStringUTFChars(r, rs);
        if (c) env->ReleaseStringUTFChars(c, cs);
    }
    std::string rendered;
    int32_t rc = e->apply_chat_template("", chat, addAssistant == JNI_TRUE, rendered);
    if (rc < 0) {
        throw_native(env, static_cast<int32_t>(ollamobile::ErrCode::NO_TEMPLATE),
                     "model has no chat template (use ChatML fallback)");
        return nullptr;
    }
    return env->NewStringUTF(rendered.c_str());
}

// --- Session ----------------------------------------------------------------

jlong JNICALL nativeSessionCreate(JNIEnv* env, jclass, jlong handle,
                                  jfloat temperature, jint topK,
                                  jfloat topP, jfloat minP,
                                  jfloat repeatPenalty, jfloat presencePenalty,
                                  jfloat frequencyPenalty, jint repeatLastN,
                                  jlong seed) {
    ollamobile::Engine* e = as_engine(handle);
    if (!e) {
        throw_native(env, static_cast<int32_t>(ollamobile::ErrCode::INTERNAL), "engine not loaded");
        return 0;
    }
    ollamobile::SamplingParams s;
    s.temperature = temperature;
    s.top_k = topK;
    s.top_p = topP;
    s.min_p = minP;
    s.repeat_penalty = repeatPenalty;
    s.presence_penalty = presencePenalty;
    s.frequency_penalty = frequencyPenalty;
    s.repeat_last_n = repeatLastN;
    s.seed = static_cast<uint64_t>(seed);

    auto* session = new ollamobile::Session(*e, s);
    if (!session->is_alive()) {
        delete session;
        throw_native(env, static_cast<int32_t>(ollamobile::ErrCode::CONTEXT_INIT_FAILED),
                     "failed to initialize context for session");
        return 0;
    }
    return static_cast<jlong>(reinterpret_cast<uintptr_t>(session));
}

void JNICALL nativeSessionFree(JNIEnv*, jclass, jlong handle) {
    delete as_session(handle);
}

jint JNICALL nativeSessionProcessPrompt(JNIEnv* env, jclass, jlong handle, jintArray jtokens) {
    ollamobile::Session* s = as_session(handle);
    if (!s) return static_cast<jint>(ollamobile::ErrCode::INTERNAL);
    jsize n = env->GetArrayLength(jtokens);
    std::vector<int32_t> toks(static_cast<size_t>(n));
    env->GetIntArrayRegion(jtokens, 0, n, reinterpret_cast<jint*>(toks.data()));
    return static_cast<jint>(s->process_prompt(toks));
}

jint JNICALL nativeSessionSampleNext(JNIEnv*, jclass, jlong handle) {
    ollamobile::Session* s = as_session(handle);
    if (!s) return static_cast<jint>(ollamobile::ErrCode::INTERNAL);
    return static_cast<jint>(s->sample_next());
}

jint JNICALL nativeSessionAccept(JNIEnv*, jclass, jlong handle, jint token) {
    ollamobile::Session* s = as_session(handle);
    if (!s) return static_cast<jint>(ollamobile::ErrCode::INTERNAL);
    return static_cast<jint>(s->accept(static_cast<int32_t>(token)));
}

void JNICALL nativeSessionCancel(JNIEnv*, jclass, jlong handle) {
    if (ollamobile::Session* s = as_session(handle)) s->cancel();
}

jboolean JNICALL nativeSessionCancelled(JNIEnv*, jclass, jlong handle) {
    ollamobile::Session* s = as_session(handle);
    return s && s->cancelled() ? JNI_TRUE : JNI_FALSE;
}

void JNICALL nativeSessionClearMemory(JNIEnv*, jclass, jlong handle) {
    if (ollamobile::Session* s = as_session(handle)) s->clear_memory();
}

jlong JNICALL nativeSessionTokensDecoded(JNIEnv*, jclass, jlong handle) {
    ollamobile::Session* s = as_session(handle);
    return s ? static_cast<jlong>(s->tokens_decoded()) : 0;
}

jlong JNICALL nativeSessionEvalCount(JNIEnv*, jclass, jlong handle) {
    ollamobile::Session* s = as_session(handle);
    return s ? static_cast<jlong>(s->eval_count()) : 0;
}

jlong JNICALL nativeSessionPromptEvalCount(JNIEnv*, jclass, jlong handle) {
    ollamobile::Session* s = as_session(handle);
    return s ? static_cast<jlong>(s->prompt_eval_count()) : 0;
}

jlong JNICALL nativeSessionEvalDurationNs(JNIEnv*, jclass, jlong handle) {
    ollamobile::Session* s = as_session(handle);
    return s ? static_cast<jlong>(s->eval_duration_ns()) : 0;
}

jlong JNICALL nativeSessionPromptEvalDurationNs(JNIEnv*, jclass, jlong handle) {
    ollamobile::Session* s = as_session(handle);
    return s ? static_cast<jlong>(s->prompt_eval_duration_ns()) : 0;
}

jint JNICALL nativeEosToken(JNIEnv*, jclass, jlong handle) {
    ollamobile::Engine* e = as_engine(handle);
    return e ? static_cast<jint>(e->eos_token()) : -1;
}

jint JNICALL nativeVocabSize(JNIEnv*, jclass, jlong handle) {
    ollamobile::Engine* e = as_engine(handle);
    return e ? static_cast<jint>(e->vocab_size()) : -1;
}

// --- registration -----------------------------------------------------------

const JNINativeMethod kMethods[] = {
    {"nativeCreate", "(Ljava/lang/String;JIIIIZZ)J", (void*)&nativeCreate},
    {"nativeFree", "(J)V", (void*)&nativeFree},
    {"nativeInfoJson", "(J)Ljava/lang/String;", (void*)&nativeInfoJson},
    {"nativeTokenize", "(JLjava/lang/String;Z)[I", (void*)&nativeTokenize},
    {"nativeDetokenize", "(J[IZ)Ljava/lang/String;", (void*)&nativeDetokenize},
    {"nativeApplyChatTemplate", "(J[Ljava/lang/String;[Ljava/lang/String;Z)Ljava/lang/String;", (void*)&nativeApplyChatTemplate},
    {"nativeSessionCreate", "(JFIFFFFFIJ)J", (void*)&nativeSessionCreate},
    {"nativeSessionFree", "(J)V", (void*)&nativeSessionFree},
    {"nativeSessionProcessPrompt", "(J[I)I", (void*)&nativeSessionProcessPrompt},
    {"nativeSessionSampleNext", "(J)I", (void*)&nativeSessionSampleNext},
    {"nativeSessionAccept", "(JI)I", (void*)&nativeSessionAccept},
    {"nativeSessionCancel", "(J)V", (void*)&nativeSessionCancel},
    {"nativeSessionCancelled", "(J)Z", (void*)&nativeSessionCancelled},
    {"nativeSessionClearMemory", "(J)V", (void*)&nativeSessionClearMemory},
    {"nativeSessionTokensDecoded", "(J)J", (void*)&nativeSessionTokensDecoded},
    {"nativeSessionEvalCount", "(J)J", (void*)&nativeSessionEvalCount},
    {"nativeSessionPromptEvalCount", "(J)J", (void*)&nativeSessionPromptEvalCount},
    {"nativeSessionEvalDurationNs", "(J)J", (void*)&nativeSessionEvalDurationNs},
    {"nativeSessionPromptEvalDurationNs", "(J)J", (void*)&nativeSessionPromptEvalDurationNs},
    {"nativeEosToken", "(J)I", (void*)&nativeEosToken},
    {"nativeVocabSize", "(J)I", (void*)&nativeVocabSize},
};

} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
        return JNI_ERR;
    }
    jclass cls = env->FindClass(kClass);
    if (!cls) return JNI_ERR;
    if (env->RegisterNatives(cls, kMethods, sizeof(kMethods) / sizeof(kMethods[0])) != 0) {
        return JNI_ERR;
    }
    return JNI_VERSION_1_6;
}
