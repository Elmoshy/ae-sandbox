use crate::control;
use crate::protocol::{STREAM_PC_TO_PHONE, encode_audio_packet};
use std::net::{SocketAddr, UdpSocket};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::thread;

#[cfg(windows)]
fn capture_loop(
    target: SocketAddr,
    dst_rate: u32,
    dst_ch: u8,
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
        buffer_duration_hns: 200_000, // 20 ms WASAPI buffer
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

    // Optional: mute the physical laptop speakers while streaming to phone,
    // remembering the previous mute state to restore cleanly on stop.
    let (_, was_muted) = control::get_master_volume();
    let mut currently_muted_by_us = false;
    if mute_pc.load(Ordering::Relaxed) && !was_muted {
        let _ = control::set_master_mute(true);
        currently_muted_by_us = true;
    }

    client
        .start_stream()
        .map_err(|e| format!("Start stream failed: {e:?}"))?;

    let mut raw_leftover: Vec<u8> = Vec::with_capacity(16);
    let mut src_samples: Vec<f32> = Vec::with_capacity(4800);
    let mut dst_samples: Vec<i16> = Vec::with_capacity(2400);
    let mut phase: f64 = 0.0; // Continuous resampler phase (prevents clicks/pops!)
    let step: f64 = (src_rate as f64) / (dst_rate as f64);

    // 5 ms chunks keep UDP packets well under MTU (48kHz stereo 5ms = 960 bytes)
    let chunk_samples = ((dst_rate as usize) / 200) * (dst_ch as usize);
    let mut payload_buf = vec![0u8; chunk_samples * 2];
    let mut seq: u16 = 0;

    while !stop.load(Ordering::Relaxed) {
        let want_mute = mute_pc.load(Ordering::Relaxed);
        if want_mute && !currently_muted_by_us {
            let _ = control::set_master_mute(true);
            currently_muted_by_us = true;
        } else if !want_mute && currently_muted_by_us {
            let _ = control::set_master_mute(was_muted);
            currently_muted_by_us = false;
        }

        let _ = h_event.wait_for_event(100);

        loop {
            let mut deque: VecDeque<u8> = VecDeque::new();
            match capture.read_from_device_to_deque(&mut deque) {
                Ok(_) => {
                    if deque.is_empty() {
                        break;
                    }
                    raw_leftover.extend(deque);
                    let usable = (raw_leftover.len() / 4) * 4;
                    for chunk in raw_leftover[..usable].chunks_exact(4) {
                        src_samples.push(f32::from_le_bytes([
                            chunk[0], chunk[1], chunk[2], chunk[3],
                        ]));
                    }
                    raw_leftover.drain(0..usable);
                }
                Err(_) => break,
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
                let pkt = encode_audio_packet(STREAM_PC_TO_PHONE, dst_ch, dst_rate, seq, &payload_buf);
                let _ = udp.send_to(&pkt, target);
                seq = seq.wrapping_add(1);
            }
        }
    }

    let _ = client.stop_stream();
    if currently_muted_by_us {
        let _ = control::set_master_mute(was_muted);
    }
    Ok(())
}

#[cfg(not(windows))]
fn capture_loop(
    _target: SocketAddr,
    _dst_rate: u32,
    _dst_ch: u8,
    stop: Arc<AtomicBool>,
    _mute_pc: Arc<AtomicBool>,
) -> Result<(), String> {
    while !stop.load(Ordering::Relaxed) {
        thread::sleep(std::time::Duration::from_millis(100));
    }
    Ok(())
}

pub struct PcStreamHandle {
    pub stop: Arc<AtomicBool>,
    pub mute_pc: Arc<AtomicBool>,
    join: Option<thread::JoinHandle<()>>,
}

impl PcStreamHandle {
    pub fn start(
        target: SocketAddr,
        sample_rate: u32,
        channels: u8,
        mute_pc_initial: bool,
    ) -> Self {
        let rate = match sample_rate {
            16000 | 24000 | 32000 | 44100 | 48000 => sample_rate,
            _ => 48000,
        };
        let ch = if channels == 1 { 1 } else { 2 };
        let stop = Arc::new(AtomicBool::new(false));
        let mute_pc = Arc::new(AtomicBool::new(mute_pc_initial));
        let s = stop.clone();
        let m = mute_pc.clone();
        let join = thread::Builder::new()
            .name("ae-pc-out".into())
            .spawn(move || {
                println!("[audio_out] Streaming PC -> {target} ({rate} Hz, {ch} ch)");
                if let Err(e) = capture_loop(target, rate, ch, s.clone(), m) {
                    eprintln!("[audio_out] Error: {e}");
                    s.store(true, Ordering::Relaxed);
                }
                println!("[audio_out] Stopped.");
            })
            .expect("spawn audio_out thread");
        Self {
            stop,
            mute_pc,
            join: Some(join),
        }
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
