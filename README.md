# Quillwise (Android)

**Quillwise** (`com.quillwise.app`) is a standalone native Android writing assistant built with **Kotlin**, **Jetpack Compose**, and **Material 3**. It works both as a full editor app and directly inside other apps via Android's native **`ACTION_PROCESS_TEXT`** text-selection menu, calling the **Gemini Interactions API** directly with your own API key.

## Features

* **Standalone Editor** — Responsive single-pane layout on phones and split two-pane layout on tablets/landscape (`>= 600dp`), with live character counter (`0 / 8,000`), paste, undo, copy, clear, and inline word diff toggle.
* **`ACTION_PROCESS_TEXT` Bottom Sheet** — Highlight text in almost any Android app, tap **Quillwise** in the selection toolbar, and transform it in place. Starts idle so no text is sent until you tap a tool chip. Shows **Replace** for editable text and **Copy** for read-only text, plus **Open in editor**.
* **7 Core Writing Tools** — *Rephrase, Fix grammar, Synonyms, Antonyms, Summarise, Explain, Define*.
* **9 Grammarly-Style Paraphrasing Modes** — *Standard, Fluency, Formal, Casual, Shorten, Expand, Creative, Simple, Academic*, each returning 5 distinct options with *"More like this"* refinement.
* **AI Humanizer** — 3 intensity levels (*Light, Balanced, Deep*) × 3 styles (*Natural, Conversational, Editorial*) designed to improve natural cadence and strip stiff AI clichés while preserving facts and meaning, with toggleable inline diff highlighting.
* **On-Device Privacy & Security**
  * BYO Gemini API key encrypted with **Android Keystore (AES-256-GCM)**.
  * Sends `"store": false` to Gemini's Interactions API on every request.
  * HTTPS-only (`network_security_config.xml`), `android:allowBackup="false"`, and backup exclusion rules for prefs and Room database.
  * Optional local History stored in Room (toggleable in Settings, searchable, deletable).
  * User text is wrapped in `<user_text>...</user_text>` delimiters with closing-tag escaping to guard against prompt injection.

## Getting a Gemini API Key

1. Open [Google AI Studio](https://aistudio.google.com/apikey) and create an API key.
2. Google AI Studio creates **Authorization (auth) keys** by default (restricted to the Generative Language API). Note that Gemini rejects unrestricted standard keys.
3. Open **Quillwise → Settings**, paste your key, tap **Save key**, then **Test connection**.

Models supported:
* `gemini-helium` *(default — balanced quality & speed)*
* `gemini-3.5-flash-lite` *(fastest for quick edits)*

## Building Locally

> **Note:** This project was authored in an offline sandbox without access to `dl.google.com` / Maven Central, so Gradle wrapper download, compilation, and unit tests have not been executed yet in this environment.

### Option 1: Android Studio (recommended)
1. Open `/home/antigravity/quillwise` in Android Studio (Ladybug / Meerkat or newer with JDK 17/21).
2. Let Android Studio sync Gradle and generate the wrapper.
3. Run unit tests: `./gradlew testDebugUnitTest`
4. Build debug APK: `./gradlew assembleDebug`
5. Install to a connected device or emulator: `./gradlew installDebug`

### Option 2: Command line
```bash
cd quillwise
gradle wrapper --gradle-version 8.10.2
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Requires `ANDROID_HOME` with `platforms;android-36` and `build-tools;35.0.0` (or adjust `compileSdk` in `app/build.gradle.kts`).

## Testing `ACTION_PROCESS_TEXT`

1. **Editable text:** Open Notes / Messages / any text box, type a sentence, highlight it, open the overflow menu (`⋮`) in the selection toolbar, and tap **Quillwise**. Pick a tool and tap **Replace**.
2. **Read-only text:** Highlight text in Chrome / a PDF viewer, choose **Quillwise**, pick a tool, and tap **Copy**.

## Ready-to-Deploy Release Checklist

1. Create an upload keystore outside the repository (never commit `.jks` / `.keystore` files or passwords):
   ```bash
   keytool -genkey -v -keystore quillwise-upload.jks -keyalg RSA -keysize 2048 -validity 10000 -alias quillwise
   ```
2. Configure signing via Android Studio (**Build → Generate Signed App Bundle / APK**) or environment-backed `signingConfigs` in `app/build.gradle.kts`.
3. Build the minified release bundle (`isMinifyEnabled = true`, `isShrinkResources = true`, rules in `app/proguard-rules.pro`):
   ```bash
   ./gradlew bundleRelease
   ```
4. Smoke-test the minified APK/AAB on a physical device (Settings key encryption, `Test connection`, streaming SSE, `ACTION_PROCESS_TEXT` replace/copy, Room history search/clear, light/dark themes) before uploading to Play Console.
5. Prepare a short privacy policy / Play Data Safety disclosure noting that text is sent directly from the user's device to Google's Gemini API using the user's own key with `store: false`, and that history is stored solely on-device if enabled.
