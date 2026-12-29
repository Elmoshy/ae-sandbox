mod audio_in;
mod audio_out;
mod control;
mod discovery;
mod keyboard;
mod protocol;

use audio_in::AudioInState;
use audio_out::PcStreamHandle;
use protocol::{APP_VERSION, TCP_CONTROL_PORT, UDP_AUDIO_PORT};
use serde_json::{Value, json};
use std::io::{BufRead, BufReader, Write};
use std::net::{SocketAddr, TcpListener, TcpStream};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::thread;
use std::time::Duration;

fn build_status(streaming_pc: bool, mute_pc_while_streaming: bool, audio_in: &AudioInState) -> Value {
    let info = audio_in::probe_devices_summary();
    let (vol, muted) = control::get_master_volume();
    json!({
        "t": "status",
        "streamingPc": streaming_pc,
        "phoneAppsActive": audio_in.apps_active(),
        "phoneMicActive": audio_in.mic_active(),
        "hasVbCable": info.has_vb_cable,
        "defaultOutput": info.default_output,
        "pcVolume": vol,
        "pcMuted": muted,
        "mutePcWhileStreaming": mute_pc_while_streaming,
    })
}

fn send_line(writer: &mut TcpStream, v: &Value) -> std::io::Result<()> {
    let mut s = v.to_string();
    s.push('\n');
    writer.write_all(s.as_bytes())?;
    writer.flush()
}

fn handle_client(
    stream: TcpStream,
    peer: SocketAddr,
    audio_in: Arc<AudioInState>,
    global_stop: Arc<AtomicBool>,
) {
    println!("[tcp] Client connected: {peer}");
    let _ = stream.set_nodelay(true);
    let _ = stream.set_read_timeout(Some(Duration::from_secs(30)));
    let mut writer = match stream.try_clone() {
        Ok(w) => w,
        Err(_) => return,
    };
    let reader = BufReader::new(stream);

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
        "defaultOutput": info.default_output,
        "pcVolume": vol,
        "pcMuted": muted,
        "mutePcWhileStreaming": mute_pc_while_streaming,
    });
    if send_line(&mut writer, &welcome).is_err() {
        return;
    }

    for line_res in reader.lines() {
        if global_stop.load(Ordering::Relaxed) {
            break;
        }
        let line = match line_res {
            Ok(l) => l,
            Err(_) => break,
        };
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let Ok(v) = serde_json::from_str::<Value>(trimmed) else {
            continue;
        };
        let t = v.get("t").and_then(|x| x.as_str()).unwrap_or("");
        match t {
            "hello" => {
                if let Some(p) = v.get("udpPort").and_then(|x| x.as_u64()) {
                    phone_udp_port = p as u16;
                }
                let status = build_status(pc_stream.is_some(), mute_pc_while_streaming, &audio_in);
                let _ = send_line(&mut writer, &status);
            }
            "ping" => {
                let ts = v.get("ts").cloned().unwrap_or(json!(0));
                let _ = send_line(&mut writer, &json!({ "t": "pong", "ts": ts }));
            }
            "get_status" => {
                let status = build_status(pc_stream.is_some(), mute_pc_while_streaming, &audio_in);
                let _ = send_line(&mut writer, &status);
            }
            "stream_pc_start" => {
                if let Some(old) = pc_stream.take() {
                    old.stop();
                }
                let rate = v.get("sampleRate").and_then(|x| x.as_u64()).unwrap_or(48000) as u32;
                let ch = v.get("channels").and_then(|x| x.as_u64()).unwrap_or(2) as u8;
                if let Some(m) = v.get("mutePc").and_then(|x| x.as_bool()) {
                    mute_pc_while_streaming = m;
                }
                let target = SocketAddr::new(peer.ip(), phone_udp_port);
                pc_stream = Some(PcStreamHandle::start(target, rate, ch, mute_pc_while_streaming));
                let status = build_status(true, mute_pc_while_streaming, &audio_in);
                let _ = send_line(&mut writer, &status);
            }
            "stream_pc_stop" => {
                if let Some(old) = pc_stream.take() {
                    old.stop();
                }
                let status = build_status(false, mute_pc_while_streaming, &audio_in);
                let _ = send_line(&mut writer, &status);
            }
            "set_mute_pc" => {
                let m = v.get("mute").and_then(|x| x.as_bool()).unwrap_or(false);
                mute_pc_while_streaming = m;
                if let Some(s) = pc_stream.as_ref() {
                    s.mute_pc.store(m, Ordering::Relaxed);
                }
                let status = build_status(pc_stream.is_some(), mute_pc_while_streaming, &audio_in);
                let _ = send_line(&mut writer, &status);
            }
            "pc_volume" => {
                if let Some(lvl) = v.get("level").and_then(|x| x.as_f64()) {
                    if let Err(e) = control::set_master_volume(lvl as f32) {
                        let _ = send_line(&mut writer, &json!({ "t": "error", "code": "volume_failed", "message": e }));
                    }
                }
            }
            "pc_mute" => {
                if let Some(m) = v.get("muted").and_then(|x| x.as_bool()) {
                    if let Err(e) = control::set_master_mute(m) {
                        let _ = send_line(&mut writer, &json!({ "t": "error", "code": "mute_failed", "message": e }));
                    }
                }
                let status = build_status(pc_stream.is_some(), mute_pc_while_streaming, &audio_in);
                let _ = send_line(&mut writer, &status);
            }
            "media" => {
                if let Some(action) = v.get("action").and_then(|x| x.as_str()) {
                    if let Err(e) = control::send_media_action(action) {
                        let _ = send_line(&mut writer, &json!({ "t": "error", "code": "media_failed", "message": e }));
                    }
                }
            }
            "power" => {
                if let Some(action) = v.get("action").and_then(|x| x.as_str()) {
                    if let Err(e) = control::send_power_action(action) {
                        let _ = send_line(&mut writer, &json!({ "t": "error", "code": "power_failed", "message": e }));
                    }
                }
            }
            "key_text" => {
                if let Some(text) = v.get("text").and_then(|x| x.as_str()) {
                    if let Err(e) = keyboard::inject_text(text) {
                        let _ = send_line(&mut writer, &json!({ "t": "error", "code": "key_failed", "message": e }));
                    }
                }
            }
            "key_back" => {
                let count = v.get("count").and_then(|x| x.as_u64()).unwrap_or(1) as u32;
                if let Err(e) = keyboard::inject_backspace(count) {
                    let _ = send_line(&mut writer, &json!({ "t": "error", "code": "key_failed", "message": e }));
                }
            }
            "key_vk" => {
                if let Some(key) = v.get("key").and_then(|x| x.as_str()) {
                    if let Err(e) = keyboard::inject_named_key(key) {
                        let _ = send_line(&mut writer, &json!({ "t": "error", "code": "key_failed", "message": e }));
                    }
                }
            }
            "key_combo" => {
                if let Some(combo) = v.get("combo").and_then(|x| x.as_str()) {
                    if let Err(e) = keyboard::inject_combo(combo) {
                        let _ = send_line(&mut writer, &json!({ "t": "error", "code": "key_failed", "message": e }));
                    }
                }
            }
            _ => {}
        }
    }

    if let Some(old) = pc_stream.take() {
        old.stop();
    }
    println!("[tcp] Client disconnected: {peer}");
}

fn print_help() {
    println!(
        "AE Speaker v{APP_VERSION} Server (PC)\n\
         \n\
         Usage:\n\
           aespeaker-server [--tcp-port 48480] [--udp-port 48481]\n\
           aespeaker-server --status\n\
           aespeaker-server --help\n\
         \n\
         Features:\n\
           - PC -> Phone audio: WASAPI Loopback over UDP (no VB-CABLE needed)\n\
           - Phone Apps -> PC audio: UDP -> PC speakers directly (no VB-CABLE needed)\n\
           - Phone Mic -> PC mic: UDP -> CABLE Input (VB-CABLE optional)\n\
           - Live Keyboard + PC Volume / Media / Lock / Sleep over TCP NDJSON"
    );
}

fn main() {
    let mut tcp_port = TCP_CONTROL_PORT;
    let mut udp_port = UDP_AUDIO_PORT;
    let mut it = std::env::args().skip(1);
    while let Some(arg) = it.next() {
        match arg.as_str() {
            "--help" | "-h" => {
                print_help();
                return;
            }
            "--status" => {
                let info = audio_in::probe_devices_summary();
                let (vol, muted) = control::get_master_volume();
                println!(
                    "{}",
                    serde_json::to_string_pretty(&json!({
                        "version": APP_VERSION,
                        "host": discovery::hostname(),
                        "defaultOutput": info.default_output,
                        "hasVbCable": info.has_vb_cable,
                        "pcVolume": vol,
                        "pcMuted": muted,
                        "tcpPort": tcp_port,
                        "udpPort": udp_port,
                    }))
                    .unwrap()
                );
                return;
            }
            "--tcp-port" => {
                if let Some(p) = it.next().and_then(|s| s.parse::<u16>().ok()) {
                    tcp_port = p;
                }
            }
            "--udp-port" => {
                if let Some(p) = it.next().and_then(|s| s.parse::<u16>().ok()) {
                    udp_port = p;
                }
            }
            other => {
                eprintln!("Unknown argument: {other}");
                print_help();
                std::process::exit(2);
            }
        }
    }

    let stop = Arc::new(AtomicBool::new(false));
    let audio_in_state = Arc::new(AudioInState {
        last_apps_ms: AtomicU64::new(0),
        last_mic_ms: AtomicU64::new(0),
    });

    let _discover = discovery::spawn_discovery_responder(stop.clone(), tcp_port, udp_port);
    let _udp_in = audio_in::spawn_udp_receiver(stop.clone(), udp_port, audio_in_state.clone());

    let listener = TcpListener::bind(("0.0.0.0", tcp_port)).unwrap_or_else(|e| {
        eprintln!("[tcp] Failed to bind 0.0.0.0:{tcp_port}: {e}");
        std::process::exit(1);
    });
    println!(
        "AE Speaker v{APP_VERSION} Server ready on TCP {tcp_port} / UDP {udp_port} (host: {})",
        discovery::hostname()
    );
    let info = audio_in::probe_devices_summary();
    println!(
        "Default output: {} | VB-CABLE (optional for phone mic): {}",
        info.default_output,
        if info.has_vb_cable { "detected" } else { "not installed" }
    );

    for incoming in listener.incoming() {
        match incoming {
            Ok(stream) => {
                let peer = stream.peer_addr().unwrap_or_else(|_| "0.0.0.0:0".parse().unwrap());
                let st = audio_in_state.clone();
                let gs = stop.clone();
                thread::spawn(move || handle_client(stream, peer, st, gs));
            }
            Err(e) => {
                eprintln!("[tcp] Accept error: {e}");
                thread::sleep(Duration::from_millis(50));
            }
        }
    }
}
