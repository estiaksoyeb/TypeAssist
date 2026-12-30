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
  - `app/src/main/cpp/tinyasr_jni.cpp`: exposes `transcribe` (file API) and `sessionCreate`, `sessionPush`, `sessionFinish`, `sessionFree` (session API), currently passing `"en"`.
  - `app/src/debug/kotlin/com/typeassist/app/voice/TinyAsrNative.kt` & `TinyAsrSessionState.kt`: JNI wrapper + `commit`/`replace`/`partial`/`eou` accumulator + word `join` formatter.
- **Debug assets & test screen**:
  - `app/src/debug/assets/`: `en-ru-uk.tzf`, `silero_vad.onnx`, `sample_en.wav` (kept out of `release` builds and uncommitted).
  - `app/src/debug/kotlin/com/typeassist/app/voice/TinyAsrTester.kt`: first-use copy to `filesDir/tinyasr_test` + 16 kHz mono PCM16 WAV parser + file API runner.
  - `app/src/debug/kotlin/com/typeassist/app/voice/TinyAsrTestScreen.kt` (wired via `DebugVoiceEntry` in `HomeScreen.kt` / `TypeAssistApp.kt`, with release no-op stubs in `app/src/release/`): includes the `"Floating Voice Buttons"` toggle (`TinyAsrDebugPrefs`), Accessibility Service & `RECORD_AUDIO` status warnings/actions, live dictation box, and WAV `Transcribe` test.
- **Audio capture & controller**:
  - `app/src/debug/kotlin/com/typeassist/app/voice/TinyAsrLiveController.kt`: dual-mode (`DictationMode.Live` and `DictationMode.Record`) controller using `AudioRecord` (`VOICE_RECOGNITION`, 16 kHz mono PCM16, 1600-sample / 100 ms `READ_BLOCKING` chunks → `FloatArray`) on `TinyAsrAudioThread`, decoupled via an unbounded `LinkedBlockingQueue` to `TinyAsrSessionThread` (all `session*` calls on one thread). Enforces one active session at a time (`globalBusy` + `nativeSessionLock`), supports `cancel(notify)` with `currentRunId` late-callback suppression, and verified background capture while Chrome is foregrounded on Android 13.
- **Floating control, visibility, insertion & trigger isolation**:
  - `app/src/debug/kotlin/com/typeassist/app/voice/FloatingVoiceOverlay.kt`: draggable `TYPE_ACCESSIBILITY_OVERLAY` pill (`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL`) with `Live`, `Rec`, `✓`, `✕`, `Loading…`, `Stopping…`, `Processing…` states and persisted `(x, y)` position.
  - `app/src/debug/res/xml/accessibility_service_config.xml`: enables `flagInputMethodEditor` in debug builds.
  - `app/src/debug/AndroidManifest.xml`: declares `RECORD_AUDIO` in debug builds only.
  - `app/src/debug/kotlin/com/typeassist/app/voice/DebugVoiceBridge.kt`:
    - Shows overlay when a non-password editable node has `FOCUS_INPUT` **or** `TYPE_INPUT_METHOD` window is visible (debounced `50 ms` / `150 ms`); hides when neither is true or screen is locked (`ACTION_SCREEN_OFF` / `KeyguardManager`), except while recording/processing; never shows for password fields (`isPassword` or `EditorInfo` password `inputType`).
    - Inserts at cursor/selection while preserving surrounding text and ignoring `isShowingHintText`; throttles Live writes to ~4 Hz (`250 ms`); restores original text & selection on `✕`.
    - Manual edit (`LiveFieldEditDetector.isManualFieldEdit` for typing, deleting, or pasting, guarded by `350 ms` `writeGraceUntilMs` + `recentProgrammaticTexts`) stops Live mode immediately, leaves edits untouched, does not copy to clipboard, and shows `"Live typing stopped"`.
    - Field switching or failed insertion detaches and copies transcript to clipboard (+ toast).
    - Record-mode fallback (`insertWithFallback`) for non-`ACTION_SET_TEXT` apps (such as Termux): tries Android 13+ `service.inputMethod?.currentInputConnection?.commitText(...)`, then clipboard + `ACTION_PASTE`, then clipboard + toast; strips newlines for `com.termux*` without pressing Enter. Live mode in Termux does not crash and copies to clipboard on Stop.
  - `app/src/main/kotlin/com/typeassist/app/service/MyAccessibilityService.kt`: delegates lifecycle/events to `DebugVoiceBridge` and suppresses TypeAssist text triggers via `DebugVoiceBridge.shouldIgnoreTextEvent(...)`.
- **Automated tests**:
  - JVM unit tests: `TinyAsrSessionStateTest`, `LiveTypingEditDetectionTest`.
  - Instrumented tests: `TinyAsrSessionInstrumentedTest` (100 ms chunk session vs file API match), `LiveTypingStopInstrumentedTest` (silent cancel + late callback suppression + immediate restart), `LiveSilence30sInstrumentedTest` (30 s mid-dictation pause keeps session alive).

### Partly Done
- **End-to-end cross-app verification**: automated builds, unit tests, and instrumented tests pass, and basic chat/notes behavior was observed, but full manual checks across Termux (`commitText` vs `ACTION_PASTE`), Claude, Notes, Chrome, password fields, and pause/manual-edit flows are still pending user confirmation.
- **Background microphone support**: proven on Android 13 directly from `MyAccessibilityService` (no `FOREGROUND_SERVICE_MICROPHONE` service needed on API 33); Android 14+ (API 34+) behavior is untested.

### Left to Do (not yet built)
- Productionize voice modules from `app/src/debug/` to `app/src/main/` (gated by Settings config instead of debug-only bridge/prefs).
- Language parameterization in JNI/Kotlin (removing hardcoded `"en"`), plus optional `tinyasr_set_threads` / `tinypar.tpar` / `tinylid.bin`.
- Model catalog & downloader (`TinyCatalog`, `VoiceModelStore`: download `.tzf.gz`, SHA-256 verify, gunzip to `filesDir`, SAF import, delete) and shipping `silero_vad.onnx` + third-party license notices in main assets.
- `VoiceConfig` in `AppConfig`, `SettingsScreen` "Voice Dictation" section, `VoiceModelsScreen`, and `RECORD_AUDIO` permission request flow in main manifest/UI.
- Integration with TypeAssist Undo (`originalTextCache` / `overlayManager.showUndoButton`) and History (`HistoryManager`), plus optional AI cleanup post-processing (`performAICall`).
- Recording safety caps (e.g. 10-minute max limit) and optional audio/haptic cues.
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

1. **Verify current debug prototype across target apps**
   - *Done when*: Hand tests pass in Termux (`Rec` → `✓` prompt insertion without Enter, `Live` no-crash), Claude, Notes, Chrome (Omnibox + web form), password fields (control stays hidden), 30 s pause mid-dictation, manual edit stop (`"Live typing stopped"`), and existing TypeAssist triggers.
2. **Parameterize language & JNI options**
   - *Done when*: `TinyAsrNative.transcribe` and `sessionCreate` accept a `lang: String` parameter instead of hardcoding `"en"`, and `tinyasr_set_threads` (or big-core pinning) is benchmarked on-device.
3. **Promote core voice engine from `src/debug` to `src/main`**
   - *Done when*: `TinyAsrNative`, `TinyAsrSessionState`, `TinyAsrLiveController`, `FloatingVoiceOverlay`, and the voice bridge live in `src/main`, debug-only test assets/screens stay in `src/debug`, and `RECORD_AUDIO` (plus `flagInputMethodEditor`) are properly scoped in `src/main`.
4. **Add `VoiceConfig` and Settings UI**
   - *Done when*: `AppConfig` stores `VoiceConfig` (enabled, model pack, language, optional AI cleanup & prompt), `SettingsScreen` toggles the floating control on/off cleanly, and `BackupManager` round-trips old and new configs.
5. **Build `TinyCatalog` & `VoiceModelStore`**
   - *Done when*: Users can download, SHA-256 verify, gunzip, import (SAF), switch, and delete `.tzf` model packs in `filesDir/voice/models/` with progress UI, and `silero_vad.onnx` + third-party notices (`Apache-2.0` / `MIT`) are packaged in `src/main/assets/`.
6. **Add Undo / History & optional AI cleanup**
   - *Done when*: Final inserted text from `Live`/`Rec` integrates with `HistoryManager` and `Undo` (when enabled), and optional `performAICall` cleanup replaces the inserted span on success or preserves raw text on failure without firing triggers.
7. **Add Android 14+ microphone FGS (if needed) & recording limits**
   - *Done when*: Recording from background/other apps is verified on Android 14+ (via a `FOREGROUND_SERVICE_MICROPHONE` service if OS blocks `AccessibilityService` mic capture there) and long recordings stop gracefully at a configured max duration (e.g. 10 min).
8. **Release build & regression check**
   - *Done when*: `./gradlew test assembleFullRelease assembleFdroidRelease` passes, ProGuard keeps JNI entry points, and release APKs contain no debug test WAV/model assets.

---

## 6. Decisions Needed From You

1. **Floating control UI (`Live` + `Rec` vs single button & preview card)**: Keep the current two-button pill (`Live` and `Rec`) writing straight into the field, or merge into one mode / add the §4.3 floating live-preview card for apps where `ACTION_SET_TEXT` doesn't work?
2. **Termux Live mode**: Keep Termux as `Record`-only insertion (`commitText` on `✓`, clipboard on `Live`), or also stream `Live` via `AccessibilityInputConnection.commitText()`?
3. **Model packs & language selection**: Ship download UI for `en-ru-uk` only at first or the full 38-pack `TinyCatalog`? And use a manual language picker only in v1, or include `tinylid.bin` (`4.4 MB`) for `"auto"` language detection?
4. **TinyPAR (`tinypar.tpar`, `0.8 MB`)**: Bundle and load `tinypar.tpar` for automatic line/paragraph formatting?
5. **AI cleanup & Undo/History**: Include optional AI post-processing (`performAICall`) and TypeAssist Undo/History integration in v1, or defer to a later milestone?
6. **Android 14+ microphone FGS**: Add a `FOREGROUND_SERVICE_MICROPHONE` service proactively now, or wait until we test on an Android 14+ device?
7. **ABI scope**: Keep `arm64-v8a` only (matching `app/build.gradle`) or also build `x86_64` for x86_64 emulators?
