# Æ SANDBOX Protocol

ÆSpeaker v2 separates control and audio cleanly on the local network (LAN or USB tethering).
The **Windows PC** is always the **server**; the **Android phone** is the **client**.

## Ports

- **TCP `48480`** — Control channel, PC volume/media/power commands, and real-time keyboard input (NDJSON, one UTF-8 JSON object per line `\n`).
- **UDP `48481`** — Raw low-latency PCM16LE audio in both directions.
- **UDP `48482`** — Auto-discovery broadcast responder.
- **TCP `48483`** — Direct photo transfer from phone camera to `%USERPROFILE%\Pictures\<folder>\`.

## Discovery (UDP `48482`)

Phone sends UTF-8 text:

```text
AESPEAKER_DISCOVER_V2
```

PC responds to the sender address with JSON:

```json
{
  "type": "announce",
  "name": "DESKTOP-XXXX",
  "tcpPort": 48480,
  "udpPort": 48481,
  "version": "2.0.0",
  "hasVbCable": true,
  "defaultOutput": "Speakers (Realtek Audio)"
}
```

## Audio Packet Format (UDP `48481`)

Fixed 12-byte header followed by interleaved `PCM16LE` samples:

| Byte offset | Size | Type | Description |
| :--- | :--- | :--- | :--- |
| `0` | 1 | `u8` | Protocol version (`2`) |
| `1` | 1 | `u8` | `stream_id`: `1` = PC→Phone, `2` = PhoneApps→PC Speakers, `3` = PhoneMic→PC VB-CABLE |
| `2` | 1 | `u8` | Channels (`1` or `2`) |
| `3` | 1 | `u8` | Flags (`0`) |
| `4..8` | 4 | `u32 BE` | Sample rate in Hz (e.g. `48000`, `16000`) |
| `8..10` | 2 | `u16 BE` | Wrapping sequence counter |
| `10..12` | 2 | `u16 BE` | Payload length in bytes (`<= 1400` to avoid fragmentation) |
| `12..` | N | bytes | Interleaved PCM16LE samples |

- Frames larger than `1400` bytes (for example `48000 Hz` stereo at `20 ms`) are split across consecutive UDP packets aligned to `channels * 2`.
- Because `PC → Phone` uses **WASAPI Loopback** on the normal speaker and `PhoneApps → PC` uses **WASAPI Render** on the normal speaker, **no VB-CABLE is required** for either.
- Only `PhoneMic → PC` (`stream_id = 3`) uses `CABLE Input` so Discord/Zoom/OBS can record from `CABLE Output`.
- All three directions can operate independently without conflicting on a single cable.

## Control Channel (TCP `48480`, NDJSON)

### Phone → PC

- `{"t":"hello","udpPort":48481,"device":"Galaxy M31"}`
- `{"t":"ping","ts":123456}`
- `{"t":"stream_pc_start","sampleRate":48000,"channels":2,"mutePc":true,"frameMs":5,"bufferMs":30}` — sending this while a session is already running stops the old session first, which is how notification resume works.
- `{"t":"stream_pc_stop"}`
- `{"t":"set_mute_pc","mute":true}` — applied immediately only while a `stream_pc_start` session exists; with no active session the server stores the flag and applies it at the next start.
- `{"t":"audio_in_cfg","direction":"apps"|"mic","sampleRate":48000,"channels":2,"frameMs":5,"bufferMs":20}`
- `{"t":"pc_volume","level":0.65}` (`0.0..=1.0`)
- `{"t":"pc_mute","muted":true}`
- `{"t":"media","action":"play_pause"|"next"|"prev"}`
- `{"t":"power","action":"lock"|"screen_off"|"sleep"}`
- `{"t":"key_text","text":"مرحبا"}` (Unicode `KEYEVENTF_UNICODE`)
- `{"t":"key_back","count":1}` (`VK_BACK`)
- `{"t":"key_vk","key":"enter"|"tab"|"esc"|"space"|"up"|"down"|"left"|"right"|"del"|"home"|"end"}`
- `{"t":"key_combo","combo":"ctrl+a"|"ctrl+c"|"ctrl+v"|"ctrl+z"|"ctrl+y"|"alt+tab"}`
- `{"t":"get_status"}`

Server clamps incoming rates (`16000|24000|32000|44100|48000`), channels (`1|2`), `frameMs` (`5..=40`), and `bufferMs` (`10..=100`), and persists PC render buffer settings in `%LOCALAPPDATA%\AESpeaker\config.json`.

Future optional addition (not implemented in this round): `stream_pc_pause` / `stream_pc_resume` to avoid the ~200–400 ms WASAPI restart on stop+start.

### PC → Phone

- `{"t":"welcome","name":"PC","version":"2.0.0","streamingPc":false,"hasVbCable":true,"defaultOutput":"...","pcVolume":0.7,"pcMuted":false,"mutePcWhileStreaming":false}`
- `{"t":"pong","ts":123456}`
- `{"t":"status","streamingPc":true,"phoneAppsActive":false,"phoneMicActive":false,"hasVbCable":true,"defaultOutput":"...","audioInError":null,"pcVolume":0.7,"pcMuted":false,"mutePcWhileStreaming":true,"applied":{"pc":{"rate":48000,"channels":2,"frameMs":5},"apps":{"rate":48000,"channels":2,"bufferMs":20},"mic":{"rate":16000,"channels":1,"bufferMs":20}}}`
  - `audioInError` is `"vbcable_missing"` when the phone mic capture is configured while VB-CABLE (`CABLE Input`) is not installed on the PC, so the phone can tell the user to install it; it is `null` once a VB-CABLE mic render stream starts successfully.
- `{"t":"key_ok","n":2}`
- `{"t":"error","code":"key_failed","message":"...","detail":"..."}`

## Photo Transfer (TCP `48483`)

1. Phone connects to PC TCP port `48483` and writes a single UTF-8 JSON header line terminated by `\n`:

```json
{"folder":"Æ SANDBOX","filename":"SANDBOX_20261229_120000.jpg","size":123456}
```

2. Immediately after the newline, the phone streams the exact `size` raw bytes (capped at `50 MB`).
3. PC sanitizes `folder` (defaults to `Æ SANDBOX`) and `filename`, creates `%USERPROFILE%\Pictures\<folder>\` if missing, writes atomically via a `.part` file, avoids overwriting existing files, shows a Windows tray balloon, and replies with one JSON line:

```json
{"ok":true,"path":"C:\\Users\\...\\Pictures\\Æ SANDBOX\\SANDBOX_20261229_120000.jpg","filename":"SANDBOX_20261229_120000.jpg","bytes":123456}
```

4. On failure the PC replies with one JSON line carrying a stable `code` plus the raw detail in `error`:

```json
{"ok":false,"code":"timeout","error":"read timeout"}
```

Codes: `busy`, `header_too_large`, `invalid_header`, `invalid_size`, `mkdir`, `create`, `truncated`, `timeout`, `read`, `write`, `rename`. The phone maps each code to a user message in Arabic.
