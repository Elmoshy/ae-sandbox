use crate::log;
use serde_json::{Value, json};
use std::fs;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Mutex, OnceLock};
use std::time::{Instant, SystemTime, UNIX_EPOCH};

const MAX_ATTEMPTS: usize = 5;
const WINDOW_SECS: u64 = 600;

struct GuardState {
    started_at: Instant,
    unclean_exits: usize,
    last_exit_code: i32,
    last_exit_reason: String,
    last_exit_at: String,
}

static STATE: OnceLock<Mutex<GuardState>> = OnceLock::new();
static SAFE_MODE: AtomicBool = AtomicBool::new(false);

fn now_secs() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn state_cell() -> &'static Mutex<GuardState> {
    STATE.get_or_init(|| {
        Mutex::new(GuardState {
            started_at: Instant::now(),
            unclean_exits: 0,
            last_exit_code: 0,
            last_exit_reason: "none".to_owned(),
            last_exit_at: String::new(),
        })
    })
}

fn load_attempts() -> Vec<u64> {
    let Ok(raw) = fs::read_to_string(log::guard_path()) else {
        return Vec::new();
    };
    let Ok(v) = serde_json::from_str::<Value>(&raw) else {
        return Vec::new();
    };
    v.get("attempts")
        .and_then(|a| a.as_array())
        .map(|arr| arr.iter().filter_map(|x| x.as_u64()).collect())
        .unwrap_or_default()
}

fn save_attempts(attempts: &[u64]) {
    let _ = fs::create_dir_all(log::data_dir());
    let v = json!({ "attempts": attempts });
    let _ = fs::write(log::guard_path(), v.to_string());
}

fn write_run_marker(exe: &Path) {
    let _ = fs::create_dir_all(log::data_dir());
    let v = json!({
        "startedAt": log::timestamp_iso(),
        "pid": std::process::id(),
        "version": env!("CARGO_PKG_VERSION"),
        "exePath": exe.to_string_lossy(),
    });
    let _ = fs::write(log::run_path(), v.to_string());
}

pub fn on_start(exe: &Path) {
    let _ = state_cell();
    let now = now_secs();
    let mut attempts: Vec<u64> = load_attempts()
        .into_iter()
        .filter(|&t| now.saturating_sub(t) <= WINDOW_SECS)
        .collect();

    if let Ok(raw) = fs::read_to_string(log::run_path()) {
        let prev = serde_json::from_str::<Value>(&raw).ok();
        let started = prev
            .as_ref()
            .and_then(|v| v.get("startedAt"))
            .and_then(|x| x.as_str())
            .unwrap_or("unknown");
        let pid = prev
            .as_ref()
            .and_then(|v| v.get("pid"))
            .and_then(|x| x.as_u64())
            .unwrap_or(0);
        log::log_warn(&format!(
            "previous run did not exit cleanly started={started} pid={pid}"
        ));
        attempts.push(now);
        save_attempts(&attempts);
        if attempts.len() >= MAX_ATTEMPTS {
            SAFE_MODE.store(true, Ordering::Relaxed);
            log::log_error(&format!(
                "safe mode: {} crashes in 10 min, server not started",
                attempts.len()
            ));
        } else {
            log::log_info(&format!("restart attempt {}/{MAX_ATTEMPTS}", attempts.len()));
        }
    } else if attempts.len() >= MAX_ATTEMPTS {
        SAFE_MODE.store(true, Ordering::Relaxed);
        log::log_error(&format!(
            "safe mode: {} crashes in 10 min, server not started",
            attempts.len()
        ));
    }

    if let Ok(mut g) = state_cell().lock() {
        g.started_at = Instant::now();
        g.unclean_exits = attempts.len();
    }
    write_run_marker(exe);
}

pub fn maybe_clear_after_stable_run() {
    if SAFE_MODE.load(Ordering::Relaxed) {
        return;
    }
    let stable = state_cell()
        .lock()
        .map(|g| g.started_at.elapsed().as_secs() >= WINDOW_SECS && g.unclean_exits > 0)
        .unwrap_or(false);
    if stable {
        clear_attempts();
    }
}

pub fn clear_attempts() {
    SAFE_MODE.store(false, Ordering::Relaxed);
    save_attempts(&[]);
    if let Ok(mut g) = state_cell().lock() {
        g.unclean_exits = 0;
    }
    log::log_info("guard crash counter cleared");
}

pub fn safe_mode() -> bool {
    SAFE_MODE.load(Ordering::Relaxed)
}

pub fn on_clean_exit(code: i32, reason: &str) {
    let uptime = state_cell()
        .lock()
        .map(|g| g.started_at.elapsed().as_secs())
        .unwrap_or(0);
    let last_err = log::last_error().unwrap_or_else(|| "none".to_owned());
    let at = log::timestamp_iso();
    if let Ok(mut g) = state_cell().lock() {
        g.last_exit_code = code;
        g.last_exit_reason = reason.to_owned();
        g.last_exit_at = at;
    }
    let _ = fs::remove_file(log::run_path());
    log::log_line(
        "EXIT",
        &format!("code={code} reason={reason} uptime={uptime}s last_error=\"{last_err}\""),
    );
    log::flush();
}

pub fn status_json() -> Value {
    let (unclean, code, reason, at) = state_cell()
        .lock()
        .map(|g| {
            (
                g.unclean_exits,
                g.last_exit_code,
                g.last_exit_reason.clone(),
                g.last_exit_at.clone(),
            )
        })
        .unwrap_or((0, 0, "none".to_owned(), String::new()));
    json!({
        "safeMode": safe_mode(),
        "uncleanExits": unclean,
        "lastExit": {
            "code": code,
            "reason": reason,
            "at": at,
        }
    })
}
