# Flare Desktop → Flare Android Migration Report

## 1. Isolation & Safety Audit

- **Reference source (read-only):** `d:\freefall` (Flare Windows desktop v0.7.9) — **100% untouched** (zero edits, moves, deletes, commits, or restructures).
- **New independent project:** `d:\Flare-Android` — standalone Kotlin + Jetpack Compose Android Gradle project.
- **Secrets / Artifacts Excluded:** Zero API keys, `.env` files, `.git` history, Python `.venv`, Rust `target/`, Node `node_modules/`, build installers, or Windows-only binaries were copied.

---

## 2. Module-by-Module Migration Matrix

| Desktop Flare Source (`d:\freefall`) | Disposition | Android Destination (`d:\Flare-Android`) | Notes |
|---|---|---|---|
| `LICENSE` | **Copied & Preserved** | `LICENSE` | Retained MIT License + Ali Aftab & Freefall attribution |
| `src/freefall/live/speech.py` | **Ported to Kotlin** | `intelligence/SpeechGrounding.kt` | Phonetic key, consonant skeleton, Levenshtein/similarity, N-best STT reranking, self-correction, hesitation stripping, high-stakes ambiguity clarification, dictation preservation |
| `src/freefall/live/context.py` | **Ported to Kotlin** | `intelligence/ConversationContext.kt` | `ActivePlan`, `PlanMilestone`, `requiredComponents`/`verifiedComponents`, `DraftState` SHA-256 fingerprint & Reply-All approval summary, `isActionStopOnly`, Roman Urdu default + Devanagari transliteration, prompt-injection detector |
| `src/freefall/live/prompts.py` | **Adapted to Android** | `intelligence/PromptBuilder.kt` | Preserved Roman Urdu default, truthfulness, prompt-writing guidance, untrusted-content defense, and `end_session` vs. stop distinction; replaced Windows UIA rules with Android Play-compliant capability boundaries |
| `src/freefall/live/tools.py` + `live_agent.py` | **Adapted to Android** | `intelligence/ActionSchema.kt`, `intelligence/FlareAgent.kt`, `safety/SafetyGate.kt` | 13 Android-compliant tool schemas, structured `ActionOutcome` (`actionOk` / `subtaskVerified` / `objectiveComplete` / `doNotClaimDone` / `unsupported`), explicit approval gate, duplicate-send guard, idempotent `end_session` with late-action refusal |
| `src/freefall/providers/*` | **Rewritten in Kotlin (OkHttp)** | `providers/{ProviderConfig, SecureKeyStore, LlmProvider, GeminiProvider, OpenAiCompatibleProvider}.kt` | Native Gemini REST + OpenAI-compatible adapters (OpenAI, Groq, OpenRouter, NVIDIA NIM, Ollama) with Android Keystore `EncryptedSharedPreferences` & secret scrubbing |
| `clients/windows-app/src/index.css` & `DropBuddy.tsx` | **Adapted to Compose** | `ui/theme/FlareTheme.kt`, `ui/components/FlareMascot.kt`, `res/drawable/ic_flare_launcher.xml` | Matte dark (`#111115`/`#18181E`), crisp light (`#EFEFF4`/`#FFFFFF`), Flare orange (`#FF6321`/`#FF7246`), calm zero-vibration flame mascot |
| Windows Win32 / UIA / `SendInput` / mouse overlay / Tauri Rust bridge | **Excluded & Replaced** | `capabilities/{AndroidCapabilityExecutor, ScreenCaptureSession}.kt`, `voice/{VoiceSessionService, AndroidSpeechEngine, VoiceSessionState}.kt` | Replaced with official Android APIs: `PackageManager` (`<queries>`), `Intent`, `AudioManager` readback, `ClipboardManager`, `AlarmClock`, `Settings`, `SpeechRecognizer` (N-best), `FOREGROUND_SERVICE_MICROPHONE`, and optional explicit-consent `MediaProjection`. **ZERO `AccessibilityService`.** |

---

## 3. Google Play Policy & Permission Audit

- **Declared Permissions (`AndroidManifest.xml`):**
  - `INTERNET` (user-selected BYOK LLM API calls)
  - `RECORD_AUDIO` (explicit user-initiated voice sessions only)
  - `POST_NOTIFICATIONS` + `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_MICROPHONE` (visible ongoing notification with 1-tap End Session)
  - `FOREGROUND_SERVICE_MEDIA_PROJECTION` (optional, explicit-consent single-frame screen awareness)
  - `com.android.alarm.permission.SET_ALARM` (standard Clock intents)
- **Explicitly Excluded:**
  - `BIND_ACCESSIBILITY_SERVICE` / `AccessibilityService` (prohibited by Google Play for autonomous LLM UI driving)
  - `QUERY_ALL_PACKAGES` (replaced with narrow `<queries>` intent filters)
  - `SYSTEM_ALERT_WINDOW` (no intrusive floating overlay required)
  - `SEND_SMS` / silent email APIs (replaced with explicit approval card + `ACTION_SENDTO` handoff)

---

## 4. Toolchain Audit & Verification Status

### Local Environment Audit (Verified on this Windows Machine)
| Tool | Status |
|---|---|
| Java / JDK 17 (`java`, `javac`) | **Missing** (not installed on host PATH) |
| Android SDK (`ANDROID_HOME`, Platform 35, Build-Tools 35.0.0) | **Missing** (`%LOCALAPPDATA%\Android\Sdk` does not exist) |
| Gradle / `gradle-wrapper.jar` | **Missing** (`gradle-wrapper.properties` created; wrapper jar & `gradle` CLI require JDK) |
| `adb` / Android Emulator / Connected Test Device | **Missing** |

### What Was Verified vs. Not Yet Verified
- **Verified (Static / File & Isolation Checks):**
  - Complete standalone Android project structure created strictly inside `d:\Flare-Android` (42 files across Gradle config, manifest, resources, Kotlin sources, JUnit unit tests, and docs).
  - Desktop Flare repository (`d:\freefall`) verified untouched via `git status`.
  - Zero embedded API keys or secrets in `d:\Flare-Android`.
  - Zero `AccessibilityService` declarations anywhere in `d:\Flare-Android`.
- **Not Yet Executed (Blocked by Missing Local JDK 17 + Android SDK):**
  - `gradle testDebugUnitTest` (4 JUnit test suites written covering speech grounding, conversation context, safety gate/approvals, session end vs. action stop, unsupported refusal, app opening, volume readback, secret scrubbing, and prompt rules — ready to execute once JDK 17 + Android SDK are installed).
  - `gradle assembleDebug` — **no debug APK has been compiled yet**, so no APK path is claimed.
  - Real emulator/device latency measurements and live `SpeechRecognizer` / `MediaProjection` runtime checks.
