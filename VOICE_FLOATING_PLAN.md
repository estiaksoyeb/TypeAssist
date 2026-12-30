# Plan: Voice Floating Buttons — On-Device Dictation in TypeAssist

Status: **WIP on branch `wip/voice-typing` (debug-only prototype implemented; productization remaining)**.

Based on study of `rustemar/voice-keyboard` and TypeAssist's codebase, adapted to the current TinyASR C API and actual device behavior observed during implementation.

---

## 1. Goal & Current Scope

When an editable non-password field has input focus **or** the keyboard (`TYPE_INPUT_METHOD`) is visible, TypeAssist shows a small draggable floating voice control via `TYPE_ACCESSIBILITY_OVERLAY` (no `SYSTEM_ALERT_WINDOW`, never steals input focus):

- **Live mode (`Live`)**: Streams audio in ~100 ms chunks via `tinyasr_session_*`, writing words into the focused field at ~4 Hz while speaking. A manual keyboard edit (typing, deleting, or pasting) stops Live mode immediately, leaves the user's edits untouched, and shows `"Live typing stopped"`.
- **Record mode (`Rec` → `✓`)**: Captures audio and transcribes the full recording on confirm via `tinyasr_file_*`, then inserts via `ACTION_SET_TEXT`, Android 13+ `AccessibilityInputConnection.commitText()`, `ACTION_PASTE`, or clipboard fallback.
- **Cancel (`✕`)**: Cancels recording/processing and restores the original field text & selection in Live mode.

Non-goals:
- Not a keyboard / IME.
- No server-based speech recognition (TinyASR runs on-device).

---

## 2. TinyASR Revision & Build Baseline

Pinned source & artifacts (one revision across the whole project):
- **TinyASR source**: `/root/tinyasr-src` at commit `c2e03f26442ab2e4b9e14c3919a85eede2f86d84`
- **TinyASR license**: `Apache-2.0` ([LICENSE](/root/tinyasr-src/LICENSE)), compatible with TypeAssist's `GPLv3` ([LICENSE](LICENSE)).
- **Header (source of truth)**: `/root/tinyasr-src/include/tinyasr.h` (**API version 10**).
- **VAD**: `silero_vad.onnx` (Silero VAD v5/v6, MIT, ~2.2 MB).
- **Model tested**: `en-ru-uk.tzf` (uncompressed, ~37 MB / 38,257,705 bytes).
- **Target ABI**: `arm64-v8a` only (matches `app/build.gradle`), 16 KB ELF `LOAD` alignment (`-Wl,-z,max-page-size=16384`), `-static-libstdc++`.

### C API Used (Version 10, `include/tinyasr.h`)
```c
tinyasr_models  *tinyasr_load_file(const char *asr_path, const char *vad_path, char *err, size_t err_len);
void             tinyasr_free(tinyasr_models *m);
int              tinyasr_set_para_file(tinyasr_models *m, const char *para_path, char *err, size_t err_len); // optional TinyPAR
void             tinyasr_set_threads(tinyasr_models *m, uint32_t threads);

// File API (used by Record mode and WAV test):
tinyasr_file    *tinyasr_file_new(const tinyasr_models *m, const char *lang, uint32_t beam /*0=default 4*/, char *err, size_t err_len);
void             tinyasr_file_push(tinyasr_file *f, const float *pcm, size_t n); // mono 16 kHz float [-1, 1]
void             tinyasr_file_finish(tinyasr_file *f);
const char      *tinyasr_file_next(tinyasr_file *f);   // JSON array of {"text","start","end",["join":true]}, NULL when done
void             tinyasr_file_free(tinyasr_file *f);

// Session API (used by Live mode):
tinyasr_session *tinyasr_session_new(const tinyasr_models *m, const char *lang, double (*clock)(void), uint32_t beam, int low_cpu, char *err, size_t err_len);
const char      *tinyasr_session_push(tinyasr_session *s, const float *pcm, size_t n);
const char      *tinyasr_session_finish(tinyasr_session *s); // returns JSON array of commit / replace / partial / eou events
void             tinyasr_session_free(tinyasr_session *s);   // free session before models
```
Notes from `tinyasr.h`:
- **One language per recognition**: `tinyasr_session_new` and `tinyasr_file_new` take a single language code (never `NULL`, `""`, or a comma-separated list).
- **Word joining**: Words are joined with spaces unless `"join": true` is present (in which case no space precedes that word).

---

## 3. Implementation Status (Checked Against Current Code)

### Done
- **Native build & JNI**:
  - `tools/build-tinyasr.sh`: builds `libtinyasr.a` (`cargo build --release --features c-api --target aarch64-linux-android`) and links `app/src/main/cpp/tinyasr_jni.cpp` into `app/src/main/jniLibs/arm64-v8a/libtinyasr_jni.so` (16 KB aligned, `-static-libstdc++`, depends only on `liblog`, `libdl`, `libm`, `libc`).
  - `app/src/main/cpp/tinyasr_jni.cpp`: exposes `getModelLanguages`, `transcribe` (file API), and `sessionCreate`/`sessionPush`/`sessionFinish`/`sessionFree` (session API), parameterized with `lang`, `threads` (`pin_to_big_cores()` + `tinyasr_set_threads`), and optional `paraPath` (`tinyasr_set_para_file`). On `sample_en.wav` (`emulator-5554`), auto big-core pinning (`threads=0`) reduced decode time from `1211.9 ms` (`1` thread) to `823.4 ms`.
  - `app/src/debug/kotlin/com/typeassist/app/voice/TinyAsrNative.kt` & `TinyAsrSessionState.kt`: JNI wrapper + `commit`/`replace`/`partial`/`eou` accumulator + word `join` formatter.
- **Debug assets, prefs & test screen**:
  - `app/src/debug/assets/`: `en-ru-uk.tzf`, `silero_vad.onnx`, `sample_en.wav` (kept out of `release` builds and uncommitted).
  - `app/src/debug/kotlin/com/typeassist/app/voice/TinyAsrDebugPrefs.kt`: stores active model pack, selected language, thread mode (`0` = Auto big cores), max recording limit (`600 s`), TinyPAR toggle (`false`), History/Undo toggle (`true`), AI cleanup toggle (`false`) & prompt, floating toggle, and overlay position.
  - `app/src/debug/kotlin/com/typeassist/app/voice/TinyAsrTester.kt`: WAV parser, model language probing (`probeModelLanguages`), and file API runner.
  - `app/src/debug/kotlin/com/typeassist/app/voice/TinyAsrTestScreen.kt` (wired via `DebugVoiceEntry` in `HomeScreen.kt` / `TypeAssistApp.kt`, with release no-op stubs in `app/src/release/`): includes the `"Floating Voice Buttons"` toggle, Accessibility Service & `RECORD_AUDIO` status warnings/actions, Language & Threads chips, Max recording cap chips, History/Undo & AI cleanup toggles, Model Pack / TinyPAR catalog & SAF import UI, live dictation box, and WAV `Transcribe` test.
- **Model catalog & store (debug)**:
  - `app/src/debug/kotlin/com/typeassist/app/voice/TinyCatalog.kt` & `VoiceModelStore.kt`: 37-pack TinyASR catalog, `.tzf.gz` download with progress + gzip extraction + native `tinyasr_load_file` validation, SAF `.tzf` import, model switching/deletion, and optional `tinypar.tpar` download + toggle under `filesDir/voice/`.
- **Audio capture & controller**:
  - `app/src/debug/kotlin/com/typeassist/app/voice/TinyAsrLiveController.kt`: dual-mode (`DictationMode.Live` and `DictationMode.Record`) controller using `AudioRecord` (`VOICE_RECOGNITION`, 16 kHz mono PCM16, 1600-sample / 100 ms `READ_BLOCKING` chunks → `FloatArray`) on `TinyAsrAudioThread`, decoupled via an unbounded `LinkedBlockingQueue` to `TinyAsrSessionThread` (all `session*` calls on one thread). Supports `language`, `threads`, `paraPath`, and `maxDurationSec` (default `600 s` / 10 min with graceful finish preserving captured audio), enforces one active session at a time (`globalBusy` + `nativeSessionLock`), supports `cancel(notify)` with `currentRunId` late-callback suppression, and verified background capture while Chrome is foregrounded on Android 13.
- **Floating control, visibility, insertion, Undo/History & AI cleanup**:
  - `app/src/debug/kotlin/com/typeassist/app/voice/FloatingVoiceOverlay.kt`: draggable `TYPE_ACCESSIBILITY_OVERLAY` pill (`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL`) with `Live`, `Rec`, `✓`, `✕`, `Loading…`, `Stopping…`, `Processing…`, and `Polishing…` states and persisted `(x, y)` position.
  - `app/src/debug/res/xml/accessibility_service_config.xml`: enables `flagInputMethodEditor` in debug builds.
  - `app/src/debug/AndroidManifest.xml`: declares `RECORD_AUDIO` in debug builds only.
  - `app/src/debug/kotlin/com/typeassist/app/voice/DebugVoiceBridge.kt`:
    - Shows overlay when a non-password editable node has `FOCUS_INPUT` **or** `TYPE_INPUT_METHOD` window is visible (debounced `50 ms` / `150 ms`); hides when neither is true or screen is locked (`ACTION_SCREEN_OFF` / `KeyguardManager`), except while recording/processing/cleaning; never shows for password fields (`isPassword` or `EditorInfo` password `inputType`).
    - Inserts at cursor/selection while preserving surrounding text and ignoring `isShowingHintText`; throttles Live writes to ~4 Hz (`250 ms`); restores original text & selection on `✕`.
    - Manual edit (`LiveFieldEditDetector.isManualFieldEdit` for typing, deleting, or pasting, guarded by `350 ms` `writeGraceUntilMs` + `recentProgrammaticTexts`) stops Live mode immediately, leaves edits untouched, does not copy to clipboard, and shows `"Live typing stopped"`.
    - Field switching or failed insertion detaches and copies transcript to clipboard (+ toast).
    - Record-mode fallback (`insertWithFallback`) for non-`ACTION_SET_TEXT` apps (such as Termux): tries Android 13+ `service.inputMethod?.currentInputConnection?.commitText(...)`, then clipboard + `ACTION_PASTE`, then clipboard + toast; strips newlines for `com.termux*` without pressing Enter. Live mode in Termux does not crash and copies to clipboard on Stop.
    - Integrates with `HistoryManager` (`insertedText` saved when enabled) and TypeAssist `Undo` overlay (`allowEmptyUndoCache` restores even originally-empty `ACTION_SET_TEXT` fields), plus optional `performAICall` post-processing (`AiCleaning` / `"Polishing…"` state, raw fallback on error or blank response, cancellable on `✕` or manual edit).
  - `app/src/main/kotlin/com/typeassist/app/service/MyAccessibilityService.kt`: delegates lifecycle/events to `DebugVoiceBridge` (plus Undo/History and AI cleanup callbacks; release build uses no-op stubs) and suppresses TypeAssist text triggers via `DebugVoiceBridge.shouldIgnoreTextEvent(...)`.
- **Automated tests**:
  - JVM unit tests: `TinyAsrSessionStateTest`, `LiveTypingEditDetectionTest`, `TinyCatalogTest`, `TinyAsrControllerCapTest`.
  - Instrumented tests: `TinyAsrSessionInstrumentedTest` (language probing + thread benchmark + 100 ms chunk session vs file API match), `LiveTypingStopInstrumentedTest` (silent cancel + late callback suppression + immediate restart), `LiveSilence30sInstrumentedTest` (30 s mid-dictation pause keeps session alive).

### Partly Done
- **End-to-end cross-app verification**: automated builds, unit tests, and instrumented tests pass, and basic chat/notes behavior was observed, but full manual checks across Termux (`commitText` vs `ACTION_PASTE`), Claude, Notes, Chrome, password fields, pause/manual-edit flows, catalog download/SAF import, AI cleanup, and History/Undo are still pending user confirmation.
- **Background microphone support**: proven on Android 13 directly from `MyAccessibilityService` (no `FOREGROUND_SERVICE_MICROPHONE` service needed on API 33); Android 14+ (API 34+) behavior is untested.

### Left to Do (Productionization — deferred while keeping voice debug-only)
- Promote core voice modules from `app/src/debug/` to `app/src/main/` (`VoiceConfig` in `AppConfig`, `SettingsScreen` section, `BackupManager` round-trip, third-party license notices, `silero_vad.onnx` in main assets, `RECORD_AUDIO` + `flagInputMethodEditor` in main manifest/config).
- Optional `tinylid.bin` (`4.4 MB`) integration for `"auto"` language detection if desired, plus optional audio/haptic cues.
- Verify background capture on Android 14+ (add `FOREGROUND_SERVICE_MICROPHONE` service if OS restricts `AccessibilityService` mic capture on API 34+).
- Release build & ProGuard verification once voice moves to `main`.

---

## 4. Divergences From Original Plan (Code & Later Decisions Win)

1. **TinyASR revision & model decompression**: Uses `c2e03f2` (API v10, Apache-2.0) and `tinyasr_load_file` directly on uncompressed `.tzf` + on-disk `silero_vad.onnx`, rather than `39021c53` or native `gzopen`.
2. **Two-button floating control (`Live` + `Rec`)**: Current code uses a two-button draggable pill (`Live` and `Rec`, switching to `■ Live`/`✓` + `✕`) instead of a single mic button + floating live-preview card.
3. **Visibility trigger**: Shows whenever an editable non-password field is focused **or** `TYPE_INPUT_METHOD` is visible (excluding password fields), rather than `TYPE_VIEW_FOCUSED` only.
4. **Manual edit behavior in Live mode**: A manual keyboard edit (typing, deleting, pasting) **immediately stops** the mic & session, returns the pill to `Idle`, leaves the user's edit untouched, does **not** copy to clipboard, and toasts `"Live typing stopped"` (rather than continuing to record to clipboard). Field switching still detaches to clipboard.
5. **Non-`ACTION_SET_TEXT` insertion (Termux)**: Uses `AccessibilityInputConnection.commitText()` → `clipboard + ACTION_PASTE` → `clipboard + toast`, stripping newlines for terminals instead of only `ACTION_SET_TEXT`.
6. **Foreground service**: No `VoiceSessionService` exists yet because `MyAccessibilityService` captured real audio directly on Android 13.

---

## 5. Remaining Work (Small Steps)

1. **Verify debug prototype & new controls across target apps**
   - *Done when*: Hand tests pass in Termux (`Rec` → `✓` prompt insertion without Enter, `Live` no-crash), Claude, Notes, Chrome (Omnibox + web form), password fields (control stays hidden), 30 s pause mid-dictation, manual edit stop (`"Live typing stopped"`), language/model pack switching, TinyPAR formatting, max recording cap, History/Undo, AI cleanup, and existing TypeAssist triggers.
2. **Optional `tinylid` / cues (if desired)**
   - *Done when*: Decision is finalized on whether to include `tinylid.bin` (`4.4 MB`) for `"auto"` language detection or audio/haptic cues.
3. **Promote core voice engine from `src/debug` to `src/main`**
   - *Done when*: `TinyAsrNative`, `TinyAsrSessionState`, `TinyAsrLiveController`, `FloatingVoiceOverlay`, `TinyCatalog`, `VoiceModelStore`, and the voice bridge live in `src/main` with `VoiceConfig` in `AppConfig` + `SettingsScreen` + `BackupManager`, third-party notices + `silero_vad.onnx` in `src/main/assets/`, and `RECORD_AUDIO` + `flagInputMethodEditor` in `src/main` (keeping sample WAV/test screen in `src/debug`).
4. **Add Android 14+ microphone FGS (if needed)**
   - *Done when*: Background mic capture from another app is verified on Android 14+ (or handled via a `FOREGROUND_SERVICE_MICROPHONE` service if OS blocks `AccessibilityService` capture on API 34+).
5. **Release build & regression check**
   - *Done when*: `./gradlew test assembleFullRelease assembleFdroidRelease` passes, ProGuard keeps JNI entry points, and release APKs contain no debug test WAV/model assets.

---

## 6. Open Decisions & Simple Defaults Currently Used

- **Two-button pill (`Live` + `Rec`)**: Kept (`Live` streams into the focused field; `Rec` transcribes on `✓` with `commitText`/`ACTION_PASTE` fallback). Can be tuned/simplified later.
- **Termux Live mode**: Kept `Record`-only insertion for terminals (`commitText` on `✓`, clipboard on `Live`). Can add live `commitText` streaming later if needed.
- **Model catalog & language selection**: Full 37-pack `TinyCatalog` + bundled `en-ru-uk.tzf` default (`"en"` default language, auto big-core threads `0`, manual chip selector populated by `getModelLanguages`). Manual language picker used instead of `tinylid.bin`.
- **TinyPAR (`tinypar.tpar`, `0.8 MB`)**: Opt-in (off by default, downloadable on the debug screen without inflating APK size).
- **Recording cap**: Default `600 s` (`10m`), tunable (`2m`, `5m`, `10m`, `No limit`) on the debug screen.
- **History, Undo & AI cleanup**: `History & Undo` enabled by default (`true`); `AI cleanup` disabled by default (`false`) with editable default prompt (`"Fix grammar, punctuation, and capitalization of this voice transcript. Return only the cleaned text."`).
- **Android 14+ FGS & ABI**: Deferred `FOREGROUND_SERVICE_MICROPHONE` (Android 13 tested working directly) and kept `arm64-v8a` only.
