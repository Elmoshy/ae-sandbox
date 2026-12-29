# Æ SANDBOX

A clean, modular rewrite inspired by **Audio Share**'s calm architecture, extended with the exact extras you wanted:

- **PC → Phone audio:** Raw UDP (`48481`) via **WASAPI Loopback** directly from your normal Windows speakers (no VB-CABLE needed, optional auto-mute of PC speakers while streaming).
- **Phone Apps → PC speakers:** Android `AudioPlaybackCapture` over UDP → **WASAPI Render** directly to PC speakers (no VB-CABLE needed).
- **Phone Mic → PC apps (optional):** UDP → `CABLE Input` (VB-CABLE) only for microphone input so it never conflicts with PC playback. Both VB-CABLE endpoints remain enabled (option a) because disabling `CABLE Input` would break `Phone Mic → PC` rendering.
- **Per-direction quality & buffer tuning:** Collapsible settings rows for sample rate (`16k` / `24k` / `32k` / `44.1k` / `48k`), mono/stereo, `frameMs`, and `bufferMs` persisted per direction.
- **PC Control tab:** Windows master volume slider with percentage in the header, mute, media keys (`Prev` / `Play-Pause` / `Next`), `Lock`, `Screen Off`, and `Sleep`.
- **Live Keyboard tab:** Character-by-character typing (Arabic & English) and instant Backspace via common-prefix diffing over low-latency TCP (`48480`) with auto-reconnect, acks, and shortcut strip. Windows UIPI blocks injected input into elevated (Run as administrator) windows unless `aespeaker-server.exe` is also run elevated.
- **Self-installing Windows tray server (no scripts):** Windowless GUI subsystem build with a single-instance mutex (`Global\` with `Local\` fallback), self-verifying Task Scheduler registration (`AESpeakerV2Server`), crash guard (5 crashes in 10 min → safe mode in tray), silent VB-CABLE install helper (when `VBCABLE_Setup_x64.exe` is placed beside the exe), system tray menu (`Start with Windows`, `Install VB-CABLE`, log path, `Open log`, `Status`, `Restart` in safe mode, `Quit`), and rotated logs at `%LOCALAPPDATA%\AESpeaker\server.log` (1 MB rotation).
- **Live Camera tab (TCP `48483`):** Capture a photo directly on the phone, preview it, and send it straight into `%USERPROFILE%\Pictures\Æ SANDBOX\` (customizable subfolder, auto-created if missing) with an optional auto-send toggle and Windows tray confirmation balloon.
- **Phone Apps → PC stutter fix:** Pre-buffer gate before draining to WASAPI, larger packet channel queue, raised `AudioRecord` thread priority (`THREAD_PRIORITY_AUDIO`), and a longer active-stream timeout.
- **Notification controls:** Pause/resume, full disconnect, and laptop mute toggle directly from the lock screen notification.

## Structure

- `pc/` — Lightweight Rust tray server (`aespeaker-server.exe`)
  - `src/protocol.rs` — 12-byte UDP header codec + unit tests
  - `src/discovery.rs` — UDP `48482` auto-discovery responder (cached device probe)
  - `src/audio_out.rs` — PC → Phone WASAPI Loopback
  - `src/audio_in.rs` — Phone Apps → PC speakers & Phone Mic → VB-CABLE
  - `src/control.rs` — Master volume, mute, media keys, lock/screen-off/sleep
  - `src/keyboard.rs` — `SendInput` Unicode, Backspace bursts, named keys, combos
  - `src/autostart.rs` — Self-verifying Task Scheduler XML + HKCU Run fallback
  - `src/guard.rs` — Crash guard (`run.json`, `guard.json`, safe mode, `EXIT` logs)
  - `src/vbcable.rs` — Silent VB-CABLE installer wrapper
  - `src/log.rs` — Rotated file logger + `%LOCALAPPDATA%\AESpeaker\` paths
  - `src/photo.rs` — TCP `48483` photo receiver saving atomically to `%USERPROFILE%\Pictures\<folder>\`
  - `src/tray.rs` — Raw Win32 `Shell_NotifyIconW` system tray icon, `Open Pictures`, and balloons
  - `src/main.rs` — Single-instance windowless entrypoint, `--elevated-setup`, `--status`, TCP `48480` NDJSON server
- `android/` — Zero-dependency pure Android SDK + Kotlin app (AMOLED dark/lime, `AeBottomBar`, `AeSettingRow`, `AeSlider`, `AeSwitch`)
- `docs/PROTOCOL.md` — Full wire protocol reference
- `.github/workflows/` — Ready-to-run CI builds for Windows EXE and Android APK

## Quick Start

1. Push this folder to a GitHub repo (`main` branch) to run **Build Windows Server** and **Build Android APK** in GitHub Actions.
2. Unpack `AESpeaker-v2-Windows.zip` into a permanent folder (not `Downloads` or `Temp`). Right-click `aespeaker-server.exe` → **Run as administrator** once to register `AESpeakerV2Server` and optionally install VB-CABLE (if `VBCABLE_Setup_x64.exe` is beside the exe). Future runs need no admin prompt, and no PowerShell scripts are required.
3. Install `AESpeaker-v2.apk` on your phone, tap **بحث تلقائي**, select your PC, and enjoy!

## Notes

- **VB-CABLE endpoints:** This build keeps both `CABLE Input` and `CABLE Output` enabled (option a) so `Phone Mic → PC` works normally. Windows provides no supported API to hide an enabled playback endpoint.
- **Logs & status:** `%LOCALAPPDATA%\AESpeaker\server.log`, `status.json`, `setup.json`, `config.json`, `guard.json`.
