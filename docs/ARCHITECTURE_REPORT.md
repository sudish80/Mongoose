# Ollama Mobile — Architecture Report

Status: **Phase A (Milestones 1–5) in progress — Milestone 1 implemented.**

This report documents what we examined, what we reused, what we replaced, and the
Android-specific limits we chose to respect. It is a living document.

---

## 1. Reference investigation (Ollama, MIT)

We studied the Ollama codebase as the behavioral specification:

| Area | Ollama source | What we took from it |
|---|---|---|
| HTTP/JSON shapes | `api/types.go` | GenerateRequest/ChatRequest/Message/Options, ChatResponse/GenerateResponse/ProgressResponse, ListResponse/ProcessResponse/ModelDetails, error shape `{"error": "..."}`. We verified against the upstream file (see below). |
| Route table | `server/routes.go` | `/api/version`, `/api/tags`, `/api/ps`, `/api/show`, `/api/chat`, `/api/generate`, `/api/pull`, `/api/delete`, `/api/copy`, plus `/v1/*` OpenAI adapters. |
| Scheduler | `server/sched.go` | Single runner per loaded model, keep-alive expiry, evict-to-fit before loading, auto context reduction on load failure. |
| Downloads | `server/download.go` | Chunked, resumable via HTTP Range, sha256 verification, progress events. |
| Metadata | `fs/gguf` + `server/gguf_metadata.go` | GGUF header parsing and the `details` object (format, family, parameter_size, quantization_level, context_length). |
| Chat templates | Go templates | Not reused — see "Replace" below. |

### Verified upstream facts (checked 2025-06 against `ollama/ollama@main`)

- `Options` JSON fields: `num_keep`, `seed`, `num_predict`, `top_k`, `top_p`,
  `min_p`, `typical_p` (deprecated), `repeat_last_n`, `temperature`,
  `repeat_penalty`, `presence_penalty`, `frequency_penalty`, `stop`, plus runner
  options `num_ctx`, `num_batch`, `num_gpu`, `main_gpu`, `use_mmap`,
  `num_thread`, `draft_num_predict`.
- Defaults (from `DefaultOptions()`): temperature 0.8, top_k 40, top_p 0.9,
  repeat_last_n 64, repeat_penalty 1.0, presence/frequency 0.0,
  seed -1 (random), num_predict -1, num_batch 512, num_ctx 2048,
  num_thread 0 (runtime decides).
- `keep_alive` semantics: number (seconds, float), Go duration string
  (`"5m"`), negative = keep loaded forever, unset = default 5 minutes.
- NDJSON streaming response fields: `response`, `done`, `done_reason`,
  `context`, `total_duration`, `load_duration`, `prompt_eval_count`,
  `prompt_eval_duration`, `eval_count`, `eval_duration` (durations are
  nanosecond integers).

## 2. Architecture

```
┌─────────────────────────────── :app (Jetpack Compose UI) ───────────────────────────────┐
│  Debug screen · (M2: chat, M3: model mgmt, M7: server control) · licenses screen       │
└──────────────┬──────────────────────────────────────────────────────────┬──────────────┘
               │ talks only to RuntimeController (no direct engine/HTTP use)│
┌──────────────▼──────────────────────────────────────────────────────────▼──────────────┐
│ :core:runtime — RuntimeController, scheduler, keep-alive, generation pipeline, Gateway  │
│              (no UI, no HTTP dependencies)                                             │
└──┬──────────────┬──────────────┬──────────────┬──────────────┬──────────────┬──────────┘
   │              │              │              │              │              │
┌──▼───┐   ┌──────▼─────┐   ┌────▼───┐   ┌─────▼────┐   ┌─────▼─────┐   ┌────▼─────┐
│engine │   │  models    │   │  db    │   │ monitor   │   │   api    │   │ (future  │
│JNI + │   │ catalog,   │   │ Room   │   │ mem, sto,│   │ Ktor     │   │  custom  │
│cpp/   │   │ downloader,│   │ tables │   │ thermal, │   │ Ollama + │   │  engine) │
│llama. │   │ importer, │   │        │   │ tps     │   │ OpenAI    │   │          │
│cpp    │   │ GGUF meta │   │        │   │          │   │ routes    │   │          │
└───────┘   └───────────┘   └────────┘   └──────────┘   └──────────┘   └──────────┘
```

Rules:
- **UI and API both talk only to `RuntimeController`** (via the
  `RuntimeGateway` interface). The runtime has no UI or HTTP dependencies.
- Engine is an interface (`InferenceEngine`); llama.cpp is one implementation
  behind it. Adding a second backend requires no UI/API changes.

## 3. Reuse / adapt / replace

| Component | Ollama | Ollama Mobile |
|---|---|---|
| Inference process | llama.cpp `llama-server` subprocess | **llama.cpp in-process through JNI** (one native library, `engine_jni`) |
| Server | Go net/http | **Ktor (CIO engine)** inside the app process |
| Model storage | blobs + manifest layout | **Simple GGUF file store** (app-specific storage) + Room metadata |
| Versioning | digest-based manifests | `name:tag` strings (Ollama-compatible `/api/tags`), sha256 digest where available |
| Templates | Go `{{ .Prompt }}` templates | **Chat template embedded in the GGUF** (llama.cpp `llama_chat_apply_template`), ChatML fallback |
| GPU discovery | desktop GPUs/cgroups | **Android capability probe** (CPU only in Phase A; Vulkan experimental later) |
| Scheduler | Go goroutines | Kotlin coroutines + `Mutex`-serialized queue |

## 4. llama.cpp pin

- Submodule: `third_party/llama.cpp`
- **Pinned commit: `73e53dc834c0a2336cd104473af6897197b96277`** (2025-06-24, "opencl: ref count ... #14254").
- API snapshot verified against the pinned `include/llama.h`:
  - `llama_model_load_from_file`, `llama_init_from_model`
  - vocab-based `llama_tokenize` / `llama_token_to_piece`
  - `llama_chat_apply_template` (template string + chat messages)
  - unified sampler chain (`llama_sampler_chain_init` + `llama_sampler_*`)
  - `llama_memory_clear` (KV cache clear)
- Upgrading the pin requires re-verifying the JNI bridge against the new
  header; the bridge is isolated in `core/engine/src/main/cpp`. The Kotlin
  `InferenceEngine` interface should not change.

## 5. Licensing

- Ollama: MIT. llama.cpp: MIT. See `THIRD_PARTY_NOTICES.md` (also packaged in
  the app and shown on the in-app licenses screen). No code is copied from
  Ollama; it is used as a behavioral spec only.

## 6. Android limits (accepted)

- **ABI**: arm64-v8a only (NDK). x86_64 can be enabled with the
  `-PabiIncludeX86_64=true` Gradle property for emulator-only builds.
- **Memory**: no swap. KV cache size is estimated before load
  (≈ n_ctx × n_layer × n_embd × 4 bytes for f16 K+V); the runtime warns/refuses
  when the estimate exceeds a safe fraction of available RAM.
- **Background**: inference must run while the app is foregrounded or while a
  foreground service (declared with `FOREGROUND_SERVICE_DATA_SYNC`) is active.
- **Thermals**: no `PowerManager` thermal headroom below API 29 (minSdk 28) —
  the monitor degrades gracefully.
- **mmap**: supported; if the kernel/file system rejects it we retry with
  non-mmap loading.
- **CPU features**: NEON is always on. dotprod/i8mm builds are opt-in
  (`llamaDotprod=true`) because they require an ARMv8.2-a CPU.

## 7. Current status

- Milestone 1 (native inference): implemented — engine (JNI + C++), typed
  errors, streaming pipeline, cancellation, instrumented tests, debug screen.
  The C++ sources (`core/engine/src/main/cpp`) have been syntax-verified
  against the pinned llama.cpp headers; full object/link builds happen in CI
  (no local Android/NDK toolchain in the authoring environment).
- Milestones 2–8: scheduled. The Gradle multi-module skeleton, Room schema,
  model store/downloader/importer, monitor, API server (Ollama + OpenAI
  routes), CI and phone workflow are all in place; the remaining work is
  finishing and verifying each milestone on a physical device.
