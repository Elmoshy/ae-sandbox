#![cfg_attr(all(windows, not(debug_assertions)), windows_subsystem = "windows")]

mod audio_default;
mod audio_in;
mod audio_out;
mod autostart;
mod control;
mod discovery;
mod guard;
mod keyboard;
mod log;
mod loghttp;
mod logview;
mod photo;
mod protocol;
mod screen;
mod tray;
mod vbcable;

use audio_in::AudioInState;
use audio_out::PcStreamHandle;
use protocol::{APP_VERSION, TCP_CONTROL_PORT, TCP_PHOTO_PORT, UDP_AUDIO_PORT};
use serde_json::{Value, json};
use std::fs::{self, OpenOptions};
use std::io::{BufRead, BufReader, Write};
use std::net::{SocketAddr, TcpListener, TcpStream};
use std::path::Path;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::thread;
use std::time::Duration;

static ACTIVE_CLIENTS: AtomicUsize = AtomicUsize::new(0);
static ACTIVE_STREAM_INFO: std::sync::OnceLock<std::sync::Mutex<String>> =
    std::sync::OnceLock::new();
static MUTEX_HOLDER: std::sync::OnceLock<isize> = std::sync::OnceLock::new();

fn on_log_line(line: &str) {
    loghttp::push(line);
    logview::notify_window();
}

fn update_tray_tooltip(tcp_port: u16) {
    if guard::safe_mode() {
        tray::update_tooltip("Æ SANDBOX · متوقف بعد أعطال متكررة");
        return;
    }
    let clients = ACTIVE_CLIENTS.load(Ordering::Relaxed);
    let stream_info = ACTIVE_STREAM_INFO
        .get_or_init(|| std::sync::Mutex::new(String::new()))
        .lock()
        .map(|s| s.clone())
        .unwrap_or_default();
    let label = if clients == 1 {
        "1 client".to_owned()
    } else {
        format!("{clients} clients")
    };
    let tip = if stream_info.is_empty() {
        format!("Æ SANDBOX · {tcp_port} · {label}")
    } else {
        format!("Æ SANDBOX · {tcp_port} · {label} · {stream_info}")
    };
    tray::update_tooltip(&tip);
}

fn load_config() -> (u32, u32) {
    let path = log::config_path();
    let Ok(raw) = fs::read_to_string(path) else {
        return (20, 20);
    };
    let Ok(v) = serde_json::from_str::<Value>(&raw) else {
        return (20, 20);
    };
    let apps = v.get("appsBufferMs").and_then(|x| x.as_u64()).unwrap_or(20) as u32;
    let mic = v.get("micBufferMs").and_then(|x| x.as_u64()).unwrap_or(20) as u32;
    (apps.clamp(10, 100), mic.clamp(10, 100))
}

fn save_config(apps_buffer_ms: u32, mic_buffer_ms: u32) {
    let path = log::config_path();
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    let body = json!({
        "appsBufferMs": apps_buffer_ms.clamp(10, 100),
        "micBufferMs": mic_buffer_ms.clamp(10, 100),
    });
    if let Ok(text) = serde_json::to_string_pretty(&body) {
        let _ = fs::write(path, text);
    }
}

fn write_setup_file(task_ok: bool, vb_ok: bool) {
    let path = log::setup_path();
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    let body = json!({
        "taskRegistered": task_ok,
        "vbcableInstalled": vb_ok,
        "at": log::timestamp_iso(),
        "version": APP_VERSION,
    });
    if let Ok(text) = serde_json::to_string_pretty(&body) {
        let _ = fs::write(path, text);
    }
}

fn run_elevated_setup_steps(exe: &Path) -> bool {
    let task_ok = match autostart::register(exe) {
        Ok(()) => {
            log::log_info(&format!("setup task registered path={}", exe.to_string_lossy()));
            true
        }
        Err(e) => {
            log::log_warn(&format!("setup task not registered, continuing: {e}"));
            false
        }
    };
    let vb_ok = if vbcable::is_installed() {
        log::log_info("setup vbcable already installed");
        true
    } else {
        match vbcable::install_silent() {
            Ok(()) => true,
            Err(e) => {
                log::log_error(&format!("setup vbcable failed: {e}"));
                false
            }
        }
    };
    write_setup_file(task_ok, vb_ok);
    vb_ok
}

fn setup_ran_recently() -> bool {
    let Ok(meta) = fs::metadata(log::setup_path()) else {
        return false;
    };
    let Ok(modified) = meta.modified() else {
        return false;
    };
    modified
        .elapsed()
        .map(|d| d.as_secs() < 10)
        .unwrap_or(false)
}

fn write_status_file(tcp_port: u16, udp_port: u16, running: bool) -> Value {
    let info = audio_in::probe_devices_summary_fresh();
    let (vol, muted) = control::get_master_volume();
    let body = json!({
        "running": running,
        "version": APP_VERSION,
        "host": discovery::hostname(),
        "defaultOutput": info.default_output,
        "hasVbCable": info.has_vb_cable,
        "vbState": info.vb_state(),
        "pcVolume": vol,
        "pcMuted": muted,
        "tcpPort": tcp_port,
        "udpPort": udp_port,
        "clients": ACTIVE_CLIENTS.load(Ordering::Relaxed),
        "autostart": autostart::status_json(),
        "vbcable": vbcable::status_json(),
        "guard": guard::status_json(),
    });
    let path = log::status_path();
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    if let Ok(text) = serde_json::to_string_pretty(&body) {
        let _ = fs::write(path, text);
    }
    body
}

#[cfg(windows)]
fn suppress_error_dialogs() {
    use windows::Win32::System::Diagnostics::Debug::{
        SEM_FAILCRITICALERRORS, SEM_NOGPFAULTERRORBOX, SEM_NOOPENFILEERRORBOX, SetErrorMode,
    };
    unsafe {
        let _ = SetErrorMode(
            SEM_FAILCRITICALERRORS | SEM_NOGPFAULTERRORBOX | SEM_NOOPENFILEERRORBOX,
        );
    }
}

#[cfg(not(windows))]
fn suppress_error_dialogs() {}

#[cfg(windows)]
fn print_to_console(text: &str) {
    use windows::Win32::System::Console::{ATTACH_PARENT_PROCESS, AttachConsole};
    unsafe {
        let _ = AttachConsole(ATTACH_PARENT_PROCESS);
    }
    if let Ok(mut f) = OpenOptions::new().write(true).open("CONOUT$") {
        let _ = writeln!(f, "{text}");
    }
}

#[cfg(not(windows))]
fn print_to_console(text: &str) {
    println!("{text}");
}

#[cfg(windows)]
fn acquire_single_instance(tcp_port: u16) -> bool {
    use windows::Win32::Foundation::{ERROR_ACCESS_DENIED, ERROR_ALREADY_EXISTS, GetLastError};
    use windows::Win32::System::Threading::CreateMutexW;
    use windows::core::w;
    unsafe {
        match CreateMutexW(None, true, w!("Global\\AeSandboxServer")) {
            Ok(h) => {
                if GetLastError() == ERROR_ALREADY_EXISTS {
                    if is_server_running(tcp_port) {
                        return false;
                    }
                    log::log_warn(
                        "single-instance mutex present but no server listening, taking over",
                    );
                }
                let _ = MUTEX_HOLDER.set(h.0 as isize);
                log::log_info("single-instance mutex namespace=Global");
                true
            }
            Err(_) => {
                if GetLastError() == ERROR_ACCESS_DENIED {
                    if is_server_running(tcp_port) {
                        log::log_warn(
                            "single-instance mutex held by another account and server is listening, exiting",
                        );
                        return false;
                    }
                    match CreateMutexW(None, true, w!("Local\\AeSandboxServer")) {
                        Ok(h) => {
                            if GetLastError() == ERROR_ALREADY_EXISTS {
                                if is_server_running(tcp_port) {
                                    return false;
                                }
                                log::log_warn(
                                    "single-instance mutex present but no server listening, taking over",
                                );
                            }
                            let _ = MUTEX_HOLDER.set(h.0 as isize);
                            log::log_info("single-instance mutex namespace=Local");
                            true
                        }
                        Err(_) => {
                            log::log_warn("single-instance mutex fallback failed");
                            true
                        }
                    }
                } else {
                    true
                }
            }
        }
    }
}

#[cfg(not(windows))]
fn acquire_single_instance(_tcp_port: u16) -> bool {
    true
}

fn is_server_running(tcp_port: u16) -> bool {
    TcpStream::connect_timeout(
        &format!("127.0.0.1:{tcp_port}").parse().unwrap(),
        Duration::from_millis(250),
    )
    .is_ok()
}

fn build_status(
    pc_stream: Option<&PcStreamHandle>,
    mute_pc_while_streaming: bool,
    audio_in: &AudioInState,
) -> Value {
    let info = audio_in::probe_devices_summary();
    let (vol, muted) = control::get_master_volume();
    let (pc_rate, pc_ch, pc_frame) = pc_stream
        .map(|s| (s.rate, s.channels, s.frame_ms))
        .unwrap_or((48000, 2, 5));
    let apps = audio_in.apps_cfg.lock().map(|c| *c).unwrap_or(audio_in::AudioInConfig {
        sample_rate: 48000,
        channels: 2,
        buffer_ms: 20,
    });
    let mic = audio_in.mic_cfg.lock().map(|c| *c).unwrap_or(audio_in::AudioInConfig {
        sample_rate: 16000,
        channels: 1,
        buffer_ms: 20,
    });
    json!({
        "t": "status",
        "streamingPc": pc_stream.is_some(),
        "phoneAppsActive": audio_in.apps_active(),
        "phoneMicActive": audio_in.mic_active(),
        "hasVbCable": info.has_vb_cable,
        "vbState": info.vb_state(),
        "defaultOutput": info.default_output,
        "audioInError": audio_in::error(),
        "pcVolume": vol,
        "pcMuted": muted,
        "mutePcWhileStreaming": mute_pc_while_streaming,
        "applied": {
            "pc": { "rate": pc_rate, "channels": pc_ch, "frameMs": pc_frame },
            "apps": { "rate": apps.sample_rate, "channels": apps.channels, "bufferMs": apps.buffer_ms },
            "mic": { "rate": mic.sample_rate, "channels": mic.channels, "bufferMs": mic.buffer_ms },
        },
    })
}

fn send_line(writer: &mut TcpStream, v: &Value) -> std::io::Result<()> {
    let mut s = v.to_string();
    s.push('\n');
    writer.write_all(s.as_bytes())?;
    writer.flush()
}

fn handle_key_result(
    writer: &mut TcpStream,
    tag: &str,
    text_len: usize,
    res: Result<keyboard::KeyResult, String>,
) {
    match res {
        Ok(r) => {
            log::log_info(&format!(
                "{tag} ok len={text_len} accepted={}/{} window=\"{}\" pid={}",
                r.accepted, r.requested, r.window_title, r.window_pid
            ));
            let _ = send_line(writer, &json!({ "t": "key_ok", "n": r.accepted }));
        }
        Err(detail) => {
            log::log_error(&format!("{tag} failed len={text_len}: {detail}"));
            let _ = send_line(
                writer,
                &json!({ "t": "error", "code": "key_failed", "message": detail, "detail": detail }),
            );
        }
    }
}

fn handle_client(
    stream: TcpStream,
    peer: SocketAddr,
    tcp_port: u16,
    udp_port: u16,
    audio_in: Arc<AudioInState>,
    global_stop: Arc<AtomicBool>,
) {
    ACTIVE_CLIENTS.fetch_add(1, Ordering::Relaxed);
    update_tray_tooltip(tcp_port);
    let _ = write_status_file(tcp_port, udp_port, true);
    log::log_info(&format!("tcp connected {peer}"));

    let _ = stream.set_nodelay(true);
    let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
    let mut writer = match stream.try_clone() {
        Ok(w) => w,
        Err(_) => {
            ACTIVE_CLIENTS.fetch_sub(1, Ordering::Relaxed);
            update_tray_tooltip(tcp_port);
            return;
        }
    };
    let mut reader = BufReader::new(stream);

    let mut phone_udp_port: u16 = UDP_AUDIO_PORT;
    let mut pc_stream: Option<PcStreamHandle> = None;
    let mut mute_pc_while_streaming = false;

    let info = audio_in::probe_devices_summary();
    let (vol, muted) = control::get_master_volume();
    let welcome = json!({
        "t": "welcome",
        "name": discovery::hostname(),
        "version": APP_VERSION,
        "streamingPc": false,
        "hasVbCable": info.has_vb_cable,
        "vbState": info.vb_state(),
        "defaultOutput": info.default_output,
        "pcVolume": vol,
        "pcMuted": muted,
        "mutePcWhileStreaming": mute_pc_while_streaming,
    });
    if send_line(&mut writer, &welcome).is_err() {
        ACTIVE_CLIENTS.fetch_sub(1, Ordering::Relaxed);
        update_tray_tooltip(tcp_port);
        return;
    }

    let mut line = String::new();
    let mut last_seen = std::time::Instant::now();
    loop {
        if global_stop.load(Ordering::Relaxed) {
            break;
        }
        match reader.read_line(&mut line) {
            Ok(0) => break,
            Ok(_) => last_seen = std::time::Instant::now(),
            Err(e)
                if e.kind() == std::io::ErrorKind::WouldBlock
                    || e.kind() == std::io::ErrorKind::TimedOut =>
            {
                if pc_stream.is_some() && last_seen.elapsed() > Duration::from_secs(15) {
                    break;
                }
                continue;
            }
            Err(e) => {
                log::log_warn(&format!("tcp read error {peer}: {e}"));
                break;
            }
        }
        let message = std::mem::take(&mut line);
        let trimmed = message.trim();
        if trimmed.is_empty() {
            continue;
        }
        let Ok(v) = serde_json::from_str::<Value>(trimmed) else {
            continue;
        };
        let t = v.get("t").and_then(|x| x.as_str()).unwrap_or("");
        if t != "ping" {
            log::log_info(&format!("cmd {t} from {peer}"));
        }
        match t {
            "hello" => {
                if let Some(p) = v.get("udpPort").and_then(|x| x.as_u64()) {
                    phone_udp_port = p as u16;
                }
                let status = build_status(pc_stream.as_ref(), mute_pc_while_streaming, &audio_in);
                let _ = send_line(&mut writer, &status);
            }
            "ping" => {
                let ts = v.get("ts").cloned().unwrap_or(json!(0));
                let _ = send_line(&mut writer, &json!({ "t": "pong", "ts": ts }));
            }
            "get_status" => {
                let status = build_status(pc_stream.as_ref(), mute_pc_while_streaming, &audio_in);
                let _ = send_line(&mut writer, &status);
            }
            "stream_pc_start" => {
                let rate = v.get("sampleRate").and_then(|x| x.as_u64()).unwrap_or(48000) as u32;
                let ch = v.get("channels").and_then(|x| x.as_u64()).unwrap_or(2) as u8;
                let frame_ms = v.get("frameMs").and_then(|x| x.as_u64()).unwrap_or(5) as u32;
                if let Some(m) = v.get("mutePc").and_then(|x| x.as_bool()) {
                    mute_pc_while_streaming = m;
                }
                // A mid-session format change restarts the capture thread with the
                // new parameters; an unchanged, healthy stream is left alone.
                let target = SocketAddr::new(peer.ip(), phone_udp_port);
                let unchanged = pc_stream
                    .as_ref()
                    .map(|s| s.matches(target, rate, ch, frame_ms) && s.is_alive())
                    .unwrap_or(false);
                if unchanged {
                    if let Some(s) = pc_stream.as_ref() {
                        s.mute_pc.store(mute_pc_while_streaming, Ordering::Relaxed);
                    }
                    log::log_info(&format!(
                        "stream_pc_start: {rate} Hz/{ch} ch/{frame_ms} ms already running, keeping it"
                    ));
                } else {
                    if let Some(old) = pc_stream.take() {
                        old.stop();
                    }
                    let handle = PcStreamHandle::start(target, rate, ch, frame_ms, mute_pc_while_streaming);
                    log::log_info(&format!(
                        "stream_pc_start: requested {rate} Hz/{ch} ch/{frame_ms} ms -> applied {} Hz/{} ch/{} ms",
                        handle.rate, handle.channels, handle.frame_ms
                    ));
                    if let Ok(mut s) = ACTIVE_STREAM_INFO
                        .get_or_init(|| std::sync::Mutex::new(String::new()))
                        .lock()
                    {
                        *s = format!("{}k/{}", handle.rate / 1000, handle.channels);
                    }
                    pc_stream = Some(handle);
                }
                update_tray_tooltip(tcp_port);
                let status = build_status(pc_stream.as_ref(), mute_pc_while_streaming, &audio_in);
                let _ = send_line(&mut writer, &status);
            }
            "stream_pc_stop" => {
                if let Some(old) = pc_stream.take() {
                    old.stop();
                }
                if let Ok(mut s) = ACTIVE_STREAM_INFO
                    .get_or_init(|| std::sync::Mutex::new(String::new()))
                    .lock()
                {
                    s.clear();
                }
                update_tray_tooltip(tcp_port);
                let status = build_status(None, mute_pc_while_streaming, &audio_in);
                let _ = send_line(&mut writer, &status);
            }
            "audio_in_stop" => {
                let dir = v.get("direction").and_then(|x| x.as_str()).unwrap_or("");
                match dir {
                    "mic" => audio_in.request_mic_stop(),
                    "apps" => audio_in.request_apps_stop(),
                    _ => {
                        audio_in.request_mic_stop();
                        audio_in.request_apps_stop();
                    }
                }
                log::log_info(&format!("cmd audio_in_stop direction={dir}"));
            }
            "audio_in_cfg" => {
                let dir = v.get("direction").and_then(|x| x.as_str()).unwrap_or("");
                let rate = audio_out::clamp_rate(
                    v.get("sampleRate").and_then(|x| x.as_u64()).unwrap_or(48000) as u32,
                );
                let ch = match v.get("channels").and_then(|x| x.as_u64()).unwrap_or(2) {
                    1 => 1,
                    _ => 2,
                };
                let buf = v.get("bufferMs").and_then(|x| x.as_u64()).unwrap_or(20).clamp(10, 100) as u32;
                match dir {
                    "apps" => {
                        if let Ok(mut c) = audio_in.apps_cfg.lock() {
                            *c = audio_in::AudioInConfig {
                                sample_rate: rate,
                                channels: ch,
                                buffer_ms: buf,
                            };
                        }
                        let mic_b = audio_in.mic_cfg.lock().map(|c| c.buffer_ms).unwrap_or(20);
                        save_config(buf, mic_b);
                    }
                    "mic" => {
                        if let Ok(mut c) = audio_in.mic_cfg.lock() {
                            *c = audio_in::AudioInConfig {
                                sample_rate: rate,
                                channels: ch,
                                buffer_ms: buf,
                            };
                        }
                        let apps_b = audio_in.apps_cfg.lock().map(|c| c.buffer_ms).unwrap_or(20);
                        save_config(apps_b, buf);
                        let vb = audio_in::probe_devices_summary();
                        match vb.vb_state() {
                            "ready" => audio_in::set_error(None),
                            "partial" => audio_in::set_error(Some("vbcable_partial".to_owned())),
                            "missing" => audio_in::set_error(Some("vbcable_missing".to_owned())),
                            _ => {}
                        }
                    }
                    _ => {}
                }
                let status = build_status(pc_stream.as_ref(), mute_pc_while_streaming, &audio_in);
                let _ = send_line(&mut writer, &status);
            }
            "set_mute_pc" => {
                let m = v.get("mute").and_then(|x| x.as_bool()).unwrap_or(false);
                mute_pc_while_streaming = m;
                if let Some(s) = pc_stream.as_ref() {
                    s.mute_pc.store(m, Ordering::Relaxed);
                }
                let status = build_status(pc_stream.as_ref(), mute_pc_while_streaming, &audio_in);
                let _ = send_line(&mut writer, &status);
            }
            "pc_volume" => {
                if let Some(lvl) = v.get("level").and_then(|x| x.as_f64()) {
                    if let Err(e) = control::set_master_volume(lvl as f32) {
                        log::log_error(&format!("volume_failed: {e}"));
                        let _ = send_line(&mut writer, &json!({ "t": "error", "code": "volume_failed", "message": e }));
                    }
                }
            }
            "pc_mute" => {
                if let Some(m) = v.get("muted").and_then(|x| x.as_bool()) {
                    if let Err(e) = control::set_master_mute(m) {
                        log::log_error(&format!("mute_failed: {e}"));
                        let _ = send_line(&mut writer, &json!({ "t": "error", "code": "mute_failed", "message": e }));
                    }
                }
                let status = build_status(pc_stream.as_ref(), mute_pc_while_streaming, &audio_in);
                let _ = send_line(&mut writer, &status);
            }
            "media" => {
                if let Some(action) = v.get("action").and_then(|x| x.as_str()) {
                    if let Err(e) = control::send_media_action(action) {
                        log::log_error(&format!("media_failed: {e}"));
                        let _ = send_line(&mut writer, &json!({ "t": "error", "code": "media_failed", "message": e }));
                    }
                }
            }
            "power" => {
                if let Some(action) = v.get("action").and_then(|x| x.as_str()) {
                    if let Err(e) = control::send_power_action(action) {
                        log::log_error(&format!("power_failed: {e}"));
                        let _ = send_line(&mut writer, &json!({ "t": "error", "code": "power_failed", "message": e }));
                    }
                }
            }
            "key_text" => {
                if let Some(text) = v.get("text").and_then(|x| x.as_str()) {
                    let len = text.chars().count();
                    let res = keyboard::inject_text(text);
                    handle_key_result(&mut writer, "key_text", len, res);
                }
            }
            "key_back" => {
                let count = v.get("count").and_then(|x| x.as_u64()).unwrap_or(1) as u32;
                let res = keyboard::inject_backspace(count);
                handle_key_result(&mut writer, "key_back", count as usize, res);
            }
            "key_vk" => {
                if let Some(key) = v.get("key").and_then(|x| x.as_str()) {
                    let res = keyboard::inject_named_key(key);
                    handle_key_result(&mut writer, "key_vk", key.len(), res);
                }
            }
            "key_combo" => {
                if let Some(combo) = v.get("combo").and_then(|x| x.as_str()) {
                    let res = keyboard::inject_combo(combo);
                    handle_key_result(&mut writer, "key_combo", combo.len(), res);
                }
            }
            _ => {}
        }
    }

    if let Some(old) = pc_stream.take() {
        old.stop();
    }
    audio_default::restore_default();
    if let Ok(mut s) = ACTIVE_STREAM_INFO
        .get_or_init(|| std::sync::Mutex::new(String::new()))
        .lock()
    {
        s.clear();
    }
    ACTIVE_CLIENTS.fetch_sub(1, Ordering::Relaxed);
    update_tray_tooltip(tcp_port);
    let _ = write_status_file(tcp_port, udp_port, true);
    log::log_info(&format!("tcp disconnected {peer}"));
}

fn run_control_server(stop: Arc<AtomicBool>, tcp_port: u16, udp_port: u16, apps_buf: u32, mic_buf: u32) {
    let audio_in_state = Arc::new(AudioInState::new(apps_buf, mic_buf));
    let _discover = discovery::spawn_discovery_responder(stop.clone(), tcp_port, udp_port);
    let _udp_in = audio_in::spawn_udp_receiver(stop.clone(), udp_port, audio_in_state.clone());
    let _photo = photo::spawn_photo_server(stop.clone(), TCP_PHOTO_PORT);

    let listener = match TcpListener::bind(("0.0.0.0", tcp_port)) {
        Ok(l) => l,
        Err(e) => {
            log::log_error(&format!("tcp bind 0.0.0.0:{tcp_port} failed: {e}"));
            stop.store(true, Ordering::Relaxed);
            return;
        }
    };
    let _ = listener.set_nonblocking(true);

    let info = audio_in::probe_devices_summary_fresh();
    log::log_info(&format!(
        "server ready v{APP_VERSION} host={} tcp={tcp_port} udp={udp_port} output=\"{}\" vbcable={} state={}",
        discovery::hostname(),
        info.default_output,
        info.has_vb_cable,
        info.vb_state()
    ));
    let _ = write_status_file(tcp_port, udp_port, true);

    while !stop.load(Ordering::Relaxed) {
        guard::maybe_clear_after_stable_run();
        match listener.accept() {
            Ok((stream, peer)) => {
                let st = audio_in_state.clone();
                let gs = stop.clone();
                thread::spawn(move || handle_client(stream, peer, tcp_port, udp_port, st, gs));
            }
            Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                thread::sleep(Duration::from_millis(50));
            }
            Err(e) => {
                log::log_error(&format!("tcp accept error: {e}"));
                thread::sleep(Duration::from_millis(50));
            }
        }
    }
    let _ = write_status_file(tcp_port, udp_port, false);
    log::log_info("server shutdown clean");
}

fn help_text() -> String {
    format!(
        "Æ SANDBOX v{APP_VERSION} Server\n\
         Usage:\n\
           ae-sandbox-server [--tcp-port 48480] [--udp-port 48481] [--console]\n\
           ae-sandbox-server --status [--console]\n\
           ae-sandbox-server --elevated-setup\n\
           ae-sandbox-server --help"
    )
}

fn main() {
    suppress_error_dialogs();
    std::panic::set_hook(Box::new(|info| {
        log::log_error(&format!("PANIC {info}"));
        log::flush();
    }));

    let mut tcp_port = TCP_CONTROL_PORT;
    let mut udp_port = UDP_AUDIO_PORT;
    let mut mirror_console = false;
    let mut show_status = false;
    let mut show_help = false;
    let mut elevated_setup = false;

    let mut it = std::env::args().skip(1);
    while let Some(arg) = it.next() {
        match arg.as_str() {
            "--help" | "-h" => show_help = true,
            "--status" => show_status = true,
            "--console" => mirror_console = true,
            "--elevated-setup" => elevated_setup = true,
            "--tcp-port" => {
                if let Some(p) = it.next().and_then(|s| s.parse::<u16>().ok()) {
                    tcp_port = p;
                }
            }
            "--udp-port" => {
                if let Some(p) = it.next().and_then(|x| x.parse::<u16>().ok()) {
                    udp_port = p;
                }
            }
            other => {
                let _ = log::init(mirror_console);
                guard::on_clean_exit(2, "bad_arg");
                if mirror_console {
                    print_to_console(&format!("Unknown argument: {other}\n{}", help_text()));
                }
                std::process::exit(2);
            }
        }
    }

    if show_help {
        if mirror_console {
            print_to_console(&help_text());
        }
        return;
    }

    if show_status {
        let running = is_server_running(tcp_port);
        let body = write_status_file(tcp_port, udp_port, running);
        if mirror_console {
            if let Ok(text) = serde_json::to_string_pretty(&body) {
                print_to_console(&text);
            }
        }
        std::process::exit(if running { 0 } else { 1 });
    }

    let log_file = log::init(mirror_console);
    log::set_notify(Some(on_log_line));
    let exe_path = std::env::current_exe().unwrap_or_default();

    if elevated_setup {
        if setup_ran_recently() {
            log::log_info("elevated setup already ran moments ago, skipping");
            std::process::exit(0);
        }
        let ok = run_elevated_setup_steps(&exe_path);
        let code = if ok { 0 } else { 3 };
        guard::on_clean_exit(code, "elevated_setup");
        std::process::exit(code);
    }

    if !acquire_single_instance(tcp_port) {
        log::log_info("already running, exiting");
        std::process::exit(0);
    }

    guard::on_start(&exe_path);

    if autostart::is_elevated() && !log::setup_path().exists() {
        let _ = run_elevated_setup_steps(&exe_path);
    }

    autostart::verify_on_start(&exe_path);

    let (apps_buf, mic_buf) = load_config();
    let stop = Arc::new(AtomicBool::new(false));
    let server_started = Arc::new(AtomicBool::new(false));
    let server_holder: Arc<std::sync::Mutex<Option<thread::JoinHandle<()>>>> =
        Arc::new(std::sync::Mutex::new(None));

    loghttp::spawn(stop.clone());

    if !guard::safe_mode() {
        let stop_srv = stop.clone();
        let h = thread::Builder::new()
            .name("ae-server".into())
            .spawn(move || run_control_server(stop_srv, tcp_port, udp_port, apps_buf, mic_buf))
            .expect("spawn server thread");
        server_started.store(true, Ordering::Relaxed);
        if let Ok(mut g) = server_holder.lock() {
            *g = Some(h);
        }
    }

    let stop_for_restart = stop.clone();
    let holder_for_restart = server_holder.clone();
    let started_for_restart = server_started.clone();
    let on_restart: Box<dyn Fn() + Send + 'static> = Box::new(move || {
        if started_for_restart.load(Ordering::Relaxed) {
            return;
        }
        stop_for_restart.store(false, Ordering::Relaxed);
        let stop_srv = stop_for_restart.clone();
        let h = thread::Builder::new()
            .name("ae-server".into())
            .spawn(move || run_control_server(stop_srv, tcp_port, udp_port, apps_buf, mic_buf))
            .expect("spawn server thread");
        started_for_restart.store(true, Ordering::Relaxed);
        if let Ok(mut g) = holder_for_restart.lock() {
            *g = Some(h);
        }
        update_tray_tooltip(tcp_port);
    });

    let initial_tip = if guard::safe_mode() {
        "Æ SANDBOX · متوقف بعد أعطال متكررة".to_owned()
    } else {
        format!("Æ SANDBOX · {tcp_port} · 0 clients")
    };
    tray::run_tray(
        stop.clone(),
        log_file,
        log::status_path(),
        exe_path,
        &initial_tip,
        Some(on_restart),
    );
    stop.store(true, Ordering::Relaxed);
    if let Ok(mut g) = server_holder.lock() {
        if let Some(h) = g.take() {
            let _ = h.join();
        }
    }
    audio_out::release_all_mutes();
    audio_default::restore_default();
    guard::on_clean_exit(0, "tray_quit");
    std::process::exit(0);
}
