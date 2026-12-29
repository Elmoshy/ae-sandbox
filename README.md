# AE Speaker v2

A clean, modular rewrite inspired by **Audio Share**'s calm architecture, extended with the exact extras you wanted:

- **PC → Phone audio:** Raw UDP (`48481`) via **WASAPI Loopback** directly from your normal Windows speakers (no VB-CABLE needed, optional auto-mute of PC speakers while streaming).
- **Phone Apps → PC speakers:** Android `AudioPlaybackCapture` over UDP → **WASAPI Render** directly to PC speakers (no VB-CABLE needed).
- **Phone Mic → PC apps (optional):** UDP → `CABLE Input` (VB-CABLE) only for microphone input so it never conflicts with PC playback.
- **PC Control tab:** Windows master volume slider, mute, media keys (`Prev` / `Play-Pause` / `Next`), `Lock`, `Screen Off`, and `Sleep`.
- **Live Keyboard tab:** Character-by-character typing (Arabic & English) and instant Backspace via common-prefix diffing over low-latency TCP (`48480`) + shortcut strip (`Enter`, `Tab`, `Esc`, arrows, `Ctrl+A/C/V/Z`, `Alt+Tab`).
- **Auto-Discovery:** One-tap LAN/USB scan on UDP `48482` (no TLS cert gymnastics, no pairing loops, no web server).

## Structure

- `pc/` — Lightweight Rust CLI server (`aespeaker-server.exe`)
  - `src/protocol.rs` — 12-byte UDP header codec + unit tests
  - `src/discovery.rs` — UDP `48482` auto-discovery responder
  - `src/audio_out.rs` — PC → Phone WASAPI Loopback (continuous phase resampler)
  - `src/audio_in.rs` — Phone Apps → PC speakers & Phone Mic → VB-CABLE (bounded 125 ms ring)
  - `src/control.rs` — Master volume, mute, media keys, lock/screen-off/sleep
  - `src/keyboard.rs` — `SendInput` Unicode, Backspace bursts, named keys, combos
  - `src/main.rs` — CLI entrypoint & TCP `48480` NDJSON server
- `android/` — Zero-dependency pure Android SDK + Kotlin app (AMOLED dark/lime, 3 tabs)
- `docs/PROTOCOL.md` — Full wire protocol reference
- `scripts/` — Windows PowerShell 5.1 autostart/status helpers
- `.github/workflows/` — Ready-to-run CI builds for Windows EXE and Android APK

## Quick Start

1. Push this folder to a GitHub repo (or a new branch) to run **Build Windows Server** and **Build Android APK** in GitHub Actions.
2. On Windows, run `aespeaker-server.exe` (or `scripts\install-autostart.ps1` for a hidden logon task). Allow TCP `48480` and UDP `48481-48482` on Private networks.
3. Install `AESpeaker-v2.apk` on your phone, tap **بحث تلقائي**, select your PC, and enjoy!
