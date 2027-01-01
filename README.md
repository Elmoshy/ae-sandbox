# Æ SANDBOX

**Turn your phone into an extension of your Windows PC.**

Æ SANDBOX connects Android and Windows over your local network, bringing audio, device controls, keyboard input and camera capture together in one lightweight desktop-and-mobile companion.

[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](#requirements)
[![Windows](https://img.shields.io/badge/Windows-10%2F11-0078D4?logo=windows&logoColor=white)](#requirements)
[![Version](https://img.shields.io/badge/release-1.0.0-9BFF3B)](https://github.com/Elmoshy/ae-sandbox/releases/latest)

## What it does

- **PC audio to phone** — Listen to your Windows system audio on your Android device using WASAPI loopback and low-latency UDP streaming.
- **Phone audio to PC** — Route supported Android app playback to your Windows speakers.
- **Phone microphone to PC** — Send the phone microphone to Windows applications through the supported virtual-audio route.
- **Live keyboard** — Type from your phone into Windows, including Arabic and English text, backspace and common shortcuts.
- **PC controls** — Adjust system volume, mute, control media playback, lock the computer, turn off the display or request sleep.
- **Camera transfer** — Capture a photo on the phone and send it directly to a folder on the PC.
- **Audio tuning** — Adjust supported sample rates, channel mode and buffering for each audio direction.
- **Automatic discovery** — Find the PC on the local network without manually entering its address.
- **Windows tray service** — Keep the receiver available from the system tray, with startup and status options.

## Downloads

Get the Android APK and the Windows installer from the **[Æ SANDBOX latest release](https://github.com/Elmoshy/ae-sandbox/releases/latest)**.

| Platform | Package |
| --- | --- |
| Android | [`AE-SANDBOX.apk`](https://github.com/Elmoshy/ae-sandbox/releases/download/latest/AE-SANDBOX.apk) |
| Windows | [`AESandbox-Setup.exe`](https://github.com/Elmoshy/ae-sandbox/releases/download/latest/AESandbox-Setup.exe) |
| Windows portable | [`AE-SANDBOX-Windows.zip`](https://github.com/Elmoshy/ae-sandbox/releases/download/latest/AE-SANDBOX-Windows.zip) |

The same three files are attached to every versioned release (tags beginning with `v`), so a fixed download link keeps working.

## Requirements

### Android
- Android 8.0 (API 26) or later.
- Phone and PC connected to the same local network for automatic discovery and streaming.
- Android's audio playback capture is subject to the source app's capture policy; some apps do not allow their audio to be captured.

### Windows
- Windows 10 or Windows 11, 64-bit.
- A working audio device.
- Windows Firewall permission for local-network communication when prompted.
- VB-CABLE is required for the phone-microphone-to-PC virtual input route. Other audio directions use Windows audio interfaces directly.

## Getting started

1. Download and install the Windows setup package.
2. Install the APK on your Android phone.
3. Open Æ SANDBOX on both devices.
4. Make sure both devices are connected to the same local network.
5. Use automatic discovery on the phone and select your PC.
6. Open the feature tab you want and start using it.

If automatic discovery cannot find the PC, check that both devices are on the same network and that Windows Firewall allows Æ SANDBOX.

## Project layout

```text
android/                 Android application (Kotlin)
pc/                      Windows companion service (Rust)
docs/                    Protocol and technical documentation
installer/               Windows installer definition
.github/workflows/       Automated Android and Windows builds
```

## Build pipeline

The project uses GitHub Actions to test and build the Windows companion and Android APK. Pushes to the default branch run the build workflows; version tags beginning with `v` can be used for versioned releases.

## Privacy and network

Æ SANDBOX is designed for communication between your own devices over a local network. Audio, keyboard, control and camera data are sent between the paired phone and PC using the project's local communication protocols. Keep the devices on a trusted network and review Windows Firewall permissions before use.

## License

See the repository's license file for the terms that apply to this project.
