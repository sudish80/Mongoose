#include "engine.h"

#include <llama.h>

#include <cstdio>
#include <cstdlib>
#include <mutex>
#include <random>

namespace ollamobile {

namespace {

std::once_flag g_backend_init;

std::string get_meta_string(const llama_model* model, const char* key) {
    char buf[4096];
    int32_t n = llama_model_meta_val_str(model, key, buf, sizeof(buf));
    if (n < 0) return "";
    return std::string(buf, static_cast<size_t>(n));
}

int64_t get_meta_int(const llama_model* model, const char* key) {
    std::string v = get_meta_string(model, key);
    if (v.empty()) return -1;
    return strtoll(v.c_str(), nullptr, 10);
}

} // namespace

std::string json_escape(const std::string& in) {
    std::string out;
    out.reserve(in.size() + 8);
    for (unsigned char c : in) {
        if (c == '"') { out += "\\\""; }
        else if (c == '\\') { out += "\\\\"; }
        else if (c == '\n') { out += "\\n"; }
        else if (c == '\r') { out += "\\r"; }
        else if (c == '\t') { out += "\\t"; }
        else if (c < 0x20) {
            char buf[8];
            std::snprintf(buf, sizeof(buf), "\\u%04x", c);
            out += buf;
        } else {
            out += static_cast<char>(c);
        }
    }
    return out;
}

std::string quantization_name(int64_t ftype) {
    switch (ftype) {
        case 0: return "F32";
        case 1: return "F16";
        case 2: return "Q4_0";
        case 3: return "Q4_1";
        case 7: return "Q8_0";
        case 8: return "Q5_0";
        case 9: return "Q5_1";
        case 10: return "Q2_K";
        case 11: return "Q3_K_S";
        case 12: return "Q3_K_M";
        case 13: return "Q3_K_L";
        case 14: return "Q4_K_S";
        case 15: return "Q4_K_M";
        case 16: return "Q5_K_S";
        case 17: return "Q5_K_M";
        case 18: return "Q6_K";
        case 19: return "IQ2_XXS";
        case 20: return "IQ2_XS";
        case 21: return "Q2_K_S";
        case 22: return "IQ3_XS";
        case 23: return "IQ3_XXS";
        case 24: return "IQ1_S";
        case 25: return "IQ4_NL";
        case 26: return "IQ3_S";
        case 27: return "IQ3_M";
        case 28: return "IQ2_S";
        case 29: return "IQ2_M";
        case 30: return "IQ4_XS";
        case 31: return "IQ1_M";
        case 32: return "BF16";
        case 36: return "TQ1_0";
        case 37: return "TQ2_0";
        default: return "unknown(" + std::to_string(ftype) + ")";
    }
}

Engine::Engine(std::string path, EngineParams params)
    : path_(std::move(path)), params_(params) {}

Engine::~Engine() {
    unload();
}

const llama_vocab* Engine::vocab() const {
    return model_ ? llama_model_get_vocab(model_) : nullptr;
}

int32_t Engine::vocab_size() const {
    const llama_vocab* v = vocab();
    return v ? llama_vocab_n_tokens(v) : -1;
}

bool Engine::load(std::string& outError, ErrCode* outCode) {
    std::call_once(g_backend_init, [] { llama_backend_init(); });

    llama_model_params mparams = llama_model_default_params();
    mparams.use_mmap = params_.use_mmap;
    mparams.use_mlock = false;
    mparams.n_gpu_layers = 0;
    mparams.check_tensors = false;
    mparams.vocab_only = false;

    model_ = llama_model_load_from_file(path_.c_str(), mparams);
    if (!model_) {
        if (params_.use_mmap && !mmap_retried_) {
            // Fall back to non-mmap load (some file systems reject mmap).
            mmap_retried_ = true;
            mparams.use_mmap = false;
            model_ = llama_model_load_from_file(path_.c_str(), mparams);
            if (model_) {
                info_.mmap = false;
            }
        }
        if (!model_) {
            outError = "failed to load GGUF model";
            if (outCode) *outCode = ErrCode::MODEL_LOAD_FAILED;
            return false;
        }
    } else {
        info_.mmap = params_.use_mmap;
    }

    info_.architecture = get_meta_string(model_, "general.architecture");
    info_.name = get_meta_string(model_, "general.name");
    info_.n_layer = static_cast<int32_t>(get_meta_int(model_, (info_.architecture + ".block_count").c_str()));
    info_.n_embd = static_cast<int32_t>(get_meta_int(model_, (info_.architecture + ".embedding_length").c_str()));
    info_.n_head = static_cast<int32_t>(get_meta_int(model_, (info_.architecture + ".attention.head_count").c_str()));
    info_.n_ctx_train = static_cast<int32_t>(get_meta_int(model_, (info_.architecture + ".context_length").c_str()));
    if (info_.n_layer <= 0) info_.n_layer = llama_model_n_layer(model_);
    if (info_.n_embd <= 0) info_.n_embd = llama_model_n_embd(model_);
    if (info_.n_head <= 0) info_.n_head = llama_model_n_head(model_);
    if (info_.n_ctx_train <= 0) info_.n_ctx_train = llama_model_n_ctx_train(model_);
    info_.n_params = static_cast<int64_t>(llama_model_n_params(model_));
    info_.tensor_size = llama_model_size(model_);
    info_.file_size = info_.tensor_size; // updated by JNI with the real file size

    int64_t ftype = get_meta_int(model_, "general.file_type");
    info_.quantization = quantization_name(ftype);

    info_.has_template = llama_model_chat_template(model_, nullptr) != nullptr;

    // Probe context: validate (and if necessary auto-reduce) n_ctx before we
    // hand the model to sessions. The probe is freed immediately; sessions
    // allocate their own context at the validated size.
    int64_t ctxProbe = params_.n_ctx;
    while (ctxProbe >= kMinContext) {
        llama_context_params cparams = llama_context_default_params();
        cparams.n_ctx = static_cast<uint32_t>(ctxProbe);
        cparams.n_batch = static_cast<uint32_t>(params_.n_batch);
        cparams.n_ubatch = static_cast<uint32_t>(params_.n_ubatch);
        cparams.n_seq_max = 1;
        cparams.n_threads = params_.n_threads;
        cparams.n_threads_batch = params_.n_threads_batch;
        cparams.flash_attn = params_.flash_attn;
        cparams.no_perf = false;
        llama_context* probe = llama_init_from_model(model_, cparams);
        if (probe) {
            info_.actual_ctx = static_cast<int32_t>(llama_n_ctx(probe));
            llama_free(probe);
            return true;
        }
        ctxProbe /= 2;
    }

    outError = "failed to initialize context (even at minimum size)";
    if (outCode) *outCode = ErrCode::CONTEXT_INIT_FAILED;
    unload();
    return false;
}

void Engine::unload() {
    if (model_) {
        llama_model_free(model_);
        model_ = nullptr;
    }
}

std::vector<int32_t> Engine::tokenize(const std::string& text, bool add_special) const {
    const llama_vocab* v = vocab();
    if (!v) return {};
    int32_t n = llama_tokenize(v, text.data(), static_cast<int32_t>(text.size()),
                               nullptr, 0, add_special, /*parse_special=*/false);
    if (n < 0) n = -n;
    if (n <= 0) return {};
    std::vector<llama_token> toks(static_cast<size_t>(n));
    int32_t m = llama_tokenize(v, text.data(), static_cast<int32_t>(text.size()),
                               toks.data(), n, add_special, /*parse_special=*/false);
    if (m < 0) m = -m;
    toks.resize(static_cast<size_t>(m));
    return std::vector<int32_t>(toks.begin(), toks.end());
}

std::string Engine::detokenize(const std::vector<int32_t>& tokens, bool lstrip) const {
    const llama_vocab* v = vocab();
    if (!v) return "";
    std::string out;
    out.reserve(tokens.size() * 4);
    for (size_t i = 0; i < tokens.size(); i++) {
        char buf[16];
        int32_t lstrip_arg = (i == 0 && lstrip) ? 1 : 0;
        int32_t len = llama_token_to_piece(v, tokens[i], buf, sizeof(buf), lstrip_arg, /*special=*/false);
        if (len < 0) len = -len;
        if (len > 0) out.append(buf, static_cast<size_t>(len));
    }
    return out;
}

int32_t Engine::apply_chat_template(const std::string& tmpl,
                                    const std::vector<std::pair<std::string, std::string>>& chat,
                                    bool add_assistant,
                                    std::string& out) const {
    if (chat.empty()) return -1;
    std::vector<llama_chat_message> msgs;
    msgs.reserve(chat.size());
    for (const auto& [role, content] : chat) {
        msgs.push_back({role.c_str(), content.c_str()});
    }
    const char* t = tmpl.empty() ? llama_model_chat_template(model_, nullptr) : tmpl.c_str();
    if (!t) return -1;

    int32_t len = llama_chat_apply_template(t, msgs.data(), msgs.size(), add_assistant, nullptr, 0);
    if (len <= 0) return -1;
    out.assign(static_cast<size_t>(len), '\0');
    int32_t written = llama_chat_apply_template(t, msgs.data(), msgs.size(), add_assistant,
                                                out.data(), len);
    if (written < 0) return -1;
    out.resize(static_cast<size_t>(written));
    return written;
}

int32_t Engine::eos_token() const {
    const llama_vocab* v = vocab();
    return v ? llama_vocab_eos(v) : -1;
}

// ---------------------------------------------------------------------------
// Session
// ---------------------------------------------------------------------------

bool Session::abort_cb(void* data) {
    return static_cast<Session*>(data)->cancelled_.load();
}

llama_context* Session::create_context(int32_t n_ctx) {
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(n_ctx);
    cparams.n_batch = static_cast<uint32_t>(engine_.params_.n_batch);
    cparams.n_ubatch = static_cast<uint32_t>(engine_.params_.n_ubatch);
    cparams.n_seq_max = 1;
    cparams.n_threads = engine_.params_.n_threads;
    cparams.n_threads_batch = engine_.params_.n_threads_batch;
    cparams.flash_attn = engine_.params_.flash_attn;
    cparams.no_perf = false;
    cparams.abort_callback = &Session::abort_cb;
    cparams.abort_callback_data = this;
    return llama_init_from_model(engine_.model(), cparams);
}

Session::Session(Engine& engine, const SamplingParams& sampling)
    : engine_(engine), sampling_(sampling) {
    ctx_ = create_context(engine_.info_.actual_ctx > 0 ? engine_.info_.actual_ctx
                                                       : static_cast<int32_t>(engine_.params_.n_ctx));
    if (!ctx_) return;

    eos_ = engine_.eos_token();

    uint32_t seed;
    if (sampling_.seed != 0) {
        seed = static_cast<uint32_t>(sampling_.seed);
    } else {
        seed = std::random_device{}();
    }

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    chain_ = llama_sampler_chain_init(sparams);

    const int n_vocab = llama_vocab_n_tokens(engine_.vocab());
    if (sampling_.repeat_last_n != 0) {
        llama_sampler_chain_add(chain_, llama_sampler_init_penalties(
            sampling_.repeat_last_n, sampling_.repeat_penalty,
            sampling_.frequency_penalty, sampling_.presence_penalty));
    }
    if (sampling_.temperature <= 0.0f) {
        llama_sampler_chain_add(chain_, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(chain_, llama_sampler_init_temp(sampling_.temperature));
        if (sampling_.top_k > 0) {
            llama_sampler_chain_add(chain_, llama_sampler_init_top_k(sampling_.top_k));
        }
        if (sampling_.top_p < 1.0f) {
            llama_sampler_chain_add(chain_, llama_sampler_init_top_p(sampling_.top_p, 1));
        }
        if (sampling_.min_p > 0.0f) {
            llama_sampler_chain_add(chain_, llama_sampler_init_min_p(sampling_.min_p, 1));
        }
        llama_sampler_chain_add(chain_, llama_sampler_init_dist(seed));
    }
    (void)n_vocab;
}

Session::~Session() {
    if (chain_) {
        llama_sampler_free(chain_);
        chain_ = nullptr;
    }
    if (ctx_) {
        llama_free(ctx_);
        ctx_ = nullptr;
    }
}

void Session::clear_memory() {
    if (!ctx_) return;
    llama_memory_clear(llama_get_memory(ctx_), /*data=*/false);
    n_decoded_ = 0;
}

int32_t Session::process_prompt(const std::vector<int32_t>& tokens) {
    if (!ctx_) return static_cast<int32_t>(ErrCode::CONTEXT_INIT_FAILED);
    if (tokens.empty()) return 0;

    clear_memory();

    const int32_t ubatch = engine_.params_.n_ubatch;
    llama_batch batch = llama_batch_init(ubatch, /*embd=*/0, /*n_seq_max=*/1);

    int32_t i = 0;
    const int32_t n = static_cast<int32_t>(tokens.size());
    int32_t result = 0;
    while (i < n) {
        if (cancelled_.load()) {
            result = static_cast<int32_t>(ErrCode::CANCELLED);
            break;
        }
        const int32_t take = (n - i < ubatch) ? (n - i) : ubatch;
        batch.n_tokens = take;
        for (int32_t j = 0; j < take; j++) {
            batch.token[j] = tokens[static_cast<size_t>(i + j)];
            batch.pos[j] = static_cast<llama_pos>(n_decoded_ + j);
            batch.n_seq_id[j] = 1;
            batch.seq_id[j][0] = 0;
        }
        batch.logits[take - 1] = 1;

        const int64_t t0 = llama_time_us();
        const int32_t rc = llama_decode(ctx_, batch);
        const int64_t t1 = llama_time_us();

        prompt_eval_count_ += static_cast<uint64_t>(take);
        prompt_eval_duration_ns_ += static_cast<uint64_t>((t1 - t0) * 1000);
        n_decoded_ += static_cast<uint64_t>(take);

        if (rc == 1) {
            result = static_cast<int32_t>(ErrCode::DECODE_NO_SLOT);
            break;
        }
        if (rc < 0) {
            result = static_cast<int32_t>(ErrCode::DECODE_FAILED);
            break;
        }
        if (rc == 2) {
            // aborted via abort callback (cancelled_)
            result = static_cast<int32_t>(ErrCode::CANCELLED);
            break;
        }
        i += take;
    }

    llama_batch_free(batch);
    return result;
}

int32_t Session::sample_next() {
    if (!ctx_) return static_cast<int32_t>(ErrCode::CONTEXT_INIT_FAILED);
    if (cancelled_.load()) return static_cast<int32_t>(ErrCode::CANCELLED);

    const float* logits = llama_get_logits_ith(ctx_, -1);
    if (!logits) return static_cast<int32_t>(ErrCode::INTERNAL);

    const int n_vocab = llama_vocab_n_tokens(engine_.vocab());
    std::vector<llama_token_data> candidates(static_cast<size_t>(n_vocab));
    for (int i = 0; i < n_vocab; i++) {
        candidates[static_cast<size_t>(i)] = { i, logits[i], 0.0f };
    }

    llama_token_data_array cur_p = { candidates.data(), candidates.size(), -1, false };
    llama_sampler_apply(chain_, &cur_p);
    if (cur_p.selected < 0) return static_cast<int32_t>(ErrCode::INTERNAL);
    return cur_p.data[cur_p.selected].id;
}

int32_t Session::accept(int32_t token) {
    if (!ctx_) return static_cast<int32_t>(ErrCode::CONTEXT_INIT_FAILED);
    if (cancelled_.load()) return static_cast<int32_t>(ErrCode::CANCELLED);

    llama_sampler_accept(chain_, token);

    llama_batch batch = llama_batch_init(1, /*embd=*/0, /*n_seq_max=*/1);
    batch.n_tokens = 1;
    batch.token[0] = token;
    batch.pos[0] = static_cast<llama_pos>(n_decoded_);
    batch.n_seq_id[0] = 1;
    batch.seq_id[0][0] = 0;
    batch.logits[0] = 1;

    const int64_t t0 = llama_time_us();
    const int32_t rc = llama_decode(ctx_, batch);
    const int64_t t1 = llama_time_us();
    llama_batch_free(batch);

    eval_count_ += 1;
    eval_duration_ns_ += static_cast<uint64_t>((t1 - t0) * 1000);
    n_decoded_ += 1;

    if (rc == 1) return static_cast<int32_t>(ErrCode::DECODE_NO_SLOT);
    if (rc == 2) return static_cast<int32_t>(ErrCode::CANCELLED);
    if (rc < 0) return static_cast<int32_t>(ErrCode::DECODE_FAILED);
    return 0;
}

} // namespace ollamobile
