use std::fs::{self, File, OpenOptions};
use std::io::Write;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

pub const MAX_LOG_BYTES: u64 = 1_048_576;
pub const MAX_LOG_FILES: u32 = 2;
const ROTATED_NAME: &str = "server.log.1";

struct Logger {
    file: Mutex<Option<File>>,
    size: AtomicU64,
    mirror_console: AtomicBool,
    last_error: Mutex<Option<String>>,
}

static LOGGER: OnceLock<Logger> = OnceLock::new();
static NOTIFY: OnceLock<Mutex<Option<fn(&str)>>> = OnceLock::new();

pub fn set_notify(f: Option<fn(&str)>) {
    if let Ok(mut g) = NOTIFY.get_or_init(|| Mutex::new(None)).lock() {
        *g = f;
    }
}

fn notify(line: &str) {
    let cb = NOTIFY
        .get()
        .and_then(|m| m.lock().ok().and_then(|g| *g));
    if let Some(f) = cb {
        f(line);
    }
}

fn stamp() -> String {
    #[cfg(windows)]
    {
        let st = unsafe { windows::Win32::System::SystemInformation::GetLocalTime() };
        format!(
            "{:02}:{:02}:{:02}.{:03}",
            st.wHour, st.wMinute, st.wSecond, st.wMilliseconds
        )
    }
    #[cfg(not(windows))]
    {
        let d = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap_or_default();
        let secs = d.as_secs() % 86_400;
        format!(
            "{:02}:{:02}:{:02}.{:03}",
            secs / 3600,
            (secs % 3600) / 60,
            secs % 60,
            d.subsec_millis()
        )
    }
}

pub fn data_dir() -> PathBuf {
    let base = std::env::var_os("LOCALAPPDATA")
        .or_else(|| std::env::var_os("APPDATA"))
        .or_else(|| std::env::var_os("HOME"))
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from("."));
    base.join("AESandbox")
}

pub fn log_path() -> PathBuf {
    data_dir().join("server.log")
}

pub fn status_path() -> PathBuf {
    data_dir().join("status.json")
}

pub fn config_path() -> PathBuf {
    data_dir().join("config.json")
}

pub fn setup_path() -> PathBuf {
    data_dir().join("setup.json")
}

pub fn run_path() -> PathBuf {
    data_dir().join("run.json")
}

pub fn guard_path() -> PathBuf {
    data_dir().join("guard.json")
}

pub fn init(mirror_console: bool) -> PathBuf {
    let dir = data_dir();
    let _ = fs::create_dir_all(&dir);
    let path = dir.join("server.log");
    let mut size = fs::metadata(&path).map(|m| m.len()).unwrap_or(0);
    if size >= MAX_LOG_BYTES {
        let rotated = dir.join(ROTATED_NAME);
        let _ = fs::remove_file(&rotated);
        let _ = fs::rename(&path, &rotated);
        size = 0;
    }
    let file = OpenOptions::new().create(true).append(true).open(&path).ok();
    let _ = LOGGER.set(Logger {
        file: Mutex::new(file),
        size: AtomicU64::new(size),
        mirror_console: AtomicBool::new(mirror_console),
        last_error: Mutex::new(None),
    });
    path
}

pub fn timestamp_iso() -> String {
    let d = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default();
    let secs = d.as_secs();
    let millis = d.subsec_millis();
    format!("{secs}.{millis:03}")
}

fn rotate(slot: &mut Option<File>, size: &AtomicU64) {
    if let Some(f) = slot.take() {
        let _ = f.sync_data();
        drop(f);
    }
    let dir = data_dir();
    let path = dir.join("server.log");
    let rotated = dir.join(ROTATED_NAME);
    let _ = fs::remove_file(&rotated);
    let _ = fs::rename(&path, &rotated);
    *slot = OpenOptions::new().create(true).append(true).open(&path).ok();
    size.store(0, Ordering::Relaxed);
}

pub fn log_line(level: &str, msg: &str) {
    let line = format!("{} {:<5} {}\n", stamp(), level, msg);
    if let Some(logger) = LOGGER.get() {
        if level == "ERROR" {
            if let Ok(mut e) = logger.last_error.lock() {
                *e = Some(msg.to_owned());
            }
        }
        if logger.mirror_console.load(Ordering::Relaxed) {
            let _ = std::io::stdout().write_all(line.as_bytes());
            let _ = std::io::stdout().flush();
        }
        if let Ok(mut guard) = logger.file.lock() {
            if let Some(f) = guard.as_mut() {
                let _ = f.write_all(line.as_bytes());
                let _ = f.flush();
            }
            let written = logger.size.fetch_add(line.len() as u64, Ordering::Relaxed) + line.len() as u64;
            if written >= MAX_LOG_BYTES {
                rotate(&mut guard, &logger.size);
            }
        }
        notify(&line);
    }
}

pub fn clear() {
    let dir = data_dir();
    let path = dir.join("server.log");
    let rotated = dir.join(ROTATED_NAME);
    if let Some(logger) = LOGGER.get() {
        if let Ok(mut guard) = logger.file.lock() {
            if let Some(f) = guard.take() {
                let _ = f.sync_data();
                drop(f);
            }
            let _ = fs::remove_file(&rotated);
            let _ = fs::remove_file(&path);
            *guard = OpenOptions::new().create(true).append(true).open(&path).ok();
            logger.size.store(0, Ordering::Relaxed);
        }
        log_line("INFO", "log cleared by user");
    }
}

pub fn current_size() -> u64 {
    LOGGER
        .get()
        .map(|l| l.size.load(Ordering::Relaxed))
        .unwrap_or_else(|| fs::metadata(log_path()).map(|m| m.len()).unwrap_or(0))
}

pub fn flush() {
    if let Some(logger) = LOGGER.get() {
        if let Ok(mut guard) = logger.file.lock() {
            if let Some(f) = guard.as_mut() {
                let _ = f.flush();
            }
        }
    }
}

pub fn last_error() -> Option<String> {
    LOGGER
        .get()
        .and_then(|l| l.last_error.lock().ok().and_then(|g| g.clone()))
}

pub fn log_info(msg: &str) {
    log_line("INFO", msg);
}

pub fn log_warn(msg: &str) {
    log_line("WARN", msg);
}

pub fn log_error(msg: &str) {
    log_line("ERROR", msg);
}
