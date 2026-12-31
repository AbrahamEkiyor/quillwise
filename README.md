# Quillwise

**Quillwise** (`com.quillwise.app`) is a native Android writing assistant built with **Kotlin**, **Jetpack Compose**, and **Material 3**. It works as a standalone editor and directly inside other apps through Android's **`ACTION_PROCESS_TEXT`** text-selection menu, sending requests straight from your device to your chosen AI provider using your own API key.

## Features

- **Standalone Editor** — Adaptive layout (single-pane on phones, split two-pane on tablets and wide screens) with a live character counter (`0 / 24,000`), paste, undo, copy, clear, inline word-diff toggle, and a quick usage gauge pill.
- **`ACTION_PROCESS_TEXT` Bottom Sheet** — Highlight text in almost any Android app, choose **Quillwise** from the selection menu, and transform it in place (`8,000`-character limit). Starts idle so no text is sent until you tap a tool. Supports **Replace** for editable text, **Copy** for read-only text, and **Open in editor**.
- **8 Writing Tools** — *Humanize, Rephrase, Fix grammar, Synonyms, Antonyms, Summarise, Explain, Define*.
- **9 Paraphrasing Modes** — *Standard, Fluency, Formal, Casual, Shorten, Expand, Creative, Simple, Academic*, returning multiple options with *"More like this"* refinement.
- **AI Humanizer** — 3 intensity levels (*Light, Balanced, Deep*) × 3 styles (*Natural, Conversational, Editorial*) with toggleable inline diff highlighting to preserve meaning while improving natural flow.
- **Multi-Provider BYO API Keys** — Use **Gemini**, **Groq**, **Claude**, **OpenAI**, or any **custom OpenAI-compatible HTTPS endpoint**. Switch providers and models from either **Settings** or the editor's **Tool Options** sheet.
- **API Usage Gauge & Diagnostics** — Track tokens, requests, and provider rate-limit headers from the editor pill and Settings breakdown card. Streaming errors report the exact request stage, elapsed time, and attempted IP families without logging keys, text, or full IP addresses.
- **Mobile-Data & Dual-Stack Resilience** — Includes RFC 8305-inspired IPv6/IPv4 racing (`SmartDualStackDns`), a 6-second TCP connect timeout, HTTP/2 + HTTP/1.1 negotiation, automatic one-shot alternate-family retry on connect timeouts, and an isolated connection pool for **Test connection**.
- **Zero-Quota Network Check** — Run **Settings → Usage & Quotas → Network check** to inspect your active transport (*Mobile data / Wi-Fi / VPN*), validation state, Data Saver status, and separate IPv4 vs IPv6 TCP-443 reachability without spending API quota.
- **Optional On-Device History** — Local Room database (toggleable in Settings, searchable, and deletable).

## Supported Providers & Models

| Provider | Endpoint | Preset Models | Custom Model ID |
| --- | --- | --- | --- |
| **Gemini** | `https://generativelanguage.googleapis.com` *(Interactions API, `store: false`)* | `gemini-helium` *(default)*, `gemini-3.5-flash-lite` | No |
| **Groq** | `https://api.groq.com/openai/v1` | `llama-3.3-70b-versatile`, `llama-3.1-8b-instant` | Yes |
| **Claude** | `https://api.anthropic.com` *(Messages API)* | `claude-sonnet-5-6`, `claude-haiku-5-5` | Yes |
| **OpenAI** | `https://api.openai.com/v1` *(Chat Completions API)* | `gpt-6.1-sol`, `gpt-6-luna` | Yes |
| **Custom** | Any valid `https://` OpenAI-compatible base URL | User-configured | Yes |

### Configuring an API Key

1. Create an API key from your chosen provider (for Gemini, use [Google AI Studio](https://aistudio.google.com/apikey) with an auth or API-restricted key).
2. Open **Quillwise → Settings**, select the provider, paste your key, and tap **Save key**.
3. Tap **Test connection** to verify your key and endpoint before editing.

## Privacy & Security

- **Encrypted Key Storage** — Each provider stores its own API key separately, encrypted on-device with **Android Keystore (AES-256-GCM)**.
- **Direct Device-to-Provider Requests** — No Quillwise backend server sits in the middle. Gemini requests include `"store": false` so submitted text is not retained server-side.
- **Minimal Permissions** — Declares only normal install-time permissions: `INTERNET` and `ACCESS_NETWORK_STATE`.
- **Transport & Backup Hardening** — Enforces HTTPS (`res/xml/network_security_config.xml`), sets `android:allowBackup="false"`, and excludes local prefs and Room history via `backup_rules.xml` and `data_extraction_rules.xml`.
- **Prompt Injection Hardening** — User text is wrapped in `<user_text>...</user_text>` delimiters with closing-tag escaping.
- **Safe Diagnostics** — Error messages and network checks never log API keys, request payloads, user text, or full IP addresses.

## Requirements & Tech Stack

- **Android**: `minSdk 26`, `compileSdk 36`, `targetSdk 36`, Version `6.0` (`versionCode 6`)
- **Toolchain**: JDK 17+, Gradle `9.3.1`, AGP `8.7.3`, Kotlin `2.0.21`, KSP `2.0.21-1.0.28`
- **UI**: Jetpack Compose (BOM `2024.10.01`), Material 3, Material Icons Extended, Navigation Compose `2.8.3`
- **Data & Networking**: Room `2.6.1`, DataStore Preferences `1.1.1`, OkHttp `4.12.0`, `kotlinx.serialization` `1.7.3`, Coroutines `1.9.0`
- **Testing**: JUnit `4.13.2`, `kotlinx-coroutines-test`, OkHttp `MockWebServer`

## Building & Testing Locally

### Command line

```bash
# Run local JVM unit tests
./gradlew :app:testDebugUnitTest

# Build debug APK
./gradlew :app:assembleDebug

# Install onto a connected device or emulator
./gradlew :app:installDebug
```

### Android Studio

1. Open the repository root in Android Studio (Meerkat or newer with JDK 17+).
2. Let Gradle sync using the included wrapper (`gradle/wrapper/gradle-wrapper.properties`).
3. Run the `app` configuration or execute unit tests under `app/src/test/`.

### Testing `ACTION_PROCESS_TEXT`

1. **Editable text**: Type and highlight text in Notes or Messages, tap the overflow menu (`⋮`) in the selection toolbar, choose **Quillwise**, select a tool, and tap **Replace**.
2. **Read-only text**: Highlight text in Chrome or a PDF reader, choose **Quillwise**, select a tool, and tap **Copy**.

## Release Signing & Build

Release builds enable R8 minification and resource shrinking (`isMinifyEnabled = true`, `isShrinkResources = true`) using `app/proguard-rules.pro`.

`app/build.gradle.kts` reads upload signing credentials from either environment variables or a gitignored `keystore.properties` file in the repository root:

```properties
storeFile=path/to/upload-keystore.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=YOUR_KEY_ALIAS
keyPassword=YOUR_KEY_PASSWORD
```

Equivalent environment variables: `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD`. Never commit `.jks`, `.keystore`, or `keystore.properties` files.

```bash
./gradlew :app:bundleRelease
```

### Pre-Release Checklist

1. Smoke-test the minified APK/AAB on a physical device across Wi-Fi and mobile data.
2. Verify key encryption, **Test connection**, streaming responses, **Network check**, usage gauge updates, and `ACTION_PROCESS_TEXT` Replace/Copy flows.
3. Verify light and dark themes plus Room history search and deletion.
4. Keep your Play Store privacy policy and Data Safety disclosure aligned with direct device-to-provider BYO-key requests and optional on-device history.

## Project Structure

```text
app/src/main/java/com/quillwise/app/
├── AppContainer.kt              # Manual DI container, OkHttp client, DNS, and stores
├── MainActivity.kt              # App entry point and navigation host
├── QuillwiseApp.kt              # Application bootstrap
├── data/
│   ├── ai/                      # Provider adapters, routing, dual-stack DNS, SSE, diagnostics, usage models
│   ├── diff/                    # Inline word-diff engine
│   ├── local/                   # Android Keystore key store, DataStore settings/usage, Room history
│   └── prompt/                  # Prompt templates, tool instructions, input validation & escaping
└── ui/
    ├── components/              # Tool picker, options sheet, mode controls, diff/result view, usage gauge
    ├── editor/                  # Standalone editor screen & ViewModel
    ├── history/                 # Local history screen & ViewModel
    ├── processtext/             # ACTION_PROCESS_TEXT bottom-sheet activity & ViewModel
    ├── settings/                # Provider/key setup, usage breakdown, network check screen & ViewModel
    └── theme/                   # Material 3 theme, typography, and colors

app/src/test/java/com/quillwise/app/
├── data/ai/                     # Provider, routing, dual-stack DNS, SSE, and usage/diagnostics tests
├── data/diff/                   # WordDiffTest
├── data/local/                  # CryptoHelperTest
├── data/prompt/                 # PromptEngineTest
└── ui/                          # EditorViewModelTest and ProcessTextViewModelTest
```
