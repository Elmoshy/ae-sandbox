use crate::protocol::{
    AUDIO_HEADER_LEN, AudioHeader, STREAM_PHONE_APPS_TO_PC, STREAM_PHONE_MIC_TO_PC,
    UDP_AUDIO_PORT,
};
use crossbeam_channel::{Receiver, Sender, bounded};
use std::net::UdpSocket;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::thread;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

pub struct DeviceSummary {
    pub has_vb_cable: bool,
    pub default_output: String,
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

#[cfg(windows)]
fn is_vb_cable(name: &str) -> bool {
    let lower = name.to_ascii_lowercase();
    lower.contains("cable input") || lower.contains("vb-audio virtual cable")
}

#[cfg(windows)]
fn endpoint_name(dev: &wasapi::Device) -> String {
    dev.get_friendlyname()
        .ok()
        .filter(|s| !s.trim().is_empty())
        .or_else(|| dev.get_description().ok().filter(|s| !s.trim().is_empty()))
        .unwrap_or_else(|| "Audio Device".to_owned())
}

#[cfg(windows)]
pub fn probe_devices_summary() -> DeviceSummary {
    use wasapi::{DeviceEnumerator, Direction};
    let mut summary = DeviceSummary {
        has_vb_cable: false,
        default_output: String::new(),
    };
    if wasapi::initialize_mta().is_err() {
        return summary;
    }
    let Ok(enumerator) = DeviceEnumerator::new() else {
        return summary;
    };
    if let Ok(def) = enumerator.get_default_device(Direction::Render) {
        summary.default_output = endpoint_name(&def);
    }
    if let Ok(col) = enumerator.get_device_collection(Direction::Render) {
        let count = col.get_nbr_devices().unwrap_or(0);
        for i in 0..count {
            if let Ok(dev) = col.get_device_at_index(i) {
                if is_vb_cable(&endpoint_name(&dev)) {
                    summary.has_vb_cable = true;
                    break;
                }
            }
        }
    }
    summary
}

#[cfg(not(windows))]
pub fn probe_devices_summary() -> DeviceSummary {
    DeviceSummary {
        has_vb_cable: false,
        default_output: "Non-Windows".to_owned(),
    }
}

pub struct PcmPacket {
    pub rate: u32,
    pub channels: u8,
    pub pcm: Vec<u8>,
}

#[cfg(windows)]
fn render_loop(target_vb_cable: bool, rx: Receiver<PcmPacket>, stop: Arc<AtomicBool>) {
    use std::collections::VecDeque;
    use wasapi::{BufferFlags, DeviceEnumerator, Direction, SampleType, StreamMode, WaveFormat};

    if wasapi::initialize_mta().is_err() {
        eprintln!("[audio_in] COM init failed");
        return;
    }
    let Ok(enumerator) = DeviceEnumerator::new() else {
        eprintln!("[audio_in] DeviceEnumerator failed");
        return;
    };

    let device = if target_vb_cable {
        let Ok(col) = enumerator.get_device_collection(Direction::Render) else {
            eprintln!("[audio_in] Cannot list render devices for VB-CABLE");
            return;
        };
        let count = col.get_nbr_devices().unwrap_or(0);
        let mut found = None;
        for i in 0..count {
            if let Ok(d) = col.get_device_at_index(i) {
                if is_vb_cable(&endpoint_name(&d)) {
                    found = Some(d);
                    break;
                }
            }
        }
        let Some(d) = found else {
            eprintln!("[audio_in] VB-CABLE (CABLE Input) not found; phone mic requires VB-CABLE.");
            return;
        };
        d
    } else {
        let Ok(d) = enumerator.get_default_device(Direction::Render) else {
            eprintln!("[audio_in] Default render device unavailable");
            return;
        };
        d
    };

    let Ok(mut client) = device.get_iaudioclient() else {
        eprintln!("[audio_in] get_iaudioclient failed");
        return;
    };
    let out_rate = 48_000u32;
    let desired = WaveFormat::new(32, 32, SampleType::Float, out_rate as usize, 2, None);
    let mode = StreamMode::PollingShared {
        autoconvert: true,
        buffer_duration_hns: 200_000, // 20 ms
    };
    if let Err(e) = client.initialize_client(&desired, Direction::Render, mode, None) {
        eprintln!("[audio_in] Render init failed: {e:?}");
        return;
    }
    let Ok(render) = client.get_audiorenderclient() else {
        return;
    };
    if client.start_stream().is_err() {
        return;
    }

    let label = if target_vb_cable { "VB-CABLE mic" } else { "PC speakers" };
    println!("[audio_in] Renderer started for {label}: {}", endpoint_name(&device));

    let mut src_samples: Vec<f32> = Vec::with_capacity(8192);
    let mut pos: f64 = 0.0;
    let mut src_rate: f64 = 48000.0;
    let mut src_ch: usize = 2;
    let mut ring: VecDeque<u8> = VecDeque::with_capacity(48_000 * 8 / 4);
    let max_ring_bytes: usize = 48_000 * 8 / 8; // Cap at ~125 ms so latency never drifts
    let mut scratch: Vec<u8> = Vec::with_capacity(8192);

    while !stop.load(Ordering::Relaxed) {
        while let Ok(pkt) = rx.try_recv() {
            let ch = (pkt.channels as usize).clamp(1, 2);
            let r = pkt.rate.max(8000) as f64;
            if (r - src_rate).abs() > 0.5 || ch != src_ch {
                src_rate = r;
                src_ch = ch;
                src_samples.clear();
                pos = 0.0;
                ring.clear();
            }
            let frame_bytes = ch * 2;
            let usable = (pkt.pcm.len() / frame_bytes) * frame_bytes;
            for chunk in pkt.pcm[..usable].chunks_exact(frame_bytes) {
                for c in 0..ch {
                    let s = i16::from_le_bytes([chunk[c * 2], chunk[c * 2 + 1]]) as f32 / 32768.0;
                    src_samples.push(s);
                }
            }
        }

        let step = src_rate / (out_rate as f64);
        let frames = src_samples.len() / src_ch;
        while pos + 1.0 < frames as f64 {
            let idx = pos.floor() as usize;
            let frac = (pos - idx as f64) as f32;
            let i2 = (idx + 1).min(frames.saturating_sub(1));
            if src_ch == 1 {
                let v = src_samples[idx] + (src_samples[i2] - src_samples[idx]) * frac;
                let b = v.to_le_bytes();
                ring.extend(b);
                ring.extend(b);
            } else {
                let l = src_samples[idx * 2] + (src_samples[i2 * 2] - src_samples[idx * 2]) * frac;
                let r = src_samples[idx * 2 + 1]
                    + (src_samples[i2 * 2 + 1] - src_samples[idx * 2 + 1]) * frac;
                ring.extend(l.to_le_bytes());
                ring.extend(r.to_le_bytes());
            }
            pos += step;
        }
        let consumed = (pos.floor() as usize).min(frames);
        if consumed > 0 {
            src_samples.drain(0..consumed * src_ch);
            pos -= consumed as f64;
        }

        // Trim oldest samples if the ring exceeds 125 ms
        if ring.len() > max_ring_bytes {
            let drop_bytes = ((ring.len() - max_ring_bytes) / 8) * 8;
            ring.drain(0..drop_bytes);
        }

        let avail = client.get_available_space_in_frames().unwrap_or(0) as usize;
        if avail == 0 {
            thread::sleep(Duration::from_millis(2));
            continue;
        }
        let needed = avail * 8;
        scratch.resize(needed, 0);
        let take = needed.min(ring.len());
        for (i, b) in ring.drain(0..take).enumerate() {
            scratch[i] = b;
        }
        if take < needed {
            scratch[take..].fill(0);
        }
        let _ = render.write_to_device(&scratch, Some(BufferFlags::none()));
        thread::sleep(Duration::from_millis(2));
    }

    let _ = client.stop_stream();
    println!("[audio_in] Renderer stopped for {label}.");
}

#[cfg(not(windows))]
fn render_loop(_target_vb_cable: bool, rx: Receiver<PcmPacket>, stop: Arc<AtomicBool>) {
    while !stop.load(Ordering::Relaxed) {
        let _ = rx.recv_timeout(Duration::from_millis(100));
    }
}

pub struct AudioInState {
    pub last_apps_ms: AtomicU64,
    pub last_mic_ms: AtomicU64,
}

impl AudioInState {
    pub fn apps_active(&self) -> bool {
        let last = self.last_apps_ms.load(Ordering::Relaxed);
        last > 0 && now_ms().saturating_sub(last) < 1500
    }
    pub fn mic_active(&self) -> bool {
        let last = self.last_mic_ms.load(Ordering::Relaxed);
        last > 0 && now_ms().saturating_sub(last) < 1500
    }
}

struct SinkWorker {
    tx: Sender<PcmPacket>,
    stop: Arc<AtomicBool>,
    join: Option<thread::JoinHandle<()>>,
}

impl SinkWorker {
    fn start(target_vb_cable: bool, name: &str) -> Self {
        let (tx, rx) = bounded::<PcmPacket>(64);
        let stop = Arc::new(AtomicBool::new(false));
        let s = stop.clone();
        let join = thread::Builder::new()
            .name(name.into())
            .spawn(move || render_loop(target_vb_cable, rx, s))
            .expect("spawn audio_in worker");
        Self {
            tx,
            stop,
            join: Some(join),
        }
    }
    fn stop(mut self) {
        self.stop.store(true, Ordering::Relaxed);
        if let Some(j) = self.join.take() {
            let _ = j.join();
        }
    }
}

pub fn spawn_udp_receiver(
    stop: Arc<AtomicBool>,
    udp_port: u16,
    state: Arc<AudioInState>,
) -> thread::JoinHandle<()> {
    thread::Builder::new()
        .name("ae-udp-in".into())
        .spawn(move || {
            let sock = match UdpSocket::bind(("0.0.0.0", udp_port)) {
                Ok(s) => s,
                Err(e) => {
                    eprintln!("[audio_in] Failed to bind UDP {udp_port}: {e}");
                    return;
                }
            };
            let _ = sock.set_read_timeout(Some(Duration::from_millis(250)));
            let mut buf = [0u8; 2048];
            let mut apps_worker: Option<SinkWorker> = None;
            let mut mic_worker: Option<SinkWorker> = None;

            println!("[audio_in] Listening for Phone audio on UDP {udp_port}");
            while !stop.load(Ordering::Relaxed) {
                // Auto-release idle renderers after 2 seconds of silence
                if apps_worker.is_some() && !state.apps_active() {
                    if let Some(w) = apps_worker.take() {
                        w.stop();
                    }
                }
                if mic_worker.is_some() && !state.mic_active() {
                    if let Some(w) = mic_worker.take() {
                        w.stop();
                    }
                }

                match sock.recv_from(&mut buf) {
                    Ok((n, _src)) => {
                        let Some(hdr) = AudioHeader::decode(&buf[..n]) else {
                            continue;
                        };
                        let payload = &buf[AUDIO_HEADER_LEN..AUDIO_HEADER_LEN + hdr.payload_len as usize];
                        let pkt = PcmPacket {
                            rate: hdr.sample_rate,
                            channels: hdr.channels,
                            pcm: payload.to_vec(),
                        };
                        match hdr.stream_id {
                            STREAM_PHONE_APPS_TO_PC => {
                                state.last_apps_ms.store(now_ms(), Ordering::Relaxed);
                                if apps_worker.is_none() {
                                    apps_worker = Some(SinkWorker::start(false, "ae-apps-render"));
                                }
                                if let Some(w) = apps_worker.as_ref() {
                                    let _ = w.tx.try_send(pkt);
                                }
                            }
                            STREAM_PHONE_MIC_TO_PC => {
                                state.last_mic_ms.store(now_ms(), Ordering::Relaxed);
                                if mic_worker.is_none() {
                                    mic_worker = Some(SinkWorker::start(true, "ae-mic-render"));
                                }
                                if let Some(w) = mic_worker.as_ref() {
                                    let _ = w.tx.try_send(pkt);
                                }
                            }
                            _ => {}
                        }
                    }
                    Err(e)
                        if e.kind() == std::io::ErrorKind::WouldBlock
                            || e.kind() == std::io::ErrorKind::TimedOut => {}
                    Err(_) => thread::sleep(Duration::from_millis(20)),
                }
            }
            if let Some(w) = apps_worker.take() {
                w.stop();
            }
            if let Some(w) = mic_worker.take() {
                w.stop();
            }
            let _ = UDP_AUDIO_PORT;
        })
        .expect("spawn udp receiver thread")
}
