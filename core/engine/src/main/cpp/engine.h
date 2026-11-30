#pragma once

#include <atomic>
#include <cstdint>
#include <string>
#include <utility>
#include <vector>

struct llama_model;
struct llama_context;
struct llama_sampler;
struct llama_vocab;

namespace ollamobile {

// Negative int32_t return codes used by Session calls; 0 = success.
enum class ErrCode : int32_t {
    OK = 0,
    INVALID_PATH = 1,
    MODEL_LOAD_FAILED = 2,
    CONTEXT_INIT_FAILED = 3,
    DECODE_NO_SLOT = 4,
    DECODE_FAILED = 5,
    CANCELLED = 6,
    INVALID_BATCH = 7,
    NO_TEMPLATE = 8,
    INTERNAL = 9,
};

struct EngineParams {
    int64_t n_ctx = 2048;
    int32_t n_batch = 512;
    int32_t n_ubatch = 512;
    int32_t n_threads = 4;
    int32_t n_threads_batch = 4;
    bool use_mmap = true;
    bool flash_attn = false;
};

struct SamplingParams {
    float temperature = 0.8f;
    int32_t top_k = 40;
    float top_p = 0.9f;
    float min_p = 0.05f;
    float repeat_penalty = 1.0f;
    float presence_penalty = 0.0f;
    float frequency_penalty = 0.0f;
    int32_t repeat_last_n = 64;
    uint64_t seed = 0; // 0 -> random
};

struct EngineInfo {
    std::string name;
    std::string architecture;
    std::string quantization;
    uint64_t file_size = 0;
    uint64_t tensor_size = 0;
    int32_t n_ctx_train = 0;
    int32_t n_layer = 0;
    int32_t n_embd = 0;
    int32_t n_head = 0;
    int32_t actual_ctx = 0;
    int64_t n_params = 0;
    bool has_template = false;
    bool mmap = false;
    std::string backend = "llama.cpp-cpu";
};

class Session;

class Engine {
public:
    static constexpr int32_t kMinContext = 512;

    Engine(std::string path, EngineParams params);
    ~Engine();

    Engine(const Engine&) = delete;
    Engine& operator=(const Engine&) = delete;

    // Loads model; creates a probe context to validate/auto-reduce n_ctx.
    // Returns true on success; on failure sets outError/outCode.
    bool load(std::string& outError, ErrCode* outCode);

    const EngineInfo& info() const { return info_; }

    struct llama_model* model() const { return model_; }
    const struct llama_vocab* vocab() const;
    int32_t vocab_size() const;

    std::vector<int32_t> tokenize(const std::string& text, bool add_special) const;
    std::string detokenize(const std::vector<int32_t>& tokens, bool lstrip) const;
    // tmpl empty => use model default; returns -1 on failure.
    int32_t apply_chat_template(const std::string& tmpl,
                                const std::vector<std::pair<std::string, std::string>>& chat,
                                bool add_assistant,
                                std::string& out) const;
    int32_t eos_token() const;
    bool has_template() const { return info_.has_template; }

    void unload();

private:
    friend class Session;

    std::string path_;
    EngineParams params_;
    EngineInfo info_;
    struct llama_model* model_ = nullptr;
    bool mmap_retried_ = false;
};

class Session {
public:
    Session(Engine& engine, const SamplingParams& sampling);
    ~Session();

    Session(const Session&) = delete;
    Session& operator=(const Session&) = delete;

    bool is_alive() const { return ctx_ != nullptr; }

    // Decodes the whole prompt (batched) into a fresh memory state.
    // Returns 0 or a negative ErrCode.
    int32_t process_prompt(const std::vector<int32_t>& tokens);

    // Samples the next token from the current logits (no decode).
    // Returns token >= 0 or a negative ErrCode.
    int32_t sample_next();

    // Accepts the token into the sampler state and decodes it so the next
    // sample has fresh logits. Returns 0 or a negative ErrCode.
    int32_t accept(int32_t token);

    void cancel() { cancelled_.store(true); }
    bool cancelled() const { return cancelled_.load(); }
    void clear_memory();

    uint64_t tokens_decoded() const { return n_decoded_; }
    uint64_t eval_count() const { return eval_count_; }
    uint64_t prompt_eval_count() const { return prompt_eval_count_; }
    uint64_t eval_duration_ns() const { return eval_duration_ns_; }
    uint64_t prompt_eval_duration_ns() const { return prompt_eval_duration_ns_; }

private:
    struct llama_context* create_context(int32_t n_ctx);
    static bool abort_cb(void* data);

    Engine& engine_;
    SamplingParams sampling_;
    struct llama_context* ctx_ = nullptr;
    struct llama_sampler* chain_ = nullptr;
    std::atomic<bool> cancelled_{false};
    uint64_t n_decoded_ = 0;
    uint64_t eval_count_ = 0;
    uint64_t prompt_eval_count_ = 0;
    uint64_t eval_duration_ns_ = 0;
    uint64_t prompt_eval_duration_ns_ = 0;
    int32_t eos_ = -1;
};

// Returns the human-readable quantization string for a GGUF file_type value.
std::string quantization_name(int64_t ftype);

// Minimal JSON string escaper (used by the JNI info JSON builder).
std::string json_escape(const std::string& in);

} // namespace ollamobile
