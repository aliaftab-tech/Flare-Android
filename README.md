# Flare Android

**Flare Android** is an independent, native **Kotlin + Jetpack Compose** Android edition of the open-source [Flare](https://github.com/aliaftab-tech/Flare) Windows desktop voice assistant.

It ports Flare's core platform-independent intelligence — multilingual Urdu/Roman Urdu & English speech grounding, conversational context, adaptive milestone planning, prompt drafting, explicit draft approvals, duplicate-send prevention, and voice-controlled session ending — onto official, Google Play-compliant Android APIs.

---

## Features & Supported Android Capabilities

| Capability | Android Implementation | Verification / Safety |
|---|---|---|
| **Explicit Voice Session** | `SpeechRecognizer` (up to 5 N-best alternatives) + visible `FOREGROUND_SERVICE_MICROPHONE` notification | 1-tap **End Session** in UI or notification shade; voice `end_session` releases mic cleanly while keeping the app open |
| **Action-Only Stop vs. End Session** | `ConversationContext.isActionStopOnly` + `FlareAgent.stopCurrentActionOnly()` | Saying `"stop"`, `"bas"`, or `"ruko"` stops only the current action; ending the session cancels late actions idempotently |
| **Multilingual Speech Grounding** | Ported `SpeechGrounding` (phonetic matching, consonant skeleton, N-best reranking, self-correction, dictation preservation) | Clarifies high-stakes ambiguity (similar contacts/files/amounts) instead of guessing |
| **Dynamic App Launching** | `PackageManager.queryIntentActivities` (`ACTION_MAIN` / `CATEGORY_LAUNCHER` via `<queries>`) + phonetic matching | Zero hard-coded app maps; no `QUERY_ALL_PACKAGES` |
| **Web & URL Navigation** | `ACTION_WEB_SEARCH` / `ACTION_VIEW` (`https://`) | Opens in user's default browser |
| **Email & SMS Drafting** | `ACTION_SENDTO` (`mailto:` / `smsto:`) | **Always requires explicit approval card** showing To, Cc, Subject, Body, and Reply-All warning; SHA-256 duplicate-send guard; hands off to mail/SMS app (never sends silently) |
| **Prompt Drafting & Clipboard** | `ClipboardManager` + `ACTION_SEND` share sheet | Verifies clipboard write; share sheet requires approval |
| **Media Volume Control** | `AudioManager.STREAM_MUSIC` | Uses noticeable default step (~15%) + verified OS readback (`before% -> after%`) |
| **Alarms & Timers** | `AlarmClock.ACTION_SET_ALARM` / `ACTION_SET_TIMER` | Opens Clock UI transparently (`EXTRA_SKIP_UI = false`) |
| **Settings Panels** | `Settings.ACTION_DISPLAY_SETTINGS`, `SOUND`, `WIFI`, `BLUETOOTH` | Honest handoff where Android restricts silent background toggles |
| **Optional Screen Awareness** | Explicit-consent `MediaProjection` single-frame JPEG snapshot | Off by default, never saved to disk, respects `FLAG_SECURE`, auto-revoked on session end |
| **BYOK AI Providers** | Google Gemini, OpenAI, Groq, OpenRouter, NVIDIA NIM, Local/Custom Ollama | Keys encrypted locally in **Android Keystore** (`EncryptedSharedPreferences` AES256-GCM); zero embedded keys |

---

## Honest Limitations (Google Play Policy Compliance)

Flare Android **intentionally does NOT declare `AccessibilityService`**. Google Play's Accessibility API policy prohibits using `AccessibilityService` to build autonomous LLM UI-driving agents or tap inside third-party apps.

Because of this deliberate compliance boundary:
- Flare Android **cannot** click arbitrary buttons, scroll feeds, or type inside other third-party apps (such as WhatsApp chats, banking apps, or browsers).
- When asked to perform an unsupported cross-app tap/control action, Flare honestly reports the Android limitation (`unsupported = true`, `doNotClaimDone = true`) instead of pretending the task succeeded.
- For email/SMS, Flare prepares the full draft, shows an explicit approval card, and hands off to your chosen mail/SMS app so **you** press Send.

---

## Project Structure

```text
Flare-Android/
├── LICENSE                                  # MIT License (Ali Aftab & Freefall attribution)
├── README.md
├── MIGRATION_REPORT.md
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── gradle/
│   ├── libs.versions.toml                   # Version catalog (AGP 8.7.3, Kotlin 2.1.0, Compose BOM)
│   └── wrapper/gradle-wrapper.properties    # Gradle 8.11.1
└── app/
    ├── build.gradle.kts                     # minSdk 26, compileSdk 35, targetSdk 35, Java 17
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml          # Narrow permissions + <queries>, ZERO AccessibilityService
        │   ├── res/
        │   │   ├── drawable/ic_flare_launcher.xml
        │   │   └── values/{strings.xml, themes.xml}
        │   └── java/ai/flare/android/
        │       ├── FlareApp.kt
        │       ├── MainActivity.kt
        │       ├── intelligence/            # Ported desktop Flare intelligence
        │       │   ├── ActionSchema.kt
        │       │   ├── ConversationContext.kt
        │       │   ├── FlareAgent.kt
        │       │   ├── PromptBuilder.kt
        │       │   └── SpeechGrounding.kt
        │       ├── safety/
        │       │   └── SafetyGate.kt
        │       ├── providers/               # BYOK adapters + Keystore storage
        │       │   ├── GeminiProvider.kt
        │       │   ├── LlmProvider.kt
        │       │   ├── OpenAiCompatibleProvider.kt
        │       │   ├── ProviderConfig.kt
        │       │   └── SecureKeyStore.kt
        │       ├── capabilities/            # Play-compliant Android APIs
        │       │   ├── AndroidCapabilityExecutor.kt
        │       │   └── ScreenCaptureSession.kt
        │       ├── voice/                   # Foreground service + SpeechRecognizer
        │       │   ├── AndroidSpeechEngine.kt
        │       │   ├── VoiceSessionService.kt
        │       │   └── VoiceSessionState.kt
        │       └── ui/                      # Jetpack Compose UI (Dark & Light)
        │           ├── FlareViewModel.kt
        │           ├── components/FlareMascot.kt
        │           ├── screens/{HomeScreen.kt, SettingsScreen.kt}
        │           └── theme/FlareTheme.kt
        └── test/java/ai/flare/android/intelligence/
            ├── ConversationContextTest.kt
            ├── PromptBuilderTest.kt
            ├── SafetyGateAndAgentTest.kt
            └── SpeechGroundingTest.kt
```

---

## Prerequisites & Build Instructions

> **Current Host Status:** On the Windows workstation where this project was generated, **JDK 17** and the **Android SDK (API 35)** were not installed, so Gradle tests and APK assembly have **not** been executed yet. Install the prerequisites below (or open this folder in Android Studio) to run tests and build the debug APK.

### Option A — Android Studio (Easiest)
1. Install **Android Studio** (includes bundled JetBrains JDK 17+ and Android SDK Manager).
2. Open `d:\Flare-Android` in Android Studio.
3. Let Gradle sync (downloads AGP 8.7.3, Kotlin 2.1.0, and Compose dependencies).
4. Run unit tests: right-click `app/src/test` → **Run Tests**.
5. Build & run debug APK on an emulator or USB-debugging Android device (Android 8.0 / API 26+).

### Option B — Command Line (Windows PowerShell)
1. Install **JDK 17** (e.g., `winget install EclipseAdoptium.Temurin.17.JDK`) and **Android SDK Command-line Tools** (set `ANDROID_HOME` and install `platforms;android-35` + `build-tools;35.0.0`).
2. Install **Gradle 8.11.1** (or generate the wrapper jar via `gradle wrapper`).
3. Run unit tests and build the debug APK:
   ```powershell
   cd d:\Flare-Android
   gradle testDebugUnitTest
   gradle assembleDebug
   ```
4. Once `assembleDebug` succeeds, the debug APK is output at:
   `app/build/outputs/apk/debug/app-debug.apk`

---

## BYOK Setup & Privacy

- **Flare Android is free and MIT open-source.** You provide your own API key (e.g., Google Gemini, OpenAI, Groq, OpenRouter, NVIDIA NIM, or a local Ollama endpoint). Provider rate limits and billing terms apply directly between you and your chosen provider.
- API keys are stored encrypted at rest via `EncryptedSharedPreferences` backed by Android Keystore (`AES256-GCM`), and scrubbed from error strings before display.
- Audio/screen snapshots are sent **only** during explicit user-initiated turns when enabled, and are never persisted to local storage by Flare.

---

## License

MIT License — see [LICENSE](LICENSE). Includes attribution to Ali Aftab and the original Freefall project.
