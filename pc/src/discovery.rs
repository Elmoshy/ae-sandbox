use crate::audio_in;
use crate::log;
use crate::protocol::{APP_VERSION, DISCOVER_MAGIC, UDP_DISCOVERY_PORT};
use serde_json::json;
use std::net::UdpSocket;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::thread;
use std::time::Duration;

pub fn hostname() -> String {
    std::env::var("COMPUTERNAME")
        .or_else(|_| std::env::var("HOSTNAME"))
        .unwrap_or_else(|_| "Windows PC".to_owned())
}

pub fn spawn_discovery_responder(
    stop: Arc<AtomicBool>,
    tcp_port: u16,
    udp_port: u16,
) -> thread::JoinHandle<()> {
    thread::Builder::new()
        .name("ae-discover".into())
        .spawn(move || {
            let sock = match UdpSocket::bind(("0.0.0.0", UDP_DISCOVERY_PORT)) {
                Ok(s) => s,
                Err(e) => {
                    log::log_error(&format!("discovery bind UDP {UDP_DISCOVERY_PORT} failed: {e}"));
                    return;
                }
            };
            let _ = sock.set_read_timeout(Some(Duration::from_millis(400)));
            let mut buf = [0u8; 256];
            let name = hostname();

            log::log_info(&format!("discovery listening on UDP {UDP_DISCOVERY_PORT} for {name}"));
            while !stop.load(Ordering::Relaxed) {
                match sock.recv_from(&mut buf) {
                    Ok((n, src)) => {
                        if buf[..n].trim_ascii() == DISCOVER_MAGIC {
                            let info = audio_in::probe_devices_summary();
                            let reply = json!({
                                "type": "announce",
                                "name": name,
                                "tcpPort": tcp_port,
                                "udpPort": udp_port,
                                "version": APP_VERSION,
                                "hasVbCable": info.has_vb_cable,
                                "vbState": info.vb_state(),
                                "defaultOutput": info.default_output,
                            });
                            let bytes = reply.to_string();
                            let _ = sock.send_to(bytes.as_bytes(), src);
                        }
                    }
                    Err(e)
                        if e.kind() == std::io::ErrorKind::WouldBlock
                            || e.kind() == std::io::ErrorKind::TimedOut => {}
                    Err(_) => thread::sleep(Duration::from_millis(100)),
                }
            }
        })
        .expect("spawn discovery thread")
}
