use crate::control;
use crate::log;
use crate::protocol::{MAX_AUDIO_PAYLOAD, STREAM_PC_TO_PHONE, encode_audio_packet};
use std::net::{SocketAddr, UdpSocket};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::thread;

#[cfg(windows)]
fn capture_loop(
    target: SocketAddr,
    dst_rate: u32,
    dst_ch: u8,
    frame_ms: u32,
    stop: Arc<AtomicBool>,
    mute_pc: Arc<AtomicBool>,
) -> Result<(), String> {
    use std::collections::VecDeque;
    use wasapi::{DeviceEnumerator, Direction, SampleType, StreamMode, WaveFormat};

    wasapi::initialize_mta()
        .ok()
        .map_err(|e| format!("COM init failed: {e:?}"))?;
    let enumerator = DeviceEnumerator::new().map_err(|e| format!("DeviceEnumerator: {e:?}"))?;
    let device = enumerator
        .get_default_device(Direction::Render)
        .map_err(|e| format!("Default render device: {e:?}"))?;

    let mut client = device
        .get_iaudioclient()
        .map_err(|e| format!("Audio client: {e:?}"))?;

    let src_rate = 48_000u32;
    let src_ch = 2usize;
    let desired = WaveFormat::new(32, 32, SampleType::Float, src_rate as usize, src_ch, None);
    let mode = StreamMode::EventsShared {
        autoconvert: true,
        buffer_duration_hns: 200_000,
    };
    client
        .initialize_client(&desired, Direction::Capture, mode, None)
        .map_err(|e| format!("Loopback init failed: {e:?}"))?;
    let h_event = client
        .set_get_eventhandle()
        .map_err(|e| format!("Event handle: {e:?}"))?;
    let capture = client
        .get_audiocaptureclient()
        .map_err(|e| format!("Capture client: {e:?}"))?;

    let udp = UdpSocket::bind("0.0.0.0:0").map_err(|e| format!("UDP bind failed: {e}"))?;

    let mut mute_hold = mute_pc.load(Ordering::Relaxed).then(MuteHold::new);

    client
        .start_stream()
        .map_err(|e| format!("Start stream failed: {e:?}"))?;

    let mut raw_leftover: Vec<u8> = Vec::with_capacity(16);
    let mut src_samples: Vec<f32> = Vec::with_capacity(4800);
    let mut dst_samples: Vec<i16> = Vec::with_capacity(4800);
    let mut phase: f64 = 0.0;
    let step: f64 = (src_rate as f64) / (dst_rate as f64);

    let frame_samples = ((dst_rate as usize) * (frame_ms as usize) / 1000) * (dst_ch as usize);
    let chunk_samples = frame_samples.max(dst_ch as usize);
    let mut payload_buf = vec![0u8; chunk_samples * 2];
    let mut seq: u16 = 0;

    let mut deque: VecDeque<u8> = VecDeque::with_capacity(16384);
    while !stop.load(Ordering::Relaxed) {
        let want_mute = mute_pc.load(Ordering::Relaxed);
        if want_mute && mute_hold.is_none() {
            mute_hold = Some(MuteHold::new());
        } else if !want_mute {
            mute_hold = None;
        }

        let _ = h_event.wait_for_event(100);

        loop {
            deque.clear();
            match capture.read_from_device_to_deque(&mut deque) {
                Ok(_) => {
                    if deque.is_empty() {
                        break;
                    }
                    raw_leftover.extend(deque.drain(..));
                    let usable = (raw_leftover.len() / 4) * 4;
                    for chunk in raw_leftover[..usable].chunks_exact(4) {
                        src_samples.push(f32::from_le_bytes([
                            chunk[0], chunk[1], chunk[2], chunk[3],
                        ]));
                    }
                    raw_leftover.drain(0..usable);
                }
                Err(e) => return Err(format!("WASAPI capture read failed: {e:?}")),
            }

            let src_frames = src_samples.len() / src_ch;
            while phase + 1.0 < src_frames as f64 {
                let idx = phase.floor() as usize;
                let frac = (phase - idx as f64) as f32;
                let idx2 = (idx + 1).min(src_frames.saturating_sub(1));
                let l = src_samples[idx * 2] + (src_samples[idx2 * 2] - src_samples[idx * 2]) * frac;
                let r = src_samples[idx * 2 + 1]
                    + (src_samples[idx2 * 2 + 1] - src_samples[idx * 2 + 1]) * frac;
                if dst_ch == 1 {
                    let s = ((l + r) * 0.5).clamp(-1.0, 1.0);
                    dst_samples.push((s * 32767.0) as i16);
                } else {
                    dst_samples.push((l.clamp(-1.0, 1.0) * 32767.0) as i16);
                    dst_samples.push((r.clamp(-1.0, 1.0) * 32767.0) as i16);
                }
                phase += step;
            }
            let consumed = (phase.floor() as usize).min(src_frames);
            if consumed > 0 {
                src_samples.drain(0..consumed * src_ch);
                phase -= consumed as f64;
            }

            while dst_samples.len() >= chunk_samples {
                for (i, s) in dst_samples.drain(0..chunk_samples).enumerate() {
                    let b = s.to_le_bytes();
                    payload_buf[i * 2] = b[0];
                    payload_buf[i * 2 + 1] = b[1];
                }
                let frame_align = (dst_ch as usize) * 2;
                let max_slice = (MAX_AUDIO_PAYLOAD / frame_align) * frame_align;
                let mut offset = 0usize;
                while offset < payload_buf.len() {
                    let end = (offset + max_slice).min(payload_buf.len());
                    let pkt = encode_audio_packet(
                        STREAM_PC_TO_PHONE,
                        dst_ch,
                        dst_rate,
                        seq,
                        &payload_buf[offset..end],
                    );
                    let _ = udp.send_to(&pkt, target);
                    seq = seq.wrapping_add(1);
                    offset = end;
                }
            }
        }
    }

    let _ = client.stop_stream();
    drop(mute_hold);
    Ok(())
}

#[cfg(not(windows))]
fn capture_loop(
    _target: SocketAddr,
    _dst_rate: u32,
    _dst_ch: u8,
    _frame_ms: u32,
    stop: Arc<AtomicBool>,
    _mute_pc: Arc<AtomicBool>,
) -> Result<(), String> {
    while !stop.load(Ordering::Relaxed) {
        thread::sleep(std::time::Duration::from_millis(100));
    }
    Ok(())
}

static MUTE_STATE: std::sync::Mutex<(u32, bool)> = std::sync::Mutex::new((0, false));

#[cfg(windows)]
struct MuteHold;

#[cfg(windows)]
impl MuteHold {
    fn new() -> Self {
        let mut state = MUTE_STATE.lock().unwrap_or_else(|e| e.into_inner());
        if state.0 == 0 {
            state.1 = control::get_master_volume().1;
        }
        state.0 += 1;
        let _ = control::set_master_mute(true);
        MuteHold
    }
}

#[cfg(windows)]
impl Drop for MuteHold {
    fn drop(&mut self) {
        let mut state = MUTE_STATE.lock().unwrap_or_else(|e| e.into_inner());
        if state.0 > 0 {
            state.0 -= 1;
            if state.0 == 0 {
                let _ = control::set_master_mute(state.1);
            }
        }
    }
}

pub fn release_all_mutes() {
    let mut state = MUTE_STATE.lock().unwrap_or_else(|e| e.into_inner());
    if state.0 > 0 {
        state.0 = 0;
        let _ = control::set_master_mute(state.1);
    }
}

pub struct PcStreamHandle {
    pub stop: Arc<AtomicBool>,
    pub mute_pc: Arc<AtomicBool>,
    pub rate: u32,
    pub channels: u8,
    pub frame_ms: u32,
    pub target: SocketAddr,
    alive: Arc<AtomicBool>,
    join: Option<thread::JoinHandle<()>>,
}

pub fn clamp_rate(rate: u32) -> u32 {
    const ALLOWED: [u32; 5] = [16000, 24000, 32000, 44100, 48000];
    *ALLOWED
        .iter()
        .min_by_key(|&&a| a.abs_diff(rate))
        .unwrap_or(&48000)
}

impl PcStreamHandle {
    pub fn start(
        target: SocketAddr,
        sample_rate: u32,
        channels: u8,
        frame_ms: u32,
        mute_pc_initial: bool,
    ) -> Self {
        let rate = clamp_rate(sample_rate);
        let ch = if channels == 1 { 1 } else { 2 };
        let fm = frame_ms.clamp(5, 40);
        if rate != sample_rate || ch != channels || fm != frame_ms {
            log::log_warn(&format!(
                "audio_out clamped requested {sample_rate} Hz/{channels} ch/{frame_ms} ms -> {rate} Hz/{ch} ch/{fm} ms"
            ));
        }
        let stop = Arc::new(AtomicBool::new(false));
        let mute_pc = Arc::new(AtomicBool::new(mute_pc_initial));
        let alive = Arc::new(AtomicBool::new(true));
        let s = stop.clone();
        let m = mute_pc.clone();
        let a = alive.clone();
        let join = thread::Builder::new()
            .name("ae-pc-out".into())
            .spawn(move || {
                log::log_info(&format!(
                    "audio_out start -> {target} ({rate} Hz, {ch} ch, {fm} ms)"
                ));
                if let Err(e) = capture_loop(target, rate, ch, fm, s.clone(), m) {
                    log::log_error(&format!("audio_out error: {e}"));
                    s.store(true, Ordering::Relaxed);
                }
                a.store(false, Ordering::Relaxed);
                log::log_info("audio_out stopped");
            })
            .expect("spawn audio_out thread");
        Self {
            stop,
            mute_pc,
            rate,
            channels: ch,
            frame_ms: fm,
            target,
            alive,
            join: Some(join),
        }
    }

    /// True while the capture thread is still running, so a dead stream is
    /// always restarted instead of being mistaken for a healthy one.
    pub fn is_alive(&self) -> bool {
        self.alive.load(Ordering::Relaxed)
    }

    /// Does this stream already run the format the phone just asked for, and
    /// is it still sending to the same place?
    pub fn matches(&self, target: SocketAddr, sample_rate: u32, channels: u8, frame_ms: u32) -> bool {
        self.target == target
            && self.rate == clamp_rate(sample_rate)
            && self.channels == (if channels == 1 { 1 } else { 2 })
            && self.frame_ms == frame_ms.clamp(5, 40)
    }

    pub fn stop(mut self) {
        self.stop.store(true, Ordering::Relaxed);
        if let Some(j) = self.join.take() {
            let _ = j.join();
        }
    }
}

impl Drop for PcStreamHandle {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
    }
}
