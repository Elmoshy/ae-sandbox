use crate::{log, tray};
use serde_json::{Value, json};
use std::fs::{self, File};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::thread;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const MAX_PHOTO_BYTES: u64 = 50 * 1024 * 1024;
const MAX_HEADER_BYTES: u64 = 8192;
const MAX_ACTIVE_UPLOADS: usize = 4;
pub const DEFAULT_PHOTO_FOLDER: &str = "Æ SANDBOX";

static ACTIVE_UPLOADS: AtomicUsize = AtomicUsize::new(0);
static TEMP_COUNTER: AtomicU64 = AtomicU64::new(1);
static LAST_FOLDER: OnceLock<Mutex<String>> = OnceLock::new();

fn last_folder_cell() -> &'static Mutex<String> {
    LAST_FOLDER.get_or_init(|| Mutex::new(DEFAULT_PHOTO_FOLDER.to_owned()))
}

pub fn last_folder() -> String {
    last_folder_cell()
        .lock()
        .map(|s| s.clone())
        .unwrap_or_else(|_| DEFAULT_PHOTO_FOLDER.to_owned())
}

fn is_windows_reserved(stem: &str) -> bool {
    let u = stem.to_ascii_uppercase();
    matches!(
        u.as_str(),
        "CON" | "PRN" | "AUX" | "NUL"
            | "COM1" | "COM2" | "COM3" | "COM4" | "COM5" | "COM6" | "COM7" | "COM8" | "COM9"
            | "LPT1" | "LPT2" | "LPT3" | "LPT4" | "LPT5" | "LPT6" | "LPT7" | "LPT8" | "LPT9"
    )
}

fn sanitize_name(raw: &str, fallback: &str) -> String {
    let cleaned: String = raw
        .chars()
        .filter(|c| !matches!(c, '<' | '>' | ':' | '"' | '/' | '\\' | '|' | '?' | '*') && !c.is_control())
        .collect();
    let trimmed = cleaned.trim().trim_matches('.');
    if trimmed.is_empty() {
        return fallback.to_owned();
    }
    let truncated: String = trimmed.chars().take(64).collect();
    let stem = truncated.split('.').next().unwrap_or(&truncated);
    if is_windows_reserved(stem) {
        format!("_{truncated}")
    } else {
        truncated
    }
}

fn sanitize_filename(raw: &str, fallback: &str) -> String {
    let name = sanitize_name(raw, fallback);
    if let Some((stem, ext)) = name.rsplit_once('.') {
        let lower = ext.to_ascii_lowercase();
        let allowed = matches!(lower.as_str(), "jpg" | "jpeg" | "png" | "webp" | "heic" | "bmp");
        if allowed && !stem.is_empty() {
            return format!("{stem}.{lower}");
        }
        if !stem.is_empty() {
            return format!("{stem}.jpg");
        }
    }
    format!("{name}.jpg")
}

pub fn pictures_dir(folder: &str) -> PathBuf {
    let home = std::env::var_os("USERPROFILE")
        .or_else(|| std::env::var_os("HOME"))
        .map(PathBuf::from)
        .unwrap_or_else(log::data_dir);
    let safe_folder = sanitize_name(folder, DEFAULT_PHOTO_FOLDER);
    home.join("Pictures").join(safe_folder)
}

fn default_filename() -> String {
    let secs = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    format!("photo_{secs}.jpg")
}

fn unique_dest(dir: &PathBuf, name: &str) -> PathBuf {
    let candidate = dir.join(name);
    if !candidate.exists() {
        return candidate;
    }
    let stem = candidate
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("photo");
    let ext = candidate
        .extension()
        .and_then(|s| s.to_str())
        .unwrap_or("jpg");
    for idx in 1..1000 {
        let next = dir.join(format!("{stem}_{idx}.{ext}"));
        if !next.exists() {
            return next;
        }
    }
    let ms = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis())
        .unwrap_or(0);
    dir.join(format!("{stem}_{ms}.{ext}"))
}

fn send_reply(stream: &mut TcpStream, v: &Value) {
    let mut s = v.to_string();
    s.push('\n');
    let _ = stream.write_all(s.as_bytes());
    let _ = stream.flush();
}

struct UploadGuard;

impl UploadGuard {
    fn try_acquire() -> Option<Self> {
        let prev = ACTIVE_UPLOADS.fetch_add(1, Ordering::AcqRel);
        if prev >= MAX_ACTIVE_UPLOADS {
            ACTIVE_UPLOADS.fetch_sub(1, Ordering::AcqRel);
            None
        } else {
            Some(Self)
        }
    }
}

impl Drop for UploadGuard {
    fn drop(&mut self) {
        ACTIVE_UPLOADS.fetch_sub(1, Ordering::AcqRel);
    }
}

fn send_error(stream: &mut TcpStream, code: &str, detail: &str) {
    send_reply(
        stream,
        &json!({ "ok": false, "code": code, "error": detail }),
    );
}

fn handle_photo_client(stream: TcpStream, peer: String) {
    let _ = stream.set_nonblocking(false);
    let _ = stream.set_read_timeout(Some(Duration::from_secs(30)));
    let _ = stream.set_write_timeout(Some(Duration::from_secs(10)));
    let _ = stream.set_nodelay(true);
    let mut writer = match stream.try_clone() {
        Ok(w) => w,
        Err(e) => {
            log::log_warn(&format!("photo peer {peer} clone failed: {e}"));
            return;
        }
    };
    let Some(_guard) = UploadGuard::try_acquire() else {
        log::log_warn(&format!("photo peer {peer} rejected: server busy"));
        send_error(&mut writer, "busy", "server busy");
        return;
    };

    let mut reader = BufReader::with_capacity(65536, stream);
    let mut header = String::new();
    let header_read = (&mut reader)
        .take(MAX_HEADER_BYTES)
        .read_line(&mut header)
        .unwrap_or(0);
    if header_read == 0 {
        log::log_warn(&format!("photo peer {peer} closed before header"));
        return;
    }
    if header_read as u64 >= MAX_HEADER_BYTES && !header.ends_with('\n') {
        send_error(&mut writer, "header_too_large", "header too large");
        return;
    }
    let Ok(meta) = serde_json::from_str::<Value>(header.trim()) else {
        log::log_warn(&format!("photo peer {peer} invalid header"));
        send_error(&mut writer, "invalid_header", "invalid header");
        return;
    };
    let want = meta.get("want").and_then(|v| v.as_str()).unwrap_or("");
    if want == "screenshot" {
        match crate::screen::capture_bmp() {
            Ok((bytes, width, height)) => {
                send_reply(
                    &mut writer,
                    &json!({
                        "ok": true,
                        "kind": "screenshot",
                        "format": "bmp",
                        "width": width,
                        "height": height,
                        "size": bytes.len(),
                    }),
                );
                if writer.write_all(&bytes).is_err() {
                    log::log_warn(&format!("screenshot send failed peer={peer}"));
                }
                let _ = writer.flush();
                log::log_info(&format!("screenshot sent peer={peer} bytes={}", bytes.len()));
            }
            Err(e) => {
                log::log_error(&format!("screenshot capture failed: {e}"));
                send_error(&mut writer, "screenshot", &e);
            }
        }
        return;
    }
    let size = meta.get("size").and_then(|v| v.as_u64()).unwrap_or(0);
    if size == 0 || size > MAX_PHOTO_BYTES {
        log::log_warn(&format!("photo peer {peer} invalid size={size}"));
        send_error(&mut writer, "invalid_size", "invalid size");
        return;
    }
    let folder = meta
        .get("folder")
        .and_then(|v| v.as_str())
        .unwrap_or(DEFAULT_PHOTO_FOLDER);
    let safe_folder = sanitize_name(folder, DEFAULT_PHOTO_FOLDER);
    let raw_name = meta
        .get("filename")
        .and_then(|v| v.as_str())
        .unwrap_or("");
    let safe_name = sanitize_filename(raw_name, &default_filename());

    let dir = pictures_dir(&safe_folder);
    if let Err(e) = fs::create_dir_all(&dir) {
        log::log_error(&format!("photo mkdir failed {}: {e}", dir.to_string_lossy()));
        send_error(&mut writer, "mkdir", &e.to_string());
        return;
    }

    let tmp_id = TEMP_COUNTER.fetch_add(1, Ordering::Relaxed);
    let tmp = dir.join(format!(".{}.{}.{tmp_id}.part", safe_name, std::process::id()));
    let mut out = match File::create(&tmp) {
        Ok(f) => f,
        Err(e) => {
            log::log_error(&format!("photo create failed: {e}"));
            send_error(&mut writer, "create", &e.to_string());
            return;
        }
    };

    let mut remaining = size;
    let mut buf = [0u8; 65536];
    let mut idle_rounds = 0u32;
    while remaining > 0 {
        let want = remaining.min(buf.len() as u64) as usize;
        match reader.read(&mut buf[..want]) {
            Ok(0) => {
                drop(out);
                let _ = fs::remove_file(&tmp);
                log::log_warn(&format!(
                    "photo upload truncated peer={peer} left={remaining}"
                ));
                send_error(&mut writer, "truncated", "truncated");
                return;
            }
            Ok(n) => {
                idle_rounds = 0;
                if let Err(e) = out.write_all(&buf[..n]) {
                    drop(out);
                    let _ = fs::remove_file(&tmp);
                    log::log_error(&format!("photo write failed: {e}"));
                    send_error(&mut writer, "write", &e.to_string());
                    return;
                }
                remaining -= n as u64;
            }
            Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                idle_rounds += 1;
                if idle_rounds > 1200 {
                    drop(out);
                    let _ = fs::remove_file(&tmp);
                    log::log_warn(&format!(
                        "photo upload stalled peer={peer} left={remaining}"
                    ));
                    send_error(&mut writer, "timeout", "upload stalled");
                    return;
                }
                thread::sleep(Duration::from_millis(10));
            }
            Err(e) if e.kind() == std::io::ErrorKind::TimedOut => {
                drop(out);
                let _ = fs::remove_file(&tmp);
                log::log_warn(&format!(
                    "photo upload timeout peer={peer} left={remaining}"
                ));
                send_error(&mut writer, "timeout", "read timeout");
                return;
            }
            Err(e) => {
                drop(out);
                let _ = fs::remove_file(&tmp);
                log::log_error(&format!("photo read failed peer={peer}: {e}"));
                send_error(&mut writer, "read", &e.to_string());
                return;
            }
        }
    }
    if let Err(e) = out.flush() {
        drop(out);
        let _ = fs::remove_file(&tmp);
        log::log_error(&format!("photo flush failed: {e}"));
        send_error(&mut writer, "write", &e.to_string());
        return;
    }
    let _ = out.sync_data();
    drop(out);

    let final_dest = unique_dest(&dir, &safe_name);
    if let Err(e) = fs::rename(&tmp, &final_dest) {
        let _ = fs::remove_file(&tmp);
        log::log_error(&format!("photo rename failed: {e}"));
        send_error(&mut writer, "rename", &e.to_string());
        return;
    }

    if let Ok(mut last) = last_folder_cell().lock() {
        *last = safe_folder.clone();
    }

    let final_name = final_dest
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("photo.jpg")
        .to_owned();
    let full_str = final_dest.to_string_lossy().into_owned();
    log::log_info(&format!(
        "photo saved peer={peer} path=\"{full_str}\" bytes={size}"
    ));
    tray::show_balloon("تم حفظ صورة جديدة", &format!("{safe_folder}\\{final_name}"));
    send_reply(
        &mut writer,
        &json!({ "ok": true, "path": full_str, "filename": final_name, "bytes": size, "folder": safe_folder }),
    );
}

pub fn spawn_photo_server(stop: Arc<AtomicBool>, port: u16) -> thread::JoinHandle<()> {
    thread::Builder::new()
        .name("ae-photo-in".into())
        .spawn(move || {
            let listener = match TcpListener::bind(("0.0.0.0", port)) {
                Ok(l) => l,
                Err(e) => {
                    log::log_error(&format!("photo bind 0.0.0.0:{port} failed: {e}"));
                    return;
                }
            };
            let _ = listener.set_nonblocking(true);
            log::log_info(&format!("photo receiver listening on TCP {port}"));
            while !stop.load(Ordering::Relaxed) {
                match listener.accept() {
                    Ok((stream, peer)) => {
                        thread::spawn(move || handle_photo_client(stream, peer.to_string()));
                    }
                    Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                        thread::sleep(Duration::from_millis(60));
                    }
                    Err(_) => thread::sleep(Duration::from_millis(60)),
                }
            }
        })
        .expect("spawn photo server")
}
