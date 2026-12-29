# ÆSpeaker v2

A clean, modular rewrite inspired by **Audio Share**'s calm architecture, extended with the exact extras you wanted:

- **PC → Phone audio:** Raw UDP (`48481`) via **WASAPI Loopback** directly from your normal Windows speakers (no VB-CABLE needed, optional auto-mute of PC speakers while streaming).
- **Phone Apps → PC speakers:** Android `AudioPlaybackCapture` over UDP → **WASAPI Render** directly to PC speakers (no VB-CABLE needed).
- **Phone Mic → PC apps (optional):** UDP → `CABLE Input` (VB-CABLE) only for microphone input so it never conflicts with PC playback.
- **Per-direction quality & buffer tuning:** Independent sample rate (`16k` / `24k` / `32k` / `44.1k` / `48k`), mono/stereo, `frameMs`, and `bufferMs` settings persisted per direction.
- **PC Control tab:** Windows master volume slider, mute, media keys (`Prev` / `Play-Pause` / `Next`), `Lock`, `Screen Off`, and `Sleep`.
- **Live Keyboard tab:** Character-by-character typing (Arabic & English) and instant Backspace via common-prefix diffing over low-latency TCP (`48480`) with auto-reconnect, acks, and shortcut strip (`Enter`, `Tab`, `Esc`, arrows, `Ctrl+A/C/V/Z`, `Alt+Tab`). Windows UIPI blocks injected input into elevated (Run as administrator) windows unless `aespeaker-server.exe` is also run elevated.
- **Hidden Windows tray server:** Windowless GUI subsystem build with a single-instance mutex, system tray icon (`Status`, `Open log`, `Quit`), live tooltip, and rotated logs at `%LOCALAPPDATA%\AESpeaker\server.log` (1 MB rotation).
- **Auto-Discovery:** One-tap LAN/USB scan on UDP `48482` (no TLS cert gymnastics, no pairing loops, no web server).

## Structure

- `pc/` — Lightweight Rust tray server (`aespeaker-server.exe`)
  - `src/protocol.rs` — 12-byte UDP header codec + unit tests
  - `src/discovery.rs` — UDP `48482` auto-discovery responder (cached device probe)
  - `src/audio_out.rs` — PC → Phone WASAPI Loopback (continuous phase resampler, frame splitting)
  - `src/audio_in.rs` — Phone Apps → PC speakers & Phone Mic → VB-CABLE (configurable ring buffer)
  - `src/control.rs` — Master volume, mute, media keys, lock/screen-off/sleep
  - `src/keyboard.rs` — `SendInput` Unicode, Backspace bursts, named keys, combos, foreground diagnostics
  - `src/log.rs` — Rotated file logger + `%LOCALAPPDATA%\AESpeaker\` paths
  - `src/tray.rs` — Raw Win32 `Shell_NotifyIconW` system tray icon
  - `src/main.rs` — Single-instance windowless entrypoint, `--status` / `--help` console attach, TCP `48480` NDJSON server
- `android/` — Zero-dependency pure Android SDK + Kotlin app (AMOLED dark/lime, custom `AeSlider` & `AeSwitch`, 3 tabs)
- `docs/PROTOCOL.md` — Full wire protocol reference
- `scripts/` — Windows PowerShell 5.1 autostart/status helpers
- `.github/workflows/` — Ready-to-run CI builds for Windows EXE and Android APK

## Quick Start

1. Push this folder to a GitHub repo (or a new branch) to run **Build Windows Server** and **Build Android APK** in GitHub Actions.
2. On Windows, run `aespeaker-server.exe` (or `scripts\install-autostart.ps1` for a hidden logon task). Control it from the system tray icon or inspect `%LOCALAPPDATA%\AESpeaker\server.log`. Allow TCP `48480` and UDP `48481-48482` on Private networks.
3. Install `AESpeaker-v2.apk` on your phone, tap **بحث تلقائي**, select your PC, and enjoy!
