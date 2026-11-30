# Mongoose

<p align="center">
  <img src="docs/assets/mongoose-logo.png" alt="Mongoose logo" width="160" height="160">
</p>

**Mongoose** is a native Android local-LLM runtime inspired by
[Ollama](https://github.com/ollama/ollama) (MIT). Inference runs **on the
phone**: llama.cpp is compiled for arm64 and embedded via JNI into an Android
app. The app also serves an Ollama-compatible HTTP API (and an
OpenAI-compatible one) on localhost.

**License:** MIT-style for our code; see `THIRD_PARTY_NOTICES.md` for Ollama
and llama.cpp notices (also visible in-app: Settings → Licenses).

---

## Status

- **Milestone 1 (native inference)** is implemented: GGUF load/unload,
  tokenization, chat templates (GGUF/ChatML), streaming generation into a
  `Flow`, stop/cancel, context/threads/batch, sampling options, mmap, native
  cleanup, typed errors. Instrumented tests + a full Jetpack Compose UI
  (Chat / Models / Runtime / Server / Settings, dark theme) are included.
- Milestones 2–8 are scaffolded (modules, Room schema, model store/downloader/
  importer, monitor, API server with Ollama + OpenAI routes, CI, smoke
  scripts). The API routes are implemented and unit-tested with a fake
  runtime; end-to-end verification on a phone is the next step.
- **Builds are verified in GitHub Actions only.** The development machine is a
  4 GB Windows PC without Android Studio/NDK; all APK builds happen in CI
  (see below). No local build has been run in the authoring environment.

## Repository layout

```
app/              Compose UI (dark Material 3) — talks only to RuntimeController
core/engine/      InferenceEngine interface + llama.cpp JNI bridge (C++17, CMake)
core/runtime/     RuntimeController: scheduler, keep-alive, eviction, single-flight load
core/models/      catalog, GGUF parser, downloader (Range/resume/sha256), importer, store
core/api/         Ktor server: Ollama + OpenAI routes (NDJSON/SSE)
core/db/          Room schema (models, conversations, messages, downloads, settings)
core/monitor/     real memory/storage/thermal/tokens-per-second metrics
docs/             ARCHITECTURE_REPORT.md, DECISIONS.md, assets/
scripts/          smoke_test.sh / .ps1 (API smoke tests via adb forward)
.github/workflows/ CI: unit tests, assembleDebug, optional emulator, signed release
```

Key files: `docs/ARCHITECTURE_REPORT.md` (components examined, reuse/adapt/
replace, licensing, Android limits), `docs/DECISIONS.md` (JNI threading,
memory heuristics, template handling, copy semantics, …).

## Building

All builds happen in GitHub Actions. You do **not** need local Android tools.

1. Push to GitHub (or run the workflow manually: **Actions → android →
   Run workflow**).
2. The **build** job runs `gradle testDebugUnitTest` and `gradle assembleDebug`,
   then uploads `app-debug.apk` as the **app-debug** artifact.
3. Download it from the Actions run page (**Artifacts**), or from **Releases**
   for signed builds.

Pinned toolchain: Gradle 8.13, AGP 8.11.2, Kotlin 2.1.21, NDK
27.2.12479018, CMake 3.22.1, llama.cpp submodule @
`73e53dc834c0a2336cd104473af6897197b96277`.

### Signed release builds

- Tag `vX.Y.Z` or run the **release** job manually. It builds
  `assembleRelease`, signing only when these secrets are set:
  `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`
  (a JKS keystore, base64-encoded). The APK is attached to the GitHub
  Release. Without secrets the release APK is built unsigned (CI still
  uploads the artifact).

### Local builds (optional)

A machine with Android Studio/SDK can build directly. `gradle/wrapper/`
properties are provided; generate the wrapper JAR with `gradle wrapper`
(or let Android Studio do it). To build the emulator (x86_64) ABI:

```bash
./gradlew -PabiIncludeX86_64=true assembleDebug
```

ARMv8.2 dotprod/i8mm kernels are off by default (safe for all arm64 phones).
Enable only if every target device supports them:

```bash
./gradlew -PllamaDotprod=true assembleDebug
```

## Physical phone workflow

1. **Download the APK on the phone** (Actions artifact or Release) and open it;
   allow "Install unknown apps" for your browser/downloads app.
   Or install over USB / wireless debugging (platform-tools only, no Android
   Studio):
   ```bash
   adb install -r app-debug.apk
   # or
   adb install -r -t app-debug.apk   # debug builds
   ```
2. **Watch native crashes / OOM kills**:
   ```bash
   adb logcat -v time | grep -Ei "mongoose|ollamobile|DEBUG|lowmemorykiller|libc|FATAL"
   ```
3. **Push a test model** (start with a ~0.5B Q4, e.g. Qwen2.5 0.5B
   Q4_K_M, ~400 MB):
   ```bash
   adb push qwen2.5-0.5b-instruct-q4_k_m.gguf /sdcard/Download/
   ```
   Then in the app: **Models → Import GGUF** (SAF picker) or
   **Chat → model chip** to select it; load and generate.
4. **API smoke test from the PC** (no LAN mode needed):
   ```bash
   adb forward tcp:11434 tcp:11434
   curl http://localhost:11434/api/version
   ```
   Start the server from the **Server** tab first. Then run the full smoke
   suite:
   ```bash
   bash scripts/smoke_test.sh          # or scripts/smoke_test.ps1 on Windows
   ```

## API surface

Ollama-compatible (`/api/…`): `version`, `tags`, `ps`, `show`, `chat`,
`generate`, `pull`, `delete` (DELETE or POST), `copy`. Streaming responses
are NDJSON. OpenAI-compatible (`/v1/…`): `models`, `chat/completions`,
`completions` with SSE (`data: …` + `[DONE]`).

Notes:
- `images` and `tools` are rejected with clear errors (not implemented).
- `format` (structured output/grammar) is rejected.
- `context` (legacy token continuation) is not yet supported; `raw` prompts
  are.
- keep_alive default is 5 minutes; `-1` keeps models loaded indefinitely.

## Testing

- **JVM unit tests** (`gradle testDebugUnitTest`): pipeline streaming/stop/
  cancellation (fake session), option parsing, NDJSON/SSE shaping via Ktor
  test host, scheduler (single flight, eviction, keep-alive, serialization),
  downloader (MockWebServer: resume, hash mismatch, cancel), GGUF parser,
  Room (in-memory, Robolectric), memory estimate math.
- **Instrumented tests** (`:core:engine:connectedDebugAndroidTest`, needs a
  real device/emulator with a GGUF pushed to `/sdcard/Download/test-model.gguf`;
  tests skip cleanly without it). The CI emulator job is non-blocking.
- **Real-device tests are the source of truth.**

## Security

- API binds to `127.0.0.1` by default; LAN mode is opt-in (Server tab) and
  requires a generated bearer token.
- No secrets in logs; bodies are capped at 16 MiB; all request bodies are
  validated.
