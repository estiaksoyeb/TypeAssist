# Plan: Voice Floating Button — whisperflow-style dictation in TypeAssist

Status: **plan only** (no code written yet). Written after studying
[rustemar/voice-keyboard](https://github.com/rustemar/voice-keyboard) (cloned to
`/tmp/opencode/voice-keyboard`) and this repo.

## 1. Goal

When the user focuses an editable text field in **any app**, a small floating button appears
(whisperflow-like). Tapping it starts on-device speech recognition; **the user sees live what
they dictate** — words land in the field while speaking (streaming preview, replaced by
final text on stop). Optionally, the transcript is run through the
existing TypeAssist AI providers (Gemini / Cloudflare / Custom / local llama.cpp) with a
prompt such as "fix grammar/punctuation" before insertion. Everything is opt-in and toggleable in Settings.

Non-goals:
- Not a keyboard / IME (unlike Voice Keyboard, which replaces the user's keyboard and uses
  the Android `RecognitionService` / `InputMethodService` APIs).
- No server-based speech. Recognition stays on the phone (TinyASR).

## 2. What Voice Keyboard does and what we take from it

Voice Keyboard (rustemar) is a full dictation keyboard with GPLv3 + MIT parts. It uses
TinyASR on-device (`app/src/localPreview/.../local/TinyAsrEngine.kt`, `TinyCatalog.kt`,
`tools/local-asr/tinyasr/bridge.cpp`, `build.sh`, `prepare.py`) together with ONNX Runtime +
Silero VAD, whisper.cpp, GigaAM, Parakeet, Cohere Nano.

The parts worth copying/adapting (ideas and build recipe, not the whole app):

| Piece | Where in Voice Keyboard | What it does |
|---|---|---|
| Model catalogue | `TinyCatalog.kt` | 38 pinned HuggingFace packs with size, decompressed size and SHA-256; language → pack mapping; language-code remapping (`zh`→`zh-Hans`, `nb`→`no-Bokmål`, …) |
| Download / verify / store | `LocalModels.kt` (`ModelStore`), `LocalModels.download()` | `https://huggingface.co/TelegramMessenger/TinyASR/resolve/<pinned-rev>/models/<name>.tzf.gz`, verifies size + SHA-256, keeps the `.gz` in `noBackupFilesDir`, supports pause/resume |
| Native build | `tools/local-asr/tinyasr/build.sh` | Rust `cargo build --release --features c-api --target aarch64-linux-android`, then NDK clang++ links `bridge.cpp` + `libtinyasr.a` + `-lz` into `libvktinyasr.so` (JNI), 16 KB page alignment check |
| JNI bridge | `tools/local-asr/tinyasr/bridge.cpp` | `load_model()`: `gzopen` the `.tzf.gz`, decompress with a **pinned expanded size** (no trust in gzip trailer), `tinyasr_load(asr, asr_len, vad_onnx_bytes, vad_len, nullptr, 0)` (note: Voice Keyboard pins revision `39021c53…` where `tinyasr_load` takes 6 args and there is no `tinyasr_load_file`; our clone is newer — see Appendix A); `nativeDecode()`: open WAV, skip header, read PCM16 in 4096-sample blocks → float → `tinyasr_file_new(weights, lang, 4)` → `tinyasr_file_push()` → drain `tinyasr_file_next()` JSON word arrays → `tinyasr_file_finish()`; cancellation via atomic request id |
| Kotlin wrapper | `TinyAsrEngine.kt` | `transcribe(model, wav, language)`; serialized by `Mutex`; loads `libvktinyasr.so`; VAD bytes read from `assets/silero_vad.onnx` (sha-verified); builds text from JSON words (`join` flag controls spacing); whole model freed after every call |
| Audio format | `PcmUploadSource` / `PcmCaptureFile` (in Voice Keyboard) | Mono 16 kHz PCM16 WAV with a 44-byte header; `sampleCount` checked against `MAX_SECONDS` (600 s) |
| VAD model | `app/src/main/assets/silero_vad.onnx` (shared ONNX Runtime for recording endpointer) | The same `silero_vad.onnx` we already have in `/root/tinyasr/` on the chroot |

What we deliberately **skip**: the IME, the `RecognitionService`, recording UI, ONNX Runtime
(for the floating button we do not need live VAD — see §4.2), whisper/GigaAM/Parakeet
catalogues, the complex source-restore build pipeline (`SOURCE.md`).

Build requirement notes from Voice Keyboard: `minSdk 29` for on-device speech, `arm64-v8a`
only, `ndkVersion 29.x` for their build (we have NDK 27 in TypeAssist — TinyASR's C API does
not need ndk 29 specifically; 16 KB alignment is only needed for targetSdk 35 native libs on
Android 15+ — set linker flag `-Wl,-z,max-page-size=16384` anyway).

## 3. What TypeAssist already has that we reuse

| Existing piece | File | Reuse |
|---|---|---|
| Accessibility service (sees focused fields, can `ACTION_SET_TEXT`) | `service/MyAccessibilityService.kt` | Detect focus changes (`TYPE_VIEW_FOCUSED`, `TYPE_WINDOW_STATE_CHANGED`), insert final text via `pasteText(node, text)` (`ACTION_SET_TEXT` with the new full text) |
| Overlay infrastructure | `service/OverlayManager.kt` | `TYPE_ACCESSIBILITY_OVERLAY` windows (`FLAG_NOT_FOCUSABLE`, `FLAG_NOT_TOUCH_MODAL`) already used for loading, undo, preview, snippet picker. Add the floating button + recording pill with the same pattern |
| AI providers + `performAICall(config, prompt, userText)` | `MyAccessibilityService.kt:478`, `api/*.kt` (`AiProvider`) | Optional post-processing: pass transcript with a prompt built from `config.voice.aiCleanPrompt` (default: fix grammar + punctuation, keep meaning, return only text) |
| Config storage + backup | `data/AppConfig.kt` (Serializable, stored as `config_json` in `GeminiConfig` prefs), `utils/BackupManager.kt` | Add a `VoiceConfig` field (defaults preserved; Gson tolerates missing fields) |
| Settings UI | `ui/screens/SettingsScreen.kt` (`GeneralSettingsTab`) | Add "Voice Dictation" section: enable floating button, model manager, language, AI cleanup toggle |
| Local LLM (llama.cpp JNI) | `cpp/CMakeLists.txt`, `cpp/native-lib.cpp`, `api/LocalLlmClient.kt` | Post-processing can already use the existing local model; no new work |
| Permissions | Manifest: `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `POST_NOTIFICATIONS` | Add `RECORD_AUDIO` + `FOREGROUND_SERVICE_MICROPHONE` (Android 14+) — needed only while recording |
| Native build | `app/src/main/cpp/CMakeLists.txt` (CMake, arm64-v8a) | Audio capture can be Kotlin `AudioRecord` (no native change needed). TinyASR is a Rust static lib → separate prebuilt `.so` per ABI as in Voice Keyboard |

## 4. Design

```
Focus on EditText (any app)
        │  TYPE_VIEW_FOCUSED  (accessibility service)
        ▼
OverlayManager: show floating mic button (draggable, bottom-right, TYPE_ACCESSIBILITY_OVERLAY)
        │  tap
        ▼
VoiceSession (foreground service, FGS type microphone)
  ├─ AudioRecord 16 kHz mono PCM16 → WAV file (max 10 min) AND float32 chunks every 100 ms
  ├─ chunk → tinyasr_session_push → events → live preview in field / preview card
  ├─ live level meter on the pill; tap again → stop
        ▼
during recording: every ~100 ms  tinyasr_session_push(pcm) → partial / commit events
        │  → partial text shown live in the field (ACTION_SET_TEXT) or preview card
        ▼  on Stop: tinyasr_session_finish() → final words
TinyAsrEngine (session API, JNI → libtaasr.so = Rust libtinyasr.a)
        ▼  transcript (string)
  ┌─ AI cleanup enabled? ──> performAICall(config.voiceCleanPrompt, transcript)  (optional)
  └─ no ────────────────────────────────────────────┐
                                                    ▼
MyAccessibilityService inserts text at the focused node:
  read node text + selection → newText = before + transcript + after → ACTION_SET_TEXT
  save undo snapshot (existing originalTextCache / lastNode / showUndoButton)
```

### 4.1 Focus detection and button visibility
- In `onAccessibilityEvent`, handle `TYPE_VIEW_FOCUSED` and `TYPE_WINDOW_STATE_CHANGED`:
  check `rootInActiveWindow?.findFocus(FOCUS_INPUT)` + `node.isEditable`; skip if package is
  TypeAssist itself or a password field (`node.isPassword`).
- Show the button only when an editable field is focused and `config.voice.enabled`.
- Hide on `TYPE_WINDOW_CONTENT_CHANGED` where no editable focus, or after a timeout of no
  focus (e.g. 1.5 s), or when the keyboard is hidden if we can detect it cheaply (optional).
- The button: 48 dp circle, mic icon, semi-transparent, draggable (persist position in
  prefs), `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_NO_LIMITS` maybe; must NOT
  take input focus from the EditText. Window type `TYPE_ACCESSIBILITY_OVERLAY` — no
  `SYSTEM_ALERT_WINDOW` prompt needed because it comes from the accessibility service.
- "Whisperflow-like": floating pill of 3 states — idle (mic), recording (red pulsing dot +
  timer + stop), processing (spinner). A small "×" cancels. After insertion the pill shows
  "Inserted ✓" for ~1 s, then hides until the field loses/regains focus.

### 4.2 Capture
- `AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, CHANNEL_IN_MONO, PCM_16BIT)`;
  write raw PCM16 to `cacheDir/voice/<ts>.pcm` + 44-byte WAV header at stop (as in Voice
  Keyboard's `PcmUploadSource.read`: header + s16 samples).
- Recording in a foreground service with `FOREGROUND_SERVICE_TYPE_MICROPHONE`
  (`android:foregroundServiceType="microphone"`, permission
  `FOREGROUND_SERVICE_MICROPHONE`) so it keeps working while the user switches apps. Ask for
  `RECORD_AUDIO` on first tap (open an Activity or use the settings screen; the accessibility
  service cannot request runtime permissions itself).
- Silence/auto-stop: optional, later. v1 = tap to start / tap to stop; cap at 10 minutes
  (TinyASR limit in Voice Keyboard), auto-stop with beep + toast at 9:50.
### 4.3 Live streaming into the field (core requirement)

The user must see what they are dictating **while speaking**, not only after Stop.

- Use TinyASR's live session API, not the file API, for the dictation path:
  `tinyasr_session_new(models, lang, clock, beam=0, low_cpu=0, err, len)` →
  `tinyasr_session_push(session, pcm, n)` every ~100 ms (1600 samples of 16 kHz float32) →
  it returns a JSON array of events:
  - `{"type":"partial","open":[{"text":"Hello,","start":..,"end":..}],"tail":[...]}` —
    the in-progress words; **replace** the previous partial display with these.
  - `{"type":"commit","words":[...]}` — final words; **append** them.
  - `{"type":"eou","at":..,"p":..}` — end-of-turn score (can insert a space / new sentence).
  - at finish: `{"type":"replace","words":[...]}` (paragraph-formatted full text, when
    TinyPAR is set) and a final `eou`.
  This is the same protocol our chroot worker `native/stream_cli.c`, `tinyasr-serve.py`
  `/session/*`, and `web.html` (the page we built earlier) already use to show live text.
- Native bridge exposes `nativeSessionNew(...)`, `nativeSessionPush(id, floatArray)` →
  JSON bytes, `nativeSessionFinish(id)` → JSON bytes, `nativeSessionCancel(id)`.
  (Model loaded once per session; freed on finish, like the file path.)
- **How the preview reaches the field** (do both: A where it works, B as the guaranteed
  fallback and the full view):
  - **A. Write directly into the EditText while recording** — on every `commit`/`partial`
    update, rebuild the field text as `textBeforeDictation + committed + " " + partialOpen`
    and `ACTION_SET_TEXT` on the focused node. `textBeforeDictation` is the field's full
    original text (with selection collapsed at the cursor) captured when the user tapped
    the mic; the partial is recomputed from scratch each event so there is no flicker or
    cursor jump. At Stop the final text + AI cleanup (if on) replaces the whole region once.
    Undo restores `textBeforeDictation`. Risk: some apps (WebView, Compose text fields,
    password-like custom inputs) don't apply `ACTION_SET_TEXT` reliably → falls back to B
    for that field (remember per-package in prefs).
  - **B. Floating preview card (always works)** — a small non-focusable `TYPE_ACCESSIBILITY_OVERLAY`
    card attached above the pill showing the live text (committed + partial in a different
    color, like `web.html`), scrolling as it grows. Insert happens on Stop into the focused
    node; if the field is gone, the card's text is selectable + Copy button. This is the
    whisperflow-style "mini window".
  - UX detail: the pill itself shows a compact single-line preview (last ~8 words) plus the
    timer/mic level; tapping the pill (or the card's expand chevron) opens the full card.
- Throttle visible updates to ~4/sec (Coalesce events every ~250 ms; the session still gets
  every 100 ms chunk) so `ACTION_SET_TEXT` doesn't fight the IME; always apply the last
  event immediately on Stop.
- Interaction with AI cleanup: while recording, the field shows the **raw** partial text.
  On Stop: if AI cleanup is on, the committed region is replaced by the cleaned text when
  the response arrives (pill shows a spinner; on failure, keep the raw text). The text is
  never lost if the AI call fails.
- `partial` strings can end with `"..."` (end-of-turn head says the speaker continues) —
  keep as-is; join words with spaces, honor `join=true` (newline/paragraph words from
  TinyPAR).
- Phase plan: this is **v1**, not phase 2. File API (`tinyasr_file_*`) stays only for a
  non-streaming fallback/test path and for the model speed test.

### 4.4 Recognition engine (TinyASR)
- Model packs: reuse `TinyCatalog.kt` data (38 packs, pinned HF revision
  `7a22af6ecb5b28aab96afb92be6b528b079a4d7d` from Voice Keyboard; or our own pinned revision
  `main`; prefer the pinned one for reproducibility). Ship a reduced catalogue: `en-ru-uk`
  (33 MB) is the default; allow downloading others via list.
- Store: download the `.tzf.gz` once to `File(filesDir, "voice/models/<sha256>.bin")` with a
  `.part` file for resumable download (`Range` header), verify size + **SHA-256 of the `.gz`**
  before rename (pattern from `LocalModels.kt`/`ModelStore`). But do **not** decompress in
  Java: our current TinyASR revision has `tinyasr_load_file(tzf_path, vad_path, err, err_len)`
  which streams the uncompressed `.tzf` from disk one tensor at a time (no RAM copy), and
  `tinyasr_set_para_file()` for TinyPAR. So the native bridge either (a) builds `libtinyasr.a`
  from the same revision Voice Keyboard pins (older 4-arg `tinyasr_load`, gzip path) or
  (b) uses the current revision (which we built in `/root/tinyasr-src`) and in Kotlin
  gunzips the `.gz` into `filesDir/voice/models/<name>.tzf` (38 MB, checked against the
  pinned expanded size) and passes that path + `silero_vad.onnx` path to `tinyasr_load_file`.
  **Recommendation: (b)** — it matches the API we already have and tested; gunzip takes
  <1 s for 38 MB. The VAD file can then also stay on disk (no 2 MB byte array via JNI).
- Need `silero_vad.onnx` in `assets/` (2.2 MB; sha256
  `1a153a22f4509e292a94e67d6f9b85e8deb25b4988682b7e174c65279d8788e3`, already verified by
  Voice Keyboard). Decompress `.tzf.gz` in native with the pinned expanded size (`en-ru-uk`
  = 38 257 705 bytes) — the `.tzf` in `/root/tinyasr/en-ru-uk.tzf` has the same 38 257 705
  byte size, which confirms the mapping.
- Native lib: `libtinyasr_jni.so` (or `libtaasr.so`) built like Voice Keyboard:
  1. `cargo build --release --features c-api --target aarch64-linux-android` in
     `/root/tinyasr-src` (the sparse clone already has `src include`; add
     `rustup target add aarch64-linux-android`).
  2. Link `bridge.cpp` + `libtinyasr.a` + `-lz -llog -ldl -lm` with NDK clang++.
  3. Commit the built `.so`? No — better: keep `libtinyasr.a` in a separate Gradle task or
     check in the prebuilt `.so` under `app/src/main/jniLibs/arm64-v8a/` (F-Droid allows
     prebuilt libs if source is available; see §7). Simplest for a personal build: the
     build script produces `jniLibs/arm64-v8a/libtaasr.so`; document it in a `tools/` script
     `tools/build-tinyasr.sh` (adapted from `tools/local-asr/tinyasr/build.sh`).
- Kotlin: `TinyAsrEngine` (object, `Mutex`), `nativeDecode(id, modelPath, expandedBytes,
  vadBytes, audioPath, headerSize, samples, language, threads)`; language codes as in
  `TinyCatalog.decoder()` (`en`, `ru`, `uk`, remaps for zh/uz/nb…). Free the model after
  every call (Voice Keyboard does this; 38 MB decompress+load takes ~1–2 s on the phone —
  our chroot measurement was 6–7× realtime for decode).

### 4.5 Insertion
- The text goes into the focused node: `node.refresh()`; read `node.text` and
  `selectionStart/selectionEnd` (if `node.isEditable` + `node.text != null`):
  `newText = old.substring(0, selStart) + text + old.substring(selEnd)`; `pasteText(node, newText)`.
  If no selection info → append at end. `ACTION_SET_TEXT` is already used by TypeAssist for
  every trigger, so this is proven on the same devices.
- Save `originalTextCache`, `lastNode`, `undoCacheTimestamp`, history entry (same as
  `processAiResult`), show the existing undo button.
- Some apps (Chrome textareas, WebView, Gboard compose) need `ACTION_SET_TEXT` on the
  **input node** obtained from `findFocus(FOCUS_INPUT)`; refresh and retry once after a
  100 ms delay if it fails. (Same pattern as triggers today.)
- Special case: if the user tapped the button from a field that lost focus (e.g. the pill
  floated over the app and the field is gone), do nothing and show a toast.

### 4.6 AI post-processing (optional)
- Toggle `voice.aiCleanup` (default **off** — privacy/speed). When on:
  - `performAICall(config, config.voiceCleanPrompt, transcript) { result -> ... }` with default
    prompt: `"Fix spelling, grammar and punctuation of this dictated text. Keep the meaning, language and tone. Return only the corrected text."`
  - Uses the **existing** provider setting (`config.provider`: gemini/cloudflare/custom/local);
    for `local` it reuses `LocalLlmClient` + `llama.cpp` (already in the APK).
  - Fallback: if the AI call fails or returns empty → insert the raw transcript and toast.
  - Optional "preview before insert" for long text: reuse `overlayManager.showPreviewDialog`.
- Also: the existing trigger system still works on the inserted text (e.g. dictating
  "…polite" then `.polite`? no — triggers are typed; voice text may naturally end with a
  trigger, which is harmless).

### 4.7 UI / Settings
- `AppConfig` gets `var voice: VoiceConfig = VoiceConfig()`:
  ```kotlin
  data class VoiceConfig(
      var enabled: Boolean = false,          // show floating button on focus
      var modelPack: String = "en-ru-uk",    // TinyCatalog pack name
      var language: String = "auto",         // "en","ru","uk","auto" (auto = pack's first? see note)
      var aiCleanup: Boolean = false,        // run transcript through AI provider
      var aiCleanPrompt: String = "Fix spelling, grammar and punctuation of this dictated text. Keep the meaning, language and tone. Return only the corrected text.",
      var liveWriteThrough: Boolean = true,   // write partial text straight into the field (fallback: preview card)
      var buttonX: Int = 0, var buttonY: Int = 0, // persisted position
      var autoStopSilenceMs: Long = 0        // 0 = off
  ) : Serializable
  ```
  Note on `auto` language: TinyASR itself takes one language code (`en`/`ru`/`uk`); Voice
  Keyboard always passes a specific one. We can default to a specific one or add "auto" via
  `tinylid` (`tinylid.bin` 4.4 MB, C API `tinylid.h`) before decoding. v1: language picker
  only (en/ru/uk); v2: tinylid.
- Settings → new section **Voice Dictation**:
  - Enable floating button (master switch).
  - Model: list of packs with size, download/delete, progress bar, sha verification status
    (pattern from `LocalModels` + Voice Keyboard's model screen).
  - Language picker for the installed pack.
  - "Improve text with AI" switch + editable prompt + note "uses your AI provider in the AI
    Provider tab (Gemini / Cloudflare / Custom / local)". Off by default.
  - "Test dictation" button: opens a test field (like `TestScreen.kt` already does for
    triggers) to try the pill.
- Accessibility config: already `flagRetrieveInteractiveWindows|flagIncludeNotImportantViews`,
  events include `typeViewFocused|typeWindowStateChanged|typeWindowContentChanged`. Ensure
  `accessibility_flags="flagRequestFilterKeyEvents"` not needed.
- Manifest: add `<uses-permission android:name="android.permission.RECORD_AUDIO" />`,
  `<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE" />`;
  `VoiceSessionService` with `android:foregroundServiceType="microphone"`.
- `BackupManager` works automatically (AppConfig is serialized whole); old backups load with
  default `VoiceConfig`.

## 5. Step-by-step implementation order

1. **Native engine first (no UI)**
   a. `rustup target add aarch64-linux-android` (and `x86_64-linux-android` for the emulator);
      build `libtinyasr.a` for Android from `/root/tinyasr-src` (cargo target
      `aarch64-linux-android`, `--features c-api`).
   b. `tools/build-tinyasr.sh` + `app/src/main/cpp/tinyasr_jni.cpp` (adapted `bridge.cpp`,
      JNI on `com.typeassist.app.voice.TinyAsrNative`): file API **and** session API
      (`nativeSessionNew/Push/Finish/Cancel` returning the event JSON) + `tinyasr_set_para_file`.
   c. Put `silero_vad.onnx` in `app/src/main/assets/` (copy from `/root/tinyasr/silero_vad.onnx`);
      optionally `tinypar.tpar` (0.8 MB) for paragraphs.
   d. A debug screen that plays `sample_en.wav`/`sample_ru.wav` through the file API and
      through the session API, printing partial/commit events live.
2. **Model manager** (`VoiceModelStore`, `TinyCatalog` subset) + download to `filesDir/voice/models/`.
3. **Capture** (`VoiceSessionService`, `AudioRecord` 16 kHz mono PCM16, ring buffer → float32
   100 ms chunks + WAV file, FGS + mic permission flow).
4. **Live streaming pipeline**: session push loop → event parser (committed / partial /
   replace / eou) → `VoiceLiveText` state (committed words + current partial) emitted on the
   main thread at most 4×/s.
5. **Live preview UI**: pill with compact last-words preview + full preview card; and
   live write-through into the focused EditText (`textBeforeDictation + committed + partial`,
   `ACTION_SET_TEXT`) with per-package fallback to card-only.
6. **Floating pill** in `OverlayManager`: focus-driven show/hide, drag, tap-to-record/stop,
   states (idle / recording / processing / inserted), cancel.
7. **Final insert** via existing `pasteText` + undo/history (replaces the live region with
   the final text once).
8. **AI cleanup** toggle + prompt + fallback (reuse `performAICall`; replaces the region when
   the cleaned text arrives; raw text never lost).
9. **Settings UI** section + model list/download screen + permission entries.
10. **Polish**: silence auto-stop, auto-language via tinylid, haptics, sound cues, localization
    strings, tests, release notes.

## 6. Risks / open questions

- **GPL / licensing** (verified 30 Dec 2026): TypeAssist is GPLv3. The TinyASR repo LICENSE
  at the revision Voice Keyboard pins (`39021c53…`, the one we should build against) is
  **GPL-3.0**; the current upstream HEAD repository LICENSE is **Apache-2.0** (compatible
  with GPLv3); the HuggingFace model card for `TelegramMessenger/TinyASR` is tagged
  **apache-2.0**. So: pin the source revision and copy `tinyasr-LICENSE.txt` +
  `tinyasr-NOTICE.txt` from Voice Keyboard's `app/src/localPreview/assets/third_party/`,
  and note the HF model license in the notice. `silero_vad.onnx` is MIT (snakers4/silero-vad).
- **x86_64 emulator**: our phone emulator is x86_64 (innova30). TinyASR's C API builds for
  `x86_64-linux-android` too (Voice Keyboard supports it via `ARM64_ONLY=false`), so build
  both `arm64-v8a` and `x86_64` for dev; TypeAssist currently sets `abiFilters
  'arm64-v8a'` in `app/build.gradle`.
- **NDK version**: TypeAssist uses NDK 27.0.12077973; Voice Keyboard needed NDK 29 for 16 KB
  page alignment on Android 15. TinyASR C code is plain C/Rust → should link with 27; add
  `-Wl,-z,max-page-size=16384` to be safe.
- **`ACTION_SET_TEXT` on modern apps**: some fields are not editable via accessibility (e.g.
  some WebViews); fall back to `ACTION_PASTE` after setting the clipboard, or use
  `clipboard` + `paste` if `ACTION_SET_TEXT` fails.
- **Live write-through vs IME**: repeatedly `ACTION_SET_TEXT`-ing the focused field while
  the user could still interact is risky (cursor jumps, IME composition, fields with
  filters/length limits). Mitigations: only write when the node's text is still exactly
  what we last wrote (else stop live-writing and switch to the preview card), throttle to
  ~4 Hz, keep the pill/card as the always-working fallback. This is why the preview card is
  part of v1, not an add-on.
- **Battery**: accessibility service always running is already the case; the floating
  button is idle UI. Recording only during the session.
- **Model size vs download**: 33–38 MB per pack over mobile data; show a Wi-Fi hint /
  size in the button confirmation; allow import from file (like Voice Keyboard's "import
  model" via SAF) as an alternative to HF download.
- **Focus tracking on some OEMs / WebView**: `TYPE_VIEW_FOCUSED` may not fire for
  Compose/Flutter fields; rely on `TYPE_WINDOW_CONTENT_CHANGED` + `findFocus(FOCUS_INPUT)`
  where available, and keep the button visible while the IME is shown if detectable.
- **Gradle/NDK build**: TypeAssist's native libs are built with CMake + NDK 27; adding
  a prebuilt `libtaasr.so` to `jniLibs` needs no CMake change. `abiFilters 'arm64-v8a'` in
  `app/build.gradle` means an x86_64 emulator build needs that filter relaxed (dev).
- **`auto` language**: not supported by TinyASR directly (one language per recognition);
  needs `tinylid_detect` (4.4 MB `tinylid.bin`) before decoding, or a fixed language picker.
  Decide before step 9 (recommend: language picker in v1; tinylid in phase 2).

## 7. File map (expected changes)

```
app/src/main/
  AndroidManifest.xml                       + RECORD_AUDIO, FGS microphone, service decl
  assets/silero_vad.onnx                    new (from /root/tinyasr/silero_vad.onnx)
  assets/third_party/tinyasr-*              new notices
  cpp/tinyasr_jni.cpp                       new JNI bridge (adapted from Voice Keyboard bridge.cpp)
  jniLibs/arm64-v8a/libtaasr.so             built by tools/build-tinyasr.sh
  jniLibs/x86_64/libtaasr.so                (dev/emulator)
  kotlin/com/typeassist/app/voice/
    TinyAsrEngine.kt                        new (JNI wrapper: session API for live dictation, file API fallback, Mutex, JSON word joining)
    TinyCatalog.kt                          new (subset of Voice Keyboard's catalogue)
    VoiceModelStore.kt                      new (download, sha256, resume, import via SAF)
    AudioCapture.kt                         new (AudioRecord 16k mono PCM16 → WAV file + float chunks)
    VoiceSessionService.kt                  new (FGS microphone, session lifecycle)
    VoiceController.kt                      new (glue: capture → session push → live text → final insert → AI)
    VoiceLiveText.kt                        new (event parser: committed / partial / replace → display string)
  kotlin/com/typeassist/app/data/AppConfig.kt          + VoiceConfig
  kotlin/com/typeassist/app/service/OverlayManager.kt  + floating pill (states) / live preview card
  kotlin/com/typeassist/app/service/MyAccessibilityService.kt  + focus tracking, insert
  kotlin/com/typeassist/app/ui/screens/SettingsScreen.kt       + Voice Dictation section
  kotlin/com/typeassist/app/ui/screens/VoiceModelsScreen.kt    new (model manager)
tools/build-tinyasr.sh                      new build script (adapted from voice-keyboard)
```

## 8. Effort estimate

| Step | Effort |
|---|---|
| 1. Native build + JNI (file + session) + test screen | 1 day |
| 2. Model manager + download | 0.5 day |
| 3. Audio capture + FGS | 0.5 day |
| 4. Streaming pipeline (events → live text) | 0.5 day |
| 5. Live preview UI + live write-through | 1 day |
| 6. Floating pill + focus logic | 1 day |
| 7. Final insert + undo/history | 0.5 day |
| 8. AI cleanup | 0.5 day |
| 9. Settings + model UI | 1 day |
| **Total v1 (1–9)** | **~5–6 days** (streaming is part of v1, steps 4–5 ≈ 1.5 days) |

---

### Appendix A — TinyASR C API used by the bridge (from our `include/tinyasr.h`, version 10)

```c
// load from files: streams the .tzf from disk; silero_vad.onnx (v5 or v6) reads from its path
tinyasr_models *tinyasr_load_file(const char *asr_path, const char *vad_path, char *err, size_t err_len);
// or from memory (copied): tinyasr_load(asr, asr_len, vad, vad_len, err, err_len)
void tinyasr_free(tinyasr_models *);
uint32_t tinyasr_version(void);
uint32_t tinyasr_lang_count(const tinyasr_models *);
const char *tinyasr_lang(const tinyasr_models *, uint32_t i);
void tinyasr_set_threads(tinyasr_models *, uint32_t threads);
int  tinyasr_set_para_file(tinyasr_models *, const char *para_path, char *err, size_t err_len); // TinyPAR, optional
// whole recording, chunked, bounded RAM:
tinyasr_file *tinyasr_file_new(const tinyasr_models *, const char *lang, uint32_t beam /*4*/, char *err, size_t err_len);
void    tinyasr_file_push(tinyasr_file *, const float *pcm, size_t n);   // mono 16 kHz float [-1,1]
const char *tinyasr_file_next(tinyasr_file *);   // JSON array of {"text","start","end"} pieces, NULL = need more
void    tinyasr_file_finish(tinyasr_file *);     // then drain next until NULL
void    tinyasr_file_free(tinyasr_file *);
// live streaming (used for the live dictation preview): tinyasr_session_new/push/finish/free + tinyasr_session_set_context(title, desc, caption, score)
//   push/finish return JSON array of events: commit / replace / partial / eou
```

History note: Voice Keyboard (`bridge.cpp`) targets TinyASR revision
`39021c53…`, where `tinyasr_load()` took 4 arguments and the `.tzf.gz` was gunzipped in C.
Our clone (`/root/tinyasr-src`, HEAD `c2e03f2`) is newer: `tinyasr_load` takes `(asr, len,
vad, len, err, err_len)` and `tinyasr_load_file` / `tinyasr_set_para_file` exist.
Language ID: `tinylid_detect(lid_model, pcm, n, "en,ru,uk", lang_out, size, &p)` from
`include/tinylid.h` (`tinylid_load(bytes, len)`), model `tinylid.bin` (4.4 MB from HF).
TinyASR itself never guesses the language — a specific code must be passed.

### Appendix B — Hugging Face source pinned by Voice Keyboard

`https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d/models/<pack>.tzf.gz`
— each pack has size, expanded byte size and SHA-256 in `TinyCatalog.kt` (e.g. `en-ru-uk`:
33 400 935 bytes gz, 38 257 705 expanded, 5215d4e6…).
