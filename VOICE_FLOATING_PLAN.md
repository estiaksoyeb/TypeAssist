# Plan: Voice Floating Buttons — On-Device & Cloud Dictation in TypeAssist

Status: **Implemented in `src/main` on branch `wip/voice-typing` (source-built F-Droid compliant native engine + cloud-downloaded models + speech server setup)**.

Based on `rustemar/voice-keyboard` model management & server architecture, adapted to TypeAssist's Jetpack Compose Material 3 UI and Accessibility Service.

---

## 1. Goal & Scope

When an editable non-password field has input focus **or** the keyboard (`TYPE_INPUT_METHOD`) is visible, TypeAssist shows a small draggable floating voice control via `TYPE_ACCESSIBILITY_OVERLAY` (no `SYSTEM_ALERT_WINDOW`, never steals input focus):

- **On-Device Mode (`Live` + `Rec`)**:
  - **Live mode (`Live`)**: Streams 100 ms PCM16 chunks via `tinyasr_session_*`, writing words at ~4 Hz while speaking. Manual keyboard edits stop Live mode immediately with `"Live typing stopped"`.
  - **Record mode (`Rec` → `✓`)**: Captures audio and transcribes on confirm via `tinyasr_file_*`, then inserts via `ACTION_SET_TEXT`, Android 13+ `AccessibilityInputConnection.commitText()`, `ACTION_PASTE`, or clipboard fallback.
- **Cloud Speech Server Mode (`Voice` → `✓`)**:
  - Uploads captured WAV audio to OpenAI-compatible `/audio/transcriptions` (Groq, OpenAI, Mistral, OpenRouter, custom Whisper servers) or `/chat/completions` audio (Google Gemini), with optional **"No API key needed"** mode and 3-second connect-budget failover to a backup server profile.
- **Cancel (`✕`)**: Cancels capture/upload/AI cleanup and restores original field text & selection in Live mode.
- **Zero bundled binaries/models**: Fresh installs contain no prebuilt `.so` in git and no `.tzf`, `.onnx`, `.tpar`, or `.wav` assets in the APK. Native code compiles from SHA-256 verified Rust + C++ sources at build time; models and Silero VAD are downloaded from cloud on demand (or imported via SAF).

Non-goal:
- Not an IME / keyboard.

---

## 2. TinyASR Revision & Source-Only Build Baseline

- **Pinned TinyASR revision**: `c2e03f26442ab2e4b9e14c3919a85eede2f86d84` (`Apache-2.0`), prepared and SHA-256 checked against [tools/tinyasr/sources.sha256](tools/tinyasr/sources.sha256) by [tools/tinyasr/prepare.py](tools/tinyasr/prepare.py).
- **Header (source of truth)**: `include/tinyasr.h` (**API version 10**).
- **Source-only Gradle integration**: [tools/build-tinyasr.sh](tools/build-tinyasr.sh) builds `libtinyasr.a` (`--offline --release --features c-api --target aarch64-linux-android`, LTO) and links [app/src/main/cpp/tinyasr_jni.cpp](app/src/main/cpp/tinyasr_jni.cpp) into `app/build/tinyasr/jniLibs/arm64-v8a/libtinyasr_jni.so` (`0x4000` 16 KB ELF `LOAD` alignment, `-static-libstdc++`, exported symbols verified via `llvm-nm`). Hooked automatically via `:app:buildTinyAsrNative` before `merge*JniLibFolders`.
- **Cloud weights**:
  - 38 TinyASR packs pinned from `TelegramMessenger/TinyASR` (`7a22af6ecb5b28aab96afb92be6b528b079a4d7d`) with compressed `.tzf.gz` byte size + SHA-256 + exact expanded byte count in [TinyCatalog.kt](app/src/main/kotlin/com/typeassist/app/voice/TinyCatalog.kt).
  - Silero VAD (`silero_vad.onnx`, `2,204,103` bytes, SHA-256 `f6f4407b...`) downloaded automatically from cloud on first model install (or imported via SAF, also accepting Silero v5 `1a153a22...`).
  - Optional TinyPAR (`tinypar.tpar`, `809,036` bytes, SHA-256 `0a1d94dd...`) downloadable on demand.
  - Third-party plain-text license notices packaged in [app/src/main/assets/third_party_notices.txt](app/src/main/assets/third_party_notices.txt).

---

## 3. Implementation Status

### Done
- **Source-only build & F-Droid readiness**:
  - Removed all prebuilt `.so` and bundled `.tzf`/`.onnx`/`.wav` assets from `src/`.
  - `dependenciesInfo { includeInApk = false; includeInBundle = false }` enabled in [app/build.gradle](app/build.gradle).
  - ProGuard keep rules added for JNI entry points and GSON responses in [app/proguard-rules.pro](app/proguard-rules.pro).
  - CI workflows updated (`.github/workflows/preview.yml`, `build.yml`, `pre-release.yml`, `release.yml`) to provision Rust `aarch64-linux-android` alongside NDK 27.
- **Production config, manifest & permissions**:
  - [AppConfig.kt](app/src/main/kotlin/com/typeassist/app/data/AppConfig.kt): `VoiceConfig` & `SpeechServerProfile` with `normalizeAppConfig()` backward-compatible migration and `.tabak` [BackupManager.kt](app/src/main/kotlin/com/typeassist/app/utils/BackupManager.kt) round-trip support.
  - [AndroidManifest.xml](app/src/main/AndroidManifest.xml) (`RECORD_AUDIO`), [accessibility_service_config.xml](app/src/main/res/xml/accessibility_service_config.xml) (`flagInputMethodEditor`), and [PermissionsScreen.kt](app/src/main/kotlin/com/typeassist/app/ui/screens/PermissionsScreen.kt) (optional Microphone row).
- **Cloud Model Management**:
  - [TinyCatalog.kt](app/src/main/kotlin/com/typeassist/app/voice/TinyCatalog.kt) (38 pinned packs), [LanguagePlan.kt](app/src/main/kotlin/com/typeassist/app/voice/LanguagePlan.kt) (75+ searchable language codes + display names + smart pack suggestion), [VoiceModelStore.kt](app/src/main/kotlin/com/typeassist/app/voice/VoiceModelStore.kt) (`noBackupFilesDir/voice`, resumable HTTP `Range` `.part` downloads, HuggingFace HTTPS allowlist, 16 MiB free-space guard, `.import` SAF staging, `cleanInterruptedImports`, SHA-256 verification, delete), and [VoiceSpeedBenchmark.kt](app/src/main/kotlin/com/typeassist/app/voice/VoiceSpeedBenchmark.kt).
- **Cloud Speech Server & Failover**:
  - [SpeechProviderPresets.kt](app/src/main/kotlin/com/typeassist/app/voice/cloud/SpeechProviderPresets.kt) (Groq, OpenAI, Mistral, OpenRouter, Google Gemini, Custom), [WavAudioWriter.kt](app/src/main/kotlin/com/typeassist/app/voice/cloud/WavAudioWriter.kt), and [SpeechServerClient.kt](app/src/main/kotlin/com/typeassist/app/voice/cloud/SpeechServerClient.kt) (`/audio/transcriptions`, `/chat/completions`, `noApiKeyNeeded`, `testConnection` silent WAV probe, and 3-second connect-budget `PrimaryUnavailableException` backup failover).
- **Engine, Floating Control & Production UI**:
  - [TinyAsrNative.kt](app/src/main/kotlin/com/typeassist/app/voice/TinyAsrNative.kt), [TinyAsrSessionState.kt](app/src/main/kotlin/com/typeassist/app/voice/TinyAsrSessionState.kt), [TinyAsrLiveController.kt](app/src/main/kotlin/com/typeassist/app/voice/TinyAsrLiveController.kt) (`Live`, `Record`, `ServerRecord` + configurable max recording cap), [FloatingVoiceOverlay.kt](app/src/main/kotlin/com/typeassist/app/voice/FloatingVoiceOverlay.kt) (mode-aware `OnDevice` / `Server` pill), [VoiceAccessibilityBridge.kt](app/src/main/kotlin/com/typeassist/app/voice/VoiceAccessibilityBridge.kt) (focus/IME gating, password exclusion, manual edit stop, Termux `commitText`/`ACTION_PASTE` + newline strip, History/Undo, AI cleanup).
  - [VoiceStudioScreen.kt](app/src/main/kotlin/com/typeassist/app/ui/screens/VoiceStudioScreen.kt) wired into [TypeAssistApp.kt](app/src/main/kotlin/com/typeassist/app/ui/TypeAssistApp.kt), [HomeScreen.kt](app/src/main/kotlin/com/typeassist/app/ui/screens/HomeScreen.kt), and [SettingsScreen.kt](app/src/main/kotlin/com/typeassist/app/ui/screens/SettingsScreen.kt).
- **Tests**:
  - 10 JVM unit test suites (34 tests) passing via `./gradlew testFullDebugUnitTest` covering `AppConfigVoiceMigrationTest`, `SpeechServerClientTest`, `TinyCatalogTest`, `LanguagePlanTest`, `VoiceModelStoreTest`, `TinyAsrSessionStateTest`, `LiveTypingEditDetectionTest`, `TinyAsrControllerCapTest`, `ResponseCleanerTest`, `UtilityBeltTest`.

### Remaining Verification / Optional Follow-Ups
1. **GitHub Actions Preview Build (`preview.yml`) & Release APK Inspection**
   - *Done when*: CI compiles both `full` and `fdroid` release variants cleanly with Rust + NDK, R8 preserves JNI methods, and built APKs contain source-built `libtinyasr_jni.so` with zero model/WAV assets.
2. **Hands-On Phone Verification**
   - *Done when*: Fresh install starts with no models/server configured; cloud model download + pause/resume + SHA-256 verification succeeds; live/record/server dictation work across Notes, Chat, Chrome, and Termux (`commitText`); password fields stay hidden; and cloud Speech Server test connection + failover succeed.
3. **Android 14+ Background Mic Verification**
   - *Done when*: Verified on an API 34+ device (adding a `FOREGROUND_SERVICE_MICROPHONE` service only if OS restricts `AccessibilityService` mic capture on API 34+).
