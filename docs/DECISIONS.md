# Design Decisions

Non-obvious choices, rationale, and trade-offs.

## 1. JNI threading model

- The native library is **not** thread-safe across calls into the same
  `Engine`/`Session`; we serialize all native calls.
- `processPrompt` (batched `llama_decode`) and `sampleNext`/`accept`
  (single-token decode) are **blocking native calls**. They are invoked from a
  Kotlin background coroutine (`Dispatchers.Default`), never from the main
  thread.
- Cancellation is cooperative: the Kotlin generation loop checks
  `session.cancelled` between every token (`nativeSessionCancelled`), and the
  C++ side registers an **abort callback** (`ggml_abort_callback`) that makes
  a long prompt decode abort early when `cancel()` is called from another
  thread. This gives worst-case latency of one token decode for cancellation.
- Sessions are per generation request. A session owns its own
  `llama_context`; the model is shared and owned by the `Engine`.

## 2. Memory heuristics

- Pre-load estimate = model file size (from the GGUF store) + KV cache
  estimate. KV bytes ≈ `n_ctx × n_layer × n_embd × 4` (2 bytes each for K and
  V in f16, 2 tensors per layer). This matches llama.cpp defaults
  (`type_k`/`type_v` = f16) and is a documented approximation.
- Refusal threshold: warn when estimate > 50% of available RAM; refuse when
  estimate > 90%. Values live in `RuntimeMonitor` and can be tuned via
  settings in M6.
- RSS is read from `/proc/self/statm` (VMS/RSS pages × page size); native PSS
  from `Debug.getMemoryInfo()` when available.

## 3. Chat template handling

- We always try the GGUF's `tokenizer.chat_template` first through
  `llama_chat_apply_template`. If the GGUF has no template, we fall back to
  ChatML (`<|im_start|>system...<|im_end|>`).
- `/_debug_render_only` support: `/api/chat` with `_debug_render_only=true`
  returns the rendered prompt instead of calling the model (matches upstream).
- Templates are applied in the engine layer so all callers (UI and API) get
  identical behavior.

## 4. Engine abstraction

- `InferenceEngine` / `LoadedEngine` / `GenerationSession` interfaces live in
  `:core:engine`. `NativeEngine` (JNI) is the only implementation today.
- `GeneratePipeline` (streaming loop, stop-string matching, num_predict,
  cancellation) is engine-agnostic and unit-tested against a fake session.
- Future engines implement the same interfaces; no UI/API changes needed.

## 5. Stop-string handling

- Stop strings are matched on the accumulated decoded text in Kotlin, not in
  C++. The pipeline buffers text until the longest stop string can no longer
  be satisfied, then flushes a safe prefix, so stop matches never split a
  token and emitted fragments stay ordered. (See `GeneratePipeline.kt`.)

## 6. Chat / KV-cache reuse

- Milestone 1 re-renders the full chat history each turn (correct, simple).
- Optimisation (decode only the delta, reuse KV) is planned for Milestone 2;
  the `GenerationSession` API already supports `clearMemory()` and
  `tokensDecoded`, which is what a delta-decode flow needs.

## 7. `copy` semantics

- `/api/copy` creates a new `name:tag` row referencing the same GGUF file
  (like a Docker tag). Deleting a model removes the file only when no other
  non-deleted model references it. This avoids duplicating multi-GB files.
- `delete` is a soft delete; files are pruned when the last reference goes.

## 8. Downloads

- Resumable via HTTP `Range`; we store a `.part` file plus the verified byte
  count in Room. On resume, if the server returns 200 (no range support) the
  partial file is truncated and the download restarts. sha256 is verified
  when a digest is known (catalog entries may carry `null` digests until we
  publish verified hashes).
- Download URLs are pinned to a small curated catalog of small GGUF models
  (0.5B–3B, Q4_K_M). `pull` of arbitrary names fails with a clean 404.

## 9. Context auto-reduction

- On load failure, the native engine halves `n_ctx` (down to 512) and retries,
  mirroring Ollama's scheduler behavior. The actual context is reported in
  `EngineInfo.actualContext`.
- If a *prompt* overflows even the created context (decode returns 1), the
  runtime surfaces a typed `ContextOverflow` error; a retry with a smaller
  `num_ctx` or truncated history is the caller's choice (documented in the
  API docs).

## 10. API server

- Ktor embedded CIO server, bound to `127.0.0.1` by default. LAN binding is a
  separate opt-in (Milestone 7) with generated bearer auth.
- NDJSON for `/api/*` streaming; SSE (`data: …`) for `/v1/*`.
- All request bodies are parsed with kotlinx.serialization; unknown fields are
  ignored, invalid types produce Ollama-shaped `{"error": ...}` responses.
  Bodies are capped at 16 MiB.
- Client disconnect cancels the serving coroutine, which propagates to the
  generation flow and calls `session.cancel()`.

## 11. Build / CI

- No local Android/NDK build on the 4 GB dev Windows PC; GitHub Actions is the
  build environment (`workflows/android.yml`). The wrapper JAR is intentionally
  not committed; CI installs Gradle 8.13 via `gradle/actions/setup-gradle`
  and runs `gradle` directly. `gradle/wrapper/` properties are provided for
  editors that regenerate the wrapper.
- Warnings-as-errors is enabled **only** for our own Kotlin code
  (`allWarningsAsErrors`), never for the native/llama.cpp build.
- NDK 27.2.12479018, CMake 3.22.1 pinned via `sdkmanager`.
- `llamaDotprod` (ARMv8.2 dotprod/i8mm) is OFF by default because it changes
  the minimum CPU requirement; see README.
