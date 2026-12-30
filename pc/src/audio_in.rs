use crate::log;
use crate::protocol::{
    AUDIO_HEADER_LEN, AudioHeader, STREAM_PHONE_APPS_TO_PC, STREAM_PHONE_MIC_TO_PC,
    UDP_AUDIO_PORT,
};
use crossbeam_channel::{Receiver, Sender, bounded};
use std::net::UdpSocket;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::thread;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

#[derive(Clone, Debug)]
pub struct DeviceSummary {
    pub has_vb_cable: bool,
    pub has_cable_input: bool,
    pub has_cable_output: bool,
    pub probe_ok: bool,
    pub default_output: String,
}

impl DeviceSummary {
    pub fn vb_state(&self) -> &'static str {
        if !self.probe_ok {
            "unknown"
        } else if self.has_cable_input && self.has_cable_output {
            "ready"
        } else if self.has_cable_input {
            "partial"
        } else if self.has_cable_output {
            "partial"
        } else {
            "missing"
        }
    }
}

#[derive(Clone, Copy, Debug)]
pub struct AudioInConfig {
    pub sample_rate: u32,
    pub channels: u8,
    pub buffer_ms: u32,
}

static PROBE_CACHE: OnceLock<Mutex<Option<(Instant, DeviceSummary)>>> = OnceLock::new();
static AUDIO_IN_ERROR: OnceLock<Mutex<Option<String>>> = OnceLock::new();
const PROBE_TTL: Duration = Duration::from_secs(5);

fn error_cell() -> &'static Mutex<Option<String>> {
    AUDIO_IN_ERROR.get_or_init(|| Mutex::new(None))
}

pub fn set_error(msg: Option<String>) {
    if let Ok(mut g) = error_cell().lock() {
        *g = msg;
    }
}

pub fn error() -> Option<String> {
    error_cell().lock().ok().and_then(|g| g.clone())
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

#[cfg(windows)]
fn normalize_name(name: &str) -> String {
    let cleaned: String = name
        .to_ascii_lowercase()
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() { c } else { ' ' })
        .collect();
    cleaned.split_whitespace().collect::<Vec<_>>().join(" ")
}

#[cfg(windows)]
fn is_vb_cable(name: &str) -> bool {
    let n = normalize_name(name);
    n.contains("cable input")
        || n.contains("cable output")
        || n.contains("vbcable")
        || n.contains("vb cable")
        || (n.contains("cable") && n.contains("vb audio"))
        || (n.contains("cable") && n.contains("virtual"))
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
fn collect_names(col: &wasapi::DeviceCollection, flag: &mut bool, names: &mut Vec<String>) {
    let count = col.get_nbr_devices().unwrap_or(0);
    for i in 0..count {
        if let Ok(dev) = col.get_device_at_index(i) {
            let name = endpoint_name(&dev);
            if is_vb_cable(&name) {
                *flag = true;
            }
            names.push(name);
        }
    }
}

#[cfg(windows)]
pub fn probe_devices_summary_fresh() -> DeviceSummary {
    use wasapi::{DeviceEnumerator, Direction};
    let mut summary = DeviceSummary {
        has_vb_cable: false,
        has_cable_input: false,
        has_cable_output: false,
        probe_ok: false,
        default_output: String::new(),
    };
    let hr = wasapi::initialize_mta();
    if hr.is_err() {
        log::log_warn(&format!("audio_in probe COM init failed 0x{:08X}", hr.0));
    }
    let Ok(enumerator) = DeviceEnumerator::new() else {
        log::log_warn("audio_in probe enumerator unavailable");
        return summary;
    };
    let mut render_names: Vec<String> = Vec::new();
    let mut capture_names: Vec<String> = Vec::new();
    if let Ok(col) = enumerator.get_device_collection(Direction::Render) {
        summary.probe_ok = true;
        collect_names(&col, &mut summary.has_cable_input, &mut render_names);
    }
    if let Ok(col) = enumerator.get_device_collection(Direction::Capture) {
        summary.probe_ok = true;
        collect_names(&col, &mut summary.has_cable_output, &mut capture_names);
    }
    if let Ok(def) = enumerator.get_default_device(Direction::Render) {
        summary.default_output = endpoint_name(&def);
    }
    summary.has_vb_cable = summary.has_cable_input;
    log_probe(&summary, &render_names, &capture_names);
    summary
}

#[cfg(windows)]
fn log_probe(summary: &DeviceSummary, render: &[String], capture: &[String]) {
    static LAST: OnceLock<Mutex<Option<(bool, bool, bool)>>> = OnceLock::new();
    let key = (
        summary.has_cable_input,
        summary.has_cable_output,
        summary.probe_ok,
    );
    let cell = LAST.get_or_init(|| Mutex::new(None));
    if let Ok(mut guard) = cell.lock() {
        if *guard == Some(key) {
            return;
        }
        *guard = Some(key);
    }
    log::log_info(&format!(
        "audio_in probe state={} cable_input={} cable_output={} ok={} render=[{}] capture=[{}]",
        summary.vb_state(),
        summary.has_cable_input,
        summary.has_cable_output,
        summary.probe_ok,
        render.join(" | "),
        capture.join(" | ")
    ));
}

#[cfg(not(windows))]
pub fn probe_devices_summary_fresh() -> DeviceSummary {
    DeviceSummary {
        has_vb_cable: false,
        has_cable_input: false,
        has_cable_output: false,
        probe_ok: false,
        default_output: "Non-Windows".to_owned(),
    }
}

pub fn probe_devices_summary() -> DeviceSummary {
    let cache = PROBE_CACHE.get_or_init(|| Mutex::new(None));
    if let Ok(guard) = cache.lock() {
        if let Some((at, ref summary)) = *guard {
            if at.elapsed() < PROBE_TTL {
                return summary.clone();
            }
        }
    }
    let fresh = probe_devices_summary_fresh();
    if let Ok(mut guard) = cache.lock() {
        *guard = Some((Instant::now(), fresh.clone()));
    }
    fresh
}

pub struct PcmPacket {
    pub rate: u32,
    pub channels: u8,
    pub pcm: Vec<u8>,
}

#[cfg(windows)]
fn copy_from_ring(ring: &mut std::collections::VecDeque<u8>, dst: &mut [u8]) -> usize {
    let take = dst.len().min(ring.len());
    if take == 0 {
        return 0;
    }
    let (s1, s2) = ring.as_slices();
    let n1 = take.min(s1.len());
    dst[..n1].copy_from_slice(&s1[..n1]);
    if n1 < take {
        let rem = take - n1;
        dst[n1..take].copy_from_slice(&s2[..rem]);
    }
    ring.drain(0..take);
    take
}

#[cfg(windows)]
fn render_loop(target_vb_cable: bool, buffer_ms: u32, rx: Receiver<PcmPacket>, stop: Arc<AtomicBool>) {
    use std::collections::VecDeque;
    use wasapi::{BufferFlags, DeviceEnumerator, Direction, SampleType, StreamMode, WaveFormat};

    if wasapi::initialize_mta().is_err() {
        log::log_error("audio_in COM init failed");
        return;
    }
    let Ok(enumerator) = DeviceEnumerator::new() else {
        log::log_error("audio_in DeviceEnumerator failed");
        return;
    };

    let device = if target_vb_cable {
        let Ok(col) = enumerator.get_device_collection(Direction::Render) else {
            log::log_error("audio_in cannot list render devices for VB-CABLE");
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
            log::log_warn("audio_in VB-CABLE (CABLE Input) not found");
            set_error(Some("vbcable_missing".to_owned()));
            return;
        };
        d
    } else {
        let Ok(d) = enumerator.get_default_device(Direction::Render) else {
            log::log_error("audio_in default render device unavailable");
            return;
        };
        d
    };

    let Ok(mut client) = device.get_iaudioclient() else {
        log::log_error("audio_in get_iaudioclient failed");
        return;
    };
    let out_rate = 48_000u32;
    let buf_ms = buffer_ms.clamp(10, 100);
    let desired = WaveFormat::new(32, 32, SampleType::Float, out_rate as usize, 2, None);
    let mut event_handle = None;
    let events_mode = StreamMode::EventsShared {
        autoconvert: true,
        buffer_duration_hns: (buf_ms as i64) * 10_000,
    };
    if client
        .initialize_client(&desired, Direction::Render, events_mode, None)
        .is_ok()
    {
        event_handle = client.set_get_eventhandle().ok();
    }
    if event_handle.is_none() {
        let polling_mode = StreamMode::PollingShared {
            autoconvert: true,
            buffer_duration_hns: (buf_ms as i64) * 10_000,
        };
        if let Err(e) = client.initialize_client(&desired, Direction::Render, polling_mode, None) {
            log::log_error(&format!("audio_in render init failed: {e:?}"));
            return;
        }
    }
    let Ok(render) = client.get_audiorenderclient() else {
        return;
    };
    if client.start_stream().is_err() {
        return;
    }
    if target_vb_cable {
        set_error(None);
        crate::audio_default::switch_to_vb_cable();
    }

    let label = if target_vb_cable { "VB-CABLE mic" } else { "PC speakers" };
    log::log_info(&format!(
        "audio_in started for {label}: {} ({out_rate} Hz, 2 ch, {buf_ms} ms)",
        endpoint_name(&device)
    ));

    let mode_label = if event_handle.is_some() { "events" } else { "polling" };
    log::log_info(&format!("audio_in {label} render mode={mode_label}"));
    let mut src_samples: Vec<f32> = Vec::with_capacity(16384);
    let mut pos: f64 = 0.0;
    let mut src_rate: f64 = 48000.0;
    let mut src_ch: usize = 2;
    let mut ring: VecDeque<u8> = VecDeque::with_capacity(out_rate as usize * 8 / 2);
    let max_ring_ms = buf_ms.max(40) * 3;
    let max_ring_bytes: usize = ((out_rate as usize) * 8 * (max_ring_ms as usize)) / 1000;
    let prebuffer_ms = buf_ms.clamp(15, 60) as usize;
    let prebuffer_bytes: usize = ((out_rate as usize) * 8 * prebuffer_ms) / 1000;
    let silence_chunk_bytes: usize = ((out_rate as usize) * 8 * 5) / 1000;
    let mut scratch: Vec<u8> = Vec::with_capacity(16384);
    let mut buffering = true;
    let mut underruns: u64 = 0;
    let mut overflows: u64 = 0;
    let mut last_stat = Instant::now();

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
                buffering = true;
                log::log_info(&format!(
                    "audio_in {label} stream format: {} Hz, {ch} ch",
                    pkt.rate
                ));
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
        if consumed >= 128 || consumed == frames {
            if consumed > 0 {
                src_samples.drain(0..consumed * src_ch);
                pos -= consumed as f64;
            }
        }

        if ring.len() > max_ring_bytes {
            let drop_bytes = ((ring.len() - max_ring_bytes) / 8) * 8;
            ring.drain(0..drop_bytes);
            overflows += 1;
        }

        if let Some(h) = event_handle.as_ref() {
            let _ = h.wait_for_event(5);
        }
        let avail = client.get_available_space_in_frames().unwrap_or(0) as usize;
        if avail == 0 {
            if event_handle.is_none() {
                thread::sleep(Duration::from_millis(1));
            }
            continue;
        }
        let needed = avail * 8;
        if buffering {
            if ring.len() < prebuffer_bytes {
                let z = needed.min(silence_chunk_bytes);
                scratch.resize(z, 0);
                scratch.fill(0);
                let _ = render.write_to_device(&scratch, Some(BufferFlags::none()));
                thread::sleep(Duration::from_millis(2));
                continue;
            }
            buffering = false;
        }
        scratch.resize(needed, 0);
        let take = copy_from_ring(&mut ring, &mut scratch[..needed]);
        if take < needed {
            scratch[take..].fill(0);
            if ring.is_empty() {
                buffering = true;
                underruns += 1;
            }
        }
        let _ = render.write_to_device(&scratch, Some(BufferFlags::none()));

        if (underruns > 0 || overflows > 0) && last_stat.elapsed() >= Duration::from_secs(10) {
            log::log_info(&format!(
                "audio_in {label} stats: underruns={underruns} overflows={overflows} ring_bytes={}",
                ring.len()
            ));
            underruns = 0;
            overflows = 0;
            last_stat = Instant::now();
        }
        if event_handle.is_none() {
            thread::sleep(Duration::from_millis(1));
        }
    }

    let stop_started = Instant::now();
    let _ = client.stop_stream();
    log::log_info(&format!("audio_in stopped for {label}"));
    if target_vb_cable {
        crate::audio_default::restore_default();
        log::log_info(&format!(
            "audio_in mic restore took {}ms",
            stop_started.elapsed().as_millis()
        ));
    }
}

#[cfg(not(windows))]
fn render_loop(_target_vb_cable: bool, _buffer_ms: u32, rx: Receiver<PcmPacket>, stop: Arc<AtomicBool>) {
    while !stop.load(Ordering::Relaxed) {
        let _ = rx.recv_timeout(Duration::from_millis(100));
    }
}

pub struct AudioInState {
    pub last_apps_ms: AtomicU64,
    pub last_mic_ms: AtomicU64,
    pub apps_stop_seq: AtomicU64,
    pub mic_stop_seq: AtomicU64,
    pub apps_cfg: Mutex<AudioInConfig>,
    pub mic_cfg: Mutex<AudioInConfig>,
}

impl AudioInState {
    pub fn new(apps_buffer_ms: u32, mic_buffer_ms: u32) -> Self {
        Self {
            last_apps_ms: AtomicU64::new(0),
            last_mic_ms: AtomicU64::new(0),
            apps_stop_seq: AtomicU64::new(0),
            mic_stop_seq: AtomicU64::new(0),
            apps_cfg: Mutex::new(AudioInConfig {
                sample_rate: 48000,
                channels: 2,
                buffer_ms: apps_buffer_ms.clamp(10, 100),
            }),
            mic_cfg: Mutex::new(AudioInConfig {
                sample_rate: 16000,
                channels: 1,
                buffer_ms: mic_buffer_ms.clamp(10, 100),
            }),
        }
    }
    pub fn apps_active(&self) -> bool {
        let last = self.last_apps_ms.load(Ordering::Relaxed);
        last > 0 && now_ms().saturating_sub(last) < 1500
    }
    pub fn mic_active(&self) -> bool {
        let last = self.last_mic_ms.load(Ordering::Relaxed);
        last > 0 && now_ms().saturating_sub(last) < 1500
    }
    pub fn request_apps_stop(&self) {
        self.last_apps_ms.store(0, Ordering::Relaxed);
        self.apps_stop_seq.fetch_add(1, Ordering::AcqRel);
    }
    pub fn request_mic_stop(&self) {
        self.last_mic_ms.store(0, Ordering::Relaxed);
        self.mic_stop_seq.fetch_add(1, Ordering::AcqRel);
    }
}

struct SinkWorker {
    tx: Sender<PcmPacket>,
    stop: Arc<AtomicBool>,
    buffer_ms: u32,
    join: Option<thread::JoinHandle<()>>,
}

impl SinkWorker {
    fn start(target_vb_cable: bool, buffer_ms: u32, name: &str) -> Self {
        let (tx, rx) = bounded::<PcmPacket>(128);
        let stop = Arc::new(AtomicBool::new(false));
        let s = stop.clone();
        let join = thread::Builder::new()
            .name(name.into())
            .spawn(move || render_loop(target_vb_cable, buffer_ms, rx, s))
            .expect("spawn audio_in worker");
        Self {
            tx,
            stop,
            buffer_ms,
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
                    log::log_error(&format!("audio_in bind UDP {udp_port} failed: {e}"));
                    return;
                }
            };
            let _ = sock.set_read_timeout(Some(Duration::from_millis(250)));
            let mut buf = [0u8; 2048];
            let mut apps_worker: Option<SinkWorker> = None;
            let mut mic_worker: Option<SinkWorker> = None;
            let mut apps_stop_seen = state.apps_stop_seq.load(Ordering::Acquire);
            let mut mic_stop_seen = state.mic_stop_seq.load(Ordering::Acquire);

            log::log_info(&format!("audio_in listening on UDP {udp_port}"));
            while !stop.load(Ordering::Relaxed) {
                let apps_stop_now = state.apps_stop_seq.load(Ordering::Acquire);
                if apps_stop_now != apps_stop_seen {
                    apps_stop_seen = apps_stop_now;
                    if let Some(w) = apps_worker.take() {
                        log::log_info("audio_in apps stream stopped on request");
                        w.stop();
                    }
                }
                let mic_stop_now = state.mic_stop_seq.load(Ordering::Acquire);
                if mic_stop_now != mic_stop_seen {
                    mic_stop_seen = mic_stop_now;
                    if let Some(w) = mic_worker.take() {
                        log::log_info("audio_in mic stream stopped on request");
                        w.stop();
                    }
                }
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
                                let want_buf = state.apps_cfg.lock().map(|c| c.buffer_ms).unwrap_or(20);
                                if apps_worker.as_ref().is_some_and(|w| w.buffer_ms != want_buf) {
                                    if let Some(w) = apps_worker.take() {
                                        w.stop();
                                    }
                                }
                                if apps_worker.is_none() {
                                    apps_worker = Some(SinkWorker::start(false, want_buf, "ae-apps-render"));
                                }
                                if let Some(w) = apps_worker.as_ref() {
                                    let _ = w.tx.try_send(pkt);
                                }
                            }
                            STREAM_PHONE_MIC_TO_PC => {
                                state.last_mic_ms.store(now_ms(), Ordering::Relaxed);
                                let want_buf = state.mic_cfg.lock().map(|c| c.buffer_ms).unwrap_or(20);
                                if mic_worker.as_ref().is_some_and(|w| w.buffer_ms != want_buf) {
                                    if let Some(w) = mic_worker.take() {
                                        w.stop();
                                    }
                                }
                                if mic_worker.is_none() {
                                    mic_worker = Some(SinkWorker::start(true, want_buf, "ae-mic-render"));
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
