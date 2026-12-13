# Mobile Matrix — Agent Handoff & Architecture Guide

Quick-reference context for any AI coding agent opening `Mobile Matrix`. Reading this file gives you the full project state, conventions, build setup, and exact changes made on top of the upstream OpenDroid base.

---

## 1. Identity & Core Constraints

- **Repo Location:** `e:\Zen\projects\2026 - PROJECTS\NEW START - Mid may\Mobile Matrix`
- **Reference Clone (DO NOT EDIT):** `_ref_opendroid/` (gitignored; untouched clone of `JMAN730/opendroid`)
- **App Name:** `Mobile Matrix` (`applicationId = "com.matrix.aiagent"`, `rootProject.name = "MobileMatrix"`)
- **AI Name & Wake Words:** **Matrix** / **Mat** (`"Hey Matrix"`, `"Matrix"`, `"Hey Mat"`, `"Mat"`)
- **Persona Rule:** Always address the user respectfully as **"Sir"** (`"Yes, Sir."`, `"OK, Sir."`, `"Right away, Sir."`, `"Done, Sir."`).
- **Standalone Mobile Rule:** No PC tether or desktop Ollama required. Offline AI uses **Google LiteRT-LM** (`com.google.ai.edge.litertlm:litertlm-android:0.14.0`) + **0ms offline fast-path routing** + **Kokoro ONNX offline TTS**.
- **Namespace Convention (Important!):** `applicationId` is `com.matrix.aiagent`, **but** the internal Kotlin package remains `com.opendroid.ai` and Room DB schemas remain under `app/schemas/com.opendroid.ai.data.db.OpenDroidDatabase/` (`6.json`–`11.json`) so all existing Room migration tests, Hilt modules, and 1,480+ upstream unit tests remain intact. Keep new Kotlin files under `com.opendroid.ai.*` unless you plan to migrate all Room schemas and Robolectric tests.

---

## 2. Windows Build & Test Environment (Critical!)

1. **Java / `JAVA_HOME` Quirk:** The system environment `JAVA_HOME` may point to an invalid `C:\JAVA\jdk-1.8\bin`. Always set `JAVA_HOME` to **JDK 21** before invoking Gradle:
   ```powershell
   $env:JAVA_HOME = "C:\Program Files\Java\jdk-21"
   ```
2. **Gradle Wrapper vs Cached Gradle 9.7.1:** `gradle-wrapper.properties` references `9.7.0` (`networkTimeout=10000`, which can time out downloading). Cached Gradle `9.7.1` is already installed locally and works immediately:
   ```powershell
   $g = "C:\Users\Jeet\.gradle\wrapper\dists\gradle-9.7.1-bin\1w1c7tv4s851m17nbqdsro2tv\gradle-9.7.1\bin\gradle.bat"
   & $g :app:assembleDebug :app:testDebugUnitTest --console=plain
   ```
3. **Android SDK (`local.properties`):** `sdk.dir=C:\\Users\\Jeet\\AppData\\Local\\Android\\Sdk` (`compileSdk 36`, `targetSdk 36`, `minSdk 26`). `android-35`, `android-36`, and `android-37.0` are installed.
4. **Built APK Output:** `app/build/outputs/apk/debug/app-debug.apk` (verified built at `149,480,226` bytes).

---

## 3. Architecture Overview (What Was Built)

### Voice Stack (Priority Order)
1. **1st Choice — Google Gemini Live API (`GeminiLiveVoiceClient`)**
   - Full-duplex OkHttp WebSocket (`wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent`).
   - Streams `16kHz` mono PCM from `AudioRecord` (with `AcousticEchoCanceler` when available) and plays `24kHz` mono PCM via `AudioTrack` with immediate flush on `serverContent.interrupted`.
   - Declares `execute_device_action` tool so Gemini Live executes real Android device actions mid-call via `ActionDispatcher.execute(...)`.
   - Configured with `"Charon"` voice and `"Matrix"` / `"Sir"` system instruction (supports English, Hindi, Bengali, Telugu).
   - Automatic failover via `onFallbackRequired`: if Gemini Live fails (no key, offline, 429 quota, socket error), routes to local STT + backup LLM + Kokoro TTS.
2. **Offline / Backup TTS — Kokoro-82M ONNX (`KokoroTtsEngine` + `TextToSpeechEngine`)**
   - Uses `com.microsoft.onnxruntime:onnxruntime-android:1.22.0`.
   - Loads `kokoro-v1.0.onnx` (inputs: `tokens [1, seq]` int64, `style [1, 256]` float32, `speed [1]` float32; output: `audio [audio_length]` float32 at `24000 Hz`) and `voices-v1.0.bin` (ZIP archive of `.npy` voice tensors shaped `(510, 1, 256)`, default `bm_george`) from `getExternalFilesDir(null)/models/kokoro/`.
   - Includes offline English-to-IPA phonemizer + exact Kokoro v1.0 `VOCAB` map (`textToPhonemes`, `encodePhonemes`) and built-in `downloadVoicePack()` fetching from `thewh1teagle/kokoro-onnx` `model-files-v1.1` release.
   - `TextToSpeechEngine` order: **Kokoro ONNX (when downloaded)** -> optional ElevenLabs (if key set) -> **Android System `TextToSpeech`**.
3. **Wake Word (`WakeWordDetector`)**
   - Uses word-boundary regex `\b(?:(?:hey|hi|ok|okay)\s+)?(?:matrix|mat|matt)\b` (`WakeWordDetector.matchesWakeWord(...)`) so words like `"matter"` or `"format"` do not false-trigger.

### LLM & Execution Failover Chain
1. **0ms Offline Fast-Path (`FastOfflineCommandRouter` + `AliasResolver`):**
   - Intercepts simple single-step commands in `AgentLoop.processQueryLocked()` before touching any LLM:
     - `open/launch/start <app>` -> `OPEN_APP` (`"Yes, Sir. Opening <app>."`)
     - `close/kill/exit <app>` -> `CLOSE_APP` (`"OK, Sir. Closing <app>."`)
     - `call/dial/phone/ring <contact>` -> `MAKE_CALL` (`"Right away, Sir. Calling <contact> now."`)
     - `search/google/look up <query>` -> `WEB_SEARCH` (`"Yes, Sir. Searching for <query>."`)
     - Time / date queries -> instant spoken reply ending in `", Sir."`
   - Preserves `AliasResolver.resolve()` untouched for existing `AliasResolverTest` guarantees; compound intents (`and`, `then`, `after that`) pass through to the planner.
2. **Simple Chat & Planning Failover (`AgentLoop.executeSimpleQuery`):**
   - Loops through `llmProviderFactory.getPlanningProviders(emptyList())` (primary + explicit fallbacks, e.g. `Groq -> OpenRouter -> LiteRT-LM (On-device)`) and switches automatically on `LLMException` as long as no output chunk has streamed yet.
3. **Standalone On-Device LLM (`LiteRTLMProvider`):**
   - Powered by `google-ai-edge/LiteRT-LM` (`litertlm-android:0.14.0`). Settings UI provides a 1-tap **SET MATRIX CHAIN** preset (`Groq`, `OpenRouter`, `LiteRT-LM (On-device)`) and allows on-device providers in `EXPLICIT PLANNING FALLBACKS`.

### UI Redesign (Distinct from OpenDroid)
- **Theme (`ui/theme/Color.kt`):** Obsidian (`0xFF03070A`) + Slate Glass (`0xFF081016`) + Matrix Mint (`0xFF00F5A0`) + Cyan (`0xFF00E5FF`) dark palette; Frosted Arctic light palette.
- **Navigation (`ui/Navigation.kt`):** Removed `Screen.Social` from the bottom navigation bar (kept 6 tabs: `Chat`, `Plan`, `Memory`, `Macros`, `Logs`, `Settings`). Note `SocialScreen`/`SocialActions` source files remain in place to keep backend DI/action tests compiling cleanly.
- **Chat (`ui/screens/ChatScreen.kt` + `ChatViewModel.kt`):**
  - `MOBILE MATRIX` header, `"At your command, Sir (Matrix / Mat)..."` placeholder, empty-state welcome card with quick-action chips, and top **TAP FOR MATRIX LIVE (GEMINI)** duplex toggle strip.
  - Note on `ChatViewModel`: primary constructor stays 3-arg `(agentLoop, conversationRepository, settingsRepository)` for plain-JVM unit tests, with `@Inject` on the 4-arg secondary constructor injecting `GeminiLiveVoiceClient` (avoiding Hilt nullable-binding issues and Kotlin JVM signature clashes).
- **Settings (`ui/screens/SettingsScreen.kt` + `SettingsViewModel.kt`):**
  - Replaced Ollama/ElevenLabs-first UX with **VOICE STACK (GEMINI LIVE + KOKORO)** (status + `DOWNLOAD KOKORO (~350 MB)` button + progress) and **SET MATRIX CHAIN** fallback preset; removed `Ollama` & `Copilot API` & `Opencode-Go` from the primary provider picker dropdown (backend classes kept intact for unit test compatibility).

---

## 4. Exact File Inventory (Created & Modified)

### Newly Created Files
| File | Purpose |
| :--- | :--- |
| `README.md` | Project overview, voice/failover architecture, and feature list |
| `AGENT_HANDOFF.md` | This onboarding document for coding agents |
| `app/src/main/java/com/opendroid/ai/core/agent/FastOfflineCommandRouter.kt` | 0ms offline router (`OPEN_APP`, `CLOSE_APP`, `MAKE_CALL`, `WEB_SEARCH`, time/date) with `"Sir"` acks |
| `app/src/main/java/com/opendroid/ai/core/voice/GeminiLiveVoiceClient.kt` | Full-duplex Gemini Live WebSocket client (`16kHz` in / `24kHz` out + barge-in + `execute_device_action` tool) |
| `app/src/main/java/com/opendroid/ai/core/voice/KokoroTtsEngine.kt` | Offline Kokoro-82M ONNX TTS engine, `.npy` voice loader, IPA phonemizer, vocab encoder, downloader |
| `app/src/test/java/com/opendroid/ai/MatrixIntegrationTest.kt` | Robolectric unit tests for Matrix wake word, fast-path, Gemini Live setup JSON, and Kokoro tokens |

### Modified Files (vs `_ref_opendroid/`)
| File | Key Changes |
| :--- | :--- |
| `.gitignore` | Ignores `local.properties` and `_ref_opendroid/` |
| `settings.gradle` | `rootProject.name = "MobileMatrix"` |
| `app/build.gradle` | `applicationId "com.matrix.aiagent"`, `versionCode 1`, `versionName "1.0.0"`, added `com.microsoft.onnxruntime:onnxruntime-android:1.22.0` |
| `app/src/main/res/values/strings.xml` | App name `"Mobile Matrix"` and updated Accessibility service description |
| `app/src/main/java/com/opendroid/ai/core/llm/prompts/SystemPrompts.kt` | Rebranded to Matrix (`Mat`) with `"Sir"` persona rules |
| `app/src/main/java/com/opendroid/ai/core/llm/prompts/PlanningPrompts.kt` | Rebranded planning/critic/merger prompts to Matrix + `"Sir"` |
| `app/src/main/java/com/opendroid/ai/core/llm/prompts/ReEvalPrompts.kt` | Rebranded re-eval prompt to Matrix + `"Sir"` |
| `app/src/main/java/com/opendroid/ai/core/voice/WakeWordDetector.kt` | Word-boundary `"Matrix"` / `"Mat"` wake word detection |
| `app/src/main/java/com/opendroid/ai/core/voice/TextToSpeechEngine.kt` | Wired `KokoroTtsEngine` as primary local/backup TTS before optional ElevenLabs & Android TTS fallback |
| `app/src/main/java/com/opendroid/ai/core/service/OpenDroidService.kt` | Injected `GeminiLiveVoiceClient`, added `ACTION_START_LIVE_VOICE`/`ACTION_STOP_LIVE_VOICE`, wired wake word -> Gemini Live -> Kokoro fallback, Matrix notification |
| `app/src/main/java/com/opendroid/ai/core/agent/AgentLoop.kt` | Wired `FastOfflineCommandRouter`, added multi-provider failover in `executeSimpleQuery()`, updated Matrix + `"Sir"` speech strings |
| `app/src/main/java/com/opendroid/ai/ui/theme/Color.kt` | Cyber-Matrix dark (obsidian/mint/cyan) & Arctic light palettes |
| `app/src/main/java/com/opendroid/ai/ui/Navigation.kt` | Removed `Screen.Social` from bottom bar `tabs` |
| `app/src/main/java/com/opendroid/ai/ui/screens/SplashScreen.kt` | `"MOBILE MATRIX"` + `"MATRIX CORE ONLINE"` splash |
| `app/src/main/java/com/opendroid/ai/ui/screens/OnboardingScreen.kt` | `"Hello, Sir! I am Matrix"` onboarding copy |
| `app/src/main/java/com/opendroid/ai/ui/screens/AboutScreen.kt` | Mobile Matrix description, capabilities, and stack |
| `app/src/main/java/com/opendroid/ai/ui/viewmodel/ChatViewModel.kt` | Added `liveVoiceState`, `liveVoiceTranscript`, `toggleLiveVoice()`, 3-arg + 4-arg `@Inject` constructors |
| `app/src/main/java/com/opendroid/ai/ui/screens/ChatScreen.kt` | `"MOBILE MATRIX"` header, Live Voice HUD strip, empty-state `"At your service, Sir."` card |
| `app/src/main/java/com/opendroid/ai/ui/viewmodel/SettingsViewModel.kt` | Added `kokoroReady`, `kokoroDownloadStatus`, `downloadKokoroVoicePack()`, `applyRecommendedMatrixFallbacks()` |
| `app/src/main/java/com/opendroid/ai/ui/screens/SettingsScreen.kt` | Voice Stack (Gemini Live + Kokoro downloader) card, `SET MATRIX CHAIN` button, LiteRT-LM fallback toggle, streamlined provider list |

---

## 5. Verification Status & Known Notes

- **APK Build:** `:app:assembleDebug` succeeded (`app/build/outputs/apk/debug/app-debug.apk`, `149,480,226` bytes).
- **Targeted Tests (Run After Final Edit):** `:app:testDebugUnitTest` on `MatrixIntegrationTest` (`4/4` passed), `AliasResolverTest`, `ProviderSelectionPolicyTest`, `TextToSpeechEngineTest`, `CallFlowExecutorTest`, and `ChatViewModelTaskAttributionTest` -> `BUILD SUCCESSFUL` (exit code `0`).
- **Upstream Full Suite Note:** An earlier full-suite run of `1,488` tests had `1,485` pass, `1` skip, and `2` pre-existing Windows path-separator failures in `StorageWorkspaceProviderTest` (`endsWith("OpenDroid/document.pdf")` fails on Windows `\` paths) — left untouched upstream code.
- **On-Device Kokoro Phonemizer Note:** `KokoroTtsEngine.textToPhonemes()` uses a lightweight offline English lexicon + rule-based G2P phonemizer (`WORD_IPA_LEXICON`) so there is no native `espeak-ng` JNI dependency; for richer pronunciation of rare words or non-English offline TTS, an `espeak-ng` AAR or CMUdict asset can be plugged directly into `textToPhonemes()`.
- **Git Status:** `git init` has been run at the repo root (`No commits yet`), with `_ref_opendroid/` and `local.properties` ignored in `.gitignore`.
