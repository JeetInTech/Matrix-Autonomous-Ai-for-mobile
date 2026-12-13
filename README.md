# Mobile Matrix (`Matrix` / `Mat`)

Standalone autonomous Android AI assistant — runs directly on your phone with zero PC dependency.

- **AI Persona & Wake Word:** **Matrix** (`"Hey Matrix"` / `"Mat"`)
- **UI & Stack:** Native **Kotlin + Jetpack Compose + Dagger-Hilt + Room** (Android SDK 26+)
- **Core Reference:** Adapted from the cleanest autonomous agent/accessibility architecture of [JMAN730/opendroid](https://github.com/JMAN730/opendroid) (Apache 2.0), powered on-device by [google-ai-edge/LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) instead of desktop Ollama.

---

## Voice & Offline Architecture

### Voice Stack (2-Tier)
1. **Primary (Online):** **Google Gemini Live API** — full-duplex voice-in/voice-out + tool calling over one WebSocket, supporting English, Hindi, Bengali, and Telugu natively.
2. **Backup (Offline):** Offline wake word (`"Mat"` / `"Hey Matrix"`) + local STT (`SpeechRecognizer` / offline Whisper) + **Kokoro ONNX** TTS (`onnxruntime-android` / `sherpa-onnx`), with Android system `TextToSpeech` as final safety fallback.

### LLM & Execution Failover Chain (Zero 24/7 Quota Dependency)
1. **0ms Deterministic Offline Fast-Path:** Instant intents (`open <app>`, `call <contact>`, `flashlight on`, `volume`, `alarm`, `timer`, `wifi`, `dnd`) execute on-device in 0ms without any LLM.
2. **Primary Online:** **Gemini Live API** (voice + tools) & **Gemini Flash** (Google Search grounding).
3. **Cloud Fallbacks (when Gemini hits quota/rate limits):** **Groq** (`openai/gpt-oss-20b`), **OpenRouter** (free tier models), **DeepSeek / Mistral**.
4. **True 100% Standalone Offline:** **`google-ai-edge/LiteRT-LM`** (`litertlm-android`) running `.litertlm` / `.task` models (e.g., **Gemma 4 E2B**, **Gemma 3n**, **Qwen** 0.5B–2B) directly on the phone's GPU/NPU — no PC and no Ollama server needed.

---

## Planned Feature Set

### 1. Autonomous Agent & Multi-Step Planning
- Compound command planning (`PlanManager` + `AgentLoop`), execution verification, and automatic re-planning if a step fails.
- Compound intent guard & voice approval confirmation for sensitive actions (calls, messages).

### 2. Calling, Contacts & Messaging
- **Calling:** `"Call Rahul"` / `"Call Mom"` via fuzzy contact resolution + relationship aliases (`CallFlowExecutor` + `CallFlowVerifier` using `ACTION_CALL` / `ACTION_DIAL`).
- **Messaging:** WhatsApp, WhatsApp Groups, Telegram, SMS, Email drafts.
- **Notifications:** Notification listener, read-aloud summaries, notification history, and configurable auto-reply rules.

### 3. App & Screen Automation (App Knowledge)
- Open, close, list, and verify installed apps (`PackageManager` + Accessibility).
- **Accessibility Engine:** Read screen text, click by text/ID/coordinates, type, scroll, `"Read & Remember"` info from screen, plus optional vision model screen understanding.

### 4. System & Hardware Controls (Offline-Ready)
- Wi-Fi, Bluetooth, Mobile Data, Hotspot, Flashlight, Volume, Brightness, Do Not Disturb, Ringer Mode, Lock Screen, Screenshot, Clipboard read/copy/clear, local file operations.

### 5. Web Search & Basic Knowledge
- Live web search, URL summarization, weather, news, fact-check, calculator, translator, dictionary definitions, unit & currency converter.

### 6. Productivity, Navigation & Media
- Alarms, timers, reminders, tasks, Google Calendar (create + today/week agenda), notes, Morning Briefings, custom Macros & learned daily Routines.
- Google Maps directions, live traffic check, delivery/flight tracking, Uber/Ola launcher.
- Music playback controls (`pause`, `resume`, `next`, `previous`), camera photo/video capture.

### 7. Memory & Privacy
- **4-Tier Personal Knowledge Graph (Room DB):** Active plan context, long-term personal facts, learned app routines, and Android Keystore AES-GCM encrypted API credentials.
- **Lean & Focused:** Drops unused OpenDroid bloat (Social Media marketing suite, risky auto-UPI payment triggers) to keep the APK lightweight and safe.
